package com.inhuman.ui.page

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PageProseTest {

	@Test
	fun `plain long prose is eligible`() {
		assertTrue(pageProseEligible("海水的蓝色来自吸收。".repeat(12)))
	}

	@Test
	fun `structure is not eligible`() {
		assertFalse(pageProseEligible("## 标题\n\n" + "正文".repeat(40)))
		assertFalse(pageProseEligible("- 列表\n\n" + "正文".repeat(40)))
		assertFalse(pageProseEligible("![图](art/x.png)\n\n" + "正文".repeat(40)))
		assertFalse(pageProseEligible("```\ncode\n```\n" + "正文".repeat(40)))
	}

	@Test
	fun `short replies stay with the ordinary renderer`() {
		assertFalse(pageProseEligible("好的。"))
	}
}