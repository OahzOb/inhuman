package com.inhuman.ui.chat

import com.inhuman.core.engine.roleplay.RoleplayFeatures
import com.inhuman.core.engine.roleplay.RoleplayFrontLimits
import com.inhuman.core.engine.roleplay.RoleplayLimits
import com.inhuman.core.engine.roleplay.RoleplayOpeningLimits
import com.inhuman.core.engine.roleplay.RoleplayStateLimits
import com.inhuman.core.engine.roleplay.RoleplayStageLimits
import com.inhuman.core.engine.roleplay.StageAccent
import com.inhuman.core.engine.roleplay.StageDensity
import com.inhuman.core.engine.roleplay.StageFooter
import com.inhuman.core.engine.roleplay.StageGround
import com.inhuman.core.engine.roleplay.StageHeaderStyle
import com.inhuman.core.engine.roleplay.StageMargin
import com.inhuman.core.engine.roleplay.StageMood
import com.inhuman.core.engine.roleplay.StageOrnament
import com.inhuman.core.engine.roleplay.StagePanelField
import com.inhuman.core.engine.roleplay.StagePanelPlacement
import com.inhuman.core.engine.roleplay.StageParagraph
import com.inhuman.core.engine.roleplay.StagePresentation
import com.inhuman.core.engine.roleplay.StageSheet
import com.inhuman.core.engine.roleplay.StageSpeech
import com.inhuman.core.engine.roleplay.StageTexture
import com.inhuman.core.engine.roleplay.StageTitleStyle
import com.inhuman.core.engine.roleplay.StageTypeface
import com.inhuman.core.engine.roleplay.OpeningFieldKind
import com.inhuman.core.engine.roleplay.StateValueKind

/**
 * The JSON schemas the role-play-shaped tools share.
 *
 * `rp_create_scene` and the workshop's `app_propose_assistant`
 * both accept a character card, and the assistant editor writes the same object
 * through [com.inhuman.core.engine.roleplay.RoleplayCodec]. Two copies of this
 * schema would be two answers to "what is a card"; the numeric ranges are read
 * from [RoleplayLimits] rather than restated so the schema the model sees cannot
 * drift from the limits the validator enforces.
 */
internal object RoleplayToolSchema {

	/** The `card` argument's schema. */
	fun cardProperties(): Map<String, Any?> = mapOf(
		"name" to mapOf(
			"type" to "string",
			"description" to "The character's display name. Optional if `title` is passed.",
		),
		"description" to mapOf(
			"type" to "string",
			"description" to "Identity, appearance and background.",
		),
		"personality" to mapOf(
			"type" to "string",
			"description" to "Character, motivation and manner of speaking.",
		),
		"scenario" to mapOf(
			"type" to "string",
			"description" to "The character's default situation.",
		),
		"greeting" to mapOf(
			"type" to "string",
			"description" to "The first line the character says when the scene opens.",
		),
		"exampleDialogue" to mapOf(
			"type" to "string",
			"description" to "A short verbatim example of the character's voice.",
		),
		"boundaries" to mapOf(
			"type" to "string",
			"description" to "What the character must not do, and protections for the player.",
		),
		"authorNote" to mapOf(
			"type" to "string",
			"description" to "The user's note on how to play this character.",
		),
		"temperature" to mapOf(
			"type" to "number",
			"description" to "Optional sampling temperature, 0.0 - ${RoleplayLimits.TEMPERATURE_MAX}.",
		),
		"topP" to mapOf(
			"type" to "number",
			"description" to "Optional nucleus sampling probability, 0.0 - ${RoleplayLimits.TOP_P_MAX}.",
		),
		"maxTokens" to mapOf(
			"type" to "integer",
			"description" to "Optional reply-length ceiling, " +
				"${RoleplayLimits.MAX_TOKENS_MIN} - ${RoleplayLimits.MAX_TOKENS_MAX} tokens.",
		),
	)

