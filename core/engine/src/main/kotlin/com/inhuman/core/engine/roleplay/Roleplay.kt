package com.inhuman.core.engine.roleplay

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * One role-play character, stored as JSON on an assistant or in a story folder.
 *
 * The card is **content, not capability**: every field is text that ends up in
 * the system message. Nothing here can add a tool, change an approval, grant
 * SSH or widen the workspace fence, and the renderer says so in the prompt. A
 * card imported from someone else is third-party text with the same trust
 * level as a pasted system prompt -- it can describe a character, not grant
 * anything.
 *
 * A card on an assistant is the character that assistant plays, and its name is
 * the assistant's; a card in a workspace file (`rp/<story>/card.json`) is not
 * owned by an assistant, so it can carry its own [name]. Both are read by the
 * same codec, and a scene freezes whichever it used into
 * [RoleplaySnapshot.card].
 *
 * The greeting is part of the card rather than the conversation because it is
 * reusable: every scene started with this character opens with the same line.
 * The copy that a scene opens with is a message row, not a pointer -- editing
 * the card later must not rewrite what the character already said.
 *
 * All coordinates are optional: a card with only a description is legal, and
 * so is one with only a greeting.
 */
@Serializable
data class RoleplayCard(
	/**
	 * The character's display name.
	 *
	 * Empty for a card stored on an assistant: the assistant's name is the
	 * character's name there, and a second field would let the two disagree.
	 * A card **file** is not owned by an assistant, so it can name itself; a
	 * scene started from a folder uses this name (falling back to the chosen
	 * assistant's name, and then the folder name) for its title and for
	 * `{{char}}`.
	 */
	val name: String = "",
	/** Identity, appearance, background. */
	val description: String = "",
	/** Character, motivation, manner of speaking. */
	val personality: String = "",
	/** The character's default situation; a scene may replace it. */
	val scenario: String = "",
	/** First assistant line when a scene starts. */
	val greeting: String = "",
	/**
	 * Example dialogue. The only reliable way to pin a speaking style; kept
	 * verbatim and labelled as a voice reference, not as instructions.
	 */
	val exampleDialogue: String = "",
	/** What the character must not do, and what the player must not be made to do. */
	val boundaries: String = "",
	/** The user's own note on how to play this character. */
	val authorNote: String = "",
	/**
	 * Optional portrait: a workspace-relative image path.
	 *
	 * Display data, never prompt content -- [RoleplayPrompt] does not render it,
	 * so it cannot change a request or a cache prefix. The card editor copies
	 * the user's picture into the workshop and stores the relative path, which
	 * is why a scene can still draw it after the editing dialog is gone. See
	 * [RoleplayCardImages] for the path rules and [RoleplayLimits.MAX_GALLERY]
	 * for the gallery.
	 */
	val avatar: String = "",
	/**
	 * Optional gallery: workspace-relative image paths, in display order.
	 *
	 * Same rules as [avatar]. A scene's page shows the portrait, and the
	 * portrait plus the gallery open as a full-screen viewer; both are reading
	 * moves, not interaction. Empty means no gallery.
	 */
	val gallery: List<String> = emptyList(),
	/** Sampling for this character; null means the provider/conversation default. */
	val temperature: Double? = null,
	val topP: Double? = null,
	val maxTokens: Int? = null,
) {
	/** True when nothing at all is set, i.e. the card is not worth storing. */
	val isBlank: Boolean
		get() = name.isBlank() && description.isBlank() && personality.isBlank() &&
			scenario.isBlank() && greeting.isBlank() && exampleDialogue.isBlank() &&
			boundaries.isBlank() && authorNote.isBlank() && avatar.isBlank() &&
			gallery.isEmpty() && temperature == null && topP == null && maxTokens == null
}

/**
 * One member of a scene's group chat.
 *
 * A cast member is **text, like the card**: a name and a short persona that the
 * projection gives the model so it can write that character's lines. It adds no
 * tool, approval or network path, and the app never lets a member's text change
 * the request's shape beyond the system block it is rendered into.
 *
 * The [name] is both the label on the page and the recogniser: a reply line
 * beginning `名字：` is that member speaking. Names are therefore unique within
 * a cast, and the renderer treats a line with an unknown name as narration
 * rather than inventing a character.
 *
 * Avatars are not stored here yet. The page draws an initial in a colour
 * derived from the name, so a cast is usable the moment it is typed; a user
 * image can be added as an optional field later without changing this shape.
 */
