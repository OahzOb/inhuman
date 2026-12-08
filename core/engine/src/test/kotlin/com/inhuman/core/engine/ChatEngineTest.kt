package com.inhuman.core.engine

import com.inhuman.core.ai.ChatMessage
import com.inhuman.core.ai.ChatProvider
import com.inhuman.core.ai.ChatRequest
import com.inhuman.core.ai.FinishReason
import com.inhuman.core.ai.RemoteModel
import com.inhuman.core.ai.Role
import com.inhuman.core.ai.StreamChunk
import com.inhuman.core.ai.Tool
import com.inhuman.core.ai.ToolResult
import com.inhuman.core.ai.provider.demo.DemoProvider
import com.inhuman.core.ai.tools.SshArguments
import com.inhuman.core.common.diag.Diag
import com.inhuman.core.files.SessionWorkspace
import com.inhuman.core.files.tools.FileTools
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

class ChatEngineTest {

	@get:Rule
	val tmp = TemporaryFolder()

	@Test
	fun `demo turn executes two file tools and answers`() = runBlocking {
		val workspace = SessionWorkspace.open(tmp.newFolder("ws"))
		val tools = FileTools.all(workspace)
		val engine = ChatEngine(DemoProvider(chunkDelayMillis = 0))
		val events = engine.run(
			EngineTurn(
				model = "demo-model",
				messages = listOf(ChatMessage(Role.User, "create and then delete a file")),
				tools = tools,
				thinking = false,
			),
		).toList()

		val results = events.filterIsInstance<EngineEvent.ToolCallResult>()
		assertEquals(2, results.size)
		assertTrue(results.none { it.result.isError })
		assertTrue(results.any { it.call.name == "write_file" })
		assertTrue(results.any { it.call.name == "delete_file" })
		assertTrue(events.any { it is EngineEvent.Finished })
		assertTrue(events.none { it is EngineEvent.Failed })
	}

	@Test
	fun `a policy refusal is a failed result and lets the turn continue`() = runBlocking {
		val workspace = SessionWorkspace.open(tmp.newFolder("declined"))
		val engine = ChatEngine(
			DemoProvider(chunkDelayMillis = 0),
			approval = EngineApproval { _, _ -> EngineDecision.Deny("declined by user") },
		)
		val events = engine.run(
			EngineTurn(
				model = "demo-model",
				messages = listOf(ChatMessage(Role.User, "create a file")),
				tools = FileTools.all(workspace),
				thinking = false,
			),
		).toList()

		val result = events.filterIsInstance<EngineEvent.ToolCallResult>().single()
		assertTrue(result.result.isError)
		assertTrue(result.result.content.contains("declined"))
		assertTrue(events.none { it is EngineEvent.ToolCallDeclined })
		assertTrue(events.any { it is EngineEvent.Finished })
		assertFalse(File(workspace.rootPath(), "demo/hello.txt").exists())
	}

	@Test
	fun `a user refusal is reported as declined, not failed`() = runBlocking {
		val workspace = SessionWorkspace.open(tmp.newFolder("user-declined"))
		val engine = ChatEngine(
			DemoProvider(chunkDelayMillis = 0),
			approval = EngineApproval { _, _ ->
				EngineDecision.Deny("declined by user", stopTurn = true, declined = true)
			},
		)
		val events = engine.run(
			EngineTurn(
				model = "demo-model",
				messages = listOf(ChatMessage(Role.User, "create a file")),
				tools = FileTools.all(workspace),
				thinking = false,
			),
		).toList()

		val declined = events.filterIsInstance<EngineEvent.ToolCallDeclined>().single()
		assertTrue(declined.message.contains("declined"))
		assertTrue(events.none { it is EngineEvent.ToolCallResult })
		assertTrue(events.any { it is EngineEvent.Finished })
		assertFalse(File(workspace.rootPath(), "demo/hello.txt").exists())
	}

	@Test
	fun `plain demo answer streams without tools`() = runBlocking {
		val engine = ChatEngine(DemoProvider(chunkDelayMillis = 0))
		val events = engine.run(
			EngineTurn(
				model = "demo-model",
				messages = listOf(ChatMessage(Role.User, "plain")),
				tools = FileTools.all(SessionWorkspace.open(tmp.newFolder("plain"))),
				thinking = false,
			),
		).toList()

		assertTrue(events.any { it is EngineEvent.TextDelta })
		assertTrue(events.any { it is EngineEvent.AssistantMessage })
		assertTrue(events.any { it is EngineEvent.Finished })
		assertTrue(events.none { it is EngineEvent.ToolCallResult })
	}

