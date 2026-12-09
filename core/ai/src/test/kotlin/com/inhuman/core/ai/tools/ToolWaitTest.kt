package com.inhuman.core.ai.tools

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The primitive that lets a tool wait instead of the model polling.
 *
 * Two properties carry the design, and both are asserted here: it returns **as soon
 * as the job is done** (a timeout is an upper bound, not a duration), and a timeout
 * still carries a real observation instead of a bare failure.
 */
class ToolWaitTest {

	@Test
	fun `a missing timeout is the default`() {
		assertEquals(ToolWait.DEFAULT_SECONDS, ToolWait.seconds(null))
	}

	@Test
	fun `a small timeout is raised and a large one capped`() {
		assertEquals(ToolWait.MIN_SECONDS, ToolWait.seconds(1))
		assertEquals(ToolWait.MAX_SECONDS, ToolWait.seconds(99_999))
		assertEquals(240_000L, ToolWait.millis(240))
	}

	@Test
	fun `it returns as soon as the job is done, not when the timeout ends`() {
		var calls = 0
		val result = runBlocking {
			ToolWait.until(
				timeoutSeconds = 300,
				intervalMillis = 1,
				probe = { ++calls },
				done = { it >= 3 },
			)
		}
		assertEquals(3, result)
		assertEquals("must stop probing once done", 3, calls)
	}

	@Test
	fun `a timeout returns the last observation, not a failure`() {
		var clock = 0L
		var calls = 0
		val result = runBlocking {
			ToolWait.until(
				timeoutSeconds = 5,
				intervalMillis = 1,
				probe = { "step ${++calls}" },
				done = { false },
				// every probe jumps a second: five of them run out the budget.
				now = { clock.also { clock += 1000 } },
			)
		}
		assertTrue("the last answer must survive the timeout: $result", result.startsWith("step "))
		assertTrue("it must have probed more than once", calls > 1)
	}

	@Test
	fun `a probe that throws counts as not done`() {
		var calls = 0
		val result = runBlocking {
			ToolWait.until(
				timeoutSeconds = 5,
				intervalMillis = 1,
				probe = {
					calls++
					if (calls < 3) error("network hiccup") else "ready"
				},
				done = { it == "ready" },
			)
		}
		assertEquals("ready", result)
	}

	@Test
	fun `a timeout says what is still happening and invites another call`() {
		val message = ToolWait.timeoutMessage("Job abc", 180, "it is still queued at position 2")
		assertTrue(message, message.contains("still running after 180s"))
		assertTrue(message, message.contains("position 2"))
		assertTrue(message, message.contains("Call again with a larger timeout"))
	}

	@Test
	fun `a timeout without detail still reads as progress, not error`() {
		val message = ToolWait.timeoutMessage("Video task x", 60)
		assertTrue(message, !message.contains("failed"))
		assertTrue(message, message.contains("keeps going"))
	}
}
