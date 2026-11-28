package com.inhuman.ui.chat.audio

import java.io.File
import kotlin.math.max

/**
 * Feeds the on-device recognizer 16 kHz mono float blocks.
 *
 * ## Why blocks and not the file
 *
 * The model takes 16 kHz mono. A 33-minute recording at 48 kHz stereo is
 * 192 MB of 16-bit samples and 384 MB as floats; a block of 25 seconds is
 * ~2.4 MB of samples and ~1.6 MB of floats. The recognizer returns per-window
 * times, which the caller shifts back by the block's offset, so no block has to
 * know where it sits in the file.
 *
 * ## Why the resampler is here and not in the decoder
 *
 * `MediaCodec` decodes at the track's own rate and does not resample. Linear
 * interpolation is the smallest correct step for speech recognition: the model
 * is trained on 16 kHz, and the error from polynomial or windowed-sinc
 * resampling is not what limits the transcript. It is a pure function so the
 * conversion can be pinned by a JVM test instead of by listening.
 */
object AsrPcm {

	const val TARGET_RATE = 16_000

	/** 25 s at 48 kHz: large enough for the model's context, small enough in RAM. */
	const val DEFAULT_BLOCK_MS = 25_000

	/**
	 * Decode [file] into 16 kHz mono blocks, calling [onBlock] for each.
	 *
	 * Returns false when the file has no audio track or no decoder; the last
	 * partial block is emitted as it is, because dropping it would drop the
	 * end of the recording.
	 */
	fun decode(
		file: File,
		ensureActive: () -> Unit = {},
		blockMs: Int = DEFAULT_BLOCK_MS,
		onBlock: (FloatArray) -> Unit,
	): Boolean {
		val decoded = AudioDecode.decode(file, ensureActive) { rate ->
			BlockSink(rate, blockMs, onBlock)
		} ?: return false
		decoded.sink.flush()
		return decoded.sink.emitted > 0
	}

	/**
	 * Converts [count] mono samples at [sourceRate] to 16 kHz floats.
	 *
	 * Linear interpolation: each output sample sits between its two nearest
	 * source samples. At 48 kHz this is a clean 3:1 downsample; at 44.1 kHz it
	 * is the usual non-integer ratio.
	 */
	fun resampleMono(samples: ShortArray, count: Int, sourceRate: Int): FloatArray {
		if (count <= 0 || sourceRate <= 0) return FloatArray(0)
		if (sourceRate == TARGET_RATE) {
			return FloatArray(count) { samples[it] / 32768f }
		}
		val ratio = sourceRate.toDouble() / TARGET_RATE
		val outCount = (count / ratio).toInt().coerceAtLeast(0)
		return FloatArray(outCount) { index ->
			val position = index * ratio
			val base = position.toInt().coerceAtMost(count - 1)
			val next = (base + 1).coerceAtMost(count - 1)
			val fraction = position - base
			val value = samples[base] + (samples[next] - samples[base]) * fraction
			(value / 32768.0).toFloat()
		}
	}

	private class BlockSink(
		private val sourceRate: Int,
		blockMs: Int,
		private val onBlock: (FloatArray) -> Unit,
	) : PcmSink {
		private val blockSamples = max(1, sourceRate * blockMs / 1000)
		private val buffer = ShortArray(blockSamples)
		private var filled = 0
		var emitted = 0
			private set

		override fun onSamples(samples: ShortArray, count: Int) {
			var index = 0
			while (index < count) {
				val take = minOf(count - index, blockSamples - filled)
				System.arraycopy(samples, index, buffer, filled, take)
				filled += take
				index += take
				if (filled == blockSamples) emit()
			}
		}

		override fun finish() = flush()

		fun flush() {
			if (filled > 0) emit()
		}

		private fun emit() {
			onBlock(resampleMono(buffer, filled, sourceRate))
			emitted++
			filled = 0
		}
	}
}
