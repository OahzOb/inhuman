package com.inhuman.ui.chat

import com.inhuman.core.ai.ChatMessage
import com.inhuman.core.ai.ChatProvider
import com.inhuman.core.ai.ChatRequest
import com.inhuman.core.ai.Role
import com.inhuman.core.ai.Tool
import com.inhuman.core.ai.ToolResult
import com.inhuman.core.common.diag.Diag
import com.inhuman.core.data.db.TrialBudget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject

/** The name the workshop model calls, and the name the transcript stores. */
internal const val TRIAL_TOOL_NAME = "trial_run"

/**
 * The counted grant sizes one authorization may buy.
 *
 * The user picks one in the consent dialogue, which also always offers an
 * uncapped grant; [TRIAL_DEFAULT_GRANT_REQUESTS] is preselected. Constants, not
 * a Settings row: the number the dialogue names must be the number the
 * accounting stores, and a second place to edit would let the two drift. The
 * grant used to be a single constant (24 since 2026-12-01), sized for roughly
 * three three-round scene rehearsals or a mix of rehearsals and prompt trials;
 * 100 is the same argument with room for a long authoring session.
 */
internal val TRIAL_GRANT_CHOICES = listOf(
	/** Preselected: the grant every workshop trial used before the choice existed. */
	24,
	100,
)

