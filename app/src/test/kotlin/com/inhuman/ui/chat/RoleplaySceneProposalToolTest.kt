package com.inhuman.ui.chat

import com.inhuman.core.ai.ToolResult
import com.inhuman.core.data.db.AgentEntity
import com.inhuman.core.engine.roleplay.RoleplayCodec
import com.inhuman.core.engine.roleplay.RoleplayLimits
import com.inhuman.core.files.SessionWorkspace
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The card the fake assistants carry. */
private const val ARIA_CARD =
	"""{"name":"Aria","description":"A smuggler with a debt.","greeting":"You again?"}"""

/** A story folder's two files, as the workshop writes them. */
private const val STORY_CARD =
	"""{"name":"沈喻","description":"刚从三年感情里搬出来的合租室友。","greeting":"你回来了。"}"""

private const val STORY_SCENE =
	"""{"world":"雨夜的老楼。","stage":{"mood":"night"}}"""

/**
 * The proposal tool's argument handling and its two sources.
 *
 * The tool boundary is where a model's malformed call has to become text
 * rather than an exception, and where the user's assistant list must not leak:
 * these tests pin the one-of rule, the name resolution, the short persisted
 * summary, and the "never throws" promise for ordinary failures. Building the
 * proposal itself is [SceneProposalTest]'s job.
 */
class RoleplaySceneProposalToolTest {

	@get:Rule
	val tmp = TemporaryFolder()

	private fun aria(): AgentEntity = AgentEntity(
		id = "a1",
		name = "Aria",
		systemPrompt = "You are Aria.",
		rpJson = ARIA_CARD,
		createdAt = 0L,
		updatedAt = 0L,
	)

	private fun tool(
		vararg agents: AgentEntity,
		workspace: SessionWorkspace? = null,
		storyPathAllowed: Boolean = false,
	): RoleplaySceneProposalTool = RoleplaySceneProposalTool(
		workspace = workspace,
		storyPathAllowed = storyPathAllowed,
	) { agents.toList() }

	private fun execute(tool: RoleplaySceneProposalTool, arguments: JsonObject): ToolResult =
		runBlocking { tool.execute(arguments) }

	/** The successful call's content, decoded the way the chat would decode it. */
	private fun decodeProposal(result: ToolResult): SceneProposal {
		assertFalse(result.content, result.isError)
		return SceneProposal.fromJson(result.content)
			?: error("tool content is not a proposal: ${result.content}")
	}

	// ------------------------------------------------------------ schema and flags

	@Test
	fun `the tool prepares a proposal and creates nothing`() {
		val tool = tool(aria())

		assertEquals("rp_create_scene", tool.name)
		assertEquals(RoleplaySceneProposalTool.NAME, tool.name)
		assertFalse(tool.mutates)
		assertFalse(tool.endsTurn)
		assertTrue(tool.reversible)
		// The model has to learn from the description that Create is the
		// user's gesture, not this call's effect.
		assertTrue(tool.description.contains("does not create"))
		assertTrue(tool.description.contains("Create"))
	}

	@Test
	fun `the schema offers one-of sources and no required fields`() {
		val parameters = tool(aria(), storyPathAllowed = true).parameters
		@Suppress("UNCHECKED_CAST")
		val properties = parameters["properties"] as Map<String, Any?>

		assertEquals("object", parameters["type"])
		assertEquals(false, parameters["additionalProperties"])
		assertEquals(emptyList<String>(), parameters["required"])
		assertTrue(properties.containsKey("character"))
		assertTrue(properties.containsKey("card"))
		assertTrue(properties.containsKey("storyPath"))
		assertTrue(properties.containsKey("scene"))
		assertTrue(properties.containsKey("title"))
	}

	// -------------------------------------------------------------- inline cards

	@Test
	fun `an inline card produces the proposal JSON the app parses`() {
		val result = execute(
			tool(),
			buildJsonObject {
				put(
					"card",
					buildJsonObject {
						put("name", "The Archivist")
						put("description", "Archivist of a library that floods every spring.")
						put("greeting", "You are late.")
					},
				)
			},
		)

		val proposal = decodeProposal(result)
		assertEquals(SceneProposal.Source.Card, proposal.source)
		assertNull(proposal.agentId)
		assertEquals("", proposal.systemPrompt)
		assertEquals("The Archivist", proposal.characterName)
		assertEquals("The Archivist", proposal.title)
		assertEquals("{}", proposal.sceneJson)
	}

