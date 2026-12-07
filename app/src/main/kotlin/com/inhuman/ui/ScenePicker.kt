package com.inhuman.ui

import com.inhuman.core.data.db.AgentEntity
import com.inhuman.core.engine.roleplay.BuiltinStory
import com.inhuman.core.engine.roleplay.RoleplayCard
import com.inhuman.core.engine.roleplay.RoleplayLimitError
import com.inhuman.core.engine.roleplay.RoleplayLimits
import com.inhuman.core.engine.roleplay.RoleplayScene
import com.inhuman.core.engine.roleplay.RoleplayStory
import com.inhuman.core.engine.roleplay.RoleplayValidator
import com.inhuman.core.engine.roleplay.SceneStage
import com.inhuman.core.engine.roleplay.StoryEntry

/**
 * One entry on the new-scene card wall.
 *
 * Both sources are the same thing to the person picking: a character they can
 * start a story with. The source is a badge on the card and a difference in
 * where the text came from, not a mode they have to choose first.
 */
sealed interface SceneCard {
	/** Stable key for the wall; survives the picker's own state updates. */
	val key: String

	/** The name shown large on the card. May be blank for an unnamed assistant. */
	val name: String

	/** The one- or two-line reminder of who this is. */
	val description: String

	/** The page style the card previews, when its source defines one. */
	val stage: SceneStage? get() = null

	/** True for a folder that cannot start a scene until it is fixed. */
	val problem: Boolean get() = false

	/**
	 * A shipped, read-only example story.
	 *
	 * It is not a file: starting it freezes a copy into the conversation and
	 * copying it into the workshop is the only write. The list is offered
	 * before any user material exists, which is what makes the first launch
	 * reachable without authoring anything first.
	 */
	data class Builtin(val builtin: BuiltinStory) : SceneCard {
		override val key: String get() = "builtin:${builtin.slug}"
		override val name: String
			get() = builtin.card.name.trim().ifBlank { builtin.title }
		override val description: String
			get() = builtin.card.description.trim()
				.ifBlank { builtin.card.personality.trim() }
				.ifBlank { builtin.card.scenario.trim() }
		override val stage: SceneStage? get() = builtin.scene?.stage

		/** What the example demonstrates, in one line. */
		val lesson: String get() = builtin.lesson
	}

	/** A character card stored on an assistant. */
	data class Assistant(
		val agent: AgentEntity,
		val card: RoleplayCard,
	) : SceneCard {
		override val key: String get() = "agent:${agent.id}"
		override val name: String get() = agent.name.trim()
		override val description: String
			get() = card.description.trim()
				.ifBlank { card.personality.trim() }
				.ifBlank { card.scenario.trim() }
	}

	/** A story folder from the workshop's `rp/` root. */
	data class Story(val story: RoleplayStory) : SceneCard {
		override val key: String get() = "story:${story.folder}"
		override val name: String
			get() = story.card.name.trim().ifBlank { story.folder.substringAfterLast('/') }
		override val description: String
			get() = story.card.description.trim()
				.ifBlank { story.card.personality.trim() }
				.ifBlank { story.card.scenario.trim() }
				.ifBlank { story.scene?.premise?.trim().orEmpty() }
		override val stage: SceneStage? get() = story.scene?.stage
	}

	/**
	 * A folder whose files cannot start a scene.
	 *
	 * Shown rather than omitted: a folder the user wrote disappearing from the
	 * wall is a mystery, and the same findings `rp_validate` prints are what the
	 * workshop needs to fix it.
	 */
	data class Broken(
		val folder: String,
		val issues: List<RoleplayValidator.Issue>,
		val reason: String?,
	) : SceneCard {
		override val key: String get() = "broken:$folder"
		override val name: String get() = folder.substringAfterLast('/')
		override val description: String
			get() = reason ?: issues.firstOrNull { !it.warning }?.render() ?: ""
		override val problem: Boolean get() = true
	}
}

/** One story found in another permanent workspace, offered for import. */
data class SceneImportCandidate(
	val workspaceId: String,
	val workspaceName: String,
	val entry: StoryEntry,
) {
	val key: String get() = "$workspaceId|${entry.folder}"
	val name: String get() = entry.name
	val folder: String get() = entry.folder
	val usable: Boolean get() = entry.usable
	val problem: String?
		get() = entry.error ?: entry.issues.firstOrNull { !it.warning }?.render()
}

/**
 * How the card list is presented.
 *
 * All three are the same list and the same selection: the wall is for scanning
 * a shelf of text at once, the stack is for looking at one character at a time
 * and swiping between them, and the shelf shows the characters as covers /
 * books derived from their own scene palettes. The last choice is kept for the
 * session, because a preference expressed twice is a preference.
 */
enum class ScenePickerLayout { Wall, Stack, Shelf }

/**
 * Which page a card stack opens on.
 *
 * [rememberedIndex] is where the user left the deck (or where the selected card
 * sits); cards can be imported while the picker is open, so the remembered page
 * is clamped to what actually exists right now. An empty list still has a page
 * index 0 -- the deck is not composed with no cards, but the arithmetic must
 * never produce a negative page if it were.
 */
