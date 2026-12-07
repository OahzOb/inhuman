package com.inhuman.core.ai.provider.comfy

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * One binding: the node and the input a slot writes into.
 *
 * A slot is a *name the model or the user may fill* -- the prompt, the negative,
 * a width, a height, a seed, a reference image -- and the binding says where it
 * goes in the graph. Node ids are ComfyUI's own strings ("4", "6", …), which is
 * why they are kept as `String` rather than parsed into an integer.
 */
data class ComfySlot(val node: String, val input: String)

/**
 * Which slot feeds which node input.
 *
 * `null` means "this recipe has no such slot": a recipe without a negative
 * prompt is normal, and a caller that passes one must not get a silent write
 * into an unrelated node.
 */
data class ComfyBindings(
	val prompt: ComfySlot? = null,
	val negative: ComfySlot? = null,
	val width: ComfySlot? = null,
	val height: ComfySlot? = null,
	val seed: ComfySlot? = null,
	val image: ComfySlot? = null,
) {
	val isEmpty: Boolean
		get() = prompt == null && negative == null && width == null &&
			height == null && seed == null && image == null

	fun all(): List<Pair<String, ComfySlot>> = listOf(
		"prompt" to prompt,
		"negative" to negative,
		"width" to width,
		"height" to height,
		"seed" to seed,
		"image" to image,
	).mapNotNull { (slot, bound) -> bound?.let { slot to it } }
}

/**
 * A ComfyUI recipe: one API-format workflow plus the bindings that say where a
 * caller's values go.
 *
 * The workflow is the object ComfyUI's "Save (API Format)" exports, stored
 * verbatim. The app never rewrites it beyond the slots, which is what makes a
 * recipe the same text in the app and in ComfyUI: a user can export one, change
 * it on the PC, and import it back.
 */
data class ComfyRecipe(
	val name: String,
	val workflow: JsonObject,
	val bindings: ComfyBindings,
	/** Size used when the caller (or the model) passes none. */
	val defaultWidth: Int = 832,
	val defaultHeight: Int = 1216,
	val notes: String = "",
) {
	/** Node ids in a stable order, so a summary reads the same every time. */
	val nodeIds: List<String> get() = workflow.keys.sortedBy { it.toIntOrNull() ?: Int.MAX_VALUE }

	fun classes(): List<String> = nodeIds.mapNotNull {
		workflow[it]?.jsonObject?.get("class_type")?.jsonPrimitive?.contentOrNull
	}
}

/** Hard caps, so a recipe cannot be a denial of service against the phone. */
object ComfyLimits {
	const val MAX_RECIPE_BYTES = 262_144
	const val MAX_NODES = 40
	const val MAX_NAME = 40
	const val MIN_SIZE = 256
	const val MAX_SIZE = 2048
}

/**
 * What a ComfyUI server may be asked to run on behalf of the model.
 *
 * A graph submitted to `/prompt` executes **on the user's machine with that
 * machine's privileges**, so a model-authored recipe is not text: it is code.
 * This list is the closed vocabulary a model may compose from. It holds the
 * classes that only load a model, encode text, sample latents, scale and save an
 * image -- nothing that reads an arbitrary path, runs a process or opens a
 * socket. A user-imported recipe is not restricted to it, because that file is
 * the user's own trust decision.
 *
 * Adding a class here is a capability decision, not a convenience: check what
 * its inputs can reach before adding it (`docs/proposals/comfyui-backend.md` §4.1).
 */
object ComfyNodeWhitelist {
	val classes: Set<String> = linkedSetOf(
		// model / decode
		"CheckpointLoaderSimple",
		"VAELoader",
		"VAEDecode",
		"VAEEncode",
		// text
		"CLIPTextEncode",
		"CLIPTextEncodeSDXL",
		"ConditioningCombine",
		"ConditioningSetArea",
		"ConditioningAverage",
		// latents and sampling
		"EmptyLatentImage",
		"EmptySD3LatentImage",
		"LatentUpscale",
		"LatentUpscaleBy",
		"KSampler",
		"KSamplerAdvanced",
		"LatentFromBatch",
		// images
		"ImageScale",
		"ImageScaleBy",
		"ImageUpscaleWithModel",
		"UpscaleModelLoader",
		"ImageCompositeMasked",
		"LoadImage",
		// adapters
		"LoraLoader",
		"LoraLoaderModelOnly",
		// output
		"SaveImage",
	)
}

/** A parsed recipe or the reason it is not one. */
sealed interface ComfyRecipeResult {
	data class Ok(val recipe: ComfyRecipe) : ComfyRecipeResult
	data class Invalid(val reasons: List<String>) : ComfyRecipeResult
}

