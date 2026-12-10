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
 * Decoding is bounded -- [MAX_IMAGES] per reply, downsampled to
 * [MAX_DIMENSION] and to [BATCH_DIMENSION] once a reply is a batch -- because a
 * reply is a message and not a gallery. The bound is *stated* when it bites
 * (`omitted`), never silent: a hidden cap reads as lost images.
 */
internal object ReplyImages {

	/**
	 * How many images one reply may draw.
	 *
	 * Four was chosen when this drew a single generated picture. A reply that
	 * lists a batch (`![](a.png)` on eleven lines, which the model writes when
	 * the user asks for eleven) then showed four and *silently* dropped the
	 * rest -- the user sees "the images are missing", which is exactly what
	 * happened. Forty covers several batches in one reply; beyond that the
	 * count is reported rather than hidden, and the batch dimension keeps the
	 * memory sane.
	 */
	const val MAX_IMAGES = 40
	/** Long side for a reply with a handful of images. */
	const val MAX_DIMENSION = 1200

	/**
	 * Long side once a reply carries a batch.
	 *
	 * Forty images at full size is a hundred megabytes of bitmaps inside one
	 * `LazyColumn` item, so a long reply decodes smaller instead of refusing to
	 * draw: the user asked for the batch, and a smaller inline copy that opens
	 * full size in the viewer is the useful trade.
	 */
	const val BATCH_DIMENSION = 720

	/** Above this many images the batch size applies. */
	const val BATCH_THRESHOLD = 16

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

	/** A reply split into prose and pictures, in document order. */
	sealed interface Segment {
		data class Prose(val text: String) : Segment
		data class Image(val path: String) : Segment
	}

	/**
	 * Split a reply so each picture becomes the app's own composable.
	 *
	 * The markdown library draws an image link as an inline placeholder and never
	 * called the `image` component slot this app supplied -- a 625 KB log across
	 * two releases contained zero traces of it -- so a tap could not be attached
	 * from inside the renderer. Splitting first puts every picture in our own
	 * `Image` with our own `clickable`, in the order the model wrote them.
	 *
	 * Only an image alone on its line is split out: one embedded mid-sentence
	 * stays prose, because splitting a paragraph would break the formatting
	 * around it.
	 */
	fun segments(text: String): List<Segment> {
		val parts = mutableListOf<Segment>()
		var cursor = 0
		for (match in LINK.findAll(text)) {
			val path = match.groupValues[1]
			if (!isWorkspaceImage(path)) continue
			val lineStart = text.lastIndexOf('\n', match.range.first).let { if (it < 0) 0 else it + 1 }
			val lineEnd = text.indexOf('\n', match.range.last).let { if (it < 0) text.length else it }
			val line = text.substring(lineStart, lineEnd)
			if (line.trim() != match.value.trim()) continue
			if (lineStart > cursor) parts += Segment.Prose(text.substring(cursor, lineStart))
			parts += Segment.Image(path)
			cursor = minOf(lineEnd + 1, text.length)
		}
		if (cursor < text.length) parts += Segment.Prose(text.substring(cursor))
		return parts.filter { it !is Segment.Prose || it.text.isNotBlank() }
	}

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
		// A tool names its image as a Markdown link ("show it with ![](art/x.png)"),
		// wherever it wrote it. The old rule accepted only paths under `generated/`,
		// so a render saved to `art/`, `test/` or `cast/` -- which is whatever path
		// the caller chose -- showed no picture at all in the tool row.
		Regex("""!\[\]\(([^)\s]+)\)""")
			.find(text)
			?.groupValues
			?.get(1)
			?.takeIf { isWorkspaceImage(it) }
			// Tools that only print a bare path keep working.
			?: Regex("""(generated/[\w./-]+\.(?:png|jpg|jpeg|webp|gif))""")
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
		val dimension = if (paths.size > ReplyImages.BATCH_THRESHOLD) {
			ReplyImages.BATCH_DIMENSION
		} else {
			ReplyImages.MAX_DIMENSION
		}
		images = withContext(Dispatchers.IO) {
			paths.mapNotNull { path ->
				loadWorkspaceImage(context, workspaceId, path, dimension)?.let { path to it }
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
	maxDimension: Int = ReplyImages.MAX_DIMENSION,
): ImageBitmap? {
	val uri = workspaceFileUri(context, workspaceId, path)
	val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
	val stream = runCatching { context.contentResolver.openInputStream(uri) }
		.onFailure {
			// The path is workspace-relative metadata (it can carry a title word)
			// and it is the one fact that makes a phone log diagnosable; the body
			// of the message never enters diagnostics.
			Diag.w("image", "inline image could not be read path=$path ${it.javaClass.simpleName}")
		}
		.getOrNull()
	if (stream == null) {
		Diag.w("image", "inline image opened nothing path=$path")
		return null
	}
	// The bounds decode **returns null by design** -- it only fills `bounds`, and
	// treating that null as "the stream failed" is what made every image vanish
	// for one release. The success signal is `outWidth`.
	stream.use { BitmapFactory.decodeStream(it, null, bounds) }
	if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
		Diag.w("image", "inline image has no bounds path=$path")
		return null
	}
	var sample = 1
	while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxDimension) {
		sample *= 2
	}
	val options = BitmapFactory.Options().apply { inSampleSize = sample }
	return runCatching {
		context.contentResolver.openInputStream(uri)?.use {
			BitmapFactory.decodeStream(it, null, options)
		}?.asImageBitmap()
	}.onFailure { Diag.w("image", "inline image could not be decoded") }.getOrNull()
}

/**
 * Width/height of one reply image, read from its header only.
 *
 * The bitmap decode is a side effect, so a reply that scrolls into view first
 * composes its images as placeholders and grows when the decode lands -- which
 * moves every row below it and reads as the transcript jumping several replies
 * under a fling. The placeholder therefore reserves the finished height, and it
 * can do that from the ratio alone.
 */
internal fun workspaceImageRatio(
	context: Context,
	workspaceId: String,
	path: String,
): Float? {
	val uri = workspaceFileUri(context, workspaceId, path)
	val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
	val stream = runCatching { context.contentResolver.openInputStream(uri) }
		.getOrNull() ?: return null
	stream.use { BitmapFactory.decodeStream(it, null, bounds) }
	if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
	return bounds.outWidth.toFloat() / bounds.outHeight.toFloat()
}

/** The aspect ratios for the placeholder pass, decoded from headers only. */
@Composable
internal fun rememberReplyImageRatios(workspaceId: String?, text: String): Map<String, Float> {
	val context = LocalContext.current
	val paths = remember(text) { ReplyImages.paths(text) }
	var ratios by remember(workspaceId, text) {
		mutableStateOf<Map<String, Float>>(emptyMap())
	}
	LaunchedEffect(workspaceId, text) {
		if (workspaceId == null || paths.isEmpty()) {
			ratios = emptyMap()
			return@LaunchedEffect
		}
		ratios = withContext(Dispatchers.IO) {
			paths.mapNotNull { path ->
				workspaceImageRatio(context, workspaceId, path)?.let { path to it }
			}.toMap()
		}
	}
	return ratios
}