	@Test
	fun `a thinking round's clock starts at its first visible token`() = runBlocking {
		// The speed figure divides visible tokens by visible time, so the window
		// must not open at the reasoning: a reasoner that thinks for a while
		// before writing would otherwise charge the thinking to the writing and
		// report a speed the answer never had. Both delays are real, and the
		// assertions are lower bounds -- a loaded machine makes them larger.
		val provider = object : ChatProvider {
			override val id = "thinker"
			override suspend fun listModels(): List<RemoteModel> = emptyList()
			override fun stream(request: ChatRequest): Flow<StreamChunk> = flow {
				emit(StreamChunk.ReasoningStart())
				emit(StreamChunk.ReasoningDelta("thinking"))
				emit(StreamChunk.ReasoningEnd())
				delay(60)
				emit(StreamChunk.TextDelta("answer"))
				delay(60)
				emit(StreamChunk.Finish(FinishReason.Stop))
			}
		}
		val events = ChatEngine(provider).run(
			EngineTurn(model = "model", messages = listOf(ChatMessage(Role.User, "q"))),
		).toList()

		val round = events.filterIsInstance<EngineEvent.RoundFinished>().single()
		assertTrue("ttft=${round.timeToFirstTokenMs}", (round.timeToFirstTokenMs ?: -1) >= 50)
		assertTrue("gen=${round.generationMs}", (round.generationMs ?: -1) >= 50)
	}

	@Test
	fun `a round that only thought has no visible window`() = runBlocking {
		val provider = object : ChatProvider {
			override val id = "silent-thinker"
			override suspend fun listModels(): List<RemoteModel> = emptyList()
			override fun stream(request: ChatRequest): Flow<StreamChunk> = flow {
				emit(StreamChunk.ReasoningStart())
				emit(StreamChunk.ReasoningDelta("thinking"))
				emit(StreamChunk.ReasoningEnd())
				emit(
					StreamChunk.Usage(
						promptTokens = 10,
						completionTokens = 40,
						reasoningTokens = 40,
					),
				)
				emit(StreamChunk.Finish(FinishReason.Stop))
			}
		}
		val events = ChatEngine(provider).run(
			EngineTurn(model = "model", messages = listOf(ChatMessage(Role.User, "q"))),
		).toList()

		val round = events.filterIsInstance<EngineEvent.RoundFinished>().single()
		// No visible output means no writing window. The caller must not invent
		// one: a speed needs both a window and visible tokens, and this round
		// has neither.
		assertNull(round.timeToFirstTokenMs)
		assertNull(round.generationMs)
		assertEquals(40, round.usage?.completionTokens)
	}

	@Test
	fun `a round that only asks for a tool still has a generation window`() = runBlocking {
		// The host never receives a chunk for a tool-call fragment; the engine
		// does, which is why it measures the window. Without this the round's
		// tokens were divided by the other rounds' writing time in the turn
		// total.
		val requests = AtomicInteger()
		val provider = object : ChatProvider {
			override val id = "tool-only"
			override suspend fun listModels(): List<RemoteModel> = emptyList()
			override fun stream(request: ChatRequest): Flow<StreamChunk> = flow {
				if (requests.incrementAndGet() == 1) {
					emit(StreamChunk.ToolCallStart(index = 0, id = "call-0", name = "probe"))
					delay(60)
					emit(StreamChunk.ToolCallDelta(index = 0, inputDelta = "{}"))
					emit(StreamChunk.ToolCallEnd(index = 0))
					emit(StreamChunk.Finish(FinishReason.ToolCalls))
				} else {
					emit(StreamChunk.TextDelta("done"))
					emit(StreamChunk.Finish(FinishReason.Stop))
				}
			}
		}
		val events = ChatEngine(provider).run(
			EngineTurn(
				model = "model",
				messages = listOf(ChatMessage(Role.User, "q")),
				tools = listOf(PlainTool()),
			),
		).toList()

		val first = events.filterIsInstance<EngineEvent.RoundFinished>().first()
		assertNotNull(first.timeToFirstTokenMs)
		assertTrue("gen=${first.generationMs}", (first.generationMs ?: -1) >= 50)
	}

	@Test
	fun `a provider that throws becomes a Failed event`() = runBlocking {
		val throwing = object : ChatProvider {
			override val id = "throwing"
			override suspend fun listModels(): List<RemoteModel> = emptyList()
			override fun stream(request: ChatRequest): Flow<StreamChunk> = flow {
				throw IllegalStateException("transport exploded")
			}
		}
		val events = ChatEngine(throwing).run(
			EngineTurn(
				model = "none",
				messages = listOf(ChatMessage(Role.User, "hello")),
			),
		).toList()

		val failure = events.filterIsInstance<EngineEvent.Failed>().single()
		assertTrue(failure.message.contains("transport exploded"))
		assertEquals(EngineFailure.Provider, failure.cause)
	}

