package com.inhuman.ui.chat

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.inhuman.R
import com.inhuman.core.design.Layout
import com.inhuman.core.design.LocalWorkbenchCorners
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The card one publish leaves in the chat.
 *
 * The posts themselves are on the Moments page -- the card exists so a long post
 * set does not turn the transcript into a wall of text. It carries the counts
 * and one door; the page reads the files.
 */
@Composable
internal fun MomentsProposalCard(
	manifest: MomentsManifest,
	onOpen: () -> Unit,
) {
	Column(
		modifier = Modifier
			.widthIn(max = Layout.ChatMeasure)
			.border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(LocalWorkbenchCorners.current.panel))
			.padding(16.dp),
		verticalArrangement = Arrangement.spacedBy(6.dp),
	) {
		Text(
			text = stringResource(R.string.chat_moments_title),
			style = MaterialTheme.typography.labelLarge,
			color = MaterialTheme.colorScheme.primary,
		)
		Text(
			text = stringResource(
				R.string.chat_moments_card_counts,
				manifest.posts,
				manifest.images,
			),
			style = MaterialTheme.typography.titleSmall,
			color = MaterialTheme.colorScheme.onSurface,
		)
		Text(
			text = stringResource(R.string.chat_moments_card_hint),
			style = MaterialTheme.typography.bodySmall,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
		)
		TextButton(onClick = onOpen, modifier = Modifier.padding(top = 2.dp)) {
			Text(stringResource(R.string.chat_moments_card_open))
		}
	}
}

/**
 * The posts page: the second half of the chat + Moments layout.
 *
 * A reader over the conversation's `moments/` folder. The chat stays the place
 * to talk; this page is where the agent's posts are read, with the same
 * workspace image loading the rest of the app uses (bounded, offline, no URL).
 */
@Composable
internal fun MomentsPage(
	page: MomentsPageUi,
	workspaceId: String?,
	assistantName: String,
	onDismiss: () -> Unit,
) {
	Dialog(
		onDismissRequest = onDismiss,
		properties = DialogProperties(usePlatformDefaultWidth = false),
	) {
		Surface(
			modifier = Modifier.fillMaxSize(),
			color = MaterialTheme.colorScheme.background,
		) {
			Column(modifier = Modifier.fillMaxSize()) {
				MomentsHeader(
					scan = page.scan,
					onClose = onDismiss,
				)
				HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
				when {
					page.loading -> Box(
						modifier = Modifier.fillMaxSize(),
						contentAlignment = Alignment.Center,
					) {
						Column(
							horizontalAlignment = Alignment.CenterHorizontally,
							verticalArrangement = Arrangement.spacedBy(12.dp),
						) {
							CircularProgressIndicator()
							Text(
								text = stringResource(R.string.moments_page_loading),
								style = MaterialTheme.typography.bodyMedium,
								color = MaterialTheme.colorScheme.onSurfaceVariant,
							)
						}
					}

					page.error != null -> MomentsNotice(text = page.error.orEmpty())

					page.scan.groups.isEmpty() && page.scan.broken.isEmpty() -> MomentsEmpty()

					else -> MomentsFeed(
						scan = page.scan,
						workspaceId = workspaceId,
						assistantName = assistantName,
					)
				}
			}
		}
	}
}

@Composable
private fun MomentsHeader(scan: MomentsScan, onClose: () -> Unit) {
	Column(
		modifier = Modifier
			.fillMaxWidth()
			.padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 10.dp),
		verticalArrangement = Arrangement.spacedBy(2.dp),
	) {
		Row(
			modifier = Modifier.fillMaxWidth(),
			verticalAlignment = Alignment.CenterVertically,
		) {
			Text(
				text = stringResource(R.string.moments_page_title),
				style = MaterialTheme.typography.headlineSmall,
				color = MaterialTheme.colorScheme.onBackground,
				modifier = Modifier.weight(1f),
			)
			IconButton(onClick = onClose) {
				Icon(
					imageVector = Icons.Filled.Close,
					contentDescription = stringResource(R.string.moments_page_close),
				)
			}
		}
		Text(
			text = stringResource(
				R.string.moments_page_counts,
				scan.postCount,
				scan.imageCount,
			),
			style = MaterialTheme.typography.labelMedium,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
		)
	}
}