/**
 * Reading and writing the recipe file.
 *
 * The file is the recipe JSON with `workflow` nested inside it, which is what
 * lets one file carry both the graph and the slot map. Import accepts that
 * shape, and also a bare API-format workflow (the model's or a user's
 * export): in that case the bindings are inferred by class.
 */
object ComfyRecipeCodec {

	/** Parse and validate the structure; node existence is checked online. */
	fun parse(raw: String, source: ComfyRecipeSource): ComfyRecipeResult {
		if (raw.length > ComfyLimits.MAX_RECIPE_BYTES) {
			return ComfyRecipeResult.Invalid(
				listOf("recipe is larger than ${ComfyLimits.MAX_RECIPE_BYTES / 1024} KiB"),
			)
		}
		val root = runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrNull()
			?: return ComfyRecipeResult.Invalid(listOf("not a JSON object"))

		val workflow = root["workflow"]?.let { runCatching { it.jsonObject }.getOrNull() }
			?: root.takeIf { looksLikeApiWorkflow(it) }
		val name = root["name"]?.jsonPrimitive?.contentOrNull?.trim()
			?.takeIf { it.isNotEmpty() }
			?: "recipe"

		if (workflow == null) {
			return ComfyRecipeResult.Invalid(
				listOf("no `workflow` object (paste ComfyUI's Save (API Format) output)"),
			)
		}
		val bindings = root["bindings"]?.let { parseBindings(it) }
			?: ComfyBindings()
		return validate(
			ComfyRecipe(
				name = name,
				workflow = workflow,
				bindings = if (bindings.isEmpty) inferBindings(workflow) else bindings,
				defaultWidth = root.int("width") ?: 832,
				defaultHeight = root.int("height") ?: 1216,
				notes = root["notes"]?.jsonPrimitive?.contentOrNull.orEmpty(),
			),
			source,
		)
	}

	fun encode(recipe: ComfyRecipe): String = buildJsonObject {
		put("name", recipe.name)
		put("workflow", recipe.workflow)
		put("bindings", encodeBindings(recipe.bindings))
		put("width", recipe.defaultWidth)
		put("height", recipe.defaultHeight)
		if (recipe.notes.isNotBlank()) put("notes", recipe.notes)
	}.toString()

	/** A short, stable summary for a tool result: what the user is agreeing to. */
	fun describe(recipe: ComfyRecipe): String {
		val classes = recipe.classes().groupingBy { it }.eachCount()
			.entries.joinToString(", ") { "${it.key}×${it.value}" }
		val slots = recipe.bindings.all().joinToString(", ") { (slot, bound) ->
			"$slot→${bound.node}.${bound.input}"
		}.ifEmpty { "none (fixed workflow)" }
		return "${recipe.name} [${recipe.nodeIds.size} nodes: $classes] slots: $slots; " +
			"default ${recipe.defaultWidth}×${recipe.defaultHeight}"
	}

	private fun parseBindings(element: kotlinx.serialization.json.JsonElement): ComfyBindings {
		val obj = runCatching { element.jsonObject }.getOrNull() ?: return ComfyBindings()
		fun slot(key: String): ComfySlot? {
			val pair = obj[key]?.jsonArray?.takeIf { it.size == 2 } ?: return null
			val node = pair[0].jsonPrimitive.contentOrNull ?: return null
			val input = pair[1].jsonPrimitive.contentOrNull ?: return null
			return ComfySlot(node, input)
		}
		return ComfyBindings(
			prompt = slot("prompt"),
			negative = slot("negative"),
			width = slot("width"),
			height = slot("height"),
			seed = slot("seed"),
			image = slot("image"),
		)
	}

	private fun encodeBindings(bindings: ComfyBindings): JsonObject = buildJsonObject {
		bindings.all().forEach { (slot, bound) ->
			put(slot, JsonArray(listOf(JsonPrimitive(bound.node), JsonPrimitive(bound.input))))
		}
	}

	private fun looksLikeApiWorkflow(root: JsonObject): Boolean =
		root.isNotEmpty() && root.values.all { value ->
			runCatching { value.jsonObject["class_type"] != null }.getOrDefault(false)
		}

	private fun JsonObject.int(key: String): Int? =
		this[key]?.jsonPrimitive?.contentOrNull?.toIntOrNull()

