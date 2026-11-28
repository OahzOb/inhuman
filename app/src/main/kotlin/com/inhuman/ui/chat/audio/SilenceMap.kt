package com.inhuman.ui.chat.audio

import kotlin.math.log10
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** One detected silent stretch, in source time. */
data class SilenceSpan(
	val startMs: Long,
	val endMs: Long,
	/** True when the stretch touches the first 100 ms of the file. */
	val head: Boolean = false,
	/** True when the stretch touches the last 100 ms of the file. */
	val tail: Boolean = false,
) {
	val durationMs: Long get() = endMs - startMs
}

/**
 * Energy-based silence detection over decoded PCM.
 *
 * ## Why not a model
 *
 * A VAD model would be more robust on noisy recordings, but it is another
 * download and another runtime for a question that only needs "where are the
 * pauses a cut can land in". The recording this was built for has a -86 dBFS
 * noise floor; a 20 ms RMS frame separates speech from pause cleanly there, and
 * the threshold is a tool argument because it will not on every recording.
 *
 * ## Why a frame array and not a streaming object
 *
 * The *audio* has to be streamed (a one-hour file is hundreds of megabytes of
 * PCM), but the per-frame level is 4 bytes per 20 ms -- about 700 KB for an
 * hour. Keeping the levels and deciding afterwards makes the decision function
 * pure and testable, which the streaming version was not.
 */
object SilenceMap {

	/** Analysis frame. 20 ms is long enough to be stable, short enough to keep pauses. */
	const val FRAME_MS = 20

	/** Consecutive quiet runs separated by speech shorter than this are one pause. */
	const val MIN_SPEECH_MS = 120L

	/** A pause within this distance of the file's edge counts as head/tail. */
	const val EDGE_TOLERANCE_MS = 100L

	/**
	 * One dBFS value per [FRAME_MS] frame of a 16-bit mono chunk.
	 *
	 * A partial trailing frame is dropped: it would read as a quiet frame at the
	 * end of every chunk, and the chunk boundary is exactly where a false pause
	 * would wrongly be reported.
	 */
	fun frameLevels(samples: ShortArray, count: Int, sampleRate: Int): FloatArray {
		val frameSamples = max(1, sampleRate * FRAME_MS / 1000)
		val frames = count / frameSamples
		if (frames <= 0) return FloatArray(0)
		val out = FloatArray(frames)
		for (frame in 0 until frames) {
			val base = frame * frameSamples
			var sum = 0.0
			for (i in 0 until frameSamples) {
				val value = samples[base + i] / 32768.0
				sum += value * value
			}
			val rms = sqrt(sum / frameSamples)
			// 1e-5 is about -100 dBFS; below that the value is meaningless and
			// log10 would run away from it.
			out[frame] = (20.0 * log10(max(rms, 1e-5))).toFloat()
		}
		return out
	}

	/**
	 * Runs of quiet frames, widened back to a pause.
	 *
	 * @param levels one dBFS value per [FRAME_MS] frame, spanning all chunks in
	 *   order.
	 * @param totalMs the file's real duration; the level array is a truncated
	 *   view of it because of the dropped partial frames.
	 */
	fun detect(
		levels: FloatArray,
		totalMs: Long,
		thresholdDb: Float,
		minSilenceMs: Long,
		minSpeechMs: Long = MIN_SPEECH_MS,
	): List<SilenceSpan> {
		if (levels.isEmpty() || totalMs <= 0) return emptyList()

		val quiet = BooleanArray(levels.size) { levels[it] < thresholdDb }
		val runs = ArrayList<IntArray>() // inclusive start, exclusive end in frames
		var i = 0
		while (i < quiet.size) {
			if (quiet[i]) {
				var j = i
				while (j < quiet.size && quiet[j]) j++
				runs.add(intArrayOf(i, j))
				i = j
			} else {
				i++
			}
		}
		if (runs.isEmpty()) return emptyList()

		// A 40 ms gap between two pauses is a mouth click, not speech. Merging
		// through short speech runs before applying the minimum keeps a pause
		// from being reported as two short ones that both get discarded.
		val speechFrames = max(1, (minSpeechMs / FRAME_MS).toInt())
		val merged = ArrayList<IntArray>()
		for (run in runs) {
			val last = merged.lastOrNull()
			if (last != null && run[0] - last[1] < speechFrames) {
				last[1] = run[1]
			} else {
				merged.add(intArrayOf(run[0], run[1]))
			}
		}

		val minFrames = max(1, (minSilenceMs / FRAME_MS).toInt())
		val spans = ArrayList<SilenceSpan>()
		for (run in merged) {
			if (run[1] - run[0] < minFrames) continue
			val startMs = run[0].toLong() * FRAME_MS
			val endMs = (run[1].toLong() * FRAME_MS).coerceAtMost(totalMs)
			if (endMs <= startMs) continue
			spans.add(
				SilenceSpan(
					startMs = startMs,
					endMs = endMs,
					head = startMs <= EDGE_TOLERANCE_MS,
					tail = endMs >= totalMs - EDGE_TOLERANCE_MS,
				),
			)
		}
		return spans
	}

	/** Percent of the file the spans cover, rounded — for the tool result. */
	fun coveragePercent(spans: List<SilenceSpan>, totalMs: Long): Int {
		if (totalMs <= 0) return 0
		val silent = spans.sumOf { it.durationMs }
		return ((silent * 100.0) / totalMs).roundToInt()
	}
}
