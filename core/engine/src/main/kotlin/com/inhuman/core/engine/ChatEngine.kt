package com.inhuman.core.engine

import com.inhuman.core.ai.ChatMessage
import com.inhuman.core.ai.ChatProvider
import com.inhuman.core.ai.ChatRequest
import com.inhuman.core.ai.FinishReason
import com.inhuman.core.ai.Role
import com.inhuman.core.ai.StreamChunk
import com.inhuman.core.ai.Tool
import com.inhuman.core.ai.ToolCall
import com.inhuman.core.ai.ToolCallArguments
import com.inhuman.core.ai.ToolSpec
import com.inhuman.core.ai.ToolResult
import com.inhuman.core.common.diag.Diag
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.io.IOException

/**
 * One turn, independent of Android and of any UI.
 *
 * The loop that used to live inside `ChatViewModel`: it streams a completion,
 * assembles tool calls, asks an approval hook before executing one, appends the
 * assistant/tool messages, and repeats until the model answers without a call or
 * a budget is hit. The Android app runs this one loop, so "what happened when
 * the user declined" has one answer rather than one per platform.
 *
 * What it deliberately does **not** own: persistence, snapshots, context
 * compaction, SSH consent policy, and the UI's per-token throttling. Those are
 * host concerns, and keeping them out is what lets this module be tested on a
 * plain JVM. In particular, the approval hook is a callback rather than a
 * `needsApproval` check here, because the policy layer is not part of the
 * protocol.
 *
 * It **does** own retrying a failed round. That is the one policy that has to
 * sit beside the loop rather than inside the provider: only the loop knows
 * whether the failed attempt already produced text, whether a tool from an
 * earlier round ran, and whether the next attempt would repeat a write.
 */
