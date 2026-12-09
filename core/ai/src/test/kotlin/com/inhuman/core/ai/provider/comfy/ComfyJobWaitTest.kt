package com.inhuman.core.ai.provider.comfy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * How long a waiting call blocks, and what it says when the render outlasts it.
 *
 * The bug this exists for: with no blocking wait, the model's only way to pass time
 * was to poll -- 101 `comfy_job` calls in one turn, until the tool-call cap ended it.
 * The clamp and the wording both matter: a wait that reports "failed" would make a
 * perfectly healthy render look broken.
 */
class ComfyJobWaitTest {

	@Test
	fun `a missing timeout is the default`() {
		assertEquals(ComfyJobWait.DEFAULT_SECONDS, ComfyJobWait.seconds(null))
	}

	@Test
	fun `a small timeout is raised and a large one is capped`() {
		assertEquals(ComfyJobWait.MIN_SECONDS, ComfyJobWait.seconds(1))
		assertEquals(ComfyJobWait.MAX_SECONDS, ComfyJobWait.seconds(99_999))
	}

	@Test
	fun `a sensible timeout is used as given`() {
		assertEquals(240, ComfyJobWait.seconds(240))
		assertEquals(240_000L, ComfyJobWait.millis(240))
	}

	@Test
	fun `a timeout says where the job is, not that it failed`() {
		val running = ComfyJobWait.timeoutMessage("abc", 180, 0)
		assertTrue(running, running.contains("still running after 180s"))
		assertTrue(running, running.contains("on the GPU now"))
		assertTrue("it must invite another wait", running.contains("Call wait again"))

		val queued = ComfyJobWait.timeoutMessage("abc", 60, 3)
		assertTrue(queued, queued.contains("queued at position 3"))
	}

	@Test
	fun `a job that left the queue is not called queued`() {
		val gone = ComfyJobWait.timeoutMessage("abc", 60, null)
		assertTrue(gone, !gone.contains("queued at position"))
	}
}