/** The counted grant the dialogue preselects. */
internal const val TRIAL_DEFAULT_GRANT_REQUESTS = 24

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
 * The user authorizes a counted or an uncapped number of requests once per
 * conversation (the gate in `ChatViewModel.gateEngineCall` asks, and the
 * dialogue's chosen grant is what gets stored). Each call spends one before
 * the request is made: a provider failure still cost a request, and pretending
 * otherwise would let a retry loop spend without a cap. The result says what is
 * left -- a count, or that the user removed the cap.
 */
internal class TrialRunTool(
	private val provider: ChatProvider,
	/** The assistant's own model: what a trial uses unless the user listed others. */
	private val inheritedModel: String,
	/**
	 * The user's rehearsal model list. Empty means "inherit the assistant".
	 * One entry pins the rehearsal; several are a candidate list the author
	 * model chooses from, never a list it can add to.
	 */
	private val allowedModels: List<String>,
	/** What the conversation's own turns send (`thinking` / effort). */
	private val reasoning: AuxiliaryReasoning,
	/**
	 * Spend one authorized request and return the grant that is left, or null
	 * when nothing is authorized. The host owns the counter and its
	 * persistence; the tool only asks, so a refusal cannot leave the count
	 * half-spent. An uncapped grant comes back unchanged.
	 */
	private val takeBudget: suspend () -> TrialBudget?,
) : Tool {

	override val name: String = TRIAL_TOOL_NAME

	override val description: String =
		"Run one system-prompt draft against one user message and return the " +
			"rendered system, the reply and the usage. Use it to check a draft " +
			"before proposing it; the draft is not saved and the subject gets no " +
			"tools, files or network. Each call spends one request from the " +
			"conversation's trial budget. When the assistant has a rehearsal model " +
			"list, pass model to choose one of those; otherwise the assistant's own " +
			"model is used."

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
			"model" to mapOf(
				"type" to "string",
				"description" to
					"Optional. One of the assistant's rehearsal models. Only valid " +
					"when the user configured a list; the first entry is the " +
					"default, and a model outside the list is refused.",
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

		// The model is the user's choice, expressed as a list on the assistant;
		// the agent may only pick inside that list (docs/08 §1.8 B tier). The
		// rule is shared with the scene rehearsal.
		val requestedModel = stringArg(arguments, "model")
		val model = when (
			val choice = chooseRehearsalModel(requestedModel, inheritedModel, allowedModels)
		) {
			is RehearsalModelChoice.Chosen -> choice.model
			is RehearsalModelChoice.Refused -> return ToolResult.error(choice.message)
		}
		Diag.i("trial", "request model=$model promptChars=${prompt.length} messageChars=${message.length}")
		val budgetAfter = takeBudget()
			?: return ToolResult.error(
				"The rehearsal budget for this conversation is used up. Do not retry: ask the " +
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
		)

		// The conversation's reasoning settings travel with the request. This used
		// to claim "thinking off", which is not a field every provider carries: on
		// an OpenCode profile the model thought anyway and the result described a
		// request that had never been made.
		val answer = try {
			withTimeout(TRIAL_TIMEOUT_MS) {
				collectAuxiliary(provider, reasoning.applyTo(request), "trial")
			}
		} catch (e: TimeoutCancellationException) {
			Diag.w("trial", "request timed out")
			return failed("the request timed out after ${TRIAL_TIMEOUT_MS / 1000}s", budgetAfter)
		} catch (e: CancellationException) {
			throw e
		} catch (e: Exception) {
			Diag.w("trial", "request failed: ${e.javaClass.simpleName}")
			return failed("${e.javaClass.simpleName}: ${e.message.orEmpty()}".trim(), budgetAfter)
		}

		answer.failure?.let { failure ->
			Diag.w("trial", "provider refused the trial request")
			return failed(failure, budgetAfter)
		}

		Diag.i("trial", "ok replyChars=${answer.text.length} left=${budgetAfter.describeLeft()}")
		return ToolResult.ok(format(prompt, message, answer, budgetAfter, model))
	}

	private fun failed(reason: String, budgetAfter: TrialBudget): ToolResult = ToolResult.error(
		"trial_run failed: $reason\n\n" +
			"The request was made, so it spent one; ${budgetAfter.describeLeft()}.\n" +
			"The draft was not saved.",
	)

	private fun format(
		prompt: String,
		message: String,
		answer: AuxiliaryAnswer,
		budgetAfter: TrialBudget,
		model: String,
	): String = buildString {
		val origin = if (allowedModels.isEmpty()) "inherited" else "configured"
		appendLine("trial_run · $model ($origin) · 1 request · ${budgetAfter.describeLeft()}")
		appendLine("(a simulation: one reply to one message, no tools, ${reasoning.asked}. Not proof of quality.)")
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
		appendLine(answer.text.ifEmpty { "[no text was returned: ${answer.whyEmpty(null)}]" })
		if (answer.promptTokens != null || answer.completionTokens != null) {
			appendLine()
			appendLine("### usage")
			appendLine(
				"prompt ${answer.promptTokens ?: "?"} · " +
					"completion ${answer.completionTokens ?: "?"} tokens",
			)
		}
	}
}

/** Read a string argument the way the other tools do, tolerating JSON quoting. */
private fun stringArg(arguments: JsonObject, name: String): String? =
	arguments[name]
		?.let { runCatching { it.toString().trim('"') }.getOrNull() }
		?.trim()

/**
 * The model a workshop rehearsal may use, decided by the user's list.
 *
 * A rehearsal runs a real completion on the user's provider account, and the
 * model is the user's choice (docs/08 §1.8 B tier): an empty list inherits the
 * assistant's model, one entry pins it, several are a candidate list the author
 * model may choose among but never extend. Shared by `trial_run` and
 * `rp_rehearse` so the two helpers cannot disagree about what "inherit" means.
 */
internal sealed interface RehearsalModelChoice {
	data class Chosen(val model: String) : RehearsalModelChoice

	data class Refused(val message: String) : RehearsalModelChoice
}

/**
 * How a spent grant reads in a result line.
 *
 * The result names what is left, not "of N": the grant size is the user's
 * choice and no longer a constant, and the original size is not stored, so a
 * "7 of 24" line could only be wrong once someone picks 100. An uncapped grant
 * says so rather than printing a count it does not have.
 */
internal fun TrialBudget.describeLeft(): String = when (this) {
	TrialBudget.None -> "no requests left"
	is TrialBudget.Remaining -> "$requests request(s) left"
	TrialBudget.Unlimited -> "no limit"
}

internal fun chooseRehearsalModel(
	requested: String?,
	inheritedModel: String,
	allowedModels: List<String>,
): RehearsalModelChoice = when {
	allowedModels.isEmpty() -> {
		if (requested != null && requested != inheritedModel) {
			RehearsalModelChoice.Refused(
				"This assistant has no rehearsal model list, so a rehearsal uses the " +
					"assistant's own model ($inheritedModel). Remove the model argument.",
			)
		} else {
			RehearsalModelChoice.Chosen(inheritedModel)
		}
	}
	requested == null -> RehearsalModelChoice.Chosen(allowedModels.first())
	requested in allowedModels -> RehearsalModelChoice.Chosen(requested)
	else -> RehearsalModelChoice.Refused(
		"model '$requested' is not in this assistant's rehearsal model list " +
			"(${allowedModels.joinToString()}). Choose one of those.",
	)
}
