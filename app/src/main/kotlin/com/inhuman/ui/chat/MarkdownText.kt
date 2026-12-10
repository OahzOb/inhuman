package com.inhuman.ui.chat

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.background
import androidx.compose.ui.unit.em
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.layout.ContentScale
import com.mikepenz.markdown.model.ImageData
import com.mikepenz.markdown.model.ImageTransformer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import com.mikepenz.markdown.compose.components.MarkdownComponentModel
import com.mikepenz.markdown.compose.components.MarkdownComponents
import com.mikepenz.markdown.compose.components.markdownComponents
import com.mikepenz.markdown.compose.elements.MarkdownImage
import com.mikepenz.markdown.compose.elements.MarkdownInlineImage
import com.mikepenz.markdown.compose.elements.MarkdownTable
import com.mikepenz.markdown.compose.elements.MarkdownTableHeader
import com.mikepenz.markdown.compose.elements.MarkdownTableRow
import com.mikepenz.markdown.compose.Markdown
import com.mikepenz.markdown.model.State
import com.mikepenz.markdown.model.parseMarkdown
import com.mikepenz.markdown.m3.elements.MarkdownCheckBox
import com.mikepenz.markdown.m3.markdownColor
import com.mikepenz.markdown.m3.markdownTypography
import com.mikepenz.markdown.model.rememberStreamingMarkdownState
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import androidx.compose.ui.unit.dp

/**
 * Table cells that wrap instead of truncating.
 *
 * The renderer's 0.45.0 defaults are `maxLines = 1` and
 * `TextOverflow.Ellipsis` for every cell (`MarkdownTableHeader` /
 * `MarkdownTableRow`). With the library's fixed 160dp column, any cell longer
 * than a few words became "…", while the table itself still scrolled
 * horizontally -- scrolling only helps if there is content left to scroll to.
 *
 * `Int.MAX_VALUE` lets the cell grow downwards, and `Clip` is the belt to that
 * braces: with unlimited lines there is nothing to ellipsize. The rest of the
 * components are the library defaults, except the checkbox: `markdownComponents()`
 * defaults to the base renderer's checkbox, while the m3 `Markdown` entry point
 * supplies its own. Replacing the table must not silently downgrade that.
 */
/**
 * The component set, with the image slots optionally replaced.
 *
 * The library's own image component draws `ImageData` and applies its
 * `modifier`, but a tap inside that placeholder did not reach us on a device, so
 * the app draws its own image when it has one to draw: a plain `Image` in a
 * `Box` with a `clickable`. The default component stays as the fallback, so a
 * math formula or a link this app cannot resolve renders exactly as before.
 */
private fun chatMarkdownComponents(
	image: (@Composable (MarkdownComponentModel) -> Unit)? = null,
	inlineImage: (@Composable (MarkdownComponentModel) -> Unit)? = null,
): MarkdownComponents = markdownComponents(
	image = image ?: { model -> MarkdownImage(model.content, model.node) },
	inlineImage = inlineImage ?: { model -> MarkdownInlineImage(model.content, model.node) },
	checkbox = { model -> MarkdownCheckBox(model.content, model.node, model.typography.text) },
	table = { model ->
		MarkdownTable(
			content = model.content,
			node = model.node,
			style = model.typography.table,
			headerBlock = { content, header, tableWidth, style ->
				MarkdownTableHeader(
					content = content,
					header = header,
					tableWidth = tableWidth,
					style = style,
					maxLines = Int.MAX_VALUE,
					overflow = TextOverflow.Clip,
				)
			},
			rowBlock = { content, row, tableWidth, style ->
				MarkdownTableRow(
					content = content,
					header = row,
					tableWidth = tableWidth,
					style = style,
					maxLines = Int.MAX_VALUE,
					overflow = TextOverflow.Clip,
				)
			},
		)
	},
)

