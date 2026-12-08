package com.inhuman.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.ViewCarousel
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.material3.Button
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.inhuman.R
import com.inhuman.core.data.db.AgentEntity
import com.inhuman.core.design.Hairline
import com.inhuman.core.design.LongTextField
import com.inhuman.core.design.LongTextFieldLabels
import com.inhuman.core.design.WideDialog
import com.inhuman.core.design.currentWindowFrame
import com.inhuman.core.engine.roleplay.RoleplayCard
import com.inhuman.core.engine.roleplay.RoleplayField
import com.inhuman.core.engine.roleplay.RoleplayLimitError
import com.inhuman.core.engine.roleplay.RoleplayLimits
import com.inhuman.core.engine.roleplay.RoleplayScene
import com.inhuman.core.engine.roleplay.RoleplayState
import com.inhuman.core.engine.roleplay.RoleplayValidator
import com.inhuman.core.engine.roleplay.StageFooter
import com.inhuman.ui.chat.ImageViewerDialog
import com.inhuman.ui.chat.SceneFooter
import com.inhuman.ui.chat.SceneHeader
import com.inhuman.ui.chat.ScenePageFrame
import com.inhuman.ui.chat.SceneStateHud
import com.inhuman.ui.chat.SceneTheme
import com.inhuman.ui.chat.rememberSceneSkin
import com.inhuman.ui.chat.scenePageBackground
import com.inhuman.ui.roleplay.CardPortrait
import com.inhuman.ui.roleplay.rememberCardImage
import com.inhuman.ui.roleplay.roleplayCardImages
import kotlinx.coroutines.launch

/**
 * The new-scene picker: pick a character, look at what starting it means, then
 * start.
 *
 * ## Two taps in the common case
 *
 * This replaces a form that opened with a source switch, asked which permanent
 * workspace the material lived in, walked a folder tree, asked which assistant
 * was the model, and put five long-text fields before the Start button. The
 * path is now: tap a card, tap Start. Everything the old dialog asked for either
 * has one answer now (the material lives in the workshop; a card's assistant is
 * its model) or is genuinely optional and folded away (the five story fields).
 *
 * ## One list, two presentations
 *
 * An assistant card and a workshop story are both "a character" to the person
 * picking, so they sit in the same list behind the same tap. The list has two
 * presentations: a **wall** of tiles for scanning a shelf, and a **card stack**
 * for looking at one character at a time and swiping between them. The toggle is
 * in the header, both read the same selection, and the choice is kept for the
 * session. The source is a badge and a folder line on the detail, not a mode
 * chosen before anything is visible. A story folder that cannot start a scene
 * stays in the list as a card that needs fixing: a file the user wrote must not
 * silently be absent.
 *
 * ## Layout
 *
 * Phone: the list takes the window; a card replaces it with the detail and a
 * back arrow. Wide window: list and detail side by side, so the choice and its
 * consequence are visible at once. The dialog fills the window on a phone and
 * is capped on a wide one, because a two-pane spread at 1280dp would put a
 * label a hand's width from its value.
 */
@Composable
fun NewSceneGallery(
	state: ScenePickerState,
	onSelect: (String) -> Unit,
	onBack: () -> Unit,
	onDismiss: () -> Unit,
	onChange: ((ScenePickerState) -> ScenePickerState) -> Unit,
	onModelAssistant: (String) -> Unit,
	onStart: () -> Unit,
	onOpenImporter: () -> Unit,
	onCloseImporter: () -> Unit,
	onImport: (String) -> Unit,
	onLayout: (ScenePickerLayout) -> Unit,
	onStackPage: (Int) -> Unit,
	onCopyBuiltin: () -> Unit,
) {
	val frame = currentWindowFrame()
	val wide = frame.usesTwoPane
	Dialog(
		// The dialog's own back handling is the only one a Dialog window sees: a
		// BackHandler in this content registers on the activity's dispatcher,
		// which the dialog's window callback never consults. A phone shows one
		// pane at a time, so back steps from the detail to the wall first; a wide
		// window shows both and back therefore closes.
		onDismissRequest = {
			when {
				state.creating -> Unit
				!wide && state.selected != null -> onBack()
				else -> onDismiss()
			}
		},
		properties = DialogProperties(usePlatformDefaultWidth = false),
	) {
		BoxWithConstraints(
			modifier = Modifier.fillMaxSize(),
			contentAlignment = Alignment.Center,
		) {
			val paneWidth = if (wide) minOf(1120.dp, maxWidth * 0.94f) else maxWidth
			val paneHeight = if (wide) maxHeight * 0.92f else maxHeight
			Surface(
				modifier = Modifier
					.width(paneWidth)
					.height(paneHeight),
				shape = if (wide) RoundedCornerShape(20.dp) else RoundedCornerShape(0.dp),
				color = MaterialTheme.colorScheme.background,
				tonalElevation = if (wide) 6.dp else 0.dp,
			) {
				Column(modifier = Modifier.fillMaxSize()) {
					PickerHeader(
						title = state.selected?.let { card ->
							card.name.ifBlank { stringResource(R.string.home_unnamed) }
						} ?: stringResource(R.string.scene_title),
						back = !wide && state.selected != null,
						busy = state.creating,
						// The presentation choice is a list choice: it is offered
						// while the list is visible, which on a phone is the list
						// pane only, and on a wide window is always.
						layout = if (wide || state.selected == null) state.layout else null,
						onLayout = onLayout,
						onBack = onBack,
						onDismiss = onDismiss,
					)
					HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
					if (wide) {
						Row(modifier = Modifier.weight(1f)) {
							SceneListPane(
								state = state,
								onSelect = onSelect,
								onOpenImporter = onOpenImporter,
								onLayout = onLayout,
								onStackPage = onStackPage,
								modifier = Modifier
									.weight(0.56f)
									.fillMaxHeight(),
							)
							Box(
								modifier = Modifier
									.width(1.dp)
									.fillMaxHeight()
									.background(MaterialTheme.colorScheme.outlineVariant),
							)
							if (state.selected == null) {
								SelectACardHint(
									modifier = Modifier
										.weight(1f)
										.fillMaxHeight(),
								)
							} else {
								SceneCardDetail(
									state = state,
									onChange = onChange,
									onModelAssistant = onModelAssistant,
									onStart = onStart,
								onCopyBuiltin = onCopyBuiltin,
									modifier = Modifier.weight(1f),
								)
							}
						}
					} else if (state.selected == null) {
						SceneListPane(
							state = state,
							onSelect = onSelect,
							onOpenImporter = onOpenImporter,
							onLayout = onLayout,
							onStackPage = onStackPage,
							modifier = Modifier.weight(1f),
						)
					} else {
						SceneCardDetail(
							state = state,
							onChange = onChange,
							onModelAssistant = onModelAssistant,
							onStart = onStart,
								onCopyBuiltin = onCopyBuiltin,
							modifier = Modifier.weight(1f),
						)
					}
				}
			}
		}
	}

	state.importCandidates?.let { candidates ->
		SceneImportDialog(
			candidates = candidates,
			loading = state.importLoading,
			busyKey = state.importBusy,
			error = state.importError,
			onImport = onImport,
			onDismiss = onCloseImporter,
		)
	}
}

