package com.inhuman.ui.chat

import com.inhuman.core.ai.ChatProvider
import com.inhuman.core.ai.ChatRequest
import com.inhuman.core.ai.FinishReason
import com.inhuman.core.ai.RemoteModel
import com.inhuman.core.ai.Role
import com.inhuman.core.ai.StreamChunk
import com.inhuman.core.ai.ToolResult
import com.inhuman.core.data.db.AgentEntity
import com.inhuman.core.data.db.TrialBudget
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The rehearsal subagent's contract: a child player that decides each line from
 * the character's last reply, one bounded character request per round, the same
 * system projection a created scene sends, and a budget that is spent exactly
 * once per provider request.
 *
 * The device cannot verify this path (both sides are provider calls), so the
 * invariants are pinned here: the child's only tool is the staging call, the
 * parent gets the transcript and never the child's own context, a malformed
 * call never spends, and a failure returns what ran.
 */
class RoleplayRehearsalToolTest {

	private sealed interface PlayerTurn {
		data class Speak(val line: String) : PlayerTurn
		data class Note(val text: String) : PlayerTurn
	}

	/**
	 * Answers the child when the offered tool is `speak`, and the character
	 * otherwise; the two queues must line up with the loop's requests.
	 */
	private inner class FakeProvider(
		private val playerTurns: MutableList<PlayerTurn> = mutableListOf(),
		private val characterReplies: MutableList<String> = mutableListOf(),
		private val playerFailure: String? = null,
		private val characterFailure: String? = null,
		private val twoSpeaksInOneTurn: Boolean = false,
		private val opaqueProviderState: Boolean = false,
	) : ChatProvider {
		override val id = "fake"
		val childRequests = mutableListOf<ChatRequest>()
		val characterRequests = mutableListOf<ChatRequest>()

		override suspend fun listModels(): List<RemoteModel> = emptyList()

		override fun stream(request: ChatRequest): Flow<StreamChunk> = flow {
			val isChild = request.tools.any { it.name == "speak" }
			if (isChild) {
				childRequests += request
				if (playerFailure != null) {
					emit(StreamChunk.Failure(playerFailure))
					return@flow
				}
				when (val turn = playerTurns.removeFirstOrNull()) {
					is PlayerTurn.Note -> {
						emit(StreamChunk.TextDelta(turn.text))
						emit(StreamChunk.Finish(FinishReason.Stop))
					}
					is PlayerTurn.Speak -> {
						emit(
							StreamChunk.ToolCallStart(
								0,
								"call-${childRequests.size}",
								"speak",
								itemId = if (opaqueProviderState) "fc-1" else null,
							),
						)
						emit(StreamChunk.ToolCallDelta(0, inputDelta = speakArguments(turn.line)))
						emit(StreamChunk.ToolCallEnd(0))
						if (opaqueProviderState) {
							emit(StreamChunk.ToolCallSignature(0, "gemini-sig"))
							emit(StreamChunk.ProviderState("""{"encrypted_content":"opaque"}"""))
						}
						if (twoSpeaksInOneTurn && playerTurns.isNotEmpty()) {
							emit(StreamChunk.ToolCallStart(1, "call-${childRequests.size}-2", "speak"))
							emit(
								StreamChunk.ToolCallDelta(
									1,
									inputDelta = speakArguments("second line in the same turn"),
								),
							)
							emit(StreamChunk.ToolCallEnd(1))
						}
						emit(StreamChunk.Finish(FinishReason.ToolCalls))
					}
					null -> {
						emit(StreamChunk.TextDelta("the player had nothing left to say"))
						emit(StreamChunk.Finish(FinishReason.Stop))
					}
				}
			} else {
				characterRequests += request
				if (characterFailure != null) {
					emit(StreamChunk.Failure(characterFailure))
					return@flow
				}
				emit(StreamChunk.TextDelta(characterReplies.removeFirstOrNull() ?: "a reply"))
				emit(StreamChunk.Finish(FinishReason.Stop))
			}
		}
	}

	private fun speakArguments(line: String): String =
		buildJsonObject { put("line", line) }.toString()

	private fun tool(
		provider: ChatProvider,
		budget: () -> TrialBudget? = { TrialBudget.Remaining(23) },
		allowedModels: List<String> = emptyList(),
		agents: List<AgentEntity> = emptyList(),
		reasoning: AuxiliaryReasoning = AuxiliaryReasoning(thinking = false, effort = null),
	): RoleplayRehearsalTool = RoleplayRehearsalTool(
		provider = provider,
		inheritedModel = "player-model",
		allowedModels = allowedModels,
		reasoning = reasoning,
		takeBudget = { budget() },
		loadAgents = { agents },
	)

