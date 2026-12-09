package com.inhuman.ui

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.inhuman.R
import com.inhuman.TurnNotifications
import com.inhuman.TurnStatus
import com.inhuman.core.data.AgentRepository
import com.inhuman.core.data.ConversationRepository
import com.inhuman.core.data.ConversationSearchHit
import com.inhuman.core.data.DataPaths
import com.inhuman.core.common.diag.Diag
import com.inhuman.core.data.db.AgentEntity
import com.inhuman.core.data.db.ConversationEntity
import com.inhuman.core.data.db.MessageEntity
import com.inhuman.core.data.db.SessionMode
import com.inhuman.core.data.db.WorkspaceEntity
import com.inhuman.core.data.secret.SecureStore
import com.inhuman.core.engine.roleplay.BuiltinCopy
import com.inhuman.core.engine.roleplay.BuiltinStories
import com.inhuman.core.engine.roleplay.RoleplayCard
import com.inhuman.core.engine.roleplay.RoleplayCodec
import com.inhuman.core.engine.roleplay.RoleplayLimits
import com.inhuman.core.engine.roleplay.RoleplayStory
import com.inhuman.core.engine.roleplay.RoleplayStoryLoader
import com.inhuman.core.engine.roleplay.StoryImport
import com.inhuman.core.engine.roleplay.StoryOutcome
import com.inhuman.core.engine.roleplay.StoryScan
import com.inhuman.core.files.WorkspaceTransfer
import com.inhuman.ui.chat.ConversationBundleCodec
import com.inhuman.ui.chat.ConversationBundleZip
import com.inhuman.ui.chat.SpeechCache
import com.inhuman.ui.roleplay.RoleplaySceneCreator
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

data class ConversationsUiState(
	/** The home list: conversations that are not archived. */
	val conversations: List<ConversationEntity> = emptyList(),
	/**
	 * The archive, newest archived first.
	 *
	 * Split from the same flow as [conversations] rather than observed
	 * separately: one row belongs to exactly one of the two lists, and two
	 * queries could disagree for a frame while the archive write lands.
	 */
	val archivedConversations: List<ConversationEntity> = emptyList(),
	/** Names by agent id, so a row can say which assistant it belongs to. */
	val agentNames: Map<String, String> = emptyMap(),
	/** Workspace display names and lifetime, for delete confirmations. */
	val workspaceNames: Map<String, String> = emptyMap(),
	val permanentWorkspaceIds: Set<String> = emptySet(),
	/** Permanent workspaces offered by the Create sheet, in display order. */
	val permanentWorkspaces: List<com.inhuman.core.data.db.WorkspaceEntity> = emptyList(),
	/**
	 * Conversations whose workspace holds at least one finished speech file.
	 *
	 * Any voice, not the current one: this is the "there is something to hear
	 * in here" hint on the home list. Which replies are playable in the current
	 * voice is answered inside the transcript, where the voice is known.
	 */
	val speechReadyConversations: Set<String> = emptySet(),
	/**
	 * The turns generating a reply right now, by conversation id.
	 *
	 * Process memory, from the same registry the foreground notification is
	 * drawn from: a turn cannot outlive the process, and a row that says
	 * "generating" after a restart would be describing a request nobody is
	 * making. The unseen marker, which does survive a restart, is the
	 * `unreadState` column on the row itself.
	 */
	val activeTurns: Map<String, TurnStatus> = emptyMap(),
	val loaded: Boolean = false,
	/** Multi-select state for deleting several conversations at once. */
	val selecting: Boolean = false,
	val selectedIds: Set<String> = emptySet(),
	val deletingSelection: Boolean = false,
	val error: String? = null,
	/** What the home search field currently contains. */
	val searchQuery: String = "",
	val searchResults: List<ConversationSearchHit> = emptyList(),
	val searching: Boolean = false,
	/**
	 * The archive's own search, kept separate from the home search.
	 *
	 * The two lists are searched independently (the repository filters by
	 * archived state before its limit), so sharing one query would make a
	 * search typed in one place reappear in the other.
	 */
	val archiveSearchQuery: String = "",
	val archiveSearchResults: List<ConversationSearchHit> = emptyList(),
	val archiveSearching: Boolean = false,
	/**
	 * Assistants to choose from, non-null only while the picker is open.
	 *
	 * Held as state rather than as a separate screen because choosing is a
	 * single decision before anything exists to show -- a conversation has to
	 * have an assistant before it has a transcript, so the choice comes first
	 * and there is nothing to navigate away from yet.
	 */
	val choosingAgent: List<AgentEntity>? = null,
	/**
	 * File counts for conversations whose deletion is being confirmed.
	 *
	 * Fetched before the question is asked, because the number is part of the
	 * question: "delete this conversation?" and "delete this conversation and
	 * the 14 files in it?" are different decisions, and only one of them is
	 * informed. Counting after the answer would be counting a folder that no
	 * longer exists.
	 */
	val deletePreviewCounts: Map<String, Int> = emptyMap(),
	/**
	 * Conversations whose delete is in flight.
	 *
	 * The row only leaves the list once the delete has succeeded, so a
	 * confirmation is still on screen while the work runs. Without this, a
	 * delete that failed (or merely took a moment) could be asked for again
	 * from the same dialog.
	 */
	val deletingIds: Set<String> = emptySet(),
	/**
	 * Whether the next new conversation starts as a continuous session.
	 *
	 * A saved preference, not the state of an existing conversation: the Create
	 * sheet owns the choice, and turning one conversation off later must not
	 * silently flip this.
	 */
	val newConversationContinuous: Boolean = true,
	/**
	 * The new-scene card wall, non-null only while it is open.
	 *
	 * The card list lives in the picker's state rather than in the screen: it is
	 * read when the wall opens, offered once, and dropped when it closes. A card
	 * edited on the assistants screen (or a story folder changed in Files) while
	 * the wall is open must not move the choice under the user's finger, which
	 * is why this is a snapshot rather than a second observed flow.
	 */
	val scenePicker: ScenePickerState? = null,
)


