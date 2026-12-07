package com.inhuman.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The composer's mark edit is a pure function, so it is pinned here rather than
 * through a device: what a chip does to the text and to the selection is the
 * whole feature. Plain text stays plain when it is not marked, marking trims
 * the selected span, the same chip is a toggle, and a different kind nests
 * instead of stripping what is already there.
 */
class SceneInputMarksTest {

	private fun mark(
		text: String,
		start: Int,
		end: Int,
		kind: MarkKind,
	): MarkResult = applyMark(text, start, end, kind)

	@Test
	fun `a plain selection is wrapped in the chosen kind`() {
		val line = mark("hello", 0, 5, MarkKind.Line)
		assertEquals("「hello」", line.text)
		assertEquals(0, line.selectionStart)
		assertEquals(7, line.selectionEnd)

		val action = mark("hello", 0, 5, MarkKind.Action)
		assertEquals("（hello）", action.text)

		val director = mark("hello", 0, 5, MarkKind.Director)
		assertEquals("【导演：hello】", director.text)
		assertEquals(0, director.selectionStart)
		assertEquals(10, director.selectionEnd)
	}

	@Test
	fun `a selection in the middle wraps only that span`() {
		val result = mark("她笑了", 1, 3, MarkKind.Action)
		assertEquals("她（笑了）", result.text)
		// The wrapped span is selected afterwards, so the same chip toggles it
		// and a different chip nests around it.
		assertEquals(1, result.selectionStart)
		assertEquals(5, result.selectionEnd)
	}

	@Test
	fun `the same chip twice removes the wrapper instead of nesting it`() {
		val wrapped = mark("你好", 0, 2, MarkKind.Line)
		val back = mark(wrapped.text, wrapped.selectionStart, wrapped.selectionEnd, MarkKind.Line)
		assertEquals("你好", back.text)
		assertEquals(0, back.selectionStart)
		assertEquals(2, back.selectionEnd)
	}

	@Test
	fun `selecting only the content toggles the wrapper off`() {
		val wrapped = mark("你好", 0, 2, MarkKind.Director)
		// "【导演：" is four characters; the content starts after it.
		val back = mark(wrapped.text, 4, 6, MarkKind.Director)
		assertEquals("你好", back.text)
		assertEquals(0, back.selectionStart)
		assertEquals(2, back.selectionEnd)
	}

	@Test
	fun `a different kind nests and keeps the existing wrapper`() {
		val line = "「点头」"
		val nested = mark(line, 0, line.length, MarkKind.Action)
		assertEquals("（「点头」）", nested.text)

		val action = mark("（点头）", 0, 4, MarkKind.Line)
		assertEquals("「（点头）」", action.text)
	}

	@Test
	fun `whitespace around the selection stays outside the wrapper`() {
		val result = mark("  你好  ", 0, 6, MarkKind.Line)
		assertEquals("  「你好」  ", result.text)
		assertEquals(2, result.selectionStart)
		assertEquals(6, result.selectionEnd)

		// Whitespace *inside* the selected range but outside the words is also
		// left outside: the wrapper hugs the words, not the selection.
		val selectedSpaces = mark(" 你好 ", 0, 4, MarkKind.Line)
		assertEquals(" 「你好」 ", selectedSpaces.text)
		assertEquals(1, selectedSpaces.selectionStart)
		assertEquals(5, selectedSpaces.selectionEnd)
	}

	@Test
	fun `full width punctuation in the middle is untouched`() {
		val result = mark("你好，世界！", 3, 5, MarkKind.Director)
		assertEquals("你好，【导演：世界】！", result.text)
		assertEquals(3, result.selectionStart)
		assertEquals(10, result.selectionEnd)
	}

	@Test
	fun `an empty or blank selection changes nothing`() {
		assertEquals(MarkResult("hello", 2, 2), mark("hello", 2, 2, MarkKind.Line))
		assertEquals(MarkResult("", 0, 0), mark("", 0, 0, MarkKind.Line))
		val blank = mark("你好  世界", 2, 4, MarkKind.Action)
		assertEquals("你好  世界", blank.text)
	}

	@Test
	fun `a reversed range is normalised`() {
		val result = mark("hello", 4, 2, MarkKind.Action)
		assertEquals("he（ll）o", result.text)
		assertEquals(2, result.selectionStart)
		assertEquals(6, result.selectionEnd)
	}

