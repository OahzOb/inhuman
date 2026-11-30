package com.inhuman.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The screenplay layout's one parsing rule.
 *
 * The stage is display configuration, so this is deliberately a paint-time
 * convention rather than a stored field: the stored reply keeps the `Name:`
 * line the model wrote. The rule is a pure function so it can be pinned without
 * a device -- the visible risk is that a time or a sentence gets mistaken for a
 * speaker.
 */
class ScreenplayCueTest {

	@Test
	fun `a Chinese full-width cue is a speaker`() {
		val cue = screenplayCue("沈砚：你迟到了。")

		assertEquals("沈砚", cue?.name)
		assertEquals("沈砚：".length, cue?.nameChars)
	}

	@Test
	fun `an ASCII cue is a speaker`() {
		val cue = screenplayCue("Aria: You again?")

		assertEquals("Aria", cue?.name)
		assertEquals("Aria: ".length, cue?.nameChars)
	}

	@Test
	fun `a cue with no line after it is still a cue`() {
		assertEquals("沈砚", screenplayCue("沈砚：")?.name)
	}

	@Test
	fun `a time is not a speaker`() {
		assertNull(screenplayCue("10:30 门开了。"))
	}

	@Test
	fun `prose without a colon is a stage direction`() {
		assertNull(screenplayCue("雨声在瓦檐上碎成一片。"))
		assertNull(screenplayCue("\"You are late,\" she says."))
	}

	@Test
	fun `a name over the cue limit is prose`() {
		val long = "名".repeat(13)
		assertNull(screenplayCue("${long}：台词"))
	}
}