class ChatEngine(
	private val provider: ChatProvider,
	private val approval: EngineApproval = EngineApproval { _, _ -> EngineDecision.Allow },
	private val toolDispatcher: CoroutineDispatcher = Dispatchers.IO,
	private val retryPolicy: RetryPolicy = RetryPolicy(),
) {

	fun run(turn: EngineTurn): Flow<EngineEvent> = flow {
		val history = turn.messages.toMutableList()
		var callsUsed = 0

		for (round in 1..turn.maxRounds) {
			// A later round only exists because the previous one asked for tools,
			// so this is the one moment where a message the user typed while the
			// turn was running can join the conversation before the model reads
			// it. The host persists each line before returning it: a text the
			// model saw and the record does not contain is exactly the
			// disagreement this hook exists to prevent.
			if (round > 1) {
				turn.beforeRound?.messages(round)?.forEach { message ->
					if (message.content.isNotBlank() || message.images.isNotEmpty()) {
						history += message
					}
				}
			}
			val request = ChatRequest(
				model = turn.model,
				messages = history,
				tools = turn.tools.map(::spec),
				temperature = turn.temperature,
				topP = turn.topP,
				maxTokens = turn.maxTokens,
				thinking = turn.thinking,
				reasoningEffort = turn.reasoningEffort,
				userId = turn.userId,
			)
			// Once per round, not once per attempt: the host creates the reply
			// row when this arrives, and a retry has to fill that row rather
			// than leave a trail of empty ones behind.
			emit(EngineEvent.RoundStarted(round, request))

			val text = StringBuilder()
			val reasoning = StringBuilder()
			val builders = mutableMapOf<Int, CallBuilder>()
			val providerStates = mutableListOf<String>()
			var reasoningSignature: String? = null
			var finish: FinishReason? = null
			var usage: EngineUsage? = null
			var retries = 0

			// Latency and generation time are measured here, not by the host.
			// This loop is the only place that sees every chunk -- a host gets
			// no event for a tool-call fragment, so a round that only asks for a
			// tool had tokens but no window there -- and `nanoTime` cannot go
			// backwards when the device clock is corrected. The window is the
			// *visible* answer's: reasoning streams first and is deliberately
			// excluded, because the speed it feeds divides visible tokens only.
			var attemptStartedAt = 0L
			var firstVisibleAt: Long? = null

			while (true) {
				// A retry is a fresh completion, not a continuation: these APIs
				// have no resume token, so everything the failed attempt
				// assembled belongs to that attempt and is discarded here. The
				// host does the same to what it already rendered.
				text.setLength(0)
				reasoning.setLength(0)
				builders.clear()
				providerStates.clear()
				reasoningSignature = null
				finish = null
				usage = null
				var failure: AttemptFailure? = null
				// Both belong to the attempt that is about to start, not to the
				// round: a discarded attempt's timestamps must not survive into
				// the retry that replaces it.
				firstVisibleAt = null
				attemptStartedAt = System.nanoTime()

				try {
					provider.stream(request).collect { chunk ->
						if (firstVisibleAt == null && chunk.startsVisibleOutput()) {
							firstVisibleAt = System.nanoTime()
						}
						when (chunk) {
							is StreamChunk.ReasoningDelta -> {
								reasoning.append(chunk.text)
								emit(EngineEvent.ReasoningDelta(chunk.text))
							}

							is StreamChunk.TextDelta -> {
								text.append(chunk.text)
								emit(EngineEvent.TextDelta(chunk.text))
							}

							is StreamChunk.ToolCallStart -> {
								builders.getOrPut(chunk.index) { CallBuilder(chunk.index) }.apply {
									id = chunk.id ?: id
									itemId = chunk.itemId ?: itemId
									if (chunk.name != null) name.append(chunk.name)
								}
							}

							is StreamChunk.ToolCallDelta -> {
								builders.getOrPut(chunk.index) { CallBuilder(chunk.index) }.apply {
									chunk.nameDelta?.let(name::append)
									chunk.inputDelta?.let(arguments::append)
								}
							}

							is StreamChunk.ReasoningSignature -> reasoningSignature = chunk.signature

							is StreamChunk.ToolCallSignature -> {
								builders.getOrPut(chunk.index) { CallBuilder(chunk.index) }
									.signature = chunk.signature
							}

							is StreamChunk.ProviderState -> providerStates += chunk.json

							is StreamChunk.ToolCallEnd -> Unit

							is StreamChunk.Usage -> {
								usage = EngineUsage(
									promptTokens = chunk.promptTokens,
									completionTokens = chunk.completionTokens,
									totalTokens = chunk.totalTokens,
									cachedPromptTokens = chunk.cachedPromptTokens,
									reasoningTokens = chunk.reasoningTokens,
								)
							}

							is StreamChunk.Finish -> finish = chunk.reason

							is StreamChunk.Failure -> {
								failure = AttemptFailure(
									message = chunk.message,
									cause = chunk.cause,
									statusCode = chunk.statusCode,
								)
							}

							is StreamChunk.TextStart,
							is StreamChunk.TextEnd,
							is StreamChunk.ReasoningStart,
							is StreamChunk.ReasoningEnd,
							is StreamChunk.Raw,
							-> Unit
						}
					}
				} catch (e: CancellationException) {
					throw e
				} catch (e: Exception) {
					// The contract says failures arrive as a chunk, but a transport
					// can still throw before the first chunk. Do not turn that into a
					// torn coroutine with no event for the caller.
					failure = AttemptFailure(
						message = e.message ?: e::class.simpleName ?: "provider stream failed",
						cause = e,
					)
				}

				// Finish is the provider saying the answer is complete. Some
				// transports then report a reset while closing; that is a broken
				// socket after a finished answer, not a reason to pay for the
				// whole completion again. A decoder failure is not ignored this
				// way -- it can mean a lost tool call, and only an IOException
				// after Finish is the closing noise this treats it as.
				if (finish != null && failure?.cause is IOException) failure = null

				val failed = failure ?: break
				if (retries >= retryPolicy.maxRetries ||
					!retryPolicy.shouldRetry(failed.message, failed.statusCode, failed.cause)
				) {
					emit(EngineEvent.Failed(failed.message, EngineFailure.Provider, retries))
					return@flow
				}

				retries++
				val delayMillis = retryPolicy.delayForRetry(retries)
				emit(
					EngineEvent.Retrying(
						round = round,
						retry = retries,
						maxRetries = retryPolicy.maxRetries,
						delayMillis = delayMillis,
						discardedPartial = text.isNotEmpty() ||
							reasoning.isNotEmpty() ||
							builders.isNotEmpty(),
					),
				)
				delay(delayMillis)
			}

			// The stream that ended here is the successful attempt's: a failed
			// one either retried and reset the stamps above, or returned.
			val endedAt = System.nanoTime()
			val timeToFirstTokenMs = firstVisibleAt?.let { (it - attemptStartedAt) / 1_000_000 }
			val generationMs = firstVisibleAt?.let { (endedAt - it) / 1_000_000 }

			val calls = builders.values
				.filter { it.name.isNotBlank() }
				.sortedBy { it.index }
				.map { it.toCall(round) }

			val assistant = ChatMessage(
				role = Role.Assistant,
				content = text.toString(),
				reasoning = reasoning.toString().ifBlank { null },
				reasoningSignature = reasoningSignature,
				providerState = providerStates.takeIf { it.isNotEmpty() }
					?.joinToString(prefix = "[", separator = ",", postfix = "]"),
				toolCalls = calls.map {
					ToolCall(
						it.id,
						it.name,
						it.argumentsJson,
						it.thoughtSignature,
						it.providerItemId,
					)
				},
			)
			history += assistant
			emit(EngineEvent.AssistantMessage(assistant))
			usage?.let { emit(EngineEvent.Usage(it)) }
			emit(
				EngineEvent.RoundFinished(
					round = round,
					reason = finish ?: FinishReason.Stop,
					usage = usage,
					timeToFirstTokenMs = timeToFirstTokenMs,
					generationMs = generationMs,
				),
			)

			if (calls.isEmpty()) {
				emit(EngineEvent.Finished(finish ?: FinishReason.Stop))
				return@flow
			}

			if (turn.suppressToolCalls) {
				emit(
					EngineEvent.Failed(
						"provider called a tool despite the text-only retry instruction",
						EngineFailure.ToolCallsSuppressed,
					),
				)
				return@flow
			}

			for ((index, call) in calls.withIndex()) {
				if (callsUsed >= turn.maxCalls) {
					for (skip in calls.drop(index)) {
						val result = ToolResult("not executed: tool call limit reached", isError = true)
						history += ChatMessage(Role.Tool, result.content, toolCallId = skip.id)
						Diag.i("tool", "skipped name=${skip.name} reason=call-limit")
						emit(EngineEvent.ToolCallSkipped(skip, result.content))
					}
					emit(
						EngineEvent.Failed(
							"tool call limit reached (${turn.maxCalls})",
							EngineFailure.CallLimit,
						),
					)
					return@flow
				}
				callsUsed++
				emit(EngineEvent.ToolCallReady(call))

				val tool = turn.tools.firstOrNull { it.name == call.name }
				val executed = execute(tool, call)
				history += ChatMessage(
					role = Role.Tool,
					content = executed.result.content,
					toolCallId = call.id,
				)
				if (executed.declined) {
					// A refusal by the user is not a tool failure. The chip and
					// the transcript already say "declined", and collapsing the
					// two made a call the user stopped look like one that ran and
					// broke -- the state a person is most likely to misread.
					emit(EngineEvent.ToolCallDeclined(call, executed.result.content))
				} else {
					emit(EngineEvent.ToolCallResult(call, executed.result))
				}

				if (executed.stopTurn || tool?.endsTurn == true) {
					// Every assistant tool_call needs a result on the wire. If the
					// turn stops after the first refusal, answer the rest here
					// rather than leaving the next request with unanswered calls.
					//
					// A terminal tool is the same shape for a different reason:
					// `suggest_replies` already produced the thing the turn was
					// for, so another round would only make the model read its own
					// suggestions back. The remaining calls, if a model put more
					// after it, are answered the same way.
					for (skip in calls.drop(index + 1)) {
						val result = ToolResult("not executed: turn stopped", isError = true)
						history += ChatMessage(Role.Tool, result.content, toolCallId = skip.id)
						Diag.i("tool", "skipped name=${skip.name} reason=turn-stopped")
						emit(EngineEvent.ToolCallSkipped(skip, result.content))
					}
					emit(EngineEvent.Finished(FinishReason.Stop))
					return@flow
				}
			}
		}

		emit(EngineEvent.Failed("tool round limit reached (${turn.maxRounds})", EngineFailure.RoundLimit))
	}

	private suspend fun execute(tool: Tool?, call: EngineToolCall): Execution {
		val started = System.nanoTime()
		val execution = runTool(tool, call)
		logCall(tool, call, execution, (System.nanoTime() - started) / 1_000_000)
		return execution
	}

	/**
	 * One diagnostic line per tool call, whichever branch it took.
	 *
	 * The loop used to record nothing at all: a turn that ran six tools and
	 * refused five of them looked, in the log, like a turn that ran none. The
	 * host logs a tool call only when *its* gate refuses one, and the engine's
	 * own refusals were silent, so "which tools ran, how long, and what did the
	 * model get back" was unanswerable from the record
	 * (`docs/10-diagnostics.md`).
	 *
	 * Never the arguments and never the result: the argument *size* answers
	 * "was this a call or a document", the result size answers "did it return
	 * something", and the text of a failure is the part that explains it. The
	 * message is one line and capped, like every other error text here.
	 */
	private fun logCall(tool: Tool?, call: EngineToolCall, execution: Execution, elapsedMs: Long) {
		val result = execution.result
		val line = buildString {
			append("done name=").append(tool?.name ?: call.name)
			append(" ok=").append(!result.isError)
			append(" ms=").append(elapsedMs)
			// The tool's own time, apart from the wait: `ms` covers the approval
			// dialogue too, and a call that sat behind a consent prompt for three
			// minutes must not read as a tool that took three minutes.
			if (execution.execMs >= 0) append(" exec=").append(execution.execMs)
			append(" args=").append(call.argumentsJson.length)
			append(" bytes=").append(result.content.length)
			append(" stop=").append(execution.stopTurn)
			if (execution.declined) append(" declined=true")
			if (execution.unwrapped) append(" unwrapped=true")
			if (result.isError) append(" msg=").append(result.content.take(ERROR_CHARS))
		}
		when {
			result.isError -> Diag.w("tool", line)
			else -> Diag.i("tool", line)
		}
	}

	private suspend fun runTool(tool: Tool?, call: EngineToolCall): Execution {
		if (tool == null) {
			return Execution(ToolResult("unknown tool: ${call.name}", isError = true), stopTurn = true)
		}

		val decision = try {
			approval.approve(tool, call)
		} catch (e: CancellationException) {
			throw e
		} catch (e: Exception) {
			return Execution(
				ToolResult("approval failed: ${e.message}", isError = true),
				stopTurn = true,
			)
		}
		if (decision is EngineDecision.Deny) {
			return Execution(
				ToolResult(decision.message, isError = true),
				stopTurn = decision.stopTurn,
				declined = decision.declined,
			)
		}

		val arguments = try {
			ToolCallArguments.parse(call.argumentsJson)
		} catch (e: Exception) {
			return Execution(
				ToolResult("invalid tool arguments: ${e.message}", isError = true),
				stopTurn = false,
			)
		}
		// Whether the model wrapped the arguments. The host's gate usually sees
		// this first, and refuses an envelope it cannot read; recording it here
		// is what makes a *repaired* call visible. A model that wraps once wraps
		// again, and until this flag existed a repaired call left no trace at
		// all -- the only evidence was the absence of a failure.
		val unwrapped = ToolCallArguments.normalize(arguments) != arguments
		// Normalised by the tool, before it runs. Some providers wrap the whole
		// argument object in a string field; the default normaliser unwraps it,
		// and the same value is what the approval gate saw.
		val normalized = try {
			tool.normalize(arguments)
		} catch (e: CancellationException) {
			throw e
		} catch (e: Exception) {
			// A normaliser that throws is a refused call, not a broken tool: the
			// model gets the reason and can send the shape the schema describes.
			return Execution(
				ToolResult("invalid tool arguments: ${e.message}", isError = true),
				stopTurn = false,
			)
		}
		// An envelope that could not be unwrapped is named here rather than
		// left to the tool: "missing required argument 'path'" describes a field
		// the model did send, one layer down, and sends it hunting for a
		// parameter that was never wrong.
		ToolCallArguments.envelopeProblem(normalized)?.let { problem ->
			return Execution(
				ToolResult("invalid tool arguments: $problem", isError = true),
				stopTurn = false,
			)
		}
		return try {
			val start = System.nanoTime()
			val result = withContext(toolDispatcher) { tool.execute(normalized) }
			Execution(
				result,
				stopTurn = false,
				unwrapped = unwrapped,
				execMs = (System.nanoTime() - start) / 1_000_000,
			)
		} catch (e: CancellationException) {
			throw e
		} catch (e: Exception) {
			Execution(ToolResult("tool failed: ${e.message}", isError = true), stopTurn = false)
		}
	}

	private fun spec(tool: Tool) = ToolSpec(
		name = tool.name,
		description = tool.description,
		parameters = tool.parameters,
	)
}

