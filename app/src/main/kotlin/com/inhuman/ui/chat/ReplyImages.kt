package com.inhuman.ui.chat

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import com.inhuman.core.common.diag.Diag
import com.inhuman.ui.common.workspaceFileUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Inline images in a reply, loaded from the conversation's workspace.
 *
 * A reply can name one of its own files with ordinary Markdown:
 * `![](generated/comfy/1720000000000.png)`. Only a **workspace-relative image
 * path** is ever loaded -- no scheme, no `..`, a known suffix -- so a reply that
 * writes `![](https://example.com/x.png)` still renders as a link and the
 * transcript never fetches anything (`docs/03-ai-provider.md`: the agent has no
 * network, and an answer must not become one). The bytes go through the
 * `DocumentsProvider` URI, the same door the Files screen and the audio player
 * use, so this adds no new file path.
 *
 * Decoding is bounded: at most [MAX_IMAGES] per reply, downsampled to
 * [MAX_DIMENSION], because a reply is a message and not a gallery.
 */
internal object ReplyImages {

	/**
	 * How many images one reply may draw.
	 *
	 * Four was chosen when this drew a single generated picture. A reply that
	 * lists a batch (`![](a.png)` on eleven lines, which the model writes when
	 * the user asks for eleven) then showed four and *silently* dropped the
	 * rest -- the user sees "the images are missing", which is exactly what
	 * happened. Twelve covers a batch of three calls without turning a transcript
	 * into a gallery, and anything beyond it is reported rather than hidden.
	 */
	const val MAX_IMAGES = 12
	const val MAX_DIMENSION = 900

	private val LINK = Regex("""!\[[^\]]*]\(\s*([^)\s]+)\s*\)""")
	private val EXTENSIONS = setOf("png", "jpg", "jpeg", "webp", "gif")

	/** Every workspace-relative image path named by `![](…)` in [text], in order. */
	fun allPaths(text: String): List<String> = LINK.findAll(text)
		.map { it.groupValues[1] }
		.filter { isWorkspaceImage(it) }
		.distinct()
		.toList()

	/** The ones that will be drawn: [allPaths], capped at [MAX_IMAGES]. */
	fun paths(text: String): List<String> = allPaths(text).take(MAX_IMAGES)

	/** How many named images this reply has that will not be drawn inline. */
	fun omitted(text: String): Int = (allPaths(text).size - MAX_IMAGES).coerceAtLeast(0)

	/** Whether [path] is something this app will draw from the workspace. */
	fun isWorkspaceImage(path: String): Boolean {
		if (path.isEmpty() || path.length > 240) return false
		if (path.startsWith("/") || path.startsWith("..")) return false
		if (path.contains("://") || path.startsWith("data:")) return false
		val name = path.substringBefore('?').substringAfterLast('/')
		return name.substringAfterLast('.', "").lowercase() in EXTENSIONS
	}

	/** The first workspace image a tool's result text mentions, if any. */
	fun pathInResult(text: String): String? =
		Regex("""(generated/[\w./-]+\.(?:png|jpg|jpeg|webp|gif))""")
			.find(text)
			?.groupValues
			?.get(1)
			?.takeIf { isWorkspaceImage(it) }
}

/**
 * The images one reply names, decoded once per text.
 *
 * A missing file or an undecodable one is silently absent: the Markdown link
 * stays as text, which is exactly what a broken image link should look like.
 * Diagnostics record the failure without the path (a path can carry a title).
 */
@Composable
internal fun rememberReplyImages(workspaceId: String?, text: String): Map<String, ImageBitmap> {
	val context = LocalContext.current
	val paths = remember(text) { ReplyImages.paths(text) }
	var images by remember(workspaceId, text) {
		mutableStateOf<Map<String, ImageBitmap>>(emptyMap())
	}
	LaunchedEffect(workspaceId, text) {
		if (workspaceId == null || paths.isEmpty()) {
			images = emptyMap()
			return@LaunchedEffect
		}
		images = withContext(Dispatchers.IO) {
			paths.mapNotNull { path ->
				loadWorkspaceImage(context, workspaceId, path)?.let { path to it }
			}.toMap()
		}
	}
	return images
}

/** One workspace image, decoded with the same bounds as the inline copy. */
internal fun loadWorkspaceImage(
	context: Context,
	workspaceId: String,
	path: String,
): ImageBitmap? {
	val uri = workspaceFileUri(context, workspaceId, path)
	val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
	runCatching {
		context.contentResolver.openInputStream(uri)?.use {
			BitmapFactory.decodeStream(it, null, bounds)
		}
	}.onFailure { Diag.w("image", "inline image could not be read") }
	if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
	var sample = 1
	while (maxOf(bounds.outWidth, bounds.outHeight) / sample > ReplyImages.MAX_DIMENSION) {
		sample *= 2
	}
	val options = BitmapFactory.Options().apply { inSampleSize = sample }
	return runCatching {
		context.contentResolver.openInputStream(uri)?.use {
			BitmapFactory.decodeStream(it, null, options)
		}?.asImageBitmap()
	}.onFailure { Diag.w("image", "inline image could not be decoded") }.getOrNull()
}
