package com.inhuman.ui.chat

import com.inhuman.core.data.db.ConversationEntity
import com.inhuman.core.data.db.MessageEntity
import com.inhuman.core.data.db.SharedConversation
import com.inhuman.core.engine.roleplay.RoleplayCodec
import com.inhuman.core.engine.roleplay.RoleplaySnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What one shared-conversation read contains, and what it refuses to contain.
 *
 * The tool is a read of the user's own record handed over on purpose, so the
 * invariants are about the *shape*: player/narrator text only, active-branch
 * turns only, the stored machine `@@state` line hidden, the frozen scene
 * material instead of the live assistant, and a truncation that names the next
 * turn instead of silently stopping.
 */
class SharedConversationTextTest {

	private fun message(
		id: String,
		role: String,
		content: String,
		injected: Boolean = false,
		error: String? = null,
		toolCallsJson: String? = null,
		reasoning: String? = null,
		createdAt: Long = 0L,
	): MessageEntity = MessageEntity(
		id = id,
		conversationId = "c1",
		parentId = null,
		role = role,
		content = content,
		reasoning = reasoning,
		error = error,
		toolCallsJson = toolCallsJson,
		createdAt = createdAt,
		injected = injected,
	)

	private fun conversation(
		title: String = "A story",
		sceneJson: String = "",
		rpSnapshotJson: String = "",
	): ConversationEntity = ConversationEntity(
		id = "c1",
		title = title,
		workspaceId = "w1",
		sceneJson = sceneJson,
		rpSnapshotJson = rpSnapshotJson,
		createdAt = 0L,
		updatedAt = 0L,
	)

	private fun shared(from: Int? = null, to: Int? = null): SharedConversation =
		SharedConversation("c1", fromTurn = from, toTurn = to)

	@Test
	fun `a read keeps player and narrator text and drops the machinery`() {
		val messages = listOf(
			message("m0", "assistant", "Welcome to the inn."),
			message("m1", "user", "I step inside."),
			message("m2", "assistant", "The door closes behind you."),
			message("m3", "tool", "tool output must not be shared"),
			message("m4", "assistant", "", toolCallsJson = "[]"),
			message("m5", "user", "I wait.", injected = true),
			message("m6", "assistant", "A minute passes."),
			message("m7", "user", "I leave."),
			message("m8", "assistant", "The inn fades.", reasoning = "hidden reasoning"),
		)
		val rendered = SharedConversationText.render(shared(1, 2), messages, from = 1, to = 2)

		assertTrue(rendered.transcript, "[opening] narrator: Welcome to the inn." in rendered.transcript)
		assertTrue(rendered.transcript, "[turn 1] player: I step inside." in rendered.transcript)
		assertTrue(rendered.transcript, "The door closes behind you." in rendered.transcript)
		assertTrue(rendered.transcript, "player (in-turn): I wait." in rendered.transcript)
		assertTrue(rendered.transcript, "[turn 2] player: I leave." in rendered.transcript)
		assertTrue(rendered.transcript, "The inn fades." in rendered.transcript)
		assertFalse("tool output is not shared", "tool output must not be shared" in rendered.transcript)
		assertFalse("reasoning is not shared", "hidden reasoning" in rendered.transcript)
		assertNull(rendered.nextTurn)
		assertTrue(rendered.turns!!.first == 1 && rendered.turns.last == 2)
	}

	@Test
	fun `the opening greeting is shown only with the first shared turn`() {
		val messages = listOf(
			message("m0", "assistant", "Welcome to the inn."),
			message("m1", "user", "I step inside."),
			message("m2", "assistant", "The door closes."),
			message("m3", "user", "Another night."),
			message("m4", "assistant", "The same corner table."),
		)

		val first = SharedConversationText.render(shared(1, 2), messages, from = 1, to = 2)
		val later = SharedConversationText.render(shared(2, 2), messages, from = 2, to = 2)

		assertTrue("Welcome to the inn." in first.transcript)
		assertTrue("The door closes." in first.transcript)
		assertFalse("Welcome to the inn." in later.transcript)
		assertTrue("The same corner table." in later.transcript)
	}