	private fun cardArguments(
		goal: String = "test the voice",
		rounds: Int = 3,
		model: String? = null,
		card: JsonObject = defaultCard(),
		scene: JsonObject? = defaultScene(),
	): JsonObject = buildJsonObject {
		put("card", card)
		scene?.let { put("scene", it) }
		put("goal", goal)
		put("rounds", rounds)
		model?.let { put("model", it) }
	}

	private fun defaultCard(): JsonObject = buildJsonObject {
		put("name", "Aria")
		put("description", "A smuggler with a debt.")
		put("greeting", "You again?")
	}

	private fun defaultScene(): JsonObject = buildJsonObject {
		put("premise", "A rain-soaked tavern at closing time.")
		put("userPersona", "A traveler with an offer.")
		put("stage", buildJsonObject { put("kicker", "never in the prompt") })
	}

	private fun execute(tool: RoleplayRehearsalTool, arguments: JsonObject): ToolResult =
		runBlocking { tool.execute(arguments) }

	// ------------------------------------------------------------- the loop

	@Test
	fun `the player sees each reply before deciding the next line`() {
		val provider = FakeProvider(
			playerTurns = mutableListOf(
				PlayerTurn.Speak("I heard you were looking for me."),
				PlayerTurn.Speak("Then who is the debt owed to?"),
			),
			characterReplies = mutableListOf(
				"The smuggler does not look up.",
				"Not to you.",
			),
		)
		var left = 23
		val out = execute(
			tool(provider, budget = { left -= 1; TrialBudget.Remaining(left) }),
			cardArguments(rounds = 2),
		)

		assertFalse(out.content, out.isError)
		assertTrue(out.content, "1. player: I heard you were looking for me." in out.content)
		assertTrue(out.content, "character: The smuggler does not look up." in out.content)
		assertTrue(out.content, "2. player: Then who is the debt owed to?" in out.content)
		assertTrue(out.content, "character: Not to you." in out.content)
		assertTrue(out.content, "budget: 19 request(s) left" in out.content)
		assertTrue(out.content, "simulation" in out.content)
		assertTrue(out.content, "not simulated" in out.content)

		assertEquals(2, provider.characterRequests.size)
		assertEquals(2, provider.childRequests.size)

		// The character gets the same blocks a created scene sends: the card,
		// the scene, and the rules -- and never the display-only stage.
		val firstSystem = provider.characterRequests[0].messages.first().content
		assertTrue(firstSystem, "[CHARACTER CARD" in firstSystem)
		assertTrue(firstSystem, "[SCENE" in firstSystem)
		assertTrue(firstSystem, "[ROLE-PLAY RULES" in firstSystem)
		assertFalse("the stage is display-only", "never in the prompt" in firstSystem)

		// The wire-only kickoff and the stored greeting come before the first line.
		val firstMessages = provider.characterRequests[0].messages
		assertEquals(4, firstMessages.size)
		assertEquals("You again?", firstMessages[2].content)
		assertEquals("I heard you were looking for me.", firstMessages[3].content)
		// The second request carries the first exchange and the next line.
		val secondMessages = provider.characterRequests[1].messages
		assertEquals(6, secondMessages.size)
		assertEquals("The smuggler does not look up.", secondMessages[4].content)
		assertEquals("Then who is the debt owed to?", secondMessages[5].content)

		// The child is the player, gets one tool, and is told the goal and role.
		val child = provider.childRequests[0]
		assertEquals("player-model", child.model)
		assertEquals(1, child.tools.size)
		assertEquals("speak", child.tools.single().name)
		val childSystem = child.messages.first().content
		assertTrue(childSystem, "test player" in childSystem)
		assertTrue(childSystem, "Test goal: test the voice" in childSystem)
		assertTrue(childSystem, "A traveler with an offer." in childSystem)
		// The player never receives the character's system blocks.
		assertFalse(childSystem, "[CHARACTER CARD" in childSystem)
		assertFalse(childSystem, "[SCENE" in childSystem)
	}

