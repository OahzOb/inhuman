package com.inhuman.core.data

import org.junit.Assert.assertEquals
import org.junit.Test

/** The first-message title is a label: cleaned, sentence-aware, deterministic. */
class AutoTitleTest {

	@Test
	fun `urls and tool prose do not become the title`() {
		assertEquals(
			"Use the web_fetch_local tool to fetch",
			autoTitleFrom("Use the web_fetch_local tool to fetch https://example.com/very/long/path"),
		)
	}

	@Test
	fun `a fenced block is not a title`() {
		assertEquals(
			"Make this pass",
			autoTitleFrom("```kotlin\nval x = 1\n```\nMake this pass"),
		)
	}

	@Test
	fun `inline code keeps its subject`() {
		assertEquals("Fix SessionWorkspace.resolve", autoTitleFrom("Fix `SessionWorkspace.resolve`"))
	}

	@Test
	fun `markdown markers are stripped`() {
		assertEquals("Notes", autoTitleFrom("## Notes"))
		assertEquals("first", autoTitleFrom("- first"))
		assertEquals("quoted", autoTitleFrom("> quoted"))
	}

	@Test
	fun `a sentence ending near the budget wins`() {
		assertEquals("帮我把这段翻译成英文", autoTitleFrom("帮我把这段翻译成英文。后面的内容不要"))
	}

	@Test
	fun `cjk without spaces cuts on the character budget`() {
		val title = autoTitleFrom("一二三四五六七八九十一二三四五六七八九十一二三四五六七八九十一二三四五六七八九十结束")
		assertEquals(41, title.length)
		assertEquals("…", title.last().toString())
	}

	@Test
	fun `links keep their label`() {
		assertEquals("read the docs", autoTitleFrom("read the [docs](https://example.com)"))
	}

	@Test
	fun `blank or code-only input gives nothing`() {
		assertEquals("", autoTitleFrom("   "))
		assertEquals("", autoTitleFrom("```\ncode\n```"))
	}
}