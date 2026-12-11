package com.inhuman.ui

import com.inhuman.ui.page.ConsoleFab
import com.inhuman.ui.page.BenchProgress
import com.inhuman.ui.page.ConsoleHomeStatus
import com.inhuman.ui.page.ConsoleLabel
import com.inhuman.ui.page.ConsoleRule
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.inhuman.ui.page.BenchAlertDialog as AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.TextButton
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.TheaterComedy
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import com.inhuman.ui.page.BenchOutlinedTextField as OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.net.Uri
import android.widget.Toast
import com.inhuman.R
import com.inhuman.TurnStatus
import androidx.compose.runtime.saveable.rememberSaveable
import com.inhuman.core.data.db.ConversationEntity
import com.inhuman.core.data.ConversationSearchHit
import com.inhuman.core.design.Eyebrow
import com.inhuman.core.design.WindowWidthClass
import com.inhuman.core.design.currentWindowFrame
import com.inhuman.core.design.Hairline
import com.inhuman.core.design.InhumanTheme
import com.inhuman.core.design.Layout
import com.inhuman.core.design.LocalWorkbenchComposition
import com.inhuman.core.design.LocalWorkbenchCorners
import com.inhuman.core.design.MetaLine
import com.inhuman.core.design.StatusDot
import com.inhuman.core.design.WorkbenchComposition
import com.inhuman.core.design.WorkbenchGrid
import com.inhuman.core.design.WorkbenchSwitch
import com.inhuman.core.design.Wordmark
import com.inhuman.core.design.comfortableGutter
import com.inhuman.core.design.prefersFabForPrimaryAction
import com.inhuman.core.engine.roleplay.RoleplayCodec
import com.inhuman.core.engine.roleplay.RoleplayStage
import com.inhuman.core.engine.roleplay.StageAccent
import com.inhuman.core.engine.roleplay.StageMood
import com.inhuman.core.engine.roleplay.StagePalette
import com.inhuman.ui.backup.BackupReminderUi
import com.inhuman.ui.common.benchIcon
import com.inhuman.ui.common.LocalWorkbenchIcons
import com.inhuman.ui.common.WorkbenchIcon
import com.inhuman.ui.common.highlightSnippet
import com.inhuman.ui.page.PageHomeHeader
import com.inhuman.ui.page.PageSearchLine
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date