/** A turn request, with every value needed by the loop. */
data class EngineTurn(
	val model: String,
	val messages: List<ChatMessage>,
	val tools: List<Tool> = emptyList(),
	val maxRounds: Int = 8,
	val maxCalls: Int = 24,
	/**
	 * Per-turn sampling overrides, forwarded unchanged to every round's
	 * [ChatRequest].
	 *
	 * Null means "leave the provider/model default alone", not zero and not
	 * "adapter default unless set": a turn whose card asks for no override has
	 * to produce exactly the wire body it produced before these fields existed.
	 * The retry loop reuses the round's request, so an override is also stable
	 * across a retried attempt -- a retry is the same completion, not a new one.
	 *
	 * [maxTokens] is the output ceiling; an adapter that has its own default
	 * (Anthropic and Gemini both do) substitutes it only when this is null.
	 */
	val temperature: Double? = null,
	val topP: Double? = null,
	val maxTokens: Int? = null,
	val thinking: Boolean? = null,
	val reasoningEffort: String? = null,
	val userId: String? = null,
	val suppressToolCalls: Boolean = false,
	/**
	 * What the user sent while this turn was running, to add before the next
	 * round's request.
	 *
	 * Called at the start of every round after the first -- after a tool group
	 * ran, before that round's [ChatRequest] is built. The host is responsible
	 * for persisting each returned line *before* returning it; this loop only
	 * appends it to the request history. Null when the host has no queue.
	 *
	 * It is a hook rather than a prebuilt message list because the decision is
	 * made at the boundary: an insertion that arrives after the final answer has
	 * started to stream can no longer be delivered inside this turn, and the
	 * host must be able to say so by returning nothing.
	 */
	val beforeRound: EngineBeforeRound? = null,
)

