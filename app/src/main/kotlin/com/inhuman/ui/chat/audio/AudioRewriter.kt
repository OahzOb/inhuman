package com.inhuman.ui.chat.audio

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import com.inhuman.core.common.diag.Diag
import com.inhuman.core.files.SessionWorkspace
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.max

/** What one edit actually produced, in source time. */
data class AudioWriteResult(
	/** The spans that really went into the output; boundary error is in ms. */
	val applied: List<AudioSpan>,
	val outputBytes: Long,
	val maxBoundaryErrorMs: Double,
)

sealed interface AudioWriteOutcome {
	data class Ok(val result: AudioWriteResult) : AudioWriteOutcome
	data class Refused(val reason: String) : AudioWriteOutcome
}

/**
 * Writes the kept spans of an audio file into a new one.
 *
 * ## Two paths, no re-encode
 *
 * PCM WAV is spliced sample-exactly ([WavSplice]); everything else is a stream
 * copy through `MediaMuxer`, cutting at coded-frame boundaries. Nothing is
 * decoded and re-encoded, so there is no second generation of lossy compression
 * and the operation costs about what copying the file costs.
 *
 * The container path cannot land a cut exactly where it was asked: a coded
 * frame is 20–32 ms. It therefore reports the *applied* spans and the largest
 * error, because a tool that silently moves the cut by a frame teaches the model
 * the wrong thing about the file.
 *
 * ## Why a `.part` file
 *
 * A cancelled turn, a full disk or a refused quota must not leave a truncated
 * audio file at the output path that looks like a successful edit. The output is
 * written beside its target and renamed only when complete.
 */
class AudioRewriter(private val workspace: SessionWorkspace) {

	private val maxPacketBytes = 1024 * 1024

	fun rewrite(
		source: File,
		info: AudioFileInfo,
		kept: List<AudioSpan>,
		target: File,
		maxOutputBytes: Long,
		ensureActive: () -> Unit,
	): AudioWriteOutcome {
		if (target.exists()) {
			return AudioWriteOutcome.Refused(
				"${workspace.relativize(target)} already exists; choose another output name",
			)
		}
		val parent = target.parentFile
			?: return AudioWriteOutcome.Refused("the output path has no parent folder")
		if (!parent.exists() && !parent.mkdirs()) {
			return AudioWriteOutcome.Refused("could not create the output folder")
		}
		val part = File(parent, ".${target.name}.part")
		part.delete()
		return try {
			val outcome = if (info.container == "wav") {
				writeWav(source, info, kept, part, maxOutputBytes, ensureActive)
			} else {
				writeContainer(source, info, kept, part, maxOutputBytes, ensureActive)
			}
			if (outcome !is AudioWriteOutcome.Ok) {
				part.delete()
				return outcome
			}
			if (target.exists() || !part.renameTo(target)) {
				part.delete()
				return AudioWriteOutcome.Refused("could not finish writing the output file")
			}
			outcome
		} catch (failure: Throwable) {
			part.delete()
			if (failure is kotlinx.coroutines.CancellationException) throw failure
			AudioWriteOutcome.Refused(failure.message ?: "could not write the output file")
		}
	}

	private fun writeWav(
		source: File,
		info: AudioFileInfo,
		kept: List<AudioSpan>,
		part: File,
		maxOutputBytes: Long,
		ensureActive: () -> Unit,
	): AudioWriteOutcome {
		val facts = info.wav
			?: return AudioWriteOutcome.Refused("the WAV header could not be read")
		val plan = WavSplice.plan(facts, info.sizeBytes, kept)
			?: return AudioWriteOutcome.Refused(
				"the file is not usable PCM WAV (format tag ${facts.formatTag}); copy it with another app first",
			)
		limitCheck(plan.outputBytes, maxOutputBytes)?.let { return it }
		WavSplice.write(source, part, plan, ensureActive)
		return AudioWriteOutcome.Ok(
			AudioWriteResult(applied = kept, outputBytes = plan.outputBytes, maxBoundaryErrorMs = 0.0),
		)
	}

