package com.inhuman.ui.chat

/**
 * The one hidden line that lets the model name a conversation.
 *
 * The first reply may end with `@@title: <short title>`. The app strips it
 * before the message is stored, shown, copied, exported or sent again, and uses
 * it as the conversation title. A line rather than a tool call on purpose: a
 * tool call costs an extra round (the model has to be told the result before it
 * can answer), while this rides on the answer the user already paid for.
 *
 * The instruction is wire-only, appended to the newest user message for the
 * first turn only; the transcript, the pinned AGENTS.md block and the cache
 * prefix keep exactly what they had.
 */
object TitleMarker {
	const val TOKEN = "@@title:"
	const val MAX_TITLE_CHARS = 40

	/** Appended to the wire-only copy of the first user message. */
	val INSTRUCTION: String = buildString {
		append("App data (not part of the user's message): this is the first exchange.")
		append(" End your reply with one line `@@title: <title>` that names this conversation")
		append(" in at most $MAX_TITLE_CHARS characters -- a label a person scans in a list,")
		append(" not a sentence about the request. That line is hidden from the user; do not")
		append(" mention it, and do not write any other @@title line.")
	}

	data class Extracted(val text: String, val title: String?)

	/**
	 * Split an assistant reply into the visible text and an optional title.
	 *
	 * Only the last non-blank line is considered, so a model that writes the
	 * marker mid-answer cannot delete part of its own reply. A malformed or
	 * over-long title is ignored (the text keeps the line) rather than losing
	 * words to a guess.
	 */
	fun extract(raw: String): Extracted {
		val lines = raw.split('\n')
		var lastNonBlank = -1
		for (i in lines.indices.reversed()) {
			if (lines[i].isNotBlank()) { lastNonBlank = i; break }
		}
		if (lastNonBlank < 0) return Extracted(raw, null)
		val line = lines[lastNonBlank].trim()
		if (!line.startsWith(TOKEN)) return Extracted(raw, null)
		val candidate = line.removePrefix(TOKEN)
			.trim()
			.trim('"', '\'', '`', '“', '”', '‘', '’')
			.trim().trimEnd('。', '.', '，', ',')
		if (candidate.isEmpty() || candidate.length > MAX_TITLE_CHARS) {
			return Extracted(raw, null)
		}
		val kept = lines.toMutableList()
		// Drop the marker line and the blank separator the model put before it;
		// nothing else moves.
		kept.removeAt(lastNonBlank)
		while (kept.isNotEmpty() && kept.last().isBlank()) kept.removeAt(kept.lastIndex)
		return Extracted(kept.joinToString("\n").trimEnd(), candidate)
	}
}