/**
 * The conversation list.
 *
 * The layout differs by form factor rather than scaling: a phone gets a
 * floating action button within thumb reach and a tighter gutter, a tablet gets
 * a top-bar action and a capped text measure.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConversationsScreen(
	viewModel: ConversationsViewModel,
	onOpenConversation: (String) -> Unit,
	onOpenSearchHit: (ConversationSearchHit) -> Unit = { onOpenConversation(it.conversationId) },
	onOpenSettings: () -> Unit,
	onOpenAgents: () -> Unit,
	onOpenWorkspaces: () -> Unit,
	onNewWorkspace: () -> Unit,
	/**
	 * Open the built-in workshop (creating it on first use).
	 *
	 * A persistent entry, not only a Create-sheet choice: the workshop is where
	 * the agent prepares cards, scenes, assistants and instruction files, so it is
	 * somewhere the user returns to manage materials, not a one-off action buried
	 * one level down.
	 */
	onOpenWorkshop: () -> Unit = {},
	/**
	 * Create a conversation in the built-in workshop and open it.
	 *
	 * The one-tap counterpart to [onOpenWorkshop]: opening the hub is for
	 * browsing its files and conversations, starting a workshop conversation is
	 * the common case and should not cost a hop through the hub first.
	 */
	onNewWorkshopConversation: () -> Unit = {},
	sshToolEnabled: Boolean = false,
	bilibiliEnabled: Boolean = false,
	downloadEnabled: Boolean = false,
	backupReminder: BackupReminderUi? = null,
	onOpenBackup: () -> Unit = {},
	onLaterBackup: () -> Unit = {},
) {
	val state by viewModel.state.collectAsStateWithLifecycle()
	// The workshop row is created lazily, so its display name exists only after
	// the first open; until then the localized feature name is the honest label.
	// Renaming is not possible after creation (the workshop is app-owned), so this
	// name is stable once the row exists.
	val workshopName = state.permanentWorkspaces
		.firstOrNull { it.kind == com.inhuman.core.data.db.WorkspaceKinds.WORKSHOP }
		?.name
	// The name a new scene's picker would use if it has to create the workshop.
	// Read here rather than in the view model, whose context follows the system
	// locale instead of the UI's.
	val workshopDisplayName = workshopName ?: stringResource(R.string.workshop_name)
	var pendingDelete by remember { mutableStateOf<ConversationEntity?>(null) }
	// Rename from the list: the chat menu had it, the list did not, so
	// changing a title meant loading the whole transcript.
	var pendingRename by remember { mutableStateOf<ConversationEntity?>(null) }
	var renameTitle by remember { mutableStateOf("") }
	var showCreateSheet by remember { mutableStateOf(false) }
	var showBulkDelete by remember { mutableStateOf(false) }
	// The archive is a window over the home list, not a fourth destination:
	// opening a row is the same chat, and closing returns to the list the user
	// was looking at. Its search lives in the view model so it survives the
	// window's recompositions but is cleared on close.
	var showArchive by rememberSaveable { mutableStateOf(false) }
	// A bundle import creates a conversation the user did not configure; when
	// that fails, the reason is the only thing they can act on, so it is shown
	// rather than dropped. Success is a navigation, not a message.
	val importContext = LocalContext.current
	var importBundleError by remember { mutableStateOf<String?>(null) }
	var pendingWorkshopArchive by remember { mutableStateOf<Uri?>(null) }
	val bundleImporter = rememberLauncherForActivityResult(
		ActivityResultContracts.OpenDocument(),
	) { uri ->
		if (uri != null) {
			// One entry for both archives. The picker cannot tell them apart, so
			// the view model reads the file first: a conversation bundle opens,
			// a workspace archive lands, and a workshop archive asks below.
			viewModel.importAny(uri) { outcome ->
				when (outcome) {
					is ConversationsViewModel.ImportOutcome.Conversation -> {
						showCreateSheet = false
						onOpenConversation(outcome.id)
					}
					ConversationsViewModel.ImportOutcome.Workspace -> {
						showCreateSheet = false
						Toast.makeText(
							importContext,
							importContext.getString(R.string.home_import_archive_done),
							Toast.LENGTH_SHORT,
						).show()
					}
					ConversationsViewModel.ImportOutcome.NeedsWorkshopChoice ->
						pendingWorkshopArchive = uri
					is ConversationsViewModel.ImportOutcome.Failed ->
						importBundleError = outcome.message
				}
			}
		}
	}

	BackHandler(enabled = state.selecting) { viewModel.cancelSelection() }

	// The speech marker is a fact about the workspace, and the workspace can
	// gain audio while this screen is away. Rescan on resume, and once more
	// when the list has actually loaded -- the first resume races the load.
	LifecycleResumeEffect(Unit) {
		viewModel.refreshSpeechReady()
		onPauseOrDispose { }
	}
	LaunchedEffect(state.loaded, state.conversations.size) {
		if (state.loaded) viewModel.refreshSpeechReady()
	}

	// Ask for the file count when the question is about to be shown, not when it
	// is answered -- by then the folder is gone and there is nothing to count.
	LaunchedEffect(pendingDelete?.id) {
		pendingDelete?.let { viewModel.countFiles(it) }
	}

	/**
	 * Drop the confirmation when the conversation it names is gone.
	 *
	 * `pendingDelete` holds a *copy* of a conversation, taken when the icon was
	 * tapped. That copy does not stop being a valid object when the row is
	 * deleted, so the dialog stayed on screen naming a conversation that no
	 * longer existed -- and if nothing else closed it, it stayed for the rest of
	 * the session.
	 *
	 * Keyed on the whole list so that any change re-evaluates it. The check is
	 * by id against the live rows, which is the only question that matters:
	 * "is the thing this dialog is about still here".
	 */
	LaunchedEffect(state.conversations, state.archivedConversations) {
		val id = pendingDelete?.id ?: return@LaunchedEffect
		if (state.conversations.none { it.id == id } &&
			state.archivedConversations.none { it.id == id }
		) {
			pendingDelete = null
		}
	}

	val frame = currentWindowFrame()
	// A page has a masthead with a create action, so a floating button would be
	// the same control twice; the window rule still decides for the other
	// arrangements.
	val pageWorld = LocalWorkbenchComposition.current != WorkbenchComposition.Workbench
	val useFab = prefersFabForPrimaryAction() && !pageWorld
	val twoPane = frame.usesTwoPane
	val wideHeader = frame.widthClass == WindowWidthClass.Expanded
	val compactActions = frame.usesHeaderOverflow
	// Scenes are a destination of their own: they are conversations with a
	// frozen persona, and in a list that also holds chat logs and workshop
	// sessions they are otherwise found by scrolling. The row above the list
	// toggles this filter and starts a new one; the list itself stays one list.
	var scenesOnly by rememberSaveable { mutableStateOf(false) }
	val sceneCount = state.conversations.count { it.isRoleplayScene() }
	// The home Scenes row is a shelf, not a generic icon: the first few scenes'
	// own palettes become spines. Read from the conversation rows already in the
	// list, not from the workshop files -- the home must not scan a directory to
	// draw a decoration, and the rows are the same record the list shows.
	val darkSceneSpines = isSystemInDarkTheme()
	val sceneSpines = remember(state.conversations, darkSceneSpines) {
		state.conversations.asSequence()
			.filter { it.isRoleplayScene() }
			.mapNotNull { conversation ->
				RoleplayCodec.decodeScene(conversation.sceneJson)?.stage
			}
			.take(4)
			.map { stage ->
				RoleplayStage.palette(
					StageMood.from(stage.mood),
					StageAccent.from(stage.accent),
					darkSceneSpines,
				)
			}
			.toList()
	}
	val visibleConversations = if (scenesOnly) {
		state.conversations.filter { it.isRoleplayScene() }
	} else {
		state.conversations
	}

	Scaffold(
		topBar = {
			HomeHeader(
				wide = wideHeader,
				showCreate = !useFab,
				compactActions = compactActions,
				onOpenWorkspaces = onOpenWorkspaces,
				onOpenAgents = onOpenAgents,
				onOpenSettings = onOpenSettings,
				onCreate = { showCreateSheet = true },
			)
		},
		floatingActionButton = {
			if (useFab) {
					if (LocalWorkbenchComposition.current == WorkbenchComposition.Console) {
						ConsoleFab(
							onClick = { showCreateSheet = true },
							contentDescription = stringResource(R.string.common_create),
						)
					} else {
						FloatingActionButton(
							onClick = { showCreateSheet = true },
							containerColor = MaterialTheme.colorScheme.primary,
							contentColor = MaterialTheme.colorScheme.onPrimary,
							shape = MaterialTheme.shapes.medium,
						) {
							Icon(benchIcon(WorkbenchIcon.Add, Icons.Filled.Add), contentDescription = stringResource(R.string.common_create))
						}
					}
			}
		},
		containerColor = MaterialTheme.colorScheme.background,
	) { inner ->
		Box(
			modifier = Modifier
				.fillMaxSize()
				.padding(inner)
		) {
			when {
				// Nothing is shown until the first read completes, so an empty
				// database does not flash "no conversations" over a list that
				// is about to appear.
				!state.loaded -> Unit

				twoPane -> Row(modifier = Modifier.fillMaxSize()) {
					HomeRail(
						conversationCount = state.conversations.size +
							state.archivedConversations.size,
						sshToolEnabled = sshToolEnabled,
						bilibiliEnabled = bilibiliEnabled,
						downloadEnabled = downloadEnabled,
						modifier = Modifier
							.width(320.dp)
							.fillMaxSize(),
					)
					Box(
						modifier = Modifier
							.fillMaxSize()
							.weight(1f),
					) {
						ConversationPanel(
							conversations = visibleConversations,
							workspaceNames = state.workspaceNames,
							agentNames = state.agentNames,
							speechReady = state.speechReadyConversations,
							activeTurns = state.activeTurns,
							archivedCount = state.archivedConversations.size,
							searchQuery = state.searchQuery,
							searchResults = state.searchResults,
							searching = state.searching,
							selecting = state.selecting,
							selectedIds = state.selectedIds,
							deletingSelection = state.deletingSelection,
							error = state.error,
							onBeginSelection = viewModel::beginSelection,
							onToggleSelection = viewModel::toggleSelection,
							onToggleSelectAll = viewModel::toggleSelectAll,
							onCancelSelection = viewModel::cancelSelection,
							onDeleteSelected = { showBulkDelete = true },
							onArchiveSelected = viewModel::archiveSelected,
							onOpenArchive = { showArchive = true },
							onClearError = viewModel::clearError,
							onSearchChange = viewModel::onSearchQueryChange,
							onClearSearch = viewModel::clearSearch,
							onOpenSearchHit = onOpenSearchHit,
							onOpen = onOpenConversation,
							onTogglePin = viewModel::setPinned,
							onArchive = viewModel::archive,
							onRequestDelete = { pendingDelete = it },
							onRename = { pendingRename = it; renameTitle = it.title },
							onCreate = { showCreateSheet = true },
							onOpenWorkspaces = onOpenWorkspaces,
							onOpenAssistants = onOpenAgents,
							onOpenWorkshop = onOpenWorkshop,
							workshopName = workshopName,
							compactLayout = frame.isCompact,
							showStartButton = true,
							scenesOnly = scenesOnly,
							sceneCount = sceneCount,
							sceneSpines = sceneSpines,
							onSceneFilterChange = { scenesOnly = it },
							onNewScene = { viewModel.openScenePicker(workshopDisplayName) },
							onNewWorkshopConversation = onNewWorkshopConversation,
							backupReminder = backupReminder,
							onOpenBackup = onOpenBackup,
							onLaterBackup = onLaterBackup,
						)
					}
				}

				else -> ConversationPanel(
					conversations = visibleConversations,
					workspaceNames = state.workspaceNames,
					agentNames = state.agentNames,
					speechReady = state.speechReadyConversations,
					activeTurns = state.activeTurns,
					archivedCount = state.archivedConversations.size,
					searchQuery = state.searchQuery,
					searchResults = state.searchResults,
					searching = state.searching,
					selecting = state.selecting,
					selectedIds = state.selectedIds,
					deletingSelection = state.deletingSelection,
					error = state.error,
					onBeginSelection = viewModel::beginSelection,
					onToggleSelection = viewModel::toggleSelection,
					onToggleSelectAll = viewModel::toggleSelectAll,
					onCancelSelection = viewModel::cancelSelection,
					onDeleteSelected = { showBulkDelete = true },
					onArchiveSelected = viewModel::archiveSelected,
					onOpenArchive = { showArchive = true },
					onClearError = viewModel::clearError,
					onSearchChange = viewModel::onSearchQueryChange,
					onClearSearch = viewModel::clearSearch,
					onOpenSearchHit = onOpenSearchHit,
					onOpen = onOpenConversation,
					onTogglePin = viewModel::setPinned,
					onArchive = viewModel::archive,
					onRequestDelete = { pendingDelete = it },
					onRename = { pendingRename = it; renameTitle = it.title },
					onCreate = { showCreateSheet = true },
					onOpenWorkspaces = onOpenWorkspaces,
					onOpenAssistants = onOpenAgents,
					onOpenWorkshop = onOpenWorkshop,
					workshopName = workshopName,
					compactLayout = frame.isCompact,
					showStartButton = false,
					scenesOnly = scenesOnly,
					sceneCount = sceneCount,
					sceneSpines = sceneSpines,
					onSceneFilterChange = { scenesOnly = it },
					onNewScene = { viewModel.openScenePicker(workshopDisplayName) },
					onNewWorkshopConversation = onNewWorkshopConversation,
					backupReminder = backupReminder,
					onOpenBackup = onOpenBackup,
					onLaterBackup = onLaterBackup,
					modifier = Modifier
						.fillMaxSize()
						.padding(bottom = if (useFab) 72.dp else 0.dp),
				)
			}
		}
	}

	// The archive, over the list. Rendered before the confirmation dialogs so
	// "Delete permanently?" from an archived row appears above it, not behind
	// it: a Compose dialog opens in composition order.
	if (showArchive) {
		ArchivedConversationsDialog(
			conversations = state.archivedConversations,
			workspaceNames = state.workspaceNames,
			agentNames = state.agentNames,
			query = state.archiveSearchQuery,
			results = state.archiveSearchResults,
			searching = state.archiveSearching,
			error = state.error,
			onQueryChange = viewModel::onArchiveSearchQueryChange,
			onClearQuery = viewModel::clearArchiveSearch,
			onClearError = viewModel::clearError,
			onOpen = { conversation ->
				showArchive = false
				// Opening a row ends the visit; leaving the typed query behind
				// would greet the next open with a stale result list.
				viewModel.clearArchiveSearch()
				onOpenConversation(conversation.id)
			},
			onOpenHit = { hit ->
				showArchive = false
				viewModel.clearArchiveSearch()
				onOpenSearchHit(hit)
			},
			onRestore = viewModel::unarchive,
			onRequestDelete = { pendingDelete = it },
			onDismiss = {
				showArchive = false
				viewModel.clearArchiveSearch()
			},
		)
	}

	if (showCreateSheet) {
		CreateSheet(
			workspaces = state.permanentWorkspaces,
			continuous = state.newConversationContinuous,
			onContinuousChange = viewModel::setNewConversationContinuous,
			onImportBundle = {
				// Close the sheet before the system picker opens: the picker is a
				// separate window, and a sheet behind it would still be
				// "dismissible" while the result is in flight.
				showCreateSheet = false
				bundleImporter.launch(arrayOf("application/zip", "application/x-zip-compressed"))
			},
			onNewScene = {
				showCreateSheet = false
				viewModel.openScenePicker(workshopDisplayName)
			},
			onDismiss = { showCreateSheet = false },
			// The sheet's two conversation entries are different questions. "New
			// conversation" has already answered which assistant (the default);
			// a permanent workspace usually holds work a particular assistant
			// continues, and the assistant cannot be changed after the
			// conversation exists, so choosing the workspace keeps the question.
			onConversation = {
				showCreateSheet = false
				viewModel.startNewConversation(onCreated = onOpenConversation)
			},
			onWorkspaceConversation = { workspaceId ->
				showCreateSheet = false
				viewModel.startNewConversation(
					workspaceId = workspaceId,
					onCreated = onOpenConversation,
					chooseAssistant = true,
				)
			},
			onChooseAssistant = {
				showCreateSheet = false
				viewModel.startNewConversation(
					onCreated = onOpenConversation,
					chooseAssistant = true,
				)
			},
			onNewWorkspace = {
				showCreateSheet = false
				onNewWorkspace()
			},
			onOpenWorkshop = {
				showCreateSheet = false
				onOpenWorkshop()
			},
			workshopName = workshopName,
		)
	}

	// A workshop archive merges by default. Overwriting replaces the workshop's
	// **files**; it never deletes a conversation, which is why both choices are
	// safe to offer here.
	pendingWorkshopArchive?.let { uri ->
		AlertDialog(
			onDismissRequest = { pendingWorkshopArchive = null },
			title = { Text(stringResource(R.string.home_import_archive_workshop)) },
			text = { Text(stringResource(R.string.home_import_archive_workshop_detail)) },
			confirmButton = {
				TextButton(onClick = {
					pendingWorkshopArchive = null
					viewModel.importWorkspaceArchive(uri, overwriteWorkshop = false) { _, error ->
						if (error != null) importBundleError = error
					}
				}) {
					Text(stringResource(R.string.home_import_archive_merge))
				}
			},
			dismissButton = {
				TextButton(onClick = {
					pendingWorkshopArchive = null
					viewModel.importWorkspaceArchive(uri, overwriteWorkshop = true) { _, error ->
						if (error != null) importBundleError = error
					}
				}) {
					Text(stringResource(R.string.home_import_archive_overwrite))
				}
			},
			containerColor = MaterialTheme.colorScheme.surface,
			titleContentColor = MaterialTheme.colorScheme.onSurface,
			textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
		)
	}

	importBundleError?.let { message ->
		AlertDialog(
			onDismissRequest = { importBundleError = null },
			title = { Text(stringResource(R.string.home_import_bundle)) },
			text = { Text(stringResource(R.string.home_import_bundle_failed, message)) },
			confirmButton = {
				TextButton(onClick = { importBundleError = null }) {
					Text(stringResource(R.string.common_ok))
				}
			},
			containerColor = MaterialTheme.colorScheme.surface,
			titleContentColor = MaterialTheme.colorScheme.onSurface,
			textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
		)
	}

	// Deleting a multi-selection asks once, naming how many threads go and what
	// happens to their workspaces. Permanent workspace files are not touched.
	if (pendingRename != null) {
		AlertDialog(
			onDismissRequest = { pendingRename = null },
			title = { Text(stringResource(R.string.chat_rename)) },
			text = {
				OutlinedTextField(
					value = renameTitle,
					onValueChange = { renameTitle = it },
					modifier = Modifier.fillMaxWidth(),
					singleLine = true,
					label = { Text(stringResource(R.string.common_name)) },
				)
			},
			confirmButton = {
				TextButton(
					onClick = {
						val title = renameTitle.trim()
						if (title.isNotEmpty()) viewModel.rename(pendingRename!!, title)
						pendingRename = null
					},
				) { Text(stringResource(R.string.common_rename)) }
			},
			dismissButton = {
				TextButton(onClick = { pendingRename = null }) {
					Text(stringResource(R.string.common_cancel))
				}
			},
			containerColor = MaterialTheme.colorScheme.surface,
			titleContentColor = MaterialTheme.colorScheme.onSurface,
			textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
		)
	}
	if (showBulkDelete) {
		val count = state.selectedIds.size
		AlertDialog(
			onDismissRequest = { showBulkDelete = false },
			title = {
				Text(
					pluralStringResource(
						R.plurals.home_delete_selected_title,
						count,
						count,
					),
				)
			},
			text = {
				Text(stringResource(R.string.home_delete_selected_body))
			},
			confirmButton = {
				TextButton(
					enabled = !state.deletingSelection,
					onClick = {
						showBulkDelete = false
						viewModel.deleteSelected()
					},
				) { Text(stringResource(R.string.common_delete), color = MaterialTheme.colorScheme.error) }
			},
			dismissButton = {
				TextButton(onClick = { showBulkDelete = false }) { Text(stringResource(R.string.common_cancel)) }
			},
			containerColor = MaterialTheme.colorScheme.surface,
			titleContentColor = MaterialTheme.colorScheme.onSurface,
			textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
		)
	}

	// Deleting a conversation destroys its folder too, so it asks first.
	//
	// The confirmation names what goes with it rather than only the title: the
	// files in the workspace are not visible from this screen, and "delete this
	// conversation?" reads like it removes a list entry.
	pendingDelete?.let { conversation ->
		val fileCount = state.deletePreviewCounts[conversation.id]
		val permanent = conversation.workspaceId in state.permanentWorkspaceIds
		val workspaceName = state.workspaceNames[conversation.workspaceId]
			?: stringResource(R.string.home_the_workspace)

		// One meaning of "close", used by all three ways out.
		//
		// The dialog can be closed by Cancel, by tapping outside it, or by the
		// system Back button, and the first version handled them inconsistently:
		// Cancel cleared both pieces of state, while `onDismissRequest` cleared
		// only the cached file count. So tapping outside left the dialog open --
		// and visibly changed it, because the count it had just discarded was
		// the only thing making the body read "its folder is empty" instead of
		// the fallback "and its folder".
		//
		// That is the whole bug: a dismissal that dismissed part of the state.
		// Written once here so the next path added cannot get it half right.
		val closeDialog = {
			viewModel.cancelDelete()
			pendingDelete = null
		}

		AlertDialog(
			onDismissRequest = closeDialog,
			title = { Text(stringResource(R.string.home_delete_title, conversation.title)) },
			text = {
				Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
					Text(
						text = if (permanent) {
							val suffix = when {
								fileCount == null -> stringResource(R.string.home_delete_suffix_end)
								fileCount == 0 -> stringResource(R.string.home_delete_suffix_empty)
								else -> pluralStringResource(
									R.plurals.home_delete_suffix_files,
									fileCount,
									fileCount,
								)
							}
							stringResource(
								R.string.home_delete_permanent_body,
								workspaceName,
								suffix,
							)
						} else {
							when {
								fileCount == null -> stringResource(R.string.home_delete_body_folder_unknown)
								fileCount == 0 -> stringResource(R.string.home_delete_body_folder_empty)
								else -> pluralStringResource(
									R.plurals.home_delete_body_folder_files,
									fileCount,
									fileCount,
								)
							}
						},
					)
					Text(
						text = if (permanent) {
							stringResource(R.string.home_delete_permanent_note)
						} else {
							stringResource(R.string.home_delete_note)
						},
						color = if (permanent) {
							MaterialTheme.colorScheme.onSurfaceVariant
						} else {
							MaterialTheme.colorScheme.error
						},
					)
				}
			},
			confirmButton = {
				TextButton(
					// The dialog is still on screen while the delete runs, so
					// the button has to stop accepting taps for it.
					enabled = conversation.id !in state.deletingIds,
					onClick = { viewModel.delete(conversation) },
				) {
					Text(stringResource(R.string.common_delete), color = MaterialTheme.colorScheme.error)
				}
			},
			dismissButton = {
				TextButton(onClick = closeDialog) { Text(stringResource(R.string.common_cancel)) }
			},
			containerColor = MaterialTheme.colorScheme.surface,
			titleContentColor = MaterialTheme.colorScheme.onSurface,
			textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
		)
	}

	// Which assistant to start with.
	//
	// Asked before the conversation exists rather than after, because the
	// assistant's instructions shape every turn that follows, and retrofitting
	// them would mean the first exchange was answered under different rules than
	// the rest.
	state.choosingAgent?.let { available ->
		AlertDialog(
			onDismissRequest = viewModel::cancelChoosing,
			title = { Text(stringResource(R.string.home_start_assistant_title)) },
			text = {
				Column(
					modifier = Modifier
						.fillMaxWidth()
						.heightIn(max = 400.dp)
						.verticalScroll(rememberScrollState()),
					verticalArrangement = Arrangement.spacedBy(Layout.Space.InMessage),
				) {
					available.forEach { agent ->
						Column(
							modifier = Modifier
								.fillMaxWidth()
								.background(
									MaterialTheme.colorScheme.surfaceVariant,
									RoundedCornerShape(LocalWorkbenchCorners.current.panel),
								)
								.clickable { viewModel.chooseAgent(agent, onOpenConversation) }
								.padding(12.dp),
							verticalArrangement = Arrangement.spacedBy(3.dp),
						) {
							Text(
								text = agent.name.ifBlank { stringResource(R.string.home_unnamed) },
								style = MaterialTheme.typography.bodyLarge,
								color = MaterialTheme.colorScheme.onSurface,
							)
							// Two lines of the instructions, so the choice is
							// informed rather than a guess between two names.
							Text(
								text = agent.systemPrompt,
								style = MaterialTheme.typography.labelLarge,
								color = MaterialTheme.colorScheme.onSurfaceVariant,
								maxLines = 2,
								overflow = TextOverflow.Ellipsis,
							)
						}
					}
				}
			},
			confirmButton = {
				TextButton(onClick = { viewModel.chooseAgent(null, onOpenConversation) }) {
					Text(stringResource(R.string.home_no_assistant))
				}
			},
			dismissButton = {
				TextButton(onClick = viewModel::cancelChoosing) { Text(stringResource(R.string.common_cancel)) }
			},
			containerColor = MaterialTheme.colorScheme.surface,
			titleContentColor = MaterialTheme.colorScheme.onSurface,
			textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
		)
	}

	// The new role-play scene card wall.
	//
	// Start creates the conversation and hands back its id through the same
	// `onCreated` callback the ordinary creation path uses, so a scene opens
	// through the one existing navigation path rather than a second one. The
	// wall is driven entirely by the view model's picker state: that is what
	// lets a failed create stay on screen with the choice intact.
	state.scenePicker?.let { picker ->
		NewSceneGallery(
			state = picker,
			onSelect = viewModel::selectSceneCard,
			onBack = viewModel::clearSceneSelection,
			onDismiss = viewModel::cancelScene,
			onChange = viewModel::updateScenePicker,
			onModelAssistant = viewModel::setSceneModelAssistant,
			onStart = { viewModel.startScene(onOpenConversation) },
			onOpenImporter = viewModel::openSceneImporter,
			onCloseImporter = viewModel::closeSceneImporter,
			onImport = viewModel::importSceneStory,
			onLayout = viewModel::setScenePickerLayout,
			onStackPage = viewModel::setSceneStackIndex,
			onCopyBuiltin = viewModel::copyBuiltinToWorkshop,
		)
	}
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CreateSheet(
	workspaces: List<com.inhuman.core.data.db.WorkspaceEntity>,
	continuous: Boolean,
	onContinuousChange: (Boolean) -> Unit,
	onImportBundle: () -> Unit,
	onDismiss: () -> Unit,
	/** Start with the default assistant in a new temporary workspace. */
	onConversation: () -> Unit,
	/** Start in an existing permanent workspace; asks which assistant. */
	onWorkspaceConversation: (String) -> Unit,
	/** Start with a different assistant (or none) than the default. */
	onChooseAssistant: () -> Unit,
	onNewScene: () -> Unit,
	onNewWorkspace: () -> Unit,
	onOpenWorkshop: () -> Unit,
	/** The workshop row's name, or null before the entry has ever been opened. */
	workshopName: String?,
) {
	val sheetState = androidx.compose.material3.rememberModalBottomSheetState(
		skipPartiallyExpanded = true,
	)
	androidx.compose.material3.ModalBottomSheet(
		onDismissRequest = onDismiss,
		sheetState = sheetState,
		containerColor = if (LocalWorkbenchComposition.current != WorkbenchComposition.Workbench) {
			MaterialTheme.colorScheme.background
		} else {
			MaterialTheme.colorScheme.surface
		},
		shape = RoundedCornerShape(
			topStart = LocalWorkbenchCorners.current.sheet,
			topEnd = LocalWorkbenchCorners.current.sheet,
		),
	) {
		var choosingWorkspace by remember { mutableStateOf(false) }
		Column(
			modifier = Modifier
				// Constrain first, fill second: `fillMaxWidth` consumes the
				// incoming maximum, so the 640dp cap was inert on a tablet.
				.widthIn(max = 640.dp)
				.fillMaxWidth()
				.padding(horizontal = 24.dp)
				.padding(bottom = 24.dp)
				// The sheet now has eight choices plus the continuous-session
				// disclosure. On a 360x640 phone at 1.5x font that can exceed the
				// sheet's height, so the content scrolls rather than clipping the
				// last choice.
				.verticalScroll(rememberScrollState()),
			verticalArrangement = Arrangement.spacedBy(Layout.Space.BetweenCollapsed),
		) {
			if (choosingWorkspace) {
				Row(
					modifier = Modifier.fillMaxWidth(),
					verticalAlignment = Alignment.CenterVertically,
				) {
					IconButton(
						onClick = { choosingWorkspace = false },
					) {
						Icon(
							benchIcon(WorkbenchIcon.Back, Icons.AutoMirrored.Filled.ArrowBack),
							contentDescription = stringResource(R.string.home_create_back),
							modifier = Modifier.size(18.dp),
						)
					}
					Spacer(Modifier.width(6.dp))
					Text(
						text = stringResource(R.string.home_create_choose_workspace),
						style = MaterialTheme.typography.titleLarge,
						color = MaterialTheme.colorScheme.onSurface,
					)
				}
				Spacer(Modifier.height(8.dp))
				ContinuousSessionChoice(
					continuous = continuous,
					onContinuousChange = onContinuousChange,
				)
				Hairline()
				if (workspaces.isEmpty()) {
					Text(
						text = stringResource(R.string.home_create_no_workspaces),
						style = MaterialTheme.typography.bodyMedium,
						color = MaterialTheme.colorScheme.onSurfaceVariant,
						modifier = Modifier.padding(bottom = 4.dp),
					)
				} else {
					workspaces.forEach { workspace ->
						CreateChoice(
							title = workspace.name,
							detail = stringResource(R.string.home_create_permanent_workspace),
							onClick = { onWorkspaceConversation(workspace.id) },
						)
					}
					Spacer(Modifier.height(8.dp))
					Hairline()
				}
				CreateChoice(
					title = stringResource(R.string.workspaces_new),
					detail = stringResource(R.string.home_create_new_workspace_detail),
					onClick = onNewWorkspace,
				)
			} else {
				Text(
					text = stringResource(R.string.home_create_heading),
					style = MaterialTheme.typography.headlineMedium,
					color = MaterialTheme.colorScheme.onSurface,
				)
				Spacer(Modifier.height(8.dp))
				CreateChoice(
					title = stringResource(R.string.home_create_new_conversation),
					detail = stringResource(R.string.home_create_new_conversation_detail),
					onClick = onConversation,
					leadingIcon = benchIcon(WorkbenchIcon.Add, Icons.Filled.Add),
				)
				// "New conversation" uses the default assistant. This row is the
				// deliberate exception, and the only way to start with another
				// assistant or with none.
				CreateChoice(
					title = stringResource(R.string.home_create_choose_assistant),
					detail = stringResource(R.string.home_create_choose_assistant_detail),
					onClick = onChooseAssistant,
					leadingIcon = benchIcon(WorkbenchIcon.Person, Icons.Outlined.Person),
				)
				// Beside "New conversation" rather than under a second heading:
				// both start an empty temporary workspace, and the only
				// difference is the form that comes before it opens.
				CreateChoice(
					title = stringResource(R.string.scene_new),
					detail = stringResource(R.string.scene_new_detail),
					onClick = onNewScene,
					leadingIcon = benchIcon(WorkbenchIcon.Workshop, Icons.Outlined.TheaterComedy),
				)
				// The same entry as the persistent row above the list: the
				// Create sheet is where a user who is already creating goes,
				// and the workshop is where an agent-prepared card, scene or
				// configuration draft comes from. Both open the same hub.
				CreateChoice(
					title = workshopName ?: stringResource(R.string.workshop_name),
					detail = stringResource(R.string.home_create_workshop_detail),
					onClick = onOpenWorkshop,
					leadingIcon = benchIcon(WorkbenchIcon.Workshop, Icons.Outlined.TheaterComedy),
				)
				CreateChoice(
					title = stringResource(R.string.home_import_bundle),
					detail = stringResource(R.string.home_import_bundle_detail),
					onClick = onImportBundle,
				)
				CreateChoice(
					title = stringResource(R.string.workspaces_new),
					detail = stringResource(R.string.home_create_new_workspace_detail),
					onClick = onNewWorkspace,
					leadingIcon = benchIcon(WorkbenchIcon.Folder, Icons.Outlined.CreateNewFolder),
				)
				CreateChoice(
					title = stringResource(R.string.home_create_choose_workspace),
					detail = stringResource(R.string.home_create_choose_workspace_detail),
					onClick = { choosingWorkspace = true },
					leadingIcon = benchIcon(WorkbenchIcon.FolderOpen, Icons.Outlined.FolderOpen),
				)
				Hairline()
				ContinuousSessionChoice(
					continuous = continuous,
					onContinuousChange = onContinuousChange,
				)
			}
		}
	}
}