@Serializable
data class RoleplayCastMember(
	/** The name a reply line must start with, and the label on the page. */
	val name: String = "",
	/**
	 * Who they are and how they talk, in the author's words.
	 *
	 * This is the only persona a group scene gives the model besides the
	 * conversation's own card, so it is where a member's voice comes from.
	 */
	val persona: String = "",
) {
	val isBlank: Boolean get() = name.isBlank() && persona.isBlank()
}

/**
 * One scene, stored as JSON on the conversation.
 *
 * A scene is additional setting for one story: the world, the premise, who the
 * user is playing, and how the narration should read. It belongs to the
 * conversation, not the character, because the same character can be dropped
 * into several unrelated stories.
 */
@Serializable
data class RoleplayScene(
	val world: String = "",
	val premise: String = "",
	/** Who the user plays, in their own words. */
	val userPersona: String = "",
	/** Narration person, length, style. */
	val format: String = "",
	/** The user's notes for this story. */
	val notes: String = "",
	/**
	 * The group-chat roster, in display order.
	 *
	 * Empty or one member is an ordinary single-character scene. Two or more
	 * members turn the scene into a group chat: [RoleplayPrompt] lists them and
	 * the page draws one bubble per speaker. Content, not capability -- every
	 * member is text in the system block.
	 */
	val cast: List<RoleplayCastMember> = emptyList(),
	/**
	 * How this scene's page looks, or null for the app's neutral transcript.
	 *
	 * Display configuration, not prompt content: [RoleplayPrompt.renderScene]
	 * never renders it, so changing it cannot change a request or a cache
	 * prefix, and it adds no capability. See [RoleplayStage].
	 */
	val stage: SceneStage? = null,
	/**
	 * The page's front matter: place, time, epigraph and attribution.
	 *
	 * Display configuration like [stage]: [RoleplayPrompt.renderScene] never
	 * renders it, so a page opening cannot change a request or a cache prefix,
	 * and it adds no capability. Null means no front matter. See [SceneFront].
	 */
	val front: SceneFront? = null,
	/**
	 * The typed status document: scene fields, people and HUD pins.
	 *
	 * Also display/context data, not story text: the narrator request receives
	 * only a compact wire-only note, never the stored document. Null means no
	 * status page is configured. See [SceneState].
	 */
	val state: SceneState? = null,
	/**
	 * The opening questionnaire, asked once before the first turn.
	 *
	 * Authored by the user or the workshop agent and rendered by the app; its
	 * answers are applied to [userPersona] and/or [state] and the opening is
	 * cleared. Display/context data, never rendered by [RoleplayPrompt]. See
	 * [SceneOpening].
	 */
	val opening: SceneOpening? = null,
) {
	/**
	 * True when any story text is set.
	 *
	 * The stage is appearance and the state is status data, not setting: a scene
	 * with either and no text is still "no scene block" for the prompt, which is
	 * why the renderer asks this rather than [isBlank].
	 */
	val hasSetting: Boolean
		get() = world.isNotBlank() || premise.isNotBlank() || userPersona.isNotBlank() ||
			format.isNotBlank() || notes.isNotBlank()

	/** True when nothing at all is set, i.e. the scene is not worth storing. */
	val isBlank: Boolean
		get() = !hasSetting && stage == null && front == null && state == null &&
			opening == null && cast.all { it.isBlank }
}

/**
 * The frozen role-play persona of one conversation.
 *
 * ## Why a snapshot rather than the live assistant row
 *
 * A card and an assistant's system prompt are configuration, and the app's
 * normal behaviour is that editing an assistant changes what its conversations
 * send next: the prompt is read live, like tools are not. That is right for a
 * general assistant and wrong for a story: changing a character's card in
 * scene 3 should not silently rewrite scenes 1 and 2, whose transcripts quote
 * the character the old way. A scene therefore takes a copy of the static
 * persona when it is created, and the request projection reads the copy.
 *
 * The explicit **reload** action replaces the copy when the user does want a
 * scene to pick up an edited assistant -- the same one-way door as
 * `AGENTS.md`'s pinned block, and for the same cache reason.
 *
 * [card] is the card as JSON text so an unknown field written by a newer
 * release survives the copy; the projection decodes it through the normal
 * codec. An empty [card] is a scene whose assistant had no character card
 * (possible only for a conversation upgraded from before snapshots existed).
 */
