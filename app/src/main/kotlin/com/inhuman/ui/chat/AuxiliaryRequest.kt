package com.inhuman.ui.chat

import com.inhuman.core.ai.ChatProvider
import com.inhuman.core.ai.ChatRequest
import com.inhuman.core.ai.FinishReason
import com.inhuman.core.ai.StreamChunk
import com.inhuman.core.common.diag.Diag

/**
 * The reasoning settings an auxiliary request inherits from its conversation.
 *
 * ## Why an auxiliary request may not choose its own "off"
 *
 * `thinking = false` is only a fact on a provider whose wire format carries the
 * field. The OpenAI-compatible adapter has four reasoning modes
 * (`docs/03-ai-provider.md`), and only `deepseek` sends `thinking`: `opencode`
 * sends `reasoning_effort` and `reasoning_content`, and `none` sends neither. A
 * private "off" therefore buys nothing where the field is dropped -- the model
 * keeps its own default, which on the OpenCode gateways is to think -- and the
 * one visible effect is the output ceiling being spent on reasoning.
 *
 * Two failures came from exactly that, and both were read as "the model said
 * nothing": a summary that returned 14,388 characters of reasoning and no
 * summary, and a page preview that returned an empty description after
 * reasoning filled its whole 700-token ceiling. So an auxiliary request carries
 * the conversation's own settings, the same way the summary and compaction
 * passes do. The user already has this knob; a helper that quietly sets it
 * differently is a second one, and it is the one nobody can see.
 */
internal data class AuxiliaryReasoning(
	val thinking: Boolean,
	val effort: String?,
) {
	/** The same request, carrying the conversation's reasoning settings. */
	fun applyTo(request: ChatRequest): ChatRequest =
		request.copy(thinking = thinking, reasoningEffort = effort)

	/**
	 * What was asked for, in a tool result's own words.
	 *
	 * "requested" is load-bearing: the app cannot promise the model obeyed, and
	 * a result that says "thinking off" as a fact is the sentence this change
	 * exists to remove.
	 */
	val asked: String
		get() = when {
			!thinking -> "no thinking requested"
			effort != null -> "thinking requested at effort $effort"
			else -> "thinking requested"
		}
}

/**
 * What one auxiliary stream produced, including what it produced instead of text.
 *
 * The reasoning length is kept for the same reason the summarizer keeps it: it
 * is what tells "the model thought and ran out of ceiling" apart from "the
 * model chose to say nothing", and the two need different sentences in front of
 * a model that is deciding whether to try again.
 */
internal data class AuxiliaryAnswer(
	val text: String = "",
	val reasoningChars: Int = 0,
	val finish: FinishReason? = null,
	val failure: String? = null,
	val promptTokens: Int? = null,
	val completionTokens: Int? = null,
) {
	val isEmpty: Boolean get() = text.isBlank()

	/**
	 * Why there is no text, in one clause a model can act on.
	 *
	 * [ceiling] is the request's own `maxTokens`, or null when it asked for the
	 * provider default: naming a ceiling that was never sent would be a second
	 * guess dressed as a fact.
	 */
	fun whyEmpty(ceiling: Int?): String = when {
		failure != null -> "the provider refused the request: $failure"
		reasoningChars > 0 -> buildString {
			append("the model wrote ")
			append(reasoningChars)
			append(" characters of reasoning and no text")
			if (finish == FinishReason.Length) {
				append(" before the ")
				append(ceiling?.let { "$it-token " } ?: "")
				append("output ceiling")
			}
		}
		finish == FinishReason.Length ->
			"it reached the ${ceiling?.let { "$it-token " } ?: ""}output ceiling " +
				"before writing any text"
		finish == FinishReason.ContentFilter -> "the provider's content filter stopped it"
		finish == FinishReason.Cancelled -> "the request was cancelled"
		else -> "the provider returned an empty answer"
	}
}

/**
 * One auxiliary request, collected whole, with the line that was missing.
 *
 * A failure is returned rather than thrown: every caller has a better sentence
 * than a stack trace -- a refusal, an empty page, a null pass -- and decides for
 * itself how loud to be.
 *
 * The diag line is the part that did not exist. The provider's own `stream end`
 * line counts bytes, frames and chunks, which cannot separate "thought until the
 * ceiling" from "said nothing", and the transcript keeps only the sentence the
 * tool wrote. Between those two, a blank answer used to leave no evidence
 * anywhere, which is why the first report of this bug could only say that the
 * vision model "returned nothing".
 */
internal suspend fun collectAuxiliary(
	provider: ChatProvider,
	request: ChatRequest,
	tag: String,
): AuxiliaryAnswer {
	val text = StringBuilder()
	var reasoningChars = 0
	var finish: FinishReason? = null
	var failure: String? = null
	var promptTokens: Int? = null
	var completionTokens: Int? = null
	provider.stream(request).collect { chunk ->
		when (chunk) {
			is StreamChunk.TextDelta -> text.append(chunk.text)
			is StreamChunk.ReasoningDelta -> reasoningChars += chunk.text.length
			is StreamChunk.Finish -> finish = chunk.reason
			is StreamChunk.Usage -> {
				promptTokens = chunk.promptTokens
				completionTokens = chunk.completionTokens
			}
			is StreamChunk.Failure -> failure = chunk.message
			else -> Unit
		}
	}
	val answer = AuxiliaryAnswer(
		text = text.toString().trim(),
		reasoningChars = reasoningChars,
		finish = finish,
		failure = failure,
		promptTokens = promptTokens,
		completionTokens = completionTokens,
	)
	Diag.i(
		tag,
		"auxiliary text=${answer.text.length}chars reasoning=$reasoningChars " +
			"finish=${finish ?: "-"} tokens=${promptTokens ?: "?"}/${completionTokens ?: "?"} " +
			"thinking=${request.thinking ?: "default"} effort=${request.reasoningEffort ?: "-"}",
	)
	return answer
}