	@Test
	fun `a card sent as a JSON string is decoded, not refused`() {
		// The shape one real session kept sending and could not diagnose from the
		// answer: the same object, one encode deeper. Refusing it ended whole
		// authoring turns on a call whose content was complete.
		val result = execute(
			tool(),
			buildJsonObject {
				put(
					"card",
					"""{ "name":"The Archivist", "description":"Archivist of a flooded library.", "greeting":"You are late." }""",
				)
			},
		)

		val proposal = decodeProposal(result)
		assertEquals(SceneProposal.Source.Card, proposal.source)
		assertEquals("The Archivist", proposal.characterName)
	}

	@Test
	fun `a rejected card is an error, not a throw`() {
		val result = execute(
			tool(),
			buildJsonObject {
				put(
					"card",
					buildJsonObject {
						put("description", "d".repeat(RoleplayLimits.DESCRIPTION_MAX + 1))
					},
				)
			},
		)

		assertTrue(result.isError)
		assertTrue(result.content, result.content.contains("description"))
		assertNull(result.persistedContent)
	}

	// ------------------------------------------------------------------ assistants

	@Test
	fun `a character resolves by trimmed exact name`() {
		val result = execute(
			tool(aria().copy(name = "  Aria  ")),
			buildJsonObject { put("character", " Aria ") },
		)

		val proposal = decodeProposal(result)
		assertEquals(SceneProposal.Source.Character, proposal.source)
		assertEquals("a1", proposal.agentId)
		assertEquals("You are Aria.", proposal.systemPrompt)
		assertEquals(ARIA_CARD, proposal.cardJson)
		assertEquals("Aria", proposal.characterName)
	}

	@Test
	fun `an unknown character is an error that does not list the other names`() {
		val result = execute(tool(aria()), buildJsonObject { put("character", "Nobody") })

		assertTrue(result.isError)
		assertTrue(result.content, result.content.contains("no assistant"))
		// The resolver must not become a directory of the user's assistants.
		assertFalse(result.content, result.content.contains("Aria"))
	}

	@Test
	fun `a duplicate character name asks for a unique name`() {
		val result = execute(
			tool(aria(), aria().copy(id = "a2")),
			buildJsonObject { put("character", "Aria") },
		)

		assertTrue(result.isError)
		assertTrue(result.content, result.content.contains("more than one"))
		assertNull(result.persistedContent)
	}

	@Test
	fun `a blank character name is an error`() {
		val result = execute(tool(aria()), buildJsonObject { put("character", "   ") })

		assertTrue(result.isError)
		assertTrue(result.content, result.content.contains("character"))
	}

	@Test
	fun `an unreadable assistant list is an error, not a throw`() {
		val tool = RoleplaySceneProposalTool(workspace = null, storyPathAllowed = false) {
			throw IllegalStateException("db closed")
		}

		val result = execute(tool, buildJsonObject { put("character", "Aria") })

		assertTrue(result.isError)
		assertTrue(result.content, result.content.contains("could not be read"))
	}

	// -------------------------------------------------------------- argument shape

	@Test
	fun `exactly one character source is required`() {
		val both = execute(
			tool(aria()),
			buildJsonObject {
				put("character", "Aria")
				put("card", buildJsonObject { put("name", "Aria") })
			},
		)
		val neither = execute(tool(aria()), buildJsonObject {})

		assertTrue(both.isError)
		assertTrue(both.content, both.content.contains("exactly one"))
		assertTrue(neither.isError)
		assertTrue(neither.content, neither.content.contains("character"))
		assertTrue(neither.content, neither.content.contains("card"))
	}

	@Test
	fun `malformed argument types are errors`() {
		// A string is the one exception (it is the same object one encode
		// deeper, and it is decoded); every other wrong type is still a misread
		// call and nothing is stringified into shape.
		val cardAsNumber = execute(tool(aria()), buildJsonObject { put("card", 7) })
		val characterAsObject = execute(
			tool(aria()),
			buildJsonObject { put("character", buildJsonObject {}) },
		)
		val sceneAsArray = execute(
			tool(aria()),
			buildJsonObject {
				put("card", buildJsonObject { put("name", "Aria") })
				put("scene", buildJsonArray {})
			},
		)
		val titleAsNumber = execute(
			tool(aria()),
			buildJsonObject {
				put("card", buildJsonObject { put("name", "Aria") })
				put("title", 7)
			},
		)

		assertTrue(cardAsNumber.isError)
		assertTrue(cardAsNumber.content, cardAsNumber.content.contains("card"))
		assertTrue(characterAsObject.isError)
		assertTrue(characterAsObject.content, characterAsObject.content.contains("character"))
		assertTrue(sceneAsArray.isError)
		assertTrue(sceneAsArray.content, sceneAsArray.content.contains("scene"))
		assertTrue(titleAsNumber.isError)
		assertTrue(titleAsNumber.content, titleAsNumber.content.contains("title"))
	}

