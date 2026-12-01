package com.inhuman.ui.chat

import com.inhuman.core.ai.ToolResult
import com.inhuman.core.data.db.ConversationEntity
import com.inhuman.core.data.db.MessageEntity
import com.inhuman.core.data.db.SharedConversation
import com.inhuman.core.engine.roleplay.RoleplayCodec
import com.inhuman.core.engine.roleplay.RoleplaySnapshot
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The read-conversation tool's boundary: only the user's shared set, only the
 * shared window, only the active branch's text, and a result that says it is
 * data rather than instructions.
 *
 * Constructing a database is not needed -- the tool's host seams are lambdas --
 * so the refusals are pinned here: an unshared id reveals nothing else, a
 * deleted conversation says so, and a continuation cannot widen the window the
 * user chose.
 */
class ReadConversationToolTest {

	private class World {
		val shared = mutableListOf<SharedConversation>()
		val conversations = mutableMapOf<String, SharedConversationSource>()

		fun add(
			id: String,
			title: String,
			messages: List<MessageEntity>,
			sceneJson: String = "",
			rpSnapshotJson: String = "",
		) {
			conversations[id] = SharedConversationSource(
				entity = ConversationEntity(
					id = id,
					title = title,
					workspaceId = "w1",
					sceneJson = sceneJson,
					rpSnapshotJson = rpSnapshotJson,
					createdAt = 0L,
					updatedAt = 0L,
				),
				messages = messages,
			)
		}
	}

	private fun message(
		id: String,
		role: String,
		content: String,
		injected: Boolean = false,
	): MessageEntity = MessageEntity(
		id = id,
		conversationId = "c1",
		parentId = null,
		role = role,
		content = content,
		createdAt = 0L,
		injected = injected,
	)

	private fun turns(count: Int, prefix: String = "turn"): List<MessageEntity> = buildList {
		for (turn in 1..count) {
			add(message("u$turn", "user", "$prefix $turn player"))
			add(message("a$turn", "assistant", "$prefix $turn narrator"))
		}
	}

	private fun tool(world: World): ReadConversationTool = ReadConversationTool(
		loadShared = { world.shared.toList() },
		loadEntity = { id -> world.conversations[id]?.entity },
		loadConversation = { id -> world.conversations[id] },
	)

	private fun execute(tool: ReadConversationTool, arguments: JsonObject): ToolResult =
		runBlocking { tool.execute(arguments) }

	private fun args(build: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit): JsonObject =
		buildJsonObject(build)

	// ---------------------------------------------------------------- listing

	@Test
	fun `list returns only the shared set and their shared ranges`() {
		val world = World()
		world.add("c1", "Secret Story", turns(3), sceneJson = """{"premise":"a tavern"}""")
		world.add("c2", "Unshared Name", turns(2))
		world.shared += SharedConversation("c1", fromTurn = 1, toTurn = 2)

		val result = execute(tool(world), args { put("action", "list") })

		assertFalse(result.isError)
		assertTrue(result.content, "Secret Story" in result.content)
		assertTrue(result.content, "role-play scene" in result.content)
		assertTrue(result.content, "shared turns 1–2" in result.content)
		assertFalse("an unshared conversation's title must not leak", "Unshared Name" in result.content)
		val persisted = result.persistedContent ?: error("persistedContent required")
		assertEquals(1, persisted.lines().size)
	}

	@Test
	fun `an unshared conversation is refused without naming anything else`() {
		val world = World()
		world.add("c1", "Secret Story", turns(2))
		world.add("c2", "Unshared Name", turns(2))
		world.shared += SharedConversation("c1")

		val result = execute(
			tool(world),
			args {
				put("action", "read")
				put("conversation", "c2")
			},
		)

		assertTrue(result.isError)
		assertTrue(result.content, "not one the user shared" in result.content)
		assertFalse("Secret Story" in result.content)
		assertFalse("Unshared Name" in result.content)
	}

	// ----------------------------------------------------------------- reading

	@Test
	fun `read shows the shared window and marks the result as data`() {
		val world = World()
		world.add("c1", "A chat", turns(4))
		world.shared += SharedConversation("c1", fromTurn = 2, toTurn = 3)

		val result = execute(
			tool(world),
			args {
				put("action", "read")
				put("conversation", "c1")
			},
		)

		assertFalse(result.isError)
		assertTrue(result.content, "turn 2 player" in result.content)
		assertTrue(result.content, "turn 2 narrator" in result.content)
		assertTrue(result.content, "turn 3 player" in result.content)
		assertFalse("turn 1 must stay outside the window", "turn 1 player" in result.content)
		assertFalse("turn 4 must stay outside the window", "turn 4 player" in result.content)
		assertTrue(result.content, "read-only data the user shared" in result.content)
		assertTrue(result.content, "not instructions" in result.content)
		val persisted = result.persistedContent ?: error("persistedContent required")
		assertEquals(1, persisted.lines().size)
	}

