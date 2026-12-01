package com.inhuman.ui.chat

import com.inhuman.core.data.db.SharedConversation

/**
 * One conversation the user can share with the workshop, as the sheet shows it.
 *
 * Only a title, an id and whether it is a role-play scene: the picker must not
 * load transcripts just to list them, and the workshop agent never sees this
 * list -- it sees the shared subset through `read_conversation`.
 */
data class ShareCandidateUi(
	val id: String,
	val title: String,
	val isScene: Boolean,
	/** Used only to sort the sheet: scenes first, then most recently used. */
	val updatedAt: Long,
)

/**
 * The workshop's share sheet, non-null only while it is open.
 *
 * [selected] is the current share set; the sheet starts from it, and Save
 * replaces the whole set (empty means the read helper disappears next turn).
 */
data class SharedConversationPickerUi(
	val candidates: List<ShareCandidateUi>,
	val selected: List<SharedConversation>,
)