	@Test
	fun `the character turn carries the conversation's reasoning, the player does not`() {
		// The character is the scene being rehearsed, so it sends what a real
		// scene turn sends. The player is a simulator: it asks for no thinking of
		// its own, and its ceiling -- not a dropped field -- carries a provider
		// that reasons anyway.
		val provider = FakeProvider(
			playerTurns = mutableListOf(PlayerTurn.Speak("Hello."), PlayerTurn.Note("done")),
			characterReplies = mutableListOf("A reply."),
		)
		val out = execute(
			tool(provider, reasoning = AuxiliaryReasoning(thinking = true, effort = "max")),
			cardArguments(rounds = 1),
		)

		assertFalse(out.content, out.isError)
		val character = provider.characterRequests.single()
		assertEquals(true, character.thinking)
		assertEquals("max", character.reasoningEffort)
		val child = provider.childRequests.single()
		assertEquals(false, child.thinking)
		assertTrue((child.maxTokens ?: 0) > 512)
	}

	@Test
	fun `opaque provider state travels with the child turn it belongs to`() {
		val provider = FakeProvider(
			playerTurns = mutableListOf(
				PlayerTurn.Speak("Hello."),
				PlayerTurn.Note("done"),
			),
			characterReplies = mutableListOf("A reply."),
			opaqueProviderState = true,
		)
		val out = execute(tool(provider), cardArguments(rounds = 2))

		assertFalse(out.content, out.isError)
		val assistant = provider.childRequests[1].messages.first { it.role == Role.Assistant }
		assertEquals("""[{"encrypted_content":"opaque"}]""", assistant.providerState)
		val call = assistant.toolCalls.single()
		assertEquals("fc-1", call.providerItemId)
		assertEquals("gemini-sig", call.thoughtSignature)
	}

	@Test
	fun `the round limit stops before asking the player again`() {
		val provider = FakeProvider(
			playerTurns = mutableListOf(
				PlayerTurn.Speak("First line."),
				PlayerTurn.Speak("A line that must not be reached."),
			),
			characterReplies = mutableListOf("A reply."),
		)
		val out = execute(tool(provider), cardArguments(rounds = 1))

		assertFalse(out.isError)
		assertTrue(out.content, "round limit (1)" in out.content)
		assertTrue(out.content, "1 round(s)" in out.content)
		assertEquals(1, provider.characterRequests.size)
		assertEquals(1, provider.childRequests.size)
	}

	@Test
	fun `a player note ends the run before any character request`() {
		val provider = FakeProvider(
			playerTurns = mutableListOf(PlayerTurn.Note("It stayed in voice throughout.")),
		)
		val out = execute(tool(provider), cardArguments(rounds = 3))

		assertFalse(out.isError)
		assertTrue(out.content, "0 round(s)" in out.content)
		assertTrue(out.content, "the player finished" in out.content)
		assertTrue(out.content, "It stayed in voice throughout." in out.content)
		assertTrue(provider.characterRequests.isEmpty())
	}

	@Test
	fun `a second speak in one turn is refused without a second character request`() {
		val provider = FakeProvider(
			playerTurns = mutableListOf(
				PlayerTurn.Speak("First line."),
				PlayerTurn.Note("done"),
			),
			characterReplies = mutableListOf("A reply."),
			twoSpeaksInOneTurn = true,
		)
		val out = execute(tool(provider), cardArguments(rounds = 2))

		assertFalse(out.isError)
		assertEquals(1, provider.characterRequests.size)
		assertEquals(2, provider.childRequests.size)
		// The second child request answers both calls: the character's reply
		// and the refusal for the call that was not sent.
		val results = provider.childRequests[1].messages.filter { it.role == Role.Tool }
		assertEquals(2, results.size)
		assertEquals("A reply.", results[0].content)
		assertTrue(results[1].content, "Only one speak per turn" in results[1].content)
	}

	// ----------------------------------------------------- budget and limits

	@Test
	fun `a malformed call never spends a request`() {
		var taken = 0
		val provider = FakeProvider()
		val both = execute(
			tool(provider, budget = { taken++; TrialBudget.Remaining(23) }),
			buildJsonObject {
				put("character", "Aria")
				put("card", defaultCard())
			},
		)
		val neither = execute(tool(provider, budget = { taken++; TrialBudget.Remaining(23) }), buildJsonObject {})

		assertTrue(both.isError)
		assertTrue(both.content, "exactly one" in both.content)
		assertTrue(neither.isError)
		assertTrue(neither.content, "character" in neither.content)
		assertEquals(0, taken)
		assertTrue(provider.childRequests.isEmpty())
	}

