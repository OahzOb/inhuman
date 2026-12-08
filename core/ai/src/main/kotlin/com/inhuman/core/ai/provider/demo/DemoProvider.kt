package com.inhuman.core.ai.provider.demo

import com.inhuman.core.ai.ChatProvider
import com.inhuman.core.ai.ChatRequest
import com.inhuman.core.ai.FinishReason
import com.inhuman.core.ai.RemoteModel
import com.inhuman.core.ai.ReasoningType
import com.inhuman.core.ai.Role
import com.inhuman.core.ai.StreamChunk
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow

/**
 * A provider that answers from a script.
 *
 * ## Why this ships rather than living in a test
 *
 * The streaming path -- provider chunks into view-model state into Compose into
 * a rendered bubble -- is the part of this app most likely to break, and it is
 * also the part an API key gate keeps out of reach during development. A
 * fixture-driven provider makes the whole path exercisable without a key, a
 * network, or a bill.
 *
 * It is also the honest way to see the UI work: a screenshot of a real reply is
 * evidence about the network, while a screenshot of this is evidence about the
 * app. Both matter, and only one of them is available on demand.
 *
 * ## Why it calls tools
 *
 * Text alone exercises one path. The branches that actually break are the ones
 * with state in them: the tool loop, the approval gate, and the chip that has
 * to say a call was refused rather than pending. None of those could be reached
 * without a key while this provider only spoke prose -- which meant the app's
 * most consequential control was the one thing that could not be demonstrated.
 *
 * So when the request carries tools, the script is: create a file, then ask to
 * delete it. Deleting was the one gated operation, so that turn raised the
 * dialog and declining it is what the declined state exists for.
 *
 * **It is no longer gated by default** (`docs/09-approvals.md`: deletion inside
 * a conversation's own directory is reversible, because the agent is confined
 * to that directory and what the user brings in is a copy). The script is
 * unchanged and still worth having -- the delete now runs instead of asking,
 * which is the behaviour to see -- and the approval path is still reachable by
 * configuring a rule on `delete_file`. Nothing here fakes a gate: a demo that
 * asked for approval the app would not ask for would be the same class of lie
 * as a comment that contradicts its code.
 *
 * ## What it deliberately does not do
 *
 * It does not decide anything the app decides. Both calls are emitted **only if
 * the request already offers them**, so an assistant with file tools switched
 * off gets the prose script and no calls -- which is the correct behaviour and
 * also the reason this reads `request.tools` instead of assuming.
 */
