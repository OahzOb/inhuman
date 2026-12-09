package com.inhuman.ui.chat

import com.inhuman.core.ai.Tool
import com.inhuman.core.ai.ToolResult
import com.inhuman.core.ai.provider.comfy.ComfyLimits
import com.inhuman.core.ai.provider.comfy.ComfyRecipe
import com.inhuman.core.ai.provider.comfy.ComfyNodeWhitelist
import com.inhuman.core.ai.provider.comfy.ComfyRecipeCodec
import com.inhuman.core.ai.provider.comfy.ComfyRecipeResult
import com.inhuman.core.ai.provider.comfy.ComfyRecipeSource
import com.inhuman.core.ai.provider.comfy.ComfyUiClient
import com.inhuman.core.common.diag.Diag
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Read the server's inventory, or save a recipe the model wrote.
 *
 * This is the one tool in the app that writes **behaviour** rather than content,
 * and it exists because the user asked for it: the model may compose a ComfyUI
 * graph so a capability the app does not ship a preset for does not need a
 * human to hand-write JSON. Two things keep that honest:
 *
 * 1. **The whitelist.** A model-authored graph may only use the classes in
 *    [ComfyNodeWhitelist] -- nodes that load a model, encode text, sample and
 *    save. A graph runs on the user's machine with that machine's privileges,
 *    so an arbitrary custom node would be remote code execution with the model
 *    holding the pen.
 * 2. **The recipe is the record.** It is stored as one file the user can read,
 *    list and delete, and every later call names it. There is no "apply once"
 *    path: what ran is what is in the list.
 *
 * It cannot inspect the graph's semantics, and it does not try: what it
 * guarantees is that the text is a well-formed ComfyUI graph restricted to
 * classes that only make images.
 */
