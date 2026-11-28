package com.inhuman.ui.chat.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The one lossy step between the decoder and the recognizer.
 *
 * A wrong ratio does not throw -- it makes every timestamp wrong by a constant
 * factor, which is exactly the bug that looks like "the transcript is fine but
 * the cut is somewhere else". Hence a JVM test on the pure function.
 */
class AsrPcmTest {

	@Test
	fun `16 kHz passes through unchanged`() {
		val samples = shortArrayOf(0, 16384, -16384, 32767, -32768)
		val out = AsrPcm.resampleMono(samples, samples.size, 16_000)
		assertEquals(5, out.size)
		assertEquals(0f, out[0], 1e-6f)
		assertEquals(0.5f, out[1], 1e-6f)
		assertEquals(-0.5f, out[2], 1e-6f)
		assertTrue(out[3] > 0.99f)
		assertEquals(-1f, out[4], 1e-6f)
	}

	@Test
	fun `48 kHz becomes exactly one third the samples`() {
		val samples = ShortArray(4800) { 1000 }
		val out = AsrPcm.resampleMono(samples, samples.size, 48_000)
		assertEquals(1600, out.size)
		assertEquals(1000f / 32768f, out[0], 1e-6f)
		assertEquals(1000f / 32768f, out[1599], 1e-6f)
	}

	@Test
	fun `44 point 1 kHz keeps the duration within a sample`() {
		val source = ShortArray(44_100) { 0 }
		val out = AsrPcm.resampleMono(source, source.size, 44_100)
		assertEquals(16_000, out.size)
	}

	@Test
	fun `8 kHz doubles the sample count`() {
		val samples = ShortArray(800) { 0 }
		val out = AsrPcm.resampleMono(samples, samples.size, 8_000)
		assertEquals(1600, out.size)
	}

	@Test
	fun `a ramp keeps its shape after resampling`() {
		// Linear interpolation on a linear ramp is exact, so this pins the
		// interpolation itself rather than just the length.
		val samples = ShortArray(48) { (it * 600).toShort() }
		val out = AsrPcm.resampleMono(samples, samples.size, 48_000)
		assertEquals(16, out.size)
		for (index in out.indices) {
			val expected = ((index * 3) * 600) / 32768f
			assertEquals("sample $index", expected, out[index], 1e-3f)
		}
	}

	@Test
	fun `an empty block is empty, not a crash`() {
		assertEquals(0, AsrPcm.resampleMono(ShortArray(0), 0, 48_000).size)
		assertEquals(0, AsrPcm.resampleMono(ShortArray(10), 10, 0).size)
	}
}