	/** The `scene` argument's schema: the same fields as `rp_format`'s scene. */
	private fun scenePropertiesMap(): Map<String, Any?> = mapOf(
		"world" to mapOf(
			"type" to "string",
			"description" to "The world and its rules for this story.",
		),
		"premise" to mapOf(
			"type" to "string",
			"description" to "The situation the story opens in.",
		),
		"userPersona" to mapOf(
			"type" to "string",
			"description" to "Who the player is in this story, in their own words.",
		),
		"format" to mapOf(
			"type" to "string",
			"description" to "Narration person, length and style.",
		),
		"notes" to mapOf(
			"type" to "string",
			"description" to "The user's notes for this story.",
		),
		"cast" to mapOf(
			"type" to "array",
			"description" to "Optional group-chat roster. With two or more members the " +
				"reply is a group chat: each message starts with the speaker's name and a " +
				"colon (`阿晚：...`), and the page draws one avatar and bubble per member. " +
				"Set stage.presentation to \"group\" to draw it.",
			"maxItems" to RoleplayLimits.MAX_CAST,
			"items" to mapOf(
				"type" to "object",
				"properties" to mapOf(
					"name" to mapOf(
						"type" to "string",
						"description" to "The page label and the reply prefix; unique in " +
							"the cast, at most ${RoleplayLimits.CAST_NAME_MAX} characters.",
					),
					"persona" to mapOf(
						"type" to "string",
						"description" to "Who they are and how they talk, at most " +
							"${RoleplayLimits.CAST_PERSONA_MAX} characters.",
					),
				),
				"required" to listOf("name"),
				"additionalProperties" to false,
			),
		),
		// Appearance, not story. It is a closed vocabulary the app validates and
		// draws; the model cannot invent a page. `panel` is deliberately absent:
		// the engine accepts it but nothing renders it yet, and offering a value
		// the app cannot draw is the "greyed row" the catalogue refuses.
		"stage" to mapOf(
			"type" to "object",
			"description" to "Optional page appearance. Display only: it never reaches " +
				"the model, does not count toward the scene text limit, and cannot add a " +
				"tool or an approval. Omit it for the app's neutral page.",
			"properties" to mapOf(
				"mood" to mapOf(
					"type" to "string",
					"enum" to StageMood.entries.map { it.id },
					"description" to "The page's material and palette. " +
						StageMood.entries.joinToString("; ") { "${it.id}: ${it.bestFor}" },
				),
				"presentation" to mapOf(
					"type" to "string",
					"enum" to StagePresentation.implemented.map { it.id },
					"description" to "Reply layout: novel is a prose page, chat shows speech " +
						"in bubbles.",
				),
				"ornament" to mapOf(
					"type" to "string",
					"enum" to StageOrnament.entries.map { it.id },
					"description" to "The scene-break decoration.",
				),
				"accent" to mapOf(
					"type" to "string",
					"enum" to StageAccent.entries.map { it.id },
					"description" to "Accent colour override; auto follows the mood.",
				),
				"typeface" to mapOf(
					"type" to "string",
					"enum" to StageTypeface.entries.map { it.id },
					"description" to "Reading face: serif (bundled Chinese serif) or sans.",
				),
				"ground" to mapOf(
					"type" to "string",
					"enum" to StageGround.entries.map { it.id },
					"description" to "Where the page's second tone sits behind the words. " +
						StageGround.entries.joinToString("; ") { "${it.id}: ${it.bestFor}" },
				),
				"texture" to mapOf(
					"type" to "string",
					"enum" to StageTexture.entries.map { it.id },
					"description" to "The page's material pattern. Drawn from the two page " +
						"colours only, so it cannot lower contrast. " +
						StageTexture.entries.joinToString("; ") { "${it.id}: ${it.bestFor}" },
				),
				"sheet" to mapOf(
					"type" to "string",
					"enum" to StageSheet.entries.map { it.id },
					"description" to "Whether the page fills the window or sits on it as a " +
						"sheet or panel. " +
						StageSheet.entries.joinToString("; ") { "${it.id}: ${it.bestFor}" },
				),
				"density" to mapOf(
					"type" to "string",
					"enum" to StageDensity.entries.map { it.id },
					"description" to "The page's reading rhythm. " +
						StageDensity.entries.joinToString("; ") { "${it.id}: ${it.bestFor}" },
				),
				"paragraph" to mapOf(
					"type" to "string",
					"enum" to StageParagraph.entries.map { it.id },
					"description" to "How a prose paragraph is set on the novel page. " +
						StageParagraph.entries.joinToString("; ") { "${it.id}: ${it.bestFor}" },
				),
				"speech" to mapOf(
					"type" to "string",
					"enum" to StageSpeech.entries.map { it.id },
					"description" to "How a line of speech is drawn; auto follows the layout. " +
						StageSpeech.entries.joinToString("; ") { "${it.id}: ${it.bestFor}" },
				),
				"margin" to mapOf(
					"type" to "string",
					"enum" to StageMargin.entries.map { it.id },
					"description" to "How much air the page keeps at its sides. " +
						StageMargin.entries.joinToString("; ") { "${it.id}: ${it.bestFor}" },
				),
				"header" to mapOf(
					"type" to "string",
					"enum" to StageHeaderStyle.entries.map { it.id },
					"description" to "How the opening block is set. " +
						StageHeaderStyle.entries.joinToString("; ") { "${it.id}: ${it.bestFor}" },
				),
				"title" to mapOf(
					"type" to "string",
					"enum" to StageTitleStyle.entries.map { it.id },
					"description" to "How the title is set. " +
						StageTitleStyle.entries.joinToString("; ") { "${it.id}: ${it.bestFor}" },
				),
				"panelPlacement" to mapOf(
					"type" to "string",
					"enum" to StagePanelPlacement.entries.map { it.id },
					"description" to "Where the status surface sits. " +
						StagePanelPlacement.entries.joinToString("; ") { "${it.id}: ${it.bestFor}" },
				),
				"footer" to mapOf(
					"type" to "string",
					"enum" to StageFooter.entries.map { it.id },
					"description" to "The page foot. " +
						StageFooter.entries.joinToString("; ") { "${it.id}: ${it.bestFor}" },
				),
				"kicker" to mapOf(
					"type" to "string",
					"description" to "The small line above the title, at most " +
						"${RoleplayStageLimits.KICKER_MAX} characters.",
				),
				"panel" to mapOf(
					"type" to "array",
					"items" to mapOf(
						"type" to "string",
						"enum" to StagePanelField.entries.map { it.id },
					),
					"maxItems" to RoleplayStageLimits.MAX_PANEL_FIELDS,
					"description" to "Status-strip fields, in display order.",
				),
				"panelValues" to mapOf(
					"type" to "object",
					"description" to "The text under each status-strip field, keyed by field " +
						"id, at most ${RoleplayStageLimits.PANEL_VALUE_MAX} characters each. " +
						"A value without a matching panel id is added to the strip.",
					"additionalProperties" to mapOf("type" to "string"),
				),
				"immersive" to mapOf(
					"type" to "boolean",
					"description" to "Stage mode: the page hides the app bar and owns the " +
						"window. The reader keeps a back control.",
				),
			),
			"additionalProperties" to false,
		),
		// Page furniture: a place line and an epigraph above the story. Display
		// only, like the stage; the app draws it and the model never receives it.
		"front" to mapOf(
			"type" to "object",
			"description" to "Optional page front matter: a place line and an epigraph " +
				"above the transcript. Display only: never sent to the model, adds no " +
				"capability. Omit it for no front matter.",
			"properties" to mapOf(
				"place" to mapOf(
					"type" to "string",
					"description" to "Where the scene opens, at most " +
						"${RoleplayFrontLimits.PLACE_MAX} characters.",
				),
				"time" to mapOf(
					"type" to "string",
					"description" to "When it opens, at most " +
						"${RoleplayFrontLimits.TIME_MAX} characters.",
				),
				"epigraph" to mapOf(
					"type" to "string",
					"description" to "A short quotation shown above the story, at most " +
						"${RoleplayFrontLimits.EPIGRAPH_MAX} characters.",
				),
				"attribution" to mapOf(
					"type" to "string",
					"description" to "Who the epigraph is from, at most " +
						"${RoleplayFrontLimits.ATTRIBUTION_MAX} characters; ignored " +
						"without an epigraph.",
				),
			),
			"additionalProperties" to false,
		),
		// Status data, not story. The app draws the HUD/status page from it and
		// the app's own state pass maintains the values; the narrator only gets a
		// compact wire-only note. The agent authors the field vocabulary (ids,
		// labels, kinds, pins), which is text it can validate with rp_validate.
		"state" to mapOf(
			"type" to "object",
			"description" to "Optional status document: scene fields, people and HUD pins. " +
				"Display/context data, never sent to the model; the app maintains the values " +
				"after each reply. Author the field ids, labels, kinds and pins; initial " +
				"values are optional. Omit it for a scene with no status page.",
			"properties" to mapOf(
				"scene" to mapOf(
					"type" to "array",
					"maxItems" to RoleplayStateLimits.MAX_SCENE_FIELDS,
					"items" to stateFieldSchema(),
					"description" to "Scene-level fields (time, place, weather...).",
				),
				"people" to mapOf(
					"type" to "array",
					"maxItems" to RoleplayStateLimits.MAX_PEOPLE,
					"items" to statePersonSchema(),
					"description" to "Tracked people; one narrator still voices the story.",
				),
				"pins" to mapOf(
					"type" to "array",
					"maxItems" to RoleplayStateLimits.MAX_PINS,
					"items" to mapOf("type" to "string"),
					"description" to "HUD paths, e.g. scene.time or people.shen.bond.",
				),
			),
			"additionalProperties" to false,
		),
		// The opening questionnaire, rendered by the app once before the first
		// turn. The agent writes the questions (a closed vocabulary it can check
		// with rp_validate) and the targets; it never draws the form.
		"opening" to mapOf(
			"type" to "object",
			"description" to "Optional questionnaire asked once before the first turn: " +
				"who the player is, which route they take, and so on. The app renders it " +
				"with closed widgets; answers are applied to userPersona or to typed status " +
				"fields, then the opening is cleared. Display/context data, never sent to " +
				"the model. Omit it for a scene that should start immediately.",
			"properties" to mapOf(
				"intro" to mapOf(
					"type" to "string",
					"description" to "One short paragraph above the questions, at most " +
						"${RoleplayOpeningLimits.INTRO_MAX} characters.",
				),
				"fields" to mapOf(
					"type" to "array",
					"maxItems" to RoleplayOpeningLimits.MAX_FIELDS,
					"items" to openingFieldSchema(),
					"description" to "The questions, in order.",
				),
			),
			"additionalProperties" to false,
		),
	)

