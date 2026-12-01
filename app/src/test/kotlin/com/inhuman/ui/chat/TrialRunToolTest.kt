package com.inhuman.ui.chat

import com.inhuman.core.ai.ChatProvider
import com.inhuman.core.ai.ChatRequest
import com.inhuman.core.ai.RemoteModel
import com.inhuman.core.ai.StreamChunk
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The tool contract of the workshop rehearsal: one request, no tools, one
 * budget unit, and a result the author model can read back.
 *
 * The device cannot verify this path (the request is a provider call), so the
 * invariants are pinned here: the empty tool list is the fence, a malformed
 * call never spends a request, and a failed request still counts as spent.
 */
class TrialRunToolTest {

	private class FakeProvider(
		private val reply: String = "a reply",
		private val failure: String? = null,
		private val reasoning: String? = null,
	) : ChatProvider {
		override val id = "fake"
		var lastRequest: ChatRequest? = null
		var calls = 0

		override suspend fun listModels(): List<RemoteModel> = emptyList()

		override fun stream(request: ChatRequest): Flow<StreamChunk> = flow {
			calls++
			lastRequest = request
			emit(StreamChunk.TextStart())
			if (failure != null) {
				emit(StreamChunk.Failure(failure))
			} else {
				reasoning?.let {
					emit(StreamChunk.ReasoningStart())
					emit(StreamChunk.ReasoningDelta(it))
					emit(StreamChunk.ReasoningEnd())
				}
				if (reply.isNotEmpty()) emit(StreamChunk.TextDelta(reply))
				emit(
					StreamChunk.Finish(
						if (reasoning != null && reply.isEmpty()) {
							com.inhuman.core.ai.FinishReason.Length
						} else {
							com.inhuman.core.ai.FinishReason.Stop
						},
					),
				)
			}
		}
	}

	private fun tool(
		provider: ChatProvider,
		budget: () -> Int?,
		allowedModels: List<String> = emptyList(),
		reasoning: AuxiliaryReasoning = AuxiliaryReasoning(thinking = false, effort = null),
	): TrialRunTool = TrialRunTool(
		provider = provider,
		inheritedModel = "test-model",
		allowedModels = allowedModels,
		reasoning = reasoning,
		takeBudget = budget,
	)

	private fun call(
		tool: TrialRunTool,
		prompt: String?,
		message: String?,
		model: String? = null,
	): Pair<Boolean, String> = runBlocking {
		val args: JsonObject = buildJsonObject {
			prompt?.let { put("system_prompt", it) }
			message?.let { put("user_message", it) }
			model?.let { put("model", it) }
		}
		val result = tool.execute(args)
		result.isError to result.content
	}

	@Test
	fun `a trial makes one tool-free request and echoes the transcript`() {
		val provider = FakeProvider(reply = "Hello from the draft")
		val out = call(tool(provider, { 7 }), "You are terse.", "Say hello.")

		assertEquals(false, out.first)
		assertTrue(out.second, "Hello from the draft" in out.second)
		assertTrue(out.second, "You are terse." in out.second)
		assertTrue(out.second, "budget left: 7 of 24" in out.second)
		assertTrue(out.second, "simulation" in out.second)

		val request = provider.lastRequest!!
		assertEquals("test-model", request.model)
		assertEquals(true, request.tools.isEmpty())
		assertEquals(false, request.thinking)
		assertEquals(2, request.messages.size)
	}

	@Test
	fun `a malformed call never spends a request`() {
		var taken = 0
		val provider = FakeProvider()
		val out = call(tool(provider, { taken++; 7 }), null, "hello")

		assertEquals(true, out.first)
		assertTrue(out.second, "system_prompt" in out.second)
		assertEquals(0, taken)
		assertEquals(0, provider.calls)
	}

	@Test
	fun `an exhausted budget refuses before calling the provider`() {
		val provider = FakeProvider()
		val out = call(tool(provider, { null }), "p", "m")

		assertEquals(true, out.first)
		assertTrue(out.second, "budget" in out.second)
		assertEquals(0, provider.calls)
	}

	@Test
	fun `a provider failure still spends the request and says so`() {
		val provider = FakeProvider(failure = "HTTP 500")
		val out = call(tool(provider, { 0 }), "p", "m")

		assertEquals(true, out.first)
		assertTrue(out.second, "HTTP 500" in out.second)
		assertTrue(out.second, "spent one" in out.second)
		assertEquals(1, provider.calls)
	}

	@Test
	fun `the trial carries the conversation's reasoning settings`() {
		// The trial used to set its own `thinking = false`, which a provider whose
		// wire format has no such field drops: the model reasoned anyway and the
		// result described a request nobody had made.
		val provider = FakeProvider(reply = "hi")
		call(
			tool(provider, { 3 }, reasoning = AuxiliaryReasoning(thinking = true, effort = "high")),
			"p",
			"m",
		)

		val request = provider.lastRequest!!
		assertEquals(true, request.thinking)
		assertEquals("high", request.reasoningEffort)
	}

	@Test
	fun `an answer that reasoned until its ceiling names the reasoning`() {
		val provider = FakeProvider(reply = "", reasoning = "thinking hard")
		val out = call(tool(provider, { 2 }), "p", "m")

		assertEquals(false, out.first)
		assertTrue(out.second, "reasoning" in out.second)
		assertTrue(out.second, "no text was returned" in out.second)
	}

	@Test
	fun `a configured list lets the author model pick one of its entries`() {
		val provider = FakeProvider(reply = "hi")
		val out = call(tool(provider, { 6 }, allowedModels = listOf("m1", "m2")), "p", "m", model = "m2")

		assertEquals(false, out.first)
		assertTrue(out.second, "m2 (configured)" in out.second)
		assertEquals("m2", provider.lastRequest!!.model)
	}

	@Test
	fun `the first configured model is the default when none is named`() {
		val provider = FakeProvider(reply = "hi")
		call(tool(provider, { 6 }, allowedModels = listOf("m1", "m2")), "p", "m")

		assertEquals("m1", provider.lastRequest!!.model)
	}

	@Test
	fun `a model outside the user's list is refused without spending`() {
		var taken = 0
		val provider = FakeProvider()
		val out = call(tool(provider, { taken++; 6 }, allowedModels = listOf("m1")), "p", "m", model = "m9")

		assertEquals(true, out.first)
		assertTrue(out.second, "not in" in out.second)
		assertEquals(0, taken)
		assertEquals(0, provider.calls)
	}

	@Test
	fun `an assistant with no list refuses a model override`() {
		val provider = FakeProvider()
		val out = call(tool(provider, { 6 }), "p", "m", model = "other")

		assertEquals(true, out.first)
		assertEquals(0, provider.calls)
	}

	@Test
	fun `an over-long draft is refused without spending`() {
		var taken = 0
		val out = call(tool(FakeProvider(), { taken++; 7 }), "x".repeat(16_001), "m")

		assertEquals(true, out.first)
		assertEquals(0, taken)
	}
}
