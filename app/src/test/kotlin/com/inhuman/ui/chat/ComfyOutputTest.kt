package com.inhuman.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Where a generated image lands.
 *
 * The model may name the path now, and a batch is several images from one call,
 * so the naming rules decide whether a batch overwrites itself. These cases are
 * the four ways that can go wrong: a missing suffix, a repeated name, a count
 * outside the budget, and an absolute-looking path.
 */
class ComfyOutputTest {

	private val stamp = 1_765_000_000_000L

	@Test
	fun `the default is the directory every build has written to`() {
		assertEquals(
			"generated/comfy/image-$stamp-1.png",
			ComfyOutput.path(null, index = 0, count = 1, extension = "png", stamp = stamp),
		)
		assertEquals(
			"generated/comfy/image-$stamp-3.webp",
			ComfyOutput.path("", index = 2, count = 3, extension = "webp", stamp = stamp),
		)
	}

	@Test
	fun `a requested path gets the image suffix, and keeps a matching one`() {
		assertEquals(
			"art/fox.png",
			ComfyOutput.path("art/fox", 0, 1, "png", stamp),
		)
		assertEquals(
			"art/fox.png",
			ComfyOutput.path("art/fox.png", 0, 1, "png", stamp),
		)
		assertEquals(
			"art/fox.webp",
			ComfyOutput.path("art/fox.png", 0, 1, "webp", stamp),
		)
	}

	@Test
	fun `a batch cannot overwrite itself`() {
		val names = (0..3).map { ComfyOutput.path("art/fox.png", it, 4, "png", stamp) }
		assertEquals(
			listOf("art/fox-1.png", "art/fox-2.png", "art/fox-3.png", "art/fox-4.png"),
			names,
		)
		assertEquals(4, names.distinct().size)
	}

	@Test
	fun `an absolute-looking path is made relative rather than refused`() {
		// The workspace resolver is the thing that refuses an escape; trimming the
		// leading slash keeps a paste from a file manager useful.
		assertEquals(
			"pics/a.png",
			ComfyOutput.path("/pics/a.png", 0, 1, "png", stamp),
		)
	}

	@Test
	fun `the count is clamped to what one call may ask for`() {
		assertEquals(1, ComfyOutput.count(null))
		assertEquals(1, ComfyOutput.count(0))
		assertEquals(1, ComfyOutput.count(-3))
		assertEquals(2, ComfyOutput.count(2))
		assertEquals(ComfyOutput.MAX_COUNT, ComfyOutput.count(99))
	}

	@Test
	fun `an unknown extension falls back to png`() {
		assertEquals("art/x.png", ComfyOutput.path("art/x", 0, 1, "bmp", stamp))
	}
}
