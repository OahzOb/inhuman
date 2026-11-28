package com.inhuman.ui.chat.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The P2 planning math: which slices of audio become one paid request, and the
 * refusal that has to happen before the first one.
 */
class SpeechWindowsTest {

	private fun silence(start: Long, end: Long) = SilenceSpan(start, end)

	@Test
	fun `utterances are the complement of the pauses`() {
		val speech = SpeechWindows.utterances(
			50_000,
			listOf(silence(10_000, 20_000), silence(30_000, 40_000)),
		)
		assertEquals(
			listOf(AudioSpan(0, 10_000), AudioSpan(20_000, 30_000), AudioSpan(40_000, 50_000)),
			speech,
		)
	}

	@Test
	fun `windows pack whole utterances and never exceed the ceiling`() {
		val windows = SpeechWindows.plan(
			totalMs = 50_000,
			silences = listOf(silence(10_000, 20_000), silence(30_000, 40_000)),
			maxWindowMs = 40_000,
		)
		assertEquals(
			listOf(SpeechWindow(0, 30_000, true), SpeechWindow(40_000, 50_000, true)),
			windows,
		)
		windows.forEach { assertTrue(it.durationMs <= 40_000 && it.wholeUtterance) }
	}

	@Test
	fun `a window edge is always an utterance edge when that is possible`() {
		val silences = listOf(
			silence(30_000, 35_000),
			silence(60_000, 65_000),
			silence(80_000, 82_000),
		)
		val windows = SpeechWindows.plan(totalMs = 100_000, silences = silences, maxWindowMs = 50_000)
		val utterances = SpeechWindows.utterances(100_000, silences)
		val edges = utterances.flatMap { listOf(it.startMs, it.endMs) }.toSet()
		windows.forEach { window ->
			assertTrue("start $window", window.startMs in edges)
			assertTrue("end $window", window.endMs in edges)
			assertTrue(window.wholeUtterance)
		}
	}

	@Test
	fun `speech longer than one request is split and marked as cut`() {
		val windows = SpeechWindows.plan(
			totalMs = 100_000,
			silences = emptyList(),
			maxWindowMs = 40_000,
		)
		assertEquals(3, windows.size)
		assertEquals(100_000L, windows.sumOf { it.durationMs })
		assertTrue("first piece starts on the utterance", windows[0].wholeUtterance)
		assertFalse("middle piece is cut on both sides", windows[1].wholeUtterance)
		assertTrue("last piece ends on the utterance", windows[2].wholeUtterance)
	}

	@Test
	fun `a file that is entirely silence produces no windows`() {
		assertEquals(
			emptyList<SpeechWindow>(),
			SpeechWindows.plan(100_000, listOf(silence(0, 100_000)), maxWindowMs = 40_000),
		)
	}

	@Test
	fun `an impossible window size produces no plan rather than an endless split`() {
		assertEquals(emptyList<SpeechWindow>(), SpeechWindows.plan(100_000, emptyList(), 500))
	}

	@Test
	fun `the budget refuses before the first request and names the arithmetic`() {
		val refused = SpeechWindows.budgeted(
			totalMs = 100_000,
			silences = emptyList(),
			maxCalls = 2,
			maxWindowMs = 30_000,
		) as WindowBudget.Refused
		assertEquals(4, refused.windows)
		assertTrue(refused.reason.contains("4 requests"))
		assertTrue(refused.reason.contains("2-call limit"))
	}

	@Test
	fun `a plan inside the ceiling is accepted`() {
		val ok = SpeechWindows.budgeted(
			totalMs = 60_000,
			silences = listOf(silence(25_000, 30_000)),
			maxCalls = 4,
			maxWindowMs = 30_000,
		)
		assertTrue(ok is WindowBudget.Ok)
		assertEquals(2, (ok as WindowBudget.Ok).windows.size)
	}

	@Test
	fun `all-silence audio is refused as nothing to transcribe`() {
		val refused = SpeechWindows.budgeted(
			totalMs = 60_000,
			silences = listOf(silence(0, 60_000)),
			maxCalls = 4,
		) as WindowBudget.Refused
		assertTrue(refused.reason.contains("no speech found"))
	}

	@Test
	fun `a cut edge inside a pause is pulled out into that pause, within the cap`() {
		val silences = listOf(silence(10_000, 14_000))
		val padded = SpeechWindows.padToSilence(AudioSpan(12_000, 20_000), silences, maxPadMs = 500)
		assertEquals(AudioSpan(11_500, 20_000), padded)

		// Both edges sit in the pause, so both move out, each by at most the cap.
		val inside = SpeechWindows.padToSilence(AudioSpan(12_000, 12_400), silences, maxPadMs = 100)
		assertEquals(AudioSpan(11_900, 12_500), inside)
	}

	@Test
	fun `an edge outside every pause is left alone`() {
		val silences = listOf(silence(10_000, 14_000))
		assertEquals(
			AudioSpan(16_000, 20_000),
			SpeechWindows.padToSilence(AudioSpan(16_000, 20_000), silences),
		)
	}
}