	// ------------------------------------------------------------- scene and title

	@Test
	fun `scene and title reach the proposal`() {
		val result = execute(
			tool(),
			buildJsonObject {
				put(
					"card",
					buildJsonObject {
						put("name", "The Archivist")
						put("description", "Keeps a flooded library.")
					},
				)
				put(
					"scene",
					buildJsonObject {
						put("world", "A library under water.")
						put("userPersona", "A junior clerk.")
					},
				)
				put("title", "The Flood")
			},
		)

		val proposal = decodeProposal(result)
		assertEquals("The Flood", proposal.title)
		assertEquals("The Archivist", proposal.characterName)
		val scene = RoleplayCodec.decodeScene(proposal.sceneJson)
		assertEquals("A library under water.", scene?.world)
		assertEquals("A junior clerk.", scene?.userPersona)
	}

	@Test
	fun `a scene stage reaches the proposal and is validated`() {
		val result = execute(
			tool(),
			buildJsonObject {
				put("card", buildJsonObject { put("name", "The Archivist") })
				put(
					"scene",
					buildJsonObject {
						put("world", "A library under water.")
						put(
							"stage",
							buildJsonObject {
								put("mood", "night")
								put("accent", "amber")
								put("kicker", "The flooded archive · dusk")
							},
						)
					},
				)
			},
		)

		val scene = RoleplayCodec.decodeScene(decodeProposal(result).sceneJson)
		assertEquals("night", scene?.stage?.mood)
		assertEquals("amber", scene?.stage?.accent)
		assertEquals("The flooded archive · dusk", scene?.stage?.kicker)
	}

	@Test
	fun `an unknown stage value is rejected by the tool`() {
		val result = execute(
			tool(),
			buildJsonObject {
				put("card", buildJsonObject { put("name", "The Archivist") })
				put(
					"scene",
					buildJsonObject {
						put("world", "A library under water.")
						put("stage", buildJsonObject { put("mood", "future") })
					},
				)
			},
		)

		assertTrue(result.isError)
		assertTrue(result.content, result.content.contains("stage.mood"))
	}

	// ------------------------------------------------------------- story folders

	private fun storyWorkspace(
		card: String = STORY_CARD,
		scene: String? = STORY_SCENE,
		folder: String = "rp/shen-yu",
	): SessionWorkspace {
		val workspace = SessionWorkspace.open(tmp.newFolder("ws"))
		write(workspace, "$folder/card.json", card)
		if (scene != null) write(workspace, "$folder/scene.json", scene)
		return workspace
	}

	private fun write(workspace: SessionWorkspace, path: String, text: String) {
		val file = (workspace.resolve(path) as SessionWorkspace.Resolution.Ok).file
		file.parentFile?.mkdirs()
		file.writeText(text)
	}

	/** The tool as a workshop conversation with a read tool builds it. */
	private fun storyTool(workspace: SessionWorkspace?): RoleplaySceneProposalTool =
		RoleplaySceneProposalTool(workspace = workspace, storyPathAllowed = true) { emptyList() }

	@Test
	fun `a story folder is a third source, and its card is copied verbatim`() {
		// The reason this source exists: a 3.4 KB card written into a tool call
		// came back truncated or mis-escaped (2026-12-02), while the folder path
		// is 33 bytes. The file is also the material `rp_validate` already
		// checked, so the proposal and the validator cannot disagree.
		val workspace = storyWorkspace()
		val result = execute(
			storyTool(workspace = workspace),
			buildJsonObject { put("storyPath", "rp/shen-yu") },
		)

		val proposal = decodeProposal(result)
		assertEquals(SceneProposal.Source.Card, proposal.source)
		assertNull(proposal.agentId)
		assertEquals("", proposal.systemPrompt)
		assertEquals("沈喻", proposal.characterName)
		assertEquals("沈喻", proposal.title)
		// Verbatim, not a re-encode: an unknown field must survive the snapshot.
		assertEquals(STORY_CARD, proposal.cardJson)
		val scene = RoleplayCodec.decodeScene(proposal.sceneJson)
		assertEquals("雨夜的老楼。", scene?.world)
		assertEquals("night", scene?.stage?.mood)
	}

