package com.inhuman.ui.chat

import com.inhuman.ui.page.BenchProgress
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.inhuman.R
import com.inhuman.core.design.Layout
import com.inhuman.core.design.LocalWorkbenchCorners
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.NumberFormat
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
							BenchProgress()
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
	val listState = rememberLazyListState()
	val scope = rememberCoroutineScope()
	var highlighted by remember { mutableStateOf<String?>(null) }
	// Pinned posts float above the feed regardless of which file wrote them; the
	// author's own feed keeps the rest in file order.
	val pinned = scan.groups.flatMap { group ->
		group.posts.filter { it.pinned }.map { post -> group to post }
	}
	val rest = scan.groups.map { group -> group to group.posts.filterNot { it.pinned } }
	// The list index of every post row, so a quote can scroll to the post it
	// points at. It mirrors the item order below exactly.
	val positions = remember(scan) {
		val map = HashMap<String, Int>()
		var index = 0
		if (scan.broken.isNotEmpty()) index++
		if (scan.truncated) index++
		if (pinned.isNotEmpty()) {
			index++ // pinned label
			pinned.forEachIndexed { pinnedIndex, pair ->
				map["${pair.first.path}#pinned#$pinnedIndex"] = index++
			}
			index++ // feed label
		}
		rest.forEach { (group, posts) ->
			posts.forEachIndexed { postIndex, _ ->
				map["${group.path}#$postIndex"] = index++
			}
		}
		map
	}
	val traceQuote: (MomentsQuote) -> Unit = { quote ->
		val target = Moments.resolveQuote(scan, quote)
		if (target != null) {
			var key: String? = null
			val pinnedIndex = pinned.indexOfFirst { pair -> pair.second === target }
			if (pinnedIndex >= 0) {
				key = "${pinned[pinnedIndex].first.path}#pinned#$pinnedIndex"
			} else {
				val restIndex = rest.indexOfFirst { pair -> pair.second.any { post -> post === target } }
				if (restIndex >= 0) {
					val postIndex = rest[restIndex].second.indexOfFirst { post -> post === target }
					if (postIndex >= 0) key = "${rest[restIndex].first.path}#$postIndex"
				}
			}
			val position = key?.let(positions::get)
			if (key != null && position != null) {
				highlighted = key
				scope.launch { listState.animateScrollToItem(position) }
			}
		}
	}
	LaunchedEffect(highlighted) {
		if (highlighted != null) {
			delay(1800)
			highlighted = null
		}
	}
	LazyColumn(
		modifier = Modifier.fillMaxSize(),
		state = listState,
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
		if (pinned.isNotEmpty()) {
			item(key = "pinned-head") {
				MomentsSectionLabel(stringResource(R.string.moments_page_pinned))
			}
			itemsIndexed(
				items = pinned,
				key = { index, pair -> "${pair.first.path}#pinned#$index" },
			) { index, pair ->
				Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
					MomentCard(
						group = pair.first,
						post = pair.second,
						workspaceId = workspaceId,
						assistantName = assistantName,
						highlighted = highlighted == "${pair.first.path}#pinned#$index",
						onImageClick = { paths, path ->
							viewerPaths = paths
							viewerStart = path
						},
						canTraceQuote = { quote -> Moments.resolveQuote(scan, quote) != null },
						onTraceQuote = traceQuote,
					)
				}
			}
			item(key = "feed-head") {
				MomentsSectionLabel(stringResource(R.string.moments_page_feed))
			}
		}
		rest.forEach { (group, posts) ->
			itemsIndexed(
				items = posts,
				key = { index, _ -> "${group.path}#$index" },
			) { index, post ->
				Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
					MomentCard(
						group = group,
						post = post,
						workspaceId = workspaceId,
						assistantName = assistantName,
						highlighted = highlighted == "${group.path}#$index",
						onImageClick = { paths, path ->
							viewerPaths = paths
							viewerStart = path
						},
						canTraceQuote = { quote -> Moments.resolveQuote(scan, quote) != null },
						onTraceQuote = traceQuote,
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
	onImageClick: (List<String>, String) -> Unit,
	highlighted: Boolean = false,
	canTraceQuote: (MomentsQuote) -> Boolean = { false },
	onTraceQuote: (MomentsQuote) -> Unit = {},
) {
	val author = post.author.ifBlank { assistantName.trim() }
	val displayTime = remember(post.time, group.path) {
		post.time.ifBlank {
			SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(group.modifiedAt))
		}
	}
	// Location, mood and device are optional content; the line only appears when
	// at least one of them is present, so an ordinary post keeps one meta line.
	val meta = remember(displayTime, post.location, post.mood, post.device) {
		listOf(displayTime, post.location, post.mood, post.device)
			.filter { it.isNotBlank() }
			.joinToString(" · ")
	}
	Column(
		modifier = Modifier
			.widthIn(max = Layout.ReadableMeasure)
			.fillMaxWidth()
			.border(
				1.dp,
				if (highlighted) {
					MaterialTheme.colorScheme.primary
				} else {
					MaterialTheme.colorScheme.outlineVariant
				},
				RoundedCornerShape(LocalWorkbenchCorners.current.panel),
			)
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
				Row(
					verticalAlignment = Alignment.CenterVertically,
					horizontalArrangement = Arrangement.spacedBy(6.dp),
				) {
					Text(
						text = author.ifBlank { stringResource(R.string.moments_page_title) },
						style = MaterialTheme.typography.titleSmall,
						color = MaterialTheme.colorScheme.onSurface,
						maxLines = 1,
						overflow = TextOverflow.Ellipsis,
						modifier = Modifier.weight(1f),
					)
					if (post.pinned) {
						Text(
							text = stringResource(R.string.moments_page_pinned),
							style = MaterialTheme.typography.labelSmall,
							color = MaterialTheme.colorScheme.primary,
						)
					}
				}
				Text(
					text = meta,
					style = MaterialTheme.typography.labelSmall,
					color = MaterialTheme.colorScheme.onSurfaceVariant,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
				)
			}
		}
		if (post.text.isNotBlank()) {
			RichText(text = post.text)
		}
		when (post.kind) {
			MomentsKind.Photo -> MomentPhotos(
				paths = post.images,
				workspaceId = workspaceId,
				onClick = { path -> onImageClick(post.images, path) },
			)

			MomentsKind.Link -> MomentLink(post = post)

			MomentsKind.Quote -> post.quote?.let { quote ->
				MomentQuoteCard(
					quote = quote,
					workspaceId = workspaceId,
					onImageClick = onImageClick,
					traceable = canTraceQuote(quote),
					onTrace = { onTraceQuote(quote) },
				)
			}

			MomentsKind.Poll -> post.poll?.let { poll -> MomentPollCard(poll = poll) }

			MomentsKind.Article -> post.article?.let { article ->
				MomentArticleCard(
					article = article,
					workspaceId = workspaceId,
					onImageClick = onImageClick,
				)
			}

			else -> Unit
		}
		// Generated counts, drawn as text: this page has no like/repost button.
		val countLine = listOfNotNull(
			post.likes.takeIf { it > 0 }?.let {
				stringResource(R.string.moments_page_likes, NumberFormat.getIntegerInstance().format(it))
			},
			post.reposts.takeIf { it > 0 }?.let {
				stringResource(R.string.moments_page_reposts, NumberFormat.getIntegerInstance().format(it))
			},
			post.comments.size.takeIf { it > 0 }?.let {
				stringResource(R.string.moments_page_comments_count, NumberFormat.getIntegerInstance().format(it))
			},
			post.views.takeIf { it > 0 }?.let {
				stringResource(R.string.moments_page_views, NumberFormat.getIntegerInstance().format(it))
			},
		).joinToString(" · ")
		if (countLine.isNotBlank()) {
			Text(
				text = countLine,
				style = MaterialTheme.typography.labelSmall,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
			)
		}
		if (post.comments.isNotEmpty()) {
			HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
			MomentComments(post.comments, workspaceId)
		}
	}
}

