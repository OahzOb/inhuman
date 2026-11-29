package com.inhuman.ui.files

import android.content.Context
import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.inhuman.ui.common.formatBytes
import com.inhuman.R
import com.inhuman.core.ai.policy.ToolPolicy
import com.inhuman.core.common.diag.Diag
import com.inhuman.core.data.ConversationRepository
import com.inhuman.core.data.db.WorkspaceEntity
import com.inhuman.core.files.SessionWorkspace
import com.inhuman.core.files.WorkspaceCopy
import com.inhuman.core.files.WorkspaceTransfer
import com.inhuman.ui.chat.InstructionEditRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.text.DateFormat
import java.util.Date

/** One entry in the browser. */
data class FileEntryUi(
	val name: String,
	val relativePath: String,
	val isDirectory: Boolean,
	val sizeBytes: Long,
	val modifiedAt: Long,
	val mimeType: String,
	/**
	 * What the agent may do with this, from a rule on this exact path.
	 *
	 * The rule **on this path**, not the effective one: the effective policy for
	 * a nested file also accounts for its ancestors, and showing that here would
	 * make a folder's rule look like it had been copied onto everything inside
	 * it. What the row offers to change is this path's own rule.
	 */
	val rule: ToolPolicy = ToolPolicy.Free,
) {
	val readableSize: String
		get() = when {
			isDirectory -> ""
			sizeBytes < 1024 -> "$sizeBytes B"
			// The shared formatter says KiB/MiB. This getter used to divide by
			// 1024 and still call the result "KB", which was the one size label
			// that disagreed with the rest of the app.
			else -> formatBytes(sizeBytes)
		}

	val readableDate: String
		get() = fileDateFormat.format(Date(modifiedAt))
}

// One formatter for every row. `DateFormat.getDateTimeInstance` builds a new
// instance on each call, and the getter ran for every visible row on every
// recomposition. The home list already hoists its formatter for this reason.
private val fileDateFormat: DateFormat =
	DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)

data class FilesUiState(
	/** Path being shown, relative to the workspace root. Empty is the root. */
	val currentPath: String = "",
	/** The durable workspace id, used to build a writable document URI. */
	val workspaceId: String? = null,
	val entries: List<FileEntryUi> = emptyList(),
	/** True when the folder held more rows than the list cap allows. */
	val truncated: Boolean = false,
	val loading: Boolean = true,
	/** Bytes used and the ceiling, for the header. */
	val usedBytes: Long = 0,
	val totalBytes: Long = 0,
	val fileCount: Int = 0,
	val maxFiles: Int = 0,
	val error: String? = null,
	/** Non-null while a preview is open. */
	val preview: FilePreview? = null,
	/** Non-null while the in-app text editor is open. */
	val editor: FileEditor? = null,
	val editorBusy: Boolean = false,
	/**
	 * Absolute app-private directory, shown to the user and never sent to the
	 * model. A workspace opened without a conversation has no rules to edit.
	 */
	val absolutePath: String = "",
	val rulesEnabled: Boolean = false,
)

data class FilePreview(
	val name: String,
	val relativePath: String,
	val text: String,
	val mimeType: String = "text/plain",
	val editable: Boolean = false,
	val truncated: Boolean = false,
)

/**
 * An open in-app text edit.
 *
 * [originalText] is kept only so the dialog can ask before discarding a dirty
 * buffer; the workspace file remains the source of truth until Save.
 */
data class FileEditor(
	val name: String,
	val relativePath: String,
	val originalText: String,
	val text: String,
) {
	val dirty: Boolean get() = text != originalText
}

/** Where a download landed inside the workspace. */
data class DownloadSave(val relativePath: String, val bytes: Long)

/** One source in the cross-workspace import picker. */
data class WorkspaceChoice(
	val id: String,
	val name: String,
	val isPermanent: Boolean,
)

/** One row in the source workspace's browser. */
data class ImportFileChoice(
	val name: String,
	val relativePath: String,
	val isDirectory: Boolean,
	val sizeBytes: Long,
)