@Serializable
data class RoleplaySnapshot(
	/** The assistant's system prompt at the moment the scene was created. */
	val systemPrompt: String = "",
	/**
	 * The display name chosen at creation: the card's own `name`, else the
	 * assistant's name, else (for a folder-sourced scene) the folder name.
	 */
	val characterName: String = "",
	/** The character card JSON, verbatim; empty when the assistant had no card. */
	val card: String = "",
	/** Bumped only if the snapshot's meaning ever changes. */
	val version: Int = 1,
)

/**
 * The cast list's canonical form and the one question the page asks of it.
 *
 * Normalisation trims, drops nameless members and keeps the first of two equal
 * names: a nameless member cannot be addressed by a reply line, and a duplicate
 * would make the avatar ambiguous. It never truncates a persona -- the limits
 * report over-long text instead.
 */
object RoleplayCast {

	fun normalize(cast: List<RoleplayCastMember>): List<RoleplayCastMember> =
		cast.map { RoleplayCastMember(name = it.name.trim(), persona = it.persona.trim()) }
			.filter { it.name.isNotEmpty() }
			.distinctBy { it.name.lowercase() }

	/**
	 * The full roster: the scene's own character first, then the authored cast.
	 *
	 * The conversation's character is always in the room -- its card is already
	 * in the system message -- so a scene does not have to list it twice. The
	 * roster is what the page attributes a line to and what the group block
	 * names; a scene with one authored member and a character is therefore a
	 * two-person group.
	 */
	fun roster(cast: List<RoleplayCastMember>, characterName: String): List<RoleplayCastMember> {
		val normalized = normalize(cast)
		val name = characterName.trim()
		if (name.isEmpty() || normalized.any { it.name.equals(name, ignoreCase = true) }) {
			return normalized
		}
		return listOf(RoleplayCastMember(name = name)) + normalized
	}

	/** Two or more members is a group chat; one is an ordinary scene. */
	fun isGroup(cast: List<RoleplayCastMember>, characterName: String = ""): Boolean =
		roster(cast, characterName).size >= 2
}

/**
 * The stored representation of a card and a scene.
 *
 * An empty or malformed value decodes to null, and null means "not a role-play
 * character/scene": the feature turns off rather than the conversation failing
 * to open. That direction matters for an upgrade -- a database row written by a
 * newer release, or a hand-edited value, must not make an assistant unusable.
 * The editor and the importer validate before writing, so a stored value it
 * cannot read is already a bug rather than a normal state.
 *
 * Unknown keys are ignored so a card can carry fields this release does not
 * know yet without losing the ones it does.
 */
object RoleplayCodec {

	private val json = Json {
		ignoreUnknownKeys = true
		encodeDefaults = false
		explicitNulls = false
	}

	fun decodeCard(raw: String?): RoleplayCard? {
		val text = raw?.trim().orEmpty()
		if (text.isEmpty()) return null
		val card = runCatching { json.decodeFromString(RoleplayCard.serializer(), text) }
			.getOrNull() ?: return null
		return RoleplayCardImages.normalize(card).takeUnless { it.isBlank }
	}

	/** Encodes a card, or `""` when there is nothing to store (turns the feature off). */
	fun encodeCard(card: RoleplayCard): String {
		val canonical = RoleplayCardImages.normalize(card)
		return if (canonical.isBlank) "" else json.encodeToString(RoleplayCard.serializer(), canonical)
	}

	fun decodeScene(raw: String?): RoleplayScene? {
		val text = raw?.trim().orEmpty()
		if (text.isEmpty()) return null
		val scene = runCatching { json.decodeFromString(RoleplayScene.serializer(), text) }
			.getOrNull() ?: return null
		// A stored stage is read leniently: an unknown value from a newer release
		// falls back to the default rather than making the scene unreadable. The
		// authoring path validates strictly before writing (RoleplayStage.validate).
		return scene.copy(
			stage = RoleplayStage.normalize(scene.stage),
			front = RoleplayFront.normalize(scene.front),
			state = RoleplayState.normalize(scene.state),
			opening = RoleplayOpening.normalize(scene.opening),
			cast = RoleplayCast.normalize(scene.cast),
		).takeUnless { it.isBlank }
	}

	fun encodeScene(scene: RoleplayScene): String {
		val canonical = scene.copy(
			stage = RoleplayStage.normalize(scene.stage),
			front = RoleplayFront.normalize(scene.front),
			state = RoleplayState.normalize(scene.state),
			opening = RoleplayOpening.normalize(scene.opening),
			cast = RoleplayCast.normalize(scene.cast),
		)
		return if (canonical.isBlank) "" else json.encodeToString(RoleplayScene.serializer(), canonical)
	}