class ComfyRecipeTool(
	private val client: ComfyUiClient,
	private val recipes: ComfyRecipeStore,
) : Tool {

	override val name = "comfy_recipe"

	override val mutates = true

	override val reversible = true

	override val description = """
		Work with the recipes saved for the user's ComfyUI server.

		action "inspect" lists the server's checkpoints and LoRAs and the exact set
		of node classes a recipe you write may use. Call it before writing one:
		a checkpoint name that the server does not have is the most common reason
		a recipe fails.

		action "save" stores a recipe (a ComfyUI API-format workflow plus bindings)
		under its name, replacing one with the same name. A recipe you write may
		only use the allowed node classes, must contain exactly one SaveImage node,
		must bind the prompt somewhere, and is limited to ${ComfyLimits.MAX_NODES}
		nodes. Saving is allowed without asking; running it is a separate,
		reversible call (`comfy_image`).

		## What makes a written recipe good, not just valid

		- Bind the slots the caller can fill: `prompt` and `negative` on the two
		  CLIPTextEncode nodes, `width`/`height` on EmptyLatentImage, `seed` on the
		  sampler, `image` on LoadImage. A graph with no width/height binding
		  ignores the size argument; one with no negative binding throws away half
		  of what an SDXL checkpoint can do.
		- Checkpoints whose names end in `-vpred` are v-prediction models: run them
		  through `ModelSamplingDiscrete` with `sampling: "v_prediction"` before the
		  sampler, or the result is noise.
		- Two passes beat one long one. A second sampler at denoise 0.35-0.55 after
		  a `LatentUpscaleBy` (or after a `VAEEncode` of the decoded image, which is
		  how a second checkpoint takes over) adds detail that one pass has to
		  invent; below 0.3 it changes nothing, above 0.7 it redraws the picture.
		- Prefer the shipped templates as a starting point: `txt2img`,
		  `hires-fix`, `refine-2stage`, `img2img-portrait`, `upscale-2x` are real,
		  runnable graphs. Copy their shape rather than starting from nothing.
	""".trimIndent()

	override val parameters: Map<String, Any?> = mapOf(
		"type" to "object",
		"properties" to mapOf(
			"action" to mapOf(
				"type" to "string",
				"enum" to listOf("inspect", "save"),
				"description" to "What to do.",
			),
			"recipe" to mapOf(
				"type" to "string",
				"description" to """
					For action "save": the recipe as JSON text with `name`, `workflow`
					(the API-format graph), `bindings` (slot → [nodeId, input] for
					prompt, negative, width, height, seed, image), and optionally
					`width`/`height` defaults and `notes`.
				""".trimIndent(),
			),
		),
		"required" to listOf("action"),
	)

	override suspend fun execute(arguments: JsonObject): ToolResult {
		val action = arguments["action"]?.jsonPrimitive?.contentOrNull
			?: return ToolResult("action is required", isError = true)
		return when (action) {
			"inspect" -> inspect()
			"save" -> save(arguments["recipe"]?.jsonPrimitive?.contentOrNull)
			else -> ToolResult("unknown action \"$action\"; use inspect or save", isError = true)
		}
	}

	private suspend fun inspect(): ToolResult {
		val checkpoints = runCatching { client.checkpoints() }
			.getOrElse { return ToolResult("cannot reach the ComfyUI server: ${it.message}", true) }
		val loras = runCatching { client.loras() }.getOrDefault(emptyList())
		val upscalers = runCatching { client.upscaleModels() }.getOrDefault(emptyList())
		val saved = recipes.recipes().map { it.name }
		val classes = ComfyNodeWhitelist.classes.joinToString(", ")
		return ToolResult.ok(
			buildString {
				append("checkpoints: ")
				append(if (checkpoints.isEmpty()) "(none reported)" else checkpoints.joinToString(", "))
				append("\nloras: ")
				append(if (loras.isEmpty()) "(none installed)" else loras.joinToString(", "))
				append("\nupscale models: ")
				append(if (upscalers.isEmpty()) "(none installed)" else upscalers.joinToString(", "))
				append("\n(for an img2img or upscale recipe, comfy_image takes image=<workspace path>)")
				append("\nrecipes already saved: ")
				append(if (saved.isEmpty()) "(none)" else saved.joinToString(", "))
				append("\nallowed node classes for a recipe you write: ")
				append(classes)
				// The class list alone is not enough: a node with a missing required
				// input is accepted here and refused by the server *after* a render
				// has been queued. One line per class removes that guesswork.
				append("\nrequired inputs per class (a node missing one is refused by the server; optional ones are not listed):")
				for (name in ComfyNodeWhitelist.classes.sorted()) {
					val schema = runCatching { client.nodeSchema(name) }.getOrNull() ?: continue
					append("\n  ")
					append(name)
					append(": ")
					append(
						if (schema.requiredNames.isEmpty()) "(none)"
						else schema.requiredNames.sorted().joinToString(", "),
					)
				}
			},
		)
	}

	private suspend fun save(raw: String?): ToolResult {
		if (raw.isNullOrBlank()) {
			return ToolResult("action \"save\" needs the recipe JSON", isError = true)
		}
		when (val parsed = ComfyRecipeCodec.parse(raw, ComfyRecipeSource.Model)) {
			is ComfyRecipeResult.Invalid -> return ToolResult(
				"the recipe was refused: " + parsed.reasons.joinToString("; "),
				isError = true,
			)
			is ComfyRecipeResult.Ok -> {
				val recipe = parsed.recipe
				val problems = runCatching { client.validate(recipe) }
					.getOrElse {
						return ToolResult("cannot reach the ComfyUI server: ${it.message}", true)
					}
				if (problems.isNotEmpty()) {
					return ToolResult(
						"the recipe was refused: " + problems.joinToString("; "),
						isError = true,
					)
				}
				// Legal classes, but are their inputs complete? A node missing a
				// required input costs a full render when the server refuses it, and
				// the refusal names only one node at a time.
				schemaProblems(recipe)?.let { shape ->
					return ToolResult("the recipe was refused: $shape", isError = true)
				}
				recipes.save(recipe)
				Diag.i("comfy", "recipe saved name=${recipe.name} nodes=${recipe.nodeIds.size}")
				return ToolResult.ok(
					"Saved recipe \"${recipe.name}\": " +
						ComfyRecipeCodec.describe(recipe) +
						". Call comfy_image with recipe \"${recipe.name}\" to use it.",
				)
			}
		}
	}

	/**
	 * The first node whose required inputs are not all present, or null.
	 *
	 * A link (`[id, output]`) counts as present: the value is supplied by another
	 * node, not written into this one. A class the server does not describe is
	 * skipped -- `client.validate` already reported unknown classes.
	 */
	private suspend fun schemaProblems(recipe: ComfyRecipe): String? {
		for (id in recipe.workflow.keys) {
			val node = runCatching { recipe.workflow[id]?.jsonObject }.getOrNull() ?: continue
			val className = node["class_type"]?.jsonPrimitive?.contentOrNull ?: continue
			val schema = runCatching { client.nodeSchema(className) }.getOrNull() ?: continue
			if (schema.requiredNames.isEmpty()) continue
			val inputs = node["inputs"]?.let { runCatching { it.jsonObject }.getOrNull() }
			val missing = schema.requiredNames.filter { inputs?.get(it) == null }
			if (missing.isNotEmpty()) {
				return "node $id ($className) is missing required input(s): " +
					missing.joinToString(", ")
			}
		}
		return null
	}
}
