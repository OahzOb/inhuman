package com.inhuman.ui.chat.audio

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import com.inhuman.core.ai.speech.Wav
import java.io.File
import java.io.RandomAccessFile

/**
 * Decodes the first audio track of a file into mono 16-bit PCM.
 *
 * The two callers want different things from the same pass -- `AudioLevels`
 * keeps one RMS per 20 ms, `AsrPcm` keeps the samples themselves -- so the
 * decoding lives here and each of them supplies a sink. Before the split both
 * would have carried the same MediaCodec loop, and a bug fixed in one would
 * have stayed in the other (the per-sample JNI read in `AudioLevels` cost 200
 * seconds on a 33-minute file before it was bulk-copied).
 *
 * Channel downmix happens here, so a sink only ever sees mono samples.
 */
internal interface PcmSink {
	/** [count] mono samples, valid for the duration of the call. */
	fun onSamples(samples: ShortArray, count: Int)

	/** Called once after the last block. */
	fun finish()
}

internal class DecodedAudio<S : PcmSink>(
	val sink: S,
	val sampleRate: Int,
	val durationMs: Long,
)

internal object AudioDecode {

	/**
	 * Decode [file], returning the sink that received the samples.
	 *
	 * Null means "no audio track, no decoder, or the file could not be read":
	 * the callers turn that into their own readable refusal, and a cancelled
	 * turn is rethrown rather than reported as a decode failure.
	 */
	fun <S : PcmSink> decode(
		file: File,
		ensureActive: () -> Unit,
		makeSink: (sampleRate: Int) -> S,
	): DecodedAudio<S>? {
		// PCM WAV needs no codec at all: reading the payload is both faster and
		// more reliable than asking the platform for an `audio/raw` decoder,
		// which some devices do not have.
		if (AudioProbe.isWavName(file.name)) {
			decodeWav(file, ensureActive, makeSink)?.let { return it }
		}
		return decodeWithCodec(file, ensureActive, makeSink)
	}

	private fun <S : PcmSink> decodeWav(
		file: File,
		ensureActive: () -> Unit,
		makeSink: (sampleRate: Int) -> S,
	): DecodedAudio<S>? {
		val size = file.length()
		val header = file.inputStream().use { input ->
			val buffer = ByteArray(64 * 1024)
			val read = input.read(buffer)
			if (read <= 0) null else buffer.copyOf(read)
		} ?: return null
		val facts = Wav.facts(header) ?: return null
		// An 8-bit or float WAV is still decodable, just not by byte arithmetic;
		// fall through to the codec path for those.
		if (facts.formatTag != Wav.FORMAT_PCM || facts.bitsPerSample != 16) return null
		val frameBytes = facts.blockAlign
		if (frameBytes <= 0 || facts.sampleRate <= 0 || facts.channels <= 0) return null
		val payload = facts.payloadBytes(size) ?: return null
		val sink = makeSink(facts.sampleRate)

		RandomAccessFile(file, "r").use { input ->
			input.seek(facts.dataOffset.toLong())
			val chunk = 256 * 1024
			val bytes = ByteArray(chunk)
			val raw = ShortArray(chunk / 2)
			val mono = ShortArray(chunk / 2 / facts.channels + 1)
			var remaining = payload
			while (remaining > 0) {
				ensureActive()
				var want = minOf(remaining, chunk.toLong()).toInt()
				want -= want % frameBytes
				if (want <= 0) break
				val read = input.read(bytes, 0, want)
				if (read <= 0) break
				val usable = read - read % frameBytes
				val samples = usable / 2
				for (index in 0 until samples) {
					raw[index] = (
						(bytes[2 * index].toInt() and 0xff) or
							(bytes[2 * index + 1].toInt() shl 8)
						).toShort()
				}
				val frames = samples / facts.channels
				if (facts.channels == 1) {
					System.arraycopy(raw, 0, mono, 0, frames)
				} else {
					var source = 0
					for (frame in 0 until frames) {
						var sum = 0
						for (channel in 0 until facts.channels) sum += raw[source + channel].toInt()
						mono[frame] = (sum / facts.channels).toShort()
						source += facts.channels
					}
				}
				sink.onSamples(mono, frames)
				remaining -= usable.toLong()
			}
		}
		sink.finish()
		return DecodedAudio(
			sink = sink,
			sampleRate = facts.sampleRate,
			durationMs = facts.durationMillis(size) ?: 0L,
		)
	}