	@Test
	fun `transient failures are retried and the partial attempt is discarded`() = runBlocking {
		val provider = FlakyProvider(failures = 2, partial = true)
		val events = ChatEngine(provider, retryPolicy = noWaitRetries()).run(
			EngineTurn(
				model = "flaky",
				messages = listOf(ChatMessage(Role.User, "hello")),
			),
		).toList()

		assertEquals(3, provider.requests)
		// One row for the round, not one per attempt.
		assertEquals(1, events.filterIsInstance<EngineEvent.RoundStarted>().size)
		assertEquals(2, events.filterIsInstance<EngineEvent.Retrying>().size)
		val answer = events.filterIsInstance<EngineEvent.AssistantMessage>().single().message
		assertEquals("done", answer.content)
		assertTrue(events.none { it is EngineEvent.Failed })
	}

	@Test
	fun `the fifth retry is the last one`() = runBlocking {
		val provider = FlakyProvider(failures = 6)
		val events = ChatEngine(provider, retryPolicy = noWaitRetries()).run(
			EngineTurn(
				model = "flaky",
				messages = listOf(ChatMessage(Role.User, "hello")),
			),
		).toList()

		assertEquals(6, provider.requests)
		assertEquals(5, events.filterIsInstance<EngineEvent.Retrying>().size)
		val failure = events.filterIsInstance<EngineEvent.Failed>().single()
		assertEquals(5, failure.retries)
		assertEquals(EngineFailure.Provider, failure.cause)
		assertTrue(events.none { it is EngineEvent.AssistantMessage })
	}

	@Test
	fun `a permanent failure is not retried`() = runBlocking {
		val provider = FlakyProvider(
			failures = 1,
			failure = { StreamChunk.Failure("HTTP 401 Unauthorized", statusCode = 401) },
		)
		val events = ChatEngine(provider, retryPolicy = noWaitRetries()).run(
			EngineTurn(
				model = "flaky",
				messages = listOf(ChatMessage(Role.User, "hello")),
			),
		).toList()

		assertEquals(1, provider.requests)
		assertTrue(events.none { it is EngineEvent.Retrying })
		assertEquals(0, events.filterIsInstance<EngineEvent.Failed>().single().retries)
	}

	@Test
	fun `a retry in a later round does not run an earlier tool twice`() = runBlocking {
		val tool = RecordingTool()
		val provider = ToolThenFlaky(tool.name)
		val events = ChatEngine(provider, retryPolicy = noWaitRetries()).run(
			EngineTurn(
				model = "flaky",
				messages = listOf(ChatMessage(Role.User, "probe")),
				tools = listOf(tool),
				maxRounds = 3,
			),
		).toList()

		assertEquals(1, tool.executions)
		assertEquals(3, provider.requests)
		assertEquals(2, events.filterIsInstance<EngineEvent.Retrying>().first().round)
		assertTrue(events.any { it is EngineEvent.Finished })
		assertTrue(events.none { it is EngineEvent.Failed })
	}

	@Test
	fun `a transport failure after Finish is not retried`() = runBlocking {
		val provider = object : ChatProvider {
			override val id = "closing-noise"
			override suspend fun listModels(): List<RemoteModel> = emptyList()
			override fun stream(request: ChatRequest): Flow<StreamChunk> = flow {
				emit(StreamChunk.TextDelta("done"))
				emit(StreamChunk.Finish(FinishReason.Stop))
				emit(StreamChunk.Failure("socket closed after the answer", IOException("reset")))
			}
		}
		val events = ChatEngine(provider, retryPolicy = noWaitRetries()).run(
			EngineTurn(
				model = "noise",
				messages = listOf(ChatMessage(Role.User, "hello")),
			),
		).toList()

		assertTrue(events.none { it is EngineEvent.Retrying })
		assertTrue(events.none { it is EngineEvent.Failed })
		assertEquals("done", events.filterIsInstance<EngineEvent.AssistantMessage>().single().message.content)
	}

	@Test
	fun `the tool receives normalised arguments`() = runBlocking {
		val tool = RecordingTool(transform = SshArguments::normalize)
		val provider = AnswersAfterOneCall(
			"call-1",
			tool.name,
			"""{"arguments":"{\"host\":\"example.test\",\"username\":\"root\"}"}""",
		)
		ChatEngine(provider).run(
			EngineTurn(
				model = "scripted",
				messages = listOf(ChatMessage(Role.User, "probe")),
				tools = listOf(tool),
			),
		).toList()

		// The provider wrapped the object in a string field; the tool should see
		// the connection fields themselves, not the envelope.
		assertEquals("example.test", tool.seen?.get("host")?.jsonPrimitive?.content)
		assertEquals("root", tool.seen?.get("username")?.jsonPrimitive?.content)
		assertNull(tool.seen?.get("arguments"))
	}