/** A small uppercase label that separates the pinned posts from the live feed. */
@Composable
private fun MomentsSectionLabel(text: String) {
	Text(
		text = text,
		style = MaterialTheme.typography.labelMedium,
		color = MaterialTheme.colorScheme.onSurfaceVariant,
		modifier = Modifier.fillMaxWidth(),
	)
}

/** Body text with `#topic#` runs in the accent colour; display only, no links. */
@Composable
private fun RichText(
	text: String,
	style: TextStyle = MaterialTheme.typography.bodyLarge,
	color: Color = MaterialTheme.colorScheme.onSurface,
) {
	val accent = MaterialTheme.colorScheme.primary
	val annotated = remember(text, accent) {
		buildAnnotatedString {
			var cursor = 0
			TopicPattern.findAll(text).forEach { match ->
				append(text.substring(cursor, match.range.first))
				withStyle(SpanStyle(color = accent)) { append(match.value) }
				cursor = match.range.last + 1
			}
			append(text.substring(cursor))
		}
	}
	Text(text = annotated, style = style, color = color)
}

/** A repost/excerpt: the quoted voice's name, text and pictures, in one panel. */
@Composable
private fun MomentQuoteCard(
	quote: MomentsQuote,
	workspaceId: String?,
	onImageClick: (List<String>, String) -> Unit,
	/** True when the quoted original is on this page and the panel can jump to it. */
	traceable: Boolean,
	onTrace: () -> Unit,
) {
	Column(
		modifier = Modifier
			.fillMaxWidth()
			.clip(RoundedCornerShape(LocalWorkbenchCorners.current.control))
			.clickable(enabled = traceable, onClick = onTrace)
			.background(
				MaterialTheme.colorScheme.surfaceVariant,
				RoundedCornerShape(LocalWorkbenchCorners.current.control),
			)
			.padding(12.dp),
		verticalArrangement = Arrangement.spacedBy(6.dp),
	) {
		Row(
			verticalAlignment = Alignment.CenterVertically,
			horizontalArrangement = Arrangement.spacedBy(8.dp),
		) {
			MomentAvatar(
				name = quote.author,
				path = quote.avatar,
				workspaceId = workspaceId,
				size = 22.dp,
			)
			Text(
				text = quote.author,
				style = MaterialTheme.typography.labelMedium,
				color = MaterialTheme.colorScheme.onSurface,
				maxLines = 1,
				overflow = TextOverflow.Ellipsis,
			)
		}
		if (quote.text.isNotBlank()) {
			Text(
				text = quote.text,
				style = MaterialTheme.typography.bodyMedium,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
				maxLines = 4,
				overflow = TextOverflow.Ellipsis,
			)
		}
		if (quote.images.isNotEmpty()) {
			Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
				quote.images.take(3).forEach { path ->
					MomentPhoto(
						path = path,
						workspaceId = workspaceId,
						modifier = Modifier.size(64.dp),
						fit = true,
						onClick = { onImageClick(quote.images, path) },
					)
				}
				if (quote.images.size > 3) {
					Text(
						text = "+${quote.images.size - 3}",
						style = MaterialTheme.typography.labelMedium,
						color = MaterialTheme.colorScheme.onSurfaceVariant,
					)
				}
			}
		}
		// Only this navigation label is tappable; there is no like/repost button.
		if (traceable) {
			Text(
				text = stringResource(R.string.moments_page_view_original),
				style = MaterialTheme.typography.labelSmall,
				color = MaterialTheme.colorScheme.primary,
			)
		}
	}
}