@Composable
private fun CreateChoice(
	title: String,
	detail: String,
	onClick: () -> Unit,
	leadingIcon: androidx.compose.ui.graphics.vector.ImageVector? = null,
) {
	Row(
		modifier = Modifier
			.fillMaxWidth()
			.clickable(onClick = onClick)
			.padding(vertical = 11.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		if (leadingIcon != null) {
			Icon(
				leadingIcon,
				contentDescription = null,
				tint = MaterialTheme.colorScheme.onSurfaceVariant,
				modifier = Modifier.size(18.dp),
			)
			Spacer(Modifier.width(10.dp))
		} else {
			StatusDot(MaterialTheme.colorScheme.primary, size = 5.dp)
			Spacer(Modifier.width(10.dp))
		}
		Column(
			modifier = Modifier.weight(1f),
			verticalArrangement = Arrangement.spacedBy(2.dp),
		) {
			Text(
				text = title,
				style = MaterialTheme.typography.titleMedium,
				color = MaterialTheme.colorScheme.onSurface,
				maxLines = 1,
				overflow = TextOverflow.Ellipsis,
			)
			Text(
				text = detail,
				style = MaterialTheme.typography.bodySmall,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
			)
		}
		Icon(
			benchIcon(WorkbenchIcon.ChevronRight, Icons.AutoMirrored.Filled.KeyboardArrowRight),
			contentDescription = null,
			tint = MaterialTheme.colorScheme.onSurfaceVariant,
			modifier = Modifier.size(18.dp),
		)
	}
}

/**
 * The create-form switch for a continuous session, with its disclosure.
 *
 * Default-on is a product decision, and a default the user never saw would be
 * automatic spend the app refuses elsewhere. The sentence therefore sits beside
 * the switch every time the sheet opens -- not behind an "advanced" tap and not
 * only on first launch. Turning it off is remembered for the next new
 * conversation by the view model, so the preference is one decision, not a
 * question asked again every time.
 */
@Composable
private fun ContinuousSessionChoice(
	continuous: Boolean,
	onContinuousChange: (Boolean) -> Unit,
) {
	Row(
		modifier = Modifier
			.fillMaxWidth()
			.padding(vertical = 10.dp),
		verticalAlignment = Alignment.Top,
	) {
		Column(
			modifier = Modifier.weight(1f),
			verticalArrangement = Arrangement.spacedBy(3.dp),
		) {
			Text(
				text = stringResource(R.string.home_create_continuous),
				style = MaterialTheme.typography.titleMedium,
				color = MaterialTheme.colorScheme.onBackground,
			)
			Text(
				text = stringResource(R.string.home_create_continuous_detail),
				style = MaterialTheme.typography.bodySmall,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
			)
		}
		WorkbenchSwitch(
			checked = continuous,
			onCheckedChange = onContinuousChange,
			modifier = Modifier.padding(start = 12.dp),
		)
	}
}

@Composable
private fun HomeHeader(
	wide: Boolean,
	showCreate: Boolean,
	compactActions: Boolean,
	onOpenWorkspaces: () -> Unit,
	onOpenAgents: () -> Unit,
	onOpenSettings: () -> Unit,
	onCreate: () -> Unit,
) {
	// A world is presentation: this header keeps every argument and every
	// callback, and only the arrangement changes between implementations.
	if (LocalWorkbenchComposition.current != WorkbenchComposition.Workbench) {
		PageHomeHeader(
			wide = wide,
			showCreate = showCreate,
			compactActions = compactActions,
			onOpenWorkspaces = onOpenWorkspaces,
			onOpenAgents = onOpenAgents,
			onOpenSettings = onOpenSettings,
			onCreate = onCreate,
		)
		return
	}
	Column(modifier = Modifier.statusBarsPadding()) {
		Row(
			modifier = Modifier
				.fillMaxWidth()
				.padding(horizontal = comfortableGutter(), vertical = 14.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			Column(
				modifier = Modifier.weight(1f),
				verticalArrangement = Arrangement.spacedBy(2.dp),
			) {
				Wordmark(size = if (compactActions) 16 else 20)
				Text(
					text = stringResource(R.string.home_tagline),
					style = MaterialTheme.typography.labelSmall,
					color = MaterialTheme.colorScheme.onSurfaceVariant,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
				)
			}
			if (wide) {
				HeaderTextAction(stringResource(R.string.workspaces_title), benchIcon(WorkbenchIcon.FolderOpen, Icons.Outlined.FolderOpen), onOpenWorkspaces)
				HeaderTextAction(stringResource(R.string.common_assistants), benchIcon(WorkbenchIcon.Person, Icons.Outlined.Person), onOpenAgents)
				HeaderTextAction(stringResource(R.string.common_settings), benchIcon(WorkbenchIcon.Settings, Icons.Outlined.Settings), onOpenSettings)
				Button(
					onClick = onCreate,
					shape = MaterialTheme.shapes.small,
					contentPadding = PaddingValues(horizontal = 16.dp, vertical = 9.dp),
				) {
					Icon(
						benchIcon(WorkbenchIcon.Add, Icons.Filled.Add),
						contentDescription = null,
						modifier = Modifier.size(16.dp),
					)
					Spacer(Modifier.width(6.dp))
					Text(stringResource(R.string.common_create), style = MaterialTheme.typography.labelLarge)
				}
			} else if (compactActions) {
				// At a large font scale the wordmark alone can consume most of a
				// 360dp bar; three 48dp destinations then push Settings off-screen.
				// One menu keeps every destination reachable without shrinking the
				// logo or hiding Settings silently.
				Box {
					var menu by remember { mutableStateOf(false) }
					IconButton(onClick = { menu = true }) {
						Icon(benchIcon(WorkbenchIcon.More, Icons.Filled.MoreVert), contentDescription = stringResource(R.string.home_more_destinations))
					}
					DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
						// Create lives here when the header collapsed: at large
						// font the three destinations become one menu, and a
						// Comfortable preference also removes the FAB, so
						// without this entry that combination had no way to
						// start a conversation.
						if (showCreate) {
							DropdownMenuItem(
								text = { Text(stringResource(R.string.common_create)) },
								leadingIcon = {
									Icon(benchIcon(WorkbenchIcon.Add, Icons.Filled.Add), contentDescription = null)
								},
								onClick = {
									menu = false
									onCreate()
								},
							)
						}
						DropdownMenuItem(
							text = { Text(stringResource(R.string.workspaces_title)) },
							leadingIcon = { Icon(benchIcon(WorkbenchIcon.FolderOpen, Icons.Outlined.FolderOpen), contentDescription = null) },
							onClick = {
								menu = false
								onOpenWorkspaces()
							},
						)
						DropdownMenuItem(
							text = { Text(stringResource(R.string.common_assistants)) },
							leadingIcon = { Icon(benchIcon(WorkbenchIcon.Person, Icons.Outlined.Person), contentDescription = null) },
							onClick = {
								menu = false
								onOpenAgents()
							},
						)
						DropdownMenuItem(
							text = { Text(stringResource(R.string.common_settings)) },
							leadingIcon = { Icon(benchIcon(WorkbenchIcon.Settings, Icons.Outlined.Settings), contentDescription = null) },
							onClick = {
								menu = false
								onOpenSettings()
							},
						)
					}
				}
			} else {
				// The three destinations used to live behind a three-dot menu.
				// On a phone the icons fit on the bar, and hiding them only made
				// the app feel smaller.
				IconButton(onClick = onOpenWorkspaces) {
					Icon(benchIcon(WorkbenchIcon.FolderOpen, Icons.Outlined.FolderOpen), contentDescription = stringResource(R.string.workspaces_title))
				}
				IconButton(onClick = onOpenAgents) {
					Icon(benchIcon(WorkbenchIcon.Person, Icons.Outlined.Person), contentDescription = stringResource(R.string.common_assistants))
				}
				IconButton(onClick = onOpenSettings) {
					Icon(benchIcon(WorkbenchIcon.Settings, Icons.Outlined.Settings), contentDescription = stringResource(R.string.common_settings))
				}
				if (showCreate) {
					Button(
						onClick = onCreate,
						shape = MaterialTheme.shapes.small,
						contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
					) {
						Icon(
							benchIcon(WorkbenchIcon.Add, Icons.Filled.Add),
							contentDescription = null,
							modifier = Modifier.size(16.dp),
						)
						Spacer(Modifier.width(4.dp))
						Text(stringResource(R.string.common_create), style = MaterialTheme.typography.labelMedium)
					}
				}
			}
		}
		Hairline()
	}
}

@Composable
private fun HeaderTextAction(
	label: String,
	icon: androidx.compose.ui.graphics.vector.ImageVector,
	onClick: () -> Unit,
) {
	TextButton(
		onClick = onClick,
		colors = androidx.compose.material3.ButtonDefaults.textButtonColors(
			contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
		),
	) {
		Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
		Spacer(Modifier.width(6.dp))
		Text(label, style = MaterialTheme.typography.labelLarge)
	}
}

@Composable
private fun HomeRail(
	conversationCount: Int,
	sshToolEnabled: Boolean,
	bilibiliEnabled: Boolean,
	downloadEnabled: Boolean,
	modifier: Modifier = Modifier,
) {
	Box(
		modifier.background(
			if (LocalWorkbenchComposition.current != WorkbenchComposition.Workbench) {
				// A page's sidebar is part of the page: no filled panel and no
				// measuring grid, only the column and its text.
				MaterialTheme.colorScheme.background
			} else {
				MaterialTheme.colorScheme.surface
			},
		),
	) {
		if (LocalWorkbenchComposition.current != WorkbenchComposition.Page) {
			WorkbenchGrid(Modifier.fillMaxSize())
		}
		Column(
			modifier = Modifier
				.fillMaxSize()
				.padding(horizontal = 32.dp, vertical = 36.dp),
			verticalArrangement = Arrangement.spacedBy(14.dp),
		) {
			Eyebrow(stringResource(R.string.home_rail_eyebrow))
			Text(
				text = stringResource(R.string.home_rail_title),
				style = MaterialTheme.typography.displaySmall,
				color = MaterialTheme.colorScheme.onBackground,
			)
			Text(
				text = stringResource(R.string.home_rail_body),
				style = MaterialTheme.typography.bodyMedium,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
			)
			Spacer(Modifier.height(18.dp))
			MetaLine(
				stringResource(R.string.home_rail_files_label),
				stringResource(R.string.home_rail_files_value),
			)
			MetaLine(
				stringResource(R.string.home_rail_tools_label),
				when {
					// The summary is a capability claim: it must mention an
					// external source only while that source is switched on,
					// and it must not drop one that is.
					bilibiliEnabled && sshToolEnabled ->
						stringResource(R.string.home_rail_tools_value_ssh_bilibili)

					bilibiliEnabled -> stringResource(R.string.home_rail_tools_value_bilibili)
					sshToolEnabled -> stringResource(R.string.home_rail_tools_value_ssh)
					else -> stringResource(R.string.home_rail_tools_value)
				},
			)
			if (downloadEnabled) {
				// A capability that is on but absent from this summary would be
				// a claim the rail does not make; "Files, web" while the agent
				// can fetch URLs would read as if it could not.
				MetaLine(
					stringResource(R.string.home_rail_downloads_label),
					stringResource(R.string.home_rail_downloads_value),
				)
			}
			MetaLine(
				stringResource(R.string.home_rail_model_label),
				stringResource(R.string.home_rail_model_value),
			)
			Spacer(Modifier.weight(1f))
			Hairline()
			Spacer(Modifier.height(12.dp))
			Row(
				verticalAlignment = Alignment.CenterVertically,
				horizontalArrangement = Arrangement.spacedBy(8.dp),
			) {
				StatusDot(MaterialTheme.colorScheme.secondary)
				Eyebrow(
					text = pluralStringResource(
						R.plurals.home_threads_stored,
						conversationCount,
						conversationCount,
					),
					color = MaterialTheme.colorScheme.onSurfaceVariant,
				)
			}
		}
	}
}

@Composable
private fun BackupReminderBanner(
	reminder: BackupReminderUi,
	onOpen: () -> Unit,
	onLater: () -> Unit,
) {
	Column(
		modifier = Modifier
			.fillMaxWidth()
			.padding(vertical = 8.dp),
	) {
		// Text above the actions, not beside them: at 360dp a sentence in a
		// weight(1f) column wraps around the buttons ("手机 / 上。"), which reads
		// as a broken line rather than a narrower measure.
		Text(
			text = stringResource(R.string.backup_reminder_title),
			style = MaterialTheme.typography.labelLarge,
			color = MaterialTheme.colorScheme.primary,
		)
		Text(
			text = if (reminder.neverBackedUp) {
				stringResource(R.string.backup_reminder_never)
			} else {
				stringResource(R.string.backup_reminder_due, reminder.daysSince)
			},
			style = MaterialTheme.typography.bodySmall,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
		)
		Row(
			modifier = Modifier.fillMaxWidth(),
			horizontalArrangement = Arrangement.End,
		) {
			TextButton(onClick = onOpen) {
				Text(stringResource(R.string.backup_reminder_action))
			}
			TextButton(onClick = onLater) {
				Text(stringResource(R.string.backup_reminder_later))
			}
		}
		Spacer(Modifier.height(6.dp))
		Hairline()
	}
}

@Composable
private fun ConversationPanel(
	conversations: List<ConversationEntity>,
	workspaceNames: Map<String, String>,
	speechReady: Set<String>,
	activeTurns: Map<String, TurnStatus>,
	/** How many conversations are in the archive; zero hides the entry. */
	archivedCount: Int,
	searchQuery: String,
	searchResults: List<ConversationSearchHit>,
	searching: Boolean,
	selecting: Boolean,
	selectedIds: Set<String>,
	deletingSelection: Boolean,
	error: String?,
	onBeginSelection: (String?) -> Unit,
	onToggleSelection: (String) -> Unit,
	onToggleSelectAll: () -> Unit,
	onCancelSelection: () -> Unit,
	onDeleteSelected: () -> Unit,
	onArchiveSelected: () -> Unit,
	onOpenArchive: () -> Unit,
	onClearError: () -> Unit,
	onSearchChange: (String) -> Unit,
	onClearSearch: () -> Unit,
	onOpenSearchHit: (ConversationSearchHit) -> Unit,
	agentNames: Map<String, String>,
	onOpen: (String) -> Unit,
	onTogglePin: (ConversationEntity, Boolean) -> Unit,
	onArchive: (ConversationEntity) -> Unit,
	onRequestDelete: (ConversationEntity) -> Unit,
	onRename: (ConversationEntity) -> Unit,
	onCreate: () -> Unit,
	onOpenWorkspaces: () -> Unit,
	onOpenAssistants: () -> Unit,
	/** The workshop row's name, or null before the entry has ever been opened. */
	workshopName: String?,
	/** Open the built-in workshop from the persistent home entry. */
	onOpenWorkshop: () -> Unit = {},
	/** Create a workshop conversation directly, without visiting the hub. */
	onNewWorkshopConversation: () -> Unit = {},
	/** Whether the list is showing scenes only. */
	scenesOnly: Boolean = false,
	sceneCount: Int = 0,
	sceneSpines: List<StagePalette> = emptyList(),
	onSceneFilterChange: (Boolean) -> Unit = {},
	onNewScene: () -> Unit = {},
	compactLayout: Boolean,
	showStartButton: Boolean,
	backupReminder: BackupReminderUi?,
	onOpenBackup: () -> Unit,
	onLaterBackup: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val compact = compactLayout
	// All rows the delete action would name. Not a separate "all" flag: the
	// list can change while selection mode is open, and the header must
	// describe the checkboxes that are actually on screen.
	val allSelected = conversations.isNotEmpty() && conversations.all { it.id in selectedIds }
	// `fillMaxSize` here, not only at the single-pane call site: in the
	// two-pane branch the default modifier let the Box wrap its 760dp child,
	// so the list sat against the rail instead of centring in the pane.
	Box(
		modifier = modifier.fillMaxSize(),
		contentAlignment = Alignment.TopCenter,
	) {
		if (conversations.isEmpty()) {
			WorkbenchGrid(Modifier.fillMaxSize())
		}
		Column(
			modifier = Modifier
				.widthIn(max = 760.dp)
				.fillMaxWidth()
				.padding(
					horizontal = if (compact) comfortableGutter() else 32.dp,
					vertical = if (compact) 20.dp else 36.dp,
				),
			verticalArrangement = Arrangement.spacedBy(0.dp),
		) {
			Row(
				modifier = Modifier.fillMaxWidth(),
				verticalAlignment = Alignment.CenterVertically,
			) {
				if (LocalWorkbenchComposition.current == WorkbenchComposition.Console) {
					ConsoleLabel(stringResource(R.string.home_conversations))
				} else {
					Eyebrow(stringResource(R.string.home_conversations))
				}
				Spacer(Modifier.weight(1f))
				if (selecting) {
					Text(
						text = pluralStringResource(
							R.plurals.home_selected_count,
							selectedIds.size,
							selectedIds.size,
						),
						style = MaterialTheme.typography.labelMedium,
						color = MaterialTheme.colorScheme.primary,
					)
					// The list-level action belongs beside the count, not in
					// the Cancel/Delete row: on a 360dp phone four controls
					// there left the hint with no width of its own.
					Spacer(Modifier.width(2.dp))
					TextButton(
						onClick = onToggleSelectAll,
						enabled = conversations.isNotEmpty() && !deletingSelection,
					) {
						Text(
							stringResource(
								if (allSelected) R.string.home_deselect_all else R.string.home_select_all,
							),
							style = MaterialTheme.typography.labelMedium,
						)
					}
				} else {
					Text(
						text = twoDigits(conversations.size),
						style = MaterialTheme.typography.labelMedium,
						color = MaterialTheme.colorScheme.onSurfaceVariant,
					)
					if (conversations.isNotEmpty()) {
						TextButton(onClick = { onBeginSelection(null) }) {
							Text(stringResource(R.string.common_select), style = MaterialTheme.typography.labelMedium)
						}
					}
				}
			}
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
					TextButton(onClick = onClearError) { Text(stringResource(R.string.common_dismiss)) }
				}
			}
			Spacer(Modifier.height(10.dp))
			Hairline()
			if (!selecting) {
				// Two authored-content destinations above the record: a scene
				// starts from a card or materials, and the workshop is where the
				// agent prepares those materials. Both are rows with their own
				// primary action, so neither is buried behind the Create sheet.
				SceneEntryRow(
					sceneCount = sceneCount,
					spines = sceneSpines,
					scenesOnly = scenesOnly,
					onToggleScenes = { onSceneFilterChange(!scenesOnly) },
					onNewScene = onNewScene,
				)
				Hairline()
				WorkshopEntryRow(
					name = workshopName ?: stringResource(R.string.workshop_name),
					onOpen = onOpenWorkshop,
					onNewConversation = onNewWorkshopConversation,
				)
				Hairline()
				backupReminder?.let { reminder ->
					BackupReminderBanner(
						reminder = reminder,
						onOpen = onOpenBackup,
						onLater = onLaterBackup,
					)
				}
			}
			if (selecting) {
				// The list gets the space and the bulk actions sit under it: the
				// hint/cancel/delete row above the list was taking the room the
				// rows need on a 360x640 phone.
				ConversationList(
					conversations = conversations,
					workspaceNames = workspaceNames,
					agentNames = agentNames,
					speechReady = speechReady,
					activeTurns = activeTurns,
					selecting = true,
					selectedIds = selectedIds,
					onOpen = onOpen,
					onToggleSelection = onToggleSelection,
					onBeginSelection = onBeginSelection,
					onTogglePin = onTogglePin,
					onArchive = onArchive,
					onRequestDelete = onRequestDelete,
					onRename = onRename,
					modifier = Modifier.weight(1f),
				)
				Row(
					modifier = Modifier
						.fillMaxWidth()
						.padding(top = 4.dp),
					verticalAlignment = Alignment.CenterVertically,
				) {
					Text(
						text = stringResource(R.string.home_tap_to_select),
						style = MaterialTheme.typography.bodySmall,
						color = MaterialTheme.colorScheme.onSurfaceVariant,
						modifier = Modifier.weight(1f),
					)
					TextButton(onClick = onCancelSelection, enabled = !deletingSelection) {
						Text(stringResource(R.string.common_cancel))
					}
					TextButton(
						onClick = onArchiveSelected,
						enabled = selectedIds.isNotEmpty() && !deletingSelection,
					) {
						Text(stringResource(R.string.home_archive))
					}
					TextButton(
						onClick = onDeleteSelected,
						enabled = selectedIds.isNotEmpty() && !deletingSelection,
					) {
						Text(
							stringResource(R.string.common_delete),
							color = MaterialTheme.colorScheme.error,
						)
					}
				}
			} else {
				Spacer(Modifier.height(8.dp))
				if (LocalWorkbenchComposition.current != WorkbenchComposition.Workbench) {
					PageSearchLine(
						query = searchQuery,
						onQueryChange = onSearchChange,
						onClear = onClearSearch,
						clearDescription = stringResource(R.string.home_search_clear),
						placeholder = if (currentWindowFrame().fontScale > 1.3f) {
							stringResource(R.string.home_search_short)
						} else {
							stringResource(R.string.home_search_placeholder)
						},
						modifier = Modifier.fillMaxWidth(),
					)
				} else {
					OutlinedTextField(
						value = searchQuery,
						onValueChange = onSearchChange,
						modifier = Modifier.fillMaxWidth(),
						singleLine = true,
						shape = MaterialTheme.shapes.small,
						placeholder = {
							Text(
								text = if (currentWindowFrame().fontScale > 1.3f) {
									stringResource(R.string.home_search_short)
								} else {
									stringResource(R.string.home_search_placeholder)
								},
								style = MaterialTheme.typography.bodyMedium,
								maxLines = 1,
								overflow = TextOverflow.Ellipsis,
							)
						},
						leadingIcon = {
							Icon(
								benchIcon(WorkbenchIcon.Search, Icons.Outlined.Search),
								contentDescription = null,
								modifier = Modifier.size(18.dp),
							)
						},
						trailingIcon = if (searchQuery.isNotEmpty()) {
							{
								IconButton(onClick = onClearSearch) {
									Icon(
										benchIcon(WorkbenchIcon.Close, Icons.Filled.Close),
										contentDescription = stringResource(R.string.home_search_clear),
										modifier = Modifier.size(18.dp),
									)
								}
							}
						} else {
							null
						},
					)
				}
				Spacer(Modifier.height(if (searchQuery.isBlank() && conversations.isEmpty()) 26.dp else 4.dp))
				when {
					searchQuery.isNotBlank() -> SearchResults(
						query = searchQuery,
						results = searchResults,
						searching = searching,
						onOpen = onOpenSearchHit,
					)

					conversations.isEmpty() -> EmptyState(
						showStartButton = showStartButton,
						onCreate = onCreate,
						onOpenWorkspaces = onOpenWorkspaces,
						onOpenAssistants = onOpenAssistants,
						scenesOnly = scenesOnly,
						onNewScene = onNewScene,
						archivedCount = archivedCount,
					)

					else -> ConversationList(
						conversations = conversations,
						workspaceNames = workspaceNames,
						agentNames = agentNames,
						speechReady = speechReady,
						activeTurns = activeTurns,
						selecting = false,
						selectedIds = emptySet(),
						onOpen = onOpen,
						onToggleSelection = onToggleSelection,
						onBeginSelection = onBeginSelection,
						onTogglePin = onTogglePin,
						onArchive = onArchive,
						onRequestDelete = onRequestDelete,
						onRename = onRename,
						modifier = Modifier.weight(1f),
					)
				}
				// The archive's door appears only once something is in it: an
				// entry that leads to an empty list on every home screen would
				// be furniture, while after the first archive it is the answer
				// to "where did that conversation go?". Hidden during search:
				// the archive has its own search, and a footer under a full
				// result list would be both invisible and misleading.
				if (!selecting && searchQuery.isBlank() && archivedCount > 0) {
					Spacer(Modifier.height(8.dp))
					Hairline()
					ArchivedEntryRow(
						count = archivedCount,
						onClick = onOpenArchive,
					)
				}
			}
		}
	}
}

