package com.inhuman.ui

import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/**
 * Which heading of the home list a row belongs to.
 *
 * The declaration order is the display order: pins first because they are the
 * rows the user put there, then the calendar from newest to oldest. `when`
 * branches elsewhere must not reorder this.
 */
enum class ConversationGroupKind { PINNED, TODAY, YESTERDAY, THIS_WEEK, EARLIER }

/** One heading and the rows under it, in the order they arrived. */
data class ConversationGroup<T>(val kind: ConversationGroupKind, val items: List<T>)

/**
 * Partition the home list into the five headings.
 *
 * The list arrives ordered `pinned DESC, updatedAt DESC`, so this is a stable
 * partition: it never sorts, and the row numbers the list paints stay
 * continuous because the caller re-adds the group offsets in this order.
 *
 * `zone` and `weekStart` are parameters rather than global reads so the rules
 * can be pinned to a fixed clock in tests. The two day rules run before the
 * week rule on purpose: with a Sunday week start, yesterday is also "this
 * week", and it must still read Yesterday.
 */
fun <T> groupConversations(
	conversations: List<T>,
	nowMillis: Long,
	zone: ZoneId = ZoneId.systemDefault(),
	weekStart: DayOfWeek = DayOfWeek.MONDAY,
	updatedAt: (T) -> Long,
	pinned: (T) -> Boolean,
): List<ConversationGroup<T>> {
	if (conversations.isEmpty()) return emptyList()
	val today = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
	// Midnight of the current week's first day. A week start that is today (or
	// yesterday, already classified) makes the group empty rather than pulling
	// a neighbouring day into it.
	val firstDay = today.with(TemporalAdjusters.previousOrSame(weekStart))
	val buckets = LinkedHashMap<ConversationGroupKind, MutableList<T>>()
	for (conversation in conversations) {
		val kind = if (pinned(conversation)) {
			ConversationGroupKind.PINNED
		} else {
			// A clock running ahead of the device would put a row in a group
			// that is in the future; "updated later today" is still today.
			val local = Instant.ofEpochMilli(updatedAt(conversation)).atZone(zone).toLocalDate()
			val date = if (local.isAfter(today)) today else local
			when {
				date == today -> ConversationGroupKind.TODAY
				date == today.minusDays(1) -> ConversationGroupKind.YESTERDAY
				!date.isBefore(firstDay) -> ConversationGroupKind.THIS_WEEK
				else -> ConversationGroupKind.EARLIER
			}
		}
		buckets.getOrPut(kind) { mutableListOf() }.add(conversation)
	}
	// Enum order, empty groups omitted: the list paints a heading only when it
	// has rows under it.
	return ConversationGroupKind.entries.mapNotNull { kind ->
		buckets[kind]?.let { items -> ConversationGroup(kind, items) }
	}
}