	/**
	 * The status document alone, for per-message snapshots.
	 *
	 * Empty for "no state"; a snapshot is decoded leniently by [decodeState] for
	 * the same reason a stored scene is: an unknown kind from a newer release
	 * must not make a rewind fail.
	 */
	fun encodeState(state: SceneState?): String {
		val canonical = RoleplayState.normalize(state) ?: return ""
		return json.encodeToString(SceneState.serializer(), canonical)
	}

	fun decodeState(raw: String?): SceneState? {
		val text = raw?.trim().orEmpty()
		if (text.isEmpty()) return null
		val state = runCatching { json.decodeFromString(SceneState.serializer(), text) }
			.getOrNull() ?: return null
		return RoleplayState.normalize(state)
	}

	/**
	 * Decode a stored persona snapshot.
	 *
	 * Null means "not pinned yet" -- the projection falls back to the live
	 * assistant row, which is what a scene created before snapshots existed
	 * needs, and what lets the first turn after an upgrade pin.
	 */
	fun decodeSnapshot(raw: String?): RoleplaySnapshot? {
		val text = raw?.trim().orEmpty()
		if (text.isEmpty()) return null
		return runCatching { json.decodeFromString(RoleplaySnapshot.serializer(), text) }
			.getOrNull()
	}

	fun encodeSnapshot(snapshot: RoleplaySnapshot): String =
		json.encodeToString(RoleplaySnapshot.serializer(), snapshot)
}

/** A card or scene field, so the UI can name the one that is too long. */
enum class RoleplayField {
	Name,
	Description,
	Personality,
	Scenario,
	Greeting,
	ExampleDialogue,
	Boundaries,
	AuthorNote,
	World,
	Premise,
	UserPersona,
	Format,
	Notes,
	CardTotal,
	SceneTotal,
	/** A cast member's name, or the cast list as a whole. */
	Cast,
}

/**
 * A length limit that was exceeded.
 *
 * `actual` and `max` are characters, not bytes: the editor's counter and the
 * text field both count characters, and a byte count would tell the user a
 * string is too long when the field is not. The app shows the message; this
 * module stays free of Android string resources.
 */
data class RoleplayLimitError(
	val field: RoleplayField,
	val actual: Int,
	val max: Int,
)

/**
 * Size limits for a card and a scene.
 *
 * They exist because a card is prepended to **every** request in the scene and
 * fills the same window as the conversation. A 60 KiB card would push the
 * recent turns out of the projection no matter how well the brief is
 * maintained, and the failure would look like "the character forgot the last
 * few messages". The limits are enforced when the card/scene is saved or
 * imported; the renderer never silently truncates, because a card that lost
 * half its description would change the character without saying so.
 *
 * The per-field limits sum to [MAX_CARD_CHARS], so passing them all is the same
 * as passing the total. The total is checked anyway: it is the one number a
 * future field must continue to respect.
 */
object RoleplayLimits {

	const val MAX_CARD_CHARS = 16 * 1024
	/**
	 * The scene limit is below the sum of its field limits on purpose: the total
	 * is the real ceiling, so a scene cannot reach "every field nearly full"
	 * and fill the window. The card's per-field limits happen to sum to its
	 * total today; the total is still checked there for the next field that is
	 * added.
	 */
	const val MAX_SCENE_CHARS = 10 * 1024

	const val DESCRIPTION_MAX = 4 * 1024
	const val NAME_MAX = 120
	const val PERSONALITY_MAX = 2 * 1024
	const val SCENARIO_MAX = 1 * 1024
	const val GREETING_MAX = 2 * 1024
	const val EXAMPLE_DIALOGUE_MAX = 4 * 1024
	const val BOUNDARIES_MAX = 1 * 1024
	const val AUTHOR_NOTE_MAX = 2 * 1024

	const val WORLD_MAX = 4 * 1024
	const val PREMISE_MAX = 2 * 1024
	const val USER_PERSONA_MAX = 2 * 1024
	const val FORMAT_MAX = 1 * 1024
	const val NOTES_MAX = 2 * 1024

	/** A group chat with more members is a crowd the page cannot show at once. */
	const val MAX_CAST = 8

	/** A member's name is a page label and a reply prefix, not a paragraph. */
	const val CAST_NAME_MAX = 24

	/** One persona is a voice, not a biography; the card fields carry those. */
	const val CAST_PERSONA_MAX = 512