	@Test
	fun `an out of range selection is clamped to the text`() {
		assertEquals("「hello」", mark("hello", -5, 99, MarkKind.Line).text)
		assertEquals("he「llo」", mark("hello", 2, 99, MarkKind.Line).text)
	}

	@Test
	fun `clear removes a line wrapper selected as a whole`() {
		val result = clearMark("「你好」", 0, 4)
		assertEquals("你好", result.text)
		assertEquals(0, result.selectionStart)
		assertEquals(2, result.selectionEnd)
	}

	@Test
	fun `clear removes an action wrapper and a director wrapper`() {
		assertEquals("点头", clearMark("（点头）", 0, 4).text)
		assertEquals("安静", clearMark("【导演：安静】", 0, 7).text)
	}

	@Test
	fun `clear works when only the wrapped content is selected`() {
		val result = clearMark("「你好」", 1, 3)
		assertEquals("你好", result.text)
		assertEquals(0, result.selectionStart)
		assertEquals(2, result.selectionEnd)
	}

	@Test
	fun `clear peels the innermost wrapper first`() {
		val nested = "「（点头）」"
		val first = clearMark(nested, 0, nested.length)
		assertEquals("「点头」", first.text)
		val second = clearMark(first.text, first.selectionStart, first.selectionEnd)
		assertEquals("点头", second.text)
	}

	@Test
	fun `clear keeps text outside the wrapper selected`() {
		val text = "前面「你好」后面"
		val result = clearMark(text, 0, text.length)
		assertEquals("前面你好后面", result.text)
		assertEquals(0, result.selectionStart)
		assertEquals(6, result.selectionEnd)
	}

	@Test
	fun `clear on unmarked text changes nothing`() {
		assertEquals(MarkResult("hello", 0, 5), clearMark("hello", 0, 5))
		assertEquals(MarkResult("hello", 2, 2), clearMark("hello", 2, 2))
	}

	@Test
	fun `the applied result round-trips through the same toggle`() {
		// Every kind must be exactly its own toggle target, including the
		// director mark whose delimiters differ in length.
		for (kind in MarkKind.entries) {
			val wrapped = mark("一句台词", 0, 4, kind)
			val back = mark(wrapped.text, wrapped.selectionStart, wrapped.selectionEnd, kind)
			assertEquals("$kind round trip", "一句台词", back.text)
		}
	}

	@Test
	fun `a caret opens an empty pair and leaves the caret inside`() {
		val line = applyMarkAtCursor("你好", 2, MarkKind.Line)
		assertEquals("你好「」", line.text)
		// The caret is between 「 and 」, so the next keystrokes are marked.
		assertEquals(3, line.selectionStart)
		assertEquals(3, line.selectionEnd)

		val action = applyMarkAtCursor("ab", 1, MarkKind.Action)
		assertEquals("a（）b", action.text)
		assertEquals(2, action.selectionStart)

		val director = applyMarkAtCursor("", 0, MarkKind.Director)
		assertEquals("【导演：】", director.text)
		// "【导演：" is four characters; the caret sits before 】.
		assertEquals(4, director.selectionStart)
		assertEquals(4, director.selectionEnd)
	}

	@Test
	fun `a caret inside the empty pair removes it`() {
		val opened = applyMarkAtCursor("x", 1, MarkKind.Line)
		val closed = applyMarkAtCursor(opened.text, opened.selectionStart, MarkKind.Line)
		assertEquals("x", closed.text)
		assertEquals(1, closed.selectionStart)
	}

	@Test
	fun `a caret inside a filled pair opens a new pair instead of stripping it`() {
		val result = applyMarkAtCursor("「你好」", 2, MarkKind.Line)
		assertEquals("「你「」好」", result.text)
	}

	@Test
	fun `clear at a caret removes the innermost wrapper`() {
		val cleared = clearMark("「你好」", 2, 2)
		assertEquals("你好", cleared.text)
		// The caret keeps its place inside the content.
		assertEquals(1, cleared.selectionStart)
		assertEquals(1, cleared.selectionEnd)

		val nested = clearMark("「（点头）」", 3, 3)
		assertEquals("「点头」", nested.text)

		// A caret outside every wrapper changes nothing.
		assertEquals(MarkResult("hi", 1, 1), clearMark("hi", 1, 1))
	}

	@Test
	fun `insertion at an out of range caret is clamped`() {
		assertEquals("ab「」", applyMarkAtCursor("ab", 99, MarkKind.Line).text)
		assertEquals("「」ab", applyMarkAtCursor("ab", -1, MarkKind.Line).text)
	}
}
