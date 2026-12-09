package com.inhuman.ui.page

/**
 * Split a reply for the printed page's illuminated initial.
 *
 * A real drop cap needs the paragraph to wrap around the letter, which Compose
 * text does not do. The page uses the older shape instead: a raised initial in
 * the margin beside the first paragraph, with the rest of the reply back to the
 * full measure. That is a printed-page gesture without pretending to a kinds of
 * text layout the renderer cannot honour.
 *
 * Only a plain first paragraph qualifies. A heading, a list, a quote, a table,
 * a fence or an image link is structure, and putting a giant letter in front of
 * it would fight the thing the author wrote.
 */
object PageDropCap {

	data class Split(val initial: String, val firstRest: String, val rest: String)

	fun split(text: String): Split? {
		val trimmed = text.trimStart()
		if (trimmed.length < 80) return null
		val firstChar = trimmed.first()
		if (firstChar.isWhitespace() || firstChar.isDigit()) return null
		if (firstChar in "-*_#>`|![({") return null
		val firstBreak = trimmed.indexOf('\n').let { if (it < 0) trimmed.length else it }
		val firstParagraph = trimmed.substring(0, firstBreak).trim()
		if (firstParagraph.length < 40) return null
		// Markdown structure in the first paragraph means it is not prose.
		val markers = listOf("**", "__", "```", "![", "](", "<", "|", "> ", "- ", "* ", "#")
		if (markers.any { firstParagraph.contains(it) }) return null
		val initial = firstChar.toString()
		val firstRest = firstParagraph.substring(1).trimStart()
		val rest = if (firstBreak < trimmed.length) trimmed.substring(firstBreak + 1).trimStart() else ""
		return Split(initial = initial, firstRest = firstRest, rest = rest)
	}
}