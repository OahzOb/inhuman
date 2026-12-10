package com.inhuman.ui.chat

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.inhuman.core.ai.FinishReason
import com.inhuman.core.ai.ChatImage
import com.inhuman.core.ai.ChatMessage
import com.inhuman.core.ai.ChatProvider
import com.inhuman.core.ai.ChatRequest
import com.inhuman.core.ai.Role
import com.inhuman.core.ai.Tool
import com.inhuman.core.ai.ToolResult
import com.inhuman.core.ai.tools.ToolCatalog
import com.inhuman.core.common.diag.Diag
import com.inhuman.core.files.SessionWorkspace
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * Look at an image in the workspace with the conversation's own vision model.
 *
 * ## Why this exists
 *
 * The app can already send an image to a vision model (a PDF page, a scene preview),
 * and the user can attach one to a message. What it could not do is let the **agent**
 * look at a file it just produced: a ComfyUI render lived in the workspace and the
 * model could only read its path, its size and whatever `file_info` says. "Is this
 * image what the user asked for" was unanswerable, so every judgement about a render
 * was made blind.
 *
 * ## What it is not
 *
 * It is not a second file reader. `read_file` returns text; this returns what a vision
 * model says about a picture, and that costs one provider request per call. The image
 * is request payload: nothing is saved, nothing is cached, and the file stays the
 * source of truth.
 *
 * A large render is scaled down before sending (the model does not need 6688 pixels to
 * say whether the hands are wrong), and a `region` crops first, which is how "look at
 * the face" works without a second image tool.
 */