fun deckStartIndex(cardCount: Int, rememberedIndex: Int): Int =
	if (cardCount <= 0) 0 else rememberedIndex.coerceIn(0, cardCount - 1)

/**
 * Everything the new-scene card wall is holding.
 *
 * A draft, not a scene: nothing is written until Start. It is one value in
 * [ConversationsUiState] so a failed create can stay on screen with the words
 * that caused it, and so the visible selection and the editable fields cannot
 * disagree.
 */
data class ScenePickerState(
	/** Assistant cards, in the assistant list's order. */
	val assistantCards: List<SceneCard.Assistant> = emptyList(),
	/** Workshop stories, usable first in folder order, then the broken ones. */
	val storyCards: List<SceneCard> = emptyList(),
	/**
	 * The shipped examples. Always present, never deletable: they are constants,
	 * not workspace files. Kept at the end of the list so the user's own
	 * material leads and the reference shelf follows.
	 */
	val builtinCards: List<SceneCard.Builtin> = emptyList(),
	/** Every assistant, for the model picker a story card needs. */
	val assistants: List<AgentEntity> = emptyList(),
	val defaultAssistantId: String? = null,
	/** The workshop: every new scene is written there. */
	val workshopId: String? = null,
	val loading: Boolean = true,
	val selectedKey: String? = null,
	/** How the same list is presented: a wall of tiles, or one card at a time. */
	val layout: ScenePickerLayout = ScenePickerLayout.Wall,
	/**
	 * The page the card stack is showing.
	 *
	 * Kept in the state rather than only in the pager so a phone that goes into a
	 * detail and comes back lands on the same card instead of the first one.
	 */
	val stackIndex: Int = 0,
	/**
	 * The five editable story fields.
	 *
	 * Reset when the selection changes. A scene is one decision made once, so
	 * keeping per-card drafts would preserve work the user cannot see they
	 * preserved -- and a second dialog opened later would show stale text.
	 */
	val world: String = "",
	val premise: String = "",
	val userPersona: String = "",
	val format: String = "",
	val notes: String = "",
	/** Which assistant supplies provider/model for a story-sourced scene. */
	val modelAssistantId: String? = null,
	val creating: Boolean = false,
	/** True while the current built-in example is being copied into the workshop. */
	val copying: Boolean = false,
	/** Why the last create attempt failed, shown where the retry is. */
	val error: String? = null,
	/** One line about the last import, shown above the wall. */
	val notice: String? = null,
	/** Null while the import sheet is closed; a (possibly empty) list while open. */
	val importCandidates: List<SceneImportCandidate>? = null,
	val importLoading: Boolean = false,
	/** The candidate key whose copy is running. */
	val importBusy: String? = null,
	val importError: String? = null,
) {
	val cards: List<SceneCard> get() = assistantCards + storyCards + builtinCards

	val selected: SceneCard? get() = cards.firstOrNull { it.key == selectedKey }

	fun selectedStory(): RoleplayStory? = (selected as? SceneCard.Story)?.story

	fun selectedBuiltin(): BuiltinStory? = (selected as? SceneCard.Builtin)?.builtin

	/**
	 * The material of the selected card, before the five text fields replace it.
	 *
	 * A story's scene is its base: the page style, typed status and opening
	 * questions are part of the material and are carried into the conversation
	 * untouched. A built-in example behaves the same way; an assistant card has
	 * no scene file, so it starts from nothing.
	 */
	private fun baseScene(): RoleplayScene? =
		(selected as? SceneCard.Story)?.story?.scene
			?: (selected as? SceneCard.Builtin)?.builtin?.scene

	/**
	 * The scene Start would write.
	 *
	 * Only the five text fields are editable on this page; everything else the
	 * source carries (page style, typed status, opening questions) is preserved.
	 */
	fun scene(): RoleplayScene {
		val base = baseScene()
		if (base == null) {
			return RoleplayScene(
				world = world.trim(),
				premise = premise.trim(),
				userPersona = userPersona.trim(),
				format = format.trim(),
				notes = notes.trim(),
			)
		}
		return base.copy(
			world = world,
			premise = premise,
			userPersona = userPersona,
			format = format,
			notes = notes,
		)
	}

	/** Every limit the edited scene breaks, in field order, total last. */
	val sceneErrors: List<RoleplayLimitError> get() = RoleplayLimits.sceneErrors(scene())

	/**
	 * The assistant a story-sourced scene copies provider/model from.
	 *
	 * Null only when the database has no assistants at all, which the seeded
	 * default makes unreachable in practice.
	 */
	val modelAssistant: AgentEntity?
		get() = assistants.firstOrNull { it.id == modelAssistantId }
			?: assistants.firstOrNull { it.id == defaultAssistantId }
			?: assistants.firstOrNull()

	/**
	 * Whether Start can be tapped.
	 *
	 * A scene is written into the workshop, so an uncreated workshop (a failed
	 * ensure) blocks Start too: there is nowhere to put the conversation.
	 */
	val canStart: Boolean
		get() = !loading &&
			!creating &&
			!copying &&
			workshopId != null &&
			when (selected) {
				is SceneCard.Assistant, is SceneCard.Story, is SceneCard.Builtin ->
					sceneErrors.isEmpty()
				else -> false
			}
}
