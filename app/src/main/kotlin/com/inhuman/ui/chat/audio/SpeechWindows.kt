package com.inhuman.ui.chat.audio

// P2 groundwork: **not wired to any tool today** (P2 was decided against on
// 2026-11-28; see `docs/proposals/audio-editing.md`). These helpers group speech
// into chunks a cloud ASR could be asked about and refuse before the first paid
// call when the count exceeds the budget. They are kept for a future
// "accurate text + local timeline" mode; the shipped transcript path is
// SegmentSlicer + TranscriptLines, not this file.

/**
 * One ASR request's worth of audio, with the exact source-time range it covers.
 *
 * [wholeUtterance] is false only when a single stretch of speech is longer than
 * one request may be: the split then falls inside speech, and the tool must say
 * so because the transcript's first and last words for that window are cut.
 */
data class SpeechWindow(
	val startMs: Long,
	val endMs: Long,
	val wholeUtterance: Boolean,
) {
	val durationMs: Long get() = endMs - startMs
}

/** The plan, or the refusal that must happen *before* the first paid call. */
sealed interface WindowBudget {
	data class Ok(val windows: List<SpeechWindow>) : WindowBudget

	/** Refused without spending: the count is known from the audio alone. */
	data class Refused(val reason: String, val windows: Int) : WindowBudget
}

/**
 * Groups speech into as few transcription requests as the backend allows.
 *
 * ## Why the silence map decides the boundaries
 *
 * A request boundary inside a word loses that word from both sides' transcripts
 * or duplicates it. The pauses `audio_silences` already found are the only
 * boundaries that are safe by construction, so a window is built out of whole
 * utterances and its edges are utterance edges whenever that is possible.
 *
 * ## Why the budget is a pure function
 *
 * The number of calls is knowable from the duration and the window size alone.
 * A paid tool must refuse *before* the first request when the count exceeds the
 * user's ceiling; discovering it halfway through is a bill the user never
 * approved. `budgeted` is that decision, and it is testable without a backend.
 */
object SpeechWindows {

	/** The ASR's own per-request ceiling: five minutes. */
	const val MAX_WINDOW_MS = 300_000L

	/** Windows shorter than this are not worth a request of their own. */
	const val MIN_WINDOW_MS = 1_000L

	/** The speech between two pauses, derived from the silence map. */
	fun utterances(totalMs: Long, silences: List<SilenceSpan>): List<AudioSpan> {
		if (totalMs <= 0) return emptyList()
		val ordered = silences
			.map { AudioSpan(it.startMs.coerceIn(0, totalMs), it.endMs.coerceIn(0, totalMs)) }
			.filter { it.durationMs > 0 }
			.sortedBy { it.startMs }
		val out = ArrayList<AudioSpan>()
		var cursor = 0L
		for (silence in ordered) {
			if (silence.startMs > cursor) out.add(AudioSpan(cursor, silence.startMs))
			cursor = maxOf(cursor, silence.endMs)
		}
		if (cursor < totalMs) out.add(AudioSpan(cursor, totalMs))
		return out
	}

	/**
	 * Pack whole utterances into windows of at most [maxWindowMs].
	 *
	 * A single utterance longer than the ceiling is split into equal pieces and
	 * marked as a partial boundary; everything else keeps both edges in silence.
	 */
	fun plan(
		totalMs: Long,
		silences: List<SilenceSpan>,
		maxWindowMs: Long = MAX_WINDOW_MS,
	): List<SpeechWindow> {
		if (totalMs <= 0 || maxWindowMs < MIN_WINDOW_MS) return emptyList()
		val speech = utterances(totalMs, silences)
		if (speech.isEmpty()) return emptyList()

		val windows = ArrayList<SpeechWindow>()
		var index = 0
		while (index < speech.size) {
			val first = speech[index]
			if (first.durationMs > maxWindowMs) {
				// One utterance longer than a request: split it into equal
				// pieces. Only the outer piece edges are utterance edges.
				val pieces = ((first.durationMs + maxWindowMs - 1) / maxWindowMs).toInt()
				val pieceMs = first.durationMs / pieces
				var start = first.startMs
				for (piece in 0 until pieces) {
					val end = if (piece == pieces - 1) first.endMs else start + pieceMs
					windows.add(
						SpeechWindow(
							startMs = start,
							endMs = end,
							wholeUtterance = piece == 0 || piece == pieces - 1,
						),
					)
					start = end
				}
				index++
				continue
			}

			var end = first.endMs
			var next = index + 1
			while (next < speech.size) {
				val candidate = speech[next]
				if (candidate.endMs - first.startMs > maxWindowMs) break
				end = candidate.endMs
				next++
			}
			windows.add(SpeechWindow(first.startMs, end, wholeUtterance = true))
			index = next
		}
		return windows
	}

	/** The plan, or a refusal that names the arithmetic and the ceiling. */
	fun budgeted(
		totalMs: Long,
		silences: List<SilenceSpan>,
		maxCalls: Int,
		maxWindowMs: Long = MAX_WINDOW_MS,
	): WindowBudget {
		if (totalMs <= 0) return WindowBudget.Refused("the audio has no measurable duration", 0)
		if (maxCalls <= 0) return WindowBudget.Refused("max_calls must be at least 1", 0)
		val windows = plan(totalMs, silences, maxWindowMs)
		if (windows.isEmpty()) {
			return WindowBudget.Refused(
				"no speech found: every part of the file is below the silence threshold",
				0,
			)
		}
		if (windows.size > maxCalls) {
			return WindowBudget.Refused(
				"the audio is ${AudioPlan.formatMs(totalMs)}; at ${maxWindowMs / 1000} s per " +
					"request that is ${windows.size} requests, over the $maxCalls-call limit. " +
					"Trim the file first, or raise max_calls.",
				windows.size,
			)
		}
		return WindowBudget.Ok(windows)
	}

	/**
	 * Pull a cut edge out into an adjacent pause, at most [maxPadMs] each side.
	 *
	 * Used when a boundary came from a transcript: cutting exactly on the
	 * reported time can clip a consonant, while cutting inside the pause before
	 * it cannot. Only an edge that already lies in a pause moves, and by no more
	 * than [maxPadMs], so this cannot swallow a neighbouring sentence.
	 */
	fun padToSilence(
		span: AudioSpan,
		silences: List<SilenceSpan>,
		maxPadMs: Long = 500L,
		totalMs: Long = Long.MAX_VALUE,
	): AudioSpan {
		if (span.durationMs <= 0 || silences.isEmpty() || maxPadMs <= 0) return span
		var start = span.startMs
		var end = span.endMs
		for (silence in silences) {
			if (start in silence.startMs..silence.endMs) {
				val padded = maxOf(silence.startMs, start - maxPadMs).coerceAtLeast(0)
				if (padded < start) start = padded
			}
			if (end in silence.startMs..silence.endMs) {
				val padded = minOf(silence.endMs, end + maxPadMs).coerceAtMost(totalMs)
				if (padded > end) end = padded
			}
		}
		return AudioSpan(start, end)
	}
}
