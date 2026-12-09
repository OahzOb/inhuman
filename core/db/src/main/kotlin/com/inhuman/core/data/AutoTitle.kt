package com.inhuman.core.data

/**
 * The title a new conversation gets from its first user message, before anyone
 * renames it.
 *
 * The old rule was `trim().replace(\s+, " ").take(48)`: on a request like "Use
 * the web_fetch_local tool to fetch https://…" the row read as a URL fragment
 * with an ellipsis, and a message that opened with a code fence put backticks
 * in the home list. A title is a label, not a preview, so the first line is
 * cleaned before it is cut: fences, inline code markers, links, bare URLs,
 * heading/list markers and blockquote prefixes are not the message.
 *
 * The cut is sentence-aware where a sentence ends near the budget and
 * word-aware for spaced scripts; scripts without spaces are cut on the
 * character budget. Every branch is deterministic -- the same message always
 * produces the same title, so a title never changes on a reload.
 */
internal fun autoTitleFrom(text: String, maxChars: Int = 40): String {
	if (maxChars <= 0) return ""
	var s = text.trim()
	if (s.isEmpty()) return ""
	// Fenced blocks are code, not a title. Drop them before anything else, so a
	// message that starts with a snippet still gets its prose as the title.
	s = s.replace(Regex("```[\\s\\S]*?```"), " ")
	// Inline code keeps its content: it is usually the subject (a file name, a
	// command) and dropping it would lose the only noun in the sentence.
	s = s.replace(Regex("`([^`]*)`"), "$1")
	s = s.replace(Regex("!?\\[([^\\]]*)]\\([^)]*\\)"), "$1")
	s = s.replace(Regex("https?://\\S+"), " ")
	// Markdown/quote markers at the start of any line, not only the first.
	s = s.replace(Regex("(?m)^\\s{0,3}(#{1,6}\\s*|[-*+]\\s+|>\\s?)"), " ")
	s = s.replace(Regex("\\s+"), " ").trim()
	if (s.isEmpty()) return ""

	// A dot is a sentence end only when whitespace follows: qualified names and
	// file names are full of dots that are not punctuation.
	var terminator = -1
	for (i in s.indices) {
		val c = s[i]
		if (c in "。！？!?" || (c == '.' && (i + 1 == s.length || s[i + 1].isWhitespace()))) {
			terminator = i
			break
		}
	}
	val sentenceCut = terminator in 4..maxChars
	val cut = when {
		// The first sentence is the best title there is. A one-character
		// "sentence" (e.g. "Hi.") is not, so it must reach a small floor.
		sentenceCut -> terminator
		s.length <= maxChars -> s.length
		else -> {
			val head = s.take(maxChars)
			val space = head.lastIndexOf(' ')
			// Only honour a word boundary when it does not throw away most of
			// the budget; otherwise cut at the character budget.
			if (space >= maxChars * 2 / 3) space else head.length
		}
	}
	val title = s.take(cut).trimEnd(' ', '\t', '，', ',', '、', ':', '：', ';', '；', '-', '—')
	if (title.isEmpty()) return ""
	return if (sentenceCut || cut >= s.length) title else "$title…"
}