@Composable
private fun PickerHeader(
	title: String,
	back: Boolean,
	busy: Boolean,
	/** Null hides the presentation toggle; non-null is what the list currently uses. */
	layout: ScenePickerLayout?,
	onLayout: (ScenePickerLayout) -> Unit,
	onBack: () -> Unit,
	onDismiss: () -> Unit,
) {
	Row(
		modifier = Modifier
			.fillMaxWidth()
			.padding(horizontal = 8.dp, vertical = 8.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		if (back) {
			IconButton(onClick = onBack, enabled = !busy) {
				Icon(
					imageVector = Icons.AutoMirrored.Filled.ArrowBack,
					contentDescription = stringResource(R.string.common_back),
				)
			}
		} else {
			Spacer(Modifier.width(8.dp))
		}
		Text(
			text = title,
			style = MaterialTheme.typography.titleLarge,
			color = MaterialTheme.colorScheme.onBackground,
			maxLines = 1,
			overflow = TextOverflow.Ellipsis,
			modifier = Modifier.weight(1f),
		)
		if (layout != null) {
			// Three presentations, three explicit controls. A single cycling
			// button was fine for two; with a shelf it would hide one of the
			// three behind an extra tap and an unstated order.
			Row(verticalAlignment = Alignment.CenterVertically) {
				LayoutButton(
					selected = layout == ScenePickerLayout.Wall,
					icon = Icons.Filled.GridView,
					label = stringResource(R.string.scene_picker_switch_wall),
					enabled = !busy,
					onClick = { onLayout(ScenePickerLayout.Wall) },
				)
				LayoutButton(
					selected = layout == ScenePickerLayout.Stack,
					icon = Icons.Filled.ViewCarousel,
					label = stringResource(R.string.scene_picker_switch_stack),
					enabled = !busy,
					onClick = { onLayout(ScenePickerLayout.Stack) },
				)
				LayoutButton(
					selected = layout == ScenePickerLayout.Shelf,
					icon = Icons.Outlined.AutoStories,
					label = stringResource(R.string.scene_picker_switch_shelf),
					enabled = !busy,
					onClick = { onLayout(ScenePickerLayout.Shelf) },
				)
			}
		}
		IconButton(onClick = onDismiss, enabled = !busy) {
			Icon(
				imageVector = Icons.Filled.Close,
				contentDescription = stringResource(R.string.chat_close),
			)
		}
	}
}

/** One of the three presentation choices: explicit, selected, and named for TalkBack. */
@Composable
private fun LayoutButton(
	selected: Boolean,
	icon: ImageVector,
	label: String,
	enabled: Boolean,
	onClick: () -> Unit,
) {
	IconButton(onClick = onClick, enabled = enabled) {
		Icon(
			imageVector = icon,
			contentDescription = label,
			tint = if (selected) {
				MaterialTheme.colorScheme.primary
			} else {
				MaterialTheme.colorScheme.onSurfaceVariant
			},
		)
	}
}

/**
 * The list pane: the wall or the card stack, over the same state.
 *
 * Both share one loading state, one empty state, one import door and one
 * selection, so switching presentation never loses what the user was looking
 * at; only the arrangement changes.
 */
@Composable
private fun SceneListPane(
	state: ScenePickerState,
	onSelect: (String) -> Unit,
	onOpenImporter: () -> Unit,
	onLayout: (ScenePickerLayout) -> Unit,
	onStackPage: (Int) -> Unit,
	modifier: Modifier = Modifier,
) {
	when (state.layout) {
		ScenePickerLayout.Wall -> SceneCardWall(
			state = state,
			onSelect = onSelect,
			onOpenImporter = onOpenImporter,
			modifier = modifier,
		)

		ScenePickerLayout.Stack -> SceneCardDeck(
			state = state,
			onSelect = onSelect,
			onOpenImporter = onOpenImporter,
			onStackPage = onStackPage,
			modifier = modifier,
		)

		ScenePickerLayout.Shelf -> SceneCardShelf(
			state = state,
			onSelect = onSelect,
			onOpenImporter = onOpenImporter,
			modifier = modifier,
		)
	}
}

/** What this pane is, and the door to old stories. Shared by both presentations. */
@Composable
private fun PickerLead(onOpenImporter: () -> Unit) {
	Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
		Text(
			text = stringResource(R.string.scene_picker_intro),
			style = MaterialTheme.typography.bodySmall,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
		)
		TextButton(onClick = onOpenImporter) {
			Text(stringResource(R.string.scene_picker_import))
		}
	}
}

/** The last import's line, and the create/load failure, above the cards. */
@Composable
private fun PickerFeedback(state: ScenePickerState) {
	Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
		state.notice?.let { notice ->
			Text(
				text = notice,
				style = MaterialTheme.typography.bodySmall,
				color = MaterialTheme.colorScheme.primary,
			)
		}
		state.error?.let { error ->
			Text(
				text = error,
				style = MaterialTheme.typography.bodySmall,
				color = MaterialTheme.colorScheme.error,
			)
		}
	}
}

@Composable
private fun PickerLoading(modifier: Modifier = Modifier) {
	Box(
		modifier = modifier.fillMaxWidth(),
		contentAlignment = Alignment.Center,
	) {
		Column(
			horizontalAlignment = Alignment.CenterHorizontally,
			verticalArrangement = Arrangement.spacedBy(12.dp),
		) {
			CircularProgressIndicator()
			Text(
				text = stringResource(R.string.scene_picker_loading),
				style = MaterialTheme.typography.bodyMedium,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
			)
		}
	}
}

@Composable
private fun PickerEmpty() {
	Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
		Text(
			text = stringResource(R.string.scene_picker_empty_title),
			style = MaterialTheme.typography.titleMedium,
			color = MaterialTheme.colorScheme.onSurface,
		)
		Text(
			text = stringResource(R.string.scene_picker_empty_body),
			style = MaterialTheme.typography.bodyMedium,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
		)
	}
}

/** The wall itself: the two sections, the import door, and the near-empty states. */
@Composable
private fun SceneCardWall(
	state: ScenePickerState,
	onSelect: (String) -> Unit,
	onOpenImporter: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val frame = currentWindowFrame()
	// The wall is narrower than the window whenever the detail pane is open, so
	// the column count follows the pane rather than the device.
	val columns = if (frame.usesTwoPane) 3 else 2
	if (state.loading) {
		Box(
			modifier = modifier,
			contentAlignment = Alignment.Center,
		) {
			PickerLoading()
		}
		return
	}
	LazyColumn(
		modifier = modifier,
		contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
		verticalArrangement = Arrangement.spacedBy(12.dp),
	) {
		item { PickerLead(onOpenImporter) }
		item { PickerFeedback(state) }
		if (state.cards.isEmpty()) {
			item { PickerEmpty() }
			return@LazyColumn
		}
		val assistantCards = state.assistantCards
		if (assistantCards.isNotEmpty()) {
			item {
				WallSectionHeading(
					text = stringResource(R.string.scene_picker_characters, assistantCards.size),
				)
			}
			assistantCards.chunked(columns).forEach { row ->
				item(key = "assistants:" + row.joinToString { it.key }) {
					CardRow(
						row = row,
						columns = columns,
						selectedKey = state.selectedKey,
						workshopId = state.workshopId,
						onSelect = onSelect,
					)
				}
			}
		}
		if (state.storyCards.isNotEmpty()) {
			item {
				WallSectionHeading(
					text = stringResource(R.string.scene_picker_stories, state.storyCards.size),
				)
			}
			state.storyCards.chunked(columns).forEachIndexed { index, row ->
				item(key = "stories:$index") {
					CardRow(
						row = row,
						columns = columns,
						selectedKey = state.selectedKey,
						workshopId = state.workshopId,
						onSelect = onSelect,
					)
				}
			}
		}
		if (state.builtinCards.isNotEmpty()) {
			item {
				WallSectionHeading(
					text = stringResource(R.string.scene_picker_builtins, state.builtinCards.size),
				)
			}
			state.builtinCards.chunked(columns).forEachIndexed { index, row ->
				item(key = "builtins:$index") {
					CardRow(
						row = row,
						columns = columns,
						selectedKey = state.selectedKey,
						workshopId = state.workshopId,
						onSelect = onSelect,
					)
				}
			}
		}
	}
}

/**
 * The shelf: one row of covers per source, with a shelf line under each row.
 *
 * It is the same list and the same selection as the wall and the stack. The
 * difference is what it shows: a cover is made from the character's own scene
 * palette, typeface and ornament, so a shelf of scenes reads as a shelf of
 * worlds rather than a list of names. A broken story stays on the shelf with an
 * error border; absence would make a file the user wrote a mystery.
 */
@Composable
private fun SceneCardShelf(
	state: ScenePickerState,
	onSelect: (String) -> Unit,
	onOpenImporter: () -> Unit,
	modifier: Modifier = Modifier,
) {
	if (state.loading) {
		Box(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
			PickerLoading()
		}
		return
	}
	LazyColumn(
		modifier = modifier,
		contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
		verticalArrangement = Arrangement.spacedBy(18.dp),
	) {
		item { PickerLead(onOpenImporter) }
		item { PickerFeedback(state) }
		if (state.cards.isEmpty()) {
			item { PickerEmpty() }
			return@LazyColumn
		}
		if (state.assistantCards.isNotEmpty()) {
			item {
				WallSectionHeading(
					text = stringResource(R.string.scene_picker_characters, state.assistantCards.size),
				)
			}
			item(key = "shelf:assistants") {
				ShelfRow(
					cards = state.assistantCards,
					selectedKey = state.selectedKey,
					workshopId = state.workshopId,
					onSelect = onSelect,
				)
			}
		}
		if (state.storyCards.isNotEmpty()) {
			item {
				WallSectionHeading(
					text = stringResource(R.string.scene_picker_stories, state.storyCards.size),
				)
			}
			item(key = "shelf:stories") {
				ShelfRow(
					cards = state.storyCards,
					selectedKey = state.selectedKey,
					workshopId = state.workshopId,
					onSelect = onSelect,
				)
			}
		}
		if (state.builtinCards.isNotEmpty()) {
			item {
				WallSectionHeading(
					text = stringResource(R.string.scene_picker_builtins, state.builtinCards.size),
				)
			}
			item(key = "shelf:builtins") {
				ShelfRow(
					cards = state.builtinCards,
					selectedKey = state.selectedKey,
					workshopId = state.workshopId,
					onSelect = onSelect,
				)
			}
		}
	}
}

