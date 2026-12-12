package com.inhuman.ui.chat

import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import com.inhuman.ui.page.PageDropCap
import com.inhuman.ui.page.PageProse
import com.inhuman.ui.page.pageProseEligible
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.inhuman.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * One reply's images, full screen: swipe between them, pinch to zoom.
 *
 * The transcript draws images small on purpose -- a reply is text with a
 * picture in it -- so looking at one properly needs a surface of its own. The
 * pager is over the **paths the reply named**, in reading order, and each page
 * carries its own zoom: while a page is zoomed the pager stops stealing the
 * horizontal drag, which is the one interaction that otherwise makes a zoomed
 * image feel broken.
 *
 * Nothing is fetched. Each page is decoded from the conversation's workspace on
 * first view and kept for the session, through the same provider URI as the
 * inline copy.
 */
@Composable
internal fun ImageViewerDialog(
	paths: List<String>,
	startAt: String,
	workspaceId: String?,
	onDismiss: () -> Unit,
) {
	if (paths.isEmpty() || workspaceId == null) return
	val context = LocalContext.current
	val startIndex = paths.indexOf(startAt).coerceAtLeast(0)
	val pager = rememberPagerState(initialPage = startIndex) { paths.size }
	val scale = remember { mutableStateMapOf<Int, Float>() }
	val offset = remember { mutableStateMapOf<Int, Offset>() }
	val bitmaps = remember(workspaceId) { mutableStateMapOf<String, ImageBitmap>() }
	var loading by remember { mutableStateOf<String?>(paths[startIndex]) }
	val scopeTag = "viewer"
	androidx.compose.runtime.LaunchedEffect(paths.size, startIndex) {
		com.inhuman.core.common.diag.Diag.d(
			scopeTag,
			"open pages=${paths.size} start=$startIndex",
		)
	}
	androidx.compose.runtime.LaunchedEffect(pager.currentPage) {
		com.inhuman.core.common.diag.Diag.d(scopeTag, "page=${pager.currentPage}")
	}
	val counter = stringResource(R.string.chat_image_position, pager.currentPage + 1, paths.size)
	val hint = stringResource(R.string.chat_image_viewer_hint)

	Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
		Box(
			modifier = Modifier
				.fillMaxSize()
				.background(Color.Black.copy(alpha = 0.94f)),
		) {
			HorizontalPager(
				state = pager,
				modifier = Modifier.fillMaxSize(),
				// A zoomed page owns the horizontal drag; at 1x the pager swipes.
				userScrollEnabled = (scale[pager.currentPage] ?: 1f) <= 1.01f,
			) { page ->
				val path = paths[page]
				val bitmap = bitmaps[path]
				LaunchedEffect(path) {
					if (bitmap == null) {
						loading = path
						val loaded = withContext(Dispatchers.IO) {
							loadWorkspaceImage(context, workspaceId, path)
						}
						loaded?.let { bitmaps[path] = it }
						loading = null
					}
				}
				val pageScale = scale[page] ?: 1f
				val pan = offset[page] ?: Offset.Zero
				// The three-parameter overload is deprecated in favour of a
				// centroid-aware one. The centroid changes where a pinch zooms
				// (under the fingers instead of the viewport centre), which is a
				// behaviour change, not a rename: keep the current behaviour until
				// that is a deliberate, device-checked change. The suppression is
				// here, at the one call, so the migration cannot be forgotten.
				@Suppress("DEPRECATION")
				val transform = rememberTransformableState { zoomChange, panChange, _ ->
					scale[page] = (pageScale * zoomChange).coerceIn(1f, 5f)
					offset[page] = if ((scale[page] ?: 1f) > 1f) pan + panChange else Offset.Zero
				}
				Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
					if (bitmap == null) {
						Text(
							text = if (loading == path) stringResource(R.string.chat_image_loading)
							else stringResource(R.string.chat_image_missing),
							color = Color.White,
						)
					} else {
						Image(
							bitmap = bitmap,
							contentDescription = null,
							contentScale = ContentScale.Fit,
							modifier = Modifier
								.fillMaxSize()
								.graphicsLayer(
									scaleX = pageScale,
									scaleY = pageScale,
									translationX = pan.x,
									translationY = pan.y,
								)
								// At fit this must stay off: `transformable` also
								// produces a one-finger pan, it consumed the drag, and
								// the pager never swiped. Zoom starts with a double
								// tap; once zoomed, pinch and pan take over and the
								// pager's own scrolling is disabled below.
								.transformable(transform, enabled = (scale[page] ?: 1f) > 1.01f)
								// Double-tap toggles between fit and 2.5x at the centre;
								// a viewer without it makes zoom feel accidental.
								.pointerInput(path) {
									detectTapGestures(
										onDoubleTap = {
											val zoomed = (scale[page] ?: 1f) > 1.01f
											scale[page] = if (zoomed) 1f else 2.5f
											offset[page] = Offset.Zero
										},
									)
								},
						)
					}
				}
			}
			Text(
				text = counter,
				color = Color.White,
				modifier = Modifier
					.align(Alignment.TopCenter)
					.padding(top = 24.dp),
			)
			Text(
				text = hint,
				color = Color.White.copy(alpha = 0.7f),
				modifier = Modifier
					.align(Alignment.BottomCenter)
					.padding(bottom = 28.dp),
			)
		}
	}
}

/**
 * A reply's Markdown, with its images opening the viewer on tap.
 *
 * The dialog lives here rather than in `MessageBubble` so every surface that
 * renders a reply image gets the same gestures without threading state through
 * the bubble's twenty parameters. [allPaths] is what the pager walks: the
 * images this text names, in order.
 */
