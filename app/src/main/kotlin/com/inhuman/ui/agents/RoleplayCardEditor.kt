package com.inhuman.ui.agents

import com.inhuman.ui.common.WorkbenchIcon
import com.inhuman.ui.common.benchIcon
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import com.inhuman.ui.page.BenchAlertDialog as AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import com.inhuman.ui.page.BenchOutlinedTextField as OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.inhuman.R
import com.inhuman.core.design.Layout
import com.inhuman.core.design.LongTextField
import com.inhuman.core.design.LongTextFieldLabels
import com.inhuman.core.design.WideDialog
import com.inhuman.core.design.dialogBodyMaxHeight
import com.inhuman.core.engine.roleplay.RoleplayCard
import com.inhuman.core.engine.roleplay.RoleplayCardImport
import com.inhuman.core.engine.roleplay.RoleplayCardImport.CardImportWarnings
import com.inhuman.core.engine.roleplay.RoleplayCardImport.FailureReason
import com.inhuman.core.engine.roleplay.RoleplayCardImport.UnsupportedPart
import com.inhuman.core.engine.roleplay.RoleplayField
import com.inhuman.core.engine.roleplay.RoleplayLimitError
import com.inhuman.core.engine.roleplay.RoleplayLimits
import com.inhuman.ui.roleplay.CardImageImport
import com.inhuman.ui.roleplay.CardImageSlot
import com.inhuman.ui.roleplay.CardPortrait
import com.inhuman.ui.roleplay.message
import com.inhuman.ui.roleplay.rememberCardImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream

/**
 * The character card behind one assistant.
 *
 * ## Why this is a dialog of its own
 *
 * A card is seven prose fields plus three sampling numbers. Put in the assistant
 * editor it would double the length of a form that already scrolls past the
 * fold, and it would make the card's own validation (per-field and total limits,
 * sampling ranges) look like part of the general Save. A card is also edited
 * deliberately, once, not read on every visit -- unlike the prompt, which is
 * shown in full because hiding it is what makes an assistant unexplainable.
 *
 * ## Why the dialog edits a copy
 *
 * Nothing here reaches the assistant draft until Save, so Cancel discards a
 * half-typed card instead of leaving it to be written by the assistant's Save.
 * Remove is a second, confirmed exit: it writes an empty card, and encoding an
 * empty card is `""` -- the value that turns role-play off for this assistant
 * without touching its prompt or tools.
 *
 * ## Why the limits live here
 *
 * [RoleplayLimits.cardErrors] is enforced before the card can be saved, because
 * the card is prepended to every request in every scene with this character. A
 * card that broke the limit would push recent turns out of the context window
 * and present as the character forgetting, so saving one is not offered rather
 * than silently truncating it.
 */
