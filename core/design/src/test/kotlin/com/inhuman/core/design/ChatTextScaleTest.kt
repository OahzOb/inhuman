package com.inhuman.core.design

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The transcript text steps: ordered, persisted by name, and bounded. */
class ChatTextScaleTest {

	@Test
	fun `steps are ordered and include the neutral standard`() {
		val scales = ChatTextSize.entries.map { it.scale }
		assertEquals(scales.sorted(), scales)
		assertEquals(1f, ChatTextSize.Standard.scale, 0.0001f)
		assertTrue(ChatTextSize.Small.scale < 1f)
		assertTrue(ChatTextSize.ExtraLarge.scale > 1f)
	}

	@Test
	fun `a stored name round-trips and anything else is standard`() {
		ChatTextSize.entries.forEach { size ->
			assertEquals(size, ChatTextSize.fromStored(size.name))
			assertEquals(size, ChatTextSize.fromStored(size.name.lowercase()))
		}
		assertEquals(ChatTextSize.Standard, ChatTextSize.fromStored(null))
		assertEquals(ChatTextSize.Standard, ChatTextSize.fromStored(""))
		assertEquals(ChatTextSize.Standard, ChatTextSize.fromStored("huge"))
	}

	@Test
	fun `the platform floor and ceiling still bind`() {
		// A system accessibility scale is multiplied, not replaced, and the
		// result stays inside what a transcript can lay out.
		assertEquals(1.32f, ChatTextSize.ExtraLarge.applyTo(1f), 0.0001f)
		assertEquals(3f, ChatTextSize.ExtraLarge.applyTo(3f), 0.0001f)
		assertEquals(0.5f, ChatTextSize.Small.applyTo(0.4f), 0.0001f)
	}
}