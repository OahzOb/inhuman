package com.inhuman.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId

/**
 * The home list's date headings.
 *
 * The list arrives already sorted, so these cases are about the boundaries a
 * partition can get wrong: a Sunday week start (yesterday also being in this
 * week), a future timestamp from a clock that is ahead, a zone whose local
 * date differs from UTC, and the empty-group rule that keeps headings from
 * appearing over nothing.
 */
class ConversationGroupsTest {

	private data class Row(
		val id: String,
		val updatedAt: Long,
		val pinned: Boolean = false,
	)

	private val utc: ZoneId = ZoneId.of("UTC")

	/** Wednesday 2026-12-02, noon UTC. The default week starts Monday 11-30. */
	private val now = at("2026-12-02T12:00:00Z")

	private fun at(iso: String): Long = Instant.parse(iso).toEpochMilli()

	private fun row(id: String, iso: String, pinned: Boolean = false): Row =
		Row(id, at(iso), pinned)

	/** Ids per group, in returned order, so a test reads as the list paints. */
	private fun groups(
		rows: List<Row>,
		zone: ZoneId = utc,
		weekStart: DayOfWeek = DayOfWeek.MONDAY,
	): List<Pair<ConversationGroupKind, List<String>>> = groupConversations(
		conversations = rows,
		nowMillis = now,
		zone = zone,
		weekStart = weekStart,
		updatedAt = { it.updatedAt },
		pinned = { it.pinned },
	).map { group -> group.kind to group.items.map { it.id } }

	@Test
	fun `an empty list has no groups`() {
		assertTrue(groups(emptyList()).isEmpty())
	}

	@Test
	fun `pinned rows come first and keep their input order`() {
		val rows = listOf(
			row("today", "2026-12-02T11:00:00Z"),
			row("pin-old", "2026-10-01T09:00:00Z", pinned = true),
			row("pin-new", "2026-12-02T10:00:00Z", pinned = true),
		)

		assertEquals(
			listOf(
				ConversationGroupKind.PINNED to listOf("pin-old", "pin-new"),
				ConversationGroupKind.TODAY to listOf("today"),
			),
			groups(rows),
		)
	}

	@Test
	fun `today yesterday this week and earlier follow the calendar`() {
		val rows = listOf(
			row("today", "2026-12-02T01:00:00Z"),
			row("yesterday", "2026-12-01T23:00:00Z"),
			row("this-week", "2026-11-30T09:00:00Z"),
			row("earlier", "2026-11-29T23:00:00Z"),
		)

		assertEquals(
			listOf(
				ConversationGroupKind.TODAY to listOf("today"),
				ConversationGroupKind.YESTERDAY to listOf("yesterday"),
				ConversationGroupKind.THIS_WEEK to listOf("this-week"),
				ConversationGroupKind.EARLIER to listOf("earlier"),
			),
			groups(rows),
		)
	}

	@Test
	fun `input order is kept inside a group`() {
		// Two rows updated the same day, newest first as upstream sorts them.
		val rows = listOf(
			row("newest", "2026-12-02T11:00:00Z"),
			row("oldest", "2026-12-02T01:00:00Z"),
		)

		assertEquals(
			listOf(ConversationGroupKind.TODAY to listOf("newest", "oldest")),
			groups(rows),
		)
	}

	@Test
	fun `a future timestamp is clamped to today`() {
		val rows = listOf(row("future", "2027-06-01T00:00:00Z"))

		assertEquals(
			listOf(ConversationGroupKind.TODAY to listOf("future")),
			groups(rows),
		)
	}

	@Test
	fun `groups with no rows are not returned`() {
		val rows = listOf(row("old", "2026-01-05T00:00:00Z"))

		assertEquals(
			listOf(ConversationGroupKind.EARLIER to listOf("old")),
			groups(rows),
		)
	}

	@Test
	fun `the week starts on monday by default`() {
		val rows = listOf(
			row("monday", "2026-11-30T00:00:00Z"),
			row("sunday-before", "2026-11-29T23:59:59Z"),
		)

		assertEquals(
			listOf(
				ConversationGroupKind.THIS_WEEK to listOf("monday"),
				ConversationGroupKind.EARLIER to listOf("sunday-before"),
			),
			groups(rows),
		)
	}

	@Test
	fun `a sunday week start moves the boundary one day earlier`() {
		val rows = listOf(
			row("sunday", "2026-11-29T10:00:00Z"),
			row("saturday", "2026-11-28T10:00:00Z"),
		)

		assertEquals(
			listOf(
				ConversationGroupKind.THIS_WEEK to listOf("sunday"),
				ConversationGroupKind.EARLIER to listOf("saturday"),
			),
			groups(rows, weekStart = DayOfWeek.SUNDAY),
		)
	}

	@Test
	fun `a week start of today keeps yesterday yesterday and older rows earlier`() {
		// Wednesday 12-02 is both "today" and the configured week start; the
		// day rules still run first, so Tuesday stays Yesterday and Monday is
		// Earlier rather than "this week".
		val rows = listOf(
			row("tuesday", "2026-12-01T23:00:00Z"),
			row("monday", "2026-11-30T10:00:00Z"),
		)

		assertEquals(
			listOf(
				ConversationGroupKind.YESTERDAY to listOf("tuesday"),
				ConversationGroupKind.EARLIER to listOf("monday"),
			),
			groups(rows, weekStart = DayOfWeek.WEDNESDAY),
		)
	}

	@Test
	fun `the midnight boundary is exclusive on the older side`() {
		val rows = listOf(
			row("midnight", "2026-12-02T00:00:00Z"),
			row("one-ms-before", "2026-12-01T23:59:59.999Z"),
		)

		assertEquals(
			listOf(
				ConversationGroupKind.TODAY to listOf("midnight"),
				ConversationGroupKind.YESTERDAY to listOf("one-ms-before"),
			),
			groups(rows),
		)
	}

	@Test
	fun `pinned is checked before the date, so a pinned future row stays pinned`() {
		val rows = listOf(row("future-pin", "2027-06-01T00:00:00Z", pinned = true))

		assertEquals(
			listOf(ConversationGroupKind.PINNED to listOf("future-pin")),
			groups(rows),
		)
	}

	@Test
	fun `a timestamp is classified by the list zone's local date`() {
		// 09:00Z on the 2nd is still the 2nd in UTC (today), but 23:00 on the
		// 2nd at UTC+14 -- so relative to that zone's 3rd it is yesterday.
		val rows = listOf(row("edge", "2026-12-02T09:00:00Z"))

		assertEquals(
			listOf(ConversationGroupKind.TODAY to listOf("edge")),
			groups(rows),
		)
		assertEquals(
			listOf(ConversationGroupKind.YESTERDAY to listOf("edge")),
			groups(rows, zone = ZoneId.of("+14:00")),
		)
	}
}