@Composable
internal fun RoleplayCardEditor(
	card: RoleplayCard,
	onSave: (RoleplayCard) -> Unit,
	onRemove: () -> Unit,
	onDismiss: () -> Unit,
	/**
	 * Export the card currently shown (including unsaved edits) to a workspace
	 * file; null hides the action.
	 */
	onExport: ((RoleplayCard) -> Unit)? = null,
	/** The assistant's name; imported `{{char}}` placeholders become this. */
	characterName: String = "",
	/**
	 * The workshop the card's pictures live in, for loading thumbnails.
	 *
	 * Null until the screen resolves it. A thumbnail waits rather than failing,
	 * and the portrait's monogram stands in meanwhile, so opening the editor
	 * before the workshop is ready is a delay and not a dead end.
	 */
	workspaceId: String? = null,
	/**
	 * Copy one picked picture into the workshop and return the path the card
	 * should store; null hides the picture section.
	 *
	 * Without a way to copy, the picture controls could only store a path that
	 * names nothing -- or, worse, a content URI that stops resolving when the
	 * picker's permission does.
	 */
	onImportCardImage: (suspend (CardImageSlot, Uri) -> CardImageImport)? = null,
) {
	var edited by remember { mutableStateOf(card) }
	var temperatureText by remember { mutableStateOf(card.temperature?.toString().orEmpty()) }
	var topPText by remember { mutableStateOf(card.topP?.toString().orEmpty()) }
	var maxTokensText by remember { mutableStateOf(card.maxTokens?.toString().orEmpty()) }
	var confirmingRemove by remember { mutableStateOf(false) }
	var importingCard by remember { mutableStateOf(false) }
	var importError by remember { mutableStateOf<Int?>(null) }
	var importWarnings by remember { mutableStateOf<CardImportWarnings?>(null) }
	// Which slot the image picker is open for; the result arrives without it.
	var pickingSlot by remember { mutableStateOf<CardImageSlot?>(null) }
	var importingImage by remember { mutableStateOf(false) }
	var imageError by remember { mutableStateOf<String?>(null) }
	val context = LocalContext.current
	val coroutineScope = rememberCoroutineScope()

	// Importing replaces the card's text fields, not the assistant's name or the
	// sampling numbers: an external card has no equivalent for either. The file
	// is read and parsed off the main thread; only the resulting card and its
	// warning list cross back.
	val cardPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
		if (uri == null) return@rememberLauncherForActivityResult
		coroutineScope.launch {
			importingCard = true
			importError = null
			val outcome = withContext(Dispatchers.IO) {
				runCatching {
					val bytes = context.contentResolver.openInputStream(uri)?.use(::readCardBytes)
						?: throw CardFileUnreadable()
					RoleplayCardImport.import(
						bytes = bytes,
						fileName = cardFileName(context, uri),
						characterName = characterName,
					)
				}.getOrElse { failure ->
					val reason = when (failure) {
						is CardFileTooLarge -> FailureReason.TooLarge
						else -> FailureReason.Unreadable
					}
					RoleplayCardImport.Result.Failure(reason, failure.message.orEmpty())
				}
			}
			when (outcome) {
				is RoleplayCardImport.Result.Success -> {
					val imported = outcome.card
					edited = edited.copy(
						// `name` is metadata for a folder-owned card; an
						// assistant-backed card's projection uses the assistant's
						// name, so keeping it changes nothing until exported.
						name = imported.name.ifBlank { edited.name },
						description = imported.description,
						personality = imported.personality,
						scenario = imported.scenario,
						greeting = imported.greeting,
						exampleDialogue = imported.exampleDialogue,
						// The source has no boundaries/author note concept; the
						// fields are left as they were rather than cleared by an
						// import the user has not saved yet.
					)
					importWarnings = outcome.warnings
				}
				is RoleplayCardImport.Result.Failure -> {
					importError = failureString(outcome.reason)
				}
			}
			importingCard = false
		}
	}

	// Pictures use their own launcher: the card file picker accepts any file,
	// while this one must be limited to what the app can draw. The picker has no
	// memory of why it was opened, so the slot travels beside it and the result
	// is applied to that slot when the pick returns.
	val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
		val slot = pickingSlot
		pickingSlot = null
		val importImage = onImportCardImage
		if (uri == null || slot == null || importImage == null) {
			return@rememberLauncherForActivityResult
		}
		coroutineScope.launch {
			importingImage = true
			imageError = null
			val outcome = try {
				importImage(slot, uri)
			} catch (failure: Exception) {
				// The callback owns the blocking work and returns its own failures;
				// a throw must still clear the busy state rather than leave Save
				// disabled for the rest of the dialog's life.
				CardImageImport.Failed(CardImageImport.Reason.Unreadable)
			}
			importingImage = false
			when (outcome) {
				is CardImageImport.Ok -> edited = when (slot) {
					CardImageSlot.Avatar -> edited.copy(avatar = outcome.path)
					CardImageSlot.Gallery ->
						edited.copy(gallery = edited.gallery + outcome.path)
				}
				is CardImageImport.Failed -> imageError = outcome.message(context)
			}
		}
	}

	val temperature = parseDoubleInput(temperatureText, 0.0..RoleplayLimits.TEMPERATURE_MAX)
	val topP = parseDoubleInput(topPText, 0.0..RoleplayLimits.TOP_P_MAX)
	val maxTokens = parseIntInput(
		maxTokensText,
		RoleplayLimits.MAX_TOKENS_MIN..RoleplayLimits.MAX_TOKENS_MAX,
	)
	// A field that does not parse contributes null rather than its last good
	// value: Save is blocked while it is invalid, and saving a number the field
	// no longer shows would be worse than not saving.
	val proposed = edited.copy(
		temperature = temperature.value,
		topP = topP.value,
		maxTokens = maxTokens.value,
	)
	val errors = RoleplayLimits.cardErrors(proposed)
	val cardChars = RoleplayLimits.cardChars(proposed)
	val totalOver = errors.any { it.field == RoleplayField.CardTotal }
	// Saving mid-import would store a path whose bytes are not on disk yet, so
	// the dialog stays open with the picture work until it lands.
	val canSave = !temperature.invalid && !topP.invalid && !maxTokens.invalid &&
		errors.isEmpty() && !importingImage

	// The card's words, taken from the same labels the errors use, so a field
	// that is too long names itself the way the user sees it.
	val labels = LongTextFieldLabels(
		// The card fields have no Import action, so this one is never drawn;
		// `LongTextFieldLabels` has no defaults and the shared component has no
		// resources of its own, so the assistant prompt's words are reused.
		importAction = stringResource(R.string.agents_prompt_import_action),
		writeAction = stringResource(R.string.agents_prompt_write_action),
		editAction = stringResource(R.string.agents_prompt_edit_action),
		doneAction = stringResource(R.string.common_done),
		cancelAction = stringResource(R.string.common_cancel),
	)

	WideDialog(
		onDismissRequest = onDismiss,
		title = stringResource(R.string.roleplay_card_title),
		confirmLabel = stringResource(R.string.roleplay_save),
		dismissLabel = stringResource(R.string.roleplay_cancel),
		onConfirm = { onSave(proposed) },
		confirmEnabled = canSave,
		maxBodyHeight = 480.dp,
	) {
		Text(
			text = stringResource(R.string.roleplay_card_intro),
			style = MaterialTheme.typography.bodySmall,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
		)
		Text(
			text = stringResource(R.string.roleplay_hint_placeholders),
			style = MaterialTheme.typography.bodySmall,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
		)

		// Import sits above the fields, not in the footer: it is how an empty
		// card starts, and a user who came with a downloaded card should see it
		// before typing seven fields by hand.
		Row(
			modifier = Modifier.fillMaxWidth(),
			horizontalArrangement = Arrangement.SpaceBetween,
			verticalAlignment = Alignment.CenterVertically,
		) {
			TextButton(
				onClick = { cardPicker.launch(arrayOf("*/*")) },
				enabled = !importingCard,
			) {
				Text(
					text = stringResource(
						if (importingCard) R.string.roleplay_import_reading else R.string.roleplay_import_action,
					),
				)
			}
			Text(
				text = stringResource(R.string.roleplay_import_formats),
				style = MaterialTheme.typography.labelLarge,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
			)
		}
		importError?.let { reason ->
			Text(
				text = stringResource(reason),
				style = MaterialTheme.typography.bodySmall,
				color = MaterialTheme.colorScheme.error,
			)
		}

		HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

		CardTextField(
			label = stringResource(R.string.roleplay_field_description),
			value = edited.description,
			error = errors.firstOrNull { it.field == RoleplayField.Description },
			labels = labels,
			onValueChange = { v -> edited = edited.copy(description = v) },
		)
		CardTextField(
			label = stringResource(R.string.roleplay_field_personality),
			value = edited.personality,
			error = errors.firstOrNull { it.field == RoleplayField.Personality },
			labels = labels,
			onValueChange = { v -> edited = edited.copy(personality = v) },
		)
		CardTextField(
			label = stringResource(R.string.roleplay_field_scenario),
			value = edited.scenario,
			error = errors.firstOrNull { it.field == RoleplayField.Scenario },
			labels = labels,
			onValueChange = { v -> edited = edited.copy(scenario = v) },
		)
		CardTextField(
			label = stringResource(R.string.roleplay_field_greeting),
			value = edited.greeting,
			placeholder = stringResource(R.string.roleplay_hint_greeting),
			error = errors.firstOrNull { it.field == RoleplayField.Greeting },
			labels = labels,
			onValueChange = { v -> edited = edited.copy(greeting = v) },
		)
		CardTextField(
			label = stringResource(R.string.roleplay_field_example),
			value = edited.exampleDialogue,
			placeholder = stringResource(R.string.roleplay_hint_example),
			error = errors.firstOrNull { it.field == RoleplayField.ExampleDialogue },
			labels = labels,
			onValueChange = { v -> edited = edited.copy(exampleDialogue = v) },
		)
		CardTextField(
			label = stringResource(R.string.roleplay_field_boundaries),
			value = edited.boundaries,
			placeholder = stringResource(R.string.roleplay_hint_boundaries),
			error = errors.firstOrNull { it.field == RoleplayField.Boundaries },
			labels = labels,
			onValueChange = { v -> edited = edited.copy(boundaries = v) },
		)
		CardTextField(
			label = stringResource(R.string.roleplay_field_author_note),
			value = edited.authorNote,
			error = errors.firstOrNull { it.field == RoleplayField.AuthorNote },
			labels = labels,
			onValueChange = { v -> edited = edited.copy(authorNote = v) },
		)

		// The live total is the same string the over-limit error uses, so the
		// number the user watches is the number that blocks Save. It turns red
		// instead of printing a second message with the same numbers in it, and
		// the per-field errors are already beside their fields.
		Text(
			text = stringResource(
				R.string.roleplay_limit_over,
				stringResource(R.string.roleplay_field_card_total),
				cardChars,
				RoleplayLimits.MAX_CARD_CHARS,
			),
			style = MaterialTheme.typography.labelLarge,
			color = if (totalOver) {
				MaterialTheme.colorScheme.error
			} else {
				MaterialTheme.colorScheme.onSurfaceVariant
			},
		)

		// --- pictures -------------------------------------------------------
		//
		// Display data, not prompt content: a card is also what the scene page
		// draws, and the pictures are files in the workshop rather than a second
		// store. Hidden when this screen has no import path, so the section can
		// never offer a control that stores a path naming nothing.
		if (onImportCardImage != null) {
			HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
			CardPicturesSection(
				card = edited,
				characterName = characterName,
				workspaceId = workspaceId,
				importing = importingImage,
				error = imageError,
				onPick = { slot ->
					pickingSlot = slot
					imagePicker.launch("image/*")
				},
				// Only the reference goes: an exported story folder may point at
				// the same file, so deleting the bytes here could break a card
				// this dialog cannot see.
				onRemoveAvatar = { edited = edited.copy(avatar = "") },
				onRemoveGallery = { path -> edited = edited.copy(gallery = edited.gallery - path) },
			)
		}

		HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

		Text(
			text = stringResource(R.string.roleplay_hint_sampling),
			style = MaterialTheme.typography.bodySmall,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
		)
		Row(
			modifier = Modifier.fillMaxWidth(),
			horizontalArrangement = Arrangement.spacedBy(Layout.Space.InMessage),
		) {
			SamplingField(
				label = stringResource(R.string.roleplay_temperature),
				value = temperatureText,
				invalid = temperature.invalid,
				// The outline says the text is wrong; the range says what to type.
				rangeHint = "0.0 – ${RoleplayLimits.TEMPERATURE_MAX}",
				keyboardType = KeyboardType.Decimal,
				onValueChange = { temperatureText = it },
				modifier = Modifier.weight(1f),
			)
			SamplingField(
				label = stringResource(R.string.roleplay_top_p),
				value = topPText,
				invalid = topP.invalid,
				rangeHint = "0.0 – ${RoleplayLimits.TOP_P_MAX}",
				keyboardType = KeyboardType.Decimal,
				onValueChange = { topPText = it },
				modifier = Modifier.weight(1f),
			)
		}
		SamplingField(
			label = stringResource(R.string.roleplay_max_tokens),
			value = maxTokensText,
			invalid = maxTokens.invalid,
			rangeHint = "${RoleplayLimits.MAX_TOKENS_MIN} – ${RoleplayLimits.MAX_TOKENS_MAX}",
			keyboardType = KeyboardType.Number,
			onValueChange = { maxTokensText = it },
			modifier = Modifier.fillMaxWidth(),
		)

		if (!proposed.isBlank) {
			HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
			Row(
				modifier = Modifier.fillMaxWidth(),
				horizontalArrangement = Arrangement.SpaceBetween,
			) {
				if (onExport != null) {
					TextButton(onClick = { onExport(proposed) }) {
						Text(stringResource(R.string.roleplay_export_action))
					}
				} else {
					Spacer(Modifier)
				}
				if (!card.isBlank) {
					TextButton(onClick = { confirmingRemove = true }) {
						Text(
							text = stringResource(R.string.roleplay_remove),
							color = MaterialTheme.colorScheme.error,
						)
					}
				}
			}
		}
	}

	if (confirmingRemove) {
		AlertDialog(
			onDismissRequest = { confirmingRemove = false },
			// The sentence is the body, not the title: as a title it would be a
			// three-line paragraph set at headline size on a phone.
			title = { Text(stringResource(R.string.roleplay_remove)) },
			text = { Text(stringResource(R.string.roleplay_remove_confirm)) },
			confirmButton = {
				TextButton(
					onClick = {
						confirmingRemove = false
						onRemove()
					},
				) {
					Text(
						text = stringResource(R.string.roleplay_remove),
						color = MaterialTheme.colorScheme.error,
					)
				}
			},
			dismissButton = {
				TextButton(onClick = { confirmingRemove = false }) {
					Text(stringResource(R.string.roleplay_cancel))
				}
			},
			containerColor = MaterialTheme.colorScheme.surface,
			titleContentColor = MaterialTheme.colorScheme.onSurface,
			textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
		)
	}

	importWarnings?.let { warnings ->
		CardImportWarningsDialog(warnings = warnings, onDismiss = { importWarnings = null })
	}
}

