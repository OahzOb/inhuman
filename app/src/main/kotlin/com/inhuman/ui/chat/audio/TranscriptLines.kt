package com.inhuman.ui.chat.audio

/**
 * Turns the engine's per-token output into numbered lines.
 *
 * ## Why lines and not one blob
 *
 * The user selects a *line range* to cut ("from 12 to 45"), and a numbered row
 * is unambiguous even when the recognition is wrong: a mangled word still has
 * a number. That is the same reason `edit_audio` takes milliseconds rather than
 * a sentence -- the transcript is a map to the timeline, not an edit command.
 *
 * A new line starts at punctuation, after a pause, or when the row would get
 * too long to read. The line's times are the first and last token's times, so a
 * line range maps to a span the cutter can use directly.
 */
object TranscriptLines {

	/**
	 * Beyond this a line stops reading as a line. 32 rather than 60 because the
	 * row is a selection target: a 60-character row spans 15-20 seconds of
	 * speech, and the user is picking a range to cut.
	 */
	const val LINE_MAX_CHARS = 32

	/** A pause this long is a natural line break in speech. */
	const val LINE_GAP_MS = 800L

	private val PUNCTUATION = charArrayOf(
		'。', '，', '！', '？', '；', '、', '：', '…', '—', '「', '」', '（', '）',
		'.', ',', '!', '?', ';', ':', '"', '\'',
	)

	private val SKIP = setOf(
		"<unk>", "<s>", "</s>", "<pad>", "<blank>", "<sil>", "▁", "⁇", "<0x0>",
	)

	fun fromTokens(tokens: List<AsrToken>): List<TranscriptLine> {
		val lines = ArrayList<TranscriptLine>()
		val text = StringBuilder()
		var startMs = -1L
		var endMs = -1L
		var previousEndMs = -1L

		fun flush() {
			if (text.isNotBlank()) {
				lines.add(TranscriptLine(lines.size + 1, startMs, endMs, text.toString().trim()))
			}
			text.setLength(0)
			startMs = -1L
			endMs = -1L
		}

		for (token in tokens) {
			val piece = clean(token.text)
			if (piece.isEmpty()) continue
			val longEnough = text.length + piece.length > LINE_MAX_CHARS
			val pause = previousEndMs >= 0 && token.startMs - previousEndMs > LINE_GAP_MS
			val punctuated = text.isNotEmpty() && endsWithPunctuation(text)
			if (text.isNotEmpty() && (longEnough || pause || punctuated)) flush()
			if (startMs < 0) startMs = token.startMs
			endMs = maxOf(endMs, token.endMs)
			previousEndMs = token.endMs
			text.append(piece)
		}
		flush()
		return lines
	}

	/** One token's text, without the sentencepiece markers or the special tokens. */
	fun clean(raw: String): String {
		// This pack is Chinese: a word-start marker carries no spacing the text
		// needs, so dropping it cannot glue two words together.
		val trimmed = raw.replace("▁", "")
		if (trimmed.trim() in SKIP) return ""
		val text = trimmed.replace("@@", "").filter { character ->
			// Control characters and unpaired replacement marks carry no meaning.
			!character.isISOControl()
		}
		return if (text.trim().isBlank() || text.trim() in SKIP) "" else text
	}

	private fun endsWithPunctuation(text: StringBuilder): Boolean {
		if (text.isEmpty()) return false
		val last = text[text.length - 1]
		return PUNCTUATION.any { it == last }
	}
}
