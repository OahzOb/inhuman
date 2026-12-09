package com.inhuman.core.ai.provider.comfy

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Insert a `LoraLoader` between the checkpoint and everything that consumes it.
 *
 * The alternative was a template per LoRA combination, which does not compose: a
 * user with five style LoRAs would need five graphs, and stacking two would need
 * more. Injection means `comfy_image(lora="…")` works on **any** recipe, and two
 * calls can stack two LoRAs without editing a file.
 *
 * The rewrite is a reference swap, not a graph search: every node that pointed at
 * the checkpoint's model output (`[ckpt, 0]`) or clip output (`[ckpt, 1]`) points
 * at the new node instead, except the new node itself. Anything that already
 * chains a LoRA keeps working -- the new one is inserted closest to the
 * checkpoint, so the older ones still apply on top.
 */
object ComfyLoraInjection {

	/** What was injected, or why nothing was. */
	sealed interface Outcome {
		data class Injected(val nodeId: String) : Outcome
		data object NoCheckpoint : Outcome
		data class Rejected(val reason: String) : Outcome
	}

	/**
	 * [workflow] is copied, never mutated: the caller's recipe stays what it was.
	 *
	 * [strength] is applied to both the model and the clip side, which is what
	 * makes a style LoRA change the prompt's meaning too -- a LoRA whose clip side
	 * is left at 1.0 keeps interpreting text for the old style.
	 */
	fun apply(
		workflow: JsonObject,
		name: String,
		strength: Double = 0.75,
	): Pair<JsonObject, Outcome> {
		if (name.isBlank()) return workflow to Outcome.Rejected("the LoRA name is empty")
		val checkpointId = workflow.entries.firstOrNull { (_, node) ->
			nodeClass(node) == "CheckpointLoaderSimple"
		}?.key ?: return workflow to Outcome.NoCheckpoint

		val newId = nextId(workflow)
		val nodes = LinkedHashMap<String, kotlinx.serialization.json.JsonElement>()
		for ((id, node) in workflow) {
			val obj = runCatching { node.jsonObject }.getOrNull()
			nodes[id] = if (obj == null) node else repoint(obj, checkpointId, newId)
		}
		nodes[newId] = JsonObject(
			linkedMapOf(
				"class_type" to JsonPrimitive("LoraLoader"),
				"inputs" to JsonObject(
					linkedMapOf(
						"model" to JsonArray(listOf(JsonPrimitive(checkpointId), JsonPrimitive(0))),
						"clip" to JsonArray(listOf(JsonPrimitive(checkpointId), JsonPrimitive(1))),
						"lora_name" to JsonPrimitive(name),
						"strength_model" to JsonPrimitive(strength),
						"strength_clip" to JsonPrimitive(strength),
					),
				),
			),
		)
		return JsonObject(nodes) to Outcome.Injected(newId)
	}

	/** The node's `class_type`, or null when it is not a node object. */
	private fun nodeClass(node: kotlinx.serialization.json.JsonElement): String? =
		runCatching { node.jsonObject["class_type"]?.jsonPrimitive?.contentOrNull }.getOrNull()

	/**
	 * Rewrite `[checkpointId, 0]` / `[checkpointId, 1]` links to the new node.
	 *
	 * Only link arrays are touched: a string input that happens to contain the id
	 * is data, not a reference.
	 */
	private fun repoint(
		node: JsonObject,
		checkpointId: String,
		newId: String,
	): JsonObject {
		val inputs = node["inputs"]?.let { runCatching { it.jsonObject }.getOrNull() } ?: return node
		var changed = false
		val rewritten = LinkedHashMap<String, kotlinx.serialization.json.JsonElement>()
		for ((key, value) in inputs) {
			val link = runCatching { value as JsonArray }.getOrNull()
			?.takeIf { it.size == 2 }
			val target = link?.get(0)?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }
			if (link != null && target == checkpointId) {
				rewritten[key] = JsonArray(listOf(JsonPrimitive(newId), link[1]))
				changed = true
			} else {
				rewritten[key] = value
			}
		}
		if (!changed) return node
		val copy = LinkedHashMap(node)
		copy["inputs"] = JsonObject(rewritten)
		return JsonObject(copy)
	}

	/** One past the highest numeric node id, so ids stay sorted where they parse. */
	private fun nextId(workflow: JsonObject): String {
		val highest = workflow.keys.mapNotNull { it.toIntOrNull() }.maxOrNull() ?: 0
		var candidate = highest + 1
		while (workflow.containsKey(candidate.toString())) candidate++
		return candidate.toString()
	}
}