/** The portrait's size: big enough to judge a picture by before saving it. */
private val PORTRAIT_SIZE = 96.dp

/** Gallery cells per row, the cell's square, and the gap between cells. */
private const val GALLERY_ROW = 3
private val GALLERY_CELL = 72.dp
private val GALLERY_GAP = 6.dp

/** The remove control drawn over a thumbnail's corner. */
private val REMOVE_BADGE = 22.dp

/**
 * The card's portrait and gallery.
 *
 * The pictures are files in the workshop, so a thumbnail is loaded through the
 * workspace fence like every other image ([rememberCardImage]); a missing file
 * is a placeholder, never a broken dialog. Removing a picture removes the
 * reference only -- an exported story folder may point at the same file, so the
 * editor cannot know whether the bytes are still in use -- and a new picture is
 * copied into the workshop before its path is stored.
 */
@Composable
private fun CardPicturesSection(
	card: RoleplayCard,
	characterName: String,
	workspaceId: String?,
	importing: Boolean,
	error: String?,
	onPick: (CardImageSlot) -> Unit,
	onRemoveAvatar: () -> Unit,
	onRemoveGallery: (String) -> Unit,
) {
	val avatar = card.avatar.takeIf { it.isNotBlank() }
	val avatarImage = if (avatar != null) rememberCardImage(workspaceId, avatar) else null
	val canAddGallery = card.gallery.size < RoleplayLimits.MAX_GALLERY

	Text(
		text = stringResource(R.string.roleplay_card_images),
		style = MaterialTheme.typography.labelLarge,
		color = MaterialTheme.colorScheme.onSurfaceVariant,
	)
	Text(
		text = stringResource(R.string.roleplay_card_images_note),
		style = MaterialTheme.typography.bodySmall,
		color = MaterialTheme.colorScheme.onSurfaceVariant,
	)

	Text(
		text = stringResource(R.string.roleplay_card_avatar),
		style = MaterialTheme.typography.labelLarge,
		color = MaterialTheme.colorScheme.onSurfaceVariant,
	)
	Row(
		verticalAlignment = Alignment.CenterVertically,
		horizontalArrangement = Arrangement.spacedBy(Layout.Space.InMessage),
	) {
		CardPortrait(image = avatarImage, name = characterName, size = PORTRAIT_SIZE)
		Column(verticalArrangement = Arrangement.spacedBy(Layout.Space.BetweenCollapsed)) {
			TextButton(onClick = { onPick(CardImageSlot.Avatar) }, enabled = !importing) {
				Text(
					stringResource(
						if (avatar == null) {
							R.string.roleplay_card_add_avatar
						} else {
							R.string.roleplay_card_change_avatar
						},
					),
				)
			}
			if (avatar != null) {
				TextButton(onClick = onRemoveAvatar, enabled = !importing) {
					Text(
						text = stringResource(R.string.roleplay_card_remove_image),
						color = MaterialTheme.colorScheme.error,
					)
				}
			}
		}
	}

	Row(
		modifier = Modifier.fillMaxWidth(),
		horizontalArrangement = Arrangement.SpaceBetween,
		verticalAlignment = Alignment.CenterVertically,
	) {
		Text(
			text = stringResource(R.string.roleplay_card_gallery),
			style = MaterialTheme.typography.labelLarge,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
		)
		Text(
			text = stringResource(
				R.string.roleplay_card_image_count,
				card.gallery.size,
				RoleplayLimits.MAX_GALLERY,
			),
			style = MaterialTheme.typography.labelLarge,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
		)
	}
	// The add cell is laid out as one more picture so the grid keeps a single
	// shape; it disappears at the limit, and the count above is what says why.
	val cells = card.gallery.size + if (canAddGallery) 1 else 0
	for (start in 0 until cells step GALLERY_ROW) {
		Row(horizontalArrangement = Arrangement.spacedBy(GALLERY_GAP)) {
			for (index in start until minOf(start + GALLERY_ROW, cells)) {
				if (index < card.gallery.size) {
					GalleryThumbnail(
						path = card.gallery[index],
						workspaceId = workspaceId,
						enabled = !importing,
						onRemove = { onRemoveGallery(card.gallery[index]) },
					)
				} else {
					AddGalleryCell(enabled = !importing, onClick = { onPick(CardImageSlot.Gallery) })
				}
			}
		}
	}
	if (importing) {
		Text(
			text = stringResource(R.string.roleplay_card_adding_image),
			style = MaterialTheme.typography.bodySmall,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
		)
	}
	error?.let { message ->
		Text(
			text = message,
			style = MaterialTheme.typography.bodySmall,
			color = MaterialTheme.colorScheme.error,
		)
	}
}