	@Test
	fun `a tool that overrides nothing still gets the envelope unwrapped`() = runBlocking {
		// The rule is the Tool default now, not SSH's own copy of it: a tool
		// written without a normalise hook has to survive the same model.
		val tool = PlainTool()
		ChatEngine(
			AnswersAfterOneCall(
				"call-1",
				tool.name,
				"""{"arguments":"{\"path\":\"a.txt\"}"}""",
			),
		).run(
			EngineTurn(
				model = "scripted",
				messages = listOf(ChatMessage(Role.User, "probe")),
				tools = listOf(tool),
			),
		).toList()

		assertEquals("a.txt", tool.seen?.get("path")?.jsonPrimitive?.content)
		assertNull(tool.seen?.get("arguments"))
	}

	@Test
	fun `a wrapped write_file call writes the file`() = runBlocking {
		// The exact shape that failed repeatedly in the field: the whole
		// argument object inside an `arguments` string, refused there as
		// "missing required string argument 'path'".
		val dir = tmp.newFolder("wrapped-ws")
		val tools = FileTools.all(SessionWorkspace.open(dir))
		val events = ChatEngine(
			AnswersAfterOneCall(
				"call-1",
				"write_file",
				"""{"arguments":"{\"path\":\"notes.txt\",\"content\":\"ok\"}"}""",
			),
		).run(
			EngineTurn(
				model = "scripted",
				messages = listOf(ChatMessage(Role.User, "write it")),
				tools = tools,
			),
		).toList()

		val result = events.filterIsInstance<EngineEvent.ToolCallResult>().single().result
		assertFalse(result.content, result.isError)
		assertEquals("ok", File(dir, "notes.txt").readText())
	}

	@Test
	fun `a wrapped call that cannot be decoded is refused as wrapped, and not run`() = runBlocking {
		// "missing required argument 'path'" describes a field the call did send;
		// naming the envelope is what lets the model fix the next call.
		val tool = PlainTool()
		val events = ChatEngine(
			AnswersAfterOneCall("call-1", tool.name, """{"arguments":"path=a.txt"}"""),
		).run(
			EngineTurn(
				model = "scripted",
				messages = listOf(ChatMessage(Role.User, "probe")),
				tools = listOf(tool),
			),
		).toList()

		val result = events.filterIsInstance<EngineEvent.ToolCallResult>().single().result
		assertTrue(result.isError)
		assertTrue(result.content, result.content.contains("wrapped in a string field named `arguments`"))
		assertNull(tool.seen)
	}

	@Test
	fun `an in-turn message is added only before a later round's request`() = runBlocking {
		val tool = RecordingTool()
		val calls = mutableListOf<Int>()
		// Snapshot each request when it is emitted: the engine hands the flow a
		// reference to its live history list, so a RoundStarted event inspected
		// after the turn shows every later append too.
		val requests = mutableListOf<List<ChatMessage>>()
		val events = ChatEngine(AnswersAfterOneCall("call-1", tool.name, "{}")).run(
			EngineTurn(
				model = "scripted",
				messages = listOf(ChatMessage(Role.User, "probe")),
				tools = listOf(tool),
				beforeRound = EngineBeforeRound { round ->
					calls += round
					listOf(ChatMessage(Role.User, "wait, use the other directory"))
				},
			),
		)
			.onEach { event ->
				if (event is EngineEvent.RoundStarted) requests += event.request.messages.toList()
			}
			.toList()

		assertEquals(listOf(2), calls)
		assertEquals(2, requests.size)
		// The first request is exactly what the host built: nothing was
		// inserted before any tool ran.
		assertEquals(1, requests[0].size)
		// The second request carries the tool result *and* the user's line, in
		// that order. The adapters map this to a user message after the tool
		// message, which is what the record now also contains.
		val second = requests[1]
		assertEquals(Role.Tool, second[second.size - 2].role)
		assertEquals(Role.User, second.last().role)
		assertEquals("wait, use the other directory", second.last().content)
		assertTrue(events.any { it is EngineEvent.Finished })
	}

	@Test
	fun `a before-round hook that returns nothing adds nothing`() = runBlocking {
		val tool = RecordingTool()
		val requests = mutableListOf<List<ChatMessage>>()
		val events = ChatEngine(AnswersAfterOneCall("call-1", tool.name, "{}")).run(
			EngineTurn(
				model = "scripted",
				messages = listOf(ChatMessage(Role.User, "probe")),
				tools = listOf(tool),
				beforeRound = EngineBeforeRound { emptyList() },
			),
		)
			.onEach { event ->
				if (event is EngineEvent.RoundStarted) requests += event.request.messages.toList()
			}
			.toList()

		assertEquals(Role.Tool, requests[1].last().role)
		assertTrue(events.any { it is EngineEvent.Finished })
	}

