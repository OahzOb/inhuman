package com.inhuman.ui.chat

import com.inhuman.core.ai.ChatProvider
import com.inhuman.core.ai.ChatRequest
import com.inhuman.core.ai.FinishReason
import com.inhuman.core.ai.RemoteModel
import com.inhuman.core.ai.StreamChunk
import com.inhuman.core.data.db.TrialBudget
import com.inhuman.core.engine.roleplay.SceneFront
import com.inhuman.core.engine.roleplay.StageDensity
import com.inhuman.core.engine.roleplay.StageGround
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The page preview short of the device: the renderer and the vision provider are
 * seams, so everything except "Compose painted pixels" and "the provider saw
 * them" is testable here.
 *
 * The rules worth pinning are the spending and the vocabulary: a failed render
 * must cost nothing, no budget must refuse before the vision request, and an
 * unknown stage value must be an error rather than a silent default.
 */
class RoleplayPreviewToolTest {

	private class FakeRenderer(
		private val bytes: ByteArray? = byteArrayOf(1, 2, 3),
	) : ScenePageRenderer {
		val requests = mutableListOf<ScenePageRenderRequest>()
		override suspend fun render(request: ScenePageRenderRequest): ByteArray? {
			requests += request
			return bytes
		}
	}

	private class FakeProvider(
		private val answer: String = "The page reads well.",
		private val chunks: List<StreamChunk>? = null,
	) : ChatProvider {
		val requests = mutableListOf<ChatRequest>()
		override val id: String = "fake-vision"

		override suspend fun listModels(): List<RemoteModel> = emptyList()

		override fun stream(request: ChatRequest): Flow<StreamChunk> {
			requests += request
			val emitted = chunks ?: listOf(StreamChunk.TextDelta(answer))
			return flowOf(*emitted.toTypedArray())
		}
	}

	private fun tool(
		renderer: ScenePageRenderer,
		provider: ChatProvider = FakeProvider(),
		budget: TrialBudget? = TrialBudget.Remaining(5),
		spent: AtomicInteger = AtomicInteger(),
		reasoning: AuxiliaryReasoning = AuxiliaryReasoning(thinking = false, effort = null),
	): RoleplayPreviewTool = RoleplayPreviewTool(
		renderer = renderer,
		provider = provider,
		model = "vision-model",
		reasoning = reasoning,
		userId = "conversation",
		takeBudget = {
			spent.incrementAndGet()
			budget
		},
	)

	private fun text(value: String): JsonElement = JsonPrimitive(value)

	private fun json(raw: String): JsonElement = Json.parseToJsonElement(raw)

	private fun args(vararg pairs: Pair<String, JsonElement>): JsonObject = JsonObject(pairs.toMap())

	@Test
	fun `the page is rendered and the vision answer is returned`() = runBlocking {
		val renderer = FakeRenderer()
		val provider = FakeProvider("The header is legible; no clipping.")
		val spent = AtomicInteger()
		val result = tool(renderer, provider, spent = spent).execute(
			args(
				"body" to text("雨落在檐上。"),
				"name" to text("沈砚"),
				"premise" to text("雨夜"),
			),
		)

		assertFalse(result.content, result.isError)
		assertTrue(result.content.contains("The header is legible"))
		assertTrue(result.content.contains("not a guarantee"))
		assertEquals(3, renderer.requests.size)
		assertEquals("沈砚", renderer.requests.first().name)
		assertEquals(1, spent.get())
		// Three views, one request, three image parts in that one message.
		val request = provider.requests.single()
		assertEquals("vision-model", request.model)
		assertEquals(1, request.messages.count { it.images.isNotEmpty() })
		assertEquals(3, request.messages.flatMap { it.images }.size)
		assertTrue(
			request.messages.flatMap { it.images }.all {
				it.bytes.contentEquals(byteArrayOf(1, 2, 3))
			},
		)
	}

	@Test
	fun `the three views are light phone, dark phone and tablet`() = runBlocking {
		val renderer = FakeRenderer()
		tool(renderer).execute(args("body" to text("雨。")))

		val requests = renderer.requests
		assertEquals(3, requests.size)
		assertEquals(false, requests[0].dark)
		assertEquals(true, requests[1].dark)
		assertEquals(ScenePageRenderRequest.PHONE_WIDTH_DP, requests[0].widthDp)
		assertEquals(ScenePageRenderRequest.PHONE_HEIGHT_DP, requests[0].heightDp)
		assertEquals(RoleplayPreviewTool.TABLET_WIDTH_DP, requests[2].widthDp)
		assertEquals(RoleplayPreviewTool.TABLET_HEIGHT_DP, requests[2].heightDp)
		// The tablet view follows the device scheme.
		assertEquals(null, requests[2].dark)
	}

	@Test
	fun `body is required and nothing is rendered without it`() = runBlocking {
		val renderer = FakeRenderer()
		val result = tool(renderer).execute(args("name" to text("沈砚")))

		assertTrue(result.isError)
		assertTrue(result.content.contains("body is required"))
		assertTrue(renderer.requests.isEmpty())
	}