/** One gallery picture, with its remove control over the corner. */
@Composable
private fun GalleryThumbnail(
	path: String,
	workspaceId: String?,
	enabled: Boolean,
	onRemove: () -> Unit,
) {
	val image = rememberCardImage(workspaceId, path)
	Box(modifier = Modifier.size(GALLERY_CELL)) {
		Box(
			modifier = Modifier
				.fillMaxSize()
				.clip(RoundedCornerShape(8.dp))
				.background(MaterialTheme.colorScheme.surfaceVariant),
			contentAlignment = Alignment.Center,
		) {
			if (image != null) {
				Image(
					bitmap = image,
					contentDescription = null,
					contentScale = ContentScale.Crop,
					modifier = Modifier.matchParentSize(),
				)
			}
		}
		// On the picture rather than under it: a gallery is small, and a second
		// row of buttons per cell would make the grid read as two lists.
		Box(
			modifier = Modifier
				.align(Alignment.TopEnd)
				.size(REMOVE_BADGE)
				.clip(CircleShape)
				.background(MaterialTheme.colorScheme.surface.copy(alpha = 0.9f))
				.clickable(enabled = enabled, onClick = onRemove),
			contentAlignment = Alignment.Center,
		) {
			Icon(
				imageVector = benchIcon(WorkbenchIcon.Close, Icons.Filled.Close),
				contentDescription = stringResource(R.string.roleplay_card_remove_image),
				tint = MaterialTheme.colorScheme.onSurface,
				modifier = Modifier.size(12.dp),
			)
		}
	}
}