/**
 * Renders assistant text as Markdown.
 *
 * ## Why this is not just `Text(text)`
 *
 * Models answer in Markdown whether or not anyone asked: bold for emphasis,
 * fenced blocks for code, lists for steps, tables for comparisons. Rendering it
 * literally means the user reads asterisks and backticks, which is the
 * difference between an app that looks finished and one that looks like a
 * prototype.
 *
 * ## The two paths, and why there are two
 *
 * A reply being streamed arrives a few characters at a time, and parsing the
 * whole document on every arrival is quadratic: the parser re-reads the whole
 * prefix once per token, and the AST it produces is replaced wholesale so the
 * message re-renders from the top several times a second.
 *
 * The renderer ships a genuinely incremental path for exactly this --
 * `StreamingMarkdownStateImpl`, which appends into an
 * `org.intellij.markdown.parser.StreamingMarkdownFile` and only reparses from
 * the last *stable* block boundary. Its `append` does not compare against what
 * it already holds. The app therefore sends accumulated answer snapshots,
 * passes them through [DeltaCursor], and appends only the missing suffix. That
 * makes a late first composition and a queued snapshot safe: replaying an older
 * snapshot yields nothing, while a new one yields exactly the new text.
 *
 * A message loaded from the database has no stream and never will -- there is
 * nothing to be incremental about, because it arrives complete and is parsed
 * once. So the two cases take the two paths, and the choice is made by whether
 * [deltas] is present.
 *
 * The switch does **not** happen at the end of the stream. Clearing [deltas]
 * there created a blank frame: the plain path parses asynchronously, so the new
 * state has nothing to draw for one composition. The finished reply keeps its
 * streaming state -- its content is already the final document and the channel
 * is closed -- until the row is rebuilt from the database (reopen, branch
 * switch, reload). A database row has no deltas and takes the plain path once,
 * before anything is on screen.
 *
 * ## Deliberately absent
 *
 * **No Mermaid** for weight rather than licence: it needs a JavaScript engine
 * in a WebView, and a WebView per diagram destroys scroll performance.
 *
 * ## LaTeX
 *
 * [LatexMarkdown] rewrites math into image links and
 * [rememberMathImageTransformer] draws them with the bundled JLaTeXMath fonts.
 * The rewrite runs over the accumulated text on both paths, so a formula is
 * rendered the same way while it streams and after it is stored. An unfinished
 * formula is withheld rather than shown raw and then replaced; see the doc on
 * `LatexMarkdown`.
 */
/** The destination of an image node, however the library hands the source over. */
private fun markdownImageUrl(content: String): String? {
	val text = content.trim()
	val open = text.lastIndexOf("](")
	if (open >= 0 && text.endsWith(")")) {
		return text.substring(open + 2, text.length - 1).trim()
	}
	return text.takeIf { it.isNotEmpty() && !it.contains(' ') }
}

/**
 * One image the app knows how to draw, with a tap that actually arrives.
 *
 * The library's `ImageData.modifier` carried our `clickable`, and on a device the
 * tap never reached it -- the picture drew, the click did nothing. So the app
 * draws the picture itself: a plain `Image` inside a `Box` whose `clickable` is
 * the only pointer input. A link the app cannot resolve falls back to the
 * library's component, which keeps formulas and unknown links rendering.
 */
@Composable
private fun TappableImage(
	model: MarkdownComponentModel,
	images: Map<String, ImageBitmap>,
	imageRatios: Map<String, Float>,
	onClick: (String) -> Unit,
	inline: Boolean,
) {
	val url = markdownImageUrl(model.content)
	val bitmap = url?.let { images[it] }
	val ratio = url?.let { imageRatios[it] }
	// Non-inline pictures decide their height before the bitmap exists. A known
	// header ratio reserves the exact finished height; a file whose header could
	// not be measured gets a fixed 16:9 box and the picture is fitted inside it.
	// Both keep the row height final, so a late decode can never grow the row and
	// move every reply below it -- the jump that kept surviving the ratio
	// prefetch because a few images simply cannot be measured.
	if (url != null && !inline) {
		if (ratio == null || ratio <= 0f) {
			BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
				val reserved = minOf(maxWidth * 9f / 16f, 420.dp)
				Box(
					modifier = Modifier
						.fillMaxWidth()
						.height(reserved)
						.background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
						.clickable(enabled = bitmap != null) { onClick(url) },
					contentAlignment = Alignment.Center,
				) {
					bitmap?.let { decoded ->
						Image(
							bitmap = decoded,
							contentDescription = null,
							contentScale = ContentScale.Fit,
							modifier = Modifier.fillMaxSize(),
						)
					}
				}
			}
			return
		}
		if (bitmap == null) {
			BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
				val reserved = minOf(maxWidth / ratio, 420.dp)
				Spacer(Modifier.fillMaxWidth().height(reserved))
			}
			return
		}
		// The drawn height is the reserved height, not the bitmap's intrinsic one:
		// otherwise a row changes height when the bitmap arrives, and a scroll that
		// re-mounted it moves the text under the finger.
		BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
			val reserved = minOf(maxWidth / ratio, 420.dp)
			Box(
				modifier = Modifier
					.fillMaxWidth()
					.height(reserved)
					.clickable { onClick(url) },
				contentAlignment = Alignment.Center,
			) {
				Image(
					bitmap = bitmap,
					contentDescription = null,
					contentScale = ContentScale.Fit,
					modifier = Modifier.fillMaxSize(),
				)
			}
		}
		return
	}
	if (url == null || bitmap == null) {
		if (inline) {
			MarkdownInlineImage(model.content, model.node)
		} else {
			MarkdownImage(model.content, model.node)
		}
		return
	}
	Box(
		modifier = Modifier
			.clickable { onClick(url) },
	) {
		Image(
			bitmap = bitmap,
			contentDescription = null,
			contentScale = ContentScale.Fit,
			modifier = Modifier.sizeIn(maxWidth = 240.dp, maxHeight = 240.dp),
		)
	}
}