	/**
	 * Structural validation, before any network call.
	 *
	 * The order is the order a person would read the complaint: is it a recipe at
	 * all, is the graph shaped like one, only then is it *this* model's kind of
	 * recipe (the whitelist).
	 */
	private fun validate(recipe: ComfyRecipe, source: ComfyRecipeSource): ComfyRecipeResult {
		val problems = mutableListOf<String>()
		if (recipe.name.length > ComfyLimits.MAX_NAME) {
			problems += "name is longer than ${ComfyLimits.MAX_NAME} characters"
		}
		if (recipe.workflow.isEmpty()) problems += "workflow has no nodes"
		if (recipe.workflow.size > ComfyLimits.MAX_NODES) {
			problems += "workflow has ${recipe.workflow.size} nodes (limit ${ComfyLimits.MAX_NODES})"
		}
		for (id in recipe.workflow.keys) {
			val node = recipe.workflow[id]?.let { runCatching { it.jsonObject }.getOrNull() }
			if (node == null) {
				problems += "node $id is not an object"
				continue
			}
			val type = node["class_type"]?.jsonPrimitive?.contentOrNull
			if (type.isNullOrBlank()) problems += "node $id has no class_type"
			if (node["inputs"]?.jsonObject == null) problems += "node $id has no inputs object"
			if (type != null && source == ComfyRecipeSource.Model &&
				type !in ComfyNodeWhitelist.classes
			) {
				problems += "node $id uses `$type`, which is not on the model's allowed list"
			}
		}
		val saveImages = recipe.workflow.filterValues { node ->
			node.jsonObject["class_type"]?.jsonPrimitive?.contentOrNull == "SaveImage"
		}
		when {
			saveImages.isEmpty() -> problems += "workflow has no SaveImage node"
			saveImages.size > 1 -> problems +=
				"workflow has ${saveImages.size} SaveImage nodes; a recipe names exactly one output"
		}
		recipe.bindings.all().forEach { (slot, bound) ->
			val node = recipe.workflow[bound.node]?.let { runCatching { it.jsonObject }.getOrNull() }
			when {
				node == null -> problems += "$slot points at node ${bound.node}, which does not exist"
				node["inputs"]?.let { runCatching { it.jsonObject }.getOrNull() }?.containsKey(bound.input)
					!= true -> problems +=
					"$slot points at ${bound.node}.${bound.input}, which that node does not have"
			}
		}
		if (problems.isNotEmpty()) return ComfyRecipeResult.Invalid(problems)
		val width = recipe.defaultWidth
		val height = recipe.defaultHeight
		if (width !in ComfyLimits.MIN_SIZE..ComfyLimits.MAX_SIZE ||
			height !in ComfyLimits.MIN_SIZE..ComfyLimits.MAX_SIZE
		) {
			return ComfyRecipeResult.Invalid(
				listOf(
					"default size ${width}×$height is outside " +
						"${ComfyLimits.MIN_SIZE}..${ComfyLimits.MAX_SIZE}",
				),
			)
		}
		return ComfyRecipeResult.Ok(recipe)
	}

	/**
	 * Guess the slots for a workflow that has none.
	 *
	 * Only the conventional shape is inferred -- a `KSampler` fed by two
	 * `CLIPTextEncode` nodes, an `EmptyLatentImage` for the size, a `SaveImage`
	 * for the output. A graph that does not match leaves the slot empty rather
	 * than guessing a node: a wrong guess writes the prompt into an unrelated
	 * input, and the user sees a strange image instead of an error.
	 */
	fun inferBindings(workflow: JsonObject): ComfyBindings {
		fun type(id: String): String? =
			workflow[id]?.jsonObject?.get("class_type")?.jsonPrimitive?.contentOrNull
		fun inputs(id: String): JsonObject? =
			workflow[id]?.jsonObject?.get("inputs")?.let { runCatching { it.jsonObject }.getOrNull() }
		val sampler = workflow.keys.firstOrNull {
			type(it) == "KSampler" || type(it) == "KSamplerAdvanced"
		}
		val samplerInputs = sampler?.let { inputs(it) }
		fun linkedNode(input: String): String? =
			samplerInputs?.get(input)?.let { value ->
				runCatching { value.jsonArray }.getOrNull()?.firstOrNull()
					?.jsonPrimitive?.contentOrNull
			}
		val positive = linkedNode("positive")?.takeIf { type(it) == "CLIPTextEncode" }
		val negative = linkedNode("negative")?.takeIf { type(it) == "CLIPTextEncode" }
		val latent = workflow.keys.firstOrNull { type(it) == "EmptyLatentImage" }
		val image = workflow.keys.firstOrNull { type(it) == "LoadImage" }
		val seedInput = samplerInputs?.let { ins ->
			when {
				ins.containsKey("seed") -> "seed"
				ins.containsKey("noise_seed") -> "noise_seed"
				else -> null
			}
		}
		return ComfyBindings(
			prompt = positive?.let { ComfySlot(it, "text") },
			negative = negative?.let { ComfySlot(it, "text") },
			width = latent?.takeIf { inputs(it)?.containsKey("width") == true }?.let {
				ComfySlot(it, "width")
			},
			height = latent?.takeIf { inputs(it)?.containsKey("height") == true }?.let {
				ComfySlot(it, "height")
			},
			seed = if (sampler != null && seedInput != null) ComfySlot(sampler, seedInput) else null,
			image = image?.let { ComfySlot(it, "image") },
		)
	}
}