	@Test
	fun `an unknown stage value is an error, not the default page`() = runBlocking {
		val renderer = FakeRenderer()
		val result = tool(renderer).execute(
			args(
				"body" to text("雨。"),
				"stage" to json("""{"mood":"future-mood"}"""),
			),
		)

		assertTrue(result.isError)
		assertTrue(result.content.contains("stage.mood"))
		assertTrue(renderer.requests.isEmpty())
	}

	@Test
	fun `the stage and front matter reach the renderer normalized`() = runBlocking {
		val renderer = FakeRenderer()
		tool(renderer).execute(
			args(
				"body" to text("雨。"),
				"stage" to json(
					"""{"mood":"night","ground":"room","density":"compact","kicker":" 夜 "}""",
				),
				"front" to json("""{"place":" 旧宅门廊 ","epigraph":"雨落在檐上。"}"""),
			),
		)

		val request = renderer.requests.first()
		assertEquals("night", request.stage?.mood)
		assertEquals(StageGround.Room.id, request.stage?.ground)
		assertEquals(StageDensity.Compact.id, request.stage?.density)
		assertEquals("夜", request.stage?.kicker)
		assertEquals(SceneFront(place = "旧宅门廊", epigraph = "雨落在檐上。"), request.front)
	}

	@Test
	fun `a stage sent as a JSON string is decoded, not refused`() = runBlocking {
		// The same shape the proposal tools accept: the object, one encode
		// deeper. It must reach the renderer as the authored stage.
		val renderer = FakeRenderer()
		val result = tool(renderer).execute(
			args(
				"body" to text("雨。"),
				"stage" to text("""{"mood":"night","density":"compact"}"""),
			),
		)

		assertFalse(result.content, result.isError)
		assertEquals("night", renderer.requests.first().stage?.mood)
		assertEquals(StageDensity.Compact.id, renderer.requests.first().stage?.density)
	}

	@Test
	fun `the vision request carries the conversation's reasoning settings`() = runBlocking {
		// What the turn sends, the preview sends: a private "off" is not a field
		// every provider carries, so it bought nothing and cost the ceiling.
		val renderer = FakeRenderer()
		val provider = FakeProvider()
		tool(renderer, provider, reasoning = AuxiliaryReasoning(thinking = true, effort = "low"))
			.execute(args("body" to text("雨。")))

		val request = provider.requests.single()
		assertEquals(true, request.thinking)
		assertEquals("low", request.reasoningEffort)
		assertEquals(RoleplayPreviewTool.PREVIEW_MAX_TOKENS, request.maxTokens)
	}

	@Test
	fun `a blank description names the reasoning that spent the ceiling`() = runBlocking {
		// The reported bug: the gateway ignores `thinking = false`, the model
		// reasons through the whole output ceiling and stops without a word, and
		// the result used to say "[the model returned no description]".
		val renderer = FakeRenderer()
		val provider = FakeProvider(
			chunks = listOf(
				StreamChunk.ReasoningStart(),
				StreamChunk.ReasoningDelta("looking at the three views"),
				StreamChunk.ReasoningEnd(),
				StreamChunk.Finish(FinishReason.Length),
			),
		)
		val result = tool(renderer, provider).execute(args("body" to text("雨。")))

		assertTrue(result.content, result.isError)
		assertTrue(result.content, "reasoning" in result.content)
		// The number is the constant's business, not the test's: what the sentence
		// must carry is the ceiling the request actually sent, whichever it is
		// (4,000 until a max-effort conversation spent all of it on reasoning).
		assertTrue(
			result.content,
			"${RoleplayPreviewTool.PREVIEW_MAX_TOKENS}-token" in result.content,
		)
		assertTrue(result.content, "do not call rp_preview again" in result.content)
	}

	@Test
	fun `a failed render spends nothing and skips the vision request`() = runBlocking {
		val renderer = FakeRenderer(bytes = null)
		val provider = FakeProvider()
		val spent = AtomicInteger()
		val result = tool(renderer, provider, spent = spent).execute(args("body" to text("雨。")))

		assertTrue(result.isError)
		assertTrue(result.content.contains("phone, light"))
		assertEquals(1, renderer.requests.size)
		assertEquals(0, spent.get())
		assertTrue(provider.requests.isEmpty())
	}

	@Test
	fun `no budget refuses after the render and before the vision call`() = runBlocking {
		val renderer = FakeRenderer()
		val provider = FakeProvider()
		val result = tool(renderer, provider, budget = null).execute(args("body" to text("雨。")))

		assertTrue(result.isError)
		assertTrue(result.content.contains("budget"))
		assertEquals(3, renderer.requests.size)
		assertTrue(provider.requests.isEmpty())
	}

	@Test
	fun `an over-limit front matter field is reported`() = runBlocking {
		val renderer = FakeRenderer()
		val long = "e".repeat(200)
		val result = tool(renderer).execute(
			args("body" to text("雨。"), "front" to json("""{"epigraph":"$long"}""")),
		)

		assertTrue(result.isError)
		assertTrue(result.content.contains("front.epigraph"))
		assertTrue(renderer.requests.isEmpty())
	}

	@Test
	fun `an empty stage decodes to the neutral page`() = runBlocking {
		val renderer = FakeRenderer()
		tool(renderer).execute(args("body" to text("雨。"), "stage" to json("{}")))

		assertEquals(null, renderer.requests.first().stage)
	}
}