	@Test
	fun `the before-round hook is not called when the first round answers`() = runBlocking {
		val calls = AtomicInteger()
		val events = ChatEngine(DemoProvider(chunkDelayMillis = 0)).run(
			EngineTurn(
				model = "demo-model",
				messages = listOf(ChatMessage(Role.User, "plain")),
				tools = FileTools.all(SessionWorkspace.open(tmp.newFolder("no-rounds"))),
				beforeRound = EngineBeforeRound {
					calls.incrementAndGet()
					emptyList()
				},
			),
		).toList()

		assertEquals(0, calls.get())
		assertEquals(1, events.filterIsInstance<EngineEvent.RoundStarted>().size)
	}

	@Test
	fun `a call in a text-only retry names its cause and does not run`() = runBlocking {
		val tool = RecordingTool()
		val events = ChatEngine(AnswersAfterOneCall("call-1", tool.name, "{}")).run(
			EngineTurn(
				model = "scripted",
				messages = listOf(ChatMessage(Role.User, "answer again")),
				tools = listOf(tool),
				suppressToolCalls = true,
			),
		).toList()

		val failure = events.filterIsInstance<EngineEvent.Failed>().single()
		assertEquals(EngineFailure.ToolCallsSuppressed, failure.cause)
		assertNull(tool.seen)
	}

	@Test
	fun `the call budget names itself when it runs out`() = runBlocking {
		val tool = RecordingTool()
		val events = ChatEngine(AlwaysCalls(tool.name)).run(
			EngineTurn(
				model = "scripted",
				messages = listOf(ChatMessage(Role.User, "loop")),
				tools = listOf(tool),
				maxRounds = 8,
				maxCalls = 1,
			),
		).toList()

		val failure = events.filterIsInstance<EngineEvent.Failed>().single()
		assertEquals(EngineFailure.CallLimit, failure.cause)
		assertEquals(1, tool.executions)
		assertTrue(events.any { it is EngineEvent.ToolCallSkipped })
	}

	@Test
	fun `the round budget names itself when it runs out`() = runBlocking {
		val tool = RecordingTool()
		val events = ChatEngine(AlwaysCalls(tool.name)).run(
			EngineTurn(
				model = "scripted",
				messages = listOf(ChatMessage(Role.User, "loop")),
				tools = listOf(tool),
				maxRounds = 1,
				maxCalls = 10,
			),
		).toList()

		val failure = events.filterIsInstance<EngineEvent.Failed>().single()
		assertEquals(EngineFailure.RoundLimit, failure.cause)
		assertEquals(1, tool.executions)
	}

	@Test
	fun `two calls in one round run one at a time`() = runBlocking {
		// The ceiling is one tool at a time (docs/08 Q4). This pins the property
		// by measuring overlap, not by reading the loop: a future "run them
		// concurrently" change would raise `maxConcurrent` above one.
		val tool = ConcurrencyTrackingTool()
		val events = ChatEngine(TwoCalls(tool.name)).run(
			EngineTurn(
				model = "scripted",
				messages = listOf(ChatMessage(Role.User, "two calls")),
				tools = listOf(tool),
				maxRounds = 3,
				maxCalls = 4,
			),
		).toList()

		assertEquals(2, tool.executions)
		assertEquals(1, tool.maxConcurrent.get())
		assertTrue(events.any { it is EngineEvent.Finished })
	}

	@Test
	fun `signatures flow from the stream into the next request`() = runBlocking {
		val provider = SignedCall("probe")
		val events = ChatEngine(provider).run(
			EngineTurn(
				model = "scripted",
				messages = listOf(ChatMessage(Role.User, "go")),
				tools = listOf(RecordingTool()),
				maxRounds = 2,
			),
		).toList()

		val assistant = events.filterIsInstance<EngineEvent.AssistantMessage>().first().message
		assertEquals("think-sig", assistant.reasoningSignature)
		assertEquals("call-sig", assistant.toolCalls.single().thoughtSignature)
		assertTrue(assistant.providerState?.contains("sealed-state") == true)

		val sentBack = provider.secondRequest?.messages?.firstOrNull { it.role == Role.Assistant }
		assertEquals("think-sig", sentBack?.reasoningSignature)
		assertEquals("call-sig", sentBack?.toolCalls?.single()?.thoughtSignature)
		assertTrue(sentBack?.providerState?.contains("sealed-state") == true)
	}

