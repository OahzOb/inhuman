package com.inhuman.ui.chat.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The energy VAD decisions, driven by synthetic frame levels.
 *
 * These tests exist because the *detector* cannot be exercised on a device in
 * CI: the interesting cases (a click inside a pause, a pause touching the very
 * start of the file, a pause shorter than the minimum) are one array away when
 * the decision function is pure.
 */
class SilenceMapTest {

	private fun levels(vararg values: Float) = values.toList().toFloatArray()

	private fun totalMs(levels: FloatArray) = levels.size.toLong() * SilenceMap.FRAME_MS

	@Test
	fun `one quiet run becomes one span`() {
		val levels = levels(0f, 0f, -70f, -70f, -70f, 0f)
		val spans = SilenceMap.detect(levels, totalMs(levels), -40f, 60)
		assertEquals(1, spans.size)
		assertEquals(40, spans[0].startMs)
		assertEquals(100, spans[0].endMs)
	}

	@Test
	fun `a pause shorter than the minimum is not reported`() {
		val levels = levels(0f, -70f, 0f)
		assertEquals(0, SilenceMap.detect(levels, totalMs(levels), -40f, 60).size)
	}

	@Test
	fun `two pauses separated by one speech frame are one pause`() {
		// A mouth click in the middle of a pause: 20 ms of "speech", under the
		// 120 ms minimum, so the two quiet runs are one.
		val levels = levels(-70f, -70f, -70f, 0f, -70f, -70f, -70f)
		val spans = SilenceMap.detect(levels, totalMs(levels), -40f, 60)
		assertEquals(1, spans.size)
		assertEquals(0, spans[0].startMs)
		assertEquals(140, spans[0].endMs)
	}

	@Test
	fun `a pause at the start is marked head, at the end is marked tail`() {
		// 15 frames = 300 ms, so "near an edge" is unambiguous at both ends.
		val head = levels(-70f, -70f, -70f) + FloatArray(12)
		val headSpans = SilenceMap.detect(head, totalMs(head), -40f, 60)
		assertTrue(headSpans[0].head)
		assertTrue(!headSpans[0].tail)

		val tail = FloatArray(12) + levels(-70f, -70f, -70f)
		val tailSpans = SilenceMap.detect(tail, totalMs(tail), -40f, 60)
		assertTrue(tailSpans[0].tail)
		assertTrue(!tailSpans[0].head)
	}

	@Test
	fun `a fully quiet file is one span that is both head and tail`() {
		val levels = levels(-70f, -70f, -70f, -70f)
		val spans = SilenceMap.detect(levels, totalMs(levels), -40f, 60)
		assertEquals(1, spans.size)
		assertTrue(spans[0].head && spans[0].tail)
	}

	@Test
	fun `a fully loud file has no pauses`() {
		val levels = levels(0f, 0f, 0f, 0f)
		assertEquals(0, SilenceMap.detect(levels, totalMs(levels), -40f, 60).size)
	}

	@Test
	fun `the threshold is exclusive, and its neighbour is not a pause`() {
		val atThreshold = levels(-40f, -40f, -40f)
		assertEquals(0, SilenceMap.detect(atThreshold, totalMs(atThreshold), -40f, 40).size)
		val below = levels(-41f, -41f, -41f)
		assertEquals(1, SilenceMap.detect(below, totalMs(below), -40f, 40).size)
	}

	@Test
	fun `frame levels of silence and of full scale are at the expected ends`() {
		val sampleRate = 16_000
		val frameSamples = sampleRate * SilenceMap.FRAME_MS / 1000
		val loud = ShortArray(frameSamples) { Short.MAX_VALUE }
		val quiet = ShortArray(frameSamples) { 0 }
		assertEquals(0.0f, SilenceMap.frameLevels(loud, loud.size, sampleRate)[0], 0.1f)
		assertEquals(-100.0f, SilenceMap.frameLevels(quiet, quiet.size, sampleRate)[0], 0.1f)
	}

	@Test
	fun `a partial trailing frame is dropped, so a chunk edge is not a pause`() {
		val sampleRate = 16_000
		val frameSamples = sampleRate * SilenceMap.FRAME_MS / 1000
		val samples = ShortArray(frameSamples + frameSamples / 2)
		assertEquals(1, SilenceMap.frameLevels(samples, samples.size, sampleRate).size)
	}

	@Test
	fun `coverage is the silent share of the file`() {
		val spans = listOf(SilenceSpan(0, 25_000), SilenceSpan(50_000, 75_000))
		assertEquals(50, SilenceMap.coveragePercent(spans, 100_000))
	}
}