@Composable
private fun MomentsNotice(text: String?) {
	Box(
		modifier = Modifier
			.fillMaxSize()
			.padding(24.dp),
		contentAlignment = Alignment.Center,
	) {
		Text(
			text = text.orEmpty(),
			style = MaterialTheme.typography.bodyMedium,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
		)
	}
}

@Composable
private fun MomentsEmpty() {
	Box(
		modifier = Modifier
			.fillMaxSize()
			.padding(24.dp),
		contentAlignment = Alignment.Center,
	) {
		Column(
			modifier = Modifier.widthIn(max = Layout.ReadableMeasure),
			verticalArrangement = Arrangement.spacedBy(8.dp),
		) {
			Text(
				text = stringResource(R.string.moments_page_empty_title),
				style = MaterialTheme.typography.titleMedium,
				color = MaterialTheme.colorScheme.onSurface,
			)
			Text(
				text = stringResource(R.string.moments_page_empty_body),
				style = MaterialTheme.typography.bodyMedium,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
			)
		}
	}
}

@Composable
private fun MomentsFeed(
	scan: MomentsScan,
	workspaceId: String?,
	assistantName: String,
) {
	// The image the reader tapped, and the post whose photos it belongs to. The
	// viewer walks one post's photos, not the whole feed: tapping a picture
	// should show that post's album.
	var viewerPaths by remember { mutableStateOf<List<String>>(emptyList()) }
	var viewerStart by remember { mutableStateOf<String?>(null) }
	LazyColumn(
		modifier = Modifier.fillMaxSize(),
		contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
		verticalArrangement = Arrangement.spacedBy(16.dp),
	) {
		if (scan.broken.isNotEmpty()) {
			item(key = "broken") {
				Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
					Text(
						text = stringResource(R.string.moments_page_broken, scan.broken.size),
						style = MaterialTheme.typography.labelMedium,
						color = MaterialTheme.colorScheme.error,
					)
					scan.broken.take(3).forEach { broken ->
						Text(
							text = stringResource(
								R.string.moments_page_broken_line,
								broken.path,
								broken.reason,
							),
							style = MaterialTheme.typography.bodySmall,
							color = MaterialTheme.colorScheme.onSurfaceVariant,
						)
					}
				}
			}
		}
		if (scan.truncated) {
			item(key = "truncated") {
				Text(
					text = stringResource(R.string.moments_page_truncated),
					style = MaterialTheme.typography.bodySmall,
					color = MaterialTheme.colorScheme.onSurfaceVariant,
				)
			}
		}
		scan.groups.forEach { group ->
			itemsIndexed(
				items = group.posts,
				key = { index, _ -> "${group.path}#$index" },
			) { _, post ->
				Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
					MomentCard(
						group = group,
						post = post,
						workspaceId = workspaceId,
						assistantName = assistantName,
						onImageClick = { path ->
							viewerPaths = post.images
							viewerStart = path
						},
					)
				}
			}
		}
	}
	val start = viewerStart
	if (start != null) {
		ImageViewerDialog(
			paths = viewerPaths,
			startAt = start,
			workspaceId = workspaceId,
			onDismiss = { viewerStart = null },
		)
	}
}

