package com.inhuman.ui.chat

import com.inhuman.core.engine.roleplay.RoleplayLimits
import com.inhuman.core.engine.roleplay.RoleplayStageLimits
import com.inhuman.core.engine.roleplay.StageAccent
import com.inhuman.core.engine.roleplay.StageMood
import com.inhuman.core.engine.roleplay.StageOrnament
import com.inhuman.core.engine.roleplay.StagePanelField
import com.inhuman.core.engine.roleplay.StagePresentation
import com.inhuman.core.engine.roleplay.StageTypeface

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
	fun sceneProperties(): Map<String, Any?> = mapOf(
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
	)
}
