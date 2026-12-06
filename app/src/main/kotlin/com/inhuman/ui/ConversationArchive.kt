package com.inhuman.ui

import com.inhuman.core.data.db.ConversationEntity

/**
 * The home list's two lists.
 *
 * One observed query serves both: the database returns every conversation row
 * (the workspace hubs need the archived ones too), and this split is the only
 * place the home list decides which list a row belongs to.
 */
internal data class ConversationLists(
	/** In the database's own order: pinned first, then most recently used. */
	val active: List<ConversationEntity>,
	/** Newest archive first; ties broken by id so the list cannot shuffle. */
	val archived: List<ConversationEntity>,
)

/**
 * Split every stored conversation into the home list and the archive.
 *
 * The archived order is **archive time**, not activity time: the archive is a
 * record of what was put away, and the last message's date is already visible
 * in the conversation. On a tie -- the bulk action archives several rows with
 * one timestamp -- the conversation that was more recently used comes first,
 * and the id is the final tie-break so the list cannot shuffle. Active rows
 * keep the query's order rather than being re-sorted here -- pinned-then-
 * activity is a database rule with a tie-break, and sorting it again in memory
 * would be a second copy of that rule.
 */
internal fun splitConversations(all: List<ConversationEntity>): ConversationLists {
	val active = all.filter { it.archivedAt == null }
	val archived = all
		.filter { it.archivedAt != null }
		.sortedWith(
			compareByDescending<ConversationEntity> { it.archivedAt ?: Long.MIN_VALUE }
				.thenByDescending { it.updatedAt }
				.thenBy { it.id },
		)
	return ConversationLists(active = active, archived = archived)
}