internal class ImageLookTool(
	private val workspace: SessionWorkspace,
	private val provider: ChatProvider,
	private val model: String,
	/** What the conversation's own turns send (`thinking` / effort). */
	private val reasoning: AuxiliaryReasoning,
	private val userId: String,
) : Tool {

	override val name: String = ToolCatalog.IMAGE_LOOK_TOOL

	override val description: String =
		"Look at an image in the workspace with the current vision model and answer a " +
			"question about it. Use this to check a render you just made (anatomy, faces, " +
			"text, style) or to look at a picture the user handed in. One provider request " +
			"per call; the image is scaled down and never saved. Optional `region` crops " +
			"to a fraction of the image first, e.g. \"0.3,0.1,0.4,0.4\" for the face."

	override val parameters: Map<String, Any?> = mapOf(
		"type" to "object",
		"properties" to mapOf(
			"path" to mapOf("type" to "string", "description" to "Workspace-relative image path."),
			"question" to mapOf(
				"type" to "string",
				"description" to
					"What to ask about it. Omit for a full description. Be concrete: " +
					"\"are the hands correct?\" beats \"is it good?\".",
			),
			"region" to mapOf(
				"type" to "string",
				"description" to
					"Crop first, as x,y,w,h fractions of the image (\"0.3,0.1,0.4,0.4\"). " +
					"Useful to inspect a face or a hand at full resolution.",
			),
		),
		"required" to listOf("path"),
	)

	override val mutates: Boolean = false

	override suspend fun execute(arguments: JsonObject): ToolResult = try {
		val path = arguments["path"]?.jsonPrimitive?.contentOrNull
			?.takeIf { it.isNotBlank() }
			?: return ToolResult("path is required", isError = true)
		val file = when (val resolved = workspace.resolve(path)) {
			is SessionWorkspace.Resolution.Ok -> resolved.file
			is SessionWorkspace.Resolution.Rejected -> return ToolResult(resolved.reason, isError = true)
		}
		if (!file.isFile) return ToolResult("no such file: $path", isError = true)
		val extension = file.name.substringAfterLast('.', "").lowercase()
		if (extension !in IMAGE_EXTENSIONS) {
			return ToolResult(
				"not an image: $path (this tool reads ${IMAGE_EXTENSIONS.joinToString(", ")})",
				isError = true,
			)
		}
		if (file.length() > MAX_BYTES) {
			return ToolResult(
				"$path is ${file.length()} bytes, over the $MAX_BYTES-byte limit for this tool",
				isError = true,
			)
		}
		val question = arguments["question"]?.jsonPrimitive?.contentOrNull
			?.takeIf { it.isNotBlank() }
			?: "Describe this image in detail."
		val region = arguments["region"]?.jsonPrimitive?.contentOrNull
			?.takeIf { it.isNotBlank() }
			?.let { com.inhuman.core.ai.tools.ImageRegion.parse(it) }
		if (arguments["region"]?.jsonPrimitive?.contentOrNull?.isNotBlank() == true && region == null) {
			return ToolResult(
				"region must be four fractions \"x,y,w,h\", e.g. \"0.3,0.1,0.4,0.4\"",
				isError = true,
			)
		}
		val jpeg = renderJpeg(file, region)
			?: return ToolResult("could not decode $path as an image", isError = true)
		Diag.i(
			"imagelook",
			"look path=${file.name} region=${region != null} jpeg=${jpeg.second} " +
				"bytes=${jpeg.first.size} model=${model.take(80)}",
		)
		val answer = withTimeoutOrNull(REQUEST_TIMEOUT_MS) {
			var first = ask(question, jpeg.first, jpeg.second, MAX_TOKENS, brief = false)
			// A conversational reasoning setting can spend the whole ceiling on
			// thinking before writing a word: the two reported failures were
			// 6,500+ characters of reasoning and an empty answer at 1,500 tokens.
			// Dictating "no thinking" here would be a second, invisible knob (see
			// AuxiliaryReasoning), so the retry keeps the conversation's setting
			// and raises the room instead, asking for a shorter answer.
			if (first.text.isBlank() && first.reasoningChars > 0 && first.finish == FinishReason.Length) {
				Diag.i(
					"imagelook",
					"reasoning filled the $MAX_TOKENS-token ceiling; retrying at $RETRY_MAX_TOKENS",
				)
				first = ask(question, jpeg.first, jpeg.second, RETRY_MAX_TOKENS, brief = true)
			}
			first
		} ?: return ToolResult("the vision request timed out", isError = true)
		answer.failure?.let {
			return ToolResult("vision request failed: $it", isError = true)
		}
		val text = answer.text.trim()
		if (text.isEmpty()) {
			return ToolResult(
				"the vision model returned no text (${answer.whyEmpty(MAX_TOKENS)}). The image " +
					"was ${jpeg.second}.",
				isError = true,
			)
		}
		ToolResult.ok(
			buildString {
				append(text)
				append("\n\n(")
				append("${file.name}, ${jpeg.second}")
				if (region != null) append(", cropped")
				append(", asked by $model)")
			},
		)
	} catch (cancelled: CancellationException) {
		throw cancelled
	} catch (failure: Exception) {
		Diag.w("imagelook", "decode or vision request failed: ${failure.javaClass.simpleName}")
		ToolResult("could not read $arguments: ${failure.message ?: "unknown error"}", isError = true)
	}

	private suspend fun ask(
		question: String,
		jpeg: ByteArray,
		dimensions: String,
		ceiling: Int,
		brief: Boolean,
	): AuxiliaryAnswer {
		val system = if (brief) {
			SYSTEM_PROMPT + " Answer directly and briefly; do not deliberate at length."
		} else {
			SYSTEM_PROMPT
		}
		val request = ChatRequest(
			model = model,
			messages = listOf(
				ChatMessage(Role.System, system),
				ChatMessage(
					role = Role.User,
					content = "The image is $dimensions.\n\n$question",
					images = listOf(ChatImage("image/jpeg", jpeg)),
				),
			),
			tools = emptyList(),
			maxTokens = ceiling,
			userId = userId,
		)
		return collectAuxiliary(provider, reasoning.applyTo(request), "imagelook")
	}

	/**
	 * Decode, crop and shrink into one bounded JPEG.
	 *
	 * Two passes on purpose: the bounds pass decides the sample factor so a 35 MB
	 * 6688×9776 render never becomes a 500 MB Bitmap, then the region is cut from the
	 * sampled bitmap. Returns the bytes and a human description of what was sent.
	 */
	private fun renderJpeg(file: java.io.File, region: com.inhuman.core.ai.tools.ImageRegion?): Pair<ByteArray, String>? {
		val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
		BitmapFactory.decodeFile(file.absolutePath, bounds)
		if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
		var sample = 1
		while (bounds.outWidth / (sample * 2) >= MAX_DIMENSION ||
			bounds.outHeight / (sample * 2) >= MAX_DIMENSION
		) {
			sample *= 2
		}
		val decoded = BitmapFactory.decodeFile(
			file.absolutePath,
			BitmapFactory.Options().apply { inSampleSize = sample },
		) ?: return null
		val cropped = if (region == null) {
			decoded
		} else {
			val x = (region.x * decoded.width).toInt().coerceIn(0, decoded.width - 1)
			val y = (region.y * decoded.height).toInt().coerceIn(0, decoded.height - 1)
			val w = (region.width * decoded.width).toInt().coerceIn(1, decoded.width - x)
			val h = (region.height * decoded.height).toInt().coerceIn(1, decoded.height - y)
			Bitmap.createBitmap(decoded, x, y, w, h)
		}
		val longest = maxOf(cropped.width, cropped.height)
		val scaled = if (longest > MAX_DIMENSION) {
			val factor = MAX_DIMENSION.toFloat() / longest
			Bitmap.createScaledBitmap(
				cropped,
				(cropped.width * factor).toInt().coerceAtLeast(1),
				(cropped.height * factor).toInt().coerceAtLeast(1),
				true,
			)
		} else {
			cropped
		}
		val out = ByteArrayOutputStream()
		scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
		val dimensions = "${scaled.width}x${scaled.height}"
		if (scaled !== decoded) scaled.recycle()
		if (cropped !== decoded) cropped.recycle()
		decoded.recycle()
		return out.toByteArray() to dimensions
	}



	companion object {

		/** What the camera and the renderer produce; anything else is not an image here. */
		private val IMAGE_EXTENSIONS = listOf("png", "jpg", "jpeg", "webp")

		/** The workspace accepts far more, but 40 MB of PNG is already a 4x upscale. */
		private const val MAX_BYTES = 40L * 1024 * 1024

		/** Long side sent to the model; enough for detail, cheap enough to be routine. */
		internal const val MAX_DIMENSION = 1_568

		private const val JPEG_QUALITY = 88

		private const val REQUEST_TIMEOUT_MS = 60_000L

		/**
		 * Room for both the conversation's reasoning and the answer.
		 *
		 * 1,500 was sized for the answer alone and lost twice to a model whose
		 * thinking ran to 6,500+ characters; the PDF page reader already asks for
		 * 8,000 and the scene preview for 16,384. The tool returns a paragraph,
		 * so the ceiling is headroom, not a target.
		 */
		internal const val MAX_TOKENS = 8_192

		/** One retry, used only when reasoning consumed the first ceiling. */
		internal const val RETRY_MAX_TOKENS = 16_384

		private const val SYSTEM_PROMPT =
			"You are looking at one image supplied by the user's own agent, inside their " +
				"own workspace. Answer the question about the image directly and concretely. " +
				"If the question asks about a defect (anatomy, hands, faces, text, artifacts), " +
				"say where it is in the frame and how sure you are; if the image does not show " +
				"what the question assumes, say that instead of guessing. Do not describe the " +
				"whole image unless asked to."
	}
}
