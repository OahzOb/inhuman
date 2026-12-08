package com.inhuman.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the speed number is allowed to mean.
 *
 * A provider's completion count is the billed output and includes reasoning
 * tokens (DeepSeek's `completion_tokens_details.reasoning_tokens`, Anthropic's
 * `thinking_tokens` and Gemini's `thoughtsTokenCount` are all subsets of the
 * completion they price). The generation window, on the other hand, starts at
 * the first *visible* token. Dividing the completion by that window counted the
 * thinking tokens as if the answer had written them, so a live DeepSeek turn
 * with thinking on reported several hundred tok/s for prose that was written at
 * sixty.
 */
class UsageUiTest {

	@Test
	fun `reasoning tokens do not count as writing`() {
		// 2300 billed tokens, 2000 of them thinking, 3s of visible writing:
		// 300/3 = 100 tok/s, not 2300/3.
		val usage = UsageUi(
			completionTokens = 2300,
			reasoningTokens = 2000,
			generationMs = 3000,
		)
		assertEquals(100.0, usage.tokensPerSecond ?: -1.0, 0.01)
	}

	@Test
	fun `a reasoning-only round has no speed and is not called too short`() {
		// Nothing visible was written, so there is no writing speed to show. The
		// detail row must stay absent rather than claiming "too short": the
		// window was long, there was simply nothing to measure in it.
		val usage = UsageUi(
			completionTokens = 800,
			reasoningTokens = 800,
			generationMs = 4000,
		)
		assertNull(usage.tokensPerSecond)
		assertFalse(usage.speedWithheldForShortReply)
	}

	@Test
	fun `a short visible window is withheld`() {
		val usage = UsageUi(completionTokens = 12, reasoningTokens = 0, generationMs = 50)
		assertNull(usage.tokensPerSecond)
		assertTrue(usage.speedWithheldForShortReply)
	}

	@Test
	fun `a provider that reports no reasoning is taken at its word`() {
		// Gemini's completion already excluded thoughts before the decoder was
		// normalized, and an OpenAI-compatible server may report no detail at
		// all. Null means "no separate count", not "no reasoning", and the whole
		// completion is then the visible output.
		val usage = UsageUi(completionTokens = 200, generationMs = 2000)
		assertEquals(100.0, usage.tokensPerSecond ?: -1.0, 0.01)
	}

	@Test
	fun `a provider that miscounts cannot produce a negative speed`() {
		val usage = UsageUi(completionTokens = 10, reasoningTokens = 12, generationMs = 1000)
		assertNull(usage.tokensPerSecond)
	}
}