@Composable
private fun ShelfRow(
	cards: List<SceneCard>,
	selectedKey: String?,
	workshopId: String?,
	onSelect: (String) -> Unit,
) {
	Column {
		LazyRow(
			horizontalArrangement = Arrangement.spacedBy(12.dp),
			contentPadding = PaddingValues(vertical = 2.dp),
		) {
			items(cards, key = { it.key }) { card ->
				SceneCoverBook(
					card = card,
					selected = card.key == selectedKey,
					workshopId = workshopId,
					onClick = { onSelect(card.key) },
				)
			}
		}
		Spacer(Modifier.height(8.dp))
		Hairline()
	}
}

/**
 * One book on the shelf: the scene's palette as a cover, its face (or first
 * letter) in the middle, its name at the foot and its source at the head.
 */
@Composable
private fun SceneCoverBook(
	card: SceneCard,
	selected: Boolean,
	workshopId: String?,
	onClick: () -> Unit,
) {
	val skin = rememberSceneSkin(card.stage)
	val name = card.name.ifBlank { stringResource(R.string.home_unnamed) }
	// A card with a picture puts its face where the letter was; a text-only
	// card keeps the cover it has always had.
	val pictures = roleplayCardImages(card.roleplayCard())
	val portraitPath = pictures.firstOrNull()
	val portrait = if (portraitPath != null) {
		rememberCardImage(workshopId, portraitPath, maxDimension = 192)
	} else {
		null
	}
	val cover: @Composable () -> Unit = {
		val shape = RoundedCornerShape(6.dp)
		Box(
			modifier = Modifier
				.width(132.dp)
				.height(196.dp)
				.clip(shape)
				.then(
					if (skin != null) {
						Modifier.scenePageBackground(skin)
					} else {
						Modifier.background(MaterialTheme.colorScheme.surface)
					},
				)
				.border(
					width = if (selected) 2.dp else 1.dp,
					color = when {
						card.problem -> MaterialTheme.colorScheme.error
						selected -> MaterialTheme.colorScheme.primary
						else -> MaterialTheme.colorScheme.outlineVariant
					},
					shape = shape,
				)
				.clickable(onClick = onClick)
				.padding(12.dp),
		) {
			Column(modifier = Modifier.fillMaxSize()) {
				Text(
					text = sceneCardSourceLabel(card),
					style = MaterialTheme.typography.labelSmall,
					color = if (card.problem) {
						MaterialTheme.colorScheme.error
					} else {
						MaterialTheme.colorScheme.onSurfaceVariant
					},
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
				)
				Spacer(Modifier.weight(1f))
				if (!card.problem && pictures.isNotEmpty()) {
					CardPortrait(
						image = portrait,
						name = name,
						modifier = Modifier.align(Alignment.CenterHorizontally),
						size = 56.dp,
					)
				} else {
					Text(
						text = if (card.problem) "!" else monogramOf(name),
						style = MaterialTheme.typography.displayMedium,
						color = if (card.problem) {
							MaterialTheme.colorScheme.error
						} else {
							MaterialTheme.colorScheme.primary
						},
						maxLines = 1,
						overflow = TextOverflow.Clip,
					)
				}
				Spacer(Modifier.weight(1f))
				Box(
					modifier = Modifier
						.width(18.dp)
						.height(2.dp)
						.background(MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)),
				)
				Spacer(Modifier.height(6.dp))
				Text(
					text = name,
					style = MaterialTheme.typography.titleSmall,
					color = MaterialTheme.colorScheme.onSurface,
					maxLines = 2,
					overflow = TextOverflow.Ellipsis,
				)
			}
		}
	}
	if (skin != null) SceneTheme(skin) { cover() } else cover()
}

/**
 * A first letter or two for a cover.
 *
 * A Latin name with words gets its initials (up to two); a CJK name gets its
 * first meaningful character. Punctuation-only names fall back to the first
 * character rather than an empty cover.
 */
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

/**
 * The card stack: one character at a time, swiped left or right, tapped for the
 * detail.
 *
 * ## Why a stack as well as a wall
 *
 * The wall is for scanning a shelf; the stack is for deciding about one
 * character, where the text can be read at a size the wall's tiles cannot give
 * it. Both read the same list and set the same selection, so switching does not
 * lose the choice -- and a phone that opens a detail and comes back lands on the
 * card it was looking at, not on the first one.
 *
 * ## The stack look
 *
 * Two still hairline cards sit behind the pager, offset and scaled down, so the
 * card on top reads as the front of a stack rather than a lone carousel page.
 * The grabbed card tilts slightly while dragging; the incoming one stays
 * upright, which is what makes the gesture read as peeling a card off.
 *
 * A story that cannot start a scene is in the deck too: it is a card the user
 * needs to see and fix, not a folder to hide.
 */
@Composable
private fun SceneCardDeck(
	state: ScenePickerState,
	onSelect: (String) -> Unit,
	onOpenImporter: () -> Unit,
	onStackPage: (Int) -> Unit,
	modifier: Modifier = Modifier,
) {
	if (state.loading) {
		Column(modifier = modifier.fillMaxWidth()) {
			PickerLead(onOpenImporter)
			PickerLoading(modifier = Modifier.weight(1f))
		}
		return
	}
	if (state.cards.isEmpty()) {
		Column(
			modifier = modifier
				.fillMaxWidth()
				.padding(horizontal = 20.dp, vertical = 14.dp),
			verticalArrangement = Arrangement.spacedBy(12.dp),
		) {
			PickerLead(onOpenImporter)
			PickerFeedback(state)
			PickerEmpty()
		}
		return
	}
	val cards = state.cards
	val pagerState = rememberPagerState(
		initialPage = deckStartIndex(cards.size, state.stackIndex),
		pageCount = { cards.size },
	)
	LaunchedEffect(pagerState.currentPage) { onStackPage(pagerState.currentPage) }
	val scope = rememberCoroutineScope()
	Column(modifier = modifier.fillMaxWidth()) {
		Column(
			modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
			verticalArrangement = Arrangement.spacedBy(4.dp),
		) {
			PickerLead(onOpenImporter)
			PickerFeedback(state)
		}
		BoxWithConstraints(
			modifier = Modifier
				.weight(1f)
				.fillMaxWidth()
				.padding(horizontal = 20.dp, vertical = 8.dp),
			contentAlignment = Alignment.Center,
		) {
			val cardWidth = minOf(maxWidth, 420.dp)
			val cardHeight = minOf(maxHeight, 560.dp)
			DeckUnderCard(offsetY = 18.dp, scale = 0.94f, width = cardWidth, height = cardHeight)
			DeckUnderCard(offsetY = 9.dp, scale = 0.97f, width = cardWidth, height = cardHeight)
			HorizontalPager(
				state = pagerState,
				modifier = Modifier.fillMaxSize(),
				beyondViewportPageCount = 1,
			) { page ->
				val offset = (pagerState.currentPage - page) + pagerState.currentPageOffsetFraction
				val isCurrent = page == pagerState.currentPage
				Box(
					modifier = Modifier
						.fillMaxSize()
						.graphicsLayer {
							rotationZ = if (isCurrent) offset * 4f else 0f
							val scale = if (isCurrent) 1f else 0.97f
							scaleX = scale
							scaleY = scale
						},
					contentAlignment = Alignment.Center,
				) {
					val card = cards[page]
					DeckCard(
						card = card,
						workshopId = state.workshopId,
						onClick = { onSelect(card.key) },
						modifier = Modifier
							.width(cardWidth)
							.height(cardHeight),
					)
				}
			}
		}
		DeckControls(
			position = pagerState.currentPage + 1,
			total = cards.size,
			card = cards[pagerState.currentPage.coerceIn(0, cards.lastIndex)],
			canPrevious = pagerState.currentPage > 0,
			canNext = pagerState.currentPage < cards.lastIndex,
			onPrevious = {
				scope.launch {
					pagerState.animateScrollToPage((pagerState.currentPage - 1).coerceAtLeast(0))
				}
			},
			onNext = {
				scope.launch {
					pagerState.animateScrollToPage((pagerState.currentPage + 1).coerceAtMost(cards.lastIndex))
				}
			},
		)
	}
}