/**
 * A frozen poll: the result bars are generated content.
 *
 * There is deliberately no voting control: the user can read the result the
 * story wrote, never change it.
 */
@Composable
private fun MomentPollCard(poll: MomentsPoll) {
	Column(
		modifier = Modifier
			.fillMaxWidth()
			.background(
				MaterialTheme.colorScheme.surfaceVariant,
				RoundedCornerShape(LocalWorkbenchCorners.current.control),
			)
			.padding(12.dp),
		verticalArrangement = Arrangement.spacedBy(8.dp),
	) {
		Row(verticalAlignment = Alignment.CenterVertically) {
			Text(
				text = stringResource(R.string.moments_page_poll),
				style = MaterialTheme.typography.labelMedium,
				color = MaterialTheme.colorScheme.primary,
			)
			Spacer(modifier = Modifier.weight(1f))
			Text(
				text = stringResource(
					R.string.moments_page_poll_votes,
					NumberFormat.getIntegerInstance().format(poll.votes),
				),
				style = MaterialTheme.typography.labelSmall,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
			)
		}
		Text(
			text = poll.question,
			style = MaterialTheme.typography.titleSmall,
			color = MaterialTheme.colorScheme.onSurface,
		)
		poll.options.forEach { option ->
			Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
				Row(verticalAlignment = Alignment.CenterVertically) {
					Text(
						text = option.label,
						style = MaterialTheme.typography.bodyMedium,
						color = MaterialTheme.colorScheme.onSurface,
						modifier = Modifier.weight(1f),
					)
					Text(
						text = "${option.percent}%",
						style = MaterialTheme.typography.labelMedium,
						color = MaterialTheme.colorScheme.onSurfaceVariant,
					)
				}
				Box(
					modifier = Modifier
						.fillMaxWidth()
						.height(4.dp)
						.clip(RoundedCornerShape(percent = 50))
						.background(MaterialTheme.colorScheme.outlineVariant),
				) {
					Box(
						modifier = Modifier
							.fillMaxWidth((option.percent / 100f).coerceIn(0f, 1f))
							.fillMaxSize()
							.background(MaterialTheme.colorScheme.primary),
					)
				}
			}
		}
		Text(
			text = stringResource(R.string.moments_page_poll_note),
			style = MaterialTheme.typography.labelSmall,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
		)
	}
}