	@Test
	fun `the stored status protocol line is hidden from the story`() {
		val messages = listOf(
			message("m1", "user", "Look outside."),
			message("m2", "assistant", "Rain, and a closed door.\n@@state time=midnight; place=inn"),
		)
		val rendered = SharedConversationText.render(shared(1, 1), messages, from = 1, to = null)

		assertTrue(rendered.transcript, "Rain, and a closed door." in rendered.transcript)
		assertFalse("@state is machine data", "@@state" in rendered.transcript)
	}

	@Test
	fun `an error row is skipped but still counts as a turn`() {
		val messages = listOf(
			message("m1", "user", "First."),
			message("m2", "assistant", "Failed answer.", error = "HTTP 500"),
			message("m3", "user", "Second."),
			message("m4", "assistant", "A real answer."),
		)
		val rendered = SharedConversationText.render(shared(1, 2), messages, from = 1, to = 2)

		assertFalse("Failed answer." in rendered.transcript)
		assertTrue(rendered.transcript, "[turn 2] player: Second." in rendered.transcript)
		assertEquals(2, SharedConversationText.totalTurns(messages))
	}

	@Test
	fun `a rewind shorter than the shared window says so`() {
		val messages = listOf(
			message("m1", "user", "First."),
			message("m2", "assistant", "Reply."),
		)
		val rendered = SharedConversationText.render(shared(1, 5), messages, from = 1, to = 5)

		assertTrue(rendered.truncatedByBranch)
		assertNull(rendered.nextTurn)
	}

	@Test
	fun `a long window is cut with the next turn named`() {
		val messages = mutableListOf<MessageEntity>()
		for (turn in 1..12) {
			messages += message("u$turn", "user", "player line $turn")
			messages += message("a$turn", "assistant", "narrator line $turn " + "x".repeat(1_800))
		}
		val rendered = SharedConversationText.render(shared(), messages, from = 1, to = null)

		assertTrue(rendered.nextTurn != null)
		val next = rendered.nextTurn!!
		assertTrue(rendered.transcript, "[turn 1] player: player line 1" in rendered.transcript)
		val continuation = SharedConversationText.render(shared(), messages, from = next, to = null)
		assertTrue(
			continuation.transcript,
			"player line $next" in continuation.transcript,
		)
	}

	@Test
	fun `scene material comes from the frozen snapshot and the scene json`() {
		val entity = conversation(
			sceneJson = """
				{"premise":"A rain-soaked tavern.","userPersona":"A traveler.",
				 "state":{"scene":[{"id":"time","label":"Time","kind":"text","text":"midnight"}]}}
			""".trimIndent(),
			rpSnapshotJson = RoleplayCodec.encodeSnapshot(
				RoleplaySnapshot(
					systemPrompt = "You are Aria, a smuggler.",
					characterName = "Aria",
					card = """{"name":"Aria","description":"A smuggler with a debt."}""",
				),
			),
		)
		val material = SharedConversationText.material(entity) ?: error("a scene has material")

		assertTrue(material, "Aria" in material)
		assertTrue(material, "You are Aria, a smuggler." in material)
		assertTrue(material, "A smuggler with a debt." in material)
		assertTrue(material, "A rain-soaked tavern." in material)
		assertTrue(material, "midnight" in material)
		assertTrue(material, "display/context data" in material)
	}

	@Test
	fun `an ordinary chat has no material`() {
		assertNull(SharedConversationText.material(conversation(sceneJson = "")))
	}

	@Test
	fun `scene titles use the conversation title and a fallback`() {
		assertEquals("A story", SharedConversationText.title(conversation()))
		assertEquals("Untitled conversation", SharedConversationText.title(conversation(title = "  ")))
	}
}
