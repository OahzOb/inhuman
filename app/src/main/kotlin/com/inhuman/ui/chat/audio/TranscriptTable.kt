package com.inhuman.ui.chat.audio

/**
 * One line of a transcript table, in **source time**.
 *
 * [speaker] is the recognition service's per-request speaker id. It is only
 * meaningful inside one request: the backend diarizes each window on its own,
 * so "speaker 2" in window 1 and "speaker 2" in window 4 are not necessarily
 * the same person. The table prints it because the user is the one who resolves
 * that, and no tool should pretend it knows.
 */
data class TranscriptLine(
	/** 1-based, and what the user selects ("from line 12 to line 45"). */
	val index: Int,
	val startMs: Long,
	val endMs: Long,
	val text: String,
	val speaker: Int? = null,
	/** Which request produced it, for the same-window caveat above. */
	val windowIndex: Int = 0,
)

/**
 * The numbered table a user reads and selects from, and the selection mapping.
 *
 * The user works in line numbers because ASR text is imperfect: a line number
 * is unambiguous even when the words are not. `spanForLines` is the one
 * translation from that gesture to an `AudioSpan` for `edit_audio`, and it is
 * deliberately strict -- an out-of-range or reversed selection is null, never
 * a silently widened cut.
 */
object TranscriptTable {

	/** Lines beyond this are not printed; the count is reported instead. */
	const val DEFAULT_CAP = 400

	fun format(lines: List<TranscriptLine>, cap: Int = DEFAULT_CAP): String {
		if (lines.isEmpty()) return "the transcription returned no lines"
		val shown = lines.take(cap)
		return buildString {
			appendLine("${lines.size} line(s), times are source time:")
			for (line in shown) {
				val speaker = line.speaker?.let { " speaker $it" } ?: ""
				append(
					"%3d  [%s–%s]%s  %s".format(
						line.index,
						AudioPlan.formatMs(line.startMs),
						AudioPlan.formatMs(line.endMs),
						speaker,
						line.text,
					),
				)
				append('\n')
			}
			if (lines.size > shown.size) {
				appendLine("(only the first ${shown.size} of ${lines.size} are listed)")
			}
			append("to cut, name a line range (for example \"from line 12 to line 45\")")
		}
	}

	/**
	 * The keep span a user's line selection means, or null when it does not
	 * name a usable range.
	 *
	 * Inclusive on both ends: selecting line 12 through 45 keeps everything the
	 * recognition covered for those lines.
	 */
	fun spanForLines(lines: List<TranscriptLine>, from: Int, to: Int): AudioSpan? {
		if (from <= 0 || to <= 0 || from > to) return null
		val first = lines.firstOrNull { it.index == from } ?: return null
		val last = lines.firstOrNull { it.index == to } ?: return null
		if (last.endMs <= first.startMs) return null
		return AudioSpan(first.startMs, last.endMs)
	}

	/** The matching line numbers for a phrase search, for the model to quote. */
	fun search(lines: List<TranscriptLine>, query: String): List<Int> {
		val needle = query.trim()
		if (needle.isEmpty()) return emptyList()
		return lines.filter { it.text.contains(needle, ignoreCase = true) }.map { it.index }
	}
}
