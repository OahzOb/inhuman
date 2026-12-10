package com.inhuman.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Splitting a reply into prose and pictures.
 *
 * The renderer draws prose with the markdown library and pictures with the app's
 * own composable, because the library never called the image component slot (a
 * 625 KB log held zero traces of it). What must hold: a picture alone on a line
 * becomes its own segment in document order, a picture inside a sentence does
 * not (splitting a paragraph would break the formatting around it), and a URL
 * this app cannot read stays prose so the library renders it as a link.
 */
class ReplySegmentsTest {

	@Test
	fun `a tool result names its image wherever it saved it`() {
		// Only `generated/` used to count, so a render saved to art/, test/ or cast/
		// showed no picture in the tool row at all.
		assertEquals("art/fox.png", ReplyImages.pathInResult("- art/fox.png (832x1216) · show it with ![](art/fox.png)", ))
		assertEquals("test/a.png", ReplyImages.pathInResult("Generated 1 image(s):\n- test/a.png (512x768) · show it with ![](test/a.png)"))
		assertEquals("generated/x.png", ReplyImages.pathInResult("saved at generated/x.png"))
	}

	private fun shapes(text: String) = ReplyImages.segments(text).map {
		when (it) {
			is ReplyImages.Segment.Prose -> "prose:" + it.text.trim()
			is ReplyImages.Segment.Image -> "image:" + it.path
		}
	}

	@Test
	fun `a picture on its own line becomes a segment, in order`() {
		val text = "第一段文字\n\n![](generated/a.png)\n\n第二段文字"
		assertEquals(
			listOf("prose:第一段文字", "image:generated/a.png", "prose:第二段文字"),
			shapes(text),
		)
	}

	@Test
	fun `consecutive pictures stay separate and in order`() {
		val text = "![](generated/1.png)\n![](generated/2.png)\n![](generated/3.png)"
		assertEquals(
			listOf("image:generated/1.png", "image:generated/2.png", "image:generated/3.png"),
			shapes(text),
		)
	}

	@Test
	fun `a picture inside a sentence stays prose`() {
		val text = "看这张 ![](generated/a.png) 就行"
		val shapes = shapes(text)
		assertEquals(1, shapes.size)
		assertTrue(shapes.single().startsWith("prose:"))
	}

	@Test
	fun `a url the app cannot read stays prose`() {
		val text = "![](https://example.test/x.png)"
		val shapes = shapes(text)
		assertEquals(1, shapes.size)
		assertTrue(shapes.single().startsWith("prose:"))
	}

	@Test
	fun `text with no pictures is one prose segment`() {
		assertEquals(listOf("prose:只是文字"), shapes("只是文字"))
	}

	@Test
	fun `indentation around a picture is tolerated`() {
		assertEquals(
			listOf("image:generated/a.png"),
			shapes("   ![](generated/a.png)   "),
		)
	}
}
