package com.inhuman.ui

import com.inhuman.TurnStatus
import com.inhuman.core.data.db.UnreadState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The home row's state rule.
 *
 * The row, its accessibility description and the notification are three
 * surfaces claiming the same fact. This is the one place that decides which
 * fact wins, so the cases below are the disagreements that would otherwise
 * show up as a spinner over an unread badge, or a "generating" row after the
 * turn stopped.
 */
class ConversationSignalTest {

	private fun running(
		phase: String = "Writing",
		awaitingApproval: Boolean = false,
	): TurnStatus = TurnStatus(
		conversationId = "c1",
		title = "A conversation",
		phase = phase,
		startedAt = 1_000L,
		streaming = true,
		awaitingApproval = awaitingApproval,
	)

	@Test
	fun `a running turn outranks an older unseen reply`() {
		val signal = ConversationSignal.of(UnreadState.READY, running())

		assertEquals(ConversationSignal.Kind.GENERATING, signal.kind)
		assertEquals("Writing", signal.phase)
		assertTrue(signal.active)
		assertFalse(signal.unseen)
	}

	@Test
	fun `an approval or consent wait is needs you, not generating`() {
		val signal = ConversationSignal.of(UnreadState.NONE, running(awaitingApproval = true))

		assertEquals(ConversationSignal.Kind.NEEDS_YOU, signal.kind)
		assertTrue(signal.active)
	}

	@Test
	fun `an unseen successful reply is unread`() {
		val signal = ConversationSignal.of(UnreadState.READY, null)

		assertEquals(ConversationSignal.Kind.UNREAD, signal.kind)
		assertTrue(signal.unseen)
		assertFalse(signal.active)
		assertNull(signal.phase)
	}

	@Test
	fun `an unseen failed turn keeps the failure`() {
		val signal = ConversationSignal.of(UnreadState.FAILED, null)

		assertEquals(ConversationSignal.Kind.FAILED, signal.kind)
		assertTrue(signal.unseen)
	}

	@Test
	fun `a finished status never claims to be generating`() {
		val finished = running().copy(streaming = false)

		val signal = ConversationSignal.of(UnreadState.NONE, finished)

		assertEquals(ConversationSignal.Kind.NONE, signal.kind)
	}

	@Test
	fun `a blank phase is absent rather than an empty label`() {
		val signal = ConversationSignal.of(UnreadState.NONE, running(phase = "   "))

		assertEquals(ConversationSignal.Kind.GENERATING, signal.kind)
		assertNull(signal.phase)
	}

	@Test
	fun `an unknown stored state invents no badge`() {
		// A newer release may store a value this build does not know. Reading it
		// as unread would put a badge on a row nobody can explain.
		val signal = ConversationSignal.of("some-future-state", null)

		assertEquals(ConversationSignal.Kind.NONE, signal.kind)
		assertFalse(signal.unseen)
	}
}
