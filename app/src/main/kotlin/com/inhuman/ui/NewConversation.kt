package com.inhuman.ui

import com.inhuman.core.data.db.AgentEntity

/**
 * Which assistant a new conversation starts with, and which empty conversation
 * a launch may reopen.
 *
 * Pure so both rules can be tested without a device or a database. Each one is a
 * decision about existing rows rather than about this screen's state, and each
 * was easy to get subtly wrong: the default flag can be moved, and "the newest
 * conversation is empty" is not the same question as "this conversation was
 * never written in".
 */
object NewConversation {

	/**
	 * The assistant a conversation starts with when the user has not picked one.
	 *
	 * [agents] arrives ordered by the DAO (`isDefault DESC, updatedAt DESC,
	 * id ASC`), so the first row is normally the default. The explicit search is
	 * what keeps the rule true if that ordering ever changes, instead of
	 * silently starting with "the most recently edited assistant".
	 *
	 * Null when there are no assistants at all, which is only reachable if
	 * something went wrong at database creation: the default cannot be deleted.
	 */
	fun assistant(agents: List<AgentEntity>): AgentEntity? =
		agents.firstOrNull { it.isDefault } ?: agents.firstOrNull()

	/**
	 * An empty conversation a launch may reopen instead of creating another.
	 *
	 * ## Why this exists
	 *
	 * Starting the app into a new conversation would otherwise write a
	 * conversation row and a temporary workspace on every launch. Someone who
	 * opens the app to read yesterday's thread and backs out would leave a blank
	 * "New conversation" behind each time, and the home list would fill with
	 * rows nobody typed into. Reopening the newest blank conversation with the
	 * same assistant keeps at most one such row; reopening one the user made
	 * deliberately is harmless, because they would have started typing in it.
	 *
	 * ## What "blank" has to mean
	 *
	 * "No messages" is necessary but not sufficient, and each of the other two
	 * checks is a case that was found the hard way:
	 *
	 * - **[Candidate.isScene]**. A scene normally starts with a greeting row, but
	 *   a card may have no greeting at all, and reopening a story as the app's
	 *   "new conversation" is not a blank chat -- the persona, title and frozen
	 *   card are content.
	 * - **[Candidate.isTemporaryWorkspace]**. A blank conversation can live in a
	 *   permanent workspace (created from the workspace screen, left behind by a
	 *   killed process before it could be swept). Reusing it would silently start
	 *   the launch in that workspace -- the workshop included -- instead of the
	 *   fresh temporary one a new conversation means.
	 *
	 * [candidates] is newest first, and [Candidate.hasMessages] is answered from
	 * the message table rather than from the row.
	 */
	fun reuse(candidates: List<Candidate>, defaultAgentId: String?): String? {
		if (defaultAgentId == null) return null
		return candidates
			.firstOrNull {
				!it.hasMessages &&
					!it.isScene &&
					it.isTemporaryWorkspace &&
					it.agentId == defaultAgentId
			}
			?.id
	}

	/** One conversation considered for reuse. */
	data class Candidate(
		val id: String,
		val agentId: String?,
		val hasMessages: Boolean,
		/** True for a scene or a conversation carrying a frozen scene persona. */
		val isScene: Boolean = false,
		/** True when the conversation owns its temporary workspace. */
		val isTemporaryWorkspace: Boolean = false,
	)
}