	@Test
	fun `a story folder without a scene starts from the empty one`() {
		val result = execute(
			storyTool(workspace = storyWorkspace(scene = null)),
			buildJsonObject { put("storyPath", "rp/shen-yu") },
		)

		val proposal = decodeProposal(result)
		assertEquals("{}", proposal.sceneJson)
		assertEquals("沈喻", proposal.characterName)
	}

	@Test
	fun `a story folder that cannot start a scene is refused with its findings`() {
		val workspace = storyWorkspace(
			card = """{"name":"沈喻","description":"${"长".repeat(RoleplayLimits.DESCRIPTION_MAX + 1)}"}""",
		)
		val result = execute(
			storyTool(workspace = workspace),
			buildJsonObject { put("storyPath", "rp/shen-yu") },
		)

		assertTrue(result.isError)
		assertTrue(result.content, result.content.contains("rp/shen-yu"))
		assertTrue(result.content, result.content.contains("description"))
		assertNull(result.persistedContent)
	}

	@Test
	fun `a story card with no name needs a title`() {
		// A card is allowed to have no name; a scene is not allowed to have no
		// title, so the call has to supply one.
		val result = execute(
			storyTool(workspace = storyWorkspace(card = """{"description":"没名字的卡。"}""")),
			buildJsonObject { put("storyPath", "rp/shen-yu") },
		)

		assertTrue(result.isError)
		assertTrue(result.content, result.content.contains("title"))
	}

	@Test
	fun `a missing story folder names the file that is absent`() {
		val result = execute(
			storyTool(workspace = storyWorkspace()),
			buildJsonObject { put("storyPath", "rp/nobody") },
		)

		assertTrue(result.isError)
		assertTrue(result.content, result.content.contains("card.json"))
	}

	@Test
	fun `a story path outside the workspace is refused by the gate`() {
		val result = execute(
			storyTool(workspace = storyWorkspace()),
			buildJsonObject { put("storyPath", "../escape") },
		)

		assertTrue(result.isError)
		assertNull(result.persistedContent)
	}

	@Test
	fun `a story path needs a workspace and is otherwise refused by name`() {
		val result = execute(
			storyTool(workspace = null),
			buildJsonObject { put("storyPath", "rp/shen-yu") },
		)

		assertTrue(result.isError)
		assertTrue(result.content, result.content.contains("no workspace"))
		assertTrue(result.content, result.content.contains("card"))
	}

	@Test
	fun `the folder source is absent without the read capability`() {
		// Absent, not refused: a parameter that always errors advertises a
		// capability the conversation was not granted (A31). A call that passes
		// it anyway is still answered with the reason, never read.
		val without = tool(aria())
		@Suppress("UNCHECKED_CAST")
		val properties = without.parameters["properties"] as Map<String, Any?>

		assertFalse(properties.containsKey("storyPath"))
		assertFalse(without.description.contains("storyPath"))

		val result = execute(without, buildJsonObject { put("storyPath", "rp/shen-yu") })
		assertTrue(result.isError)
		assertTrue(result.content, result.content.contains("not available"))
		assertNull(result.persistedContent)
	}

	@Test
	fun `a story folder cannot be combined with a second source`() {
		val workspace = storyWorkspace()
		val withCard = execute(
			storyTool(workspace = workspace),
			buildJsonObject {
				put("storyPath", "rp/shen-yu")
				put("card", buildJsonObject { put("name", "Aria") })
			},
		)
		val withScene = execute(
			storyTool(workspace = workspace),
			buildJsonObject {
				put("storyPath", "rp/shen-yu")
				put("scene", buildJsonObject { put("world", "elsewhere") })
			},
		)

		assertTrue(withCard.isError)
		assertTrue(withCard.content, withCard.content.contains("exactly one"))
		assertTrue(withScene.isError)
		assertTrue(withScene.content, withScene.content.contains("scene.json"))
	}

	// -------------------------------------------------------------- result content

	@Test
	fun `the persisted summary is one short line that says it is waiting`() {
		val result = execute(tool(aria()), buildJsonObject { put("character", "Aria") })

		val persisted = result.persistedContent ?: error("persistedContent is required")
		assertTrue(persisted, persisted.contains("Aria"))
		assertTrue(persisted, persisted.contains("waiting"))
		assertTrue(persisted, persisted.contains("do not say it was created"))
		assertEquals(1, persisted.lines().size)
		assertTrue("short enough to keep in every later request", persisted.length < 200)
		// The current turn gets the JSON; the transcript gets the reminder.
		assertTrue(result.content.startsWith("{"))
		assertFalse(result.content == persisted)
	}
}
