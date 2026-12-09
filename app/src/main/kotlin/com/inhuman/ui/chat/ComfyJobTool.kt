package com.inhuman.ui.chat

import com.inhuman.core.ai.Tool
import com.inhuman.core.ai.ToolResult
import com.inhuman.core.ai.tools.ToolWait
import com.inhuman.core.ai.provider.comfy.ComfyCancelPlan
import com.inhuman.core.ai.provider.comfy.ComfyRun
import com.inhuman.core.ai.provider.comfy.ComfyUiClient
import com.inhuman.core.common.diag.Diag
import com.inhuman.core.files.SessionWorkspace
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * Watch, collect or cancel a render that was submitted without waiting.
 *
 * `comfy_image` with `wait=false` hands back a prompt id and returns; this is the
 * other half. The four verbs are the whole lifecycle:
 *
 * - `list` -- what the server is doing right now, with the ids a caller can act on;
 * - `status` -- is *this* id running, queued (and where), finished or failed;
 * - `collect` -- when it has finished, fetch the bytes and save them into the
 *   workspace under the ordinary rules, returning the path plus the `![]()` line
 *   that shows it;
 * - `cancel` -- remove it from the queue by id, or stop it if it is the one
 *   running. It never interrupts somebody else's job: `/interrupt` is global, so
 *   the decision is made against the server's own queue first.
 */