/** One still card behind the front one: the depth that makes the deck a deck. */
@Composable
private fun DeckUnderCard(offsetY: Dp, scale: Float, width: Dp, height: Dp) {
	Box(
		modifier = Modifier
			.width(width)
			.height(height)
			.graphicsLayer {
				translationY = offsetY.toPx()
				scaleX = scale
				scaleY = scale
			}
			.clip(RoundedCornerShape(14.dp))
			.background(MaterialTheme.colorScheme.background)
			.border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp)),
	)
}

/**
 * The front card of the deck.
 *
 * Larger than a wall tile on purpose: the stack exists so one character's text
 * is readable before opening the detail. The story's own material (page style
 * kicker, status and opening counts) is listed here because it is what makes
 * two characters with similar names different.
 */
@Composable
private fun DeckCard(
	card: SceneCard,
	workshopId: String?,
	onClick: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val skin = rememberSceneSkin(card.stage)
	val name = card.name.ifBlank { stringResource(R.string.home_unnamed) }
	val pictures = roleplayCardImages(card.roleplayCard())
	val portraitPath = pictures.firstOrNull()
	val portrait = if (portraitPath != null) {
		rememberCardImage(workshopId, portraitPath, maxDimension = 192)
	} else {
		null
	}
	Column(
		modifier = modifier
			.clip(RoundedCornerShape(14.dp))
			.background(MaterialTheme.colorScheme.background)
			.border(
				width = 1.dp,
				color = if (card.problem) {
					MaterialTheme.colorScheme.error.copy(alpha = 0.7f)
				} else {
					MaterialTheme.colorScheme.outlineVariant
				},
				shape = RoundedCornerShape(14.dp),
			)
			.clickable(onClick = onClick),
	) {
		// The body scrolls so a short window (a landscape phone gives the deck
		// barely 150dp) clips nothing silently; the footer stays pinned.
		Column(
			modifier = Modifier
				.weight(1f)
				.verticalScroll(rememberScrollState())
				.padding(horizontal = 22.dp, vertical = 20.dp),
			verticalArrangement = Arrangement.spacedBy(8.dp),
		) {
			Row(
				modifier = Modifier.fillMaxWidth(),
				verticalAlignment = Alignment.CenterVertically,
				horizontalArrangement = Arrangement.spacedBy(6.dp),
			) {
				if (skin != null) {
					Box(
						modifier = Modifier
							.size(7.dp)
							.background(skin.accent, CircleShape),
					)
				}
				Text(
					text = sceneCardSourceLabel(card),
					style = MaterialTheme.typography.labelSmall,
					color = if (card.problem) {
						MaterialTheme.colorScheme.error
					} else {
						MaterialTheme.colorScheme.onSurfaceVariant
					},
				)
			}
			if (pictures.isNotEmpty()) {
				Row(
					modifier = Modifier.fillMaxWidth(),
					verticalAlignment = Alignment.CenterVertically,
					horizontalArrangement = Arrangement.spacedBy(12.dp),
				) {
					CardPortrait(image = portrait, name = name, size = 48.dp)
					Text(
						text = name,
						style = MaterialTheme.typography.headlineSmall,
						color = MaterialTheme.colorScheme.onSurface,
						maxLines = 2,
						overflow = TextOverflow.Ellipsis,
						modifier = Modifier.weight(1f),
					)
				}
			} else {
				Text(
					text = name,
					style = MaterialTheme.typography.headlineSmall,
					color = MaterialTheme.colorScheme.onSurface,
					maxLines = 2,
					overflow = TextOverflow.Ellipsis,
				)
			}
			if (card.description.isNotEmpty()) {
				Text(
					text = card.description,
					style = MaterialTheme.typography.bodyMedium,
					color = MaterialTheme.colorScheme.onSurfaceVariant,
					maxLines = 5,
					overflow = TextOverflow.Ellipsis,
				)
			}
			// The two things that make a character recognisable before any detail:
			// the setting this story happens in, and the first line the character
			// actually says. Both are content, not metadata, so they get reading type.
			if (card is SceneCard.Builtin) {
				Text(
					text = card.lesson,
					style = MaterialTheme.typography.bodySmall,
					color = MaterialTheme.colorScheme.primary,
					maxLines = 3,
					overflow = TextOverflow.Ellipsis,
				)
			}
			card.storyScene()?.premise?.trim()?.takeIf { it.isNotEmpty() }?.let { premise ->
				Text(
					text = premise,
					style = MaterialTheme.typography.bodyMedium,
					color = MaterialTheme.colorScheme.onSurfaceVariant,
					maxLines = 3,
					overflow = TextOverflow.Ellipsis,
				)
			}
			val greeting = when (card) {
				is SceneCard.Assistant -> card.card.greeting
				is SceneCard.Story -> card.story.card.greeting
				is SceneCard.Builtin -> card.builtin.card.greeting
				is SceneCard.Broken -> ""
			}
			if (greeting.isNotBlank()) {
				Hairline()
				Text(
					text = greeting,
					style = MaterialTheme.typography.bodyLarge,
					color = MaterialTheme.colorScheme.onSurface,
					maxLines = 5,
					overflow = TextOverflow.Ellipsis,
				)
			}
			card.materialLabel()?.let { label ->
				Text(
					text = label,
					style = MaterialTheme.typography.labelSmall,
					color = MaterialTheme.colorScheme.onSurfaceVariant,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
				)
			}
			val scene = card.storyScene()
			if (scene != null) {
				scene.stage?.kicker?.takeIf { it.isNotBlank() }?.let { kicker ->
					Text(
						text = kicker,
						style = MaterialTheme.typography.labelMedium,
						color = MaterialTheme.colorScheme.primary,
					)
				}
				scene.state?.let { status ->
					Text(
						text = stringResource(
							R.string.scene_picker_status_summary,
							status.scene.size,
							status.people.size,
						),
						style = MaterialTheme.typography.labelSmall,
						color = MaterialTheme.colorScheme.onSurfaceVariant,
					)
				}
				scene.opening?.let { opening ->
					Text(
						text = stringResource(R.string.scene_picker_opening_count, opening.fields.size),
						style = MaterialTheme.typography.labelSmall,
						color = MaterialTheme.colorScheme.onSurfaceVariant,
					)
				}
			}
			if (card.materialWarnings().isNotEmpty()) {
				Text(
					text = stringResource(R.string.scene_picker_warnings),
					style = MaterialTheme.typography.labelSmall,
					color = MaterialTheme.colorScheme.onSurfaceVariant,
				)
			}
			if (card is SceneCard.Broken) {
				Text(
					text = stringResource(R.string.scene_picker_broken_section),
					style = MaterialTheme.typography.labelMedium,
					color = MaterialTheme.colorScheme.error,
				)
				card.issues.filter { !it.warning }.take(2).forEach { issue ->
					Text(
						text = issue.render(),
						style = MaterialTheme.typography.bodySmall,
						color = MaterialTheme.colorScheme.error,
						maxLines = 2,
						overflow = TextOverflow.Ellipsis,
					)
				}
				card.reason?.let { reason ->
					Text(
						text = reason,
						style = MaterialTheme.typography.bodySmall,
						color = MaterialTheme.colorScheme.error,
						maxLines = 2,
						overflow = TextOverflow.Ellipsis,
					)
				}
			}
		}
		Hairline(modifier = Modifier.padding(horizontal = 22.dp))
		Text(
			text = stringResource(R.string.scene_picker_deck_hint),
			style = MaterialTheme.typography.labelMedium,
			color = MaterialTheme.colorScheme.primary,
			modifier = Modifier.padding(start = 22.dp, end = 22.dp, top = 12.dp, bottom = 20.dp),
		)
	}
}

