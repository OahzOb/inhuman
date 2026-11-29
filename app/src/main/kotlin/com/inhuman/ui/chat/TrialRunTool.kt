package com.inhuman.ui.chat

import com.inhuman.core.ai.ChatMessage
import com.inhuman.core.ai.ChatProvider
import com.inhuman.core.ai.ChatRequest
import com.inhuman.core.ai.Role
import com.inhuman.core.ai.StreamChunk
import com.inhuman.core.ai.Tool
import com.inhuman.core.ai.ToolResult
import com.inhuman.core.common.diag.Diag
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject

/** The name the workshop model calls, and the name the transcript stores. */
internal const val TRIAL_TOOL_NAME = "trial_run"

/**
 * How many requests one authorization buys.
 *
 * The user agreed to eight when the feature was shipped. It is a constant, not
 * a setting: the number the dialog names must be the number the accounting
 * uses, and a Settings row would let the two drift.
 */
internal const val TRIAL_REQUESTS_PER_GRANT = 8

/** A draft beyond this is not a prompt an ordinary assistant editor would hold. */
private const val TRIAL_MAX_PROMPT_CHARS = 16_000

/** One user message, not a conversation: the subject replies once. */
private const val TRIAL_MAX_MESSAGE_CHARS = 4_000

/**
 * How long one trial request may take.
 *
 * Longer than an ordinary tool call because it is a full completion, shorter
 * than the eleven-minute turn ceiling so a wedged provider does not hold the
 * turn until the user stops it.
 */
private const val TRIAL_TIMEOUT_MS = 180_000L

/** How much of the draft the result echoes back; the agent wrote the rest. */
private const val TRIAL_ECHO_CHARS = 4_000

/**
 * Run one system-prompt draft against one user message, without saving it.
 *
 * ## What this is
 *
 * The first mechanism of the authoring principle (`docs/08-port-philosophy.md`
 * §1.8): the agent writes a prompt, runs this tool, and reads what the model
 * actually said -- rendered system, reply and usage -- in its own context, so
 * it can revise instead of asking the user to copy, paste and screenshot.
 *
 * ## What it refuses to be
 *
 * - **Not a second turn loop.** It is one completion inside the current tool
 *   call; the engine, its concurrency ceiling and the turn lifecycle are
 *   unchanged.
 * - **Not a capability.** The request carries `tools = emptyList()`, no
 *   workspace, no files and no network beyond the provider call the
 *   conversation already makes. The draft is text, and the result is text.
 * - **Not a writer.** The draft is never persisted. The only state this tool
 *   touches is the conversation's trial budget, which it spends; the user's
 *   tap on a proposal card remains the only way configuration is saved.
 * - **Not a subagent.** No tool list, no recursion, no waking turn -- see
 *   `docs/08-port-philosophy.md` Q4.
 *
 * ## Budget
 *
 * The user authorizes [TRIAL_REQUESTS_PER_GRANT] requests once per
 * conversation (the gate in `ChatViewModel.gateEngineCall` asks). Each call
 * spends one before the request is made: a provider failure still cost a
 * request, and pretending otherwise would let a retry loop spend without a
 * cap. The result says how many are left.
 */
