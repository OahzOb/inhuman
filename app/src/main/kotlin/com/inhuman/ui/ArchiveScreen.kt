package com.inhuman.ui

import com.inhuman.ui.common.WorkbenchIcon
import com.inhuman.ui.common.benchIcon
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import com.inhuman.ui.page.BenchOutlinedTextField as OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.inhuman.R
import com.inhuman.core.data.ConversationSearchHit
import com.inhuman.core.data.db.ConversationEntity
import com.inhuman.core.design.Eyebrow
import com.inhuman.core.design.Hairline
import com.inhuman.core.design.Layout
import com.inhuman.core.design.LocalWorkbenchCorners
import com.inhuman.core.design.comfortableGutter
import com.inhuman.core.design.currentWindowFrame
import java.text.DateFormat
import java.util.Date

/**
 * The archive: conversations taken out of the home list, newest first.
 *
 * A window over the home rather than a destination of its own. Archive was
 * added because the only way to get an old conversation out of the list was to
 * delete it, and "delete" is the one action here that cannot be undone. This
 * screen is the answer to "where did it go?" -- every row can be opened,
 * restored, or permanently deleted through the same confirmation the home list
 * uses.
 *
 * ## What it is not
 *
 * It is not a second permission surface and not a trash can: opening a row is
 * the ordinary chat, restoring writes one column, and the workspace, rewind
 * points and settings were never moved. It has its own search because the home
 * search deliberately does not look in the archive; a search that typed in one
 * list and returned hits from the other would make the archive feel like it
 * had not worked.
 *
 * ## Layout
 *
 * Full-screen on a phone, capped and rounded on a wide window (the scene
 * picker's shape). The list and the search share one column so a result list
 * and the archive list never both scroll.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ArchivedConversationsDialog(
	conversations: List<ConversationEntity>,
	workspaceNames: Map<String, String>,
	agentNames: Map<String, String>,
	query: String,
	results: List<ConversationSearchHit>,
	searching: Boolean,
	error: String?,
	onQueryChange: (String) -> Unit,
	onClearQuery: () -> Unit,
	onClearError: () -> Unit,
	onOpen: (ConversationEntity) -> Unit,
	onOpenHit: (ConversationSearchHit) -> Unit,
	onRestore: (ConversationEntity) -> Unit,
	onRequestDelete: (ConversationEntity) -> Unit,
	onDismiss: () -> Unit,
) {
	val frame = currentWindowFrame()
	val wide = frame.usesTwoPane
	val gutter = if (frame.isCompact) comfortableGutter() else 32.dp
	Dialog(
		onDismissRequest = onDismiss,
		properties = DialogProperties(usePlatformDefaultWidth = false),
	) {
		BoxWithConstraints(
			modifier = Modifier.fillMaxSize(),
			contentAlignment = Alignment.Center,
		) {
			val paneWidth = if (wide) minOf(760.dp, maxWidth * 0.94f) else maxWidth
			val paneHeight = if (wide) maxHeight * 0.92f else maxHeight
			Surface(
				modifier = Modifier
					.width(paneWidth)
					.height(paneHeight),
				shape = if (wide) RoundedCornerShape(LocalWorkbenchCorners.current.pane) else RoundedCornerShape(0.dp),
				color = MaterialTheme.colorScheme.background,
				tonalElevation = if (wide) 6.dp else 0.dp,
			) {
				Column(modifier = Modifier.fillMaxSize()) {
					Row(
						modifier = Modifier
							.fillMaxWidth()
							.padding(horizontal = 8.dp, vertical = 8.dp),
						verticalAlignment = Alignment.CenterVertically,
					) {
						IconButton(onClick = onDismiss) {
							Icon(
								imageVector = benchIcon(WorkbenchIcon.Back, Icons.AutoMirrored.Filled.ArrowBack),
								contentDescription = stringResource(R.string.common_back),
							)
						}
						Column(modifier = Modifier.weight(1f)) {
							Text(
								text = stringResource(R.string.home_archived),
								style = MaterialTheme.typography.titleLarge,
								color = MaterialTheme.colorScheme.onBackground,
								maxLines = 1,
								overflow = TextOverflow.Ellipsis,
							)
							if (query.isBlank()) {
								Text(
									text = pluralStringResource(
										R.plurals.home_archived_count,
										conversations.size,
										conversations.size,
									),
									style = MaterialTheme.typography.labelSmall,
									color = MaterialTheme.colorScheme.onSurfaceVariant,
								)
							}
						}
						if (query.isNotBlank()) {
							TextButton(onClick = onClearQuery) {
								Text(stringResource(R.string.home_search_clear))
							}
						}
					}
					Hairline()
					Column(
						modifier = Modifier
							.fillMaxWidth()
							.weight(1f)
							.padding(horizontal = gutter),
					) {
						Spacer(Modifier.height(10.dp))
						OutlinedTextField(
							value = query,
							onValueChange = onQueryChange,
							modifier = Modifier.fillMaxWidth(),
							singleLine = true,
							shape = MaterialTheme.shapes.small,
							placeholder = {
								Text(
									text = stringResource(R.string.home_archive_search_placeholder),
									style = MaterialTheme.typography.bodyMedium,
									maxLines = 1,
									overflow = TextOverflow.Ellipsis,
								)
							},
							leadingIcon = {
								Icon(
									imageVector = benchIcon(WorkbenchIcon.Search, Icons.Outlined.Search),
									contentDescription = null,
									modifier = Modifier.size(18.dp),
								)
							},
						)
						error?.let { message ->
							Row(
								modifier = Modifier.fillMaxWidth(),
								verticalAlignment = Alignment.CenterVertically,
							) {
								Text(
									text = message,
									style = MaterialTheme.typography.bodySmall,
									color = MaterialTheme.colorScheme.error,
									modifier = Modifier.weight(1f),
								)
								TextButton(onClick = onClearError) {
									Text(stringResource(R.string.common_dismiss))
								}
							}
						}
						if (query.isBlank()) {
							if (conversations.isEmpty()) {
								ArchivedEmptyState()
							} else {
								LazyColumn(
									modifier = Modifier
										.fillMaxWidth()
										.weight(1f),
									contentPadding = PaddingValues(vertical = 6.dp),
								) {
									itemsIndexed(
										items = conversations,
										key = { _, conversation -> conversation.id },
									) { index, conversation ->
										ArchivedConversationRow(
											index = index,
											conversation = conversation,
											workspace = workspaceNames[conversation.workspaceId],
											agentName = agentNames[conversation.agentId],
											onOpen = { onOpen(conversation) },
											onRestore = { onRestore(conversation) },
											onDelete = { onRequestDelete(conversation) },
										)
										Hairline()
									}
								}
							}
						} else {
							Box(
								modifier = Modifier
									.fillMaxWidth()
									.weight(1f),
							) {
								SearchResults(
									query = query,
									results = results,
									searching = searching,
									onOpen = onOpenHit,
								)
							}
						}
					}
				}
			}
		}
	}
}

/**
 * One archived conversation.
 *
 * Deliberately simpler than the home row: no pin, no unread glyph, no live
 * turn. Those describe the list a conversation was taken out of; the archive's
 * only questions are what it is, when it was put away, and the two actions that
 * end its stay.
 */