/** The empty cell that opens the picker for a gallery picture. */
@Composable
private fun AddGalleryCell(enabled: Boolean, onClick: () -> Unit) {
	Box(
		modifier = Modifier
			.size(GALLERY_CELL)
			.clip(RoundedCornerShape(8.dp))
			.background(MaterialTheme.colorScheme.surfaceVariant)
			.clickable(enabled = enabled, onClick = onClick),
		contentAlignment = Alignment.Center,
	) {
		Icon(
			imageVector = benchIcon(WorkbenchIcon.Add, Icons.Filled.Add),
			contentDescription = stringResource(R.string.roleplay_card_add_gallery),
			tint = MaterialTheme.colorScheme.onSurfaceVariant,
		)
	}
}

/**
 * What an import could not carry over.
 *
 * The dialog is honest about the gap rather than hiding it: a downloaded card's
 * HTML UI, world book and alternate greetings are not in this release, and an
 * importer that silently dropped them would look like it had imported
 * everything. The footer also says the original file was not kept, so "import
 * again after the next release" is the mental model.
 */
@Composable
private fun CardImportWarningsDialog(
	warnings: CardImportWarnings,
	onDismiss: () -> Unit,
) {
	AlertDialog(
		onDismissRequest = onDismiss,
		title = { Text(stringResource(R.string.roleplay_import_title)) },
		text = {
			Column(
				modifier = Modifier
					.heightIn(max = dialogBodyMaxHeight(360.dp))
					.verticalScroll(rememberScrollState()),
				verticalArrangement = Arrangement.spacedBy(Layout.Space.BetweenCollapsed),
			) {
				if (warnings.cardName.isNotBlank()) {
					Text(
						text = stringResource(R.string.roleplay_import_name, warnings.cardName),
						style = MaterialTheme.typography.bodySmall,
					)
				}
				if (warnings.htmlStripped) {
					Text(
						text = stringResource(R.string.roleplay_import_html),
						style = MaterialTheme.typography.bodySmall,
					)
				}
				warnings.truncated.distinct().forEach { field ->
					Text(
						text = stringResource(
							R.string.roleplay_import_truncated,
							cardFieldLabel(field),
						),
						style = MaterialTheme.typography.bodySmall,
					)
				}
				warnings.unsupported.forEach { (part, count) ->
					Text(
						text = unsupportedCardPartText(part, count),
						style = MaterialTheme.typography.bodySmall,
					)
				}
				Text(
					text = stringResource(R.string.roleplay_import_note),
					style = MaterialTheme.typography.bodySmall,
					color = MaterialTheme.colorScheme.onSurfaceVariant,
				)
			}
		},
		confirmButton = {
			TextButton(onClick = onDismiss) {
				Text(stringResource(R.string.common_done))
			}
		},
		containerColor = MaterialTheme.colorScheme.surface,
		titleContentColor = MaterialTheme.colorScheme.onSurface,
		textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
	)
}