	@Test
	fun `a turn's sampling values reach the provider request unchanged`() = runBlocking {
		var seen: ChatRequest? = null
		val provider = object : ChatProvider {
			override val id = "capturing"
			override suspend fun listModels(): List<RemoteModel> = emptyList()
			override fun stream(request: ChatRequest): Flow<StreamChunk> = flow {
				seen = request
				emit(StreamChunk.TextDelta("done"))
				emit(StreamChunk.Finish(FinishReason.Stop))
			}
		}

		val events = ChatEngine(provider).run(
			EngineTurn(
				model = "capture",
				messages = listOf(ChatMessage(Role.User, "hi")),
				temperature = 0.35,
				topP = 0.9,
				maxTokens = 512,
			),
		).toList()

		// Both views matter: the host reads the round's request to show a
		// preview, and the provider receives the one that goes on the wire.
		val announced = events.filterIsInstance<EngineEvent.RoundStarted>().single().request
		assertEquals(0.35, announced.temperature)
		assertEquals(0.9, announced.topP)
		assertEquals(512, announced.maxTokens)

		assertEquals(0.35, seen?.temperature)
		assertEquals(0.9, seen?.topP)
		assertEquals(512, seen?.maxTokens)
	}

	@Test
	fun `a turn without sampling values sends none`() = runBlocking {
		var seen: ChatRequest? = null
		val provider = object : ChatProvider {
			override val id = "capturing"
			override suspend fun listModels(): List<RemoteModel> = emptyList()
			override fun stream(request: ChatRequest): Flow<StreamChunk> = flow {
				seen = request
				emit(StreamChunk.TextDelta("done"))
				emit(StreamChunk.Finish(FinishReason.Stop))
			}
		}

		ChatEngine(provider).run(
			EngineTurn(
				model = "capture",
				messages = listOf(ChatMessage(Role.User, "hi")),
			),
		).toList()

		// Null must stay null: an adapter turns null into "omit the field", and
		// an old turn has to build the same request it built before the fields
		// existed.
		assertNull(seen?.temperature)
		assertNull(seen?.topP)
		assertNull(seen?.maxTokens)
	}

	private fun noWaitRetries(maxRetries: Int = RetryPolicy.DEFAULT_MAX_RETRIES) =
		RetryPolicy(
			maxRetries = maxRetries,
			initialDelayMillis = 0,
			maxDelayMillis = 0,
			jitterMillis = 0,
		)

	/** Fails the first [failures] requests, then answers. */
	private class FlakyProvider(
		private val failures: Int,
		private val partial: Boolean = false,
		private val failure: () -> StreamChunk.Failure = {
			StreamChunk.Failure(
				"Failed to connect: network is unreachable",
				IOException("network is unreachable"),
			)
		},
	) : ChatProvider {
		override val id = "flaky"
		override suspend fun listModels(): List<RemoteModel> = emptyList()
		var requests = 0

		override fun stream(request: ChatRequest): Flow<StreamChunk> = flow {
			requests++
			if (requests <= failures) {
				if (partial) emit(StreamChunk.TextDelta("partial"))
				emit(failure())
			} else {
				emit(StreamChunk.TextDelta("done"))
				emit(StreamChunk.Finish(FinishReason.Stop))
			}
		}
	}

	/**
	 * Calls a tool, then fails once on the next round before answering.
	 *
	 * The failure is deliberately in the round after the tool: a retry that
	 * replayed the whole turn would execute `probe` a second time, and no
	 * event would say so.
	 */
	private class ToolThenFlaky(private val toolName: String) : ChatProvider {
		override val id = "flaky"
		override suspend fun listModels(): List<RemoteModel> = emptyList()
		var requests = 0

		override fun stream(request: ChatRequest): Flow<StreamChunk> = flow {
			when (++requests) {
				1 -> {
					emit(StreamChunk.ToolCallStart(0, "call-1", toolName))
					emit(StreamChunk.ToolCallDelta(0, inputDelta = "{}"))
					emit(StreamChunk.ToolCallEnd(0))
					emit(StreamChunk.Finish(FinishReason.ToolCalls))
				}

				2 -> emit(
					StreamChunk.Failure(
						"Failed to connect: connection reset",
						IOException("connection reset"),
					),
				)

				else -> {
					emit(StreamChunk.TextDelta("done"))
					emit(StreamChunk.Finish(FinishReason.Stop))
				}
			}
		}
	}

	/** Emits one signed call, then captures the request that replayed it. */
	private class SignedCall(private val toolName: String) : ChatProvider {
		override val id = "scripted"
		override suspend fun listModels(): List<RemoteModel> = emptyList()
		var secondRequest: ChatRequest? = null
		private var round = 0