/**
 * Whether a home row is a role-play scene.
 *
 * Both columns are the scene's own frozen data: `sceneJson` is the scene text,
 * and `rpSnapshotJson` is the persona frozen at creation. A scene always has at
 * least one of them, including a pre-snapshot scene and a scene created from a
 * card with no scene text yet. Reading only the title would be guesswork.
 */
internal fun ConversationEntity.isRoleplayScene(): Boolean =
	sceneJson.isNotBlank() || rpSnapshotJson.isNotBlank()

/**
 * The archive's door, under the home list.
 *
 * It appears only when the archive is non-empty: before the first archive there
 * is nothing to show, and a permanent row leading to an empty list would be
 * furniture. After it, the row is the answer to "where did that conversation
 * go?" -- the row menu's Archive item is the only way in, so without this door
 * the archived list would be unreachable on a device where the item had been
 * used once and forgotten.
 */
@Composable
private fun ArchivedEntryRow(count: Int, onClick: () -> Unit) {
	Row(
		modifier = Modifier
			.fillMaxWidth()
			.clickable(role = Role.Button, onClick = onClick)
			.padding(vertical = 12.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Icon(
			imageVector = LocalWorkbenchIcons.current[WorkbenchIcon.Archive],
			contentDescription = null,
			modifier = Modifier.size(18.dp),
			tint = MaterialTheme.colorScheme.onSurfaceVariant,
		)
		Spacer(Modifier.width(12.dp))
		Text(
			text = stringResource(R.string.home_archived),
			style = MaterialTheme.typography.bodyMedium,
			color = MaterialTheme.colorScheme.onSurface,
			modifier = Modifier.weight(1f),
		)
		Text(
			text = pluralStringResource(
				R.plurals.home_archived_count,
				count,
				count,
			),
			style = MaterialTheme.typography.labelSmall,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
		)
		Icon(
			imageVector = benchIcon(WorkbenchIcon.ChevronRight, Icons.AutoMirrored.Filled.KeyboardArrowRight),
			contentDescription = null,
			modifier = Modifier.size(18.dp),
			tint = MaterialTheme.colorScheme.onSurfaceVariant,
		)
	}
}

/**
 * The persistent scene entry.
 *
 * A scene is a conversation with a frozen persona, and that is not visible in a
 * mixed record of chat logs. The row is the scene list's door: tapping it
 * filters the list to scenes (and back), while its trailing action starts a new
 * one. It is a row for the same reason the workshop entry is: the list below is
 * the record, and these two are the authoring destinations.
 */
@Composable
private fun SceneEntryRow(
	sceneCount: Int,
	spines: List<StagePalette>,
	scenesOnly: Boolean,
	onToggleScenes: () -> Unit,
	onNewScene: () -> Unit,
) {
	Row(
		modifier = Modifier
			.fillMaxWidth()
			.clickable(onClick = onToggleScenes)
			.padding(vertical = 12.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		if (spines.isNotEmpty()) {
			// The scene's own palette as a row of spines: the home entry looks
			// like the shelf it opens, and it follows the stage the user chose.
			Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
				spines.forEach { palette -> SceneSpine(palette) }
			}
		} else {
			Icon(
				imageVector = LocalWorkbenchIcons.current[WorkbenchIcon.Book],
				contentDescription = null,
				modifier = Modifier.size(18.dp),
				tint = MaterialTheme.colorScheme.primary,
			)
		}
		Spacer(Modifier.width(12.dp))
		Column(modifier = Modifier.weight(1f)) {
			Text(
				text = stringResource(R.string.home_scene_entry),
				style = MaterialTheme.typography.bodyLarge,
				color = MaterialTheme.colorScheme.onSurface,
			)
			Text(
				text = when {
					scenesOnly && sceneCount > 0 -> pluralStringResource(
						R.plurals.home_scene_showing,
						sceneCount,
						sceneCount,
					)
					scenesOnly -> stringResource(R.string.home_scene_none_yet)
					sceneCount > 0 -> pluralStringResource(
						R.plurals.home_scene_count,
						sceneCount,
						sceneCount,
					)
					else -> stringResource(R.string.home_scene_entry_detail)
				},
				style = MaterialTheme.typography.bodySmall,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
			)
		}
		if (scenesOnly) {
			TextButton(onClick = onToggleScenes) {
				Text(stringResource(R.string.home_scene_show_all))
			}
		}
		TextButton(onClick = onNewScene) {
			Text(stringResource(R.string.home_scene_new))
		}
	}
}

/**
 * One book spine on the home Scenes row: the scene's accent over its page
 * colour. It is decoration made from data the user chose, not a second icon.
 */
@Composable
private fun SceneSpine(palette: StagePalette) {
	val shape = RoundedCornerShape(1.dp)
	Column(
		modifier = Modifier
			.width(5.dp)
			.height(20.dp)
			.clip(shape)
			.border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f), shape),
	) {
		Box(
			modifier = Modifier
				.fillMaxWidth()
				.weight(0.72f)
				.background(Color(palette.accent)),
		)
		Box(
			modifier = Modifier
				.fillMaxWidth()
				.weight(0.28f)
				.background(Color(palette.background)),
		)
	}
}

