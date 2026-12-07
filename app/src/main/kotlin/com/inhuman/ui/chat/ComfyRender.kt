package com.inhuman.ui.chat

import com.inhuman.core.ai.provider.comfy.ComfyRecipe
import com.inhuman.core.ai.provider.comfy.ComfyRun
import com.inhuman.core.ai.provider.comfy.ComfyUiClient
import com.inhuman.core.ai.provider.comfy.ComfyUiException
import com.inhuman.core.ai.provider.comfy.ComfyWorkflowBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** What one render produced, before it becomes a file. */
data class ComfyRenderResult(
	val bytes: ByteArray,
	val filename: String,
	val seconds: Double,
	/** How many jobs were already queued when this one was submitted. */
	val queuedBehind: Int,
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

	suspend fun run(
		client: ComfyUiClient,
		recipe: ComfyRecipe,
		prompt: String,
		width: Int,
		height: Int,
		seed: Long,
	): ComfyRenderResult {
		val problems = client.validate(recipe)
		if (problems.isNotEmpty()) {
			throw ComfyUiException("this recipe cannot run on that server: " + problems.joinToString("; "))
		}
		val workflow = ComfyWorkflowBuilder.build(
			recipe = recipe,
			prompt = prompt,
			width = width,
			height = height,
			seed = seed,
			filenamePrefix = "comfy/${System.currentTimeMillis()}",
		)
		val started = System.currentTimeMillis()
		val queuedBehind = runCatching { client.queueDepth() }.getOrNull() ?: 0
		val submitted = client.submit(workflow)
		val image = try {
			await(client, submitted.promptId, started)
		} catch (cancel: CancellationException) {
			// Stopping must not leave the GPU working on an image nobody will
			// read. `/interrupt` is global, so it is only safe when this job is
			// the one running.
			if (queuedBehind <= 1) runCatching { client.interrupt() }
			throw cancel
		}
		val bytes = client.image(image)
		return ComfyRenderResult(
			bytes = bytes,
			filename = image.filename,
			seconds = (System.currentTimeMillis() - started) / 1000.0,
			queuedBehind = queuedBehind,
			width = width,
			height = height,
			seed = seed,
		)
	}

	/** Poll until the job finishes, fails, or the budget runs out. */
	private suspend fun await(
		client: ComfyUiClient,
		promptId: String,
		started: Long,
	): com.inhuman.core.ai.provider.comfy.ComfyImage {
		val deadline = started + TIMEOUT_MS
		while (System.currentTimeMillis() < deadline) {
			when (val run = client.run(promptId)) {
				is ComfyRun.Completed -> return run.images.first()
				is ComfyRun.Failed -> throw ComfyUiException(run.message)
				ComfyRun.Pending -> delay(700)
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