/**
 * The workspace, as a browser.
 *
 * ## Why this exists next to a DocumentsProvider
 *
 * The provider makes the files reachable from the system Files app, which is
 * what a user wants when they are *elsewhere*. It does not help inside the app,
 * where the context is a conversation and the question is "what did it make?".
 * Having both is not duplication: they are the same files seen from the two
 * places a user looks.
 *
 * ## Attachment
 *
 * Attaching means quoting the file into the message rather than uploading it to
 * the provider, and that is a deliberate limit for now. Sending bytes to the
 * model needs per-provider multimodal formats -- base64 image blocks for one,
 * inline parts for another, upload-then-reference for a third -- and doing it
 * badly would silently send nothing. Quoting always works, is visible in the
 * transcript, and costs only tokens.
 */
class FilesViewModel(
	private val context: Context,
	private val repository: ConversationRepository,
	private val conversationId: String? = null,
	private val requestedWorkspaceId: String? = null,
) : ViewModel() {

	init {
		require(conversationId != null || requestedWorkspaceId != null) {
			"FilesViewModel needs a conversation or a workspace."
		}
	}

	/** Resolved once, because a workspace id is the durable part of this screen. */
	private var workspaceId: String? = requestedWorkspaceId

	private val _state = MutableStateFlow(FilesUiState())
	val state: StateFlow<FilesUiState> = _state.asStateFlow()

	/**
	 * The last listing of each visited path, so a revisit or a resume shows the
	 * rows it had while the disk is walked again. Refreshing used to blank the
	 * whole screen first, which on a large workspace read as "my files are
	 * gone" for the length of the walk.
	 */
	private val entryCache = mutableMapOf<String, List<FileEntryUi>>()

	// No refresh in `init`.
	//
	// FilesScreen refreshes on every resume instead. Doing both walked the
	// workspace twice on first open; doing only `init` meant that reopening the
	// screen showed the list as it was when the view model was first built. The
	// symptom was exactly the reported one: the assistant wrote a file, the
	// transcript said so, and Files was still empty because the activity-scoped
	// view model had cached the pre-write state.

	/**
	 * The workspace for this conversation, or null if the row is gone.
	 *
	 * `suspend` and off the main thread. It used to be a plain function wrapping
	 * `runBlocking` around a database read, and every caller -- refresh, open,
	 * delete, import -- reached it from `viewModelScope`, whose dispatcher is
	 * `Dispatchers.Main.immediate`. So each of those parked the thread that draws
	 * the UI while Room answered.
	 */
	private suspend fun workspace(): SessionWorkspace? {
		// The conversation row is re-read on every refresh. This view model is
		// activity-scoped and keyed by conversation, so it outlives a workspace
		// switch made from the chat; a cached id would keep listing the folder the
		// conversation has left. The cached id is only the fallback for the
		// workspace-files screen, which has no conversation behind it.
		val id = conversationId?.let { id ->
			withContext(Dispatchers.IO) { repository.conversation(id)?.entity?.workspaceId }
		} ?: workspaceId ?: return null
		// The conversation moved while this screen's view model was alive. The
		// current folder and every cached listing belong to the workspace being
		// left: open at the new root instead of at a path that may not exist
		// there (or, worse, listing the old folder's rows under the new header
		// while the new tree is walked). This is the Files half of the same rule
		// that clears the pinned `AGENTS.md` block for an untouched switch.
		if (conversationId != null && workspaceId != null && id != workspaceId) {
			entryCache.clear()
			_state.value = _state.value.copy(
				currentPath = "",
				entries = emptyList(),
				// Built from the old id until refresh() sets it again; a stale
				// document URI would point a "play/open" action at the folder
				// the conversation has left.
				workspaceId = null,
			)
		}
		workspaceId = id
		return repository.workspace(id)
	}

	/**
	 * Set the agent's rule for one path.
	 *
	 * Written through and then re-read, like the settings screen does and for the
	 * same reason: what the row shows has to be what a tool call would resolve,
	 * and a locally-patched list would be a second source of truth.
	 */
	fun setPathRule(relativePath: String, policy: ToolPolicy) {
		val conversation = conversationId ?: return
		viewModelScope.launch {
			withContext(Dispatchers.IO) {
				runCatching { repository.policies().setPathRule(conversation, relativePath, policy) }
					.onFailure {
						Diag.w(
							"policy",
							"path rule write failed path=$relativePath policy=$policy",
							it,
						)
					}
			}
			refresh()
		}
	}

	fun refresh() {
		viewModelScope.launch {
			// Resolve first: resolving may discover that the conversation has
			// been moved to another workspace, which resets the path and the
			// cached listings to the new root. Reading the path before that
			// would walk the old folder and then discard the result because the
			// path no longer matches.
			val ws = workspace()
			val id = workspaceId
			// A path seen before shows its last listing while the disk is
			// walked again; only a first visit loads into the spinner. The
			// unconditional `loading = true` here is what made every revisit
			// and every resume flash an empty screen first.
			val path = _state.value.currentPath
			entryCache[path]?.let { cached ->
				_state.value = _state.value.copy(entries = cached, loading = false, error = null)
			} ?: run {
				_state.value = _state.value.copy(loading = true, error = null)
			}
			if (ws == null || id == null) {
				Diag.w("files", "refresh: workspace not found")
				_state.value = _state.value.copy(
			loading = false,
			error = context.getString(R.string.files_error_workspace_missing),
		)
				return@launch
			}
			// One block, one walk. `usedBytes()` and `fileCount()` each call
			// `usage()`, which traverses the whole tree, so asking for them
			// separately walked the workspace twice per refresh -- the cost A6
			// exists to remove, reintroduced here.
			val result = withContext(Dispatchers.IO) {
				val dir = when (val r = ws.resolve(path)) {
					is SessionWorkspace.Resolution.Ok -> r.file
					is SessionWorkspace.Resolution.Rejected -> null
				}
				// The rules for this conversation, read once. A per-entry query
				// would be one round trip per row. A workspace opened without a
				// conversation has no conversation-scoped rules to show.
				val rules = conversationId?.let { conversation ->
					runCatching {
						repository.policies().forConversation(conversation, agentId = null).paths
					}.getOrElse {
						Diag.w("policy", "path rules read failed; showing no rules", it)
						emptyMap()
					}
				}.orEmpty()

				// Counted before the cap, because a folder with more entries
				// than the limit has to say so: the agent's `list_files`
				// already discloses its truncation, and a browser that
				// quietly stops at 500 makes a partial listing look complete
				// (the same rule A25 applies to untrusted archives).
				val limit = ws.limits.maxListEntries
				val listed = if (dir == null || !dir.isDirectory) {
					Diag.w(
						"files",
						"list failed path=${path.ifBlank { "/" }} dir=${dir != null}",
					)
					null
				} else {
					dir.listFiles().orEmpty()
						.sortedWith(compareByDescending<File> { it.isDirectory }.thenBy { it.name.lowercase() })
				}
				val truncated = (listed?.size ?: 0) > limit
				val entries = listed?.take(limit)?.map { f ->
							val relative = ws.relativize(f)
							FileEntryUi(
								name = f.name,
								relativePath = relative,
								isDirectory = f.isDirectory,
								sizeBytes = if (f.isDirectory) 0 else f.length(),
								modifiedAt = f.lastModified(),
								mimeType = mimeTypeOf(f),
								rule = rules[relative] ?: ToolPolicy.Free,
							)
						}
				(entries to ws.usage()) to truncated
			}
			val (entriesWithUsage, truncated) = result
			val (entries, usage) = entriesWithUsage
			// The user may have navigated while the walk ran; applying this
			// result now would show one folder's rows under another folder's
			// header, so the later refresh owns the state.
			if (_state.value.currentPath != path) return@launch
			entryCache[path] = entries.orEmpty()
			_state.value = _state.value.copy(
				loading = false,
				workspaceId = id,
				entries = entries.orEmpty(),
				truncated = truncated,
				error = if (entries == null) context.getString(R.string.files_error_cannot_list) else null,
				usedBytes = usage.bytes,
				totalBytes = ws.limits.maxTotalBytes,
				fileCount = usage.files,
				maxFiles = ws.limits.maxFileCount,
				absolutePath = repository.workspacePath(id),
				rulesEnabled = conversationId != null,
			)
			Diag.d(
				"files",
				"refresh path=${path.ifBlank { "/" }} entries=${entries?.size ?: -1} " +
					"files=${usage.files} bytes=${usage.bytes}",
			)
		}
	}

	fun open(path: String, isDirectory: Boolean) {
		if (isDirectory) {
			_state.value = _state.value.copy(currentPath = path, preview = null)
			refresh()
		} else {
			viewModelScope.launch {
				val ws = workspace() ?: return@launch
				val entry = _state.value.entries.firstOrNull { it.relativePath == path }
				val mime = entry?.mimeType ?: "text/plain"
				// An audio file is not text: reading up to a megabyte of AAC into
				// a String produces nothing worth showing and costs a read for
				// nothing. Its preview is a player, so the text read is skipped.
				val audio = isAudioFile(path, mime)
				val text = if (audio) {
					""
				} else {
					withContext(Dispatchers.IO) {
						val f = (ws.resolve(path) as? SessionWorkspace.Resolution.Ok)?.file
							?: return@withContext null
						if (f.length() > ws.limits.maxReadBytes) return@withContext null
						runCatching { f.readText() }
							.onFailure { Diag.w("files", "preview read failed path=$path", it) }
							.getOrNull()
					}
				}
				val editable = !audio &&
					text != null &&
					!text.contains('\u0000') &&
					(mime.startsWith("text/") || isTextExtension(path))
				_state.value = _state.value.copy(
					preview = FilePreview(
						name = path.substringAfterLast('/'),
						relativePath = path,
						// Not text, or too big, is reported rather than opened as
						// mojibake, which looks like a corrupt file. Audio is
						// neither: the player below the title is the preview.
						text = text ?: context.getString(R.string.files_preview_binary),
						mimeType = mime,
						editable = editable,
					),
				)
			}
		}
	}

	/**
	 * Open the text editor on a proposed file, whether or not it exists yet.
	 *
	 * The workshop's proposal targets a root `AGENTS.md` that may
	 * not exist, so it cannot go through [openForEdit], which refuses a missing
	 * file. Save still goes through [saveEditor] and therefore the ordinary
	 * `WorkspaceTransfer`: the per-file ceiling, total quota and atomic replace
	 * are the same ones every other write uses. `originalText` is the current
	 * file's text when there is one (so the discard warning still works) and ""
	 * for a new file.
	 */
	fun openProposedEditor(request: InstructionEditRequest) {
		if (_state.value.editorBusy) return
		// This view model is scoped to one workspace. A request for another one
		// is a navigation bug, and writing it here would put the text in the
		// wrong workspace.
		val target = workspaceId
		if (target != null && target != request.workspaceId) return
		workspaceId = request.workspaceId
		viewModelScope.launch {
			val ws = workspace()
			if (ws == null) {
				_state.value = _state.value.copy(
					error = context.getString(R.string.files_error_workspace_missing),
				)
				return@launch
			}
			val existing = withContext(Dispatchers.IO) {
				runCatching {
					val file = (ws.resolve(request.path) as? SessionWorkspace.Resolution.Ok)?.file
					when {
						file == null || !file.isFile -> ""
						file.length() > ws.limits.maxReadBytes -> ""
						else -> file.readText()
					}
				}.getOrElse { failure ->
					Diag.w("files", "proposed editor read failed path=${request.path}", failure)
					""
				}
			}
			_state.value = _state.value.copy(
				preview = null,
				editor = FileEditor(
					name = request.path.substringAfterLast('/'),
					relativePath = request.path,
					originalText = existing,
					text = request.text,
				),
				error = null,
			)
		}
	}

	/** Open the text of one workspace file in the in-app editor. */
	fun openForEdit(path: String) {
		if (_state.value.editorBusy) return
		viewModelScope.launch {
			val ws = workspace() ?: return@launch
			val file = (ws.resolve(path) as? SessionWorkspace.Resolution.Ok)?.file
			if (file == null || file.isDirectory) {
				_state.value = _state.value.copy(
				error = context.getString(R.string.files_error_not_editable),
			)
				return@launch
			}
			if (file.length() > ws.limits.maxReadBytes) {
				_state.value = _state.value.copy(
					error = context.getString(R.string.files_error_too_large),
				)
				return@launch
			}
			val text = withContext(Dispatchers.IO) {
				runCatching { file.readText() }
					.onFailure { Diag.w("files", "editor read failed path=$path", it) }
					.getOrNull()
			}
			if (text == null || text.contains('\u0000')) {
				_state.value = _state.value.copy(
					error = context.getString(R.string.files_error_binary),
				)
				return@launch
			}
			_state.value = _state.value.copy(
				preview = null,
				editor = FileEditor(
					name = path.substringAfterLast('/'),
					relativePath = path,
					originalText = text,
					text = text,
				),
				error = null,
			)
		}
	}

	fun updateEditor(text: String) {
		val editor = _state.value.editor ?: return
		_state.value = _state.value.copy(editor = editor.copy(text = text))
	}

	/**
	 * Save the editor through the same atomic transfer used by imports.
	 *
	 * Writing the file directly would bypass the total/free-space checks and
	 * leave a half-written file if the process died. The maximum writable size is
	 * the workspace's per-file limit; a larger file is refused before Save.
	 */
	fun saveEditor() {
		val editor = _state.value.editor ?: return
		if (_state.value.editorBusy) return
		_state.value = _state.value.copy(editorBusy = true, error = null)
		viewModelScope.launch {
			val ws = workspace()
			if (ws == null) {
				_state.value = _state.value.copy(
			editorBusy = false,
			error = context.getString(R.string.files_error_workspace_missing),
		)
				return@launch
			}
			val bytes = editor.text.toByteArray(Charsets.UTF_8)
			val outcome = withContext(Dispatchers.IO) {
				WorkspaceTransfer(ws).import(
					destinationPath = editor.relativePath,
					maxBytes = ws.limits.maxWriteBytes,
				) { ByteArrayInputStream(bytes) }
			}
			when (outcome) {
				is WorkspaceTransfer.Outcome.Ok -> {
					Diag.i("files", "editor saved path=${editor.relativePath} bytes=${outcome.bytes}")
					_state.value = _state.value.copy(editor = null, editorBusy = false, error = null)
					refresh()
				}

				is WorkspaceTransfer.Outcome.Failed -> {
					Diag.w("files", "editor save failed path=${editor.relativePath} reason=${outcome.reason}")
					_state.value = _state.value.copy(editorBusy = false, error = outcome.reason)
				}
			}
		}
	}

	fun closeEditor() {
		if (_state.value.editorBusy) return
		_state.value = _state.value.copy(editor = null, error = null)
	}

	private fun isTextExtension(path: String): Boolean {
		val ext = path.substringAfterLast('.', "").lowercase()
		return ext in setOf(
			"txt", "md", "markdown", "json", "jsonl", "kt", "kts", "java", "xml",
			"yaml", "yml", "toml", "csv", "tsv", "log", "sh", "js", "ts", "py",
			"html", "css", "sql", "ini", "properties", "gradle", "gitignore",
		)
	}

	fun closePreview() = _state.update { it.copy(preview = null) }

	fun navigateUp() {
		val current = _state.value.currentPath
		val parent = if (current.contains('/')) current.substringBeforeLast('/') else ""
		_state.value = _state.value.copy(currentPath = parent, preview = null)
		refresh()
	}

	/** Remove a file, from the app rather than through the model. */
	fun delete(entry: FileEntryUi) {
		Diag.i(
			"files",
			"delete path=${entry.relativePath} dir=${entry.isDirectory}",
		)
		viewModelScope.launch {
			val ws = workspace() ?: return@launch
			val failed = withContext(Dispatchers.IO) {
				val file = (ws.resolve(entry.relativePath) as? SessionWorkspace.Resolution.Ok)?.file
				if (file == null) {
					Diag.w("files", "delete refused by sandbox path=${entry.relativePath}")
					true
				} else {
					val ok = file.deleteRecursively()
					Diag.i("files", "delete done path=${entry.relativePath} ok=$ok")
					!ok
				}
			}
			// A delete that failed used to leave the row exactly where it was
			// with nothing on screen saying why; the next refresh then read as
			// "the delete was refused" rather than "it did not work".
			if (failed) {
				_state.value = _state.value.copy(
					error = context.getString(R.string.files_delete_failed, entry.name),
				)
			}
			refresh()
		}
	}

	/**
	 * Copy an incoming stream into the workspace.
	 *
	 * The caller supplies the opener because only it knows which URI contract
	 * produced it; this class stays free of Android storage APIs.
	 */
	fun importFile(displayName: String, open: () -> java.io.InputStream) {
		viewModelScope.launch {
			val ws = workspace() ?: return@launch
			val transfer = WorkspaceTransfer(ws)
			val name = transfer.uniqueName(displayName)
			val target = if (_state.value.currentPath.isEmpty()) {
				name
			} else {
				"${_state.value.currentPath}/$name"
			}
			val outcome = withContext(Dispatchers.IO) {
				transfer.import(target, maxBytes = ws.limits.maxImportBytes) { open() }
			}
			when (outcome) {
				is WorkspaceTransfer.Outcome.Failed -> {
					Diag.w("files", "import failed target=$target reason=${outcome.reason}")
					_state.value = _state.value.copy(error = outcome.reason)
				}

				is WorkspaceTransfer.Outcome.Ok -> {
					Diag.i(
						"files",
						"imported path=${outcome.relativePath} bytes=${outcome.bytes}",
					)
					_state.value = _state.value.copy(error = null)
				}
			}
			refresh()
		}
	}

	/**
	 * Every workspace except this one, for the cross-workspace import picker.
	 *
	 * Permanent workspaces sort first because they are the common case -- a
	 * shared materials folder -- but temporary ones are listed too: rescuing a
	 * file from a conversation before deleting it is exactly the moment this
	 * picker is useful. The list is a snapshot; the dialogue is short-lived.
	 */
	suspend fun otherWorkspaces(): List<WorkspaceChoice> = withContext(Dispatchers.IO) {
		workspace()
		val current = workspaceId
		repository.workspaces()
			.filter { it.id != current }
			.sortedWith(
				compareByDescending<WorkspaceEntity> { it.isPermanent }
					.thenBy { it.name.lowercase() },
			)
			.map { WorkspaceChoice(id = it.id, name = it.name, isPermanent = it.isPermanent) }
	}

	/**
	 * Browse a source workspace.
	 *
	 * The path is re-resolved through the source's [SessionWorkspace], so this
	 * screen cannot be talked into reading outside it by a crafted path. A
	 * symlink is filtered out of the listing: the source-side fence would refuse
	 * it on import anyway, and a row that always fails is worse than no row.
	 */
	suspend fun sourceFiles(
		sourceWorkspaceId: String,
		path: String,
	): Result<List<ImportFileChoice>> = withContext(Dispatchers.IO) {
		runCatching {
			val ws = repository.workspace(sourceWorkspaceId)
			val dir = when (val resolution = ws.resolve(path)) {
				is SessionWorkspace.Resolution.Ok -> resolution.file
				is SessionWorkspace.Resolution.Rejected -> error(resolution.reason)
			}
			if (!dir.isDirectory) error("not a directory: $path")
			dir.listFiles().orEmpty()
				.filterNot { Files.isSymbolicLink(it.toPath()) }
				.sortedWith(
					compareByDescending<File> { it.isDirectory }
						.thenBy { it.name.lowercase() },
				)
				.take(ws.limits.maxListEntries)
				.map { file ->
					ImportFileChoice(
						name = file.name,
						relativePath = ws.relativize(file),
						isDirectory = file.isDirectory,
						sizeBytes = if (file.isDirectory) 0 else file.length(),
					)
				}
		}
	}

	/**
	 * Copy one file from another workspace into the directory on screen.
	 *
	 * The copy is a snapshot: source unchanged, target independent, collision
	 * numbered the same way a system import is. The per-file size, total and
	 * free-space rules come from [WorkspaceCopy] -> [WorkspaceTransfer], not
	 * from a second implementation here.
	 */
	fun importFromWorkspace(sourceWorkspaceId: String, sourceRelativePath: String) {
		viewModelScope.launch {
			val source = withContext(Dispatchers.IO) { repository.workspace(sourceWorkspaceId) }
			val target = workspace()
			if (target == null) {
				_state.update {
					it.copy(error = context.getString(R.string.files_error_workspace_missing))
				}
				return@launch
			}
			val outcome = withContext(Dispatchers.IO) {
				WorkspaceCopy.file(
					source = source,
					sourceRelativePath = sourceRelativePath,
					target = target,
					targetDirectory = _state.value.currentPath,
				)
			}
			when (outcome) {
				is WorkspaceTransfer.Outcome.Failed -> {
					Diag.w(
						"files",
						"workspace import failed source=${sourceRelativePath} reason=${outcome.reason}",
					)
					_state.update { it.copy(error = outcome.reason) }
				}

				is WorkspaceTransfer.Outcome.Ok -> {
					Diag.i(
						"files",
						"workspace import path=${outcome.relativePath} bytes=${outcome.bytes}",
					)
					_state.update { it.copy(error = null) }
				}
			}
			refresh()
		}
	}

	/**
	 * Save a user-initiated download into this workspace.
	 *
	 * The workspace's own quota still applies: "no download limit" means no
	 * arbitrary cap on top of the storage the user actually has, not permission
	 * to walk past the sandbox's 256 MiB ceiling. The per-file `maxWriteBytes`
	 * limit is deliberately not used here -- a downloaded PDF or zip is not a
	 * tool write -- so the ceiling is the space left in the workspace.
	 *
	 * @return the workspace-relative path and size, or a message to show.
	 */
	suspend fun saveDownload(
		fileName: String,
		contentLength: Long?,
		open: () -> InputStream,
		onProgress: (Long) -> Unit,
	): Result<DownloadSave> = withContext(Dispatchers.IO) {
		val ws = workspace()
			?: return@withContext Result.failure(
				IOException(context.getString(R.string.files_download_workspace_missing)),
			)
		val transfer = WorkspaceTransfer(ws)
		val free = (ws.limits.maxTotalBytes - ws.usage().bytes).coerceAtLeast(0)
		if (free <= 0) {
			return@withContext Result.failure(
				IOException(context.getString(R.string.files_download_workspace_full)),
			)
		}
		if (contentLength != null && contentLength > free) {
			return@withContext Result.failure(
				IOException(
					context.getString(
						R.string.files_download_not_enough_space,
						formatBytes(contentLength),
						formatBytes(free),
					),
				),
			)
		}
		val target = "downloads/" + transfer.uniqueName(fileName)
		val counted = CountingInputStream(open(), onProgress)
		when (val outcome = transfer.import(target, maxBytes = free) { counted }) {
			is WorkspaceTransfer.Outcome.Ok -> {
				Diag.i("download", "saved path=${outcome.relativePath} bytes=${outcome.bytes}")
				refresh()
				Result.success(DownloadSave(outcome.relativePath, outcome.bytes))
			}

			is WorkspaceTransfer.Outcome.Failed ->
				Result.failure(IOException(outcome.reason))
		}
	}

	/**
	 * Write a workspace file out through a destination the caller opens.
	 *
	 * @return null on success, or a message to show.
	 */
	suspend fun exportFile(relativePath: String, open: () -> java.io.OutputStream): String? {
		val ws = workspace() ?: return context.getString(R.string.files_error_workspace_missing)
		val outcome = withContext(Dispatchers.IO) {
			WorkspaceTransfer(ws).export(relativePath) { open() }
		}
		return when (outcome) {
			is WorkspaceTransfer.Outcome.Failed -> {
				Diag.w("files", "export failed path=$relativePath reason=${outcome.reason}")
				outcome.reason
			}

			is WorkspaceTransfer.Outcome.Ok -> {
				Diag.i("files", "exported path=${outcome.relativePath} bytes=${outcome.bytes}")
				null
			}
		}
	}

	fun suggestedName(relativePath: String): String =
		relativePath.substringAfterLast('/').ifBlank {
			context.getString(R.string.files_suggested_name_fallback)
		}

	private fun mimeTypeOf(file: File): String {
		if (file.isDirectory) return "vnd.android.document/directory"
		val ext = file.extension.lowercase()
		return android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
			?: "application/octet-stream"
	}
}