class ConversationsViewModel(
	private val context: Context,
	private val repository: ConversationRepository,
	private val agents: AgentRepository,
	private val secure: SecureStore,
) : ViewModel() {

	private val _state = MutableStateFlow(
		ConversationsUiState(newConversationContinuous = secure.newConversationContinuous()),
	)
	val state: StateFlow<ConversationsUiState> = _state.asStateFlow()

	/** The one scene-creation path, shared with the workshop's proposal card. */
	private val sceneCreator by lazy { RoleplaySceneCreator(repository) }

	/**
	 * Remember the Create-sheet choice for later conversations.
	 *
	 * It is written when the switch is touched, not when a conversation is
	 * created: the next new conversation should inherit the last explicit
	 * choice even if this one is abandoned.
	 */
	fun setNewConversationContinuous(enabled: Boolean) {
		secure.setNewConversationContinuous(enabled)
		_state.update { it.copy(newConversationContinuous = enabled) }
	}

	/**
	 * Rescan the workspaces for finished speech files.
	 *
	 * A directory check per conversation, not a database column: the audio is
	 * ordinary workspace content, and the files are the only truth about
	 * whether a read is still free. Called when the home list becomes visible
	 * and when it first loads, never during a chat.
	 */
	fun refreshSpeechReady() {
		val conversations = _state.value.conversations
		if (conversations.isEmpty()) {
			_state.update { it.copy(speechReadyConversations = emptySet()) }
			return
		}
		viewModelScope.launch {
			val ready = withContext(Dispatchers.IO) {
				val workspaces = DataPaths(context.filesDir)
				conversations.asSequence()
					.filter { conversation ->
						val dir = File(
							workspaces.workspaceDir(conversation.workspaceId),
							"generated/speech",
						)
						val names = dir.listFiles()
							?.filter { file -> file.isFile && file.length() > 44 }
							?.map { file -> file.name }
							.orEmpty()
						SpeechCache.hasAnyAudio(names)
					}
					.map { it.id }
					.toSet()
			}
			_state.update { it.copy(speechReadyConversations = ready) }
		}
	}

	/**
	 * The workspace chosen in the Create sheet, if any.
	 *
	 * Null means a new temporary workspace. Held until the assistant is chosen
	 * because the conversation row cannot be created before that decision.
	 */
	private var pendingWorkspaceId: String? = null
	private var searchJob: Job? = null
	private var archiveSearchJob: Job? = null
	/**
	 * The card-list presentation the user last chose.
	 *
	 * Memory-only and view-model scoped, like the home list's scene filter: a
	 * display preference that should survive closing and reopening the picker in
	 * one session, but is not worth a database row or a settings entry.
	 */
	private var lastScenePickerLayout = ScenePickerLayout.Wall

	init {
		viewModelScope.launch {
			repository.observeAll().collect { list ->
				val split = splitConversations(list)
				val ids = split.active.mapTo(mutableSetOf()) { it.id }
				_state.update { current ->
					current.copy(
						conversations = split.active,
						archivedConversations = split.archived,
						loaded = true,
						selectedIds = current.selectedIds.intersect(ids),
						// Keep selection mode while nothing is checked yet. The
						// old test required a selected id, so a background turn
						// updating a conversation dismissed the checkboxes before
						// the user had picked anything.
						selecting = current.selecting &&
							(current.selectedIds.isEmpty() || current.selectedIds.any { it in ids }),
					)
				}
			}
		}
		viewModelScope.launch {
			agents.observeAll().collect { list ->
				_state.update { it.copy(agentNames = list.associate { a -> a.id to a.name }) }
			}
		}
		viewModelScope.launch {
			repository.observeWorkspaces().collect { list ->
				_state.update {
					it.copy(
						workspaceNames = list.associate { w -> w.id to w.name },
						permanentWorkspaceIds = list.filter { w -> w.isPermanent }
							.mapTo(mutableSetOf()) { w -> w.id },
						permanentWorkspaces = list
							.filter { w -> w.isPermanent }
							.sortedBy { w -> w.name.lowercase() },
					)
				}
			}
		}
		// The live half of a row's state. Collected from the notification
		// registry rather than from the chat view models: those outlive their
		// screens, and copying "is it streaming" into a second map is how the
		// list and the notice come to disagree.
		viewModelScope.launch {
			TurnNotifications.running.collect { turns ->
				_state.update {
					it.copy(activeTurns = turns.associateBy { turn -> turn.conversationId })
				}
			}
		}
	}

	/**
	 * Begin creating a conversation.
	 *
	 * Starts with the default assistant. Which assistant a conversation belongs
	 * to is the first real decision about it, and the user has already answered
	 * that question once, on the assistants screen -- asking again on every new
	 * conversation made the answer a chore. [chooseAssistant] is the deliberate
	 * request to answer it again: the picker is still the only way to start with
	 * a non-default assistant, or with none.
	 *
	 * @param workspaceId an existing permanent workspace, or null for a new
	 *   temporary one.
	 * @param chooseAssistant ask which assistant instead of using the default.
	 */
	fun startNewConversation(
		workspaceId: String? = null,
		onCreated: (String) -> Unit = {},
		chooseAssistant: Boolean = false,
	) {
		pendingWorkspaceId = workspaceId
		viewModelScope.launch {
			// The assistant read failed once as an uncaught exception that
			// ended the process; report it where the Create sheet was instead.
			val available = runCatching { agents.all() }
				.onFailure { failure ->
					Diag.w("conv", "assistant list read failed", failure)
					_state.update {
						it.copy(
							error = context.getString(
								R.string.chat_new_conversation_failed,
								failure.message ?: failure::class.simpleName ?: "unknown error",
							),
						)
					}
				}
				.getOrNull() ?: return@launch
			when {
				available.isEmpty() -> {
					// Nothing to choose from: create with no assistant rather
					// than blocking. The default is seeded on database creation,
					// so this is only reachable if something went wrong there.
					pendingWorkspaceId = null
					create(null, workspaceId, onCreated)
				}

				// One assistant is not a choice, and neither is the default when
				// the user did not ask to pick one.
				available.size == 1 || !chooseAssistant -> {
					pendingWorkspaceId = null
					create(NewConversation.assistant(available), workspaceId, onCreated)
				}

				else -> _state.update { it.copy(choosingAgent = available) }
			}
		}
	}

	fun cancelChoosing() {
		pendingWorkspaceId = null
		_state.update { it.copy(choosingAgent = null) }
	}

	/** Create with the chosen assistant and hand back the new id. */
	fun chooseAgent(agent: AgentEntity?, onCreated: (String) -> Unit) {
		val workspaceId = pendingWorkspaceId
		pendingWorkspaceId = null
		_state.update { it.copy(choosingAgent = null) }
		create(agent, workspaceId, onCreated)
	}

	/**
	 * Open the built-in workshop, creating it on first use.
	 *
	 * The workspace is a permanent workspace the app owns; it is the one place
	 * where the role-play authoring helpers, the scene-proposal tool and the
	 * app-configuration helpers exist. Creating it lazily keeps first launch
	 * unchanged and makes the entry a normal product surface rather than a
	 * migration side effect.
	 *
	 * @param name the display name to use when creating it. Passed in rather than
	 *   read here because a view model holds the *application* context, whose
	 *   resources follow the system locale -- the activity's locale override is
	 *   not on it. Reading the name here stored "RP workshop" under a Chinese UI.
	 * @param onWorkspace called with the workshop's id on the main thread; the
	 *   caller navigates to the workspace detail screen (the workshop hub).
	 */
	fun openWorkshop(name: String, onWorkspace: (String) -> Unit) {
		openBuiltIn(name, R.string.workshop_open_failed, onWorkspace) {
			repository.ensureWorkshop(name)
		}
	}

	/**
	 * Start a conversation in the built-in workshop and open it.
	 *
	 * The one-tap counterpart to [openWorkshop]: the hub is for browsing the
	 * workshop's files and conversation list, while the common case is simply
	 * talking to the workshop agent. The workspace is created on first use, the
	 * default assistant starts the conversation, and the caller navigates to it.
	 */
	fun startWorkshopConversation(name: String, onCreated: (String) -> Unit) {
		openBuiltIn(name, R.string.workshop_open_failed, onWorkspace = { workspaceId ->
			startNewConversation(workspaceId = workspaceId, onCreated = onCreated)
		}) {
			repository.ensureWorkshop(name)
		}
	}

	/** The ensure-then-navigate path the workshop entry uses. */
	private fun openBuiltIn(
		name: String,
		errorRes: Int,
		onWorkspace: (String) -> Unit,
		ensure: suspend () -> WorkspaceEntity,
	) {
		viewModelScope.launch {
			runCatching {
				withContext(Dispatchers.IO) { ensure() }
			}.onSuccess { workspace ->
				onWorkspace(workspace.id)
			}.onFailure { failure ->
				// The display name is user content, so it stays out of the
				// diagnostics: the failure and the caller are enough to find it.
				Diag.w("workshop", "open failed", failure)
				_state.update {
					it.copy(
						error = context.getString(
							errorRes,
							failure.message ?: failure::class.simpleName ?: "unknown error",
						),
					)
				}
			}
		}
	}

	/**
	 * Open the new-scene card picker and read what it can offer.
	 *
	 * The workshop is ensured first: every new scene is written into it and the
	 * story cards are its `rp/` tree, so the picker cannot list material the
	 * create path could not use. Read on open rather than observed -- a scene is
	 * configured once, and the card the user picked is the copy taken here.
	 *
	 * @param workshopName the display name used if the workshop has to be
	 *   created. Passed in because a view model holds the application context,
	 *   whose resources follow the system locale rather than the UI's.
	 */
	fun openScenePicker(workshopName: String) {
		if (_state.value.scenePicker != null) return
		_state.update {
			it.copy(scenePicker = ScenePickerState(layout = lastScenePickerLayout))
		}
		viewModelScope.launch {
			val loaded = withContext(Dispatchers.IO) {
				runCatching {
					val workshop = repository.ensureWorkshop(workshopName)
					LoadedScenePicker(
						workshopId = workshop.id,
						assistants = agents.all(),
						scan = RoleplayStoryLoader.scan(repository.workspace(workshop.id)),
					)
				}.onFailure { failure ->
					Diag.w("scene", "picker load failed", failure)
				}.getOrNull()
			}
			_state.update { current ->
				val picker = current.scenePicker ?: return@update current
				if (loaded == null) {
					return@update current.copy(
						scenePicker = picker.copy(
							loading = false,
							error = context.getString(R.string.scene_picker_load_failed),
						),
					)
				}
				current.copy(
					scenePicker = picker.copy(
						workshopId = loaded.workshopId,
						assistants = loaded.assistants,
						defaultAssistantId = loaded.assistants.firstOrNull { it.isDefault }?.id
							?: loaded.assistants.firstOrNull()?.id,
						assistantCards = loaded.assistants.mapNotNull { agent ->
							RoleplayCodec.decodeCard(agent.rpJson)
								?.let { card -> SceneCard.Assistant(agent, card) }
						},
						storyCards = loaded.scan.entries.map { entry ->
							entry.story?.let { SceneCard.Story(it) }
								?: SceneCard.Broken(entry.folder, entry.issues, entry.error)
						},
						// Shipped examples are constants, not a scan result: they
						// are always here, even on a first launch with no material.
						builtinCards = BuiltinStories.all.map { SceneCard.Builtin(it) },
						loading = false,
						error = null,
					),
				)
			}
		}
	}

	/** Select a card and seed the editable scene text from its source. */
	fun selectSceneCard(key: String) {
		_state.update { current ->
			val picker = current.scenePicker ?: return@update current
			val index = picker.cards.indexOfFirst { it.key == key }
			if (index < 0) return@update current
			if (picker.selectedKey == key) return@update current
			val card = picker.cards[index]
			val scene = when (card) {
				is SceneCard.Story -> card.story.scene
				is SceneCard.Builtin -> card.builtin.scene
				else -> null
			}
			current.copy(
				scenePicker = picker.copy(
					selectedKey = key,
					// Returning from the detail must land the stack on this card.
					stackIndex = index,
					world = scene?.world.orEmpty(),
					premise = scene?.premise.orEmpty(),
					userPersona = scene?.userPersona.orEmpty(),
					format = scene?.format.orEmpty(),
					notes = scene?.notes.orEmpty(),
					// A story has no assistant row of its own; the default one
					// supplies the model. A card-sourced scene is its own
					// assistant, so the picker is not shown there.
					modelAssistantId = picker.defaultAssistantId,
					error = null,
					notice = null,
				),
			)
		}
	}

	/** Back from one card's detail to the list. */
	fun clearSceneSelection() {
		_state.update { current ->
			val picker = current.scenePicker ?: return@update current
			current.copy(scenePicker = picker.copy(selectedKey = null, error = null))
		}
	}

	/** Switch the list between the wall and the card stack. */
	fun setScenePickerLayout(layout: ScenePickerLayout) {
		lastScenePickerLayout = layout
		_state.update { current ->
			val picker = current.scenePicker ?: return@update current
			current.copy(scenePicker = picker.copy(layout = layout))
		}
	}

	/** Remember where the card stack is, so the detail can return to it. */
	fun setSceneStackIndex(index: Int) {
		_state.update { current ->
			val picker = current.scenePicker ?: return@update current
			val clamped = deckStartIndex(picker.cards.size, index)
			if (picker.stackIndex == clamped) return@update current
			current.copy(scenePicker = picker.copy(stackIndex = clamped))
		}
	}

	/** Change the open picker in place; the wall's only writer. */
	fun updateScenePicker(transform: (ScenePickerState) -> ScenePickerState) {
		_state.update { current ->
			current.scenePicker?.let { current.copy(scenePicker = transform(it)) } ?: current
		}
	}

	/** Choose which assistant's model a story-sourced scene copies. */
	fun setSceneModelAssistant(agentId: String) {
		_state.update { current ->
			val picker = current.scenePicker ?: return@update current
			if (picker.assistants.none { it.id == agentId }) return@update current
			current.copy(scenePicker = picker.copy(modelAssistantId = agentId, error = null))
		}
	}

	/** Close the picker, unless the conversation is already being written. */
	fun cancelScene() {
		if (_state.value.scenePicker?.creating == true) return
		_state.update { it.copy(scenePicker = null) }
	}

	/**
	 * Scan the other permanent workspaces for story folders to import.
	 *
	 * RP material used to be reachable from any permanent workspace; it now has
	 * one home. Old folders are not stranded: this sheet finds them and the copy
	 * is a normal workspace import (quota, naming, never a reference), so the
	 * workshop becomes their new home without the user touching Files.
	 */
	fun openSceneImporter() {
		val picker = _state.value.scenePicker ?: return
		if (picker.importLoading) return
		_state.update { current ->
			current.scenePicker?.let {
				current.copy(
					scenePicker = it.copy(
						importCandidates = emptyList(),
						importLoading = true,
						importError = null,
					),
				)
			} ?: current
		}
		viewModelScope.launch {
			val workshopId = picker.workshopId
			val candidates = withContext(Dispatchers.IO) {
				runCatching {
					repository.workspaces()
						.filter { workspace -> workspace.isPermanent && workspace.id != workshopId }
						.sortedBy { workspace -> workspace.name.lowercase() }
						.flatMap { workspace ->
							RoleplayStoryLoader.scan(repository.workspace(workspace.id)).entries
								.map { entry ->
									SceneImportCandidate(
										workspaceId = workspace.id,
										workspaceName = workspace.name,
										entry = entry,
									)
								}
						}
						.take(SCENE_IMPORT_LIMIT)
				}.onFailure { failure ->
					Diag.w("scene", "import scan failed", failure)
				}.getOrDefault(emptyList())
			}
			_state.update { current ->
				val pickerNow = current.scenePicker ?: return@update current
				current.copy(scenePicker = pickerNow.copy(importCandidates = candidates, importLoading = false))
			}
		}
	}

	/** Close the import sheet. */
	fun closeSceneImporter() {
		if (_state.value.scenePicker?.importBusy != null) return
		_state.update { current ->
			current.scenePicker?.let {
				current.copy(scenePicker = it.copy(importCandidates = null, importError = null))
			} ?: current
		}
	}

	/**
	 * Copy one found story folder into the workshop and select the copy.
	 *
	 * The copy is a snapshot, never a reference, and it does not wait for the
	 * source to be fixed: a broken story is still worth moving into the
	 * workshop, which is the only place it can be repaired through the agent.
	 */
	fun importSceneStory(key: String) {
		val picker = _state.value.scenePicker ?: return
		if (picker.importBusy != null) return
		val candidate = picker.importCandidates?.firstOrNull { it.key == key } ?: return
		val workshopId = picker.workshopId ?: return
		_state.update { current ->
			current.scenePicker?.let {
				current.copy(scenePicker = it.copy(importBusy = key, importError = null))
			} ?: current
		}
		viewModelScope.launch {
			var failureMessage: String? = null
			val outcome = withContext(Dispatchers.IO) {
				runCatching {
					val target = repository.workspace(workshopId)
					val imported = RoleplayStoryLoader.importStory(
						source = repository.workspace(candidate.workspaceId),
						folder = candidate.entry.folder,
						target = target,
					)
					if (imported is StoryImport.Failed) error(imported.reason)
					imported as StoryImport.Ok
					val story = (RoleplayStoryLoader.load(target, imported.folder) as? StoryOutcome.Ok)?.story
					SceneImportOutcome(imported, story, RoleplayStoryLoader.scan(target))
				}.onFailure { failure ->
					failureMessage = failure.message
					Diag.w("scene", "story import failed folderLength=${candidate.entry.folder.length}", failure)
				}.getOrNull()
			}
			_state.update { current ->
				val pickerNow = current.scenePicker ?: return@update current
				val failed = outcome == null
				if (failed) {
					return@update current.copy(
						scenePicker = pickerNow.copy(
							importBusy = null,
							importError = context.getString(
								R.string.scene_import_failed,
								failureMessage ?: "unknown error",
							),
						),
					)
				}
				val done = outcome
				val remaining = pickerNow.importCandidates.orEmpty()
					.filterNot { it.key == key }
				val story = done.story
				if (story == null) {
					return@update current.copy(
						scenePicker = pickerNow.copy(
							importBusy = null,
							importCandidates = remaining,
							importError = null,
							notice = context.getString(
								R.string.scene_import_done_unreadable,
								done.imported.folder,
							),
						),
					)
				}
				val scene = story.scene
				val newStoryCards = done.scan.entries.map { entry ->
					entry.story?.let { SceneCard.Story(it) }
						?: SceneCard.Broken(entry.folder, entry.issues, entry.error)
				}
				val importedKey = "story:${story.folder}"
				val importedIndex = pickerNow.assistantCards.size +
					newStoryCards.indexOfFirst { it.key == importedKey }
				current.copy(
					scenePicker = pickerNow.copy(
						importBusy = null,
						importCandidates = remaining,
						importError = done.imported.sceneSkipped?.let { reason ->
							context.getString(R.string.scene_import_scene_skipped, reason)
						},
						storyCards = newStoryCards,
						selectedKey = importedKey,
						// Returning from the imported story's detail lands the
						// stack on it, not on whatever page it was on before.
						stackIndex = importedIndex.coerceAtLeast(0),
						world = scene?.world.orEmpty(),
						premise = scene?.premise.orEmpty(),
						userPersona = scene?.userPersona.orEmpty(),
						format = scene?.format.orEmpty(),
						notes = scene?.notes.orEmpty(),
						modelAssistantId = pickerNow.defaultAssistantId,
						notice = if (done.imported.imagesSkipped.isNotEmpty()) {
							context.getString(
								R.string.scene_import_images_skipped,
								story.folder,
								done.imported.imagesSkipped.size,
							)
						} else {
							context.getString(R.string.scene_import_done, story.folder)
						},
					),
				)
			}
			Diag.i("scene", "story imported")
		}
	}

	/**
	 * Copy the selected built-in example into the workshop as story files.
	 *
	 * The examples are app constants, so this is the only way to get an
	 * editable copy -- and it is a user gesture, never something a turn can
	 * trigger. The copy goes through [BuiltinStory.copyTo] and the ordinary
	 * [WorkspaceTransfer], so naming, quota and the path fence are the same as
	 * every other import; then the copy is selected, because the point of
	 * copying is to leave the read-only example for the editable story.
	 */
	fun copyBuiltinToWorkshop() {
		val picker = _state.value.scenePicker ?: return
		if (picker.copying) return
		val builtin = picker.selectedBuiltin() ?: return
		val workshopId = picker.workshopId ?: return
		_state.update { current ->
			current.scenePicker?.let {
				current.copy(scenePicker = it.copy(copying = true, error = null, notice = null))
			} ?: current
		}
		viewModelScope.launch {
			var failureMessage: String? = null
			val outcome = withContext(Dispatchers.IO) {
				runCatching {
					val target = repository.workspace(workshopId)
					val copied = builtin.copyTo(target)
					if (copied is BuiltinCopy.Failed) error(copied.reason)
					copied as BuiltinCopy.Ok
					val story = (RoleplayStoryLoader.load(target, copied.folder) as? StoryOutcome.Ok)
						?.story
					SceneImportOutcome(
						imported = StoryImport.Ok(copied.folder, copied.files, copied.sceneSkipped),
						story = story,
						scan = RoleplayStoryLoader.scan(target),
					)
				}.onFailure { failure ->
					failureMessage = failure.message
					Diag.w("scene", "built-in copy failed slug=${builtin.slug}", failure)
				}.getOrNull()
			}
			_state.update { current ->
				val pickerNow = current.scenePicker ?: return@update current
				if (outcome == null) {
					return@update current.copy(
						scenePicker = pickerNow.copy(
							copying = false,
							error = context.getString(
								R.string.scene_picker_builtin_copy_failed,
								failureMessage ?: "unknown error",
							),
						),
					)
				}
				val story = outcome.story
				if (story == null) {
					return@update current.copy(
						scenePicker = pickerNow.copy(
							copying = false,
							error = context.getString(
								R.string.scene_picker_builtin_copy_failed,
								"the copy could not be read back",
							),
						),
					)
				}
				val scene = story.scene
				val storyCards = outcome.scan.entries.map { entry ->
					entry.story?.let { SceneCard.Story(it) }
						?: SceneCard.Broken(entry.folder, entry.issues, entry.error)
				}
				val copiedKey = "story:${story.folder}"
				val copiedIndex = pickerNow.assistantCards.size +
					storyCards.indexOfFirst { it.key == copiedKey }
				val notice = outcome.imported.sceneSkipped?.let { reason ->
					context.getString(
						R.string.scene_picker_builtin_scene_skipped,
						story.folder,
						reason,
					)
				} ?: context.getString(R.string.scene_picker_builtin_copied, story.folder)
				current.copy(
					scenePicker = pickerNow.copy(
						copying = false,
						error = null,
						storyCards = storyCards,
						selectedKey = copiedKey,
						stackIndex = copiedIndex.coerceAtLeast(0),
						world = scene?.world.orEmpty(),
						premise = scene?.premise.orEmpty(),
						userPersona = scene?.userPersona.orEmpty(),
						format = scene?.format.orEmpty(),
						notes = scene?.notes.orEmpty(),
						modelAssistantId = pickerNow.defaultAssistantId,
						notice = notice,
					),
				)
			}
		}
	}

	/**
	 * The name a story-sourced scene is created with.
	 *
	 * The card's own name, then the model assistant's, then the folder name: a
	 * story file is not owned by an assistant, so it can name itself, and the
	 * home list still needs a readable title when it does not.
	 */
	private fun storyCharacterName(story: RoleplayStory, agent: AgentEntity?): String =
		story.card.name.trim()
			.ifBlank { agent?.name?.trim().orEmpty() }
			.ifBlank { story.folder.substringAfterLast('/') }

	/**
	 * Create the conversation behind the open picker.
	 *
	 * One path for both sources. A scene is a conversation with three things
	 * frozen into it, and only their origin differs:
	 *
	 * - **The title and frozen character name** are the character's. A story
	 *   card can name itself; an assistant-sourced character is named by its
	 *   assistant, and a story with no name falls back to the assistant, then
	 *   the folder.
	 * - **The workspace is the workshop**, always. That is the promise of the
	 *   one home: the story's `rp/` folder, the scene's frozen copy and any
	 *   later file tools all point at the same tree, and the user is never
	 *   asked to choose a path they do not need to know.
	 * - **Tools are an explicit empty list.** `null` would copy the assistant's
	 *   tool set, so a story would start with whatever file and web tools the
	 *   assistant happens to carry. The conversation tool sheet is where the
	 *   user adds them later, which is deliberately not a field on this page.
	 *
	 * The scene's own page style, typed status and opening questions are not
	 * fields here: for a story they are carried over untouched from its
	 * `scene.json`, and for a card there are none.
	 *
	 * A failure keeps the picker open with the reason inside it: the card and
	 * the typed fields are the only copy of what the user chose, and closing
	 * over a retryable database error would throw them away.
	 */
	fun startScene(onCreated: (String) -> Unit) {
		val picker = _state.value.scenePicker ?: return
		if (!picker.canStart) return
		val workshopId = picker.workshopId ?: return
		val card = picker.selected ?: return
		val agent: AgentEntity?
		val cardJson: String
		val cardValue: RoleplayCard
		val characterName: String
		val systemPrompt: String
		when (card) {
			is SceneCard.Assistant -> {
				agent = card.agent
				// The raw JSON, not a re-encoded card: an unknown field written
				// by a newer release survives into the snapshot.
				cardJson = card.agent.rpJson
				cardValue = card.card
				characterName = card.agent.name.trim()
				systemPrompt = card.agent.systemPrompt
			}

			is SceneCard.Story -> {
				agent = picker.modelAssistant
				cardJson = card.story.cardJson
				cardValue = card.story.card
				characterName = storyCharacterName(card.story, agent)
				systemPrompt = agent?.systemPrompt.orEmpty()
			}

			is SceneCard.Builtin -> {
				// A shipped example is not owned by an assistant, so it supplies
				// its card and name; the chosen/default assistant supplies the
				// model, like a story folder does. The copy this freezes is the
				// user's to edit -- the constant stays untouched.
				agent = picker.modelAssistant
				cardJson = card.builtin.cardJson
				cardValue = card.builtin.card
				characterName = card.builtin.card.name.trim()
					.ifBlank { agent?.name?.trim().orEmpty() }
					.ifBlank { card.builtin.title }
				systemPrompt = agent?.systemPrompt.orEmpty()
			}

			is SceneCard.Broken -> return
		}
		val scene = picker.scene()
		Diag.i(
			"scene",
			"create source=" + when (card) {
				is SceneCard.Story -> "story"
				is SceneCard.Builtin -> "built-in"
				else -> "assistant"
			} + " workspace=${Diag.shortId(workshopId)} chars=${RoleplayLimits.sceneChars(scene)}",
		)
		_state.update { current ->
			current.scenePicker?.let {
				current.copy(scenePicker = it.copy(creating = true, error = null))
			} ?: current
		}
		viewModelScope.launch {
			// The creator is the one writer of a scene conversation: it freezes
			// the persona into `rpSnapshotJson` and writes the greeting in the
			// same transaction, so a scene never exists unpinned and then
			// silently picks a different character on its first turn. It is the
			// same writer the workshop's proposal card uses.
			val result = runCatching {
				sceneCreator.create(
					title = characterName.ifBlank { context.getString(R.string.scene_title) },
					agent = agent,
					workspaceId = workshopId,
					cardJson = cardJson,
					card = cardValue,
					characterName = characterName.ifBlank { agent?.name.orEmpty() },
					systemPrompt = systemPrompt,
					scene = scene,
					sessionMode = newConversationSessionMode(),
				)
			}
			result.onSuccess { conversation ->
				Diag.i(
					"scene",
					"created id=${Diag.shortId(conversation.id)} " +
						"agent=${Diag.shortId(conversation.agentId)} " +
						"workspace=${Diag.shortId(conversation.workspaceId)} " +
						"cardChars=${RoleplayLimits.cardChars(cardValue)}",
				)
				_state.update { it.copy(scenePicker = null) }
				onCreated(conversation.id)
			}.onFailure { failure ->
				Diag.w(
					"scene",
					"create failed workspace=${Diag.shortId(workshopId)}",
					failure,
				)
				val message = context.getString(
					R.string.chat_new_conversation_failed,
					failure.message ?: failure::class.simpleName ?: "unknown error",
				)
				_state.update { current ->
					current.scenePicker?.let {
						current.copy(scenePicker = it.copy(creating = false, error = message))
					} ?: current
				}
			}
		}
	}

	/**
	 * The session mode a new conversation starts in.
	 *
	 * One expression shared by the ordinary and the scene creation paths: the
	 * Create sheet's choice applies to every new conversation, and two copies of
	 * this conditional would be two places for the preference to drift.
	 */
	private fun newConversationSessionMode(): String =
		if (secure.newConversationContinuous()) SessionMode.CONTINUOUS else SessionMode.CLASSIC

	private fun create(
		agent: AgentEntity?,
		workspaceId: String?,
		onCreated: ((String) -> Unit)? = null,
	) {
		Diag.i(
			"conv",
			"create agent=${Diag.shortId(agent?.id)} workspace=${Diag.shortId(workspaceId)}",
		)
		viewModelScope.launch {
			// A create that fails must not take the process down with it: the
			// Create sheet has already closed, so the home screen's error row
			// is the only place the failure can be reported. Nothing is lost
			// here -- a conversation either exists or it does not -- but the
			// tap that failed has to say so.
			val conversation = runCatching {
				repository.create(
					title = context.getString(R.string.chat_title_fallback),
					agent = agent,
					workspaceId = workspaceId,
					sessionMode = newConversationSessionMode(),
				)
			}.onFailure { failure ->
				Diag.w(
					"conv",
					"create failed agent=${Diag.shortId(agent?.id)} " +
						"workspace=${Diag.shortId(workspaceId)}",
					failure,
				)
				_state.update {
					it.copy(
						error = context.getString(
							R.string.chat_new_conversation_failed,
							failure.message ?: failure::class.simpleName ?: "unknown error",
						),
					)
				}
			}.getOrNull() ?: return@launch
			Diag.i(
				"conv",
				"created id=${Diag.shortId(conversation.id)} " +
					"agent=${Diag.shortId(conversation.agentId)} " +
					"workspace=${Diag.shortId(conversation.workspaceId)}",
			)
			onCreated?.invoke(conversation.id)
		}
	}

	/**
	 * Import a portable conversation bundle into a new conversation.
	 *
	 * The bundle is untrusted input. The codec validates the format; only
	 * attachment paths that the bundle's own messages reference are copied; and
	 * every file goes through [WorkspaceTransfer], so the quota, per-file cap,
	 * free-space reserve and path fence are the same ones a user-picked file
	 * obeys.
	 *
	 * The target assistant is the local default: the bundle does not carry an
	 * assistant, and an id from the source install would be meaningless here.
	 * The messages' model labels are kept as history, not as a setting.
	 */
	fun importConversationBundle(uri: Uri, onResult: (String?, String?) -> Unit) {
		viewModelScope.launch {
			val outcome = withContext(Dispatchers.IO) {
				runCatching {
					val input = context.contentResolver.openInputStream(uri)
						?: error("could not open the bundle")
					val archive = input.use { ConversationBundleZip.read(it) }
						?: error("not a valid conversation bundle")
					val bundle = ConversationBundleCodec.decode(archive.json)
						?: error("not a valid conversation bundle")
					if (bundle.messages.isEmpty()) error("the bundle has no messages")
					val agent = agents.defaultAgent() ?: agents.all().firstOrNull()
					val conversation = repository.create(
						title = bundle.title.trim().ifBlank { "Imported conversation" }.take(200),
						agent = agent,
						sessionMode = SessionMode.parse(bundle.sessionMode),
					)
					val workspace = repository.workspace(conversation)
					val transfer = WorkspaceTransfer(workspace)
					val referenced = bundle.messages
						.flatMap { ConversationBundleCodec.attachmentPaths(it.attachmentsJson) }
						.toSet()
					var copiedFiles = 0
					for ((path, bytes) in archive.files) {
						if (path !in referenced) continue
						val result = transfer.import(destinationPath = path, maxBytes = null) {
							bytes.inputStream()
						}
						if (result is WorkspaceTransfer.Outcome.Ok) copiedFiles++
					}
					var parent: String? = null
					var index = 0
					for (message in bundle.messages) {
						val id = UUID.randomUUID().toString()
						val createdAt = message.createdAt.takeIf { it > 0 }
							?: (System.currentTimeMillis() + index)
						repository.appendMessage(
							MessageEntity(
								id = id,
								conversationId = conversation.id,
								parentId = parent,
								role = message.role,
								content = message.content,
								reasoning = message.reasoning,
								reasoningSignature = message.reasoningSignature,
								providerState = message.providerState,
								model = message.model,
								finishReason = message.finishReason,
								createdAt = createdAt,
								promptTokens = message.promptTokens,
								completionTokens = message.completionTokens,
								cachedPromptTokens = message.cachedPromptTokens,
								reasoningTokens = message.reasoningTokens,
								timeToFirstTokenMs = message.timeToFirstTokenMs,
								generationMs = message.generationMs,
								error = message.error,
								toolCallsJson = message.toolCallsJson,
								toolCallId = message.toolCallId,
								toolName = message.toolName,
								changedFilesJson = message.changedFilesJson,
								attachmentsJson = message.attachmentsJson,
								mutated = message.mutated,
							),
							parent,
						)
						parent = id
						index++
					}
					Diag.i(
						"import",
						"conversation messages=${bundle.messages.size} " +
							"attachments=$copiedFiles sessionMode=${conversation.sessionMode}",
					)
					conversation.id
				}
			}
			outcome.onSuccess { onResult(it, null) }
				.onFailure { failure ->
					Diag.w("import", "conversation bundle failed", failure)
					onResult(null, failure.message ?: "Could not import the conversation.")
				}
		}
	}

	/**
	 * Import a `.iwsk` archive: one workspace, its files and its conversations.
	 *
	 * Where it lands follows the archive (see `importWorkspaceArchive`): a
	 * permanent workspace becomes a new permanent one, a temporary one becomes a
	 * new conversation, and the workshop merges -- or replaces its files first
	 * when [overwriteWorkshop] is set. The result is the target workspace id, or
	 * null for a temporary workspace (which has no id of its own).
	 */
	fun importWorkspaceArchive(
		uri: Uri,
		overwriteWorkshop: Boolean,
		onResult: (String?, String?) -> Unit,
	) {
		viewModelScope.launch {
			val outcome = withContext(Dispatchers.IO) {
				runCatching {
					val input = context.contentResolver.openInputStream(uri)
						?: error("could not open the archive")
					val agent = agents.defaultAgent() ?: agents.all().firstOrNull()
					val imported = input.use {
						com.inhuman.ui.backup.importWorkspaceArchive(
							repository = repository,
							input = it,
							overwriteWorkshop = overwriteWorkshop,
							agent = agent,
							workshopName = context.getString(R.string.workshop_name),
							stagingRoot = java.io.File(context.cacheDir, "iwsk-staging"),
						)
					}
					imported.workspaceId
				}
			}
			outcome.onSuccess { onResult(it, null) }
				.onFailure { failure ->
					Diag.w("import", "workspace archive failed", failure)
					onResult(null, failure.message ?: "Could not import the workspace archive.")
				}
		}
	}

	/**
	 * Import whatever the user picked: a conversation bundle or a `.iwsk`.
	 *
	 * One entry, because the system picker cannot tell the two apart and asking
	 * the user to know which file is which is worse than reading it. A workspace
	 * archive with kind `workshop` comes back as [ImportOutcome.NeedsWorkshopChoice]
	 * -- merging and replacing land different things, so that one question is the
	 * caller's to ask.
	 */
	fun importAny(uri: Uri, onResult: (ImportOutcome) -> Unit) {
		viewModelScope.launch {
			val manifest = withContext(Dispatchers.IO) {
				runCatching {
					// Manifest-only probe: the file bodies still go through the staging
					// directory (a 4 GiB archive is no longer read into memory), so it has
					// to be thrown away afterwards.
					val staging = java.io.File(context.cacheDir, "iwsk-probe")
					try {
						context.contentResolver.openInputStream(uri)?.use { input ->
							com.inhuman.ui.backup.WorkspaceArchiveReader.read(input, staging)?.manifest
						}
					} finally {
						staging.deleteRecursively()
					}
				}.getOrNull()
			}
			when {
				manifest == null -> importConversationBundle(uri) { id, error ->
					onResult(
						if (id != null) {
							ImportOutcome.Conversation(id)
						} else {
							ImportOutcome.Failed(
								error ?: "Could not import the conversation bundle.",
							)
						},
					)
				}
				manifest.kind == "workshop" -> onResult(ImportOutcome.NeedsWorkshopChoice)
				else -> importWorkspaceArchive(uri, overwriteWorkshop = false) { _, error ->
					onResult(
						if (error == null) {
							ImportOutcome.Workspace
						} else {
							ImportOutcome.Failed(error)
						},
					)
				}
			}
		}
	}

	/** What [importAny] found and did. */
	sealed interface ImportOutcome {
		/** A conversation was created and can be opened. */
		data class Conversation(val id: String) : ImportOutcome

		/** A workspace landed; there is no single conversation to open. */
		data object Workspace : ImportOutcome

		/** A workshop archive: ask merge or overwrite, then call `importWorkspaceArchive`. */
		data object NeedsWorkshopChoice : ImportOutcome

		data class Failed(val message: String) : ImportOutcome
	}

	/**
	 * Count the files in a conversation's workspace, for the confirmation.
	 *
	 * Runs off the main thread: the count walks the directory, and a workspace
	 * that the model has been filling can hold thousands of entries.
	 */
	fun countFiles(conversation: ConversationEntity) {
		viewModelScope.launch {
			val count = withContext(Dispatchers.IO) {
				val workspace = runCatching { repository.workspace(conversation) }
					.onFailure {
						Diag.w(
							"workspace",
							"delete preview: workspace did not open " +
								"conv=${Diag.shortId(conversation.id)}",
							it,
						)
					}
					.getOrNull() ?: return@withContext null
				runCatching { workspace.fileCount() }
					.onFailure {
						Diag.w(
							"workspace",
							"delete preview: count failed conv=${Diag.shortId(conversation.id)}",
							it,
						)
					}
					.getOrNull()
			}
			// A null count means the workspace could not be read. Left absent so
			// the dialog says less rather than claiming zero files in a folder
			// that might be full.
			if (count != null) {
				_state.update { it.copy(deletePreviewCounts = it.deletePreviewCounts + (conversation.id to count)) }
			}
		}
	}

	fun cancelDelete() {
		// The count is dropped on cancel so a later confirmation cannot show a
		// stale number for a folder that has changed in between.
		_state.update { it.copy(deletePreviewCounts = emptyMap()) }
	}

	/**
	 * Delete a conversation, its messages, and—when its workspace is
	 * temporary—the workspace and files. A permanent workspace is left intact.
	 *
	 * The count is cleared first: if the deletion fails, the next confirmation
	 * should recount rather than reuse a number that was true a minute ago.
	 */
	fun delete(conversation: ConversationEntity) {
		// One attempt per conversation at a time. The row disappears from the
		// list only when the delete succeeds, so the dialog is still open while
		// it runs; a second tap used to start a second delete of the same id.
		if (conversation.id in _state.value.deletingIds) return
		Diag.i("conv", "delete id=${Diag.shortId(conversation.id)}")
		_state.update {
			it.copy(
				deletePreviewCounts = emptyMap(),
				deletingIds = it.deletingIds + conversation.id,
			)
		}
		viewModelScope.launch {
			runCatching { repository.delete(conversation) }
				.onSuccess {
					Diag.i("conv", "deleted id=${Diag.shortId(conversation.id)}")
					// A "reply ready" notice for a row that no longer exists would
					// open nothing.
					TurnNotifications.dismissCompletion(context, conversation.id)
				}
				.onFailure { failure ->
					// This used to throw inside the coroutine: the dialog stayed
					// open forever and the user was told nothing. A delete that
					// fails is a thing to report, not to crash on.
					Diag.w(
						"conv",
						"delete failed id=${Diag.shortId(conversation.id)}",
						failure,
					)
					_state.update {
						it.copy(error = context.getString(R.string.home_delete_failed))
					}
				}
			_state.update { it.copy(deletingIds = it.deletingIds - conversation.id) }
		}
	}

	fun setPinned(conversation: ConversationEntity, pinned: Boolean) {
		Diag.d("conv", "pin id=${Diag.shortId(conversation.id)} pinned=$pinned")
		viewModelScope.launch { repository.setPinned(conversation.id, pinned) }
	}

	/**
	 * Move a conversation into the archive.
	 *
	 * Not a delete and not a capability change: the row, its messages, its
	 * workspace and its rewind points stay where they are, and the archive view
	 * can open it or restore it. No confirmation is asked for the same reason
	 * deleting files in the workspace does not ask by default -- the action is
	 * reversible, and asking "are you sure?" when the answer is always yes
	 * trains people to click through the questions that matter.
	 *
	 * The row leaves the list when the database emits, not before: a failed
	 * write must not make a conversation look archived when it is not.
	 */
	fun archive(conversation: ConversationEntity) {
		Diag.i("conv", "archive id=${Diag.shortId(conversation.id)}")
		viewModelScope.launch {
			runCatching { repository.archive(conversation.id) }
				.onFailure { failure ->
					Diag.w("conv", "archive failed id=${Diag.shortId(conversation.id)}", failure)
					_state.update {
						it.copy(error = context.getString(R.string.home_archive_failed))
					}
				}
		}
	}

	/** Put an archived conversation back in the home list at its old position. */
	fun unarchive(conversation: ConversationEntity) {
		Diag.i("conv", "unarchive id=${Diag.shortId(conversation.id)}")
		viewModelScope.launch {
			runCatching { repository.unarchive(conversation.id) }
				.onFailure { failure ->
					Diag.w("conv", "unarchive failed id=${Diag.shortId(conversation.id)}", failure)
					_state.update {
						it.copy(error = context.getString(R.string.home_restore_failed))
					}
				}
		}
	}

	/**
	 * Rename a conversation from the home list.
	 *
	 * The chat menu has always had this; the list did not, so changing a title
	 * meant loading the whole transcript to reach a rename dialog. The
	 * repository call is the same one that path makes, which is why a temporary
	 * workspace's display name stays in step with its conversation.
	 *
	 * A failed rename reports through the same error row the delete and the
	 * create use; a title edit that silently did nothing would look like a
	 * typo on the user's part.
	 */
	fun rename(conversation: ConversationEntity, title: String) {
		val trimmed = title.trim()
		if (trimmed.isEmpty()) return
		Diag.i("conv", "rename id=${Diag.shortId(conversation.id)} chars=${trimmed.length}")
		viewModelScope.launch {
			runCatching { repository.rename(conversation.id, trimmed) }
				.onFailure { failure ->
					Diag.w("conv", "rename failed id=${Diag.shortId(conversation.id)}", failure)
					_state.update {
						it.copy(
							error = context.getString(
								R.string.home_rename_failed,
								failure.message ?: failure::class.simpleName ?: "unknown error",
							),
						)
					}
				}
		}
	}

	fun beginSelection(id: String? = null) {
		_state.update { current ->
			current.copy(
				selecting = true,
				selectedIds = if (id == null) current.selectedIds else current.selectedIds + id,
			)
		}
	}

	fun toggleSelection(id: String) {
		_state.update { current ->
			val next = if (id in current.selectedIds) {
				current.selectedIds - id
			} else {
				current.selectedIds + id
			}
			current.copy(selectedIds = next, selecting = true)
		}
	}

	fun cancelSelection() {
		_state.update { it.copy(selecting = false, selectedIds = emptySet()) }
	}

	/**
	 * Select every conversation, or clear the checks when they all are.
	 *
	 * The set is derived from the list at tap time rather than stored as an
	 * "all" flag. A conversation created by a running turn must not become
	 * selected without a tap, and the delete dialog must name exactly the rows
	 * the user saw checked.
	 */
	fun toggleSelectAll() {
		_state.update { current ->
			val all = current.conversations.mapTo(mutableSetOf()) { it.id }
			val next = if (all.isNotEmpty() && current.selectedIds.containsAll(all)) {
				emptySet<String>()
			} else {
				all
			}
			current.copy(selecting = true, selectedIds = next)
		}
	}

	fun clearError() {
		_state.update { it.copy(error = null) }
	}

	/** Delete every selected conversation, leaving permanent workspaces intact. */
	fun deleteSelected() {
		val current = _state.value
		if (current.deletingSelection || current.selectedIds.isEmpty()) return
		val targets = current.conversations.filter { it.id in current.selectedIds }
		if (targets.isEmpty()) {
			cancelSelection()
			return
		}
		_state.update { it.copy(deletingSelection = true, deletePreviewCounts = emptyMap()) }
		viewModelScope.launch {
			val deleted = repository.deleteConversations(targets)
			_state.update {
				it.copy(
					deletingSelection = false,
					selecting = false,
					selectedIds = emptySet(),
					error = if (deleted == targets.size) {
						null
					} else {
						context.getString(R.string.home_bulk_delete_partial, deleted, targets.size)
					},
				)
			}
			Diag.i("conv", "bulk delete requested=${targets.size} deleted=$deleted")
			if (deleted == targets.size) {
				targets.forEach { TurnNotifications.dismissCompletion(context, it.id) }
			}
		}
	}

	/**
	 * Archive every selected conversation.
	 *
	 * The targets are read from the active list at tap time, like the bulk
	 * delete's, so the count the error names is exactly the rows the user saw
	 * checked. Selection mode ends whether the write succeeds or not: a partial
	 * archive reports what happened instead of leaving a selection that no
	 * longer means what it meant.
	 */
	fun archiveSelected() {
		val current = _state.value
		if (current.selectedIds.isEmpty()) return
		val targets = current.conversations.filter { it.id in current.selectedIds }
		if (targets.isEmpty()) {
			cancelSelection()
			return
		}
		_state.update { it.copy(selecting = false, selectedIds = emptySet()) }
		viewModelScope.launch {
			val archived = runCatching { repository.archiveConversations(targets) }
				.onFailure { failure ->
					Diag.w("conv", "bulk archive failed requested=${targets.size}", failure)
				}
				.getOrDefault(0)
			if (archived != targets.size) {
				_state.update {
					it.copy(
						error = context.getString(
							R.string.home_archive_partial,
							archived,
							targets.size,
						),
					)
				}
			}
			Diag.i("conv", "bulk archive requested=${targets.size} archived=$archived")
		}
	}

	/**
	 * Debounced global search.
	 *
	 * The field is deliberately not backed by a database flow: each keystroke
	 * would re-run the `LIKE` query, and a title like "test" can match many
	 * message rows. A 250 ms delay is enough to make typing feel immediate while
	 * keeping the query count proportional to pauses, not keys.
	 */
	fun onSearchQueryChange(query: String) {
		_state.update { it.copy(searchQuery = query) }
		searchJob?.cancel()
		if (query.isBlank()) {
			_state.update { it.copy(searchResults = emptyList(), searching = false) }
			return
		}
		searchJob = viewModelScope.launch {
			delay(250)
			_state.update { it.copy(searching = true) }
			val results = runCatching { repository.search(query) }
				.onFailure { failure ->
					Diag.w("search", "query failed chars=${query.length}", failure)
				}
				.getOrDefault(emptyList())
			// A slower query for an older prefix must not overwrite the results
			// for what the user is typing now.
			if (_state.value.searchQuery == query) {
				_state.update {
					it.copy(searchResults = results, searching = false)
				}
			}
		}
	}

	fun clearSearch() {
		searchJob?.cancel()
		_state.update { it.copy(searchQuery = "", searchResults = emptyList(), searching = false) }
	}

	/**
	 * Search the archive, with its own query and debounce.
	 *
	 * The same repository search as the home field, restricted to archived
	 * rows in SQL. Keeping the typed text here rather than reusing
	 * [searchQuery] is what stops a search started on the home screen from
	 * appearing in the archive window (and the reverse).
	 */
	fun onArchiveSearchQueryChange(query: String) {
		_state.update { it.copy(archiveSearchQuery = query) }
		archiveSearchJob?.cancel()
		if (query.isBlank()) {
			_state.update {
				it.copy(archiveSearchResults = emptyList(), archiveSearching = false)
			}
			return
		}
		archiveSearchJob = viewModelScope.launch {
			delay(250)
			_state.update { it.copy(archiveSearching = true) }
			val results = runCatching { repository.search(query, archived = true) }
				.onFailure { failure ->
					Diag.w("search", "archive query failed chars=${query.length}", failure)
				}
				.getOrDefault(emptyList())
			if (_state.value.archiveSearchQuery == query) {
				_state.update {
					it.copy(archiveSearchResults = results, archiveSearching = false)
				}
			}
		}
	}

	/** Forget the archive's search when its window closes. */
	fun clearArchiveSearch() {
		archiveSearchJob?.cancel()
		_state.update {
			it.copy(
				archiveSearchQuery = "",
				archiveSearchResults = emptyList(),
				archiveSearching = false,
			)
		}
	}
}

/** The read [ConversationsViewModel.openScenePicker] needs before the wall can draw. */
private data class LoadedScenePicker(
	val workshopId: String,
	val assistants: List<AgentEntity>,
	val scan: StoryScan,
)

/** A completed story import: the copy, the story to select, and the new wall. */
private data class SceneImportOutcome(
	val imported: StoryImport.Ok,
	val story: RoleplayStory?,
	val scan: StoryScan,
)

/** How many found stories the import sheet lists at most. */
private const val SCENE_IMPORT_LIMIT = 80