/** Page arrows and where the deck is; the counter is the position, not a name. */
@Composable
private fun DeckControls(
	position: Int,
	total: Int,
	card: SceneCard,
	canPrevious: Boolean,
	canNext: Boolean,
	onPrevious: () -> Unit,
	onNext: () -> Unit,
) {
	Row(
		modifier = Modifier
			.fillMaxWidth()
			.padding(horizontal = 20.dp, vertical = 12.dp),
		verticalAlignment = Alignment.CenterVertically,
		horizontalArrangement = Arrangement.spacedBy(8.dp),
	) {
		IconButton(onClick = onPrevious, enabled = canPrevious) {
			Icon(
				imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
				contentDescription = stringResource(R.string.scene_picker_previous),
			)
		}
		Text(
			text = stringResource(
				R.string.scene_picker_deck_position,
				position,
				total,
				sceneCardSourceLabel(card),
			),
			style = MaterialTheme.typography.labelMedium,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
			textAlign = TextAlign.Center,
			modifier = Modifier.weight(1f),
		)
		IconButton(onClick = onNext, enabled = canNext) {
			Icon(
				imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
				contentDescription = stringResource(R.string.scene_picker_next),
			)
		}
	}
}

/** The one source-badge vocabulary: the tile, the deck and its counter share it. */
@Composable
private fun sceneCardSourceLabel(card: SceneCard): String = stringResource(
	when (card) {
		is SceneCard.Assistant -> R.string.scene_picker_source_assistant
		is SceneCard.Story -> R.string.scene_picker_source_story
		is SceneCard.Builtin -> R.string.scene_picker_source_builtin
		is SceneCard.Broken -> R.string.scene_picker_source_broken
	},
)

@Composable
private fun WallSectionHeading(text: String) {
	Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
		Text(
			text = text,
			style = MaterialTheme.typography.labelLarge,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
		)
		Hairline()
	}
}

/** One row of tiles, equal height so the bounds read as one wall. */
@Composable
private fun CardRow(
	row: List<SceneCard>,
	columns: Int,
	selectedKey: String?,
	workshopId: String?,
	onSelect: (String) -> Unit,
) {
	Row(
		modifier = Modifier
			.fillMaxWidth()
			.height(IntrinsicSize.Max),
		horizontalArrangement = Arrangement.spacedBy(10.dp),
	) {
		row.forEach { card ->
			SceneCardTile(
				card = card,
				selected = card.key == selectedKey,
				workshopId = workshopId,
				onClick = { onSelect(card.key) },
				modifier = Modifier
					.weight(1f)
					.fillMaxHeight(),
			)
		}
		// A last row with one card must not stretch to double width: the empty
		// weight keeps the grid the grid.
		repeat(columns - row.size) {
			Spacer(Modifier.weight(1f))
		}
	}
}

/**
 * One character card.
 *
 * A card, not a chip: this is the thing being chosen, and the tile carries the
 * name, the one-line reminder and the source. The border is the whole selected
 * state -- the design system draws cards as hairlines rather than elevated
 * surfaces.
 */
@Composable
private fun SceneCardTile(
	card: SceneCard,
	selected: Boolean,
	workshopId: String?,
	onClick: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val skin = rememberSceneSkin(card.stage)
	val name = card.name.ifBlank { stringResource(R.string.home_unnamed) }
	// The tile has no monogram to replace: a picture-less card keeps the text
	// tile it has always been, and only a card with pictures gains a face.
	val pictures = roleplayCardImages(card.roleplayCard())
	val portraitPath = pictures.firstOrNull()
	val portrait = if (portraitPath != null) {
		rememberCardImage(workshopId, portraitPath, maxDimension = 128)
	} else {
		null
	}
	Column(
		modifier = modifier
			.clip(RoundedCornerShape(10.dp))
			.background(
				if (selected) {
					MaterialTheme.colorScheme.surface
				} else {
					MaterialTheme.colorScheme.background
				},
			)
			.border(
				width = if (selected) 2.dp else 1.dp,
				color = if (selected) {
					MaterialTheme.colorScheme.primary
				} else {
					MaterialTheme.colorScheme.outlineVariant
				},
				shape = RoundedCornerShape(10.dp),
			)
			.clickable(onClick = onClick)
			.padding(horizontal = 14.dp, vertical = 12.dp),
		verticalArrangement = Arrangement.spacedBy(5.dp),
	) {
		Row(
			modifier = Modifier.fillMaxWidth(),
			verticalAlignment = Alignment.CenterVertically,
			horizontalArrangement = Arrangement.spacedBy(6.dp),
		) {
			if (skin != null) {
				Box(
					modifier = Modifier
						.size(6.dp)
						.background(skin.accent, CircleShape),
				)
			}
			Text(
				text = sceneCardSourceLabel(card),
				style = MaterialTheme.typography.labelSmall,
				color = if (card.problem) {
					MaterialTheme.colorScheme.error
				} else {
					MaterialTheme.colorScheme.onSurfaceVariant
				},
			)
			// The face sits in the corner, not beside the name: on a two-column
			// phone wall the words only have ~120dp and a portrait in that row
			// would ellipsize every character with a long name.
			if (pictures.isNotEmpty()) {
				Spacer(Modifier.weight(1f))
				CardPortrait(image = portrait, name = name, size = 40.dp)
			}
		}
		Text(
			text = name,
			style = MaterialTheme.typography.titleMedium,
			color = MaterialTheme.colorScheme.onSurface,
			maxLines = 2,
			overflow = TextOverflow.Ellipsis,
		)
		if (card.description.isNotEmpty() || card is SceneCard.Builtin) {
			Text(
				// An example tile says what it teaches; the character's own blurb
				// is a tap away in the detail, and the lesson is what the shelf is
				// for.
				text = if (card is SceneCard.Builtin) card.lesson else card.description,
				style = MaterialTheme.typography.bodySmall,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
				maxLines = 3,
				overflow = TextOverflow.Ellipsis,
			)
		}
	}
}

/** The wide layout's right pane before anything is selected. */
@Composable
private fun SelectACardHint(modifier: Modifier = Modifier) {
	Box(modifier = modifier.padding(24.dp), contentAlignment = Alignment.Center) {
		Text(
			text = stringResource(R.string.scene_picker_select_hint),
			style = MaterialTheme.typography.bodyMedium,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
		)
	}
}

/** The selected character in full, with the one editable decision folded away. */
@Composable
private fun SceneCardDetail(
	state: ScenePickerState,
	onChange: ((ScenePickerState) -> ScenePickerState) -> Unit,
	onModelAssistant: (String) -> Unit,
	onStart: () -> Unit,
	onCopyBuiltin: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val card = state.selected ?: return
	var fieldsOpen by rememberSaveable(state.selectedKey) { mutableStateOf(false) }
	var choosingModel by rememberSaveable(state.selectedKey) { mutableStateOf(false) }
	// A length error is only actionable next to the field, so breaking a limit
	// opens the fields rather than showing a Start button that refuses to work.
	val errors = state.sceneErrors.associateBy { it.field }
	val showFields = fieldsOpen || errors.isNotEmpty()
	val labels = LongTextFieldLabels(
		importAction = stringResource(R.string.agents_prompt_import_action),
		writeAction = stringResource(R.string.agents_prompt_write_action),
		editAction = stringResource(R.string.agents_prompt_edit_action),
		doneAction = stringResource(R.string.common_done),
		cancelAction = stringResource(R.string.roleplay_cancel),
	)

	Column(modifier = modifier.fillMaxHeight()) {
		Column(
			modifier = Modifier
				.weight(1f)
				.verticalScroll(rememberScrollState())
				.padding(horizontal = 20.dp, vertical = 14.dp),
			verticalArrangement = Arrangement.spacedBy(18.dp),
		) {
			ScenePagePreview(
				card = card,
				sceneText = state,
			)
			// A story imported moments ago is selected here, so the confirmation
			// has to be where the user is; the wall shows it too for when they go
			// back to pick another.
			state.notice?.let { notice ->
				Text(
					text = notice,
					style = MaterialTheme.typography.bodySmall,
					color = MaterialTheme.colorScheme.primary,
				)
			}

			// The card's pictures, above its text: a face is what makes two
			// cards with similar names different, and looking is a reading move
			// that writes nothing.
			CardPicturesSection(card = card, workshopId = state.workshopId)

			when (card) {
				is SceneCard.Assistant -> CharacterCardSection(card.card)

				is SceneCard.Story -> {
					Text(
						text = card.story.folder,
						style = MaterialTheme.typography.labelSmall,
						color = MaterialTheme.colorScheme.onSurfaceVariant,
					)
					CharacterCardSection(card.story.card)
					StoryExtras(scene = card.story.scene, warnings = card.story.warnings)
				}

				is SceneCard.Builtin -> {
					BuiltinSection(card)
					CharacterCardSection(card.builtin.card)
					StoryExtras(scene = card.builtin.scene, warnings = emptyList())
				}

				is SceneCard.Broken -> BrokenSection(card)
			}

			if (card !is SceneCard.Broken) {
				SceneFieldsSection(
					state = state,
					errors = errors,
					open = showFields,
					labels = labels,
					onToggle = { fieldsOpen = !fieldsOpen },
					onChange = onChange,
				)
			}

			if (card is SceneCard.Story || card is SceneCard.Assistant || card is SceneCard.Builtin) {
				CardModelRow(
					state = state,
					card = card,
					onChoose = { choosingModel = true },
				)
			}
		}
		HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
		Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
			if (state.error != null) {
				Text(
					text = state.error,
					style = MaterialTheme.typography.bodySmall,
					color = MaterialTheme.colorScheme.error,
				)
				Spacer(Modifier.height(8.dp))
			}
			Row(
				modifier = Modifier.fillMaxWidth(),
				verticalAlignment = Alignment.CenterVertically,
				horizontalArrangement = Arrangement.spacedBy(12.dp),
			) {
				if (card is SceneCard.Broken) {
					Text(
						text = stringResource(R.string.scene_picker_cannot_start),
						style = MaterialTheme.typography.bodySmall,
						color = MaterialTheme.colorScheme.onSurfaceVariant,
						modifier = Modifier.weight(1f),
					)
				} else {
					if (card is SceneCard.Builtin) {
						TextButton(onClick = onCopyBuiltin, enabled = !state.copying && !state.creating) {
							Text(
								stringResource(
									if (state.copying) {
										R.string.scene_picker_builtin_copying
									} else {
										R.string.scene_picker_builtin_copy
									},
								),
							)
						}
					}
					Spacer(Modifier.weight(1f))
					Button(onClick = onStart, enabled = state.canStart) {
						Text(
							stringResource(
								if (state.creating) R.string.scene_picker_starting else R.string.scene_start,
							),
						)
					}
				}
			}
		}
	}

	if (choosingModel) {
		ModelAssistantDialog(
			assistants = state.assistants,
			selectedId = state.modelAssistant?.id,
			onChoose = { id ->
				choosingModel = false
				onModelAssistant(id)
			},
			onDismiss = { choosingModel = false },
		)
	}
}

