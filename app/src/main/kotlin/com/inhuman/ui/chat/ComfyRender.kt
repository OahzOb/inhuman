package com.inhuman.ui.chat

import com.inhuman.core.ai.provider.comfy.ComfyRecipe
import com.inhuman.core.ai.provider.comfy.ComfyRecipeModels
import com.inhuman.core.common.diag.Diag
import com.inhuman.core.ai.provider.comfy.ComfyRun
import com.inhuman.core.ai.provider.comfy.ComfySubmit
import com.inhuman.core.ai.provider.comfy.ComfyProgress
import com.inhuman.core.ai.provider.comfy.ComfyUiClient
import com.inhuman.core.ai.provider.comfy.ComfyUiException
import com.inhuman.core.ai.provider.comfy.ComfyWorkflowBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay

/** What one render produced, before it becomes a file. */
data class ComfyRenderResult(
	val bytes: ByteArray,
	val filename: String,
	val seconds: Double,
	/** How many jobs were already queued when this one was submitted. */
	val queuedBehind: Int,
	/**
	 * How long this job sat in the queue before the server started it.
	 *
	 * Separate from [seconds] because the two answer different questions: an
	 * 84-second render that waited 60 of them behind another image is not a slow
	 * model, and the log has one of those with `queuedBehind = 0` (the queue
	 * filled up after submission).
	 */
	val queueWaitSeconds: Double = 0.0,
	val width: Int,
	val height: Int,
	val seed: Long,
)

/**
 * One render: validate, build, submit, wait, fetch.
 *
 * The single pipeline behind both callers -- the `comfy_image` tool and the
 * chat menu's manual render. They differ only in who asked and where the bytes
 * go, so keeping one copy is what stops "works from the agent but not by hand"
 * from ever being a bug. Nothing here writes a file.
 */
object ComfyRender {

	/** The whole job's budget, including waiting behind someone else's image. */
	const val TIMEOUT_MS: Long = 300_000

	/**
	 * Build and submit the graph without waiting for it.
	 *
	 * This is what a non-blocking call needs: the prompt id comes back at once and
	 * the caller can poll `ComfyUiClient.queue()` / `run(id)` or cancel it. The
	 * blocking [run] is this plus the wait, so both share one builder.
	 */
	suspend fun submit(
		client: ComfyUiClient,
		recipe: ComfyRecipe,
		prompt: String,
		width: Int,
		height: Int,
		seed: Long,
		imageName: String? = null,
		negative: String? = null,
		checkpoint: String? = null,
		secondCheckpoint: String? = null,
		maskName: String? = null,
		prompt2: String? = null,
	): ComfySubmit {
		val problems = client.validate(recipe)
		if (problems.isNotEmpty()) {
			throw ComfyUiException(
				"this recipe cannot run on that server: " + problems.joinToString("; "),
			)
		}
		val workflow = ComfyWorkflowBuilder.build(
			recipe = recipe,
			prompt = prompt,
			width = width,
			height = height,
			seed = seed,
			negative = negative ?: ComfyWorkflowBuilder.DEFAULT_NEGATIVE,
			uploadedImage = imageName,
			checkpoint = checkpoint,
			secondCheckpoint = secondCheckpoint,
			uploadedMask = maskName,
			prompt2 = prompt2,
			filenamePrefix = "comfy/${System.currentTimeMillis()}",
		)
		return client.submit(workflow)
	}

