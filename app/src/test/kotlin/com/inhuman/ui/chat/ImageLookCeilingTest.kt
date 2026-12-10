package com.inhuman.ui.chat

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The read_image ceiling must fit reasoning plus an answer.
 *
 * Two real failures returned no text because the conversation thinking spent
 * all 1,500 tokens before writing a word (6,500+ characters of reasoning). The
 * PDF page reader asks for 8,000 and the scene preview for 16,384; this tool
 * returns one paragraph, so its ceiling is headroom, not a target.
 */
class ImageLookCeilingTest {

	@Test
	fun `the vision ceiling leaves room for reasoning and an answer`() {
		assertTrue(
			"read_image asks for less than the PDF page reader",
			ImageLookTool.MAX_TOKENS >= 8_000,
		)
		assertTrue(
			"the retry must raise the ceiling, not repeat it",
			ImageLookTool.RETRY_MAX_TOKENS > ImageLookTool.MAX_TOKENS,
		)
	}
}