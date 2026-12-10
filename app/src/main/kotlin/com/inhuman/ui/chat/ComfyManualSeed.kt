package com.inhuman.ui.chat

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * The values of one `comfy_image` call, ready to be edited by hand.
 *
 * The reason this exists: an agent's render is usually *almost* right, and the only
 * way to iterate on it was to describe the change back to the agent and pay for
 * another turn. Copying the call into the manual dialog turns that into "edit the
 * prompt, press render" -- the same recipe, the same seed, no conversation.
 *
 * Only the fields the manual dialog can actually honour are carried. `negative`,
 * `checkpoint` and `lora` are not in that form, and silently dropping them while
 * claiming a faithful copy would be worse than saying so: [unavailable] lists what
 * the call used that the dialog will not reproduce.
 */
data class ComfyManualSeed(
	val prompt: String,
	val recipe: String,
	val size: String,
	val seed: Long?,
	val image: String?,
	/** Fields the call set that the manual form cannot express. */
	val unavailable: List<String> = emptyList(),
) {
	companion object {

		/** The arguments a `comfy_image` call carries, or null when it is not one. */
		fun parse(argumentsJson: String): ComfyManualSeed? {
			if (argumentsJson.isBlank()) return null
			val root = runCatching { Json.parseToJsonElement(argumentsJson).jsonObject }.getOrNull()
				?: return null
			val prompt = root.string("prompt") ?: return null
			val recipe = root.string("recipe") ?: return null
			val unavailable = buildList {
				if (!root.string("negative").isNullOrBlank()) add("negative")
				if (root.string("checkpoint").isNullOrBlank().not()) add("checkpoint")
				if (root.string("checkpoint2").isNullOrBlank().not()) add("checkpoint2")
				if (root.string("lora").isNullOrBlank().not()) add("lora")
				if (root.string("mask").isNullOrBlank().not()) add("mask")
				if (root.string("steps").isNullOrBlank().not()) add("steps")
				if (root.string("cfg").isNullOrBlank().not()) add("cfg")
			}
			return ComfyManualSeed(
				prompt = prompt,
				recipe = recipe,
				size = root.string("size").orEmpty(),
				seed = root.string("seed")?.toLongOrNull(),
				image = root.string("image")?.takeIf { it.isNotBlank() },
				unavailable = unavailable,
			)
		}

		private fun JsonObject.string(key: String): String? =
			runCatching { this[key]?.jsonPrimitive?.contentOrNull }.getOrNull()
	}
}