/**
 * The host's queue of in-turn messages, drained at each round boundary.
 *
 * The suspend signature is deliberate: the host writes the row to the database
 * in this call. Returning first and persisting later would let a crash leave a
 * model that read a line the transcript does not contain.
 */
fun interface EngineBeforeRound {
		/**
	 * Messages to add for this round, already in wire form.
	 *
	 * A list of messages rather than of strings because the host may have a
	 * picture to hand the model -- the agent's own view_image result -- and a
	 * text-only seam would silently drop it. An ordinary injected line is a
	 * ChatMessage(Role.User, text) with no images.
	 */
	suspend fun messages(round: Int): List<ChatMessage>
}

data class EngineToolCall(
	val index: Int,
	val id: String,
	val name: String,
	val argumentsJson: String,
	val thoughtSignature: String? = null,
	val providerItemId: String? = null,
)

data class EngineUsage(
	val promptTokens: Int? = null,
	val completionTokens: Int? = null,
	val totalTokens: Int? = null,
	val cachedPromptTokens: Int? = null,
	val reasoningTokens: Int? = null,
)

sealed interface EngineEvent {
	data class RoundStarted(val round: Int, val request: ChatRequest) : EngineEvent
	data class ReasoningDelta(val text: String) : EngineEvent
	data class TextDelta(val text: String) : EngineEvent
	data class ToolCallReady(val call: EngineToolCall) : EngineEvent
	data class ToolCallResult(val call: EngineToolCall, val result: ToolResult) : EngineEvent
	data class ToolCallSkipped(val call: EngineToolCall, val reason: String) : EngineEvent
	data class AssistantMessage(val message: ChatMessage) : EngineEvent
	data class Usage(val usage: EngineUsage) : EngineEvent