@Composable
private fun MomentCard(
	group: MomentsGroup,
	post: MomentsPost,
	workspaceId: String?,
	assistantName: String,
	onImageClick: (String) -> Unit,
) {
	val author = post.author.ifBlank { assistantName.trim() }
	val displayTime = remember(post.time, group.path) {
		post.time.ifBlank {
			SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(group.modifiedAt))
		}
	}
	Column(
		modifier = Modifier
			.widthIn(max = Layout.ReadableMeasure)
			.fillMaxWidth()
			.border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(LocalWorkbenchCorners.current.panel))
			.padding(14.dp),
		verticalArrangement = Arrangement.spacedBy(8.dp),
	) {
		Row(
			verticalAlignment = Alignment.CenterVertically,
			horizontalArrangement = Arrangement.spacedBy(10.dp),
		) {
			MomentAvatar(
				name = author,
				path = post.avatar,
				workspaceId = workspaceId,
				size = 34.dp,
			)
			Column(modifier = Modifier.weight(1f)) {
				Text(
					text = author.ifBlank { stringResource(R.string.moments_page_title) },
					style = MaterialTheme.typography.titleSmall,
					color = MaterialTheme.colorScheme.onSurface,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
				)
				Text(
					text = displayTime,
					style = MaterialTheme.typography.labelSmall,
					color = MaterialTheme.colorScheme.onSurfaceVariant,
				)
			}
		}
		if (post.text.isNotBlank()) {
			Text(
				text = post.text,
				style = MaterialTheme.typography.bodyLarge,
				color = MaterialTheme.colorScheme.onSurface,
			)
		}
		when (post.kind) {
			MomentsKind.Photo -> MomentPhotos(
				paths = post.images,
				workspaceId = workspaceId,
				onClick = onImageClick,
			)

			MomentsKind.Link -> MomentLink(post = post)

			else -> Unit
		}
		if (post.comments.isNotEmpty()) {
			HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
			MomentComments(post.comments, workspaceId)
		}
	}
}

/** The generated comments under a post, one name-and-text line each. */
@Composable
private fun MomentComments(comments: List<MomentsComment>, workspaceId: String?) {
	Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
		comments.forEach { comment ->
			Row(
				horizontalArrangement = Arrangement.spacedBy(8.dp),
				verticalAlignment = Alignment.Top,
			) {
				MomentAvatar(
					name = comment.author.ifBlank {
						stringResource(R.string.moments_page_anonymous)
					},
					path = comment.avatar,
					workspaceId = workspaceId,
					size = 22.dp,
				)
				Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
					Text(
						text = comment.author.ifBlank {
							stringResource(R.string.moments_page_anonymous)
						},
						style = MaterialTheme.typography.labelMedium,
						color = MaterialTheme.colorScheme.primary,
					)
					Text(
						text = comment.text,
						style = MaterialTheme.typography.bodyMedium,
						color = MaterialTheme.colorScheme.onSurfaceVariant,
					)
				}
			}
		}
	}
}

/** A round avatar: the workspace image when one is named, otherwise the monogram. */
@Composable
private fun MomentAvatar(
	name: String,
	path: String,
	workspaceId: String?,
	size: Dp,
) {
	val context = LocalContext.current
	var bitmap by remember(path, workspaceId) { mutableStateOf<ImageBitmap?>(null) }
	LaunchedEffect(path, workspaceId) {
		if (path.isBlank() || workspaceId == null) return@LaunchedEffect
		bitmap = withContext(Dispatchers.IO) {
			loadWorkspaceImage(context, workspaceId, path)
		}
	}
	Box(
		modifier = Modifier
			.size(size)
			.clip(CircleShape)
			.background(MaterialTheme.colorScheme.secondaryContainer),
		contentAlignment = Alignment.Center,
	) {
		val image = bitmap
		if (image != null) {
			Image(
				bitmap = image,
				contentDescription = null,
				contentScale = ContentScale.Crop,
				modifier = Modifier.fillMaxSize(),
			)
		} else {
			Text(
				text = monogramOf(name.ifBlank { stringResource(R.string.moments_page_title) }),
				style = if (size < 30.dp) {
					MaterialTheme.typography.labelMedium
				} else {
					MaterialTheme.typography.titleSmall
				},
				color = MaterialTheme.colorScheme.onSecondaryContainer,
			)
		}
	}
}

/** The one/two/three-column photo layout a feed post uses. */
@Composable
private fun MomentPhotos(
	paths: List<String>,
	workspaceId: String?,
	onClick: (String) -> Unit,
) {
	if (paths.isEmpty()) return
	if (paths.size == 1) {
		MomentPhoto(
			path = paths.first(),
			workspaceId = workspaceId,
			modifier = Modifier.fillMaxWidth(),
			naturalRatio = true,
			fit = true,
			onClick = { onClick(paths.first()) },
		)
		return
	}
	Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
		paths.chunked(3).forEach { row ->
			Row(
				modifier = Modifier.fillMaxWidth(),
				horizontalArrangement = Arrangement.spacedBy(4.dp),
			) {
				row.forEach { path ->
					MomentPhoto(
						path = path,
						workspaceId = workspaceId,
						modifier = Modifier
							.weight(1f)
							.aspectRatio(1f),
						fit = true,
						onClick = { onClick(path) },
					)
				}
				repeat(3 - row.size) {
					Spacer(modifier = Modifier.weight(1f))
				}
			}
		}
	}
}