class DemoProvider(
	private val chunkDelayMillis: Long = 22,
) : ChatProvider {

	override val id: String = "demo"

	override suspend fun listModels(): List<RemoteModel> = listOf(
		RemoteModel(
			id = "demo-model",
			displayName = "Demo model (no network)",
			contextWindow = 64_000,
			maxOutputTokens = 4_096,
			inputModalities = listOf("text", "image"),
			supportedEffortLevels = listOf("low", "high"),
			defaultEffortLevel = "high",
		),
	)

	override fun stream(request: ChatRequest): Flow<StreamChunk> = flow {
		val offered = request.tools.map { it.name }.toSet()

		// The suggestion tool's own request, not a conversation turn: no tools,
		// or exactly the emit tool, and the last message carries the pair the
		// tool built. Answering it with the file script would make the demo
		// create files while generating three chips.
		if (isSuggestionRequest(request, offered)) {
			emitSuggestion(offered)
			return@flow
		}

		// A role-play scene. The app puts a fixed marker in the system message
		// (RoleplayPrompt.SYSTEM_MARKER); keying on it rather than on "no tools"
		// matters, because a continuous scene always carries `recall` and
		// `unavailable_tools`, so the tool set is never empty. Returning before
		// the file script also keeps a scene with file tools from writing files
		// while it is supposed to be telling a story.
		if (isRoleplayRequest(request)) {
			emitRoleplay(groupNames(request))
			return@flow
		}

		// The hidden post-turn state pass. It has no tools and its system message
		// starts with a fixed app-written line, so it is recognised by that line.
		// The scripted answer carries no field changes and three player lines:
		// that is what puts the recommended-reply chips (and the state-pass
		// snapshot path) within reach with no key and no network.
		if (isStatePassRequest(request)) {
			emitStatePass()
			return@flow
		}

		val calls = scriptedCalls(request, offered)
		// After the answer, and only then: a turn that is still calling file
		// tools is not finished, and a suggestion call in that round would make
		// the demo ask for it before there is anything to suggest about.
		val suggestion = if (calls.isEmpty() && SUGGEST_TOOL in offered) {
			ScriptedCall(SUGGEST_TOOL, "{}")
		} else {
			null
		}
		val emitted = if (suggestion == null) calls else calls + suggestion

		// Reasoning first. Real reasoning models emit this before any visible
		// text, and the UI has to place it above the answer rather than
		// interleaved with it.
		emit(StreamChunk.ReasoningStart(type = ReasoningType.Summary))
		for (piece in reasoningFor(calls).split(" ")) {
			emit(StreamChunk.ReasoningDelta("$piece "))
			delay(chunkDelayMillis)
		}
		emit(StreamChunk.ReasoningEnd())

		// A pause where a real model would be thinking before its first token.
		delay(180)

		emit(StreamChunk.TextStart())
		val answer = when {
			calls.any { it.name == PROPOSAL_TOOL } -> PROPOSAL_PREAMBLE
			// The Moments script is a content proposal: the card below opens the
			// page instead of pasting the posts into the transcript.
			calls.any { it.name == POST_MOMENTS_TOOL } -> MOMENTS_PREAMBLE
			// The configuration workshop's three drafts are also proposals: they
			// write nothing and open the user's editors or cards.
			calls.any {
				it.name == PROPOSE_ASSISTANT_TOOL ||
					it.name == PROPOSE_INSTRUCTION_TOOL ||
					it.name == PROPOSE_PROMPT_TOOL
			} -> CONFIG_PREAMBLE
			calls.isNotEmpty() -> CALL_PREAMBLE
			// Scoped to *this* turn, which is the bug this fixes. Scanning the
			// whole history for a tool message meant that once a conversation
			// had used a tool anywhere, every later turn answered with
			// AFTER_TOOLS -- including turns that made no calls at all, so a
			// plain question came back labelled "Used 2 tools" while the model
			// had asked for nothing. TEXT_ANSWER was unreachable after the
			// first tool turn.
			request.messages
				.drop(request.messages.indexOfLast { it.role == Role.User } + 1)
				.any { it.role == Role.Tool } -> AFTER_TOOLS

			else -> TEXT_ANSWER
		}
		for (piece in answer.split(" ")) {
			emit(StreamChunk.TextDelta("$piece "))
			delay(chunkDelayMillis)
		}
		emit(StreamChunk.TextEnd())

		emitted.forEachIndexed { index, call -> emitCall(index, call) }

		// The billed total, with the reasoning as a subset of it, the way every
		// real adapter reports usage. Counting only the answer here would make
		// the demo's speed mean something the real providers' speeds do not.
		val reasoning = reasoningFor(calls)
		val completion = (answer.length + reasoning.length) / 4
		emit(
			StreamChunk.Usage(
				promptTokens = 128,
				completionTokens = completion,
				totalTokens = 128 + completion,
				cachedPromptTokens = 96,
				reasoningTokens = reasoning.length / 4,
			),
		)

		emit(
			StreamChunk.Finish(
				// Said honestly rather than always `Stop`: a turn that asked for
				// tools did not finish answering, and the transcript prints this
				// word next to the reply.
				reason = if (emitted.isEmpty()) FinishReason.Stop else FinishReason.ToolCalls,
				responseId = "demo-${System.currentTimeMillis()}",
				model = "demo-model",
			),
		)
	}

	/**
	 * Whether the app's request is a role-play scene.
	 *
	 * The marker is a contract between two strings in this repository, like
	 * [SUGGESTION_QUESTION_PREFIX]: `RoleplayPrompt` writes it into the system
	 * message and `:core:ai` cannot see app code, so the constant is duplicated
	 * here. It is a fixed label, not anything a card or a user writes, so a
	 * scene cannot accidentally trigger it and ordinary chats cannot either.
	 */
	private fun isRoleplayRequest(request: ChatRequest): Boolean =
		request.messages.firstOrNull { it.role == Role.System }
			?.content?.contains(ROLEPLAY_MARKER) == true

	/**
	 * Whether this request is the hidden post-turn state pass.
	 *
	 * Same contract shape as [isRoleplayRequest]: `ScenePassPrompts` writes a
	 * fixed opening line into the system message, and `:core:ai` cannot see app
	 * code, so the literal is duplicated here. The request carries no tools, so
	 * a generic text answer would make the pass a silent no-op offline.
	 */
	private fun isStatePassRequest(request: ChatRequest): Boolean =
		request.messages.firstOrNull { it.role == Role.System }
			?.content?.startsWith(STATE_PASS_MARKER) == true

	/**
	 * The scripted state-pass answer: no document change, three suggested
	 * player lines.
	 *
	 * It is JSON because the real pass returns JSON; chunked without inserting
	 * spaces, because the text is data and `split(" ")` would corrupt strings
	 * inside it.
	 */
	private suspend fun FlowCollector<StreamChunk>.emitStatePass() {
		emit(StreamChunk.TextStart())
		for (piece in STATE_PASS_ANSWER.chunked(24)) {
			emit(StreamChunk.TextDelta(piece))
			delay(chunkDelayMillis)
		}
		emit(StreamChunk.TextEnd())
		emit(
			StreamChunk.Usage(
				promptTokens = 96,
				completionTokens = STATE_PASS_ANSWER.length / 4,
				totalTokens = 96 + STATE_PASS_ANSWER.length / 4,
			),
		)
		emit(
			StreamChunk.Finish(
				reason = FinishReason.Stop,
				responseId = "demo-state-${System.currentTimeMillis()}",
				model = "demo-model",
			),
		)
	}

	/**
	 * The cast names the app wrote into a group-chat block, or an empty list.
	 *
	 * The demo writes a reply for the scene's own roster rather than two fixed
	 * names: the page attributes a line only to a member, so a script whose names
	 * are not in the cast would render as narration and demonstrate nothing.
	 * The block's member lines are app-written (`- name: persona`), not text a
	 * card can forge, so reading them is not reading untrusted input.
	 */
	private fun groupNames(request: ChatRequest): List<String> {
		val system = request.messages.firstOrNull { it.role == Role.System }?.content.orEmpty()
		if (!system.contains(GROUP_MARKER)) return emptyList()
		val start = system.indexOf(GROUP_MARKER)
		val end = system.indexOf("[END GROUP CHAT]", start)
		val block = system.substring(start, if (end < 0) system.length else end)
		return block.lineSequence()
			.mapNotNull { line ->
				val trimmed = line.trim()
				if (!trimmed.startsWith("- ")) {
					null
				} else {
					trimmed.removePrefix("- ").substringBefore(':').trim().takeIf { it.isNotEmpty() }
				}
			}
			.toList()
	}

	/**
	 * The scripted scene answer.
	 *
	 * No reasoning block and no tool calls: a conversation in demo mode should
	 * show the streaming renderer and the role-play projection, not another
	 * copy of the file-tool script. The last line stays honest about what it
	 * is -- a demo that pretended to be a model would be the same class of lie
	 * as a comment that contradicts its code.
	 *
	 * A group scene gets a two-speaker answer built from the cast's own names,
	 * so the bubbles, avatars and the per-speaker split are visible offline.
	 */
	private suspend fun FlowCollector<StreamChunk>.emitRoleplay(groupNames: List<String>) {
		val answer = if (groupNames.size >= 2) {
			groupAnswer(groupNames[0], groupNames[1])
		} else {
			ROLEPLAY_ANSWER
		}
		emit(StreamChunk.TextStart())
		for (piece in answer.split(" ")) {
			emit(StreamChunk.TextDelta("$piece "))
			delay(chunkDelayMillis)
		}
		emit(StreamChunk.TextEnd())
		emit(
			StreamChunk.Usage(
				promptTokens = 96,
				completionTokens = answer.length / 4,
				totalTokens = 96 + answer.length / 4,
			),
		)
		emit(
			StreamChunk.Finish(
				reason = FinishReason.Stop,
				responseId = "demo-roleplay-${System.currentTimeMillis()}",
				model = "demo-model",
			),
		)
	}

	/**
	 * Whether this request is the suggestion tool's own call.
	 *
	 * The tool format is unambiguous (`emit_suggestions` is only ever offered
	 * there). The text format has no tool to key on, so it is recognised by the
	 * prefix the tool writes in front of the question; that is a contract
	 * between two strings in this repository, and the demo is the only reader.
	 */
	private fun isSuggestionRequest(request: ChatRequest, offered: Set<String>): Boolean =
		EMIT_TOOL in offered ||
			request.messages.lastOrNull()?.content?.startsWith(SUGGESTION_QUESTION_PREFIX) == true

	/**
	 * The suggestion model's answer: a tool call, or the same lines as text.
	 *
	 * Both are what the real tool accepts, so the demo exercises whichever
	 * format the assistant selected instead of only the one that is easy here.
	 */
	private suspend fun FlowCollector<StreamChunk>.emitSuggestion(offered: Set<String>) {
		emit(StreamChunk.TextStart())
		if (EMIT_TOOL !in offered) {
			for (line in SUGGESTIONS) {
				emit(StreamChunk.TextDelta("$line\n"))
				delay(chunkDelayMillis)
			}
		}
		emit(StreamChunk.TextEnd())
		if (EMIT_TOOL in offered) {
			emitCall(0, ScriptedCall(EMIT_TOOL, SUGGESTION_ARGUMENTS))
		}
		emit(
			StreamChunk.Usage(
				promptTokens = 64,
				completionTokens = 24,
				totalTokens = 88,
			),
		)
		emit(
			StreamChunk.Finish(
				reason = if (EMIT_TOOL in offered) FinishReason.ToolCalls else FinishReason.Stop,
				responseId = "demo-suggest-${System.currentTimeMillis()}",
				model = "demo-model",
			),
		)
	}

	/**
	 * What this turn asks for, if anything.
	 *
	 * ## Why the turn is inferred from the transcript
	 *
	 * A provider is stateless -- it is handed a history and answers it -- and a
	 * demo that kept a counter instead would desynchronise the moment a reply
	 * was regenerated or a branch was switched, then start calling delete on a
	 * file that is already gone. The history says which turn this is, so the
	 * history is what is read: anything after the last user message is this
	 * turn's own work in progress, and a tool result in there means the calls
	 * have been made and it is time to talk.
	 *
	 * The same reasoning explains the empty result for a request with no user
	 * message at all: there is nothing to answer.
	 */
	/**
	 * The rehearsal helper and the words that make the demo call it.
	 *
	 * The nested request goes back through this provider, which answers it as
	 * prose: the whole trial loop -- tool call, request, transcript result --
	 * therefore runs with no key and no network.
	 */
	internal val TRIAL_TOOL = "trial_run"
	private val TRIAL_MARKER = "rehearse"
	private val TRIAL_MARKER_ZH = "试跑"
	private val TRIAL_ARGUMENTS =
		"""{"system_prompt":"You are a terse assistant. Answer in one short sentence.","user_message":"Say hello in exactly three words."}"""

	private fun scriptedCalls(request: ChatRequest, offered: Set<String>): List<ScriptedCall> {
		val lastUser = request.messages.indexOfLast { it.role == Role.User }
		if (lastUser < 0) return emptyList()

		// "plain" in the message means talk, do not act.
		//
		// Not a magic word for its own sake: the tool turn ends by raising the
		// approval gate, so without a way to ask for prose the demo's long
		// answer can only ever be read *after* answering a dialog. That makes
		// the one thing the long answer exists to show -- text arriving and
		// being parsed as it arrives -- the one thing that cannot be watched.
		if (request.messages[lastUser].content.contains(PLAIN_MARKER, ignoreCase = true)) {
			return emptyList()
		}

		val inFlight = request.messages.drop(lastUser + 1)
		if (inFlight.any { it.role == Role.Tool }) return emptyList()
		// A retry of the same turn arrives with the previous attempt's calls
		// still attached. Answering it with the same calls again is the loop
		// this check exists to prevent.
		if (inFlight.any { it.toolCalls.isNotEmpty() }) return emptyList()

		// A workshop conversation: the host appends both the scene-proposal tool
		// and the configuration helpers, so all three proposal cards can be
		// exercised end to end with no key and no network. Keyed on the words so
		// an ordinary workshop question still answers as prose; the tools
		// themselves create nothing, so the demo is not writing app state behind
		// the user's back. Scene wins when a message names both, which is the
		// documented order.
		if (
			PROPOSAL_TOOL in offered &&
			request.messages[lastUser].content.contains(SCENE_MARKER, ignoreCase = true)
		) {
			return listOf(ScriptedCall(PROPOSAL_TOOL, PROPOSAL_ARGUMENTS))
		}

		// The configuration side of the same workshop. Keyed on "config" (or
		// 配置) so an ordinary workshop question still answers as prose; the
		// helpers write nothing, so the demo is not changing app state behind the
		// user's back.
		if (
			PROPOSE_ASSISTANT_TOOL in offered &&
			(
				request.messages[lastUser].content.contains(CONFIG_MARKER, ignoreCase = true) ||
					request.messages[lastUser].content.contains(CONFIG_MARKER_ZH, ignoreCase = true)
				)
		) {
			return buildList {
				add(ScriptedCall(PROPOSE_ASSISTANT_TOOL, ASSISTANT_PROPOSAL_ARGUMENTS))
				// The instruction helper defaults to this conversation's own
				// workspace, so the demo script needs no workspace name.
				if (PROPOSE_INSTRUCTION_TOOL in offered) {
					add(ScriptedCall(PROPOSE_INSTRUCTION_TOOL, INSTRUCTION_PROPOSAL_ARGUMENTS))
				}
				// The prompt-library draft writes nothing either: its card's
				// Save button is the only write.
				if (PROPOSE_PROMPT_TOOL in offered) {
					add(ScriptedCall(PROPOSE_PROMPT_TOOL, PROMPT_PROPOSAL_ARGUMENTS))
				}
			}
		}

		// The rehearsal: the workshop appends `trial_run`, so a message naming
		// it calls the helper. The draft and the case are tiny on purpose; the
		// point is the tool loop, not the content.
		if (
			TRIAL_TOOL in offered &&
			(
				request.messages[lastUser].content.contains(TRIAL_MARKER, ignoreCase = true) ||
					request.messages[lastUser].content.contains(TRIAL_MARKER_ZH, ignoreCase = true)
				)
		) {
			return listOf(ScriptedCall(TRIAL_TOOL, TRIAL_ARGUMENTS))
		}

		// The Moments loop: the script writes the posts file with the real
		// `write_file` tool, then publishes it. Both calls are only emitted when
		// the request offers them, so an assistant without file tools answers as
		// prose instead of demonstrating something it cannot do.
		if (
			POST_MOMENTS_TOOL in offered &&
			(
				request.messages[lastUser].content.contains(MOMENTS_MARKER, ignoreCase = true) ||
					request.messages[lastUser].content.contains(MOMENTS_MARKER_ZH)
				)
		) {
			return listOfNotNull(
				fileCall("write_file", offered, MOMENTS_WRITE_ARGUMENTS),
				ScriptedCall(POST_MOMENTS_TOOL, MOMENTS_PUBLISH_ARGUMENTS),
			)
		}

		return listOfNotNull(
			fileCall("write_file", offered, WRITE_ARGUMENTS),
			fileCall("delete_file", offered, DELETE_ARGUMENTS),
		)
	}

	private fun fileCall(name: String, offered: Set<String>, arguments: String): ScriptedCall? =
		if (name in offered) ScriptedCall(name, arguments) else null

	private fun reasoningFor(calls: List<ScriptedCall>): String =
		if (calls.isEmpty()) REASONING else REASONING_WITH_TOOLS

	/**
	 * One call, streamed the way a provider streams one.
	 *
	 * The arguments go out as **fragments**, not as a finished string. That is
	 * not decoration: sending them whole would skip the accumulation path, and
	 * a partial JSON document is exactly the input that path exists to handle.
	 */
	private suspend fun FlowCollector<StreamChunk>.emitCall(
		index: Int,
		call: ScriptedCall,
	) {
		emit(StreamChunk.ToolCallStart(index = index, id = "demo-call-$index", name = call.name))
		call.arguments.chunked(ARGUMENT_FRAGMENT).forEach { fragment ->
			emit(StreamChunk.ToolCallDelta(index = index, inputDelta = fragment))
			delay(chunkDelayMillis)
		}
		emit(StreamChunk.ToolCallEnd(index = index))
	}

	/** One call the script will make, as the name and the JSON it carries. */
	private data class ScriptedCall(val name: String, val arguments: String)

	internal companion object {
		/** How much of an argument string arrives per chunk. */
		const val ARGUMENT_FRAGMENT = 12

		/** Put this in a message to get prose instead of a tool turn. */
		const val PLAIN_MARKER = "plain"

		/**
		 * The tool the model calls after answering, and the tool the suggestion
		 * model calls to return its list.
		 *
		 * Duplicated from the app's tool because `:core:ai` cannot see app
		 * code. The two strings are the contract; `SuggestRepliesTool` is the
		 * other half.
		 */
		const val SUGGEST_TOOL = "suggest_replies"
		const val EMIT_TOOL = "emit_suggestions"

		/** The marker `SuggestRepliesTool` puts in front of the question. */
		const val SUGGESTION_QUESTION_PREFIX = "[suggest_replies]"

		/**
		 * The prefix of the app's role-play rules block.
		 *
		 * `RoleplayPrompt.SYSTEM_MARKER` is the other half of this contract; it
		 * lives in `:core:engine` (and therefore cannot be referenced from
		 * `:core:ai`), so the literal is duplicated. It is a fixed label, not
		 * text derived from a card, a scene or a user message.
		 */
		const val ROLEPLAY_MARKER = "[ROLE-PLAY"

		/**
		 * The opening of the app's group-chat block.
		 *
		 * `RoleplayPrompt.GROUP_MARKER` is the other half of this contract;
		 * duplicated for the same reason as [ROLEPLAY_MARKER].
		 */
		const val GROUP_MARKER = "[GROUP CHAT"

		/**
		 * The scripted group-chat reply, using the scene's own member names.
		 *
		 * A speech line names its speaker with a full-width colon, which is the
		 * convention the page parses; the parentheses are narration. Two members
		 * are enough to show the split, the avatars and the narration rows.
		 */
		fun groupAnswer(first: String, second: String): String = """
			（门上的雨声低下去。）

			$first：你终于来了。

			$second：坐吧，灯给你留着。

			（谁都没有先看谁。）
		""".trimIndent()

		/**
		 * The opening line of the hidden state pass's system prompt.
		 *
		 * `ScenePassPrompts.STATE_SYSTEM_MARKER` is the other half of this
		 * contract; it lives in the app module, so the literal is duplicated here
		 * like [ROLEPLAY_MARKER].
		 */
		const val STATE_PASS_MARKER = "You maintain the status document of a role-play scene."

		/**
		 * The state pass's scripted answer: no field changes (the demo scene keeps
		 * its authored state) and three player lines, so the recommended-reply
		 * chips are verifiable offline.
		 */
		val STATE_PASS_ANSWER =
			"""{"updates":{},"suggestions":["I set the lamp down between us.","Ask her who the tide watcher is.","Tell her the sea has been early before."]}"""

		/**
		 * The scripted scene reply.
		 *
		 * Markdown on purpose, like the other demo answers: the point of the
		 * offline path is to watch the incremental renderer and the role-play
		 * projection with no key, and a one-line answer would exercise neither.
		 * It also ends by naming itself a demo rather than pretending to be a
		 * model.
		 */
		val ROLEPLAY_ANSWER = """
			*The keeper sets the lamp down and looks up, as if the tide had carried you in.*

			"You are late," she says. The room smells of salt and cold iron. Then, quieter: "Or perhaps the sea is early."

			Keeper: Sit. The lamp is already lit.

			*She waits, one hand on the rail, for you to answer.*

			(Demo mode: this scene reply is scripted, not a model. Add a model key in settings to talk to a real character.)

			@@state time=02:20; place=The drowned coast; mood=Lamplight
		""".trimIndent()

		val SUGGESTIONS = listOf("Continue", "Explain the demo", "Try another question")

		const val SUGGESTION_ARGUMENTS =
			"""{"suggestions":["Continue","Explain the demo","Try another question"]}"""

		/**
		 * The file the script makes and then offers to delete.
		 *
		 * Under `demo/`, so it cannot be mistaken for something the user put
		 * there or for a file a real model wrote.
		 */
		const val DEMO_PATH = "demo/notes.txt"

		const val REASONING =
			"This is a demo reply, so there is no model behind it. " +
				"The text below is emitted one word at a time through the same " +
				"streaming path a real provider uses."

		const val REASONING_WITH_TOOLS =
			"This is a demo reply, so there is no model behind it. " +
				"Tools are switched on for this assistant, so the script will " +
				"create a file and then ask to delete it -- which is the one " +
				"call this app stops to ask about."

		/**
		 * The no-tools answer, and also Markdown on purpose.
		 *
		 * Same reasoning as [AFTER_TOOLS]: an assistant with no tools still
		 * renders through the incremental parser, so the demo's short path has
		 * to carry the constructs that are awkward while streaming rather than
		 * a single plain sentence. The fence opens long before it closes, which
		 * is the state a real reply spends most of its time in.
		 */
		/**
		 * A short maths section for the plain demo answer.
		 *
		 * Written as a normal string so `\$` is a literal dollar; a raw string
		 * would treat `$a` as a Kotlin template. JLaTeXMath renders it offline
		 * from the AAR's bundled fonts, which is the path the app's LaTeX
		 * rewrite exists to reach.
		 */
		val MATH_SECTION =
			"\n\n## Maths\n\n" +
				"Inline: \$a^2 + b^2 = c^2\$ stays in the paragraph, and " +
				"\$\\frac{1}{2}\$ is a fraction.\n\n" +
				"Display:\n\n" +
				"\$\$\\frac{-b \\pm \\sqrt{b^2 - 4ac}}{2a}\$\$\n\n" +
				"Both are drawn on the device from bundled fonts; no request is\n" +
				"made to render them.\n"

		val TEXT_ANSWER = """
			# Hello

			You are reading a simulated stream: the words arrived as individual
			chunks, were accumulated by the view model, and were rendered as they
			came.

			- The dimmed block above is a **reasoning region**, kept separate from
			  the answer rather than merged into it.
			- This reply is Markdown parsed *while it arrives*.

			| Tool | Mutates | Cost |
			| --- | --- | --- |
			| `read_file` | no | free |
			| `web_search` | no | paid per successful call, so a failed request costs nothing |
			| `ssh_exec` | yes, and not reversible | free, but the command runs on another machine |

			```
			a fence that is open, and not yet parseable,
			for as long as the tokens keep arriving
			```

			Add a DeepSeek key in settings to talk to a real model.
		""".trimIndent() + MATH_SECTION

		const val CALL_PREAMBLE =
			"Demo mode with tools. Creating a file, then deleting it. Configure a " +
				"rule on delete_file if you want to be asked first."

		/**
		 * The scene-proposal script for a workshop conversation.
		 *
		 * `rp_create_scene` is a host-appended, capability-free helper: it
		 * returns a proposal card and creates nothing. The demo uses it so the
		 * whole workshop loop -- tool, proposal card, tap, new scene -- is
		 * reachable offline with no key. Keyed on the word "scene" in the user
		 * message so an ordinary workshop question still answers as prose.
		 */
		const val PROPOSAL_TOOL = "rp_create_scene"
		const val SCENE_MARKER = "scene"

		val PROPOSAL_ARGUMENTS = """
			{"card":{"name":"The Lamp Keeper","description":"A keeper of a late-night counter who has seen every kind of traveller.","personality":"Dry, precise, quietly kind.","greeting":"The lamp is lit. Sit, and tell me what the sea did to you."},"scene":{"world":"A counter at the edge of a drowned city, open only at night.","premise":"You step in out of the rain.","stage":{"mood":"night","ground":"room","density":"compact","ornament":"dots","accent":"amber","typeface":"serif","kicker":"Demo · the counter after hours","panel":["time","place","mood"],"panelValues":{"time":"02:14","place":"The drowned coast","mood":"Lamplight"},"immersive":true},"front":{"place":"The drowned coast","time":"02:14","epigraph":"The sea keeps what it takes.","attribution":"A drowned proverb"},"state":{"scene":[{"id":"time","label":"Time","kind":"text","text":"02:14","pin":true},{"id":"place","label":"Place","kind":"text","text":"The drowned coast","pin":true},{"id":"weather","label":"Weather","kind":"enum","options":["rain","fog","clear"],"option":"rain","pin":true},{"id":"tide","label":"Tide","kind":"number","number":64,"min":0,"max":100},{"id":"clues","label":"Clues","kind":"list","items":["a brass key","salt on the stairs","the unlit lighthouse"]},{"id":"secret","label":"Secret","kind":"text","text":"She has been waiting for someone else.","hidden":true}],"people":[{"id":"keeper","name":"The Lamp Keeper","aliases":["the keeper","Auntie Wei"],"present":true,"fields":[{"id":"bond","label":"Bond","kind":"number","number":20,"min":0,"max":100,"pin":true},{"id":"mood","label":"Mood","kind":"enum","options":["calm","wary","tender"],"option":"Lamplight","pin":true},{"id":"trust","label":"Trust","kind":"boolean","flag":true},{"id":"tells","label":"Tells","kind":"list","items":["taps the rail","counts the lamps"]},{"id":"thought","label":"Inner","kind":"text","text":"The sea is early this year.","hidden":true}]},{"id":"watcher","name":"The Tide Watcher","aliases":["the watcher"],"present":false,"fields":[{"id":"mood","label":"Mood","kind":"text","text":"uneasy"},{"id":"where","label":"Last seen","kind":"text","text":"the lighthouse stairs"}]}],"pins":["scene.time","scene.place","scene.weather","people.keeper.bond","people.keeper.mood"]},"opening":{"intro":"在你推门之前，先告诉我：你是谁，今晚想走哪条路？","fields":[{"id":"name","label":"你的名字","kind":"text","required":true},{"id":"identity","label":"身份","kind":"choice","options":["巡夜人","学徒","逃兵"],"required":true},{"id":"road","label":"想走的线","kind":"choice","options":["留在柜台","追查灯塔","离开海岸"],"target":"scene.place","default":"留在柜台"}]}},"title":"The lamp is lit"}
		""".trimIndent()

		const val PROPOSAL_PREAMBLE =
			"Demo mode. The workshop helper prepared a scene proposal; nothing is " +
				"created until you tap Create and open."

		/**
		 * The configuration-workshop script: two drafts, no key, no writes.
		 *
		 * `app_propose_assistant` and `app_propose_instruction` are host-appended
		 * helpers that return cards and write nothing. The demo uses both so the
		 * draft -> editor -> Save loop is reachable offline; the assistant name is
		 * fixed, so a second save of the same draft is refused as a duplicate
		 * rather than silently creating twins.
		 */
		const val PROPOSE_ASSISTANT_TOOL = "app_propose_assistant"
		const val PROPOSE_INSTRUCTION_TOOL = "app_propose_instruction"
		const val PROPOSE_PROMPT_TOOL = "app_propose_prompt"
		const val CONFIG_MARKER = "config"
		const val CONFIG_MARKER_ZH = "配置"

		val ASSISTANT_PROPOSAL_ARGUMENTS = """
			{"name":"Notebook Keeper","prompt":"You keep the user's notes tidy. Ask before assuming, and reply in the user's language."}
		""".trimIndent()

		val INSTRUCTION_PROPOSAL_ARGUMENTS = """
			{"text":"# Demo instructions\n\nWritten by the configuration workshop in demo mode. New conversations in this workspace start here.\n"}
		""".trimIndent()

		val PROMPT_PROPOSAL_ARGUMENTS = """
			{"title":"Demo prompt","text":"You are a concise assistant. Prefer short answers, ask one clarifying question when the request is ambiguous, and reply in the user's language."}
		""".trimIndent()

		const val CONFIG_PREAMBLE =
			"Demo mode. The configuration workshop prepared drafts; nothing is " +
				"written until you open the editors and save there."

		/**
		 * The Moments loop for an assistant that offers `post_moments`.
		 *
		 * The tool belongs to the app module, so the names are duplicated here
		 * like the role-play markers: they are the contract between the demo
		 * script and the tool, not text a card or user can fabricate.
		 */
		const val POST_MOMENTS_TOOL = "post_moments"
		const val MOMENTS_MARKER = "moments"
		const val MOMENTS_MARKER_ZH = "朋友圈"

		/**
		 * A demo post set: text and a link card, no generated photo.
		 *
		 * The demo cannot generate an image, and a photo post naming a file that
		 * does not exist would be refused by the tool -- the demo must only emit
		 * calls the app would accept. The photo grid is exercised by the app's
		 * own tests and by a real image-tool turn.
		 */
		val MOMENTS_FILE = """
			{"version":1,"posts":[
			  {"type":"text","author":"雨夜电台","time":"23:40","pinned":true,"location":"旧城区","mood":"失眠","device":"调音台","text":"凌晨的电台只剩电流声。#停播频道# 导播间的人说，今晚又亮了一次。","likes":128,"reposts":12,"views":2084,"comments":[{"author":"白露","text":"这个点还醒着的人，算我一个。"},{"author":"旧档案","text":"灯留着，人总会回来。"}]},
			  {"type":"link","author":"雨夜电台","time":"23:52","title":"停播频道的收听记录","source":"旧电台档案","summary":"1998 年到 2003 年，凌晨两点到三点，只有电流声和一首没放完的歌。","likes":12,"reposts":3,"comments":[{"author":"白露","text":"我看过那盘带子，最后半首没录完。"}]},
			  {"type":"quote","author":"雨夜电台","time":"23:58","text":"把这句话留在今晚。","likes":64,"reposts":9,"quoted":{"author":"旧档案","text":"灯留着，人总会回来。","ref":"moments/demo.json#0"}},
			  {"type":"poll","author":"雨夜电台","time":"00:03","poll":{"question":"如果频道今晚重播，你会听哪一段？","options":[{"label":"凌晨两点的电流声","percent":52},{"label":"没放完的那首歌","percent":31},{"label":"什么都不听，只留灯","percent":17}],"votes":1284},"likes":31}
			]}
		""".trimIndent()

		val MOMENTS_WRITE_ARGUMENTS: String = buildString {
			append("""{"path":"moments/demo.json","content":""")
			append(kotlinx.serialization.json.JsonPrimitive(MOMENTS_FILE))
			append('}')
		}

		const val MOMENTS_PUBLISH_ARGUMENTS = """{"path":"moments/demo.json"}"""

		const val MOMENTS_PREAMBLE =
			"Demo mode. The script wrote a Moments file and published it; the posts " +
				"are on the separate 朋友圈 page, not in this reply. Open the card below."

		/**
		 * The closing answer, written in Markdown on purpose.
		 *
		 * ## Why the demo reply is not plain prose
		 *
		 * The Markdown renderer is the most intricate thing on the reply path:
		 * it parses incrementally while text arrives, then hands over to a
		 * whole-document parse when the turn ends -- and a half-written
		 * construct, an unclosed fence or a table row without its header, is
		 * the normal state of a reply in progress rather than an error.
		 *
		 * A plain sentence exercises none of that. This one carries the
		 * constructs that are genuinely awkward mid-stream: a fenced block that
		 * opens long before it closes, a bold span arriving in pieces, and a
		 * list whose markers precede their text. All of it offline, no key.
		 */
		val AFTER_TOOLS = """
			That is the whole demo, and this reply is the part worth watching: it
			is **Markdown, parsed while it arrives** rather than after it finishes.

			- The file tools ran for real, so the conversation's folder holds
			  whatever they did.
			- A refusal leaves the file alone, which is the point of asking.
			- Nothing above left this device.

			```kotlin
			// A fenced block is open, and therefore not yet parseable, for as
			// long as the tokens keep arriving.
			val fence = "closed only at the very end"
			```

			Add a DeepSeek key in settings to talk to a real model.
		""".trimIndent()

		val WRITE_ARGUMENTS = """{"path":"$DEMO_PATH","content":"A file the demo made."}"""

		val DELETE_ARGUMENTS = """{"path":"$DEMO_PATH"}"""
	}
}
