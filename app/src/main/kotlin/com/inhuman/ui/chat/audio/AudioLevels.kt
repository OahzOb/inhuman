package com.inhuman.ui.chat.audio

import java.io.File
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Decodes any supported audio file into 20 ms level frames.
 *
 * ## Why only levels are kept
 *
 * The cutter never decodes (it copies coded packets), so the only reason to
 * decode at all is silence detection. A one-hour 44.1 kHz mono track is ~318 MB
 * of PCM; the same analysis as one dB value per 20 ms is ~700 KB. Holding the
 * levels and not the samples is what makes a long recording a normal operation
 * rather than a memory problem.
 *
 * The sample loop lives in `AudioDecode`, shared with `AsrPcm`, which needs the
 * samples themselves. A sink keeps this object to its own concern.
 */
object AudioLevels {

	class Result(
		val levels: FloatArray,
		val sampleRate: Int,
		val durationMs: Long,
	)

	/** Decode the first audio track, or null when there is none or no decoder. */
	fun decode(file: File, ensureActive: () -> Unit): Result? {
		val decoded = AudioDecode.decode(file, ensureActive) { LevelSink(it) } ?: return null
		val levels = decoded.sink.levels()
		if (levels.isEmpty()) return null
		return Result(
			levels = levels,
			sampleRate = decoded.sampleRate,
			durationMs = if (decoded.durationMs > 0) {
				decoded.durationMs
			} else {
				levels.size.toLong() * SilenceMap.FRAME_MS
			},
		)
	}

	/** Accumulates one RMS per 20 ms; the loop is inlined because it is hot. */
	private class LevelSink(sampleRate: Int) : PcmSink {
		private val frameSamples = max(1, sampleRate * SilenceMap.FRAME_MS / 1000)
		private val levels = ArrayList<Float>(1024)
		private var energy = 0.0
		private var filled = 0

		override fun onSamples(samples: ShortArray, count: Int) {
			for (index in 0 until count) {
				val value = samples[index] / 32768.0
				energy += value * value
				filled++
				if (filled == frameSamples) flush()
			}
		}

		override fun finish() {
			if (filled > 0) flush()
		}

		fun levels(): FloatArray = levels.toFloatArray()

		private fun flush() {
			val rms = sqrt(energy / filled)
			levels.add((20.0 * log10(max(rms, 1e-5))).toFloat())
			energy = 0.0
			filled = 0
		}
	}
}