/**
 * A long-form post: the diary shape, title, optional lead gallery, then the
 * prose with its inline pictures where the author put them.
 *
 * The pictures sit inside the article at the paragraph the author wrote them
 * after, because a 日志 with a dozen illustrations reads as one piece, not as a
 * text block followed by a separate album. Markdown syntax is stripped only for
 * display -- the stored body keeps it, so a rewind or a copy sees the source.
 */
@Composable
private fun MomentArticleCard(
	article: MomentsArticle,
	workspaceId: String?,
	onImageClick: (List<String>, String) -> Unit,
) {
	val allImages = remember(article) { Moments.articleImages(article) }
	val blocks = remember(article) { Moments.articleBlocks(article.body) }
	Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
		Text(
			text = article.title,
			style = MaterialTheme.typography.titleMedium,
			color = MaterialTheme.colorScheme.onSurface,
		)
		if (article.images.isNotEmpty()) {
			MomentPhotos(
				paths = article.images,
				workspaceId = workspaceId,
				onClick = { path -> onImageClick(allImages, path) },
			)
		}
		blocks.forEach { block ->
			when (block) {
				is MomentsArticleBlock.Text -> RichText(
					text = block.text,
					style = MaterialTheme.typography.bodyMedium,
					color = MaterialTheme.colorScheme.onSurfaceVariant,
				)

				is MomentsArticleBlock.Pictures -> MomentPhotos(
					paths = block.paths,
					workspaceId = workspaceId,
					onClick = { path -> onImageClick(allImages, path) },
				)
			}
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

/** `#话题#` runs in body text: painted in the accent colour, never links. */
private val TopicPattern = Regex("#[^#\\s]{1,24}#")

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
