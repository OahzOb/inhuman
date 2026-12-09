package com.inhuman.ui.page

import org.junit.Assert.assertEquals
import org.junit.Test

class ConsoleMeterTest {

	@Test
	fun `a fraction becomes an eight cell meter and a percent`() {
		assertEquals("[████░░░░] 50%", consoleMeter(0.5f))
		assertEquals("[████████] 100%", consoleMeter(1f))
		assertEquals("[░░░░░░░░] 0%", consoleMeter(0f))
	}

	@Test
	fun `an unknown fraction is dots, never zero`() {
		assertEquals("[········] --", consoleMeter(null))
	}

	@Test
	fun `values outside zero one are clamped`() {
		assertEquals("[████████] 100%", consoleMeter(2f))
		assertEquals("[░░░░░░░░] 0%", consoleMeter(-1f))
	}
}