	suspend fun run(
		client: ComfyUiClient,
		recipe: ComfyRecipe,
		prompt: String,
		width: Int,
		height: Int,
		seed: Long,
		/** The server-side name of an uploaded input image, when the recipe has one. */
		imageName: String? = null,
		/**
		 * What to keep out of the picture.
		 *
		 * A negative prompt is not decoration: on SDXL-family models it is where
		 * "bad anatomy, extra digits, watermark" and the danbooru quality tags
		 * live, and leaving the slot empty is one of the cheapest quality losses
		 * there is. The caller may pass its own (per-base-model wording is not
		 * interchangeable); otherwise [ComfyWorkflowBuilder.DEFAULT_NEGATIVE]
		 * fills the slot the same way a prompt fills the positive one.
		 */
		negative: String? = null,
		/** A checkpoint for this call only, and the second stage's when the graph has one. */
		checkpoint: String? = null,
		secondCheckpoint: String? = null,
		/** The server-side name of an uploaded mask image, for an inpaint recipe. */
		maskName: String? = null,
		/** The second region's prompt, for a two-region recipe. */
		prompt2: String? = null,
		/** Called as the server reports queue position and sampler steps. */
		onProgress: ((ComfyProgress) -> Unit)? = null,
		/** Internal: set on the single automatic retry after a blank frame. */
		retried: Boolean = false,
	): ComfyRenderResult {
		// The shape is legal; the files may still not exist there. Checked before
		// the job is queued, because the server's own complaint arrives after the
		// wait and never lists what it does have.
		missingModels(client, recipe)?.let { throw ComfyUiException(it) }
		val started = System.currentTimeMillis()
		val queuedBehind = runCatching { client.queueDepth() }.getOrNull() ?: 0
		if (queuedBehind > 0) {
			onProgress?.invoke(ComfyProgress(ComfyProgress.Phase.Queued, value = queuedBehind))
		}
		// One builder for both paths: waiting and not-waiting must submit exactly
		// the same graph, or a collected job would differ from a waited one.
		val submitted = submit(
			client = client,
			recipe = recipe,
			prompt = prompt,
			width = width,
			height = height,
			seed = seed,
			imageName = imageName,
			negative = negative,
			checkpoint = checkpoint,
			secondCheckpoint = secondCheckpoint,
			maskName = maskName,
			prompt2 = prompt2,
		)
		val (image, queuedMs) = try {
			coroutineScope {
				val watcher = onProgress?.let { listen ->
					launch {
						// Progress is decoration: a dead socket must not fail a job
						// that is going to finish and be read over HTTP.
						runCatching { client.progress(submitted.promptId).collect(listen) }
					}
				}
				try {
					await(client, submitted.promptId, started, onProgress)
				} finally {
					watcher?.cancel()
				}
			}
		} catch (cancel: CancellationException) {
			// Stopping must not leave the GPU working on an image nobody will
			// read. `/interrupt` is global, so it is only safe when this job is
			// the one running.
			if (queuedBehind <= 1) runCatching { client.interrupt() }
			throw cancel
		}
		val bytes = client.image(image)
		// A cold server occasionally returns an all-black frame for the first
		// render after a model load; the same parameters on a warm model produce a
		// normal image (verified on the author's machine: identical graph, 4 KB
		// black frame cold, a full image warm). Saving that as the user's picture
		// is the worst possible outcome, so one retry is spent before believing it.
		if (!retried && isBlankFrame(bytes)) {
			Diag.w("comfy", "blank frame from the server; retrying once recipe=${recipe.name}")
			return run(
				client = client,
				recipe = recipe,
				prompt = prompt,
				width = width,
				height = height,
				seed = seed,
				imageName = imageName,
				negative = negative,
				checkpoint = checkpoint,
				secondCheckpoint = secondCheckpoint,
				maskName = maskName,
				onProgress = onProgress,
				retried = true,
			)
		}
		return ComfyRenderResult(
			bytes = bytes,
			filename = image.filename,
			seconds = (System.currentTimeMillis() - started) / 1000.0,
			queuedBehind = queuedBehind,
			queueWaitSeconds = queuedMs / 1000.0,
			width = width,
			height = height,
			seed = seed,
		)
	}

	/**
	 * True when the decoded picture is essentially one dark colour.
	 *
	 * Sampling a grid instead of every pixel keeps this cheap next to the render
	 * it is judging, and a real picture never has all of its samples below ~6%.
	 */
	private fun isBlankFrame(bytes: ByteArray): Boolean {
		val options = android.graphics.BitmapFactory.Options().apply { inSampleSize = 8 }
		val bitmap = runCatching {
			android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
		}.getOrNull() ?: return false
		var dark = 0
		var total = 0
		val stepX = (bitmap.width / 16).coerceAtLeast(1)
		val stepY = (bitmap.height / 16).coerceAtLeast(1)
		var y = 0
		while (y < bitmap.height) {
			var x = 0
			while (x < bitmap.width) {
				val pixel = bitmap.getPixel(x, y)
				val luma = (android.graphics.Color.red(pixel) * 299 +
					android.graphics.Color.green(pixel) * 587 +
					android.graphics.Color.blue(pixel) * 114) / 1000
				if (luma < 16) dark++
				total++
				x += stepX
			}
			y += stepY
		}
		bitmap.recycle()
		return total > 0 && dark == total
	}

