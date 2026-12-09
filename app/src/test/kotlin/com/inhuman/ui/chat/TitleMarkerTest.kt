package com.inhuman.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TitleMarkerTest {

	@Test
	fun `a trailing title line names the conversation and leaves the answer`() {
		val out = TitleMarker.extract("海水的蓝来自吸收。\n\n@@title: 海水为什么是蓝的")
		assertEquals("海水的蓝来自吸收。", out.text)
		assertEquals("海水为什么是蓝的", out.title)
	}

	@Test
	fun `a marker in the middle is not a title`() {
		val raw = "@@title: 不是标题\n正文继续\n第二行"
		val out = TitleMarker.extract(raw)
		assertEquals(raw, out.text)
		assertNull(out.title)
	}

	@Test
	fun `quotes and trailing punctuation are removed from the title`() {
		val out = TitleMarker.extract("正文\n@@title: “标题。”")
		assertEquals("标题", out.title)
	}

	@Test
	fun `an over-long title is ignored rather than truncating the answer`() {
		val raw = "正文\n@@title: " + "长".repeat(41)
		val out = TitleMarker.extract(raw)
		assertEquals(raw, out.text)
		assertNull(out.title)
	}

	@Test
	fun `an empty title is ignored`() {
		val raw = "正文\n@@title:   "
		assertNull(TitleMarker.extract(raw).title)
	}
}