@Composable
private fun unsupportedCardPartText(part: UnsupportedPart, count: Int): String = stringResource(
	when (part) {
		UnsupportedPart.AlternateGreetings -> R.string.roleplay_import_alternates
		UnsupportedPart.GroupOnlyGreetings -> R.string.roleplay_import_group_greetings
		UnsupportedPart.CharacterBook -> R.string.roleplay_import_book
		UnsupportedPart.CreatorNotes -> R.string.roleplay_import_creator_notes
		UnsupportedPart.SystemPrompt -> R.string.roleplay_import_system_prompt
		UnsupportedPart.PostHistoryInstructions -> R.string.roleplay_import_post_history
		UnsupportedPart.Extensions -> R.string.roleplay_import_extensions
		UnsupportedPart.Assets -> R.string.roleplay_import_assets
	},
	count,
)

@Composable
private fun cardFieldLabel(field: RoleplayField): String = stringResource(
	when (field) {
		RoleplayField.Name -> R.string.roleplay_field_name
		RoleplayField.Description -> R.string.roleplay_field_description
		RoleplayField.Personality -> R.string.roleplay_field_personality
		RoleplayField.Scenario -> R.string.roleplay_field_scenario
		RoleplayField.Greeting -> R.string.roleplay_field_greeting
		RoleplayField.ExampleDialogue -> R.string.roleplay_field_example
		else -> R.string.roleplay_field_card_total
	},
)