	@Test
	fun `an exhausted budget stops before the next request and keeps what ran`() {
		val provider = FakeProvider(
			playerTurns = mutableListOf(PlayerTurn.Speak("Hello.")),
		)
		var left = 1
		val out = execute(
			tool(
				provider,
				budget = {
					if (left > 0) {
						left -= 1
						// The host returns what one spend leaves: the last unit
						// leaves None, which is not the same as "nothing
						// authorized" (null) before the request was made.
						if (left > 0) TrialBudget.Remaining(left) else TrialBudget.None
					} else {
						null
					}
				},
			),
			cardArguments(),
		)

		assertFalse(out.isError)
		assertTrue(out.content, "budget exhausted after 1 request" in out.content)
		assertTrue(out.content, "0 round(s)" in out.content)
		assertTrue(out.content, "budget: no requests left" in out.content)
		assertEquals(1, provider.childRequests.size)
		assertTrue(provider.characterRequests.isEmpty())
	}

	@Test
	fun `a character failure returns the transcript so far and still counts the request`() {
		val provider = FakeProvider(
			playerTurns = mutableListOf(PlayerTurn.Speak("Hello.")),
			characterFailure = "HTTP 500",
		)
		val out = execute(tool(provider), cardArguments())

		assertTrue(out.isError)
		assertTrue(out.content, "HTTP 500" in out.content)
		assertTrue(out.content, "2 request(s)" in out.content)
		assertTrue(out.content, "(no round completed)" in out.content)
		assertEquals(1, provider.characterRequests.size)
	}

	@Test
	fun `an over-long goal is refused before anything is spent`() {
		var taken = 0
		val out = execute(
			tool(FakeProvider(), budget = { taken++; TrialBudget.Remaining(23) }),
			cardArguments(goal = "x".repeat(1_201)),
		)

		assertTrue(out.isError)
		assertEquals(0, taken)
	}

	// ------------------------------------------------------- material and models

	@Test
	fun `an existing assistant's prompt and card are rehearsed verbatim`() {
		val agent = AgentEntity(
			id = "a1",
			name = "Aria",
			systemPrompt = "You are Aria, a smuggler.",
			rpJson = """{"description":"A smuggler with a debt.","greeting":"You again?"}""",
			createdAt = 0L,
			updatedAt = 0L,
		)
		val provider = FakeProvider(
			playerTurns = mutableListOf(PlayerTurn.Speak("Hello.")),
			characterReplies = mutableListOf("A reply."),
		)
		val out = execute(
			tool(provider, agents = listOf(agent)),
			buildJsonObject {
				put("character", "Aria")
				put("rounds", 1)
			},
		)

		assertFalse(out.content, out.isError)
		val system = provider.characterRequests[0].messages.first().content
		assertTrue(system, "You are Aria, a smuggler." in system)
		assertTrue(system, "A smuggler with a debt." in system)
	}

	@Test
	fun `the character model comes from the user's list and the player inherits`() {
		val provider = FakeProvider(
			playerTurns = mutableListOf(PlayerTurn.Speak("Hello.")),
			characterReplies = mutableListOf("A reply."),
		)
		val out = execute(
			tool(provider, allowedModels = listOf("m1", "m2")),
			cardArguments(model = "m2", rounds = 1),
		)

		assertFalse(out.content, out.isError)
		assertTrue(out.content, "m2 (configured)" in out.content)
		assertEquals("m2", provider.characterRequests[0].model)
		assertEquals("player-model", provider.childRequests[0].model)
	}

	@Test
	fun `a model outside the user's list is refused without spending`() {
		var taken = 0
		val out = execute(
			tool(FakeProvider(), budget = { taken++; TrialBudget.Remaining(23) }, allowedModels = listOf("m1")),
			cardArguments(model = "m9"),
		)

		assertTrue(out.isError)
		assertTrue(out.content, "not in" in out.content)
		assertEquals(0, taken)
	}

	@Test
	fun `the tool adds no capability`() {
		val tool = tool(FakeProvider())

		assertEquals("rp_rehearse", tool.name)
		assertEquals(RP_REHEARSE_TOOL_NAME, tool.name)
		assertFalse(tool.mutates)
		assertFalse(tool.endsTurn)
		assertTrue(tool.reversible)
		assertTrue(tool.description.contains("player"))
		assertTrue(tool.description.contains("not proof of quality"))
	}
}
