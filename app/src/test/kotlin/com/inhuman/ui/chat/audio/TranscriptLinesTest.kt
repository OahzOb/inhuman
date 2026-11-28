package com.inhuman.ui.chat.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The numbered table the user selects from. Its boundaries decide what a line
 * range keeps, so they are worth pinning.
 */
class TranscriptLinesTest {

	private fun token(text: String, start: Long, end: Long = start + 100) =
		AsrToken(text, start, end)

	@Test
	fun `tokens become one line with the first and last times`() {
		val lines = TranscriptLines.fromTokens(
			listOf(token("今", 0, 100), token("天", 100, 200), token("讲", 200, 400)),
		)
		assertEquals(1, lines.size)
		assertEquals(0, lines[0].startMs)
		assertEquals(400, lines[0].endMs)
		assertEquals("今天讲", lines[0].text)
		assertEquals(1, lines[0].index)
	}

	@Test
	fun `a long pause starts a new line`() {
		val lines = TranscriptLines.fromTokens(
			listOf(
				token("第一句", 0, 500),
				token("第二句", 2_000, 2_500),
			),
		)
		assertEquals(2, lines.size)
		assertEquals("第一句", lines[0].text)
		assertEquals("第二句", lines[1].text)
		assertEquals(2, lines[1].index)
	}

	@Test
	fun `punctuation ends a line`() {
		val lines = TranscriptLines.fromTokens(
			listOf(
				token("第一句。", 0, 500),
				token("第二句", 600, 900),
			),
		)
		assertEquals(2, lines.size)
		assertEquals("第一句。", lines[0].text)
	}

	@Test
	fun `a line stops growing past the readable width`() {
		val many = (0 until 100).map { token("字", it * 100L) }
		val lines = TranscriptLines.fromTokens(many)
		assertTrue("expected more than one line", lines.size > 1)
		lines.forEach { line ->
			assertTrue("${line.text} is too long", line.text.length <= TranscriptLines.LINE_MAX_CHARS + 1)
		}
	}

	@Test
	fun `special tokens and markers never reach the text`() {
		assertEquals("", TranscriptLines.clean("<unk>"))
		assertEquals("", TranscriptLines.clean("<s>"))
		assertEquals("", TranscriptLines.clean("▁"))
		assertEquals("话", TranscriptLines.clean("▁话"))
		assertEquals("hello", TranscriptLines.clean("hello@@"))
	}

	@Test
	fun `a line made only of unusable tokens is dropped`() {
		val lines = TranscriptLines.fromTokens(
			listOf(token("<unk>", 0), token("<blank>", 100), token("好", 200)),
		)
		assertEquals(1, lines.size)
		assertEquals("好", lines[0].text)
	}

	@Test
	fun `no tokens means no lines`() {
		assertEquals(emptyList<TranscriptLine>(), TranscriptLines.fromTokens(emptyList()))
	}
}