/**
 * The persistent workshop entry.
 *
 * It sits above the conversation list on every form factor because the workshop
 * is where the host-appended authoring and configuration helpers live: the list
 * below is a record of conversations, this is a workbench the user keeps coming
 * back to. It is a row rather than a card because the visual system separates
 * sections with hairlines, and a raised card here would compete with the
 * conversation rows for the same attention.
 *
 * [name] is the workspace row's display name once it exists. The workshop is
 * app-owned and cannot be renamed, so the label is stable; before the first open
 * it falls back to the localized feature name.
 */
@Composable
private fun WorkshopEntryRow(
	name: String,
	onOpen: () -> Unit,
	onNewConversation: (() -> Unit)? = null,
) {
	Row(
		modifier = Modifier
			.fillMaxWidth()
			.clickable(onClick = onOpen)
			.padding(vertical = 12.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Icon(
			imageVector = LocalWorkbenchIcons.current[WorkbenchIcon.Workshop],
			contentDescription = null,
			modifier = Modifier.size(18.dp),
			tint = MaterialTheme.colorScheme.primary,
		)
		Spacer(Modifier.width(12.dp))
		Column(modifier = Modifier.weight(1f)) {
			Text(
				text = name,
				style = MaterialTheme.typography.bodyLarge,
				color = MaterialTheme.colorScheme.onSurface,
			)
			Text(
				text = stringResource(R.string.home_workshop_detail),
				style = MaterialTheme.typography.bodySmall,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
			)
		}
		onNewConversation?.let { create ->
			TextButton(onClick = create) {
				Text(stringResource(R.string.home_workshop_new))
			}
		}
		Spacer(Modifier.width(8.dp))
		Icon(
			benchIcon(WorkbenchIcon.ChevronRight, Icons.AutoMirrored.Filled.KeyboardArrowRight),
			contentDescription = null,
			modifier = Modifier.size(18.dp),
			tint = MaterialTheme.colorScheme.onSurfaceVariant,
		)
	}
}

@Composable
internal fun SearchResults(
	query: String,
	results: List<ConversationSearchHit>,
	searching: Boolean,
	onOpen: (ConversationSearchHit) -> Unit,
) {
	when {
		results.isEmpty() && searching -> Text(
			text = stringResource(R.string.home_searching),
			style = MaterialTheme.typography.bodySmall,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
			modifier = Modifier.padding(vertical = 10.dp),
		)

		results.isEmpty() -> Text(
			text = stringResource(R.string.home_no_matches, query),
			style = MaterialTheme.typography.bodyMedium,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
			modifier = Modifier.padding(vertical = 10.dp),
		)

		else -> LazyColumn(modifier = Modifier.fillMaxSize()) {
			itemsIndexed(
				results,
				key = { _, hit -> "${hit.conversationId}:${hit.messageId ?: "title"}" },
			) { _, hit ->
				SearchResultRow(hit = hit, query = query, onOpen = { onOpen(hit) })
				Hairline()
			}
		}
	}
}

@Composable
private fun SearchResultRow(
	hit: ConversationSearchHit,
	query: String,
	onOpen: () -> Unit,
) {
	Column(
		modifier = Modifier
			.fillMaxWidth()
			.clickable(onClick = onOpen)
			.padding(vertical = 12.dp),
		verticalArrangement = Arrangement.spacedBy(Layout.Space.BetweenCollapsed),
	) {
		Row(verticalAlignment = Alignment.CenterVertically) {
			Text(
				text = hit.conversationTitle.ifBlank { stringResource(R.string.home_untitled) },
				style = MaterialTheme.typography.titleSmall,
				color = MaterialTheme.colorScheme.onSurface,
				maxLines = 1,
				overflow = TextOverflow.Ellipsis,
				modifier = Modifier.weight(1f),
			)
			Spacer(Modifier.width(8.dp))
			Eyebrow(
				text = when (hit.role) {
					"user" -> stringResource(R.string.home_role_you)
					"assistant" -> stringResource(R.string.home_role_assistant)
					else -> stringResource(R.string.home_role_title)
				},
				color = MaterialTheme.colorScheme.onSurfaceVariant,
			)
		}
		Text(
			text = if (hit.messageId == null) {
				androidx.compose.ui.text.AnnotatedString(
					stringResource(R.string.home_conversation_title),
				)
			} else {
				highlightSnippet(hit.snippet, query)
			},
			style = MaterialTheme.typography.bodySmall,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
			maxLines = 3,
			overflow = TextOverflow.Ellipsis,
		)
	}
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConversationList(
	conversations: List<ConversationEntity>,
	workspaceNames: Map<String, String>,
	agentNames: Map<String, String>,
	speechReady: Set<String>,
	activeTurns: Map<String, TurnStatus>,
	selecting: Boolean,
	selectedIds: Set<String>,
	onOpen: (String) -> Unit,
	onToggleSelection: (String) -> Unit,
	onBeginSelection: (String?) -> Unit,
	onTogglePin: (ConversationEntity, Boolean) -> Unit,
	onArchive: (ConversationEntity) -> Unit,
	onRequestDelete: (ConversationEntity) -> Unit,
	onRename: (ConversationEntity) -> Unit,
	modifier: Modifier = Modifier,
) {
	// One clock reading for the whole list, re-read once a minute. Read per row
	// it would be the same number computed N times and still frozen.
	val now = rememberNowMillis()
	// The rows arrive ordered `pinned DESC, updatedAt DESC`; grouping is a
	// stable partition, so every heading keeps that order.
	val groups = remember(conversations, now) {
		groupConversations(
			conversations = conversations,
			nowMillis = now,
			updatedAt = { it.updatedAt },
			pinned = { it.pinned },
		)
	}
	// The row number counts from the top of the list, not from the heading, so
	// the index column runs 01..N across the group boundaries.
	var offset = 0
	val groupStarts = groups.map { group ->
		val start = offset
		offset += group.items.size
		start
	}
	// A long press used to enter multi-select, so the row's own commands were
	// hidden behind a mode. It now opens the row's action sheet; multi-select
	// is still reachable from the sheet's Select row and the header's Select
	// button, and a long press inside selection mode still toggles the check.
	var actionTarget by remember { mutableStateOf<ConversationEntity?>(null) }

	val consoleHome = LocalWorkbenchComposition.current == WorkbenchComposition.Console 
	LazyColumn(
		modifier = modifier.fillMaxSize(),
		contentPadding = PaddingValues(vertical = 0.dp),
		verticalArrangement = Arrangement.spacedBy(0.dp),
	) {
		groups.forEachIndexed { groupIndex, group ->
			item(key = "group-${group.kind.name}") {
				ConversationGroupHeader(group.kind)
			}
			itemsIndexed(
				items = group.items,
				key = { _, conversation -> conversation.id },
			) { index, conversation ->
				ConversationRow(
					index = groupStarts[groupIndex] + index,
					conversation = conversation,
					workspace = workspaceNames[conversation.workspaceId],
					agentName = agentNames[conversation.agentId],
					hasSpeech = conversation.id in speechReady,
					signal = ConversationSignal.of(
						conversation.unreadState,
						activeTurns[conversation.id],
					),
					now = now,
					selecting = selecting,
					selected = conversation.id in selectedIds,
					onClick = { onOpen(conversation.id) },
					onToggleSelection = { onToggleSelection(conversation.id) },
					onLongPress = { actionTarget = conversation },
					onTogglePin = { onTogglePin(conversation, !conversation.pinned) },
					onArchive = { onArchive(conversation) },
					onRename = { onRename(conversation) },
					onDelete = { onRequestDelete(conversation) },
				)
				Hairline()
			}
		}
		if (consoleHome) {
			item(key = "console-home-status") {
				ConsoleHomeStatus(conversations.size)
			}
		}
	}

	actionTarget?.let { target ->
		ModalBottomSheet(
			onDismissRequest = { actionTarget = null },
			containerColor = if (LocalWorkbenchComposition.current != WorkbenchComposition.Workbench) {
				MaterialTheme.colorScheme.background
			} else {
				MaterialTheme.colorScheme.surface
			},
			shape = if (LocalWorkbenchComposition.current != WorkbenchComposition.Workbench) {
				RoundedCornerShape(2.dp)
			} else {
				RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
			},
		) {
			Column(
				modifier = Modifier
					// Constrain first, fill second: `fillMaxWidth` consumes the
					// incoming maximum, so a cap written after it is inert.
					.widthIn(max = 640.dp)
					.fillMaxWidth()
					.padding(horizontal = 24.dp),
			) {
				Text(
					text = stringResource(R.string.home_conversation_actions),
					style = MaterialTheme.typography.titleMedium,
					color = MaterialTheme.colorScheme.onSurface,
				)
				Text(
					text = target.title,
					style = MaterialTheme.typography.labelSmall,
					color = MaterialTheme.colorScheme.onSurfaceVariant,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
				)
				Spacer(Modifier.height(8.dp))
				SheetAction(
					label = stringResource(
						if (target.pinned) R.string.home_unpin else R.string.home_pin,
					),
					onClick = {
						actionTarget = null
						onTogglePin(target, !target.pinned)
					},
				)
				SheetAction(
					label = stringResource(R.string.home_archive),
					onClick = {
						actionTarget = null
						onArchive(target)
					},
				)
				SheetAction(
					label = stringResource(R.string.chat_rename),
					onClick = {
						actionTarget = null
						onRename(target)
					},
				)
				SheetAction(
					label = stringResource(R.string.common_delete),
					color = MaterialTheme.colorScheme.error,
					onClick = {
						actionTarget = null
						onRequestDelete(target)
					},
				)
				SheetAction(
					label = stringResource(R.string.common_select),
					onClick = {
						actionTarget = null
						onBeginSelection(target.id)
					},
				)
				// Clear of the gesture bar: the sheet's last row otherwise sits
				// under it on a gesture-navigation phone.
				Spacer(Modifier.height(24.dp))
			}
		}
	}
}

/**
 * A heading over a slice of the home list.
 *
 * Small text and a hairline, like the list's other metadata: the heading is a
 * way to find a row, not content of its own. The label is a string resource so
 * the five headings cannot drift from the grouping's own names.
 */
@Composable
private fun ConversationGroupHeader(kind: ConversationGroupKind) {
	if (LocalWorkbenchComposition.current == WorkbenchComposition.Console) {
		ConsoleLabel(
			text = stringResource(
				when (kind) {
					ConversationGroupKind.PINNED -> R.string.home_group_pinned
					ConversationGroupKind.TODAY -> R.string.home_group_today
					ConversationGroupKind.YESTERDAY -> R.string.home_group_yesterday
					ConversationGroupKind.THIS_WEEK -> R.string.home_group_this_week
					ConversationGroupKind.EARLIER -> R.string.home_group_earlier
				},
			),
			modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
		)
		ConsoleRule()
		return
	}
	Text(
		text = stringResource(
			when (kind) {
				ConversationGroupKind.PINNED -> R.string.home_group_pinned
				ConversationGroupKind.TODAY -> R.string.home_group_today
				ConversationGroupKind.YESTERDAY -> R.string.home_group_yesterday
				ConversationGroupKind.THIS_WEEK -> R.string.home_group_this_week
				ConversationGroupKind.EARLIER -> R.string.home_group_earlier
			},
		),
		style = MaterialTheme.typography.labelMedium,
		color = MaterialTheme.colorScheme.onSurfaceVariant,
		modifier = Modifier.padding(top = 16.dp, bottom = 2.dp),
	)
	Hairline()
}

/**
 * One line of a conversation's action sheet.
 *
 * A full-width tap target rather than a `DropdownMenuItem`: the sheet is the
 * long press's counterpart to the row menu and is read as a list of verbs on
 * the row it names. [color] is the only decoration -- Delete is the error
 * colour.
 */
@Composable
private fun SheetAction(
	label: String,
	onClick: () -> Unit,
	color: Color = Color.Unspecified,
) {
	Text(
		text = label,
		style = MaterialTheme.typography.bodyLarge,
		color = color,
		modifier = Modifier
			.fillMaxWidth()
			.clickable(role = Role.Button, onClick = onClick)
			.padding(vertical = 14.dp),
	)
}

@Composable
private fun ConversationRow(
	index: Int,
	conversation: ConversationEntity,
	workspace: String?,
	agentName: String?,
	hasSpeech: Boolean,
	signal: ConversationSignal,
	now: Long,
	selecting: Boolean,
	selected: Boolean,
	onClick: () -> Unit,
	onToggleSelection: () -> Unit,
	onLongPress: () -> Unit,
	onTogglePin: () -> Unit,
	onArchive: () -> Unit,
	onRename: () -> Unit,
	onDelete: () -> Unit,
) {
	var menu by remember { mutableStateOf(false) }
	// The pin was a 13dp undescribed icon and a tinted index number, so a
	// screen reader had no way to know the row was pinned. The state belongs on
	// the row, where the whole label is read -- and the reply state belongs
	// there too, or a spinner would be the only signal.
	val pinnedState = stringResource(R.string.home_pinned_state)
	val signalState = when (signal.kind) {
		ConversationSignal.Kind.GENERATING -> stringResource(R.string.home_signal_generating)
		ConversationSignal.Kind.NEEDS_YOU -> stringResource(R.string.home_signal_needs_you)
		ConversationSignal.Kind.UNREAD -> stringResource(R.string.home_signal_unread)
		ConversationSignal.Kind.FAILED -> stringResource(R.string.home_signal_failed)
		ConversationSignal.Kind.NONE -> null
	}
	val describedState = buildList {
		if (signalState != null) {
			add(signal.phase?.let { phase -> "$signalState · $phase" } ?: signalState)
		}
		if (conversation.pinned) add(pinnedState)
	}.joinToString("，")
	Row(
		modifier = Modifier
			.fillMaxWidth()
			.background(
				if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)
				else androidx.compose.ui.graphics.Color.Transparent,
			)
			.semantics {
				if (describedState.isNotEmpty()) stateDescription = describedState
			}
			.combinedClickable(
				onClick = { if (selecting) onToggleSelection() else onClick() },
				onLongClick = { if (selecting) onToggleSelection() else onLongPress() },
			)
			.padding(vertical = 14.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		if (selecting) {
			// No explicit size: Material's minimum interactive size is 48dp, and
			// 42dp was both below the guideline and unnecessary.
			Checkbox(
				checked = selected,
				onCheckedChange = { onToggleSelection() },
			)
		} else {
			Text(
				text = twoDigits(index + 1),
				modifier = Modifier.width(38.dp),
				style = MaterialTheme.typography.labelSmall,
				color = if (conversation.pinned) {
					MaterialTheme.colorScheme.primary
				} else {
					MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
				},
			)
			ConversationSignalGlyph(signal)
		}
		Column(
			modifier = Modifier.weight(1f),
			verticalArrangement = Arrangement.spacedBy(Layout.Space.BetweenCollapsed),
		) {
			Row(verticalAlignment = Alignment.CenterVertically) {
				Text(
					text = conversation.title,
					style = MaterialTheme.typography.bodyLarge,
					color = MaterialTheme.colorScheme.onBackground,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
					modifier = Modifier.weight(1f, fill = false),
				)
				if (conversation.isRoleplayScene()) {
					Spacer(Modifier.width(8.dp))
					Icon(
						imageVector = LocalWorkbenchIcons.current[WorkbenchIcon.Book],
						contentDescription = stringResource(R.string.home_scene_badge),
						tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.75f),
						modifier = Modifier.size(13.dp),
					)
				}
				if (hasSpeech) {
					Spacer(Modifier.width(8.dp))
					Icon(
						imageVector = benchIcon(WorkbenchIcon.Volume, Icons.AutoMirrored.Outlined.VolumeUp),
						contentDescription = stringResource(R.string.home_speech_ready),
						tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.75f),
						modifier = Modifier.size(13.dp),
					)
				}
				if (conversation.pinned) {
					Spacer(Modifier.width(8.dp))
					Icon(
						imageVector = benchIcon(WorkbenchIcon.Pin, Icons.Outlined.PushPin),
						contentDescription = null,
						tint = MaterialTheme.colorScheme.primary,
						modifier = Modifier.size(13.dp),
					)
				}
			}
			val timestamp = formatTimestamp(conversation.updatedAt, now)
			// The live phase replaces "what happened when" for a running turn:
			// the timestamp is always "now" then, and the phase is the thing
			// worth reading. Unseen states keep the timestamp, because when the
			// reply landed is the question a badge raises.
			val stateText = when (signal.kind) {
				ConversationSignal.Kind.GENERATING,
				ConversationSignal.Kind.NEEDS_YOU,
				-> signal.phase ?: signalState
				ConversationSignal.Kind.UNREAD -> signalState
				ConversationSignal.Kind.FAILED -> signalState
				ConversationSignal.Kind.NONE -> null
			}
			val stateColor = when (signal.kind) {
				ConversationSignal.Kind.GENERATING,
				ConversationSignal.Kind.NEEDS_YOU,
				ConversationSignal.Kind.UNREAD,
				-> MaterialTheme.colorScheme.primary
				ConversationSignal.Kind.FAILED -> MaterialTheme.colorScheme.error
				ConversationSignal.Kind.NONE -> MaterialTheme.colorScheme.onSurfaceVariant
			}
			Text(
				text = buildAnnotatedString {
					if (stateText != null) {
						withStyle(SpanStyle(color = stateColor)) { append(stateText) }
						append("  ·  ")
					}
					append(timestamp)
					if (!workspace.isNullOrBlank() && workspace != conversation.title) {
						append("  ·  ")
						append(workspace)
					}
					// Which assistant, so a conversation can be recognised without
					// opening it; the name is redundant when it already is the title.
					if (!agentName.isNullOrBlank() && agentName != conversation.title) {
						append("  ·  ")
						append(agentName)
					}
				},
				style = MaterialTheme.typography.labelSmall,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
				maxLines = 1,
				overflow = TextOverflow.Ellipsis,
			)
		}
		if (!selecting) {
			Box {
				IconButton(onClick = { menu = true }) {
					Icon(
						imageVector = LocalWorkbenchIcons.current[WorkbenchIcon.More],
						contentDescription = stringResource(R.string.home_conversation_actions),
						tint = MaterialTheme.colorScheme.onSurfaceVariant,
						modifier = Modifier.size(18.dp),
					)
				}
				DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
					DropdownMenuItem(
						text = {
							Text(
								stringResource(
									if (conversation.pinned) R.string.home_unpin else R.string.home_pin,
								),
							)
						},
						leadingIcon = { Icon(benchIcon(WorkbenchIcon.Pin, Icons.Outlined.PushPin), contentDescription = null) },
						onClick = {
							menu = false
							onTogglePin()
						},
					)
					DropdownMenuItem(
						text = { Text(stringResource(R.string.home_archive)) },
						leadingIcon = {
							Icon(benchIcon(WorkbenchIcon.Archive, Icons.Outlined.Archive), contentDescription = null)
						},
						onClick = {
							menu = false
							onArchive()
						},
					)
					DropdownMenuItem(
						text = { Text(stringResource(R.string.chat_rename)) },
						leadingIcon = { Icon(benchIcon(WorkbenchIcon.Edit, Icons.Outlined.Edit), contentDescription = null) },
						onClick = {
							menu = false
							onRename()
						},
					)
					DropdownMenuItem(
						text = { Text(stringResource(R.string.common_delete)) },
						leadingIcon = {
							Icon(
								benchIcon(WorkbenchIcon.Delete, Icons.Outlined.Delete),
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
}

/**
 * The row's status gutter.
 *
 * A fixed 18dp column, reserved even when there is nothing to show, so titles
 * stay aligned down the list instead of shifting by a few dp when a turn starts.
 * The four marks are deliberately different shapes, not four colours: a
 * spinner (running), a hollow ring (blocked on the user), a filled dot (unread)
 * and an error glyph (failed) survive both colour schemes and a screen reader
 * that never sees the colour.
 */
@Composable
private fun ConversationSignalGlyph(signal: ConversationSignal) {
	Box(
		modifier = Modifier.width(18.dp),
		contentAlignment = Alignment.Center,
	) {
		when (signal.kind) {
			ConversationSignal.Kind.GENERATING -> BenchProgress(
				modifier = Modifier.size(11.dp),
				strokeWidth = 1.5.dp,
				color = MaterialTheme.colorScheme.primary,
			)

			ConversationSignal.Kind.NEEDS_YOU -> Box(
				modifier = Modifier
					.size(9.dp)
					.border(1.5.dp, MaterialTheme.colorScheme.primary, CircleShape),
			)

			ConversationSignal.Kind.UNREAD -> StatusDot(
				color = MaterialTheme.colorScheme.primary,
				size = 7.dp,
			)

			ConversationSignal.Kind.FAILED -> Icon(
				imageVector = benchIcon(WorkbenchIcon.Warning, Icons.Outlined.ErrorOutline),
				contentDescription = null,
				tint = MaterialTheme.colorScheme.error,
				modifier = Modifier.size(14.dp),
			)

			ConversationSignal.Kind.NONE -> Unit
		}
	}
}

/**
 * Relative for anything recent, absolute once that stops being useful.
 *
 * ## The two things that were wrong with the obvious version
 *
 * **It read the clock at composition time.** Nothing re-triggers composition
 * when a minute passes, so "just now" stayed on screen for as long as the list
 * was left open -- a row could read "just now" hours later. There is nothing to
 * observe here, so the fix is to recompose on a timer: [rememberNowMillis]
 * below ticks once a minute, which is the resolution the strings actually have.
 *
 * **It built a `SimpleDateFormat` per row.** `DateFormat.getDateInstance`
 * returns a fresh instance every call, and it was called for every row on every
 * composition. One instance is enough; it is not thread-safe, so it is confined
 * to the main thread, which is where composition runs.
 */
private val absoluteDate: DateFormat = DateFormat.getDateInstance(DateFormat.MEDIUM)

private fun twoDigits(value: Int): String = value.toString().padStart(2, '0')

@Composable
private fun formatTimestamp(millis: Long, now: Long): String {
	val age = now - millis
	return when {
		age < 60_000 -> stringResource(R.string.home_just_now)
		age < 3_600_000 -> {
			val minutes = (age / 60_000).toInt()
			pluralStringResource(R.plurals.home_minutes_ago, minutes, minutes)
		}
		age < 86_400_000 -> {
			val hours = (age / 3_600_000).toInt()
			pluralStringResource(R.plurals.home_hours_ago, hours, hours)
		}
		else -> absoluteDate.format(Date(millis))
	}
}

/**
 * The current time, re-read once a minute so relative labels stay true.
 *
 * Deliberately the cheapest thing that works: one `Long` of state and a delay
 * loop. A `derivedStateOf` over the clock would not recompose on its own,
 * because nothing changes to invalidate it.
 */
@Composable
private fun rememberNowMillis(): Long {
	var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
	LaunchedEffect(Unit) {
		while (true) {
			delay(60_000)
			now = System.currentTimeMillis()
		}
	}
	return now
}

@Composable
private fun EmptyState(
	showStartButton: Boolean,
	onCreate: () -> Unit,
	onOpenWorkspaces: () -> Unit,
	onOpenAssistants: () -> Unit,
	scenesOnly: Boolean = false,
	onNewScene: () -> Unit = {},
	archivedCount: Int = 0,
) {
	Column(
		modifier = Modifier.fillMaxWidth(),
		horizontalAlignment = Alignment.Start,
		verticalArrangement = Arrangement.spacedBy(12.dp),
	) {
		if (scenesOnly) {
			if (LocalWorkbenchComposition.current == WorkbenchComposition.Console) {
				ConsoleLabel(stringResource(R.string.home_scene_entry))
			} else {
				Eyebrow(stringResource(R.string.home_scene_entry))
			}
			Text(
				text = stringResource(R.string.home_scene_empty_title),
				style = MaterialTheme.typography.headlineMedium,
				color = MaterialTheme.colorScheme.onBackground,
			)
			Text(
				text = stringResource(R.string.home_scene_empty_body),
				style = MaterialTheme.typography.bodyMedium,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
			)
			Button(
				onClick = onNewScene,
				modifier = Modifier.padding(top = 6.dp),
				shape = MaterialTheme.shapes.small,
				contentPadding = PaddingValues(horizontal = 18.dp, vertical = 11.dp),
			) {
				Icon(benchIcon(WorkbenchIcon.Add, Icons.Filled.Add), contentDescription = null, modifier = Modifier.size(16.dp))
				Spacer(Modifier.width(7.dp))
				Text(stringResource(R.string.scene_new), style = MaterialTheme.typography.labelLarge)
			}
			return@Column
		}
		if (archivedCount > 0) {
			// "No sessions yet" would contradict the archive row below: the
			// sessions exist, they are simply put away. The create action stays,
			// because an empty home is still the place to start something new.
			Eyebrow(stringResource(R.string.home_archived))
			Text(
				text = stringResource(R.string.home_empty_archived_title),
				style = MaterialTheme.typography.headlineMedium,
				color = MaterialTheme.colorScheme.onBackground,
			)
			Text(
				text = stringResource(R.string.home_empty_archived_body),
				style = MaterialTheme.typography.bodyMedium,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
			)
			if (showStartButton) {
				Button(
					onClick = onCreate,
					modifier = Modifier.padding(top = 6.dp),
					shape = MaterialTheme.shapes.small,
					contentPadding = PaddingValues(horizontal = 18.dp, vertical = 11.dp),
				) {
					Icon(benchIcon(WorkbenchIcon.Add, Icons.Filled.Add), contentDescription = null, modifier = Modifier.size(16.dp))
					Spacer(Modifier.width(7.dp))
					Text(stringResource(R.string.common_create), style = MaterialTheme.typography.labelLarge)
				}
			}
			return@Column
		}
		Eyebrow(stringResource(R.string.home_empty_eyebrow))
		Text(
			text = stringResource(R.string.home_empty_title),
			style = MaterialTheme.typography.headlineMedium,
			color = MaterialTheme.colorScheme.onBackground,
		)
		Text(
			text = stringResource(R.string.home_empty_body),
			style = MaterialTheme.typography.bodyMedium,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
		)
		if (showStartButton) {
			Button(
				onClick = onCreate,
				modifier = Modifier.padding(top = 6.dp),
				shape = MaterialTheme.shapes.small,
				contentPadding = PaddingValues(horizontal = 18.dp, vertical = 11.dp),
			) {
				Icon(benchIcon(WorkbenchIcon.Add, Icons.Filled.Add), contentDescription = null, modifier = Modifier.size(16.dp))
				Spacer(Modifier.width(7.dp))
				Text(stringResource(R.string.common_create), style = MaterialTheme.typography.labelLarge)
			}
		}
		Row(horizontalArrangement = Arrangement.spacedBy(Layout.Space.BetweenCollapsed)) {
			TextButton(onClick = onOpenWorkspaces) { Text(stringResource(R.string.workspaces_title)) }
			TextButton(onClick = onOpenAssistants) { Text(stringResource(R.string.common_assistants)) }
		}
	}
}

@Preview(name = "Empty", showBackground = true, backgroundColor = 0xFFF3EFE5, widthDp = 411, heightDp = 900)
@Composable
private fun ConversationsEmptyPreview() {
	InhumanTheme(darkTheme = false) {
		// A preview cannot construct a real view model; the empty state is
		// previewed directly instead.
		Box(
			Modifier
				.fillMaxSize()
				.background(MaterialTheme.colorScheme.background)
				.padding(20.dp),
			contentAlignment = Alignment.TopStart,
		) {
			EmptyState(true, {}, {}, {})
		}
	}
}
