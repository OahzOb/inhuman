package com.inhuman.ui.chat.audio

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The cut arithmetic, without an audio file.
 *
 * The failures that matter here are the ones a device cannot exercise cheaply:
 * a model that sends overlapping ranges, one that cuts past the end, and one
 * that asks to remove everything.
 */
class AudioPlanTest {

	private fun plan(cuts: List<AudioSpan>, duration: Long) = AudioPlan.plan(cuts, duration)

	@Test
	fun `a cut in the middle keeps the two sides`() {
		val result = plan(listOf(AudioSpan(10_000, 20_000)), 100_000)
		val ok = result as AudioEditPlan.Ok
		assertEquals(listOf(AudioSpan(0, 10_000), AudioSpan(20_000, 100_000)), ok.kept)
		assertEquals(listOf(AudioSpan(10_000, 20_000)), ok.removed)
	}

	@Test
	fun `overlapping cuts are merged and reported as merged`() {
		val result = plan(
			listOf(AudioSpan(10_000, 25_000), AudioSpan(20_000, 30_000)),
			60_000,
		)
		val ok = result as AudioEditPlan.Ok
		assertEquals(listOf(AudioSpan(10_000, 30_000)), ok.removed)
		assertEquals(listOf(AudioSpan(0, 10_000), AudioSpan(30_000, 60_000)), ok.kept)
	}

	@Test
	fun `adjacent cuts become one removal, not two with a frame between`() {
		val result = plan(
			listOf(AudioSpan(10_000, 20_000), AudioSpan(20_000, 30_000)),
			40_000,
		)
		val ok = result as AudioEditPlan.Ok
		assertEquals(listOf(AudioSpan(10_000, 30_000)), ok.removed)
		assertEquals(listOf(AudioSpan(0, 10_000), AudioSpan(30_000, 40_000)), ok.kept)
	}

	@Test
	fun `a cut past the end is clamped, and clamped cut is reported`() {
		val result = plan(listOf(AudioSpan(9_000, 99_000)), 10_000)
		val ok = result as AudioEditPlan.Ok
		assertEquals(listOf(AudioSpan(9_000, 10_000)), ok.removed)
		assertEquals(listOf(AudioSpan(0, 9_000)), ok.kept)
	}

	@Test
	fun `a cut entirely past the end is dropped, and the rest still applies`() {
		val result = plan(
			listOf(AudioSpan(20_000, 30_000), AudioSpan(1_000, 2_000)),
			10_000,
		)
		val ok = result as AudioEditPlan.Ok
		assertEquals(listOf(AudioSpan(1_000, 2_000)), ok.removed)
	}

	@Test
	fun `removing everything is refused rather than writing an empty file`() {
		val result = plan(listOf(AudioSpan(0, 100_000)), 100_000)
		val refused = result as AudioEditPlan.Refused
		assertEquals(true, refused.reason.contains("refusing to remove everything"))
	}

	@Test
	fun `an empty cut list is refused`() {
		val refused = plan(emptyList(), 100_000) as AudioEditPlan.Refused
		assertEquals(true, refused.reason.contains("no cuts"))
	}

	@Test
	fun `a zero-duration cut is refused when nothing else overlaps`() {
		val refused = plan(listOf(AudioSpan(5_000, 5_000)), 100_000) as AudioEditPlan.Refused
		assertEquals(true, refused.reason.contains("no cut overlaps"))
	}

	@Test
	fun `more cuts than the cap is refused without touching the audio`() {
		val many = (0 until AudioPlan.MAX_CUTS + 1).map { AudioSpan(it * 10L, it * 10L + 5) }
		val refused = plan(many, 1_000_000) as AudioEditPlan.Refused
		assertEquals(true, refused.reason.contains("cut limit"))
	}

	@Test
	fun `a cut that removes nearly everything is refused`() {
		val refused = plan(listOf(AudioSpan(0, 99_950)), 100_000) as AudioEditPlan.Refused
		assertEquals(true, refused.reason.contains("would remain"))
	}

	@Test
	fun `the clock format is stable and zero padded`() {
		assertEquals("00:00.000", AudioPlan.formatMs(0))
		assertEquals("00:04.218", AudioPlan.formatMs(4_218))
		assertEquals("01:02.003", AudioPlan.formatMs(62_003))
	}

	@Test
	fun `a span is printed as one range, not two timestamps in prose`() {
		assertEquals(
			"00:10.000–00:20.000",
			AudioPlan.formatSpan(AudioSpan(10_000, 20_000)),
		)
	}
}
