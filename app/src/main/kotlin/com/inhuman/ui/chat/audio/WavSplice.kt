package com.inhuman.ui.chat.audio

import com.inhuman.core.ai.speech.Wav
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile

/**
 * Sample-exact cutting for uncompressed WAV.
 *
 * ## Why WAV does not go through MediaMuxer
 *
 * PCM in RIFF is not a container of coded frames with timestamps: it is a header
 * and a byte offset per sample. Cutting it is byte arithmetic, and doing it with
 * the platform muxer would mean decoding and re-encoding samples that already
 * are the samples. The header is rebuilt from the source's own `fmt ` chunk
 * (byte for byte, including an `EXTENSIBLE` sub-format GUID), so nothing but the
 * two size fields and the payload changes.
 *
 * The ranges are aligned to whole sample frames: a cut that lands mid-frame
 * would desynchronise stereo channels from there to the end of the file.
 */
object WavSplice {

	/** What a planned splice writes: a new header, the source ranges to copy, and sizes. */
	data class Planned(
		val header: ByteArray,
		/** Half-open byte ranges in the source file, in order. */
		val ranges: List<LongRange>,
		val payloadBytes: Long,
		val pad: Int,
	) {
		val outputBytes: Long get() = header.size + payloadBytes + pad
	}

	private const val COPY_BUFFER = 128 * 1024

	/**
	 * Build the plan, or null when the file is not a usable PCM WAV.
	 *
	 * Null is a refusal for the caller to phrase; it is not an empty result,
	 * because a plan with no ranges means the cut list was wrong and that has a
	 * different message.
	 */
	fun plan(facts: Wav.Facts, totalBytes: Long, kept: List<AudioSpan>): Planned? {
		if (!facts.plausible || !facts.playableFormat) return null
		val payload = facts.payloadBytes(totalBytes) ?: return null
		val align = facts.blockAlign
		if (align <= 0 || facts.sampleRate <= 0) return null

		val ranges = ArrayList<LongRange>(kept.size)
		for (span in kept) {
			val from = frameAlignedBytes(span.startMs, facts.sampleRate, align).coerceIn(0, payload)
			val to = frameAlignedBytes(span.endMs, facts.sampleRate, align).coerceIn(0, payload)
			if (to <= from) continue
			ranges.add((facts.dataOffset + from) until (facts.dataOffset + to))
		}
		if (ranges.isEmpty()) return null

		val keptBytes = ranges.sumOf { it.last + 1 - it.first }
		val pad = (keptBytes and 1L).toInt()
		return Planned(
			header = headerFor(facts, keptBytes),
			ranges = ranges,
			payloadBytes = keptBytes,
			pad = pad,
		)
	}

	/**
	 * Copy the planned ranges, writing a fresh header first.
	 *
	 * [ensureActive] is called before every buffer so a stop or a cancelled turn
	 * really stops this: a one-hour WAV is a slow enough copy that "stop" has to
	 * mean stop, not "stop after the file".
	 */
	fun write(source: File, target: File, planned: Planned, ensureActive: () -> Unit) {
		RandomAccessFile(source, "r").use { input ->
			FileOutputStream(target).use { output ->
				output.write(planned.header)
				val buffer = ByteArray(COPY_BUFFER)
				var written = 0L
				for (range in planned.ranges) {
					input.seek(range.first)
					var remaining = range.last + 1 - range.first
					while (remaining > 0) {
						ensureActive()
						val want = minOf(remaining, buffer.size.toLong()).toInt()
						val read = input.read(buffer, 0, want)
						if (read <= 0) break
						output.write(buffer, 0, read)
						remaining -= read
						written += read
					}
				}
				repeat(planned.pad) { output.write(0) }
				output.flush()
				if (written != planned.payloadBytes) {
					throw IOException(
						"the source ended early: copied $written of ${planned.payloadBytes} payload bytes",
					)
				}
			}
		}
	}

	/** A RIFF/WAVE header for [payloadBytes], built around the source's `fmt ` chunk. */
	fun headerFor(facts: Wav.Facts, payloadBytes: Long): ByteArray {
		val size = 12 + facts.fmtChunk.size + 8
		val out = ByteArray(size)
		putAscii(out, 0, "RIFF")
		// The RIFF size counts everything after these two fields, plus the pad
		// byte an odd-sized payload requires (which is not part of `data`).
		putInt(out, 4, (size - 8 + payloadBytes + (payloadBytes and 1L)).toInt())
		putAscii(out, 8, "WAVE")
		facts.fmtChunk.copyInto(out, 12)
		putAscii(out, 12 + facts.fmtChunk.size, "data")
		putInt(out, 16 + facts.fmtChunk.size, payloadBytes.toInt())
		return out
	}

	private fun frameAlignedBytes(ms: Long, sampleRate: Int, blockAlign: Int): Long {
		val samples = ms.coerceAtLeast(0) * sampleRate / 1000
		return samples * blockAlign
	}

	private fun putAscii(bytes: ByteArray, offset: Int, value: String) {
		for (i in value.indices) bytes[offset + i] = value[i].code.toByte()
	}

	private fun putInt(bytes: ByteArray, offset: Int, value: Int) {
		for (i in 0..3) bytes[offset + i] = ((value ushr (8 * i)) and 0xff).toByte()
	}
}