internal class ComfyJobTool(
	private val client: ComfyUiClient,
	private val workspace: SessionWorkspace,
) : Tool {

	override val name = "comfy_job"

	override val mutates = true

	override val description = """
		Inspect, collect or cancel a ComfyUI render started with `comfy_image` and
		`wait=false`. The prompt id that call returns is the handle for all three.

		- action "list": the server's queue right now (what runs, what waits), as ids.
		- action "status" id=...: running / queued at position N / finished (with the
		  file name) / failed (with the server's error) / unknown.
		- action "collect" id=...: if it finished, save the image into the workspace
		  and return its path. Pass `path` to choose the name; otherwise it lands in
		  generated/comfy/ like any other render. Collecting twice is refused rather
		  than overwriting the first file.
		- action "cancel" id=...: a **queued** job is removed by id; a **running** one
		  is stopped with the server's global interrupt, which is why this call checks
		  the queue first and never interrupts a job that is not that id.

		**Every action waits by default** (`timeout`, 180 s, max 300 s) and returns as soon
		as the job ends. Do not poll: one call covers the whole render. Pass `now=true`
		only when you want a single non-blocking peek.

		A job that has left the server's queue and is not in its history is gone:
		comfy does not keep a durable record, so collect before the server restarts.
	""".trimIndent()

	override val parameters: Map<String, Any?> = mapOf(
		"type" to "object",
		"properties" to mapOf(
			"action" to mapOf(
				"type" to "string",
				"enum" to listOf("list", "status", "wait", "collect", "cancel"),
				"description" to "What to do with the job.",
			),
			"id" to mapOf(
				"type" to "string",
				"description" to
					"The prompt id returned by comfy_image when it was called with " +
					"wait=false. Required for status, collect and cancel; ignored by list.",
			),
			"timeout" to mapOf(
				"type" to "integer",
				"description" to
					"Seconds to block for wait/collect, default 180, max 300. Do not poll: one " +
					"call blocks on the device until the render ends. A wait that runs out is " +
					"not a failure and its message says how far along the job is.",
			),
			"now" to mapOf(
				"type" to "boolean",
				"description" to
					"For collect: return immediately instead of waiting, if you only want to " +
					"check whether it is done. Default false -- collect waits.",
			),
			"path" to mapOf(
				"type" to "string",
				"description" to
					"For collect: where to save it, workspace-relative (e.g. art/fox.png). " +
					"Omit for generated/comfy/image-<time>.png. An existing file is refused.",
			),
		),
		"required" to listOf("action"),
	)

	override suspend fun execute(arguments: JsonObject): ToolResult {
		val action = arguments["action"]?.jsonPrimitive?.contentOrNull
			?.trim()?.lowercase()
			?: return ToolResult("action is required: list, status, collect or cancel", isError = true)
		val id = arguments["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }

		if (action == "list") {
			val queue = client.queue()
				?: return ToolResult("the server did not answer /queue", isError = true)
			if (queue.isEmpty) return ToolResult.ok("The server is idle: nothing running, nothing queued.")
			return ToolResult.ok(
				buildString {
					append("Server queue:\n")
					append("- running: ")
					append(queue.running.joinToString(", ").ifEmpty { "nothing" })
					append("\n- pending: ")
					append(
						queue.pending.mapIndexed { index, item -> "${index + 1}) $item" }
							.joinToString(", ")
							.ifEmpty { "nothing" },
					)
				},
			)
		}

		if (id == null) return ToolResult("id is required for $action", isError = true)

		if (action == "cancel") {
			return when (client.cancel(id)) {
				ComfyCancelPlan.DeleteQueued ->
					ToolResult.ok("Removed $id from the queue; it will not start.")
				ComfyCancelPlan.InterruptRunning ->
					ToolResult.ok("Interrupted $id while it was running.")
				ComfyCancelPlan.NotFound ->
					ToolResult(
						"$id is neither queued nor running, so nothing was cancelled. " +
							"Use action=\"list\" to see the ids that are.",
						isError = true,
					)
			}
		}

		if (action !in setOf("status", "wait", "collect")) {
			return ToolResult(
				"unknown action \"$action\"; use list, status, wait, collect or cancel",
				isError = true,
			)
		}

		// **Every** action waits unless `now=true`, including `status`.
		//
		// The first version left `status` as a peek and asked the model to use `wait`
		// instead. The uploaded conversation shows what that produced: 96 `status`
		// calls on one render, all answered "is running now", with `wait` never used
		// once. Asking a model to change its verb does not work; changing what that
		// verb does turns the same habit into one long call.
		val blocking = arguments["now"]?.jsonPrimitive?.contentOrNull
			?.toBooleanStrictOrNull() != true
		val timeoutSeconds = ToolWait.seconds(
			arguments["timeout"]?.jsonPrimitive?.contentOrNull?.toIntOrNull(),
		)
		val run = if (blocking) awaitJob(id, timeoutSeconds) else client.run(id)

		return when (run) {
			is ComfyRun.Completed -> {
				val image = run.images.firstOrNull()
					?: return ToolResult("$id finished without an image", isError = true)
				if (action == "status" || action == "wait") {
					return ToolResult.ok(
						"$id finished: ${image.filename}." +
							if (action == "status") " Collect it to save a copy." else "",
					)
				}
				collect(id, image, arguments["path"]?.jsonPrimitive?.contentOrNull)
			}
			is ComfyRun.Failed -> ToolResult("$id failed on the server: ${run.message}", isError = true)
			ComfyRun.Pending -> {
				val position = runCatching { client.queue()?.position(id) }.getOrNull()
				if (blocking) {
					// Not an error: the render is fine, it is just slower than the wait.
					ToolResult.ok(ToolWait.timeoutMessage(id, timeoutSeconds, waitDetail(position)))
				} else {
					ToolResult.ok(
						when {
							position == 0 -> "$id is running now."
							position != null -> "$id is queued at position $position."
							else -> "$id is not in the queue and has not finished: the server may " +
								"have been restarted, or it is between queues."
						},
					)
				}
			}
		}
	}

	/**
	 * Poll the server ourselves until the job ends or [timeoutSeconds] passes.
	 *
	 * The polling is cheap and local: one small GET every 1.5 s, on the device's own
	 * connection, costing nothing in the turn's budget -- which is the whole point.
	 */
	private suspend fun awaitJob(id: String, timeoutSeconds: Int): ComfyRun =
		ToolWait.until(
			timeoutSeconds = timeoutSeconds,
			probe = { client.run(id) },
			done = { it !is ComfyRun.Pending },
		)

	/** Where the job stands, in words the caller can act on. */
	private fun waitDetail(position: Int?): String = when (position) {
		0 -> "it is the job on the GPU now, so this render is simply long"
		null -> "it has left the queue without finishing, which usually means the server restarted"
		else -> "it is still queued at position $position"
	}

	/** Fetch a finished job's bytes and save them, refusing to overwrite. */
	private suspend fun collect(
		id: String,
		image: com.inhuman.core.ai.provider.comfy.ComfyImage,
		requestedPath: String?,
	): ToolResult {
		val bytes = runCatching { client.image(image) }.getOrElse {
			Diag.w("comfy", "collect fetch failed for $id", it)
			return ToolResult(it.message ?: "the image could not be downloaded", isError = true)
		}
		val extension = image.filename.substringAfterLast('.', "png").lowercase()
		val path = ComfyOutput.path(requestedPath, 0, 1, extension, System.currentTimeMillis())
		val resolution = workspace.resolve(path)
		if (resolution !is SessionWorkspace.Resolution.Ok) {
			return ToolResult("the workspace refused $path", isError = true)
		}
		if (resolution.file.exists()) {
			return ToolResult("$path already exists; pick another name", isError = true)
		}
		workspace.quotaRefusal(
			stagingBytes = 0,
			stagingFiles = 0,
			replacedBytes = 0,
			addsFiles = 1,
			newBytes = bytes.size.toLong(),
		)?.let { return ToolResult(it, isError = true) }
		resolution.file.parentFile?.mkdirs()
		runCatching { resolution.file.writeBytes(bytes) }.getOrElse {
			return ToolResult(it.message ?: "could not write $path", isError = true)
		}
		Diag.i("comfy", "collected job=$id path=$path bytes=${bytes.size}")
		return ToolResult.ok(
			"Saved $path (job $id, server file ${image.filename}) · show it with ![]($path)",
		)
	}
}
