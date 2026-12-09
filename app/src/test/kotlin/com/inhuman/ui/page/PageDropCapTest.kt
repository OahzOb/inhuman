package com.inhuman.ui.page

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PageDropCapTest {

	@Test
	fun `plain prose is split into initial, first paragraph and rest`() {
		val text = "海水的蓝色来自吸收。红波长最先被水分子吸收，剩下的蓝光被散射回观察者。" +
			"这是一个足够长的段落，用来满足首字下沉的最小长度，也让整段文字超过八十个字符。" +
			"\n\n下一段恢复全栏。"
		val split = PageDropCap.split(text)
		assertEquals("海", split?.initial)
		assertEquals(
			"水的蓝色来自吸收。红波长最先被水分子吸收，剩下的蓝光被散射回观察者。" +
				"这是一个足够长的段落，用来满足首字下沉的最小长度，也让整段文字超过八十个字符。",
			split?.firstRest,
		)
		assertEquals("下一段恢复全栏。", split?.rest)
	}

	@Test
	fun `markdown structure disables the initial`() {
		assertNull(PageDropCap.split("## 标题\n\n" + "正文".repeat(60)))
		assertNull(PageDropCap.split("- 列表项\n\n" + "正文".repeat(60)))
		assertNull(PageDropCap.split("![图](art/x.png)\n\n" + "正文".repeat(60)))
	}

	@Test
	fun `a short reply has no initial`() {
		assertNull(PageDropCap.split("好的。"))
	}
}