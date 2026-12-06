package com.inhuman.ui

import com.inhuman.core.data.db.ConversationEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The one place the home list decides which of its two lists a row belongs to.
 *
 * The repository returns every conversation, archived ones included, because
 * the workspace hubs and the orphan sweep need them; this split is the home
 * list's rule, and the ordering rules are part of what the user sees.
 */
class ConversationArchiveTest {

	@Test
	fun `active conversations keep the database order`() {
		val pinned = conversation("pinned", updatedAt = 10L)
		val newest = conversation("newest", updatedAt = 30L)
		val oldest = conversation("oldest", updatedAt = 20L)

		val split = splitConversations(listOf(pinned, newest, oldest))

		assertEquals(listOf("pinned", "newest", "oldest"), split.active.map { it.id })
		assertTrue(split.archived.isEmpty())
	}

	@Test
	fun `archived conversations are newest archive first`() {
		val older = conversation("older", archivedAt = 100L, updatedAt = 900L)
		val newer = conversation("newer", archivedAt = 300L, updatedAt = 100L)
		val active = conversation("active", updatedAt = 500L)

		val split = splitConversations(listOf(older, active, newer))

		assertEquals(listOf("active"), split.active.map { it.id })
		assertEquals(listOf("newer", "older"), split.archived.map { it.id })
	}

	@Test
	fun `a tie on archive time prefers the more recently used, then the id`() {
		val older = conversation("a", archivedAt = 200L, updatedAt = 100L)
		val newer = conversation("b", archivedAt = 200L, updatedAt = 300L)
		val sameTime = conversation("c", archivedAt = 200L, updatedAt = 300L)

		val split = splitConversations(listOf(older, sameTime, newer))

		assertEquals(listOf("b", "c", "a"), split.archived.map { it.id })
	}

	private fun conversation(
		id: String,
		archivedAt: Long? = null,
		updatedAt: Long = 0L,
	) = ConversationEntity(
		id = id,
		title = id,
		workspaceId = "workspace-$id",
		createdAt = 0L,
		updatedAt = updatedAt,
		archivedAt = archivedAt,
	)
}
