package com.inhuman.ui.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The console brackets against the display's own curve.
 *
 * The rule that matters: a mark closer to the edge than one corner radius is cut by the
 * hardware. That is why a fixed 9dp inset looked right on a phone and vanished into a large
 * pad's corner, so the numbers are pinned here rather than eyeballed on one screen.
 */
class ConsoleBracketTest {

	@Test
	fun `a display with no curve keeps the original inset`() {
		assertEquals(9f, ConsoleBracket.inset(basePx = 9f, radiusPx = 0f, marginPx = 4f), 0.001f)
	}

	@Test
	fun `a curved display pushes the bracket at least one radius in`() {
		// 24dp at 2x density, a plausible pad: the mark sits at 48 + 8 = 56px in.
		assertEquals(56f, ConsoleBracket.inset(basePx = 18f, radiusPx = 48f, marginPx = 8f), 0.001f)
	}

	@Test
	fun `a small curve never pulls the bracket outward`() {
		// Radius 4px with a 18px base: the base already clears it, so it stands.
		assertEquals(18f, ConsoleBracket.inset(basePx = 18f, radiusPx = 4f, marginPx = 8f), 0.001f)
	}

	@Test
	fun `the corner arc follows the radius but never eats the arm`() {
		assertEquals(48f, ConsoleBracket.arc(radiusPx = 48f, armPx = 120f, minPx = 6f), 0.001f)
		assertEquals(60f, ConsoleBracket.arc(radiusPx = 200f, armPx = 120f, minPx = 6f), 0.001f)
	}

	@Test
	fun `the top pair is drawn while it stays inside the status band`() {
		// A phone: 9dp inset at 2x = 18px, a 48px status bar. The mark does not move at all.
		assertTrue(ConsoleBracket.topFits(insetPx = 18f, statusBarPx = 48f, marginPx = 4f))
	}

	@Test
	fun `the top pair is dropped when the curve pushes it onto the title`() {
		// A large pad: 28dp inset at 2x = 56px, a 48px band. There is no y that is both inside
		// the glass curve and clear of the header, so the decorative mark goes.
		assertFalse(ConsoleBracket.topFits(insetPx = 56f, statusBarPx = 48f, marginPx = 4f))
	}

	@Test
	fun `an unknown band never suppresses the mark`() {
		assertTrue(ConsoleBracket.topFits(insetPx = 56f, statusBarPx = 0f, marginPx = 4f))
	}

	@Test
	fun `a radius below the threshold keeps the sharp L`() {
		assertEquals(0f, ConsoleBracket.arc(radiusPx = 5f, armPx = 120f, minPx = 6f), 0.001f)
	}
}
