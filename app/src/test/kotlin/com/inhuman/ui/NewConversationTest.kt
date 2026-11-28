package com.inhuman.ui

import com.inhuman.core.data.db.AgentEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Which assistant starts a new conversation, and which blank conversation a
 * launch may reopen.
 *
 * Both rules are decisions about rows that already exist, made on paths a
 * screenshot cannot check: a launch either reopened a conversation or created
 * one, and the transcript looks the same either way afterwards. Pure so the
 * rules can be pinned here instead of being inferred from the list afterwards.
 */
class NewConversationTest {

	private fun agent(id: String, isDefault: Boolean) = AgentEntity(
		id = id,
		name = id,
		systemPrompt = "prompt",
		createdAt = 0L,
		updatedAt = 0L,
		isDefault = isDefault,
	)

	@Test
	fun `the flagged assistant wins even when it is not first`() {
		val flagged = agent("second", isDefault = true)
		assertEquals(
			flagged,
			NewConversation.assistant(listOf(agent("first", isDefault = false), flagged)),
		)
	}

	@Test
	fun `with no flag the first row is used`() {
		assertEquals(
			"first",
			NewConversation.assistant(listOf(agent("first", isDefault = false)))?.id,
		)
	}

	@Test
	fun `no assistants means nothing to start with`() {
		assertNull(NewConversation.assistant(emptyList()))
	}

	@Test
	fun `a blank conversation with the same assistant is reopened`() {
		val candidates = listOf(
			NewConversation.Candidate("used", "a", hasMessages = true),
			NewConversation.Candidate("blank", "a", hasMessages = false),
			NewConversation.Candidate("blank-b", "b", hasMessages = false),
		)
		assertEquals("blank", NewConversation.reuse(candidates, "a"))
	}

	@Test
	fun `a blank conversation for another assistant is not reused`() {
		val candidates = listOf(NewConversation.Candidate("blank", "b", hasMessages = false))
		assertNull(NewConversation.reuse(candidates, "a"))
	}

	@Test
	fun `nothing is reused without a default assistant`() {
		val candidates = listOf(NewConversation.Candidate("blank", null, hasMessages = false))
		assertNull(NewConversation.reuse(candidates, null))
	}
}