/**
 * The page as it will look: the stage header when the source has one, the
 * premise, the greeting as the first thing the reader meets, and the status
 * HUD when the story carries a status document.
 */
@Composable
private fun ScenePagePreview(
	card: SceneCard,
	sceneText: ScenePickerState,
) {
	val skin = rememberSceneSkin(card.stage)
	val name = card.name.ifBlank { stringResource(R.string.home_unnamed) }
	// The portrait is display data, like the stage: drawn from the workshop and
	// never rendered into a request. A card with pictures names itself even
	// when the scene has no stage, exactly as the conversation's page does.
	val pictures = roleplayCardImages(card.roleplayCard())
	val portraitPath = pictures.firstOrNull()
	val portrait = if (portraitPath != null) {
		rememberCardImage(sceneText.workshopId, portraitPath, maxDimension = 256)
	} else {
		null
	}
	var viewing by rememberSaveable(card.key) { mutableStateOf<String?>(null) }
	val greeting = when (card) {
		is SceneCard.Assistant -> card.card.greeting
		is SceneCard.Story -> card.story.card.greeting
		is SceneCard.Builtin -> card.builtin.card.greeting
		is SceneCard.Broken -> ""
	}
	val premise = sceneText.premise
	val state = card.storyScene()?.state
	val page: @Composable () -> Unit = {
		Box(
			modifier = Modifier
				.fillMaxWidth()
				.clip(RoundedCornerShape(10.dp))
				.border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp)),
		) {
			ScenePageFrame(
				skin = skin,
				modifier = Modifier.fillMaxWidth(),
				fillHeight = false,
			) {
				Column(
					modifier = Modifier
						.fillMaxWidth()
						.padding(horizontal = 16.dp, vertical = 14.dp),
					verticalArrangement = Arrangement.spacedBy(6.dp),
				) {
					if (skin != null || pictures.isNotEmpty()) {
						SceneHeader(
							name = name,
							premise = premise,
							skin = skin,
							avatar = portrait,
							avatarPresent = pictures.isNotEmpty(),
							onAvatarClick = if (portraitPath != null && sceneText.workshopId != null) {
								{ viewing = portraitPath }
							} else {
								null
							},
						)
					} else {
						Text(
							text = name,
							style = MaterialTheme.typography.headlineSmall,
							color = MaterialTheme.colorScheme.onSurface,
						)
						if (premise.isNotBlank()) {
							Text(
								text = premise,
								style = MaterialTheme.typography.bodyMedium,
								color = MaterialTheme.colorScheme.onSurfaceVariant,
							)
						}
						Hairline()
					}
					if (state != null) {
						val hud = remember(state) { RoleplayState.hud(state) }
						if (!hud.isEmpty) SceneStateHud(state = state)
					}
					if (greeting.isNotBlank()) {
						Text(
							text = greeting,
							style = MaterialTheme.typography.bodyLarge,
							color = MaterialTheme.colorScheme.onSurface,
						)
					} else {
						Text(
							text = stringResource(R.string.scene_picker_no_greeting),
							style = MaterialTheme.typography.bodySmall,
							color = MaterialTheme.colorScheme.onSurfaceVariant,
						)
					}
					if (skin?.footer == StageFooter.Running) {
						SceneFooter(title = name)
					}
				}
			}
		}
	}
	if (skin != null) SceneTheme(skin) { page() } else page()
	viewing?.let { start ->
		ImageViewerDialog(
			paths = pictures,
			startAt = start,
			workspaceId = sceneText.workshopId,
			onDismiss = { viewing = null },
		)
	}
}

/**
 * The card's portrait and gallery, read-only.
 *
 * The paths are workspace-relative display data ([roleplayCardImages]), so the
 * section exists only when the card names at least one: a text-only card has no
 * empty shelf. Tapping a picture opens the same full-screen viewer the
 * transcript uses, starting at the picture tapped; closing it writes nothing.
 */
@Composable
private fun CardPicturesSection(card: SceneCard, workshopId: String?) {
	val roleplayCard = card.roleplayCard() ?: return
	val paths = roleplayCardImages(roleplayCard)
	if (paths.isEmpty()) return
	val name = card.name.ifBlank { stringResource(R.string.home_unnamed) }
	var viewing by rememberSaveable(card.key) { mutableStateOf<String?>(null) }
	val portraitPath = roleplayCard.avatar.takeIf { it.isNotBlank() }
	val gallery = paths.filter { it != portraitPath }.take(RoleplayLimits.MAX_GALLERY)
	Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
		DetailHeading(stringResource(R.string.roleplay_gallery_title))
		if (portraitPath != null) {
			CardPortrait(
				image = rememberCardImage(workshopId, portraitPath, maxDimension = 384),
				name = name,
				size = 84.dp,
				onClick = if (workshopId != null) {
					{ viewing = portraitPath }
				} else {
					null
				},
			)
		}
		gallery.chunked(3).forEach { row ->
			Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				row.forEach { path ->
					CardGalleryThumb(
						path = path,
						name = name,
						workshopId = workshopId,
						onClick = if (workshopId != null) {
							{ viewing = path }
						} else {
							null
						},
					)
				}
				// A short last row must not stretch its tiles: the grid stays a grid.
				repeat(3 - row.size) { Spacer(Modifier.size(84.dp)) }
			}
		}
	}
	viewing?.let { start ->
		ImageViewerDialog(
			paths = paths,
			startAt = start,
			workspaceId = workshopId,
			onDismiss = { viewing = null },
		)
	}
}

/** One gallery picture at a fixed square size; a missing file is a placeholder. */
@Composable
private fun CardGalleryThumb(
	path: String,
	name: String,
	workshopId: String?,
	onClick: (() -> Unit)?,
) {
	val image = rememberCardImage(workshopId, path, maxDimension = 384)
	val shape = RoundedCornerShape(6.dp)
	Box(
		modifier = Modifier
			.size(84.dp)
			.clip(shape)
			.background(MaterialTheme.colorScheme.surfaceVariant)
			.then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
		contentAlignment = Alignment.Center,
	) {
		if (image != null) {
			Image(
				bitmap = image,
				contentDescription = name,
				contentScale = ContentScale.Crop,
				modifier = Modifier.matchParentSize(),
			)
		} else {
			Icon(
				imageVector = Icons.Outlined.BrokenImage,
				contentDescription = stringResource(R.string.roleplay_gallery_missing),
				tint = MaterialTheme.colorScheme.onSurfaceVariant,
			)
		}
	}
}

