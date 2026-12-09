package com.inhuman.core.ai.provider.comfy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Reading the server's queue, and deciding what a cancel is allowed to do.
 *
 * The decision matters more than the parsing: `/interrupt` stops whatever is
 * running, so a cancel of somebody else's job would be a bug that looks like
 * "the render vanished". These tests pin that only a **queued** id is deleted by
 * id, and only an id the server reports as **running** may interrupt.
 */
class ComfyQueueTest {

	private fun payload(running: List<String>, pending: List<String>): String {
		fun item(id: String) = """[3,"$id",{},{},"{}"]"""
		return """
			{"queue_running":[${running.joinToString(",") { item(it) }}],
			 "queue_pending":[${pending.joinToString(",") { item(it) }}]}
		""".trimIndent()
	}

	@Test
	fun `ids come out of the item arrays in order`() {
		val queue = ComfyQueueCodec.parse(payload(listOf("a"), listOf("b", "c")))
		assertEquals(ComfyQueue(running = listOf("a"), pending = listOf("b", "c")), queue)
	}

	@Test
	fun `position is zero while running and one-based in the queue`() {
		val queue = ComfyQueue(running = listOf("a"), pending = listOf("b", "c"))
		assertEquals(0, queue.position("a"))
		assertEquals(1, queue.position("b"))
		assertEquals(2, queue.position("c"))
		assertNull(queue.position("elsewhere"))
	}

	@Test
	fun `a queued job is deleted, never interrupted`() {
		val queue = ComfyQueue(running = listOf("someone-else"), pending = listOf("ours"))
		assertEquals(ComfyCancelPlan.DeleteQueued, ComfyQueueCodec.cancelPlan(queue, "ours"))
	}

	@Test
	fun `a running job of ours may interrupt`() {
		val queue = ComfyQueue(running = listOf("ours"), pending = emptyList())
		assertEquals(ComfyCancelPlan.InterruptRunning, ComfyQueueCodec.cancelPlan(queue, "ours"))
	}

	@Test
	fun `an unknown id is not cancelled at all`() {
		val queue = ComfyQueue(running = listOf("a"), pending = listOf("b"))
		assertEquals(ComfyCancelPlan.NotFound, ComfyQueueCodec.cancelPlan(queue, "zzz"))
	}

	@Test
	fun `rubbish is not a queue`() {
		assertNull(ComfyQueueCodec.parse("not json"))
		assertNull(ComfyQueueCodec.parse("""{"something":"else"}"""))
	}

	@Test
	fun `an empty queue parses and reports itself empty`() {
		val queue = ComfyQueueCodec.parse("""{"queue_running":[],"queue_pending":[]}""")
		assertTrue(queue?.isEmpty == true)
	}
}