	/**
	 * The first model file this recipe names that the server does not have, or
	 * null when everything resolves.
	 *
	 * One round trip per list, and only for the kinds the recipe actually uses:
	 * most renders name a checkpoint and nothing else. A list that cannot be read
	 * is skipped rather than treated as empty -- a server that is down should not
	 * be reported as "it has 0 files".
	 */
	private suspend fun missingModels(client: ComfyUiClient, recipe: ComfyRecipe): String? {
		val references = ComfyRecipeModels.references(recipe.workflow)
		if (references.isEmpty()) return null
		val lists = mutableMapOf<ComfyRecipeModels.Kind, List<String>>()
		for (kind in references.map { it.kind }.distinct()) {
			val list = runCatching {
				when (kind) {
					ComfyRecipeModels.Kind.Checkpoint -> client.checkpoints()
					ComfyRecipeModels.Kind.UpscaleModel -> client.upscaleModels()
					ComfyRecipeModels.Kind.Lora -> client.loras()
				}
			}.getOrNull() ?: continue
			lists[kind] = list
		}
		for (reference in references) {
			val list = lists[reference.kind] ?: continue
			if (reference.value in list) continue
			val available = list.take(8).joinToString(", ")
			val more = if (list.size > 8) ", …" else ""
			return "the server has no ${reference.value} (" +
				"${reference.kind.name.lowercase()}): it has ${list.size} file(s)" +
				if (available.isEmpty()) "" else ": $available$more"
		}
		return null
	}

	/** Poll until the job finishes, fails, or the budget runs out. */
	private suspend fun await(
		client: ComfyUiClient,
		promptId: String,
		started: Long,
		onProgress: ((ComfyProgress) -> Unit)? = null,
	): Pair<com.inhuman.core.ai.provider.comfy.ComfyImage, Long> {
		val deadline = started + TIMEOUT_MS
		var tick = 0
		// Set while the server still lists this job as waiting; the last value is
		// how long it waited before it started sampling.
		var queuedMs = 0L
		while (System.currentTimeMillis() < deadline) {
			when (val run = client.run(promptId)) {
				is ComfyRun.Completed -> return run.images.first() to queuedMs
				is ComfyRun.Failed -> throw ComfyUiException(run.message)
				ComfyRun.Pending -> {
					// Sampler steps arrive over the websocket; the queue position does
					// not. Emitting it here is what keeps a queued render from looking
					// frozen when the socket never delivers a frame at all -- and it is
					// one small GET every third tick, not every tick.
					if (onProgress != null && tick % 3 == 0) {
						val position = runCatching { client.queue()?.position(promptId) }.getOrNull()
						if (position != null && position > 0) {
							onProgress.invoke(ComfyProgress(ComfyProgress.Phase.Queued, value = position))
						}
					}
					tick++
					delay(700)
				}
			}
		}
		throw ComfyUiException(
			"the image did not finish within ${TIMEOUT_MS / 1000} s; " +
				"it may still be in the server's queue",
		)
	}

	/** A seed any caller can use when the user (or the model) names none. */
	fun randomSeed(): Long = kotlin.math.abs(System.nanoTime() % 2_000_000_000L)
}

/**
 * Where generated images go, and what they are called.
 *
 * A caller may name the path (the model already names paths for every file tool,
 * so withholding it here was an inconsistency), and a batch is several images
 * from one call. The rules are small enough to pin in a test and they are the
 * part a caller can get wrong: a missing suffix, a name that already exists, or
 * a count outside what the render budget allows.
 */
object ComfyOutput {

	const val DEFAULT_DIRECTORY = "generated/comfy"

	/** One call may ask for this many images; each is a separate server job. */
	const val MAX_COUNT = 4

	private val EXTENSIONS = setOf("png", "jpg", "jpeg", "webp")

	fun count(requested: Int?): Int = (requested ?: 1).coerceIn(1, MAX_COUNT)

	/**
	 * The workspace-relative path for image [index] of [count].
	 *
	 * Omitted: `generated/comfy/image-<stamp>-<n>.<ext>`, the shape every earlier
	 * build wrote. Given: the requested path with the image suffix enforced and,
	 * for a batch, `-<n>` inserted before it, so a four-image call cannot
	 * overwrite itself.
	 */
	fun path(
		requested: String?,
		index: Int,
		count: Int,
		extension: String,
		stamp: Long,
	): String {
		val raw = extension.lowercase().removePrefix(".").ifBlank { "png" }
		// A renderer that reports something this app cannot show still produces a
		// file the image loader can open, so an unknown suffix becomes png rather
		// than a name nothing will draw.
		val ext = raw.takeIf { it in EXTENSIONS } ?: "png"
		val base = requested?.trim()?.trimStart('/')?.takeIf { it.isNotEmpty() }
		if (base == null) {
			return "$DEFAULT_DIRECTORY/image-$stamp-${index + 1}.$ext"
		}
		// A name the caller typed with another image suffix is renamed, not
		// double-suffixed: "art/fox.png" asked for as webp is "art/fox.webp".
		val stem = if (base.substringAfterLast('.', "").lowercase() in EXTENSIONS) {
			base.substringBeforeLast('.')
		} else {
			base
		}
		val named = "$stem.$ext"
		if (count <= 1) return named
		val batchStem = named.substringBeforeLast('.')
		val batchSuffix = named.substringAfterLast('.')
		return "$batchStem-${index + 1}.$batchSuffix"
	}
}