/**
 * The character card's own text, field by field.
 *
 * The greeting is not repeated here: it is the first thing in the page preview
 * above, which is where the user meets it.
 */
@Composable
private fun CharacterCardSection(card: RoleplayCard) {
	Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
		DetailHeading(stringResource(R.string.scene_picker_card_section))
		CardField(stringResource(R.string.roleplay_field_description), card.description)
		CardField(stringResource(R.string.roleplay_field_personality), card.personality)
		CardField(stringResource(R.string.roleplay_field_scenario), card.scenario)
		CardField(stringResource(R.string.roleplay_field_example), card.exampleDialogue)
		CardField(stringResource(R.string.roleplay_field_boundaries), card.boundaries)
		CardField(stringResource(R.string.roleplay_field_author_note), card.authorNote)
	}
}

/**
 * What a story brings besides its card: a status document, an opening
 * questionnaire, and the warnings its files carried.
 *
 * Read-only. These are authored in the story file (or by the workshop agent);
 * this page is where the user checks what the story carries before starting it,
 * not a second editor for half of the scene JSON.
 */
@Composable
private fun StoryExtras(
	scene: RoleplayScene?,
	warnings: List<RoleplayValidator.Issue>,
) {
	val opening = scene?.opening
	val status = scene?.state
	Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
		if (status != null) {
			DetailHeading(stringResource(R.string.scene_picker_story_section))
			Text(
				text = stringResource(
					R.string.scene_picker_status_summary,
					status.scene.size,
					status.people.size,
				),
				style = MaterialTheme.typography.bodySmall,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
			)
		}
		if (opening != null) {
			Text(
				text = stringResource(R.string.scene_picker_opening_count, opening.fields.size),
				style = MaterialTheme.typography.bodySmall,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
			)
		}
		if (warnings.isNotEmpty()) {
			Text(
				text = stringResource(R.string.scene_picker_warnings),
				style = MaterialTheme.typography.labelMedium,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
			)
			warnings.forEach { warning ->
				Text(
					text = warning.message,
					style = MaterialTheme.typography.bodySmall,
					color = MaterialTheme.colorScheme.onSurfaceVariant,
				)
			}
		}
	}
}

/**
 * What a shipped example demonstrates, and why the card on screen is not the
 * file.
 *
 * The example itself is a constant: starting it writes a copy into the
 * conversation, and editing that copy never touches the original. The copy
 * button is the only way to get an editable story folder.
 */
@Composable
private fun BuiltinSection(card: SceneCard.Builtin) {
	Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
		DetailHeading(stringResource(R.string.scene_picker_builtin_section))
		Text(
			text = card.lesson,
			style = MaterialTheme.typography.bodyMedium,
			color = MaterialTheme.colorScheme.onSurface,
		)
		Text(
			text = stringResource(R.string.scene_picker_builtin_readonly),
			style = MaterialTheme.typography.bodySmall,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
		)
	}
}

@Composable
private fun BrokenSection(card: SceneCard.Broken) {
	Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
		DetailHeading(stringResource(R.string.scene_picker_broken_section))
		Text(
			text = stringResource(R.string.scene_picker_broken_body, card.folder),
			style = MaterialTheme.typography.bodyMedium,
			color = MaterialTheme.colorScheme.error,
		)
		card.reason?.let { reason ->
			Text(
				text = reason,
				style = MaterialTheme.typography.bodySmall,
				color = MaterialTheme.colorScheme.error,
			)
		}
		card.issues.filter { !it.warning }.forEach { issue ->
			Text(
				text = issue.render(),
				style = MaterialTheme.typography.bodySmall,
				color = MaterialTheme.colorScheme.error,
			)
		}
	}
}

/**
 * The five story fields, folded away by default.
 *
 * A story's `scene.json` fills them in, and a card starts with them empty; in
 * both cases they are optional. Keeping them behind one toggle is what makes
 * the common path two taps; opening the toggle is the deliberate act of tuning
 * this scene.
 */
@Composable
private fun SceneFieldsSection(
	state: ScenePickerState,
	errors: Map<RoleplayField, RoleplayLimitError>,
	open: Boolean,
	labels: LongTextFieldLabels,
	onToggle: () -> Unit,
	onChange: ((ScenePickerState) -> ScenePickerState) -> Unit,
) {
	val isStory = state.selected is SceneCard.Story || state.selected is SceneCard.Builtin
	val filled = listOf(state.world, state.premise, state.userPersona, state.format, state.notes)
		.count { it.isNotBlank() }
	Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
		Row(
			modifier = Modifier.fillMaxWidth(),
			verticalAlignment = Alignment.CenterVertically,
		) {
			Column(modifier = Modifier.weight(1f)) {
				DetailHeading(stringResource(R.string.scene_picker_scene_section))
				Text(
					text = if (isStory) {
						stringResource(R.string.scene_picker_scene_from_story, filled)
					} else {
						stringResource(R.string.scene_picker_scene_empty, filled)
					},
					style = MaterialTheme.typography.bodySmall,
					color = MaterialTheme.colorScheme.onSurfaceVariant,
				)
			}
			TextButton(onClick = onToggle) {
				Text(
					stringResource(
						if (open) R.string.scene_picker_fields_hide else R.string.scene_picker_fields_edit,
					),
				)
			}
		}
		if (open) {
			Text(
				text = stringResource(R.string.scene_picker_scene_hint),
				style = MaterialTheme.typography.bodySmall,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
			)
			SceneField(
				label = stringResource(R.string.roleplay_field_world),
				value = state.world,
				onValueChange = { value -> onChange { it.copy(world = value) } },
				labels = labels,
			)
			SceneLimitError(errors[RoleplayField.World])
			SceneField(
				label = stringResource(R.string.roleplay_field_premise),
				value = state.premise,
				onValueChange = { value -> onChange { it.copy(premise = value) } },
				labels = labels,
			)
			SceneLimitError(errors[RoleplayField.Premise])
			SceneField(
				label = stringResource(R.string.roleplay_field_user_persona),
				value = state.userPersona,
				onValueChange = { value -> onChange { it.copy(userPersona = value) } },
				labels = labels,
			)
			SceneLimitError(errors[RoleplayField.UserPersona])
			SceneField(
				label = stringResource(R.string.roleplay_field_format),
				value = state.format,
				hint = stringResource(R.string.scene_format_hint),
				onValueChange = { value -> onChange { it.copy(format = value) } },
				labels = labels,
			)
			SceneLimitError(errors[RoleplayField.Format])
			SceneField(
				label = stringResource(R.string.roleplay_field_notes),
				value = state.notes,
				hint = stringResource(R.string.scene_notes_hint),
				onValueChange = { value -> onChange { it.copy(notes = value) } },
				labels = labels,
			)
			SceneLimitError(errors[RoleplayField.Notes])
			SceneLimitError(errors[RoleplayField.SceneTotal])
		}
	}
}

/** The provider/model a story-sourced scene copies, and where it comes from. */
@Composable
private fun CardModelRow(
	state: ScenePickerState,
	card: SceneCard,
	onChoose: () -> Unit,
) {
	val model = state.modelAssistant
	Row(
		modifier = Modifier.fillMaxWidth(),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Column(modifier = Modifier.weight(1f)) {
			DetailHeading(stringResource(R.string.scene_picker_model_section))
			Text(
				text = when {
					card is SceneCard.Assistant ->
						stringResource(R.string.scene_picker_model_own, card.agent.name.ifBlank {
							stringResource(R.string.home_unnamed)
						})
					else -> model?.name?.ifBlank { stringResource(R.string.home_unnamed) }
						?: stringResource(R.string.scene_picker_model_none)
				},
				style = MaterialTheme.typography.bodySmall,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
			)
		}
		if (card is SceneCard.Story || card is SceneCard.Builtin) {
			TextButton(onClick = onChoose, enabled = state.assistants.isNotEmpty()) {
				Text(stringResource(R.string.scene_picker_model_change))
			}
		}
	}
}

@Composable
private fun CardField(label: String, value: String) {
	Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
		Text(
			text = label,
			style = MaterialTheme.typography.labelMedium,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
		)
		Text(
			text = value.trim().takeIf { it.isNotEmpty() }
				?: stringResource(R.string.scene_picker_unset),
			style = MaterialTheme.typography.bodyMedium,
			color = if (value.isBlank()) {
				MaterialTheme.colorScheme.onSurfaceVariant
			} else {
				MaterialTheme.colorScheme.onSurface
			},
		)
	}
}