		override fun stream(request: ChatRequest): Flow<StreamChunk> = flow {
			if (round++ == 0) {
				emit(StreamChunk.ReasoningStart())
				emit(StreamChunk.ReasoningDelta("thinking"))
				emit(StreamChunk.ReasoningSignature("think-sig"))
				emit(StreamChunk.ProviderState("""{"type":"reasoning","encrypted_content":"sealed-state"}"""))
				emit(StreamChunk.ReasoningEnd())
				emit(StreamChunk.ToolCallStart(0, "call-1", toolName))
				emit(StreamChunk.ToolCallDelta(0, inputDelta = "{}"))
				emit(StreamChunk.ToolCallEnd(0))
				emit(StreamChunk.ToolCallSignature(0, "call-sig"))
				emit(StreamChunk.Finish(FinishReason.ToolCalls))
			} else {
				secondRequest = request
				emit(StreamChunk.TextDelta("done"))
				emit(StreamChunk.Finish(FinishReason.Stop))
			}
		}
	}

	/** Emits one call, then answers with text on the next request. */
	private class AnswersAfterOneCall(
		private val callId: String,
		private val toolName: String,
		private val callArguments: String,
	) : ChatProvider {
		override val id = "scripted"
		override suspend fun listModels(): List<RemoteModel> = emptyList()
		private var round = 0

		override fun stream(request: ChatRequest): Flow<StreamChunk> = flow {
			if (round++ == 0) {
				emit(StreamChunk.ToolCallStart(0, callId, toolName))
				emit(StreamChunk.ToolCallDelta(0, inputDelta = callArguments))
				emit(StreamChunk.ToolCallEnd(0))
				emit(StreamChunk.Finish(FinishReason.ToolCalls))
			} else {
				emit(StreamChunk.TextDelta("done"))
				emit(StreamChunk.Finish(FinishReason.Stop))
			}
		}
	}

	/** Asks for the same tool on every request, until a budget stops it. */
	private class AlwaysCalls(private val toolName: String) : ChatProvider {
		override val id = "scripted"
		override suspend fun listModels(): List<RemoteModel> = emptyList()
		private var calls = 0

		override fun stream(request: ChatRequest): Flow<StreamChunk> = flow {
			calls++
			emit(StreamChunk.ToolCallStart(0, "call-$calls", toolName))
			emit(StreamChunk.ToolCallDelta(0, inputDelta = "{}"))
			emit(StreamChunk.ToolCallEnd(0))
			emit(StreamChunk.Finish(FinishReason.ToolCalls))
		}
	}

	/** Asks for two calls in the same round, then answers. */
	private class TwoCalls(private val toolName: String) : ChatProvider {
		override val id = "scripted"
		override suspend fun listModels(): List<RemoteModel> = emptyList()
		private var round = 0

		override fun stream(request: ChatRequest): Flow<StreamChunk> = flow {
			if (round++ == 0) {
				emit(StreamChunk.ToolCallStart(0, "call-1", toolName))
				emit(StreamChunk.ToolCallDelta(0, inputDelta = "{}"))
				emit(StreamChunk.ToolCallEnd(0))
				emit(StreamChunk.ToolCallStart(1, "call-2", toolName))
				emit(StreamChunk.ToolCallDelta(1, inputDelta = "{}"))
				emit(StreamChunk.ToolCallEnd(1))
				emit(StreamChunk.Finish(FinishReason.ToolCalls))
			} else {
				emit(StreamChunk.TextDelta("done"))
				emit(StreamChunk.Finish(FinishReason.Stop))
			}
		}
	}

	/**
	 * Records how many `execute` calls were inside each other.
	 *
	 * The delay is what gives a concurrent implementation a chance to overlap;
	 * without it the two calls would finish so fast that the measurement would
	 * pass by accident.
	 */
	private class ConcurrencyTrackingTool : Tool {
		override val name = "probe"
		override val description = "probe"
		override val parameters: Map<String, Any?> = mapOf("type" to "object")
		override val mutates = false
		var executions = 0
		val maxConcurrent = AtomicInteger(0)
		private val active = AtomicInteger(0)

		override suspend fun execute(arguments: JsonObject): ToolResult {
			executions++
			val now = active.incrementAndGet()
			maxConcurrent.updateAndGet { current -> maxOf(current, now) }
			delay(40)
			active.decrementAndGet()
			return ToolResult.ok("ok")
		}
	}

	private class RecordingTool(
		override val name: String = "probe",
		private val transform: (JsonObject) -> JsonObject = { it },
	) : Tool {
		override val description = "probe"
		override val parameters: Map<String, Any?> = mapOf("type" to "object")
		override val mutates = false
		var seen: JsonObject? = null
		var executions = 0

		override fun normalize(arguments: JsonObject): JsonObject = transform(arguments)

		override suspend fun execute(arguments: JsonObject): ToolResult {
			executions++
			seen = arguments
			return ToolResult.ok("ok")
		}
	}

	/** A tool with no `normalize` override at all, so the [Tool] default runs. */
	private class PlainTool(override val name: String = "probe") : Tool {
		override val description = "probe"
		override val parameters: Map<String, Any?> = mapOf("type" to "object")
		override val mutates = false
		var seen: JsonObject? = null

