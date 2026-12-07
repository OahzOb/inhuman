package com.inhuman.core.ai.provider.comfy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The websocket frames ComfyUI sends while a job runs.
 *
 * Attribution is the whole point: the stream carries every client's events, so a
 * frame for someone else's prompt must be dropped rather than shown as ours. A
 * queue of two phones hitting one ComfyUI is the ordinary case, not an edge one.
 */
class ComfyProgressTest {

	private val ours = "p1"

	@Test
	fun `the sampler's step counter becomes a percentage`() {
		val frame = """{"type":"progress","data":{"value":7,"max":28,"prompt_id":"p1"}}"""
		val progress = parseComfyProgress(frame, ours)
		assertEquals(ComfyProgress.Phase.Running, progress?.phase)
		assertEquals(7, progress?.value)
		assertEquals(28, progress?.max)
		assertEquals(25, progress?.percent)
	}

	@Test
	fun `our job starting is Running, and its null node is Finishing`() {
		assertEquals(
			ComfyProgress.Phase.Running,
			parseComfyProgress("""{"type":"executing","data":{"node":"6","prompt_id":"p1"}}""", ours)?.phase,
		)
		assertEquals(
			ComfyProgress.Phase.Finishing,
			parseComfyProgress("""{"type":"executing","data":{"node":null,"prompt_id":"p1"}}""", ours)?.phase,
		)
	}

	@Test
	fun `another client's job is ignored`() {
		assertNull(
			parseComfyProgress("""{"type":"executing","data":{"node":"6","prompt_id":"other"}}""", ours),
		)
	}

	@Test
	fun `events that are not progress are ignored`() {
		assertNull(parseComfyProgress("""{"type":"status","data":{"sid":"x"}}""", ours))
		assertNull(parseComfyProgress("""{"type":"execution_cached","data":{"nodes":["4"]}}""", ours))
		assertNull(parseComfyProgress("""{"type":"executed","data":{"node":"8"}}""", ours))
	}

	@Test
	fun `a malformed frame is ignored, not thrown`() {
		assertNull(parseComfyProgress("not json", ours))
		assertNull(parseComfyProgress("""{"type":"progress"}""", ours))
		assertNull(parseComfyProgress("""{"type":"progress","data":{"value":"x"}}""", ours))
	}

	@Test
	fun `a percentage needs a total, and a queue depth is not one`() {
		assertNull(ComfyProgress(ComfyProgress.Phase.Queued, value = 2).percent)
		assertEquals(100, ComfyProgress(ComfyProgress.Phase.Running, 28, 28).percent)
	}
}
