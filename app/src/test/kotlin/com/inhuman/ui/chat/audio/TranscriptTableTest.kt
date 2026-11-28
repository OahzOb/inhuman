package com.inhuman.ui.chat.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The table a user reads and the one gesture it has to translate. */
class TranscriptTableTest {

	private fun line(index: Int, start: Long, end: Long, text: String, speaker: Int? = null) =
		TranscriptLine(index, start, end, text, speaker)

	private val lines = listOf(
		line(1, 0, 2_000, "大家好"),
		line(2, 2_000, 5_000, "今天讲坚振圣事", speaker = 2),
		line(3, 5_000, 9_000, "第一个问题是圣神的角色"),
	)

	@Test
	fun `the table is numbered and carries times and speaker ids`() {
		val text = TranscriptTable.format(lines)
		assertTrue(text.contains("  1  [00:00.000–00:02.000]  大家好"))
		assertTrue(text.contains("  2  [00:02.000–00:05.000] speaker 2  今天讲坚振圣事"))
		assertTrue("a line number is the anchor", text.contains("3 line(s)"))
	}

	@Test
	fun `a selection maps to the first line's start and the last line's end`() {
		assertEquals(AudioSpan(2_000, 9_000), TranscriptTable.spanForLines(lines, 2, 3))
		assertEquals(AudioSpan(0, 2_000), TranscriptTable.spanForLines(lines, 1, 1))
	}

	@Test
	fun `a reversed or missing selection is null, never a silently widened cut`() {
		assertNull(TranscriptTable.spanForLines(lines, 3, 2))
		assertNull(TranscriptTable.spanForLines(lines, 0, 2))
		assertNull(TranscriptTable.spanForLines(lines, 2, 99))
	}

	@Test
	fun `a quoted phrase resolves to the lines that contain it`() {
		assertEquals(listOf(2), TranscriptTable.search(lines, "坚振圣事"))
		assertEquals(listOf(2, 3), TranscriptTable.search(lines, "圣"))
		assertEquals(emptyList<Int>(), TranscriptTable.search(lines, "  "))
	}

	@Test
	fun `the cap keeps the table bounded and says what was not shown`() {
		val many = (1..5).map { line(it, (it - 1) * 1_000L, it * 1_000L, "line $it") }
		val text = TranscriptTable.format(many, cap = 2)
		assertTrue(text.contains("only the first 2 of 5"))
		assertTrue(text.contains("line 1"))
		assertTrue(!text.contains("line 3"))
	}
}
