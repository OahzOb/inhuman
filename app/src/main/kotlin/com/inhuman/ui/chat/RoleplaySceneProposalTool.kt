package com.inhuman.ui.chat

import com.inhuman.core.ai.Tool
import com.inhuman.core.ai.ToolResult
import com.inhuman.core.data.db.AgentEntity
import com.inhuman.core.engine.roleplay.RoleplayStoryFiles
import com.inhuman.core.engine.roleplay.RoleplayStoryLoader
import com.inhuman.core.engine.roleplay.StoryOutcome
import com.inhuman.core.files.SessionWorkspace
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject

/**
 * Prepare a role-play scene proposal for the user to start.
 *
 * ## What this tool does not do
 *
 * It creates nothing. A call validates a character card (or an existing
 * assistant's card) and an optional scene, then returns the [SceneProposal] as
 * JSON; the chat renders that as a card, and the user starts the scene by
 * tapping **Create**. This is deliberate (`docs/proposals/rp-agent-studio.md`
 * §3.3): the user was going to tap once either way, and a proposal that is
 * never accepted leaves no conversation, no workspace and no row behind.
 * Creating silently in the tool would also mean an app state change nobody
 * confirmed, plus a rollback story for a turn that was only asked a question.
 *
 * ## Why it is a host-appended helper, not a catalogue entry
 *
 * It has no capability: it reads the assistant rows the host hands it, writes
 * nothing, reaches no network and executes nothing. It is attached by
 * `ChatViewModel.buildTools` only in a workshop conversation, the same way
 * `recall` and `rp_format` are, so it never appears in the assistant editor,
 * the conversation tool sheet, the approval table or the capability gap report.
 *
 * ## Why assistant names resolve here and not in the model
 *
 * `character` is a name, not a card the model retyped: copying an existing
 * card through the model's output would be a lossy re-encode of the very card
 * the user saved. The lookup is an exact trimmed match, and an ambiguous name
 * is an error rather than a guess -- picking one of two assistants named "Aria"
 * would silently start a story with the wrong character. A name that does not
 * exist is never answered with the list of names that do: that would turn the
 * resolver into a directory of the user's assistants, which the model had no
 * other way to read.
 */
