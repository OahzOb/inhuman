package com.inhuman.ui.chat.audio

/**
 * One half-open interval in milliseconds: `[startMs, endMs)`.
 *
 * Half-open because that is what every splicing operation below is: the byte at
 * `endMs` belongs to the next range, and two spans that share an edge do not
 * overlap. An inclusive end would make "delete 10.0–20.0" and "delete
 * 20.0–30.0" either overlap by one frame or leave one frame behind.
 */
data class AudioSpan(val startMs: Long, val endMs: Long) {
	val durationMs: Long get() = endMs - startMs
}

/**
 * What `edit_audio` was asked to do, after the maths.
 *
 * [removed] is the normalised cut list (merged, clamped) rather than what the
 * model sent, because the result must report what was actually applied. A model
 * that asks for overlapping ranges and is told "removed 4 spans" when two were
 * merged has learned the wrong thing about its own request.
 */
sealed interface AudioEditPlan {
	data class Ok(
		val kept: List<AudioSpan>,
		val removed: List<AudioSpan>,
	) : AudioEditPlan

	data class Refused(val reason: String) : AudioEditPlan
}

/**
 * Normalises a cut list against a duration.
 *
 * Everything here is pure so the arithmetic can be tested without an audio
 * file: the two ways this goes wrong in practice (a model that sends
 * overlapping ranges, and one that cuts past the end of the file) are exactly
 * the cases a device cannot exercise cheaply.
 */
object AudioPlan {

	/** A cut list longer than this is a muddled request, not a precise one. */
	const val MAX_CUTS = 1000

	/**
	 * Output shorter than this is almost certainly not what anyone meant, and a
	 * zero-byte audio file is worse than a refusal: every player shows an error
	 * the user cannot act on.
	 */
	const val MIN_KEPT_MS = 200L

	/** Clamp, drop empties, sort, merge overlaps, then take the complement. */
	fun plan(cuts: List<AudioSpan>, durationMs: Long): AudioEditPlan {
		if (durationMs <= 0) return AudioEditPlan.Refused("the audio has no measurable duration")
		if (cuts.isEmpty()) return AudioEditPlan.Refused("no cuts given")
		if (cuts.size > MAX_CUTS) {
			return AudioEditPlan.Refused(
				"${cuts.size} cuts is over the $MAX_CUTS-cut limit for one call",
			)
		}

		val clamped = cuts.mapNotNull { cut ->
			val start = cut.startMs.coerceIn(0L, durationMs)
			val end = cut.endMs.coerceIn(0L, durationMs)
			if (end > start) AudioSpan(start, end) else null
		}
		if (clamped.isEmpty()) {
			return AudioEditPlan.Refused(
				"no cut overlaps the audio: every range is empty after clamping to " +
					"$durationMs ms",
			)
		}

		// Merging is not cosmetic: two adjacent keeps would be written as two
		// ranges and, on the container path, that is two extra packets of
		// silence between them.
		val sorted = clamped.sortedBy { it.startMs }
		val merged = mutableListOf<AudioSpan>()
		for (cut in sorted) {
			val last = merged.lastOrNull()
			if (last != null && cut.startMs <= last.endMs) {
				merged[merged.size - 1] = AudioSpan(last.startMs, maxOf(last.endMs, cut.endMs))
			} else {
				merged.add(cut)
			}
		}

		val kept = mutableListOf<AudioSpan>()
		var cursor = 0L
		for (cut in merged) {
			if (cut.startMs > cursor) kept.add(AudioSpan(cursor, cut.startMs))
			cursor = maxOf(cursor, cut.endMs)
		}
		if (cursor < durationMs) kept.add(AudioSpan(cursor, durationMs))

		val totalKept = kept.sumOf { it.durationMs }
		if (kept.isEmpty() || totalKept < MIN_KEPT_MS) {
			return AudioEditPlan.Refused(
				"refusing to remove everything: $totalKept ms would remain " +
					"(the minimum is $MIN_KEPT_MS ms)",
			)
		}
		return AudioEditPlan.Ok(kept = kept, removed = merged)
	}

	/** `mm:ss.mmm`, the form the tool result and the model both read. */
	fun formatMs(ms: Long): String {
		val bounded = ms.coerceAtLeast(0)
		val minutes = bounded / 60_000
		val seconds = (bounded % 60_000) / 1_000
		val millis = bounded % 1_000
		return "%02d:%02d.%03d".format(minutes, seconds, millis)
	}

	/** `01:02–03:04` for a span, without repeating the unit in prose. */
	fun formatSpan(span: AudioSpan): String =
		"${formatMs(span.startMs)}–${formatMs(span.endMs)}"

	/** A human-readable list for the tool result, capped so it cannot flood it. */
	fun describeSpans(spans: List<AudioSpan>, cap: Int = 12): String {
		if (spans.isEmpty()) return "none"
		val shown = spans.take(cap).joinToString(", ") { formatSpan(it) }
		return if (spans.size > cap) "$shown, +${spans.size - cap} more" else shown
	}
}
