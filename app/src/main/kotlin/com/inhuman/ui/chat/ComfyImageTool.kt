package com.inhuman.ui.chat

import com.inhuman.core.ai.Tool
import com.inhuman.core.ai.ToolResult
import com.inhuman.core.ai.provider.comfy.ComfyWorkflowBuilder
import com.inhuman.core.ai.provider.comfy.ComfyUiClient
import com.inhuman.core.files.SessionWorkspace
import com.inhuman.core.common.diag.Diag
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * Generate an image on the user's own ComfyUI server.
 *
 * This is the sibling of `generate_image`, not a third backend behind it: the
 * paid tool stays paid and this one is free, so the badge tells the truth
 * (`docs/proposals/comfyui-backend.md` §0.2). What the model may choose here is
 * deliberately small -- prompt, size, recipe name, seed. Everything else is the
 * recipe's business, because the model cannot see the image it just made
 * (`ToolResult` is text-only), and a decision it cannot check is one the user
 * ends up paying attention to.
 *
 * The render itself lives in [ComfyRender], shared with the chat menu's manual
 * entry: "it works from the agent but not by hand" is not a failure mode this
 * app should be able to have.
 */
class ComfyImageTool(
	private val client: ComfyUiClient,
	private val recipes: ComfyRecipeStore,
	private val workspace: SessionWorkspace,
	/** The recipe used when the model names none; blank means "must name one". */
	private val defaultRecipe: String = "",
) : Tool {

	override val name = "comfy_image"

	override val mutates = true

	override val description = """
		Generate one image on the ComfyUI server the user configured, using one of
		their saved recipes.

		Each recipe is a fixed graph (models, LoRAs, sampler settings, upscalers)
		plus named slots; you fill the prompt, the size and the seed. Call
		`comfy_recipe` with action "inspect" to see the server's checkpoints and
		the recipes' names before you call this.

		The server runs one prompt at a time: if someone else's image is already
		running, yours waits and the result says so. This is free (the user's own
		machine), but it is not instant -- a 832x1216 SDXL image takes some
		seconds, and the first one after the model was unloaded can take longer.
	""".trimIndent()

	override val parameters: Map<String, Any?> = mapOf(
		"type" to "object",
		"properties" to mapOf(
			"prompt" to mapOf(
				"type" to "string",
				"description" to "What the image should show.",
			),
			"recipe" to mapOf(
				"type" to "string",
				"description" to
					"Which saved recipe to use. Omit only when the user has exactly one.",
			),
			"size" to mapOf(
				"type" to "string",
				"description" to
					"Output size such as 832*1216. Omit for the recipe's default.",
			),
			"seed" to mapOf(
				"type" to "integer",
				"description" to "Repeat a previous result. Omit for a random seed.",
			),
		),
		"required" to listOf("prompt"),
	)

	override suspend fun execute(arguments: JsonObject): ToolResult {
		val prompt = arguments["prompt"]?.jsonPrimitive?.contentOrNull
			?.takeIf { it.isNotBlank() }
			?: return ToolResult("prompt is required", isError = true)
		val requested = arguments["recipe"]?.jsonPrimitive?.contentOrNull
			?.takeIf { it.isNotBlank() }
			?: defaultRecipe.takeIf { it.isNotBlank() }

		val available = recipes.recipes()
		if (available.isEmpty()) {
			return ToolResult(
				"no recipes are saved on this device; import one in Settings or have one " +
					"written with comfy_recipe (action \"save\")",
				isError = true,
			)
		}
		val recipe = when {
			requested != null -> available.firstOrNull { it.name == requested }
				?: return ToolResult(
					"no recipe named \"$requested\"; saved: " + available.joinToString(", ") { it.name },
					isError = true,
				)
			available.size == 1 -> available.single()
			else -> return ToolResult(
				"name the recipe: " + available.joinToString(", ") { it.name },
				isError = true,
			)
		}

		val size = ComfyWorkflowBuilder.parseSize(arguments["size"]?.jsonPrimitive?.contentOrNull)
			?: (recipe.defaultWidth to recipe.defaultHeight)
		val seed = arguments["seed"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
			?: ComfyRender.randomSeed()

		val rendered = runCatching {
			ComfyRender.run(client, recipe, prompt, size.first, size.second, seed)
		}.getOrElse {
			Diag.w("comfy", "render failed for ${recipe.name}", it)
			return ToolResult(it.message ?: "ComfyUI did not finish", isError = true)
		}

		val extension = rendered.filename.substringAfterLast('.', "png").lowercase()
		val path = "generated/comfy/${System.currentTimeMillis()}.$extension"
		val resolution = workspace.resolve(path)
		if (resolution !is SessionWorkspace.Resolution.Ok) {
			return ToolResult("the workspace refused the generated image path", isError = true)
		}
		workspace.quotaRefusal(
			stagingBytes = 0,
			stagingFiles = 0,
			replacedBytes = 0,
			addsFiles = 1,
			newBytes = rendered.bytes.size.toLong(),
		)?.let { return ToolResult(it, isError = true) }
		resolution.file.parentFile?.mkdirs()
		resolution.file.writeBytes(rendered.bytes)

		val waited = if (rendered.queuedBehind > 0) ", waited behind ${rendered.queuedBehind}" else ""
		Diag.i("comfy", "tool image recipe=${recipe.name} path=$path bytes=${rendered.bytes.size}")
		return ToolResult.ok(
			"Generated image saved at $path (${rendered.width}×${rendered.height}, " +
				"${"%.1f".format(rendered.seconds)} s$waited, recipe ${recipe.name}, seed $seed). " +
				"To show it in your reply, write ![]($path) on its own line.",
		)
	}
}