@Composable
fun MarkdownText(
	text: String,
	modifier: Modifier = Modifier,
	/**
	 * A state parsed off the composition, when the caller already has one.
	 * Passing it avoids the main-thread parse of `immediate = true`.
	 */
	parsed: State? = null,
	/**
	 * The deltas this message is still arriving in, or null once it is
	 * complete. Non-null selects the incremental parser.
	 */
	deltas: Channel<String>? = null,
	/** Whether more text can still arrive; flushes an unfinished formula at the end. */
	isStreaming: Boolean = false,
	/**
	 * Workspace images this reply names by path, decoded by the caller.
	 *
	 * Empty (the default) keeps every image link as the renderer's placeholder,
	 * which is what a client without a loader should do: the app draws only
	 * files the caller resolved through the workspace, never a URL.
	 */
	workspaceImages: Map<String, ImageBitmap> = emptyMap(),
	/** Printed page: every paragraph steps in two characters at the first line. */
	paragraphIndent: Boolean = false,
	/** Width/height per image, so the decode placeholder can reserve its height. */
	imageRatios: Map<String, Float> = emptyMap(),
	/** Tapping a workspace image; null makes the image inert, as before. */
	onImageClick: ((String) -> Unit)? = null,
) {
	val colors = markdownColor(
		text = MaterialTheme.colorScheme.onSurface,
		// Read from the library's own metadata rather than guessed: the
		// function takes exactly these five colours plus `darkTheme` and
		// `alert`, and an invented name does not compile.
		codeBackground = MaterialTheme.colorScheme.surfaceVariant,
		inlineCodeBackground = MaterialTheme.colorScheme.surfaceVariant,
		dividerColor = MaterialTheme.colorScheme.outlineVariant,
		tableBackground = MaterialTheme.colorScheme.surface,
	)
	val typography = markdownTypography(
		// Body text has to come from the app's type scale rather than the
		// renderer's default: replies are the thing people read, and the
		// Material default line height is tuned for lists and labels.
		text = MaterialTheme.typography.bodyLarge,
		paragraph = MaterialTheme.typography.bodyLarge.copy(
			textIndent = if (paragraphIndent) TextIndent(firstLine = 2.em) else TextIndent.None,
		),
		h1 = MaterialTheme.typography.headlineSmall,
		h2 = MaterialTheme.typography.titleLarge,
		h3 = MaterialTheme.typography.titleMedium,
		code = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
		inlineCode = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
		quote = MaterialTheme.typography.bodyLarge,
	)

	val math = rememberMathImageTransformer()
	val components = remember(onImageClick, workspaceImages, imageRatios) {
		if (onImageClick == null) {
			chatMarkdownComponents()
		} else {
			chatMarkdownComponents(
				image = { model -> TappableImage(model, workspaceImages, imageRatios, onImageClick, inline = false) },
				inlineImage = { model -> TappableImage(model, workspaceImages, imageRatios, onImageClick, inline = true) },
			)
		}
	}
	// Math is asked first so a formula keeps its own painter; then a workspace
	// image; anything else (a real URL, an anchor) stays the renderer's default.
	val transformer = remember(math, workspaceImages, onImageClick) {
		object : ImageTransformer {
			@Composable
			override fun transform(link: String): ImageData? {
				math.transform(link)?.let { return it }
				val bitmap = workspaceImages[link] ?: return null
				return ImageData(
					painter = BitmapPainter(bitmap),
					modifier = Modifier,
					contentDescription = null,
					alignment = Alignment.CenterStart,
					contentScale = ContentScale.Fit,
				)
			}
		}
	}

	if (deltas != null) {
		// ## Why the app appends the deltas itself
		//
		// The library also ships `collectAsStreamingMarkdownState(flow)`, which
		// does exactly this in one line -- and it is *not callable from Kotlin
		// here*. Its JVM signature is public (verified with `javap` against the
		// 0.45.0 artifact), but the Kotlin metadata the Android variant
		// publishes does not expose it, so the compiler reports an unresolved
		// reference to a function that demonstrably exists. The two functions it
		// is built from are both visible, so this is the same work done
		// explicitly rather than a reimplementation.
		val streaming = rememberStreamingMarkdownState()
		// Tracks what *this* composition has appended, which is not the same
		// question as what the reply contains. It tracks the **rewritten**
		// Markdown (math as image links), not the raw reply.
		val appended = remember(deltas) { DeltaCursor() }
		val finished = remember(deltas) { mutableStateOf(!isStreaming) }
		val appendLock = remember(deltas) { Mutex() }

		// One lock around "advance the cursor and append". The final flush and
		// the channel loop are two coroutines; without it, the flush could
		// append the tail before a snapshot's prefix, and the append-only
		// renderer would show the tail twice in the wrong order.
		suspend fun appendRaw(raw: String, atEnd: Boolean) {
			appendLock.withLock {
				// A stale snapshot must not be appended after the final text:
				// its rewrite is only a prefix, and `DeltaCursor` reads a
				// shorter buffer as a fresh document.
				if (finished.value && !atEnd) return
				val rewritten = LatexMarkdown.transform(raw, finished = atEnd)
				appended.next(rewritten)?.let { streaming.append(it) }
			}
		}

		LaunchedEffect(deltas) {
			// Catch up first, then follow.
			//
			// The incremental state lives in the composition and its only write
			// is `append` -- `StreamingMarkdownState` exposes no way to be told
			// what it should contain, and `rememberStreamingMarkdownState` takes
			// no initial content (both read off the 0.45.0 artifact with
			// `javap`). So a composition rebuilt mid-reply -- a rotation, a
			// configuration change -- starts empty while `text` already holds
			// everything received so far.
			//
			// Appending the rewritten `text` before the loop closes that gap,
			// and it is safe in both directions: `DeltaCursor` only ever emits
			// what the renderer does not already have. The queued snapshots are
			// reconciled the same way.
			appendRaw(text, atEnd = finished.value)

			// Sequential and lossless: `append` suspends, so the loop cannot
			// run ahead of the parser. The channel carries accumulated
			// snapshots, not slices.
			for (snapshot in deltas) {
				if (finished.value) break
				appendRaw(snapshot, atEnd = false)
			}
		}

		// The stream ending is the only moment the rewrite may flush an
		// unfinished `$...` as literal text. Setting the flag before taking the
		// lock is what makes the loop drop any snapshot it has not appended yet.
		LaunchedEffect(isStreaming) {
			if (!isStreaming) {
				finished.value = true
				appendRaw(text, atEnd = true)
			}
		}

		// Positional, not named: the m3 artifact carries four `Markdown`
		// overloads (String, MarkdownState, State, StreamingMarkdownState) and
		// the compiler rejected the named form here once already. Only
		// `components` and `imageTransformer` are named, and the first
		// argument's type selects the streaming overload.
		Markdown(
			streaming,
			colors,
			typography,
			modifier,
			imageTransformer = transformer,
			components = components,
		)
		return
	}

	val painted = remember(text) { LatexMarkdown.transform(text, finished = true) }
	parsed?.let { ready ->
		Markdown(
			ready,
			colors,
			typography,
			modifier,
			imageTransformer = transformer,
			components = components,
		)
		return
	}
	// The background parse has not finished yet. Parse here rather than showing
	// a short row that grows later; visible rows are the only ones that reach
	// this path.
	Markdown(
		content = painted,
		colors = colors,
		typography = typography,
		modifier = modifier,
		imageTransformer = transformer,
		components = components,
		immediate = true,
	)
}