	/**
	 * The current round failed transiently and will be attempted again.
	 *
	 * Emitted before the backoff wait, so a host can replace the partial reply
	 * with "reconnecting" rather than leaving text from an attempt that is
	 * about to be discarded on screen. [discardedPartial] says whether anything
	 * from the failed attempt had already been rendered; the host must drop it
	 * either way, but the flag is what lets a future UI distinguish "nothing had
	 * arrived yet" from "the answer was replaced".
	 */
	data class Retrying(
		val round: Int,
		val retry: Int,
		val maxRetries: Int,
		val delayMillis: Long,
		val discardedPartial: Boolean,
	) : EngineEvent

	/**
	 * A round's answer is complete.
	 *
	 * The two timings are what this round actually measured, not figures the
	 * host reconstructs afterwards: a host receives no event for a tool-call
	 * fragment arriving, and a wall clock read by the UI can be corrected
	 * mid-answer. Both are null when the round produced no visible output
	 * (thinking only, or a stream that ended before its first chunk).
	 */
	data class RoundFinished(
		val round: Int,
		val reason: FinishReason,
		val usage: EngineUsage?,
		/** Request sent to first visible token: text or a tool call, never reasoning. */
		val timeToFirstTokenMs: Long? = null,
		/** First visible token to the end of the stream, in milliseconds. */
		val generationMs: Long? = null,
	) : EngineEvent
	data class Finished(val reason: FinishReason) : EngineEvent
	/**
	 * The turn ended for a reason the host has to name.
	 *
	 * The message stays for logs and for a host that has no translation, but
	 * the cause is what lets an Android UI show its own sentence. Before this,
	 * routing a real provider through the engine replaced the localised
	 * "tool call limit reached" with the English string the loop happened to
	 * hold -- a regression that only shows on the user's screen.
	 */
	data class Failed(
		val message: String,
		val cause: EngineFailure = EngineFailure.Provider,
		/**
		 * How many automatic re-sends happened before giving up.
		 *
		 * Non-zero means the message above is the last failure after a wait;
		 * the host says so, because a turn that took half a minute to fail
		 * otherwise looks like one slow request.
		 */
		val retries: Int = 0,
	) : EngineEvent