internal class TrialRunTool(
	private val provider: ChatProvider,
	private val model: String,
	/**
	 * Spend one authorized request and return the remaining count, or null when
	 * nothing is authorized. The host owns the counter and its persistence; the
	 * tool only asks, so a refusal cannot leave the count half-spent.
	 */
	private val takeBudget: suspend () -> Int?,
) : Tool {

	override val name: String = TRIAL_TOOL_NAME

	override val description: String =
		"Run one system-prompt draft against one user message and return the " +
			"rendered system, the reply and the usage. Use it to check a draft " +
			"before proposing it; the draft is not saved and the subject gets no " +
			"tools, files or network. Each call spends one request from the " +
			"conversation's trial budget."

	override val parameters: Map<String, Any?> = mapOf(
		"type" to "object",
		"properties" to mapOf(
			"system_prompt" to mapOf(
				"type" to "string",
				"description" to
					"The draft system prompt to test, exactly as it would be " +
					"rendered. Not saved anywhere.",
			),
			"user_message" to mapOf(
				"type" to "string",
				"description" to
					"One message the draft should answer, for example a simulated " +
					"user's opening turn or a case you want to check.",
			),
		),
		"required" to listOf("system_prompt", "user_message"),
	)

	override val mutates: Boolean = false

	override suspend fun execute(arguments: JsonObject): ToolResult {
		val prompt = stringArg(arguments, "system_prompt")
		val message = stringArg(arguments, "user_message")
		// Refused before the budget is spent: a malformed call never made a
		// request, so it must not cost one.
		if (prompt.isNullOrBlank()) return ToolResult.error("missing required argument 'system_prompt'")
		if (message.isNullOrBlank()) return ToolResult.error("missing required argument 'user_message'")
		if (prompt.length > TRIAL_MAX_PROMPT_CHARS) {
			return ToolResult.error(
				"system_prompt is ${prompt.length} characters; the limit is $TRIAL_MAX_PROMPT_CHARS",
			)
		}
		if (message.length > TRIAL_MAX_MESSAGE_CHARS) {
			return ToolResult.error(
				"user_message is ${message.length} characters; the limit is $TRIAL_MAX_MESSAGE_CHARS",
			)
		}

		Diag.i("trial", "request model=$model promptChars=${prompt.length} messageChars=${message.length}")
		val leftAfter = takeBudget()
			?: return ToolResult.error(
				"The trial budget for this conversation is used up. Do not retry: ask the " +
					"user to authorize another round, and keep the draft unchanged until then.",
			)

		val request = ChatRequest(
			model = model,
			messages = listOf(
				ChatMessage(Role.System, prompt),
				ChatMessage(Role.User, message),
			),
			// The whole point of the trial is what the model says with no
			// capability: an empty tool list is the fence, not an omission.
			tools = emptyList(),
			// A trial is a content check, not a reasoning task. Saying so in
			// the result keeps "the reply looked short" from being misread.
			thinking = false,
		)

		val text = StringBuilder()
		var failure: String? = null
		var usage: StreamChunk.Usage? = null
		try {
			withTimeout(TRIAL_TIMEOUT_MS) {
				provider.stream(request).collect { chunk ->
					when (chunk) {
						is StreamChunk.TextDelta -> text.append(chunk.text)
						is StreamChunk.Usage -> usage = chunk
						is StreamChunk.Failure -> failure = chunk.message
						else -> Unit
					}
				}
			}
		} catch (e: TimeoutCancellationException) {
			Diag.w("trial", "request timed out")
			return failed("the request timed out after ${TRIAL_TIMEOUT_MS / 1000}s", leftAfter)
		} catch (e: CancellationException) {
			throw e
		} catch (e: Exception) {
			Diag.w("trial", "request failed: ${e.javaClass.simpleName}")
			return failed("${e.javaClass.simpleName}: ${e.message.orEmpty()}".trim(), leftAfter)
		}

		if (failure != null) {
			Diag.w("trial", "provider refused the trial request")
			return failed(failure.orEmpty(), leftAfter)
		}

		val reply = text.toString().trim()
		Diag.i("trial", "ok replyChars=${reply.length} left=$leftAfter")
		return ToolResult.ok(format(prompt, message, reply, usage, leftAfter))
	}

	private fun failed(reason: String, leftAfter: Int): ToolResult = ToolResult.error(
		"trial_run failed: $reason\n\n" +
			"The request was made, so it spent one; budget left: " +
			"$leftAfter of $TRIAL_REQUESTS_PER_GRANT.\n" +
			"The draft was not saved.",
	)

	private fun format(
		prompt: String,
		message: String,
		reply: String,
		usage: StreamChunk.Usage?,
		leftAfter: Int,
	): String = buildString {
		appendLine("trial_run · $model · 1 request · budget left: $leftAfter of $TRIAL_REQUESTS_PER_GRANT")
		appendLine("(a simulation: one reply to one message, no tools, thinking off. Not proof of quality.)")
		appendLine()
		appendLine("### system (the draft, as sent)")
		appendLine(prompt.take(TRIAL_ECHO_CHARS))
		if (prompt.length > TRIAL_ECHO_CHARS) {
			appendLine("[system prompt truncated here; ${prompt.length} characters total]")
		}
		appendLine()
		appendLine("### user")
		appendLine(message)
		appendLine()
		appendLine("### assistant")
		appendLine(reply.ifEmpty { "[no text was returned]" })
		usage?.let { u ->
			val promptTokens = u.promptTokens?.toString() ?: "?"
			val completionTokens = u.completionTokens?.toString() ?: "?"
			appendLine()
			appendLine("### usage")
			appendLine("prompt $promptTokens · completion $completionTokens tokens")
		}
	}
}

/** Read a string argument the way the other tools do, tolerating JSON quoting. */
private fun stringArg(arguments: JsonObject, name: String): String? =
	arguments[name]
		?.let { runCatching { it.toString().trim('"') }.getOrNull() }
		?.trim()
