package com.inhuman.core.ai.provider.comfy

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * The model files a recipe names, and which server list each one comes from.
 *
 * A recipe is only halfway validated by its shape: it can be a perfectly legal
 * graph that names `my-checkpoint.safetensors` on a server that has never seen
 * it. The failure then arrives from the server *after* the job was queued, in a
 * message that does not list what does exist. Reading the names out first turns
 * that into an instant "the server has no X; it has A, B, C".
 *
 * Pure on purpose: the caller owns the network and decides what to do with a
 * missing file (a tool refuses, a manual render explains).
 */
object ComfyRecipeModels {

	/** Which endpoint answers for this loader. */
	enum class Kind { Checkpoint, UpscaleModel, Lora }

	/** One `class_type` that loads a file, the input holding its name, and its list. */
	data class Reference(val className: String, val value: String, val kind: Kind)

	private val loaders = mapOf(
		"CheckpointLoaderSimple" to ("ckpt_name" to Kind.Checkpoint),
		// A GGUF unet lives in the same folder list as a checkpoint on the server
		// side; the check is only ever advisory, so the same endpoint answers.
		"UnetLoaderGGUF" to ("unet_name" to Kind.Checkpoint),
		"UpscaleModelLoader" to ("model_name" to Kind.UpscaleModel),
		"LoraLoader" to ("lora_name" to Kind.Lora),
		"LoraLoaderModelOnly" to ("lora_name" to Kind.Lora),
	)

	/** Every model file the workflow names, in node order, without duplicates. */
	fun references(workflow: JsonObject): List<Reference> = workflow.entries
		.mapNotNull { (_, node) ->
			val obj = runCatching { node.jsonObject }.getOrNull() ?: return@mapNotNull null
			val className = obj["class_type"]?.jsonPrimitive?.contentOrNull
				?: return@mapNotNull null
			val (input, kind) = loaders[className] ?: return@mapNotNull null
			val value = obj["inputs"]?.let { runCatching { it.jsonObject }.getOrNull() }
				?.get(input)?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }
				?.takeIf { it.isNotBlank() }
				?: return@mapNotNull null
			Reference(className, value, kind)
		}
		.distinct()
}
