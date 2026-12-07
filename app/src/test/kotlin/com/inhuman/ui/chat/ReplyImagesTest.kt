package com.inhuman.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Which image links a reply may draw.
 *
 * The rule is narrow on purpose: the app draws a **workspace file**, never a
 * URL, so an answer that writes `![](https://…)` stays a link and the
 * transcript never becomes a network client. These cases are the whole fence.
 */
class ReplyImagesTest {

	@Test
	fun `a workspace path is drawn`() {
		val text = "Here it is:\n\n![](generated/comfy/1720000000000.png)\n"
		assertEquals(listOf("generated/comfy/1720000000000.png"), ReplyImages.paths(text))
	}

	@Test
	fun `a URL is not, even an image one`() {
		assertTrue(ReplyImages.paths("![](https://example.test/x.png)").isEmpty())
		assertTrue(ReplyImages.paths("![](data:image/png;base64,AAAA)").isEmpty())
	}

	@Test
	fun `traversal and absolute paths are refused`() {
		assertFalse(ReplyImages.isWorkspaceImage("../../etc/passwd.png"))
		assertFalse(ReplyImages.isWorkspaceImage("/sdcard/x.png"))
		assertTrue(ReplyImages.paths("![](../x.png)").isEmpty())
	}

	@Test
	fun `only image suffixes count`() {
		assertFalse(ReplyImages.isWorkspaceImage("notes.txt"))
		assertFalse(ReplyImages.isWorkspaceImage("archive.png.zip"))
		assertTrue(ReplyImages.isWorkspaceImage("shot.JPG"))
		assertTrue(ReplyImages.isWorkspaceImage("a/b/c.WebP?x=1"))
	}

	@Test
	fun `what the cap leaves out is reported, not hidden`() {
		// Eleven images in one reply is what a batch ask produces. Four of them
		// used to be drawn and the rest became un-clickable placeholders, which
		// reads as "the images were lost" -- so the count is surfaced instead.
		val eleven = (1..11).joinToString("\n") { "![](generated/$it.png)" }
		assertEquals(0, ReplyImages.omitted(eleven))
		val many = (1..(ReplyImages.MAX_IMAGES + 7)).joinToString("\n") {
			"![](generated/$it.png)"
		}
		assertEquals(7, ReplyImages.omitted(many))
	}

	@Test
	fun `duplicates collapse and the count is capped`() {
		val text = (1..(ReplyImages.MAX_IMAGES + 5)).joinToString("\n") {
			"![](generated/$it.png)"
		} + "\n![](generated/1.png)"
		val paths = ReplyImages.paths(text)
		assertEquals(ReplyImages.MAX_IMAGES, paths.size)
		assertEquals(paths.distinct(), paths)
	}

	@Test
	fun `a tool result names the image it saved`() {
		val result = "Generated image saved at generated/comfy/1720000000000.png " +
			"(832×1216, 8.2 s, recipe wai-portrait, seed 42)."
		assertEquals("generated/comfy/1720000000000.png", ReplyImages.pathInResult(result))
	}

	@Test
	fun `a result with no image has nothing to show`() {
		assertNull(ReplyImages.pathInResult("Deleted demo/notes.txt"))
		assertNull(ReplyImages.pathInResult("saved at generated/report.pdf"))
	}
}