	private fun <S : PcmSink> decodeWithCodec(
		file: File,
		ensureActive: () -> Unit,
		makeSink: (sampleRate: Int) -> S,
	): DecodedAudio<S>? {
		val extractor = MediaExtractor()
		var codec: MediaCodec? = null
		return try {
			extractor.setDataSource(file.absolutePath)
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
			if (audioIndex < 0 || format == null) return null
			extractor.selectTrack(audioIndex)
			val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
			val sampleRate = format.intOr(MediaFormat.KEY_SAMPLE_RATE, 0)
			val durationUs = format.longOr(MediaFormat.KEY_DURATION, -1L)
			if (sampleRate <= 0) return null

			// Ask for 16-bit so the common case does not have to convert; a
			// codec that ignores the request reports what it really produced.
			runCatching {
				format.setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
			}

			val decoder = MediaCodec.createDecoderByType(mime)
			codec = decoder
			decoder.configure(format, null, null, 0)
			decoder.start()

			val sink = makeSink(sampleRate)
			val info = MediaCodec.BufferInfo()
			var channels = format.intOr(MediaFormat.KEY_CHANNEL_COUNT, 1).coerceAtLeast(1)
			var floatOutput = false
			var inputDone = false
			var outputDone = false
			val idleUs = 10_000L
			val mono = ShortArray(64 * 1024)

			while (!outputDone) {
				ensureActive()
				if (!inputDone) {
					val inputIndex = decoder.dequeueInputBuffer(idleUs)
					if (inputIndex >= 0) {
						val buffer = decoder.getInputBuffer(inputIndex)
						val size = if (buffer == null) -1 else extractor.readSampleData(buffer, 0)
						if (size < 0) {
							decoder.queueInputBuffer(inputIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
							inputDone = true
						} else {
							decoder.queueInputBuffer(inputIndex, 0, size, extractor.sampleTime, 0)
							extractor.advance()
						}
					}
				}

				when (val outputIndex = decoder.dequeueOutputBuffer(info, idleUs)) {
					MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
					MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
						val out = decoder.outputFormat
						channels = out.intOr(MediaFormat.KEY_CHANNEL_COUNT, channels).coerceAtLeast(1)
						floatOutput = out.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
							out.intOr(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT) ==
							AudioFormat.ENCODING_PCM_FLOAT
					}

					else -> {
						if (outputIndex >= 0) {
							val buffer = decoder.getOutputBuffer(outputIndex)
							if (buffer != null && info.size > 0) {
								buffer.position(info.offset)
								buffer.limit(info.offset + info.size)
								val frames = if (floatOutput) {
									downmixFloats(buffer.asFloatBuffer(), channels, mono)
								} else {
									downmixShorts(buffer.asShortBuffer(), channels, mono)
								}
								if (frames > 0) sink.onSamples(mono, frames)
							}
							decoder.releaseOutputBuffer(outputIndex, false)
							if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
						}
					}
				}
			}
			sink.finish()
			DecodedAudio(
				sink = sink,
				sampleRate = sampleRate,
				durationMs = if (durationUs > 0) durationUs / 1000 else 0L,
			)
		} catch (failure: Throwable) {
			// A cancelled turn is not a decode failure: it must not be turned
			// into a readable tool error and then continue.
			if (failure is kotlinx.coroutines.CancellationException) throw failure
			null
		} finally {
			runCatching { codec?.stop() }
			runCatching { codec?.release() }
			runCatching { extractor.release() }
		}
	}

	/** Returns the number of mono frames written into [mono]. */
	private fun downmixShorts(buffer: java.nio.ShortBuffer, channels: Int, mono: ShortArray): Int {
		val stride = channels.coerceAtLeast(1)
		val n = buffer.remaining()
		if (n <= 0) return 0
		val samples = ShortArray(n)
		buffer.get(samples, 0, n)
		return downmix(samples, n, stride, mono)
	}

	/** Returns the number of mono frames written into [mono]. */
	private fun downmixFloats(buffer: java.nio.FloatBuffer, channels: Int, mono: ShortArray): Int {
		val stride = channels.coerceAtLeast(1)
		val n = buffer.remaining()
		if (n <= 0) return 0
		val samples = FloatArray(n)
		buffer.get(samples, 0, n)
		val converted = ShortArray(n)
		for (index in 0 until n) {
			converted[index] = (samples[index] * 32768f).toInt().coerceIn(-32768, 32767).toShort()
		}
		return downmix(converted, n, stride, mono)
	}

	private fun downmix(samples: ShortArray, count: Int, stride: Int, mono: ShortArray): Int {
		val frames = count / stride
		if (stride == 1) {
			System.arraycopy(samples, 0, mono, 0, frames)
			return frames
		}
		var source = 0
		for (frame in 0 until frames) {
			var sum = 0
			for (channel in 0 until stride) sum += samples[source + channel].toInt()
			mono[frame] = (sum / stride).toShort()
			source += stride
		}
		return frames
	}

	private fun MediaFormat.intOr(key: String, fallback: Int): Int =
		if (containsKey(key)) runCatching { getInteger(key) }.getOrDefault(fallback) else fallback

	private fun MediaFormat.longOr(key: String, fallback: Long): Long =
		if (containsKey(key)) runCatching { getLong(key) }.getOrDefault(fallback) else fallback
}