	private fun writeContainer(
		source: File,
		info: AudioFileInfo,
		kept: List<AudioSpan>,
		part: File,
		maxOutputBytes: Long,
		ensureActive: () -> Unit,
	): AudioWriteOutcome {
		if (info.container !in AudioProbe.WRITABLE_CONTAINERS) {
			return AudioWriteOutcome.Refused(
				"this file is ${info.container}/${info.codec}; cutting can only copy MP4/M4A, OGG/Opus and WAV. " +
					"Convert it to one of those first.",
			)
		}
		if (info.hasVideo) {
			return AudioWriteOutcome.Refused(
				"this file has a video track; extracting its audio is a different operation",
			)
		}
		if (info.durationMs <= 0) {
			return AudioWriteOutcome.Refused("the file's duration is unknown, so a quota cannot be checked")
		}

		// Compressed audio is near constant-bitrate, so the kept share of the
		// file's bytes is a good estimate; 10% headroom covers a container whose
		// packets do not divide evenly. The real byte count is reported.
		val keptMs = kept.sumOf { it.durationMs }
		val estimate = (info.sizeBytes.toDouble() * keptMs / info.durationMs * 1.1).toLong()
		limitCheck(estimate, maxOutputBytes)?.let { return it }

		val extractor = MediaExtractor()
		var muxer: MediaMuxer? = null
		try {
			extractor.setDataSource(source.absolutePath)
			var audioIndex = -1
			var format: MediaFormat? = null
			for (track in 0 until extractor.trackCount) {
				val candidate = extractor.getTrackFormat(track)
				val mime = candidate.getString(MediaFormat.KEY_MIME).orEmpty()
				if (mime.startsWith("audio/")) {
					audioIndex = track
					format = candidate
					break
				}
			}
			if (audioIndex < 0 || format == null) {
				return AudioWriteOutcome.Refused("the file has no audio track")
			}
			extractor.selectTrack(audioIndex)

			val outputFormat = if (info.container == "ogg") {
				MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG
			} else {
				MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
			}
			val created = MediaMuxer(part.absolutePath, outputFormat)
			muxer = created
			val outTrack = created.addTrack(format)
			created.start()

			val frameUs = ((info.cutPrecisionMs ?: 0.0) * 1000).toLong()
			val packet = ByteBuffer.allocateDirect(maxPacketBytes)
			val bufferInfo = MediaCodec.BufferInfo()
			var outputBaseUs = 0L
			// Where the last written packet actually landed, in output time. The
			// next span is placed after *this*, not after the span's nominal
			// duration: a span's last packet starts before its end time, so
			// nominal bookkeeping leaves the next span starting in the past and
			// MPEG4Writer rejects the whole track (status -1007).
			var lastRebasedUs = -1L
			val applied = ArrayList<AudioSpan>(kept.size)
			var maxErrorMs = 0.0
			var packetCount = 0
			var readMs = 0L
			var writeMs = 0L

			for (span in kept) {
				val startUs = span.startMs * 1000
				val endUs = span.endMs * 1000
				extractor.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
				var firstPtsUs = -1L
				val before = outputBaseUs
				while (true) {
					ensureActive()
					packet.clear()
					val readStart = System.currentTimeMillis()
					val size = extractor.readSampleData(packet, 0)
					readMs += System.currentTimeMillis() - readStart
					if (size < 0) break
					val ptsUs = extractor.sampleTime
					if (ptsUs < 0) break
					if (ptsUs + frameUs <= startUs) {
						extractor.advance()
						continue
					}
					if (ptsUs >= endUs) break
					val rebased = ptsUs - startUs + before
					// A packet that starts before the requested cut (the seek
					// lands on a frame boundary, which is up to one frame
					// early) cannot be written with a negative presentation
					// time: MP4 rejects it outright. Skipping it moves the cut
					// forward by that frame, which is the same order of error
					// the container already has.
					if (rebased < 0) {
						extractor.advance()
						continue
					}
					bufferInfo.set(0, size, rebased, extractor.sampleFlags)
					val writeStart = System.currentTimeMillis()
					created.writeSampleData(outTrack, packet, bufferInfo)
					writeMs += System.currentTimeMillis() - writeStart
					packetCount++
					lastRebasedUs = rebased
					if (firstPtsUs < 0) firstPtsUs = ptsUs
					extractor.advance()
				}
				if (firstPtsUs >= 0) {
					val appliedStartUs = max(firstPtsUs, startUs)
					maxErrorMs = max(maxErrorMs, abs(firstPtsUs - startUs) / 1000.0)
					applied.add(AudioSpan(appliedStartUs / 1000, span.endMs))
					// The next span starts one frame after the last written one,
					// which is the natural gap between consecutive frames.
					outputBaseUs = lastRebasedUs + max(frameUs, 1L)
				}
			}

			if (applied.isEmpty()) {
				return AudioWriteOutcome.Refused("no audio was copied; the cut ranges fall outside the track")
			}
			Diag.i("audio", "rewrite spans=${kept.size} packets=$packetCount readMs=$readMs writeMs=$writeMs")
			created.stop()
			created.release()
			muxer = null
			return AudioWriteOutcome.Ok(
				AudioWriteResult(
					applied = applied,
					outputBytes = part.length(),
					maxBoundaryErrorMs = maxErrorMs,
				),
			)
		} catch (failure: Throwable) {
			// A cancelled turn must not become a readable "could not copy"
			// error: cancellation has to keep propagating or the engine will
			// report a failed tool instead of a stopped turn.
			if (failure is kotlinx.coroutines.CancellationException) throw failure
			Diag.w("audio", "container rewrite failed", failure)
			return AudioWriteOutcome.Refused(failure.message ?: "could not copy the audio")
		} finally {
			runCatching { muxer?.stop() }
			runCatching { muxer?.release() }
			runCatching { extractor.release() }
		}
	}

	/** Size, quota and free-space checks, in one place for both writers. */
	private fun limitCheck(bytes: Long, maxOutputBytes: Long): AudioWriteOutcome? {
		if (bytes > maxOutputBytes) {
			return AudioWriteOutcome.Refused(
				"the output would be about ${bytes / 1024 / 1024} MiB, over the " +
					"${maxOutputBytes / 1024 / 1024} MiB per-call limit. Cut less in one call.",
			)
		}
		workspace.quotaRefusal(
			stagingBytes = 0,
			stagingFiles = 0,
			replacedBytes = 0,
			addsFiles = 1,
			newBytes = bytes,
		)?.let { return AudioWriteOutcome.Refused(it) }
		val free = runCatching { workspace.rootPath().usableSpace }.getOrNull()
		if (free != null && free - bytes < workspace.limits.reservedFreeBytes) {
			return AudioWriteOutcome.Refused(
				"not enough free space: $free bytes available, and " +
					"${workspace.limits.reservedFreeBytes} is reserved for the app itself.",
			)
		}
		return null
	}
}