internal class RoleplaySceneProposalTool(
	/**
	 * The conversation's workspace, or null when the fence check failed.
	 *
	 * Only [STORY_PATH] needs it: a story folder is read through
	 * `SessionWorkspace.resolve` and [RoleplayStoryLoader], the same gate and
	 * the same validator `rp_validate` uses. With no workspace the tool still
	 * prepares an inline `card`; the folder source is refused by name rather
	 * than silently ignored.
	 */
	private val workspace: SessionWorkspace?,
	/**
	 * Whether [STORY_PATH] is offered at all.
	 *
	 * The folder source reads a workspace file and returns its card text, so it
	 * is a read path: it exists only where the conversation already has
	 * `read_file` or `list_files`, exactly like `rp_validate` (A31). Absent
	 * rather than refused -- a parameter that always errors would advertise a
	 * capability the user did not grant.
	 */
	private val storyPathAllowed: Boolean,
	private val loadAgents: suspend () -> List<AgentEntity>,
) : Tool {

	override val name: String = NAME

	override val description: String = BASE_DESCRIPTION + if (storyPathAllowed) {
		" A story that already exists as files can be the source too: pass `$STORY_PATH`, " +
			"the workspace folder holding card.json and an optional scene.json. It is the " +
			"cheapest source and the one to prefer once the material is on disk -- a few " +
			"dozen bytes instead of kilobytes of JSON, so it cannot be cut short -- and " +
			"`scene` cannot be combined with it, because the folder carries its own."
	} else {
		""
	}

	override val parameters: Map<String, Any?> = mapOf(
		"type" to "object",
		"properties" to buildMap<String, Any?> {
			put(
				"character",
				mapOf(
					"type" to "string",
					"description" to "Name of an existing assistant whose character card " +
						"to use. One of the character sources; pass exactly one.",
				),
			)
			put(
				"card",
				mapOf(
					"type" to "object",
					"description" to "A character card written now, with the same fields " +
						"as rp_format. One of the character sources; pass exactly one.",
					"properties" to RoleplayToolSchema.cardProperties(),
				),
			)
			if (storyPathAllowed) {
				put(
					STORY_PATH,
					mapOf(
						"type" to "string",
						"description" to "Workspace-relative folder of a story (`rp/<story>`) " +
							"whose card.json and optional scene.json are the material. One of " +
							"the character sources; pass exactly one. Use it whenever the card " +
							"already exists as a file: the call stays a few dozen bytes instead " +
							"of re-sending kilobytes of JSON.",
					),
				)
			}
			put(
				"scene",
				mapOf(
					"type" to "object",
					"description" to "Optional scene fields for this story. The same shape " +
						"as the scene part of rp_format. Not used with `$STORY_PATH`.",
					"properties" to RoleplayToolSchema.sceneProperties(),
				),
			)
			put(
				"title",
				mapOf(
					"type" to "string",
					"description" to "Optional scene title. Defaults to the character name.",
				),
			)
		},
		"required" to emptyList<String>(),
		"additionalProperties" to false,
	)

	/** Reads and validates; replaying it changes nothing. */
	override val mutates: Boolean = false

	override suspend fun execute(arguments: JsonObject): ToolResult = try {
		prepare(arguments)
	} catch (e: CancellationException) {
		throw e
	} catch (e: IllegalArgumentException) {
		// Wrong JSON types and out-of-shape arguments are ordinary model
		// mistakes; the tool contract is that they come back as text the model
		// can read, not as an exception that ends the turn.
		ToolResult.error("$NAME: ${e.message ?: "invalid arguments"}")
	}

	private suspend fun prepare(arguments: JsonObject): ToolResult {
		val character = arguments.stringArgument("character")
		val card = arguments.objectArgument("card")
		val scene = arguments.objectArgument("scene")
		val storyPath = arguments.stringArgument(STORY_PATH)?.trim()?.takeIf { it.isNotEmpty() }
		val title = arguments.stringArgument("title")?.trim()?.takeIf { it.isNotEmpty() }

		// The one-of rule, written here because this tool has three sources and
		// `proposalFromArguments` knows two of them. A call that names two would
		// otherwise be "solved" by whichever branch ran first, and the model
		// would learn the wrong rule.
		val named = listOfNotNull(
			"`character`".takeIf { character != null },
			"`card`".takeIf { card != null },
			"`$STORY_PATH`".takeIf { storyPath != null },
		)
		if (named.size != 1) {
			return ToolResult.error(
				"$NAME: pass exactly one of $availableSources; nothing was prepared.",
			)
		}
		if (storyPath != null) {
			if (!storyPathAllowed) {
				// The schema does not offer it here, so this is a call that
				// ignored the schema: name the reason rather than reading a file
				// the conversation has no grant for.
				return ToolResult.error(
					"$NAME: `$STORY_PATH` is not available in this conversation, which has " +
						"no file-reading tool. Pass `card` or `character` instead. " +
						"Nothing was prepared.",
				)
			}
			if (scene != null) {
				return ToolResult.error(
					"$NAME: `$STORY_PATH` already carries the folder's ${RoleplayStoryFiles.SCENE}, " +
						"so `scene` cannot be combined with it; edit the file instead. " +
						"Nothing was prepared.",
				)
			}
			return prepareFromStory(storyPath, title)
		}

		// The one-of rule, the exact-name resolution and "never a directory of
		// names" are shared with `rp_rehearse`, which accepts the same material.
		return when (
			val outcome = SceneProposals.proposalFromArguments(
				character = character,
				card = card,
				scene = scene,
				title = title,
				loadAgents = loadAgents,
			)
		) {
			is ProposalResult.Rejected -> ToolResult.error("$NAME: ${outcome.message}")
			is ProposalResult.Ok -> prepared(outcome.proposal)
		}
	}

	/**
	 * The third source: a story folder the workspace already holds.
	 *
	 * The reading, the path gate, the size ceiling and the validation are
	 * [RoleplayStoryLoader]'s, the same code the scene picker and `rp_validate`
	 * use -- so a folder the assistant built and checked is accepted here for
	 * the same reason, and refused with the same printed findings.
	 */
	private fun prepareFromStory(folder: String, title: String?): ToolResult {
		val workspace = workspace ?: return ToolResult.error(
			"$NAME: this conversation has no workspace, so `$STORY_PATH` cannot be read. " +
				"Pass `card` with the card itself instead.",
		)
		val story = when (val outcome = RoleplayStoryLoader.load(workspace, folder)) {
			is StoryOutcome.Ok -> outcome.story
			is StoryOutcome.Failed -> return ToolResult.error("$NAME: ${outcome.reason}")
			is StoryOutcome.Invalid -> return ToolResult.error(
				"$NAME: " + blockingProblems("`$folder`", outcome.issues) +
					"\nnothing was prepared.",
			)
		}
		return when (val outcome = SceneProposals.fromStory(story, title)) {
			is ProposalResult.Rejected -> ToolResult.error("$NAME: ${outcome.message}")
			is ProposalResult.Ok -> prepared(outcome.proposal)
		}
	}

	private fun prepared(proposal: SceneProposal): ToolResult = ToolResult.ok(
		content = proposal.toJson(),
		// The transcript keeps one small line: the JSON is already in the tool
		// result, and a model re-reading a whole card on every later turn is
		// exactly the cost persistedContent exists to avoid. The wording is the
		// reminder that nothing exists yet.
		persistedContent = "Scene proposal ready for ${proposal.characterName}; " +
			"waiting for the user to tap Create — do not say it was created.",
	)

	/** The sources this instance offers, for the one-of refusal. */
	private val availableSources: String
		get() = if (storyPathAllowed) {
			"`character` (an existing assistant's name), `card` (a character card object) " +
				"or `$STORY_PATH` (a story folder in the workspace)"
		} else {
			"`character` (an existing assistant's name) or `card` (a character card object)"
		}

	companion object {
		/** The name the model calls; the chat matches tool results by this name. */
		const val NAME = "rp_create_scene"

		/** The folder source. A one-word call is the whole point of it. */
		const val STORY_PATH = "storyPath"

		/**
		 * What the tool is, without the folder source.
		 *
		 * The `storyPath` sentence is appended only where the folder is
		 * offered: a description that names a source the schema omits teaches
		 * the model to call it and be refused, which is the greyed-row problem
		 * in prose (`docs/07-gotchas.md` A31).
		 */
		private const val BASE_DESCRIPTION =
			"Prepare a role-play scene the user can start. This does not create anything: " +
				"it returns a proposal that the chat shows as a card, and the user starts the " +
				"scene by tapping Create there. Never say or imply that the scene was created, " +
				"and make at most one proposal per request. Pass exactly one character " +
				"source: `character`, the name of an existing assistant whose card and prompt " +
				"should be used, or `card`, a character card you write now with the same " +
				"fields as rp_format. Use `character` when the user wants a character that " +
				"already exists; write `card` only when they asked for a new one. Optionally " +
				"add `scene` and a `title` (the title defaults to the character name). Inside " +
				"`scene`, an optional `stage` object chooses the scene page's appearance " +
				"(mood, ornament, accent, typeface, kicker) -- it is display-only, gets a " +
				"small preview on the proposal card, and is validated strictly; omit it for " +
				"the neutral page. The card and scene are checked against the app's role-play " +
				"limits; a rejection names the field to fix."
	}
}
