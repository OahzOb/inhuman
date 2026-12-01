package com.inhuman.core.data.db

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/**
 * One conversation the built-in workshop may read, and the turn range the user
 * shared from it.
 *
 * A share is **information**, not a capability: it selects a conversation the
 * workshop agent may read, and the app only returns the user and assistant
 * text on the active branch within the range. The model cannot add an entry,
 * read an unshared conversation, or learn the name of one; only the chat sheet
 * writes the list, and a change takes effect on the next turn.
 *
 * [fromTurn] and [toTurn] are 1-based turn numbers and inclusive. Null means
 * "from the first turn" / "through the last turn". A user who shared turns
 * 12–18 is sharing a window, not the whole story: the tool refuses to read
 * outside it.
 */
data class SharedConversation(
	val conversationId: String,
	val fromTurn: Int? = null,
	val toTurn: Int? = null,
) {
	/** The normalized form stored in the row: blank ids dropped, range ordered. */
	fun normalizedOrNull(): SharedConversation? {
		val id = conversationId.trim()
		if (id.isEmpty()) return null
		var from = fromTurn?.takeIf { it >= 1 }
		var to = toTurn?.takeIf { it >= 1 }
		if (from != null && to != null && to < from) {
			val swapped = from
			from = to
			to = swapped
		}
		return SharedConversation(id, from, to)
	}

	/** The range as a user reads it, e.g. "turns 12–18" or "all turns". */
	fun rangeLabel(): String = when {
		fromTurn == null && toTurn == null -> "all turns"
		fromTurn == null -> "through turn $toTurn"
		toTurn == null -> "from turn $fromTurn"
		fromTurn == toTurn -> "turn $fromTurn"
		else -> "turns $fromTurn–$toTurn"
	}
}

/**
 * The one encoding for `workspaces.readableConversationsJson`.
 *
 * JSON rather than a child table because the value is read and written whole:
 * the tool and the picker both want the complete set, and no query ever asks
 * "which workspaces share conversation X". A malformed value decodes to the
 * empty list -- "nothing is shared" is the reading that fails closed, and a
 * hand-edited or newer-release row must not make the workshop unusable.
 */
object SharedConversationsColumn {

	private val json = Json { ignoreUnknownKeys = true }

	/** Encode the entries, dropping blanks and duplicates (the last one wins). */
	fun encode(entries: List<SharedConversation>): String {
		val clean = entries.mapNotNull { it.normalizedOrNull() }
		if (clean.isEmpty()) return ""
		return buildJsonArray {
			for (entry in clean.distinctBy { it.conversationId }) {
				add(
					buildJsonObject {
						put("id", entry.conversationId)
						entry.fromTurn?.let { put("from", it) }
						entry.toTurn?.let { put("to", it) }
					},
				)
			}
		}.toString()
	}

	/** Decode the stored list; a malformed value is an empty share, not an error. */
	fun decode(raw: String?): List<SharedConversation> {
		val text = raw?.trim().orEmpty()
		if (text.isEmpty()) return emptyList()
		val array = runCatching { json.parseToJsonElement(text) as? JsonArray }.getOrNull()
			?: return emptyList()
		val out = mutableListOf<SharedConversation>()
		for (element in array) {
			val entry = element as? JsonObject ?: continue
			val id = stringField(entry, "id") ?: continue
			val from = intField(entry, "from")
			val to = intField(entry, "to")
			val normalized = SharedConversation(id, from, to).normalizedOrNull() ?: continue
			out += normalized
		}
		return out.distinctBy { it.conversationId }
	}

	private fun stringField(entry: JsonObject, name: String): String? =
		(entry[name] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

	private fun intField(entry: JsonObject, name: String): Int? =
		(entry[name] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
}