	/** All personas together, so a cast cannot crowd the scene out of the window. */
	const val MAX_CAST_CHARS = 4 * 1024

	/**
	 * How many gallery images a card may carry.
	 *
	 * A gallery is looked at, not scrolled forever; the page shows the portrait
	 * and opens the portrait plus these images in one viewer. Nine is the same
	 * grid a post uses, so the two reading surfaces feel the same.
	 */
	const val MAX_GALLERY = 9

	/**
	 * A workspace-relative image path is a name, not a paragraph.
	 *
	 * The ceiling exists to keep a malformed card from carrying a kilobyte of
	 * "path"; the workspace's own name rules are the real fence.
	 */
	const val IMAGE_PATH_MAX = 240

	/** Sampling ranges the editor offers and the importer clamps to. */
	const val TEMPERATURE_MAX = 2.0
	const val TOP_P_MAX = 1.0
	const val MAX_TOKENS_MIN = 256
	const val MAX_TOKENS_MAX = 16_384

	fun cardChars(card: RoleplayCard): Int =
		card.name.length + card.description.length + card.personality.length +
			card.scenario.length + card.greeting.length + card.exampleDialogue.length +
			card.boundaries.length + card.authorNote.length

	fun sceneChars(scene: RoleplayScene): Int =
		scene.world.length + scene.premise.length + scene.userPersona.length +
			scene.format.length + scene.notes.length + castChars(scene.cast)

	/** The cast's text, so the scene total covers it like every other field. */
	fun castChars(cast: List<RoleplayCastMember>): Int =
		cast.sumOf { it.name.length + it.persona.length }

	/** Every limit the card breaks, in field order, total last. */
	fun cardErrors(card: RoleplayCard): List<RoleplayLimitError> {
		val errors = mutableListOf<RoleplayLimitError>()
		check(errors, RoleplayField.Name, card.name, NAME_MAX)
		check(errors, RoleplayField.Description, card.description, DESCRIPTION_MAX)
		check(errors, RoleplayField.Personality, card.personality, PERSONALITY_MAX)
		check(errors, RoleplayField.Scenario, card.scenario, SCENARIO_MAX)
		check(errors, RoleplayField.Greeting, card.greeting, GREETING_MAX)
		check(errors, RoleplayField.ExampleDialogue, card.exampleDialogue, EXAMPLE_DIALOGUE_MAX)
		check(errors, RoleplayField.Boundaries, card.boundaries, BOUNDARIES_MAX)
		check(errors, RoleplayField.AuthorNote, card.authorNote, AUTHOR_NOTE_MAX)
		check(errors, RoleplayField.CardTotal, cardChars(card), MAX_CARD_CHARS)
		return errors
	}

	/** Every limit the scene breaks, in field order, total last. */
	fun sceneErrors(scene: RoleplayScene): List<RoleplayLimitError> {
		val errors = mutableListOf<RoleplayLimitError>()
		check(errors, RoleplayField.World, scene.world, WORLD_MAX)
		check(errors, RoleplayField.Premise, scene.premise, PREMISE_MAX)
		check(errors, RoleplayField.UserPersona, scene.userPersona, USER_PERSONA_MAX)
		check(errors, RoleplayField.Format, scene.format, FORMAT_MAX)
		check(errors, RoleplayField.Notes, scene.notes, NOTES_MAX)
		val cast = scene.cast.filter { !it.isBlank }
		if (cast.size > MAX_CAST) {
			errors += RoleplayLimitError(RoleplayField.Cast, cast.size, MAX_CAST)
		}
		cast.forEach { member ->
			check(errors, RoleplayField.Cast, member.name, CAST_NAME_MAX)
			check(errors, RoleplayField.Cast, member.persona, CAST_PERSONA_MAX)
		}
		check(errors, RoleplayField.Cast, castChars(cast), MAX_CAST_CHARS)
		check(errors, RoleplayField.SceneTotal, sceneChars(scene), MAX_SCENE_CHARS)
		return errors
	}

	private fun check(
		errors: MutableList<RoleplayLimitError>,
		field: RoleplayField,
		value: String,
		max: Int,
	) {
		if (value.length > max) errors += RoleplayLimitError(field, value.length, max)
	}

	private fun check(
		errors: MutableList<RoleplayLimitError>,
		field: RoleplayField,
		value: Int,
		max: Int,
	) {
		if (value > max) errors += RoleplayLimitError(field, value, max)
	}
}