	/**
	 * The scene schema for a tool, with a closed feature removed.
	 *
	 * A gated feature is absent from the schema rather than offered and then
	 * refused: the model cannot ask for a roster the picker will not draw
	 * ([RoleplayFeatures.groupChat]).
	 */
	fun sceneProperties(): Map<String, Any?> =
		scenePropertiesMap().let { scene ->
			if (RoleplayFeatures.groupChat) scene else scene - "cast"
		}

	/**
	 * The `stage` object alone, for a tool that previews a page without
	 * proposing a scene.
	 *
	 * Read out of [sceneProperties] instead of restating the vocabulary: one
	 * definition means the preview tool cannot advertise a field the scene
	 * proposal does not accept.
	 */
	fun stageProperties(): Map<String, Any?> = nestedProperties("stage")

	/** The `front` object alone, read out of [sceneProperties] for the same reason. */
	fun frontProperties(): Map<String, Any?> = nestedProperties("front")

	private fun nestedProperties(name: String): Map<String, Any?> {
		val shape = sceneProperties()[name] as? Map<*, *> ?: return emptyMap()
		@Suppress("UNCHECKED_CAST")
		return shape["properties"] as? Map<String, Any?> ?: emptyMap()
	}

	/** One opening question. */
	private fun openingFieldSchema(): Map<String, Any?> = mapOf(
		"type" to "object",
		"properties" to mapOf(
			"id" to mapOf(
				"type" to "string",
				"description" to "Stable slug, at most ${RoleplayOpeningLimits.ID_MAX} characters.",
			),
			"label" to mapOf(
				"type" to "string",
				"description" to "The question, at most ${RoleplayOpeningLimits.LABEL_MAX} characters.",
			),
			"kind" to mapOf(
				"type" to "string",
				"enum" to OpeningFieldKind.entries.map { it.id },
				"description" to "text (one line), choice (fixed options) or boolean.",
			),
			"options" to mapOf(
				"type" to "array",
				"items" to mapOf("type" to "string"),
				"maxItems" to RoleplayOpeningLimits.MAX_OPTIONS,
				"description" to "choice: the options.",
			),
			"required" to mapOf(
				"type" to "boolean",
				"description" to "A required question blocks Begin until answered.",
			),
			"target" to mapOf(
				"type" to "string",
				"description" to "Where the answer goes: userPersona (default; appends a " +
					"label：answer line to the player's persona), scene.<field> or " +
					"people.<id>.<field> (a field the STATE object defines).",
			),
			"default" to mapOf(
				"type" to "string",
				"description" to "Optional pre-filled answer (text/choice).",
			),
		),
		"required" to listOf("id", "label", "kind"),
		"additionalProperties" to false,
	)