@Composable
internal fun ReplyMarkdown(
	text: String,
	parsed: com.mikepenz.markdown.model.State?,
	deltas: kotlinx.coroutines.channels.Channel<String>?,
	isStreaming: Boolean,
	workspaceId: String?,
	workspaceImages: Map<String, ImageBitmap>,
	/** Width/height per image, so the decode placeholder can reserve its height. */
	imageRatios: Map<String, Float>,
	allPaths: List<String>,
	/** Printed page: step every paragraph in at its first line. */
	paragraphIndent: Boolean = false,
	/** Printed page: a raised initial in the margin beside the first paragraph. */
	dropCap: Boolean = false,
	/** Printed page: draw plain prose as a ruled page (baselines + initial). */
	plainPage: Boolean = false,
) {
	var viewing by remember(text) { mutableStateOf<String?>(null) }
	// Only while streaming. `deltas` can still be non-null on a stored message,
	// and keying this on it kept every finished reply on the library renderer --
	// which is where the pictures were drawn without a clickable.
	if (isStreaming) {
		// Mid-reply the text is one growing document, so it stays one renderer.
		// Pictures arrive with the split below once the reply is stored, which is
		// also when their files are certain to exist.
		MarkdownText(
			text = text,
			parsed = parsed,
			deltas = deltas,
			isStreaming = isStreaming,
			workspaceImages = workspaceImages,
			onImageClick = { path -> viewing = path },
		)
	} else if (plainPage && pageProseEligible(text)) {
		// A plain-prose reply is drawn as a ruled page: baseline under every
		// laid line, first paragraph indented, initial raised in the flow.
		PageProse(text = text)
	} else {
		val dropCapSplit = if (dropCap && ReplyImages.paths(text).isEmpty()) PageDropCap.split(text) else null
		if (dropCapSplit != null) {
			// The initial is raised *inside* the paragraph, not placed in a
			// column beside it: a hanging initial shifts every line of the first
			// paragraph and breaks the page's horizontal grid. Only the first
			// line grows; every later line keeps the page's left margin.
			val baseStyle = MaterialTheme.typography.bodyLarge
			val raised = remember(dropCapSplit) {
				buildAnnotatedString {
					withStyle(
						SpanStyle(fontSize = baseStyle.fontSize * 1.9f),
					) {
						append(dropCapSplit.initial)
					}
					append(dropCapSplit.firstRest)
				}
			}
			Text(
				text = raised,
				style = baseStyle,
				color = MaterialTheme.colorScheme.onSurface,
				modifier = Modifier.fillMaxWidth(),
			)
			if (dropCapSplit.rest.isNotBlank()) {
				Spacer(Modifier.height(8.dp))
				MarkdownText(text = dropCapSplit.rest, paragraphIndent = paragraphIndent)
			}
		} else {
		val segments = remember(text) { ReplyImages.segments(text) }
		Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
			segments.forEach { segment ->
				when (segment) {
					is ReplyImages.Segment.Prose -> MarkdownText(segment.text, paragraphIndent = paragraphIndent)
					is ReplyImages.Segment.Image -> {
						val bitmap = workspaceImages[segment.path]
						val ratio = imageRatios[segment.path]
						// Unknown ratio: a fixed 16:9 box decides the height before the
						// bitmap exists, so the row never grows when the decode lands.
						// A few files cannot be measured at all, and the old one-line
						// missing note grew into a 420dp picture -- the jump that kept
						// surviving the ratio prefetch.
						if (ratio == null || ratio <= 0f) {
							LaunchedEffect(segment.path) {
								com.inhuman.core.common.diag.Diag.i("image", "unknown ratio, fixed box")
							}
							BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
								val reserved = minOf(maxWidth * 9f / 16f, 420.dp)
								Box(
									modifier = Modifier
										.fillMaxWidth()
										.height(reserved)
										.background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
										.clickable(enabled = bitmap != null) { viewing = segment.path },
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
						} else if (bitmap == null) {
							// Reserve the finished height while the decode runs.
							BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
								val reserved = minOf(maxWidth / ratio, 420.dp)
								Spacer(Modifier.fillMaxWidth().height(reserved))
							}
			} else {
				// The drawn height is the reserved height, not the bitmap's intrinsic
				// one: with heightIn(max) the row changed height when the bitmap
				// arrived, and re-mounting during a scroll moved the text under the
				// finger. The box fixes the height first; the picture fits inside.
				BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
					val reserved = minOf(maxWidth / ratio, 420.dp)
					Box(
						modifier = Modifier
							.fillMaxWidth()
							.height(reserved)
							.clickable {
								com.inhuman.core.common.diag.Diag.i("image", "tap url=${segment.path}")
								viewing = segment.path
							},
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
			}
					}
				}
			}
		}
		}
	}
	// Say what is not drawn. The cap exists so a transcript does not turn into a
	// gallery; hiding the rest turns a bounded list into "the images are
	// missing", which is what a user reported when a reply carried eleven.
	val omitted = ReplyImages.omitted(text)
	if (omitted > 0) {
		Text(
			text = stringResource(R.string.chat_images_omitted, omitted),
			style = MaterialTheme.typography.labelSmall,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
			modifier = Modifier.padding(top = 4.dp),
		)
	}
	viewing?.let { start ->
		ImageViewerDialog(
			paths = allPaths.ifEmpty { listOf(start) },
			startAt = start,
			workspaceId = workspaceId,
			onDismiss = { viewing = null },
		)
	}
}