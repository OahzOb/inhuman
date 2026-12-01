package com.inhuman.ui

import com.inhuman.TurnStatus
import com.inhuman.core.data.db.UnreadState

/**
 * What one home row says about the conversation beyond its title.
 *
 * The home list has two kinds of state to show, and they come from different
 * places for a reason:
 *
 * - **Right now** -- a turn is generating, or it is paused waiting for an
 *   approval. That is process memory ([TurnStatus]), because a turn cannot
 *   outlive the process running it.
 * - **Since you last looked** -- a reply finished while the conversation was
 *   not on screen. That is persisted on the row ([UnreadState]), because it
 *   must survive a restart and a notification tap.
 *
 * The rule lives here, pure and testable, so the row, the row's accessibility
 * description and any future surface cannot disagree about which state wins.
 * Priority is "the turn needs the user" first: a running turn that is blocked
 * on an approval is the most actionable thing in the list, and it outranks an
 * older unseen reply in the same conversation.
 */
data class ConversationSignal(
	val kind: Kind,
	/**
	 * The turn's own phase for [Kind.GENERATING] and [Kind.NEEDS_YOU].
	 *
	 * Already-localized by the chat view model, which is where the tool names
	 * and consent kinds are known. Null for the persisted states.
	 */
	val phase: String? = null,
) {

	enum class Kind {
		/** Nothing to say: no turn running and nothing unseen. */
		NONE,

		/** A turn is running right now. */
		GENERATING,

		/** A turn is running but blocked on the user's approval or consent. */
		NEEDS_YOU,

		/** A reply finished while the list was not watching. */
		UNREAD,

		/** A turn ended with an error while the list was not watching. */
		FAILED,
	}

	/** Whether something is running in this conversation. */
	val active: Boolean get() = kind == Kind.GENERATING || kind == Kind.NEEDS_YOU

	/** Whether this conversation carries a marker the user can clear by reading. */
	val unseen: Boolean get() = kind == Kind.UNREAD || kind == Kind.FAILED

	companion object {

		/**
		 * Resolve one row's signal.
		 *
		 * A `streaming` check guards the turn as well as the null check: the
		 * registry only holds running turns, but this function must not turn a
		 * stale or idle status into "generating" if a caller ever hands it one.
		 */
		fun of(unreadState: String, turn: TurnStatus?): ConversationSignal {
			if (turn != null && turn.streaming) {
				return ConversationSignal(
					kind = if (turn.awaitingApproval) Kind.NEEDS_YOU else Kind.GENERATING,
					phase = turn.phase.takeIf { it.isNotBlank() },
				)
			}
			return when (unreadState) {
				UnreadState.FAILED -> ConversationSignal(Kind.FAILED)
				UnreadState.READY -> ConversationSignal(Kind.UNREAD)
				// An unknown value from a newer build reads as "nothing unseen":
				// a badge must not be invented from a state this version cannot
				// interpret.
				else -> ConversationSignal(Kind.NONE)
			}
		}
	}
}
