package com.inhuman.core.ai.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * A crop that has to be exactly what the caller meant.
 *
 * A region that silently widens answers a question about the wrong part of the image and
 * reads as a model mistake, so an unusable one is refused rather than repaired.
 */
class ImageRegionTest {

	@Test
	fun `four fractions become a region`() {
		val region = ImageRegion.parse("0.3,0.1,0.4,0.4")
		assertEquals(0.3f, region!!.x, 0.001f)
		assertEquals(0.1f, region.y, 0.001f)
		assertEquals(0.4f, region.width, 0.001f)
		assertEquals(0.4f, region.height, 0.001f)
	}

	@Test
	fun `spaces and a full-width comma are accepted`() {
		assertEquals(0.5f, ImageRegion.parse(" 0.5 , 0.5 , 0.5 ，0.5 ")!!.x, 0.001f)
	}

	@Test
	fun `a region that runs off the image is refused`() {
		assertNull(ImageRegion.parse("0.8,0.1,0.4,0.4"))
		assertNull(ImageRegion.parse("0.1,0.8,0.4,0.4"))
	}

	@Test
	fun `zero or negative sides are refused`() {
		assertNull(ImageRegion.parse("0.1,0.1,0,0.4"))
		assertNull(ImageRegion.parse("0.1,0.1,0.4,-0.2"))
	}

	@Test
	fun `three numbers, five numbers and prose are refused`() {
		assertNull(ImageRegion.parse("0.1,0.1,0.4"))
		assertNull(ImageRegion.parse("0.1,0.1,0.4,0.4,0.4"))
		assertNull(ImageRegion.parse("the face"))
		assertNull(ImageRegion.parse(""))
		assertNull(ImageRegion.parse(null))
	}

	@Test
	fun `a region that fills the image exactly is accepted`() {
		val region = ImageRegion.parse("0,0,1,1")
		assertEquals(1f, region!!.width, 0.001f)
	}
}
