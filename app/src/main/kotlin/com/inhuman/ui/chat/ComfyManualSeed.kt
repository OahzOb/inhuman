package com.inhuman.ui.chat

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * The values of one `comfy_image` call, ready to be edited by hand.
 *
 * The reason this exists: an agent's render is usually *almost* right, and the only way
 * to iterate on it was to describe the change back to the agent and pay for another
 * turn. Copying the call into the manual dialog turns that into "edit the prompt, press
 * render" -- the same recipe, the same seed, no conversation.
 *
 * It carries **everything the tool takes**; the dialog grew the fields to match, because
 * "copied, except the parts this form cannot express" was a limitation of the form, not
 * of the copy. The one exception is [maskName]: an inpaint mask is a file the dialog has
 * no picker for, so [unavailable] still names it rather than silently rendering a
 * different image.
 */
/**
 * One manual render, as the dialog submits it.
 *
 * The same fields `comfy_image` takes, so the dialog can reproduce a call exactly
 * instead of approximating it.
 */
data class ComfyManualRequest(
	val prompt: String,
	val recipe: String,
	val size: String?,
	val seed: Long?,
	val image: String?,
	val negative: String?,
	val checkpoint: String?,
	val secondCheckpoint: String?,
	val lora: String?,
	val loraStrength: Double?,
	val steps: Int?,
	val cfg: Double?,
	val path: String?,
)

data class ComfyManualSeed(
	val prompt: String,
	val recipe: String,
	val size: String,
	val seed: Long?,
	val image: String?,
	val negative: String? = null,
	val checkpoint: String? = null,
	val secondCheckpoint: String? = null,
	val lora: String? = null,
	val loraStrength: Double? = null,
	val steps: Int? = null,
	val cfg: Double? = null,
	val path: String? = null,
	/** Fields the call set that the manual form still cannot express (the mask). */
	val unavailable: List<String> = emptyList(),
) {
	companion object {

		/** The arguments a `comfy_image` call carries, or null when it is not one. */
		fun parse(argumentsJson: String): ComfyManualSeed? {
			if (argumentsJson.isBlank()) return null
			val root = unwrap(argumentsJson) ?: return null
			val prompt = root.string("prompt") ?: return null
			val recipe = root.string("recipe") ?: return null
			return ComfyManualSeed(
				prompt = prompt,
				recipe = recipe,
				size = root.string("size").orEmpty(),
				seed = root.string("seed")?.toLongOrNull(),
				image = root.string("image")?.takeIf { it.isNotBlank() },
				negative = root.string("negative")?.takeIf { it.isNotBlank() },
				checkpoint = root.string("checkpoint")?.takeIf { it.isNotBlank() },
				secondCheckpoint = root.string("checkpoint2")?.takeIf { it.isNotBlank() },
				lora = root.string("lora")?.takeIf { it.isNotBlank() },
				loraStrength = root.string("lora_strength")?.toDoubleOrNull(),
				steps = root.string("steps")?.toIntOrNull(),
				cfg = root.string("cfg")?.toDoubleOrNull(),
				path = root.string("path")?.takeIf { it.isNotBlank() },
				unavailable = listOfNotNull(
					"mask".takeIf { !root.string("mask").isNullOrBlank() },
				),
			)
		}

		private fun JsonObject.string(key: String): String? =
			runCatching { this[key]?.jsonPrimitive?.contentOrNull }.getOrNull()

		/**
		 * The call's real arguments, unwrapping an `{"arguments":"{…}"}` envelope.
		 *
		 * Some providers hand the arguments over as one JSON string inside a field
		 * called `arguments`, and the engine unwraps that before executing -- but the
		 * **stored** call keeps what the model wrote. Reading the top level of that
		 * finds no `prompt`, so the edit action silently did not appear on exactly the
		 * calls that had one. Same rule as `ToolCallArguments`, applied here because
		 * this reads storage rather than a live call.
		 */
		private fun unwrap(raw: String): JsonObject? {
			var root = runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrNull()
				?: return null
			repeat(3) {
				val inner = root.string("arguments") ?: return root
				root = runCatching { Json.parseToJsonElement(inner).jsonObject }.getOrNull()
					?: return root
			}
			return root
		}
	}
}