/** Who authored a recipe; only the model's kind is restricted to the whitelist. */
enum class ComfyRecipeSource { User, Model }

/**
 * Writes slot values into a copy of the workflow.
 *
 * A copy, never the stored object: the recipe stays what the user imported, and
 * a call that fails halfway cannot leave a half-written recipe behind.
 */
object ComfyWorkflowBuilder {

	fun build(
		recipe: ComfyRecipe,
		prompt: String,
		width: Int,
		height: Int,
		seed: Long,
		negative: String? = null,
		uploadedImage: String? = null,
		filenamePrefix: String,
	): JsonObject {
		val nodes = LinkedHashMap<String, JsonObject>()
		for (id in recipe.workflow.keys) {
			val node = recipe.workflow[id]!!.jsonObject
			nodes[id] = JsonObject(node.toMutableMap())
		}
		fun write(slot: ComfySlot?, value: kotlinx.serialization.json.JsonElement) {
			if (slot == null) return
			val node = nodes[slot.node] ?: return
			val inputs = node["inputs"]?.jsonObject?.toMutableMap() ?: return
			inputs[slot.input] = value
			nodes[slot.node] = JsonObject(node.toMutableMap().also { it["inputs"] = JsonObject(inputs) })
		}
		write(recipe.bindings.prompt, JsonPrimitive(prompt))
		if (!negative.isNullOrBlank()) write(recipe.bindings.negative, JsonPrimitive(negative))
		write(recipe.bindings.width, JsonPrimitive(width))
		write(recipe.bindings.height, JsonPrimitive(height))
		write(recipe.bindings.seed, JsonPrimitive(seed))
		if (uploadedImage != null) write(recipe.bindings.image, JsonPrimitive(uploadedImage))

		// The output name is the app's, never the recipe's: it is how the app
		// finds the file it just made, and a recipe that chose the prefix could
		// collide with another recipe's output.
		val save = nodes.entries.firstOrNull {
			it.value["class_type"]?.jsonPrimitive?.contentOrNull == "SaveImage"
		}
		if (save != null) {
			val inputs = save.value["inputs"]?.jsonObject?.toMutableMap() ?: mutableMapOf()
			inputs["filename_prefix"] = JsonPrimitive(filenamePrefix)
			nodes[save.key] = JsonObject(save.value.toMutableMap().also { it["inputs"] = JsonObject(inputs) })
		}
		return JsonObject(nodes)
	}

	/** The one output node a recipe must have (validated, so this cannot miss). */
	fun outputNodeId(recipe: ComfyRecipe): String? = recipe.workflow.entries.firstOrNull {
		it.value.jsonObject["class_type"]?.jsonPrimitive?.contentOrNull == "SaveImage"
	}?.key

	/** Milliseconds of budget for one image; caller may pass its own. */
	const val DEFAULT_TIMEOUT_MS: Long = 300_000

	/** The default negative prompt used when a recipe has no negative slot. */
	const val DEFAULT_NEGATIVE: String =
		"worst quality, low quality, lowres, bad anatomy, bad hands, extra digits, " +
			"watermark, text, censoring, deformed"

	/** `true` for size strings this app accepts ("832*1216", "832x1216"). */
	fun parseSize(raw: String?): Pair<Int, Int>? {
		if (raw.isNullOrBlank()) return null
		val parts = raw.replace('X', 'x').replace('*', 'x').split('x')
		if (parts.size != 2) return null
		val w = parts[0].trim().toIntOrNull() ?: return null
		val h = parts[1].trim().toIntOrNull() ?: return null
		if (w !in ComfyLimits.MIN_SIZE..ComfyLimits.MAX_SIZE) return null
		if (h !in ComfyLimits.MIN_SIZE..ComfyLimits.MAX_SIZE) return null
		return w to h
	}

	/** `true` when the primitive is a JSON boolean true (used by `/prompt`). */
	fun JsonPrimitive.isTrue(): Boolean = booleanOrNull == true
}