	/**
	 * The user refused this call.
	 *
	 * Separate from [ToolCallResult] because it is not a failure: the call did
	 * not run, and the transcript, the chip and the model all need to say that
	 * rather than "the tool broke".
	 */
	data class ToolCallDeclined(val call: EngineToolCall, val message: String) : EngineEvent
}

/** Why a turn ended early, in terms its host can translate. */
enum class EngineFailure {
	/** The provider or the transport failed. [EngineEvent.Failed.message] says how. */
	Provider,

	/** A text-only retry produced a tool call despite the instruction not to. */
	ToolCallsSuppressed,

	/** The per-turn tool round budget ran out. */
	RoundLimit,

	/** The per-turn tool call budget ran out. */
	CallLimit,
}

sealed interface EngineDecision {
	data object Allow : EngineDecision
	data class Deny(
		val message: String,
		/** Whether this refusal ends the turn or only this call. */
		val stopTurn: Boolean = true,
		/**
		 * Whether the user said no, rather than policy refusing.
		 *
		 * A user's refusal ends the turn and must read as "declined"; a policy
		 * refusal is a failed call the model may work around. The engine only
		 * reports the difference -- naming it here keeps the host from having to
		 * match on the refusal's text.
		 */
		val declined: Boolean = false,
	) : EngineDecision
}

fun interface EngineApproval {
	suspend fun approve(tool: Tool, call: EngineToolCall): EngineDecision
}

private data class Execution(
	val result: ToolResult,
	val stopTurn: Boolean,
	/** The user declined, as opposed to the call failing. */
	val declined: Boolean = false,
	/** The arguments arrived wrapped in an `arguments` string and were peeled. */
	val unwrapped: Boolean = false,
	/** The tool's own run time, or -1 when no tool body ran (refused, skipped). */
	val execMs: Long = -1,
)

/**
 * How much of a failure's own text the tool line keeps.
 *
 * Long enough for a sentence that explains the refusal ("missing required
 * string argument 'path'", the whole envelope sentence), short enough that a
 * tool echoing a document back at the model does not become the log.
 */
private const val ERROR_CHARS = 160

/**
 * Whether this chunk is the first thing the user can see.
 *
 * Reasoning is generated output the provider bills, but it is not the answer
 * and its time is not writing time; the speed figure divides the visible tokens
 * by the interval this opens. A tool call counts as visible output: its
 * arguments are generated tokens too, and a round that only asks for a tool used
 * to report completion tokens with no window at all, which the turn total then
 * divided by the *other* rounds' windows.
 *
 * Block markers do not count: `TextStart` is followed by the delta that carries
 * the token, and starting the clock on the marker would report a first-token
 * latency for a block that never produced one.
 */
private fun StreamChunk.startsVisibleOutput(): Boolean = when (this) {
	is StreamChunk.TextDelta,
	is StreamChunk.ToolCallStart,
	is StreamChunk.ToolCallDelta,
	-> true

	else -> false
}

/** One failed attempt, kept together so the retry policy sees all of it. */
private data class AttemptFailure(
	val message: String,
	val cause: Throwable?,
	val statusCode: Int? = null,
)

private class CallBuilder(val index: Int) {
	var id: String? = null
	val name = StringBuilder()
	val arguments = StringBuilder()
	var signature: String? = null
	var itemId: String? = null

	fun toCall(round: Int) = EngineToolCall(
		index = index,
		id = id ?: "call-$round-$index",
		name = name.toString(),
		argumentsJson = arguments.toString(),
		thoughtSignature = signature,
		providerItemId = itemId,
	)
}
