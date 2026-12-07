package com.inhuman.ui.chat

import com.inhuman.core.ai.Tool
import com.inhuman.core.ai.ToolResult
import com.inhuman.core.common.diag.Diag
import com.inhuman.core.files.SessionWorkspace
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * Look at one image in the workspace.
 *
 * This closes the loop the image tools left open: the agent could generate a
 * picture and then knew nothing about it except a path, so "is this what the
 * user asked for?" was a question only the user could answer -- the agent as a
 * sensor in someone else's head. With this, it can look, judge, and correct.
 *
 * **Where the picture goes.** Not in the tool result: `ToolResult` is text-only
 * by design (a tool result is a string in every wire format and in the
 * transcript). The host reads the file after a successful call and hands it to
 * the model with the next round's request, which is why this result says
 * "attached for your next round" rather than describing the image. It is one
 * round of latency, and no persistent row: the bytes are not part of the
 * transcript, so a conversation that looked at twenty images does not carry
 * them forever.
 *
 * **What it costs.** The bytes leave the device with the next request, to the
 * model provider the user configured. That is the disclosure the Settings
 * switch states, and why the tool is off unless the user turns it on and the
 * model they chose actually accepts images.
 */
class ViewImageTool(private val workspace: SessionWorkspace) : Tool {

	override val name = "view_image"

	override val mutates = false

	private val extensions = setOf("png", "jpg", "jpeg", "webp", "gif")

	/** One attached image, sized so a screenshot does not become a megabyte bill. */
	private val maxBytes = 12L * 1024 * 1024

	override val description = """
		Look at one image file in the workspace. Use it after generating an image
		to check the result, before describing a picture the user asked about, or
		to read a screenshot they put in the workspace.

		The image is attached to the conversation for your NEXT round: this
		result only confirms the file was attached, so do not describe the picture
		in the same message -- look, then answer. One image per call; call it again
		for another. Only workspace image files (.png .jpg .jpeg .webp .gif) up to
		12 MB, and the bytes are sent to your model provider with the next request.
	""".trimIndent()

	override val parameters: Map<String, Any?> = mapOf(
		"type" to "object",
		"properties" to mapOf(
			"path" to mapOf(
				"type" to "string",
				"description" to "Workspace-relative image path, e.g. generated/comfy/1796000000.png",
			),
		),
		"required" to listOf("path"),
	)

	override suspend fun execute(arguments: JsonObject): ToolResult {
		val path = arguments["path"]?.jsonPrimitive?.contentOrNull
			?.trim()
			?.takeIf { it.isNotEmpty() }
			?: return ToolResult("path is required", isError = true)
		val resolution = workspace.resolve(path)
		if (resolution !is SessionWorkspace.Resolution.Ok) {
			return ToolResult("the workspace refused $path", isError = true)
		}
		val file = resolution.file
		if (!file.isFile) return ToolResult("there is no file at $path", isError = true)
		if (file.extension.lowercase() !in extensions) {
			return ToolResult(
				"$path is not an image this can attach (" + extensions.joinToString(", ") + ")",
				isError = true,
			)
		}
		if (file.length() > maxBytes) {
			return ToolResult(
				"$path is larger than ${maxBytes / (1024 * 1024)} MB and cannot be attached",
				isError = true,
			)
		}
		Diag.i("vision", "attached path=$path bytes=${file.length()}")
		return ToolResult.ok(
			"Attached $path (${file.length() / 1024} KB) for your next round: you will see it " +
				"there, not in this message. Answer after you have looked.",
		)
	}
}
