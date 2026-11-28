package com.inhuman.ui.chat.audio

/**
 * Splits one recognised span's text into small timed pieces.
 *
 * ## Why this exists
 *
 * The recognizer's own segmentation (endpoint detection) gives a whole
 * utterance and its start/end times, so the text is exactly right -- unlike the
 * per-token `tokens` array, which for this byte-level BPE pack is vocabulary
 * syntax rather than text. What it does not give is a time inside the span.
 *
 * A row of 15-30 characters is what a person can point at ("keep from this row
 * to that row"), and filling that row's time proportionally inside an utterance
 * keeps the error below a second for a typical sentence, which a cut then snaps
 * out of with the silence map. Chunking also prefers to break at punctuation so
 * a row does not end mid-phrase.
 */
object SegmentSlicer {

	/** Preferred row width; the endpoint spans are usually 1-10 s of speech. */
	const val MAX_CHARS = 18

	private val BREAKS = charArrayOf(
		'。', '，', '！', '？', '；', '、', '：', '…', '—',
		'.', ',', '!', '?', ';', ':',
	)

	fun slice(text: String, startMs: Long, endMs: Long, maxChars: Int = MAX_CHARS): List<AsrToken> {
		val trimmed = text.trim()
		if (trimmed.isEmpty()) return emptyList()
		if (trimmed.length <= maxChars) {
			return listOf(AsrToken(trimmed, startMs, maxOf(endMs, startMs + 20)))
		}
		val span = maxOf(endMs - startMs, trimmed.length * 20L)
		val pieces = ArrayList<String>()
		var cursor = 0
		while (cursor < trimmed.length) {
			var end = minOf(cursor + maxChars, trimmed.length)
			if (end < trimmed.length) {
				// Back up to just after the last punctuation inside the window.
				for (index in end - 1 downTo cursor + 1) {
					if (trimmed[index] in BREAKS) {
						end = index + 1
						break
					}
				}
			}
			pieces.add(trimmed.substring(cursor, end))
			cursor = end
		}
		val out = ArrayList<AsrToken>(pieces.size)
		var consumed = 0
		for (piece in pieces) {
			val pieceStart = startMs + span * consumed / trimmed.length
			consumed += piece.length
			val pieceEnd = startMs + span * consumed / trimmed.length
			out.add(AsrToken(piece, pieceStart, maxOf(pieceEnd, pieceStart + 20)))
		}
		return out
	}
}