/**
 * One prose field, edited in [LongTextField]'s dialog.
 *
 * The same shape as the system prompt's editor: a capped preview in the form and
 * the whole text in a field with room. An `OutlinedTextField` bounded by height
 * paints past its own border instead of clipping, which is why the card's long
 * fields do not use one.
 */
@Composable
private fun CardTextField(
	label: String,
	value: String,
	labels: LongTextFieldLabels,
	onValueChange: (String) -> Unit,
	error: RoleplayLimitError? = null,
	placeholder: String = "",
) {
	Column(verticalArrangement = Arrangement.spacedBy(Layout.Space.BetweenCollapsed)) {
		LongTextField(
			value = value,
			onValueChange = onValueChange,
			label = label,
			// The field's own name is the only title this dialog has; a separate
			// title string per field would be seven resources that repeat it.
			dialogTitle = label,
			labels = labels,
			placeholder = placeholder,
			previewLines = 3,
			textStyle = MaterialTheme.typography.bodyMedium,
		)
		// Beside the field rather than in one list at the bottom: the seventh
		// field's limit error would otherwise be eight rows from the field that
		// caused it.
		error?.let {
			Text(
				text = stringResource(R.string.roleplay_limit_over, label, it.actual, it.max),
				style = MaterialTheme.typography.bodySmall,
				color = MaterialTheme.colorScheme.error,
			)
		}
	}
}

/** A single-line numeric field whose empty text means "use the default". */
@Composable
private fun SamplingField(
	label: String,
	value: String,
	invalid: Boolean,
	rangeHint: String,
	keyboardType: KeyboardType,
	onValueChange: (String) -> Unit,
	modifier: Modifier = Modifier,
) {
	OutlinedTextField(
		value = value,
		onValueChange = onValueChange,
		label = {
			Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
		},
		singleLine = true,
		isError = invalid,
		supportingText = if (invalid) {
			{ Text(stringResource(R.string.roleplay_sampling_range, rangeHint)) }
		} else {
			null
		},
		keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
		modifier = modifier,
	)
}

/** A parsed sampling field: blank is null and valid; anything else must be in range. */
private data class NumberInput<T : Number>(val value: T?, val invalid: Boolean)