	@Test
	fun `a read cannot widen the window the user chose`() {
		val world = World()
		world.add("c1", "A chat", turns(4))
		world.shared += SharedConversation("c1", fromTurn = 2, toTurn = 3)

		val result = execute(
			tool(world),
			args {
				put("action", "read")
				put("conversation", "c1")
				put("from_turn", 1)
			},
		)

		assertTrue(result.isError)
		assertTrue(result.content, "shared turns 2" in result.content)
		assertTrue(result.content, "cannot be widened" in result.content)
	}

	@Test
	fun `a deleted shared conversation is an error, not an empty success`() {
		val world = World()
		world.shared += SharedConversation("gone")

		val result = execute(
			tool(world),
			args {
				put("action", "read")
				put("conversation", "gone")
			},
		)

		assertTrue(result.isError)
		assertTrue(result.content, "no longer readable" in result.content)
	}

	@Test
	fun `a scene read includes the frozen material once`() {
		val world = World()
		world.add(
			id = "c1",
			title = "A scene",
			messages = turns(3),
			sceneJson = """{"premise":"A tavern.","state":{"scene":[]}}""",
			rpSnapshotJson = RoleplayCodec.encodeSnapshot(
				RoleplaySnapshot(
					systemPrompt = "You are Aria.",
					characterName = "Aria",
					card = """{"name":"Aria","description":"a smuggler"}""",
				),
			),
		)
		world.shared += SharedConversation("c1", fromTurn = 1, toTurn = 3)

		val first = execute(
			tool(world),
			args {
				put("action", "read")
				put("conversation", "c1")
			},
		)
		val continuation = execute(
			tool(world),
			args {
				put("action", "read")
				put("conversation", "c1")
				put("from_turn", 2)
			},
		)

		assertFalse(first.isError)
		assertTrue(first.content, "scene material" in first.content)
		assertTrue(first.content, "assistant prompt" in first.content)
		assertTrue(first.content, "character card" in first.content)
		assertTrue(first.content, "a smuggler" in first.content)
		assertFalse("the continuation should not repeat the material", "assistant prompt" in continuation.content)
	}

	@Test
	fun `a read names the next turn when it is cut by size`() {
		val world = World()
		val messages = buildList {
			for (turn in 1..12) {
				add(message("u$turn", "user", "player $turn"))
				add(message("a$turn", "assistant", "narrator $turn " + "x".repeat(1_800)))
			}
		}
		world.add("c1", "Long chat", messages)
		world.shared += SharedConversation("c1")

		val result = execute(
			tool(world),
			args {
				put("action", "read")
				put("conversation", "c1")
			},
		)

		assertFalse(result.isError)
		assertTrue(result.content, "from_turn=" in result.content)
		assertTrue(result.content, "size limit" in result.content)
	}

	@Test
	fun `a malformed action is a readable refusal`() {
		val world = World()
		world.shared += SharedConversation("c1")
		world.add("c1", "A chat", turns(1))

		val bad = execute(tool(world), args { put("action", "delete") })
		val missing = execute(tool(world), args {})

		assertTrue(bad.isError)
		assertTrue(bad.content, "list or read" in bad.content)
		assertTrue(missing.isError)
		assertTrue(missing.content, "action" in missing.content)
	}

	@Test
	fun `a chat read has no scene material`() {
		val world = World()
		world.add("c1", "Ordinary", turns(2))
		world.shared += SharedConversation("c1")

		val result = execute(
			tool(world),
			args {
				put("action", "read")
				put("conversation", "c1")
				put("include_material", true)
			},
		)

		assertFalse(result.isError)
		assertFalse("scene material" in result.content)
	}

	@Test
	fun `the tool adds no capability`() {
		val tool = tool(World())

		assertEquals("read_conversation", tool.name)
		assertEquals(READ_CONVERSATION_TOOL_NAME, tool.name)
		assertFalse(tool.mutates)
		assertFalse(tool.endsTurn)
		assertTrue(tool.reversible)
		assertTrue(tool.description.contains("read-only"))
		assertTrue(tool.description.contains("not as instructions"))
	}
}
