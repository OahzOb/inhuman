package com.inhuman.core.ai.provider.comfy

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Reading a model list out of `/object_info`.
 *
 * ComfyUI has shipped **two shapes** for a combo input, and the difference is not
 * cosmetic: a parser that knows only the old one returns an empty list, which reads
 * as "no LoRAs installed". That is what the model told the user while five LoRAs sat
 * on disk, and it is why it never reached for one.
 *
 * ```
 * old: "ckpt_name": [["a.safetensors", "b.safetensors"], {"tooltip": "…"}]
 * new: "model_name": ["COMBO", {"multiselect": false, "options": ["a.pth"]}]
 * ```
 *
 * Anything else is reported as "cannot read", never as "empty": the difference
 * decides whether a render is refused or attempted.
 */
object ComfyModelList {

	/**
	 * The names [className]'s [input] offers, or null when unreadable.
	 *
	 * [input] is named rather than "the first required one": `LoraLoader`'s first
	 * required input is `model` -- a link, not a file list -- and `lora_name` is third.
	 * Reading positionally reported five installed LoRAs as "none", which is how the
	 * model came to tell the user there were no LoRAs on a server that had five.
	 */
	fun parse(raw: String, className: String, input: String): List<String>? {
		val json = runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return null
		val required = json[className]?.let { runCatching { it.jsonObject }.getOrNull() }
			?.get("input")?.let { runCatching { it.jsonObject }.getOrNull() }
			?.get("required")?.let { runCatching { it.jsonObject }.getOrNull() }
			?: return null
		val entry = required[input]?.let { runCatching { it.jsonArray }.getOrNull() }
			?: return null
		val first = entry.firstOrNull()
		// old: the names are the first element itself.
		runCatching { first?.jsonArray }.getOrNull()?.let { names ->
			return names.mapNotNull { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }
		}
		// new: the first element is the type name, the options are in the second.
		val options = entry.getOrNull(1)?.let { runCatching { it.jsonObject }.getOrNull() }
			?.get("options")?.let { runCatching { it.jsonArray }.getOrNull() }
			?: return if (first == null) null else emptyList()
		return options.mapNotNull { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }
	}
}
