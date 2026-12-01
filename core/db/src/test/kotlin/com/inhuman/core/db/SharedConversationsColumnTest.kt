package com.inhuman.core.db

import com.inhuman.core.data.db.SharedConversation
import com.inhuman.core.data.db.SharedConversationsColumn
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The one encoding for `workspaces.readableConversationsJson`.
 *
 * The value is a permission-like list written only by the user's sheet, so the
 * decoding contract matters: malformed or hostile JSON must read as "nothing is
 * shared", never as a wider set; ranges are normalized (ordered, positive) so
 * the tool can enforce a window; duplicates cannot appear twice.
 */
class SharedConversationsColumnTest {

	@Test
	fun `an empty list encodes to the empty string`() {
		assertEquals("", SharedConversationsColumn.encode(emptyList()))
		assertEquals(emptyList<SharedConversation>(), SharedConversationsColumn.decode(""))
		assertEquals(emptyList<SharedConversation>(), SharedConversationsColumn.decode(null))
	}

	@Test
	fun `entries round-trip and unbounded sides stay null`() {
		val entries = listOf(
			SharedConversation("c1", fromTurn = 12, toTurn = 18),
			SharedConversation("c2"),
			SharedConversation("c3", fromTurn = 5),
			SharedConversation("c4", toTurn = null),
		)

		assertEquals(entries, SharedConversationsColumn.decode(SharedConversationsColumn.encode(entries)))
	}

	@Test
	fun `a reversed range is ordered and blank ids are dropped`() {
		val decoded = SharedConversationsColumn.decode(
			"""[
				{"id":"c1","from":18,"to":12},
				{"id":"  ","from":1,"to":2},
				{"id":"c2","from":null,"to":5}
			]""",
		)

		assertEquals(
			listOf(
				SharedConversation("c1", fromTurn = 12, toTurn = 18),
				SharedConversation("c2", fromTurn = null, toTurn = 5),
			),
			decoded,
		)
	}

	@Test
	fun `duplicates keep one entry`() {
		val entries = listOf(
			SharedConversation("c1", fromTurn = 1, toTurn = 4),
			SharedConversation("c1", fromTurn = 2, toTurn = 6),
		)

		val encoded = SharedConversationsColumn.encode(entries)
		assertEquals(1, SharedConversationsColumn.decode(encoded).size)
	}

	@Test
	fun `malformed json is an empty share`() {
		assertEquals(emptyList<SharedConversation>(), SharedConversationsColumn.decode("not json"))
		assertEquals(emptyList<SharedConversation>(), SharedConversationsColumn.decode("""{"id":"c1"}"""))
		assertEquals(emptyList<SharedConversation>(), SharedConversationsColumn.decode("""[1,2,3]"""))
		assertEquals(emptyList<SharedConversation>(), SharedConversationsColumn.decode("""[{"id":7}]"""))
	}

	@Test
	fun `a stringly typed range is ignored rather than guessed`() {
		assertEquals(
			listOf(SharedConversation("c1", fromTurn = null, toTurn = 18)),
			SharedConversationsColumn.decode("""[{"id":"c1","from":"12","to":18}]"""),
		)
	}
}