@Composable
private fun ArchivedConversationRow(
	index: Int,
	conversation: ConversationEntity,
	workspace: String?,
	agentName: String?,
	onOpen: () -> Unit,
	onRestore: () -> Unit,
	onDelete: () -> Unit,
) {
	var menu by remember { mutableStateOf(false) }
	Row(
		modifier = Modifier
			.fillMaxWidth()
			.clickable(onClick = onOpen)
			.padding(vertical = 14.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Text(
			text = (index + 1).toString().padStart(2, '0'),
			modifier = Modifier.width(38.dp),
			style = MaterialTheme.typography.labelSmall,
			color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
		)
		Column(
			modifier = Modifier.weight(1f),
			verticalArrangement = Arrangement.spacedBy(Layout.Space.BetweenCollapsed),
		) {
			Row(verticalAlignment = Alignment.CenterVertically) {
				Text(
					text = conversation.title.ifBlank { stringResource(R.string.home_untitled) },
					style = MaterialTheme.typography.bodyLarge,
					color = MaterialTheme.colorScheme.onBackground,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
					modifier = Modifier.weight(1f, fill = false),
				)
				if (conversation.isRoleplayScene()) {
					Spacer(Modifier.width(8.dp))
					Icon(
						imageVector = benchIcon(WorkbenchIcon.Book, Icons.Outlined.AutoStories),
						contentDescription = stringResource(R.string.home_scene_badge),
						tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.75f),
						modifier = Modifier.size(13.dp),
					)
				}
			}
			val date = archivedDate.format(
				Date(conversation.archivedAt ?: conversation.updatedAt),
			)
			val meta = buildList {
				add(stringResource(R.string.home_archived_on, date))
				if (!workspace.isNullOrBlank() && workspace != conversation.title) {
					add(workspace)
				}
				if (!agentName.isNullOrBlank() && agentName != conversation.title) {
					add(agentName)
				}
			}.joinToString("  ·  ")
			Text(
				text = meta,
				style = MaterialTheme.typography.labelSmall,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
				maxLines = 1,
				overflow = TextOverflow.Ellipsis,
			)
		}
		Box {
			IconButton(onClick = { menu = true }) {
				Icon(
					imageVector = benchIcon(WorkbenchIcon.More, Icons.Filled.MoreVert),
					contentDescription = stringResource(R.string.home_conversation_actions),
					tint = MaterialTheme.colorScheme.onSurfaceVariant,
					modifier = Modifier.size(18.dp),
				)
			}
			DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
				DropdownMenuItem(
					text = { Text(stringResource(R.string.home_restore)) },
					leadingIcon = { Icon(benchIcon(WorkbenchIcon.Archive, Icons.Outlined.Unarchive), contentDescription = null) },
					onClick = {
						menu = false
						onRestore()
					},
				)
				DropdownMenuItem(
					text = { Text(stringResource(R.string.common_delete)) },
					leadingIcon = {
						Icon(
							imageVector = benchIcon(WorkbenchIcon.Delete, Icons.Outlined.Delete),
							contentDescription = null,
							tint = MaterialTheme.colorScheme.error,
						)
					},
					onClick = {
						menu = false
						onDelete()
					},
				)
			}
		}
	}
}

@Composable
private fun ArchivedEmptyState() {
	Column(
		modifier = Modifier
			.fillMaxWidth()
			.padding(top = 38.dp),
		verticalArrangement = Arrangement.spacedBy(10.dp),
	) {
		Eyebrow(stringResource(R.string.home_archived))
		Text(
			text = stringResource(R.string.home_archive_empty_title),
			style = MaterialTheme.typography.headlineSmall,
			color = MaterialTheme.colorScheme.onBackground,
		)
		Text(
			text = stringResource(R.string.home_archive_empty_body),
			style = MaterialTheme.typography.bodyMedium,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
		)
	}
}

/**
 * The date a conversation was archived.
 *
 * Absolute rather than "3 days ago": the row already carries the archive as its
 * subject, and "archived 3 days ago" on something old reads like a countdown
 * someone has to update. One shared formatter, main-thread only, for the same
 * reason as the home list's.
 */
private val archivedDate: DateFormat = DateFormat.getDateInstance(DateFormat.MEDIUM)