@Composable
private fun MomentPhoto(
	path: String,
	workspaceId: String?,
	modifier: Modifier = Modifier,
	/** Letterbox rather than crop: a photo post shows the whole image. */
	fit: Boolean = false,
	/** The single-photo post sizes itself from the bitmap's own ratio. */
	naturalRatio: Boolean = false,
	onClick: () -> Unit,
) {
	val context = LocalContext.current
	var bitmap by remember(path, workspaceId) { mutableStateOf<ImageBitmap?>(null) }
	var failed by remember(path, workspaceId) { mutableStateOf(false) }
	LaunchedEffect(path, workspaceId) {
		if (workspaceId == null) {
			failed = true
			return@LaunchedEffect
		}
		val loaded = withContext(Dispatchers.IO) {
			loadWorkspaceImage(context, workspaceId, path)
		}
		bitmap = loaded
		failed = loaded == null
	}
	// A single photo keeps the image's own shape (within a sane bound), so a
	// portrait render is not cropped to 4:3 and a wide one is not cropped to a
	// square. A multi-photo grid keeps square cells, but letterboxes instead of
	// cutting the picture.
	val ratio = if (naturalRatio) {
		bitmap?.let { image ->
			(image.width.toFloat() / image.height.coerceAtLeast(1)).coerceIn(0.55f, 2.2f)
		}
	} else {
		null
	}
	val boxModifier = if (naturalRatio) {
		modifier.aspectRatio(ratio ?: (4f / 3f))
	} else {
		modifier
	}
	Box(
		modifier = boxModifier
			.clip(RoundedCornerShape(LocalWorkbenchCorners.current.chip))
			.background(MaterialTheme.colorScheme.surfaceVariant)
			.clickable(enabled = bitmap != null, onClick = onClick),
		contentAlignment = Alignment.Center,
	) {
		val image = bitmap
		if (image != null) {
			Image(
				bitmap = image,
				contentDescription = null,
				contentScale = if (fit) ContentScale.Fit else ContentScale.Crop,
				modifier = Modifier.fillMaxSize(),
			)
		} else if (failed) {
			Text(
				text = stringResource(R.string.moments_page_photo_missing),
				style = MaterialTheme.typography.labelSmall,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
				modifier = Modifier.padding(4.dp),
			)
		}
	}
}

/** A link post: a title, an optional source and a short summary, never fetched. */
@Composable
private fun MomentLink(post: MomentsPost) {
	Column(
		modifier = Modifier
			.fillMaxWidth()
			.background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(LocalWorkbenchCorners.current.control))
			.padding(horizontal = 12.dp, vertical = 10.dp),
		verticalArrangement = Arrangement.spacedBy(4.dp),
	) {
		Text(
			text = post.title,
			style = MaterialTheme.typography.titleSmall,
			color = MaterialTheme.colorScheme.onSurface,
		)
		if (post.summary.isNotBlank()) {
			Text(
				text = post.summary,
				style = MaterialTheme.typography.bodyMedium,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
				maxLines = 4,
				overflow = TextOverflow.Ellipsis,
			)
		}
		if (post.source.isNotBlank()) {
			Text(
				text = post.source,
				style = MaterialTheme.typography.labelSmall,
				color = MaterialTheme.colorScheme.primary,
			)
		}
	}
}

/** A first character or two for the author avatar; CJK gets its first character. */
private fun monogramOf(name: String): String {
	val trimmed = name.trim()
	if (trimmed.isEmpty()) return "?"
	val words = trimmed.split(Regex("\\s+")).filter { it.isNotEmpty() }
	if (words.size >= 2 && words.take(2).all { word -> word.any { it.code in 32..127 } }) {
		val initials = words.take(2).mapNotNull { word -> word.firstOrNull { it.isLetterOrDigit() } }
		if (initials.isNotEmpty()) return initials.joinToString("").uppercase()
	}
	return trimmed.firstOrNull { it.isLetterOrDigit() }?.toString() ?: trimmed.first().toString()
}