	/** One field of the status document. */
	private fun stateFieldSchema(): Map<String, Any?> = mapOf(
		"type" to "object",
		"properties" to mapOf(
			"id" to mapOf(
				"type" to "string",
				"description" to "Stable slug: lower-case letters/digits/underscore/hyphen, " +
					"at most ${RoleplayStateLimits.ID_MAX} characters.",
			),
			"label" to mapOf(
				"type" to "string",
				"description" to "Authored label, at most ${RoleplayStateLimits.LABEL_MAX} characters.",
			),
			"kind" to mapOf(
				"type" to "string",
				"enum" to StateValueKind.entries.map { it.id },
				"description" to "How the app draws and validates the value. text is one line " +
					"(${RoleplayStateLimits.TEXT_MAX} characters); number has optional min/max; " +
					"enum is a tag with suggested values; boolean is a flag; list is short items.",
			),
			"text" to mapOf("type" to "string", "description" to "text kind: the value."),
			"number" to mapOf("type" to "number", "description" to "number kind: the value."),
			"min" to mapOf("type" to "number", "description" to "number kind: lower bound."),
			"max" to mapOf("type" to "number", "description" to "number kind: upper bound."),
			"option" to mapOf(
				"type" to "string",
				"description" to "enum kind: the current value. One of options, or a short " +
					"story-coined value the app paints as an outlined tag.",
			),
			"options" to mapOf(
				"type" to "array",
				"items" to mapOf(
					"type" to "string",
					"maxLength" to RoleplayStateLimits.OPTION_MAX,
				),
				"maxItems" to RoleplayStateLimits.MAX_OPTIONS,
				"description" to "enum kind: suggested values, not a closed list.",
			),
			"flag" to mapOf("type" to "boolean", "description" to "boolean kind: the value."),
			"items" to mapOf(
				"type" to "array",
				"items" to mapOf("type" to "string"),
				"maxItems" to RoleplayStateLimits.MAX_ITEMS,
				"description" to "list kind: short items.",
			),
			"pin" to mapOf("type" to "boolean", "description" to "Show on the HUD."),
			"hidden" to mapOf(
				"type" to "boolean",
				"description" to "Keep out of the HUD and the narrator note (inner thoughts).",
			),
		),
		"required" to listOf("id", "label", "kind"),
		"additionalProperties" to false,
	)

	/** One person of the status document. */
	private fun statePersonSchema(): Map<String, Any?> = mapOf(
		"type" to "object",
		"properties" to mapOf(
			"id" to mapOf("type" to "string", "description" to "Stable slug, used by pins and paths."),
			"name" to mapOf("type" to "string", "description" to "Display name."),
			"aliases" to mapOf(
				"type" to "array",
				"items" to mapOf("type" to "string"),
				"maxItems" to RoleplayStateLimits.MAX_ALIASES,
				"description" to "Other names the story may use for this person.",
			),
			"present" to mapOf("type" to "boolean", "description" to "In the current scene."),
			"fields" to mapOf(
				"type" to "array",
				"maxItems" to RoleplayStateLimits.MAX_FIELDS_PER_PERSON,
				"items" to stateFieldSchema(),
				"description" to "This person's typed fields.",
			),
		),
		"required" to listOf("id", "name"),
		"additionalProperties" to false,
	)
}