private fun parseDoubleInput(text: String, range: ClosedFloatingPointRange<Double>): NumberInput<Double> {
	val trimmed = text.trim()
	if (trimmed.isEmpty()) return NumberInput(value = null, invalid = false)
	val parsed = trimmed.toDoubleOrNull()
	return NumberInput(parsed, invalid = parsed == null || parsed !in range)
}

private fun parseIntInput(text: String, range: IntRange): NumberInput<Int> {
	val trimmed = text.trim()
	if (trimmed.isEmpty()) return NumberInput(value = null, invalid = false)
	val parsed = trimmed.toIntOrNull()
	return NumberInput(parsed, invalid = parsed == null || parsed !in range)
}

private class CardFileTooLarge : Exception()
private class CardFileUnreadable : Exception()

/**
 * Read an imported card without trusting its size.
 *
 * `readBytes()` would allocate whatever the picker handed over; a 200 MiB video
 * renamed `.png` should be refused before it is in memory, not after.
 */
private fun readCardBytes(input: InputStream): ByteArray {
	val out = ByteArrayOutputStream()
	val buffer = ByteArray(8 * 1024)
	while (true) {
		val read = input.read(buffer)
		if (read <= 0) break
		if (out.size() + read > RoleplayCardImport.MAX_BYTES) throw CardFileTooLarge()
		out.write(buffer, 0, read)
	}
	return out.toByteArray()
}

/** The picked file's display name, used only to disambiguate by extension. */
private fun cardFileName(context: Context, uri: Uri): String? = runCatching {
	context.contentResolver.query(
		uri,
		arrayOf(OpenableColumns.DISPLAY_NAME),
		null,
		null,
		null,
	)?.use { cursor ->
		val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
		if (column >= 0 && cursor.moveToFirst()) cursor.getString(column) else null
	}
}.getOrNull()?.takeIf { it.isNotBlank() }

private fun failureString(reason: FailureReason): Int = when (reason) {
	FailureReason.NotACardFile -> R.string.roleplay_import_reason_unsupported
	FailureReason.TooLarge -> R.string.roleplay_import_reason_too_large
	FailureReason.InvalidJson -> R.string.roleplay_import_reason_invalid_json
	FailureReason.MissingCardData -> R.string.roleplay_import_reason_missing
	FailureReason.EmptyCard -> R.string.roleplay_import_reason_empty
	FailureReason.Unreadable -> R.string.roleplay_import_reason_unreadable
}

/**
 * The export dialog opened from the card editor.
 *
 * The card is already captured in [CardExportDraft]; this dialog only chooses
 * the folder name and shows the result. The destination is the workshop, which
 * is not a choice: RP material has one home, so the export asks for the one
 * thing it still needs. The failure text is shown in place, so a retry does not
 * need the user to reopen the editor.
 */
@Composable
internal fun CardExportDialog(
	draft: CardExportDraft,
	onChange: ((CardExportDraft) -> CardExportDraft) -> Unit,
	onExport: () -> Unit,
	onDismiss: () -> Unit,
) {
	WideDialog(
		onDismissRequest = onDismiss,
		title = stringResource(R.string.roleplay_export_title),
		confirmLabel = stringResource(R.string.roleplay_export_confirm),
		onConfirm = onExport,
		confirmEnabled = draft.workshopId != null &&
			!draft.busy &&
			draft.savedPath == null,
		dismissLabel = stringResource(R.string.common_done),
		maxBodyHeight = 360.dp,
	) {
		Text(
			text = stringResource(R.string.roleplay_export_intro),
			style = MaterialTheme.typography.bodySmall,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
		)
		OutlinedTextField(
			value = draft.folderName,
			onValueChange = { value -> onChange { it.copy(folderName = value, error = null) } },
			label = { Text(stringResource(R.string.roleplay_export_folder)) },
			singleLine = true,
			supportingText = { Text(stringResource(R.string.roleplay_export_hint)) },
			modifier = Modifier.fillMaxWidth(),
		)
		draft.savedPath?.let { path ->
			Text(
				text = stringResource(R.string.roleplay_export_done, path),
				style = MaterialTheme.typography.bodyMedium,
				color = MaterialTheme.colorScheme.primary,
			)
		}
		draft.error?.let { message ->
			Text(
				text = message,
				style = MaterialTheme.typography.bodyMedium,
				color = MaterialTheme.colorScheme.error,
			)
		}
	}
}
