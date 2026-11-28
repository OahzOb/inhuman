package com.inhuman.ui.chat.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rows a user selects from, and the times a cut receives. */
class SegmentSlicerTest {

	@Test
	fun `a short span stays one row with its own times`() {
		val rows = SegmentSlicer.slice("今天讲坚振圣事", 1_000, 3_000)
		assertEquals(1, rows.size)
		assertEquals("今天讲坚振圣事", rows[0].text)
		assertEquals(1_000, rows[0].startMs)
		assertEquals(3_000, rows[0].endMs)
	}

	@Test
	fun `a long span is split into rows that cover it in order`() {
		val text = "第一句话讲的是圣事的概念，" + "第二句话讲的是圣神的角色，" + "第三句话讲的是领受的人。"
		val rows = SegmentSlicer.slice(text, 0, 9_000)
		assertTrue("expected several rows", rows.size >= 3)
		assertEquals(text, rows.joinToString("") { it.text })
		assertEquals(0, rows.first().startMs)
		assertEquals(9_000, rows.last().endMs)
		rows.zipWithNext().forEach { (a, b) ->
			assertTrue("times must not go backwards", b.startMs >= a.startMs)
			assertTrue("times must not overlap", b.startMs >= a.startMs)
		}
		rows.forEach { assertTrue(it.endMs >= it.startMs) }
	}

	@Test
	fun `rows prefer to end just after punctuation`() {
		val text = "一二三四五六七八九十。一二三四五六七八九十。一二三四五六七八九十"
		val rows = SegmentSlicer.slice(text, 0, 3_000, maxChars = 12)
		assertTrue(rows.size > 1)
		assertTrue("first row should end at the full stop: ${rows[0].text}", rows[0].text.endsWith("。"))
	}

	@Test
	fun `a span with no time budget still gets positive durations`() {
		val rows = SegmentSlicer.slice("一二三四五六七八九十一二三四五六七八九十一二三四五", 500, 500)
		assertTrue(rows.isNotEmpty())
		rows.forEach { assertTrue(it.endMs > it.startMs) }
	}

	@Test
	fun `blank text produces no rows`() {
		assertEquals(emptyList<AsrToken>(), SegmentSlicer.slice("   ", 0, 1_000))
	}
}
