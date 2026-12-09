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
	/**
	 * Where a `background=true` job is recorded; null when this build cannot keep one
	 * (no database or no conversation), in which case the call still submits and
	 * simply reports nothing later.
	 */
	private val jobs: com.inhuman.core.data.db.BackgroundJobDao? = null,
	private val conversationId: String = "",
) : Tool {

	/**
	 * A background job asks first.
	 *
	 * A completion spends a request the user did not type, so consent belongs at the
	 * moment of the decision: the approval dialog is that moment and `approval_audit`
	 * is the record of it. Registering without the ask would be a paid call nobody
	 * agreed to.
	 */
	override fun needsApproval(arguments: JsonObject): Boolean =
		arguments["background"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() == true

	override val name = "comfy_image"

	override val mutates = true

	/** Input images are copied to the server, so the cap is about that copy. */
	private val maxInputBytes = 24L * 1024 * 1024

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

		Very long renders (a 4x upscale of a hires image runs for minutes and can write
		a 70 MB file) belong in the background: `background=true` starts it, asks the
		user for permission to report it, and the app files the result when it lands.
		Never wait for one of those by polling; one call blocks for as long as the turn
		can afford.

		An img2img or reference recipe takes an input image: pass `image` with a
		workspace path and it is uploaded and bound for you. That is the
		character-consistency lever -- reuse the same portrait across calls -- and
		it is also how an upscale recipe (UpscaleModelLoader + ImageUpscaleWithModel)
		enlarges an existing image.

		Output: pass `path` to name the file (workspace-relative, e.g.
		art/fox.png; the image suffix follows the file), and pass `count` (1-4)
		whenever the user asks for several images or variants. `count` is ONE
		call with consecutive seeds, and it is what to use instead of calling
		this tool repeatedly: every separate call re-queues and re-sends the whole
		request, so a "three images" ask should be count=3, not three calls. The
		result lists every saved path; put `![](path)` on its own line to show one
		in your reply.

		## Writing the prompt for the model that will run it

		Wording follows the checkpoint's training data, not the app:

		- Illustrious / NoobAI-family anime checkpoints: danbooru tags plus
		  "masterpiece, best quality"; cfg 4-6.
		- Pony-derived checkpoints: they expect their score prefix
		  ("score_9, score_8_up, score_7_up") — without it quality collapses.
		- Photoreal SDXL/Flux checkpoints: natural sentences, not tag soup;
		  cfg 5-7. Tag soup is one reason photoreal faces come out wrong.
		- A v-prediction checkpoint (names often end in -vpred) only renders
		  correctly through a ModelSamplingDiscrete node with sampling
		  "v_prediction"; without it the output is mush, not a style choice.

		## The negative slot

		It is filled per call like the prompt: anime bases use the danbooru
		quality list, photoreal bases a short English list. An empty negative is
		one of the cheapest quality losses there is — see the `negative` argument.

		## Two passes beat one long one

		Compose at ~1024 with a clean model, then add detail in a second pass:
		a `hires-fix` recipe (latent upscale 1.5x, denoise 0.45) or a
		`refine-2stage` recipe (a second checkpoint at denoise 0.35-0.55; 0.35
		keeps the first model's face, 0.7 redraws it). A single 1536 render is
		not the same thing: it invents detail, it does not refine what is there.
	""".trimIndent()

	override val parameters: Map<String, Any?> = mapOf(
		"type" to "object",
		"properties" to mapOf(
			"prompt" to mapOf(
				"type" to "string",
				"description" to
					"The positive prompt: what the image should show. Wording follows the " +
					"checkpoint's training, not the app -- danbooru tags for " +
					"Illustrious/NoobAI-family anime models, the score prefix that Pony-derived " +
					"models expect, natural sentences for photoreal ones. See the notes above.",
			),
			"negative" to mapOf(
				"type" to "string",
				"description" to
					"What to keep out. Per base model: anime bases use the danbooru quality list " +
					"(worst quality, low quality, bad anatomy, bad hands, extra digits, " +
					"watermark, text); photoreal bases use a short English list (blurry, plastic " +
					"skin, deformed limbs). Omit for the app's default quality negatives.",
			),
			"mask" to mapOf(
				"type" to "string",
				"description" to
					"Which part of the input image to repaint, for an inpaint recipe: " +
					"\"x,y,w,h\" as fractions of the image, e.g. \"0.2,0.45,0.6,0.5\" for the " +
					"lower middle. The app draws the mask (white inside, black outside) and " +
					"uploads it, so no mask file is needed. Only the named region is redrawn; " +
					"everything else, including the face, stays exactly as it was. Requires " +
					"image= as well. A recipe without a mask slot refuses it.",
			),
			"wait" to mapOf(
				"type" to "boolean",
				"description" to
					"Default true: wait for the image and return it. Set false to submit and " +
					"return at once with the server's prompt id -- the render then runs without " +
					"blocking this turn, and `comfy_job` (status/collect/cancel) works with that " +
					"id. Use this for a long render the user is happy to wait for in the " +
					"background, or when you want to start several and collect them as they land.",
			),
			"prompt2" to mapOf(
				"type" to "string",
				"description" to
					"The second character's description, for a two-region recipe (duo-region): " +
					"prompt conditions the left of the frame and prompt2 the right, and the app " +
					"overlaps the regions so the seam does not show. Both prompts should name " +
					"one person each ('1girl, red hair, dress'), not '2girls': the point is " +
					"that each region is described separately.",
			),
			"background" to mapOf(
				"type" to "boolean",
				"description" to
					"Keep the render running after this turn and report it when it finishes. " +
					"Implies wait=false. Asks the user first, because the report spends one " +
					"request they did not type. Use it for a render longer than the turn can " +
					"comfortably wait for; use wait=false plus comfy_job for anything else.",
			),
			"lora" to mapOf(
				"type" to "string",
				"description" to
					"A LoRA to apply for this call, from the server's own list (comfy_recipe " +
					"inspect shows them). It is inserted between the checkpoint and everything " +
					"that uses it, so any recipe takes one; a second call with another lora " +
					"stacks. Match the LoRA's base model to the checkpoint's family, or it will " +
					"do little.",
			),
			"lora_strength" to mapOf(
				"type" to "number",
				"description" to
					"LoRA weight for this call, -2..2, default 0.75. Style LoRAs usually want " +
					"0.6-0.9; above 1 they start to distort.",
			),
			"steps" to mapOf(
				"type" to "integer",
				"description" to
					"Sampler steps for this call, when the recipe binds a steps slot (the " +
					"shipped templates do). 20-30 is the useful range for SDXL-family models; " +
					"a recipe without the slot ignores it and the result says so.",
			),
			"cfg" to mapOf(
				"type" to "number",
				"description" to
					"Classifier-free guidance for this call, when the recipe binds a cfg slot. " +
					"Illustrious/NoobAI 4-6 (lower is what removes the glossy look), Pony 5-7, " +
					"photoreal 5-7. A recipe without the slot ignores it and says so.",
			),
			"checkpoint" to mapOf(
				"type" to "string",
				"description" to
					"Checkpoint for this call only, overriding the one in the recipe (the server " +
					"must have it; `comfy_recipe` inspect lists them). This is how to change style " +
					"or base model per image without writing a recipe: pick the model whose " +
					"prompt dialect and training match what the user asked for.",
			),
			"checkpoint2" to mapOf(
				"type" to "string",
				"description" to
					"For a two-stage recipe such as refine-2stage: the second stage's checkpoint, " +
					"i.e. the model that does the detail pass while the first composes. Ignored by " +
					"a recipe with a single checkpoint.",
			),
			"recipe" to mapOf(
				"type" to "string",
				"description" to
					"Which saved recipe to use. Omit only when the user has exactly one.",
			),
			"size" to mapOf(
				"type" to "string",
				"description" to
					"Output size such as 832*1216 (each side 256..2048). A recipe whose graph " +
					"has no width/height slot ignores it and says so in the result; an img2img " +
					"recipe always follows the input image's size.",
			),
			"seed" to mapOf(
				"type" to "integer",
				"description" to "Repeat a previous result. Omit for a random seed.",
			),
			"image" to mapOf(
				"type" to "string",
				"description" to
					"Workspace path of an input image, for an img2img or reference recipe " +
					"(one whose graph has a LoadImage node). Required when the recipe needs " +
					"one and refused otherwise. This is how to keep a character consistent: " +
					"reuse the same portrait every time.",
			),
			"path" to mapOf(
				"type" to "string",
				"description" to
					"Where to save it, relative to the workspace, e.g. art/fox.png. Omit for " +
					"generated/comfy/image-<time>-<n>.png. The suffix follows the image; an " +
					"existing file is refused, never overwritten.",
			),
			"count" to mapOf(
				"type" to "integer",
				"description" to
					"How many images, 1-${ComfyOutput.MAX_COUNT}. Each is a separate server job " +
					"and they queue one after another, so a batch takes that many times as long.",
			),
		),
		"required" to listOf("prompt"),
	)

	override suspend fun execute(arguments: JsonObject): ToolResult {
		val promptArg = arguments["prompt"]?.jsonPrimitive?.contentOrNull
			?.takeIf { it.isNotBlank() }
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

		// A prompt is required only where the graph has somewhere to put it: an
		// upscale recipe has no sampler, so demanding one would be noise.
		val prompt = promptArg ?: when {
			recipe.bindings.prompt != null ->
				return ToolResult("prompt is required for this recipe", isError = true)
			else -> ""
		}

		val sizeArgument = arguments["size"]?.jsonPrimitive?.contentOrNull
		val size = ComfyWorkflowBuilder.parseSize(sizeArgument)
			?: (recipe.defaultWidth to recipe.defaultHeight)
		// A graph with no width/height slot cannot use a size. Saying so beats a
		// result that quietly came back at whatever resolution the input image had.
		val sizeIgnored = !sizeArgument.isNullOrBlank() && recipe.bindings.width == null
		// The negative slot is filled per call, like the prompt. Wording is
		// base-model specific, so the caller may override it; otherwise the
		// generic quality list below is better than an empty slot.
		val negative = arguments["negative"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
		// The second region's prompt: only a two-region recipe has somewhere to put
		// it, and saying so is better than silently drawing one character.
		val prompt2 = arguments["prompt2"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
		if (prompt2 != null && recipe.bindings.prompt2 == null) {
			return ToolResult(
				"recipe \"${recipe.name}\" describes one region, so prompt2 has nowhere to go: " +
					"use duo-region (or a recipe that binds prompt2) for two characters.",
				isError = true,
			)
		}
		// A per-call checkpoint is checked against the server's own list before
		// anything is queued: an unknown name would otherwise fail deep inside the
		// server with a message that does not say which names exist.
		val checkpoint = arguments["checkpoint"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
		val secondCheckpoint = arguments["checkpoint2"]?.jsonPrimitive?.contentOrNull
			?.takeIf { it.isNotBlank() }
		if (checkpoint != null || secondCheckpoint != null) {
			val known = runCatching { client.checkpoints() }.getOrNull()
			if (known != null) {
				val missing = listOfNotNull(checkpoint, secondCheckpoint).firstOrNull { it !in known }
				if (missing != null) {
					return ToolResult(
						"the server has no checkpoint named \"$missing\"; it has: " +
							known.joinToString(", "),
						isError = true,
					)
				}
			}
		}
		// Sampler knobs, for a recipe that binds them: the log showed recipes being
		// re-saved three times just to try a different step count.
		val loraArg = arguments["lora"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
		val loraStrengthArg = arguments["lora_strength"]?.jsonPrimitive?.contentOrNull
			?.toDoubleOrNull()?.coerceIn(-2.0, 2.0) ?: 0.75
		if (loraArg != null) {
			val known = runCatching { client.loras() }.getOrNull()
			if (known != null && loraArg !in known) {
				return ToolResult(
					"the server has no LoRA named \"$loraArg\"; it has: " +
						known.ifEmpty { "(none installed)" },
					isError = true,
				)
			}
		}
		val stepsArg = arguments["steps"]?.jsonPrimitive?.contentOrNull?.toIntOrNull()
		val cfgArg = arguments["cfg"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()
		val stepsIgnored = stepsArg != null && recipe.bindings.steps == null
		val cfgIgnored = cfgArg != null && recipe.bindings.cfg == null
		val seed = arguments["seed"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
			?: ComfyRender.randomSeed()

		// The mask, for an inpaint recipe. The caller gives a rectangle in
		// normalised coordinates and the app draws the PNG: a model should not have
		// to author an image of a mask, and a hard-coded rectangle would make the
		// recipe a one-use file.
		val maskArgument = arguments["mask"]?.jsonPrimitive?.contentOrNull
			?.takeIf { it.isNotBlank() }
		val hasMaskSlot = recipe.bindings.mask != null
		if (maskArgument == null && hasMaskSlot) {
			return ToolResult(
				"recipe \"${recipe.name}\" repaints a region, so it needs mask=\"x,y,w,h\" " +
					"as fractions of the input image (for example \"0.2,0.45,0.6,0.5\"). " +
					"Everything outside that rectangle is untouched.",
				isError = true,
			)
		}
		if (maskArgument != null && !hasMaskSlot) {
			return ToolResult(
				"recipe \"${recipe.name}\" has no mask slot, so it cannot repaint a region: " +
					"use an inpaint recipe (LoadImageMask -> InpaintModelConditioning), or " +
					"have one written with comfy_recipe.",
				isError = true,
			)
		}

		// The input image, for an img2img or reference recipe. It is uploaded once
		// per call and reused by every render in it: the bytes are identical, and
		// `overwrite=true` would only write the same file again.
		val imageArgument = arguments["image"]?.jsonPrimitive?.contentOrNull
			?.takeIf { it.isNotBlank() }
		val hasImageSlot = recipe.bindings.image != null
		if (imageArgument != null && !hasImageSlot) {
			return ToolResult(
				"recipe \"${recipe.name}\" has no image input, so it cannot use one: an " +
					"img2img or reference recipe binds one (LoadImage -> VAEEncode or an " +
					"adapter). Use such a recipe, or have one written with comfy_recipe.",
				isError = true,
			)
		}
		if (imageArgument == null && hasImageSlot) {
			return ToolResult(
				"recipe \"${recipe.name}\" needs an input image: pass image=<workspace path> " +
					"(for example generated/comfy/1796647513986.png)",
				isError = true,
			)
		}
		val uploadedImage = imageArgument?.let { path ->
			val resolution = workspace.resolve(path)
			if (resolution !is SessionWorkspace.Resolution.Ok) {
				return ToolResult("the workspace refused the input image $path", isError = true)
			}
			val file = resolution.file
			if (!file.isFile) return ToolResult("there is no file at $path", isError = true)
			if (file.length() > maxInputBytes) {
				return ToolResult(
					"the input image is larger than ${maxInputBytes / (1024 * 1024)} MB",
					isError = true,
				)
			}
			val bytes = runCatching { file.readBytes() }.getOrElse {
				return ToolResult("could not read $path", isError = true)
			}
			runCatching { client.uploadImage(bytes, file.name) }.getOrElse {
				Diag.w("comfy", "input upload failed", it)
				return ToolResult(
					it.message ?: "the input image could not be uploaded",
					isError = true,
				)
			}
		}

		// Draw the mask the recipe repaints: white where the rectangle is, black
		// everywhere else. Uploaded like the input image, and reused by every
		// render in this call.
		val maskName = maskArgument?.let { raw ->
			val fractions = parseMask(raw)
				?: return ToolResult(
					"mask must be \"x,y,w,h\" with fractions between 0 and 1, e.g. " +
						"\"0.2,0.45,0.6,0.5\"; got \"$raw\"",
					isError = true,
				)
			runCatching { client.uploadImage(maskPng(fractions), "inhuman-mask.png") }.getOrElse {
				Diag.w("comfy", "mask upload failed", it)
				return ToolResult(it.message ?: "the mask could not be uploaded", isError = true)
			}
		}

		// wait=false: submit and return the handle. Nothing is written to the
		// workspace here -- comfy_job collect does that -- so a non-blocking call
		// cannot leave half a result behind.
		val waitForImage = arguments["wait"]?.jsonPrimitive?.contentOrNull
			?.toBooleanStrictOrNull() ?: true
		if (!waitForImage) {
			val submitted = runCatching {
				ComfyRender.submit(
					client = client,
					recipe = recipe,
					prompt = prompt,
					width = size.first,
					height = size.second,
					seed = seed,
					imageName = uploadedImage,
					negative = negative,
					checkpoint = checkpoint,
					secondCheckpoint = secondCheckpoint,
					maskName = maskName,
					prompt2 = prompt2,
				)
			}.getOrElse {
				Diag.w("comfy", "submit failed for ${recipe.name}", it)
				return ToolResult(it.message ?: "ComfyUI did not accept the job", isError = true)
			}
			val wantsBackground = arguments["background"]?.jsonPrimitive?.contentOrNull
				?.toBooleanStrictOrNull() == true
			val dao = jobs
			val registered = if (wantsBackground && dao != null && conversationId.isNotBlank()) {
				runCatching {
					dao.insert(
						com.inhuman.core.data.db.BackgroundJobEntity(
							id = submitted.promptId,
							conversationId = conversationId,
							kind = "comfy",
							path = arguments["path"]?.jsonPrimitive?.contentOrNull,
							summary = "${recipe.name}, seed $seed",
							// What the report needs. The fired turn still uses the
							// conversation's current tools; this only lets it say which
							// capability went missing.
							requires = "[\"comfy_job\"]",
							consented = 1,
							requestedAt = System.currentTimeMillis(),
						),
					)
					true
				}.getOrElse {
					Diag.w("comfy", "could not record background job ${submitted.promptId}", it)
					false
				}
			} else {
				false
			}
			val position = runCatching { client.queue()?.position(submitted.promptId) }.getOrNull()
			val where = when (position) {
				0 -> "running now"
				null -> "queued"
				else -> "queued at position $position"
			}
			return ToolResult.ok(
				"Submitted job ${submitted.promptId} ($where, recipe ${recipe.name}, seed $seed). " +
					"Nothing is saved yet: call comfy_job action=\"collect\" id=${submitted.promptId} and it " +
					"will wait for the render, then save the image. action=\"cancel\" drops it.",
			)
		}

		val rendered = runCatching {
			ComfyRender.run(
				client, recipe, prompt, size.first, size.second, seed, uploadedImage, negative,
				checkpoint = checkpoint, secondCheckpoint = secondCheckpoint, maskName = maskName,
			)
		}.getOrElse {
			Diag.w("comfy", "render failed for ${recipe.name}", it)
			return ToolResult(it.message ?: "ComfyUI did not finish", isError = true)
		}

		val extension = rendered.filename.substringAfterLast('.', "png").lowercase()
		val count = ComfyOutput.count(arguments["count"]?.jsonPrimitive?.contentOrNull?.toIntOrNull())
		val requestedPath = arguments["path"]?.jsonPrimitive?.contentOrNull
		val stamp = System.currentTimeMillis()
		val saved = mutableListOf<Triple<String, ComfyRenderResult, Long>>()
		val failures = mutableListOf<String>()

		for (index in 0 until count) {
			val useSeed = seed + index
			val image = if (index == 0) {
				rendered
			} else {
				runCatching {
					ComfyRender.run(
						client, recipe, prompt, size.first, size.second, useSeed, uploadedImage,
						negative, checkpoint = checkpoint, secondCheckpoint = secondCheckpoint,
						maskName = maskName,
					)
				}
					.getOrElse {
						failures += "image ${index + 1}: ${it.message}"
						continue
					}
			}
			val imageExtension = image.filename.substringAfterLast('.', extension).lowercase()
			val path = ComfyOutput.path(requestedPath, index, count, imageExtension, stamp)
			val resolution = workspace.resolve(path)
			if (resolution !is SessionWorkspace.Resolution.Ok) {
				failures += "image ${index + 1}: the workspace refused $path"
				continue
			}
			// Never overwrite: a generated image is the user's only copy of a
			// render, and replacing one because a name repeated is silent loss.
			if (resolution.file.exists()) {
				failures += "image ${index + 1}: $path already exists"
				continue
			}
			workspace.quotaRefusal(
				stagingBytes = 0,
				stagingFiles = 0,
				replacedBytes = 0,
				addsFiles = 1,
				newBytes = image.bytes.size.toLong(),
			)?.let {
				failures += "image ${index + 1}: $it"
				continue
			}
			resolution.file.parentFile?.mkdirs()
			resolution.file.writeBytes(image.bytes)
			saved += Triple(path, image, useSeed)
			Diag.i("comfy", "tool image recipe=${recipe.name} path=$path bytes=${image.bytes.size}")
		}

		if (saved.isEmpty()) {
			return ToolResult(
				failures.joinToString("; ").ifEmpty { "no image was produced" },
				isError = true,
			)
		}
		val lines = saved.joinToString("\n") { (path, image, imageSeed) ->
			val waited = buildString {
				if (image.queuedBehind > 0) append(", ${image.queuedBehind} ahead at submit")
				if (image.queueWaitSeconds >= 1.0) append(", queued ${image.queueWaitSeconds.toInt()} s")
			}
			"- $path (${image.width}×${image.height}, ${"%.1f".format(image.seconds)} s$waited, " +
				"recipe ${recipe.name}, seed $imageSeed) · show it with ![]($path)"
		}
		val partial = if (failures.isEmpty()) "" else "\nFailed: " + failures.joinToString("; ")
		val sizeNote = if (sizeIgnored) {
			"\nNote: recipe \"${recipe.name}\" has no width/height slot, so size was ignored; " +
				"its resolution follows the graph (an img2img recipe follows the input image). " +
				"Use a recipe that binds width/height for an exact size."
		} else {
			""
		}
		val knobNote = buildString {
			if (stepsIgnored) {
				append("\nNote: recipe \"${recipe.name}\" has no steps slot, so steps was ignored.")
			}
			if (cfgIgnored) {
				append("\nNote: recipe \"${recipe.name}\" has no cfg slot, so cfg was ignored.")
			}
			// The log shows nine single-image calls in eleven minutes, each of which
			// made the model re-read the whole transcript. `count` is the cheap way to
			// ask for variants, and this is where the model actually sees it.
			if (count == 1 && !hasImageSlot) {
				append(
					"\nTip: several similar images belong in ONE call with count=N " +
						"(each separate call re-reads this conversation); seeds are " +
						"consecutive, so they are genuine variants.",
				)
			}
		}
		return ToolResult.ok(
			"Generated ${saved.size} image(s):\n$lines$partial$sizeNote$knobNote",
		)
	}

	/**
	 * `"x,y,w,h"` as fractions of the image, or null when it is not that.
	 *
	 * Fractions rather than pixels because the caller has not seen the image's
	 * resolution: the agent says "the lower half" and the app does the arithmetic.
	 */
	private fun parseMask(raw: String): FloatArray? {
		val parts = raw.split(',', ';', ' ').map { it.trim() }.filter { it.isNotEmpty() }
		if (parts.size != 4) return null
		val values = parts.map { it.toFloatOrNull() ?: return null }
		if (values.any { it < 0f || it > 1f }) return null
		if (values[2] < 0.02f || values[3] < 0.02f) return null
		return FloatArray(4) { values[it] }
	}

	/**
	 * A black mask with a white rectangle: white is what gets repainted.
	 *
	 * Fixed 768 px is enough for a mask (the sampler resizes it to the latent) and
	 * keeps the upload tiny next to the image itself.
	 */
	private fun maskPng(fractions: FloatArray): ByteArray {
		val size = 768
		val bitmap = android.graphics.Bitmap.createBitmap(
			size,
			size,
			android.graphics.Bitmap.Config.ARGB_8888,
		)
		val canvas = android.graphics.Canvas(bitmap)
		canvas.drawColor(android.graphics.Color.BLACK)
		val left = (fractions[0] * size).toInt()
		val top = (fractions[1] * size).toInt()
		val right = ((fractions[0] + fractions[2]) * size).toInt().coerceAtMost(size)
		val bottom = ((fractions[1] + fractions[3]) * size).toInt().coerceAtMost(size)
		val paint = android.graphics.Paint().apply { color = android.graphics.Color.WHITE }
		canvas.drawRect(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat(), paint)
		val out = java.io.ByteArrayOutputStream()
		bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
		bitmap.recycle()
		return out.toByteArray()
	}
}