@Composable
private fun DetailHeading(text: String) {
	Text(
		text = text,
		style = MaterialTheme.typography.labelLarge,
		color = MaterialTheme.colorScheme.primary,
	)
}

/** One optional long-text scene field. */
@Composable
private fun SceneField(
	label: String,
	value: String,
	onValueChange: (String) -> Unit,
	labels: LongTextFieldLabels,
	hint: String = "",
) {
	LongTextField(
		value = value,
		onValueChange = onValueChange,
		label = label,
		dialogTitle = label,
		labels = labels,
		placeholder = hint,
		previewLines = 2,
		previewMaxHeight = 56.dp,
	)
}

/**
 * The "too long" line under the field it names.
 *
 * `RoleplayLimitError` is a value, not a message: the core module deliberately
 * stays free of Android resources, and the field's localized name along with the
 * actual and maximum counts are supplied here.
 */
@Composable
private fun SceneLimitError(error: RoleplayLimitError?) {
	if (error == null) return
	val label = sceneFieldLabel(error.field) ?: return
	Text(
		text = stringResource(R.string.roleplay_limit_over, label, error.actual, error.max),
		style = MaterialTheme.typography.labelLarge,
		color = MaterialTheme.colorScheme.error,
	)
}

/** The localized name of a scene field, or null for a card field. */
@Composable
private fun sceneFieldLabel(field: RoleplayField): String? =
	when (field) {
		RoleplayField.World -> stringResource(R.string.roleplay_field_world)
		RoleplayField.Premise -> stringResource(R.string.roleplay_field_premise)
		RoleplayField.UserPersona -> stringResource(R.string.roleplay_field_user_persona)
		RoleplayField.Format -> stringResource(R.string.roleplay_field_format)
		RoleplayField.Notes -> stringResource(R.string.roleplay_field_notes)
		RoleplayField.SceneTotal -> stringResource(R.string.roleplay_field_scene_total)
		else -> null
	}

/** Which assistant supplies the model for a story-sourced scene. */
@Composable
private fun ModelAssistantDialog(
	assistants: List<AgentEntity>,
	selectedId: String?,
	onChoose: (String) -> Unit,
	onDismiss: () -> Unit,
) {
	WideDialog(
		onDismissRequest = onDismiss,
		title = stringResource(R.string.scene_picker_model_title),
		dismissLabel = stringResource(R.string.common_cancel),
		maxBodyHeight = 360.dp,
	) {
		Text(
			text = stringResource(R.string.scene_picker_model_intro),
			style = MaterialTheme.typography.bodySmall,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
		)
		assistants.forEach { assistant ->
			val selected = assistant.id == selectedId
			Row(
				modifier = Modifier
					.fillMaxWidth()
					.clip(RoundedCornerShape(8.dp))
					.background(
						if (selected) {
							MaterialTheme.colorScheme.surfaceVariant
						} else {
							MaterialTheme.colorScheme.background
						},
					)
					.border(
						width = 1.dp,
						color = if (selected) {
							MaterialTheme.colorScheme.primary
						} else {
							MaterialTheme.colorScheme.outlineVariant
						},
						shape = RoundedCornerShape(8.dp),
					)
					.clickable { onChoose(assistant.id) }
					.padding(horizontal = 12.dp, vertical = 10.dp),
				verticalAlignment = Alignment.CenterVertically,
			) {
				Text(
					text = assistant.name.ifBlank { stringResource(R.string.home_unnamed) },
					style = MaterialTheme.typography.bodyMedium,
					color = MaterialTheme.colorScheme.onSurface,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
				)
			}
		}
	}
}

/**
 * The import sheet: stories found in other permanent workspaces, each one tap
 * from becoming workshop material.
 *
 * Shown only when the user asks for it, because scanning every workspace's
 * `rp/` tree costs a file walk and most sessions never need it. A found story
 * that cannot start a scene is listed too: importing it is how it reaches the
 * workshop, which is where it can be repaired.
 */
@Composable
private fun SceneImportDialog(
	candidates: List<SceneImportCandidate>,
	loading: Boolean,
	busyKey: String?,
	error: String?,
	onImport: (String) -> Unit,
	onDismiss: () -> Unit,
) {
	WideDialog(
		onDismissRequest = onDismiss,
		title = stringResource(R.string.scene_import_title),
		dismissLabel = stringResource(R.string.chat_close),
		maxBodyHeight = 380.dp,
	) {
		Text(
			text = stringResource(R.string.scene_import_intro),
			style = MaterialTheme.typography.bodySmall,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
		)
		if (loading) {
			Row(
				modifier = Modifier.fillMaxWidth(),
				horizontalArrangement = Arrangement.spacedBy(10.dp),
				verticalAlignment = Alignment.CenterVertically,
			) {
				CircularProgressIndicator(modifier = Modifier.size(18.dp))
				Text(
					text = stringResource(R.string.scene_import_scanning),
					style = MaterialTheme.typography.bodySmall,
					color = MaterialTheme.colorScheme.onSurfaceVariant,
				)
			}
		}
		error?.let { message ->
			Text(
				text = message,
				style = MaterialTheme.typography.bodySmall,
				color = MaterialTheme.colorScheme.error,
			)
		}
		if (!loading && candidates.isEmpty()) {
			Text(
				text = stringResource(R.string.scene_import_none),
				style = MaterialTheme.typography.bodyMedium,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
			)
		}
		candidates.forEach { candidate ->
			Row(
				modifier = Modifier
					.fillMaxWidth()
					.padding(vertical = 4.dp),
				verticalAlignment = Alignment.CenterVertically,
			) {
				Column(modifier = Modifier.weight(1f)) {
					Text(
						text = candidate.name,
						style = MaterialTheme.typography.bodyMedium,
						color = MaterialTheme.colorScheme.onSurface,
						maxLines = 1,
						overflow = TextOverflow.Ellipsis,
					)
					Text(
						text = stringResource(
							R.string.scene_import_from,
							candidate.workspaceName,
							candidate.folder,
						),
						style = MaterialTheme.typography.labelSmall,
						color = MaterialTheme.colorScheme.onSurfaceVariant,
						maxLines = 1,
						overflow = TextOverflow.Ellipsis,
					)
					candidate.problem?.let { problem ->
						Text(
							text = problem,
							style = MaterialTheme.typography.labelSmall,
							color = MaterialTheme.colorScheme.error,
							maxLines = 1,
							overflow = TextOverflow.Ellipsis,
						)
					}
				}
				TextButton(
					onClick = { onImport(candidate.key) },
					enabled = busyKey == null,
				) {
					Text(
						stringResource(
							if (busyKey == candidate.key) {
								R.string.scene_import_busy
							} else {
								R.string.scene_import_action
							},
						),
					)
				}
			}
		}
	}
}

/**
 * The card behind a picker entry, or null for a folder that cannot start a scene.
 *
 * The list presentations and the detail all read a card's pictures through
 * here, so an assistant card, a workshop story and a shipped example cannot
 * show different halves of the same card.
 */
private fun SceneCard.roleplayCard(): RoleplayCard? = when (this) {
	is SceneCard.Assistant -> card
	is SceneCard.Story -> story.card
	is SceneCard.Builtin -> builtin.card
	is SceneCard.Broken -> null
}

/**
 * The scene material behind a card, or null when the card has no story file.
 *
 * The deck, the detail preview and the model row all read a story's page,
 * status and opening through here, so a built-in example and a workshop story
 * cannot show different halves of the same material.
 */
private fun SceneCard.storyScene(): RoleplayScene? = when (this) {
	is SceneCard.Story -> story.scene
	is SceneCard.Builtin -> builtin.scene
	is SceneCard.Assistant, is SceneCard.Broken -> null
}

/** Where the material lives: a folder for a story, the example's slug for a shipped one. */
private fun SceneCard.materialLabel(): String? = when (this) {
	is SceneCard.Story -> story.folder
	is SceneCard.Builtin -> builtin.slug
	is SceneCard.Assistant, is SceneCard.Broken -> null
}

/** Validator findings a story file carried; shipped examples ship clean. */
private fun SceneCard.materialWarnings(): List<RoleplayValidator.Issue> = when (this) {
	is SceneCard.Story -> story.warnings
	is SceneCard.Builtin, is SceneCard.Assistant, is SceneCard.Broken -> emptyList()
}