		override suspend fun execute(arguments: JsonObject): ToolResult {
			seen = arguments
			return ToolResult.ok("ok")
		}
	}

	@Test
	fun `a terminal tool ends the turn without another request`() = runBlocking {
		// The loop used to always send the tool result back. A terminal tool is
		// the exception that makes the suggestion call cost one request rather
		// than two: its result is the last thing the turn needs, so asking the
		// model to read it back would only produce a redundant round.
		val requests = AtomicInteger()
		val provider = object : ChatProvider {
			override val id = "terminal"
			override suspend fun listModels(): List<RemoteModel> = emptyList()
			override fun stream(request: ChatRequest): Flow<StreamChunk> = flow {
				requests.incrementAndGet()
				emit(StreamChunk.TextDelta("an answer"))
				emit(StreamChunk.ToolCallStart(index = 0, id = "call-0", name = "suggest_replies"))
				emit(StreamChunk.ToolCallDelta(index = 0, inputDelta = "{}"))
				emit(StreamChunk.ToolCallEnd(index = 0))
				emit(StreamChunk.Finish(FinishReason.ToolCalls, "response", "model"))
			}
		}
		val tool = object : Tool {
			override val name = "suggest_replies"
			override val description = "suggest"
			override val parameters: Map<String, Any?> = mapOf("type" to "object")
			override val mutates = false
			override val endsTurn = true
			override suspend fun execute(arguments: JsonObject): ToolResult =
				ToolResult.ok("""{"suggestions":["Continue"]}""")
		}

		val events = ChatEngine(provider).run(
			EngineTurn(
				model = "model",
				messages = listOf(ChatMessage(Role.User, "q")),
				tools = listOf(tool),
			),
		).toList()

		assertEquals(1, requests.get())
		assertTrue(events.any { it is EngineEvent.ToolCallResult })
		assertTrue(events.any { it is EngineEvent.Finished })
		assertTrue(events.none { it is EngineEvent.Failed })
	}

	@Test
	fun `every tool call leaves one diagnostic line`() = runBlocking {
		// Before this line existed, a turn that refused five calls and a turn that
		// ran none produced the same record: `docs/10-diagnostics.md` promised a
		// run/done line that nothing wrote. The five refusals of 2026-12-02 were
		// reconstructed only from the UI's "used 1 tool" lines.
		val lines = mutableListOf<String>()
		Diag.install { _, tag, message, _ -> if (tag == "tool") lines += message }
		try {
			val workspace = SessionWorkspace.open(tmp.newFolder("diag"))
			ChatEngine(DemoProvider(chunkDelayMillis = 0)).run(
				EngineTurn(
					model = "demo-model",
					messages = listOf(ChatMessage(Role.User, "create and then delete a file")),
					tools = FileTools.all(workspace),
					thinking = false,
				),
			).toList()

			assertEquals(2, lines.size)
			assertTrue(lines.all { it.startsWith("done name=") })
			assertTrue(lines.all { " ok=true" in it && " ms=" in it && " exec=" in it && " args=" in it && " bytes=" in it })
			assertTrue(lines.any { "done name=write_file" in it })
			assertTrue(lines.none { " msg=" in it })
		} finally {
			Diag.install(null)
		}
	}

	@Test
	fun `a refused call is one line, with the reason the model was given`() = runBlocking {
		// A refusal is still a call that happened: it gets one line, `ok=false`,
		// marked declined, and the text the model actually received.
		val lines = mutableListOf<String>()
		Diag.install { _, tag, message, _ -> if (tag == "tool") lines += message }
		try {
			val workspace = SessionWorkspace.open(tmp.newFolder("diag-declined"))
			ChatEngine(
				DemoProvider(chunkDelayMillis = 0),
				approval = EngineApproval { _, _ -> EngineDecision.Deny("declined by user", declined = true) },
			).run(
				EngineTurn(
					model = "demo-model",
					messages = listOf(ChatMessage(Role.User, "create and then delete a file")),
					tools = FileTools.all(workspace),
					thinking = false,
				),
			).toList()

			// A refusal stops the turn, so the call after it is skipped and says
			// so: two lines, one call each, no silence in between.
			assertEquals("lines=$lines", 2, lines.size)
			val refused = lines[0]
			assertTrue("lines=$lines", refused.startsWith("done name=write_file"))
			assertTrue("lines=$lines", " ok=false" in refused && " declined=true" in refused)
			assertTrue("lines=$lines", "msg=declined by user" in refused)
			assertEquals("lines=$lines", "skipped name=delete_file reason=turn-stopped", lines[1])
		} finally {
			Diag.install(null)
		}
	}
}
