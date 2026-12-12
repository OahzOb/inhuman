package com.inhuman.core.data

import androidx.room.immediateTransaction
import androidx.room.useWriterConnection
import com.inhuman.core.common.diag.Diag
import com.inhuman.core.data.db.ConversationEntity
import com.inhuman.core.data.db.ConversationStore
import com.inhuman.core.data.db.HostsColumn
import com.inhuman.core.data.db.InhumanDatabase
import com.inhuman.core.data.db.ScheduledTaskDao
import com.inhuman.core.data.db.MaintenanceRunEntity
import com.inhuman.core.data.db.MessageEntity
import com.inhuman.core.data.db.MessageTurnRow
import com.inhuman.core.data.db.SessionMode
import com.inhuman.core.data.db.SharedConversation
import com.inhuman.core.data.db.SharedConversationsColumn
import com.inhuman.core.data.db.ToolsColumn
import com.inhuman.core.data.db.TrialBudget
import com.inhuman.core.data.db.UnreadState
import com.inhuman.core.data.db.UsageRow
import com.inhuman.core.data.db.WorkspaceEntity
import com.inhuman.core.data.db.WorkspaceKinds
import com.inhuman.core.data.db.trialBudgetOf
import com.inhuman.core.files.SessionWorkspace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * A conversation joined with the messages currently visible in it.
 *
 * The active branch rather than every row: a conversation with three
 * regenerated replies has one transcript, and the caller should not have to
 * know about the branches that are not shown.
 */
data class Conversation(
	val entity: ConversationEntity,
	val messages: List<MessageEntity>,
)

/**
 * Where one message sits among its alternatives.
 *
 * @param index zero-based position of the reply currently shown.
 * @param total how many replies exist at this point.
 * @param previousId the reply one step back, or null at the start. Null is what
 *   disables the arrow rather than wrapping to the end: a switcher that cycles
 *   makes it impossible to tell whether the list has been around once.
 */
data class Branches(
	val index: Int,
	val total: Int,
	val previousId: String?,
	val nextId: String?,
) {
	/** "2 of 3", for a control that has room for one line. */
	val label: String get() = "${index + 1} of $total"
}

/**
 * One global-search result.
 *
 * [messageId] is null for a conversation-title match; the UI opens that
 * conversation at the bottom rather than trying to focus a message that does
 * not exist. A message hit carries enough context to render a snippet without a
 * second query.
 */
data class ConversationSearchHit(
	val conversationId: String,
	val conversationTitle: String,
	val messageId: String?,
	val role: String?,
	val snippet: String,
	val createdAt: Long,
)

/** What a bulk workspace delete actually removed. */
data class WorkspaceBulkDelete(
	val workspaces: Int,
	val conversations: Int,
)

/**
 * The application's view of stored conversations and workspaces.
 *
 * Owns three things that must stay consistent with each other:
 *
 *  1. the conversation rows,
 *  2. the workspace rows and the directory each one names,
 *  3. the ordering rules for a branch.
 *
 * A temporary workspace is created with its one conversation and deleted with
 * it; a permanent one is a first-class row that outlives its conversations and
 * may be shared. In both cases a conversation whose workspace row is missing
 * would fail on the first file tool, and a workspace directory with no row is
 * an orphan the sweep must remove. Only the row — not the conversation — decides
 * which of those is true.
 */
class ConversationRepository(
	private val db: InhumanDatabase,
	/**
	 * Where workspaces and rollback snapshots live.
	 *
	 * Injected rather than read from `context.filesDir` so this repository runs
	 * on a plain JVM. Android passes `DataPaths(context.filesDir)`; the
	 * directory layout is unchanged, so an existing install opens the same
	 * files.
	 */
	private val paths: DataPaths,
	/**
	 * Limits for a workspace, read **per open** so a quota the user changes applies to
	 * the next call rather than after a restart. Tests and non-Android callers get the
	 * shipped constants.
	 */
	private val limits: () -> com.inhuman.core.files.WorkspaceLimits = {
		com.inhuman.core.files.WorkspaceLimits()
	},
) {

	private val store = ConversationStore(db)

	/**
	 * Every conversation, archived ones included.
	 *
	 * The home list splits this flow into the active and archived rows; the
	 * workspace hubs use it for their conversation counts, which must include a
	 * conversation the user archived -- its workspace still exists and a bulk
	 * delete still removes it.
	 */
	fun observeAll(): Flow<List<ConversationEntity>> = db.conversations().observeAll()

	/** A one-shot list, for a host that has no flow collection at start-up. */
	suspend fun all(): List<ConversationEntity> = db.conversations().all()

	/**
	 * The conversations the home list shows, for launch and share destinations.
	 *
	 * Archived conversations are deliberately absent: a plain launch must not
	 * reopen one, and sharing a file into one would hide the result. The
	 * archived view opens them by id, which does not go through this query.
	 */
	suspend fun allActive(): List<ConversationEntity> = db.conversations().allActive()

	/**
	 * The timed-run rows.
	 *
	 * Exposed as the DAO rather than one wrapper per operation: the scheduling
	 * itself lives in the app module (WorkManager), and a second layer of
	 * pass-through methods would only be a place for the two to disagree about
	 * what "record a run" means.
	 */
	fun scheduledTasks(): ScheduledTaskDao = db.scheduledTasks()

	/** Background jobs: one row per render the user left running. */
	fun backgroundJobs(): com.inhuman.core.data.db.BackgroundJobDao = db.backgroundJobs()

	/**
	 * How many messages a conversation holds.
	 *
	 * Used by the launch path to tell a conversation that was written in from one
	 * that only exists as a row -- a scene's greeting counts as a message, so a
	 * scene is never mistaken for blank.
	 */
	suspend fun messageCount(conversationId: String): Int =
		db.messages().countFor(conversationId)

	/**
	 * The token and tool rows the Usage overview counts.
	 *
	 * Read-only, and deliberately derived rather than a lifetime ledger. The
	 * overview answers "what is recorded on this device now"; a deleted or
	 * rewound turn, and a compaction summary, have no message row and therefore
	 * no entry. Calling it a bill would be a promise the data cannot keep.
	 */
	suspend fun usageRows(): List<UsageRow> = db.messages().usageRows()

	/**
	 * Search conversation titles and the user/assistant text inside them.
	 *
	 * Backed by `LIKE` rather than FTS on purpose: this is an app-private
	 * dataset of at most a few thousand messages, and an FTS table would add a
	 * schema version and a second copy of every message without changing the
	 * result a person sees. The query escapes `%`/`_` so punctuation is literal.
	 *
	 * [archived] selects the list being searched: the home search looks at
	 * active conversations, the archived view at archived ones. The filter is
	 * in SQL, before each query's `LIMIT`, so one list cannot consume the whole
	 * result allowance and make the other look empty.
	 */
	suspend fun search(
		rawQuery: String,
		limit: Int = 60,
		archived: Boolean = false,
	): List<ConversationSearchHit> =
		withContext(Dispatchers.IO) {
			val query = rawQuery.trim()
			if (query.isEmpty()) return@withContext emptyList()
			val pattern = likePattern(query)
			val messageHits = db.messages().search(pattern, limit, archived)
			val titleHits = db.conversations().searchTitles(pattern, limit, archived)
			// Search can match a message on an inactive branch. Opening that
			// conversation would show a different transcript and the jump would
			// silently fail, so keep only rows on the branch the app displays.
			//
			// One structural query for every matched conversation, not one full
			// transcript read per conversation: the walk needs four columns, and
			// `SELECT *` also brought back every tool result's payload.
			val activeIds = if (messageHits.isEmpty()) {
				emptyMap()
			} else {
				db.messages().branchRows(messageHits.map { it.conversationId }.distinct())
					.groupBy { it.conversationId }
					.mapValues { (_, rows) ->
						ConversationStore.activePathOfBranches(rows)
							.mapTo(mutableSetOf()) { it.id }
					}
			}
			val visibleHits = messageHits.filter { it.messageId in activeIds[it.conversationId].orEmpty() }
			val titleResults = titleHits.map { conversation ->
				ConversationSearchHit(
					conversationId = conversation.id,
					conversationTitle = conversation.title,
					messageId = null,
					role = null,
					snippet = "Conversation title",
					createdAt = conversation.updatedAt,
				)
			}
			val messageResults = visibleHits.map { hit ->
				ConversationSearchHit(
					conversationId = hit.conversationId,
					conversationTitle = hit.conversationTitle,
					messageId = hit.messageId,
					role = hit.role,
					snippet = snippet(hit.content, query),
					createdAt = hit.createdAt,
				)
			}
			// A title match is the strongest signal, so it comes first. Message
			// hits keep the newest-first order of the query.
			(titleResults + messageResults).take(limit)
		}

	private fun likePattern(query: String): String = query
		.replace("\\", "\\\\")
		.replace("%", "\\%")
		.replace("_", "\\_")

	private fun snippet(content: String, query: String): String {
		val clean = content.replace(Regex("\\s+"), " ").trim()
		val at = clean.indexOf(query, ignoreCase = true).coerceAtLeast(0)
		val from = (at - 48).coerceAtLeast(0)
		val to = (at + query.length + 96).coerceAtMost(clean.length)
		val prefix = if (from > 0) "…" else ""
		val suffix = if (to < clean.length) "…" else ""
		return prefix + clean.substring(from, to) + suffix
	}

	fun observeConversation(id: String): Flow<Conversation?> =
		db.messages().observeAll(id).map { all ->
			val entity = db.conversations().byId(id) ?: return@map null
			Conversation(entity, store.activePath(all))
		}

	suspend fun conversation(id: String): Conversation? {
		val entity = db.conversations().byId(id) ?: return null
		val all = db.messages().all(id)
		return Conversation(entity, store.activePath(all))
	}

	/**
	 * The conversation row alone.
	 *
	 * Callers that only need the title, the provider or the workspace id used
	 * [conversation], which also reads and walks the whole transcript -- a
	 * transcript of tool results included. This is the query those callers
	 * actually wanted.
	 */
	suspend fun conversationEntity(id: String): ConversationEntity? = db.conversations().byId(id)

	/**
	 * The active path's structural rows for one conversation.
	 *
	 * Feeds the post-turn rewind gate, which needs branch pointers, tool calls
	 * and the `mutated` flag -- not the text of every message.
	 */
	suspend fun turnRows(conversationId: String): List<MessageTurnRow> =
		ConversationStore.activePathOfTurnRows(db.messages().turnRows(conversationId))

	/** The derived request summary for a conversation, if one is active. */
	suspend fun contextSummary(conversationId: String): com.inhuman.core.data.db.ContextSummaryEntity? =
		db.contextSummaries().byConversation(conversationId)

	/**
	 * Replace the conversation's context projection.
	 *
	 * Only the summary row changes; no message is edited or deleted. A later
	 * [clearContextSummary] therefore restores the full-transcript request.
	 *
	 * The extra fields are optional so the classic manual compaction keeps
	 * working unchanged: it writes `kind = "manual"` with no coverage recorded.
	 * The continuous-session maintenance path fills them in.
	 */
	suspend fun saveContextSummary(
		conversationId: String,
		throughMessageId: String,
		summary: String,
		kind: String = "manual",
		coveredTurns: Int? = null,
		coveredMessages: Int? = null,
		summaryTokens: Int? = null,
		truncated: Boolean = false,
	) {
		val now = System.currentTimeMillis()
		db.contextSummaries().upsert(
			com.inhuman.core.data.db.ContextSummaryEntity(
				conversationId = conversationId,
				throughMessageId = throughMessageId,
				summary = summary,
				kind = kind,
				coveredTurns = coveredTurns,
				coveredMessages = coveredMessages,
				summaryTokens = summaryTokens,
				truncated = truncated,
				createdAt = now,
				updatedAt = now,
			),
		)
	}

	suspend fun clearContextSummary(conversationId: String) {
		db.contextSummaries().clear(conversationId)
	}

	/**
	 * Record one maintenance run.
	 *
	 * Append-only and separate from the projection: the row must survive a
	 * rewind because the request it paid for has already happened. It does
	 * **not** touch the conversation's `updatedAt`; a background run must not
	 * move the conversation to the top of the list.
	 */
	suspend fun recordMaintenanceRun(run: MaintenanceRunEntity) {
		db.maintenanceRuns().upsert(run)
	}

	/** The cost ledger for one conversation, newest first. */
	suspend fun maintenanceRuns(conversationId: String): List<MaintenanceRunEntity> =
		db.maintenanceRuns().byConversation(conversationId)

	/** Every recorded run, newest first, for the usage overview. */
	suspend fun allMaintenanceRuns(): List<MaintenanceRunEntity> = db.maintenanceRuns().all()

	/** The workspace for a conversation, opened and ready for tools. */
	fun workspace(conversation: ConversationEntity) = workspace(conversation.workspaceId)

	/** Open a workspace by id, for the Files screen when no conversation is open. */
	fun workspace(workspaceId: String) =
		SessionWorkspace.open(paths.workspaceDir(workspaceId), limits())

	fun observeWorkspace(workspaceId: String): Flow<WorkspaceEntity?> =
		db.workspaces().observe(workspaceId)

	/** The workspace row, for lifetime and display decisions. */
	suspend fun workspaceRecord(workspaceId: String): WorkspaceEntity? =
		db.workspaces().byId(workspaceId)

	/** The absolute app-private directory shown to the user, never to the agent. */
	fun workspacePath(workspaceId: String): String =
		paths.workspaceDir(workspaceId).absolutePath

	fun observePermanentWorkspaces(): Flow<List<WorkspaceEntity>> =
		db.workspaces().observePermanent()

	fun observeWorkspaces(): Flow<List<WorkspaceEntity>> =
		db.workspaces().observeAll()

	/**
	 * Every workspace, for a picker that asks once.
	 *
	 * The observe variant is for screens that stay open; the cross-workspace
	 * import dialogue reads on open and is gone before a change could matter.
	 */
	suspend fun workspaces(): List<WorkspaceEntity> = db.workspaces().all()

	suspend fun workspaceConversations(workspaceId: String): List<ConversationEntity> =
		db.conversations().byWorkspace(workspaceId)

	fun observeWorkspaceConversations(workspaceId: String): Flow<List<ConversationEntity>> =
		db.conversations().observeByWorkspace(workspaceId)

	suspend fun workspaceConversationCount(workspaceId: String): Int =
		db.workspaces().conversationCount(workspaceId)

	/**
	 * Create a permanent workspace. It has no conversation yet and must survive
	 * the orphan sweep, so the row is written before the directory is created.
	 *
	 * [kind] is the workspace's purpose ([WorkspaceKinds]); the app passes the
	 * workshop kind for the built-in workshop, and ordinary workspaces keep the
	 * empty default.
	 */
	suspend fun createWorkspace(
		name: String,
		kind: String = WorkspaceKinds.NONE,
	): WorkspaceEntity {
		val now = System.currentTimeMillis()
		val workspace = WorkspaceEntity(
			id = UUID.randomUUID().toString(),
			name = name.trim().ifBlank { "Untitled workspace" },
			isPermanent = true,
			ownerConversationId = null,
			kind = kind,
			createdAt = now,
			updatedAt = now,
		)
		db.workspaces().upsert(workspace)
		paths.workspaceDir(workspace.id).mkdirs()
		return workspace
	}

	/**
	 * The built-in workshop, or null before the user has opened it.
	 *
	 * At most one row carries [WorkspaceKinds.WORKSHOP]. Read from the whole
	 * table rather than adding a DAO query: the workspace list is small and the
	 * only callers read it once per entry tap or conversation load.
	 */
	suspend fun workshop(): WorkspaceEntity? = workspaceOfKind(WorkspaceKinds.WORKSHOP)

	/** The one workspace of [kind], if it exists. */
	private suspend fun workspaceOfKind(kind: String): WorkspaceEntity? =
		db.workspaces().all().firstOrNull { it.kind == kind }

	/**
	 * Open the built-in workshop, creating it on first use.
	 *
	 * The row and the directory are app-owned; the user never configures a
	 * workspace *into* the workshop, so this is the only writer of the kind. It
	 * is also the only built-in workspace: v29 merged the role-play and
	 * configuration rows into this one (see `MIGRATION_28_29` in
	 * `InhumanDatabase`). Serialised because the entry can be tapped twice
	 * before the first creation finishes, and two workshops would split the
	 * materials.
	 */
	suspend fun ensureWorkshop(name: String): WorkspaceEntity = builtInMutex.withLock {
		workshop() ?: createWorkspace(name, WorkspaceKinds.WORKSHOP)
	}

	private val builtInMutex = Mutex()

	/**
	 * Turn a conversation's temporary workspace into a permanent one.
	 *
	 * Only a row changes. The directory name is the workspace id and stays where
	 * it is, so a promoted workspace is immediately the same thing as one
	 * created from the Workspaces screen. The action is idempotent.
	 */
	suspend fun promoteWorkspace(conversation: ConversationEntity, name: String): WorkspaceEntity? {
		val workspace = db.workspaces().byId(conversation.workspaceId) ?: return null
		if (workspace.isPermanent) return workspace
		val now = System.currentTimeMillis()
		paths.workspaceDir(workspace.id).mkdirs()
		db.workspaces().promote(
			id = workspace.id,
			name = name.trim().ifBlank { conversation.title.ifBlank { "Workspace" } },
			now = now,
		)
		return db.workspaces().byId(workspace.id)
	}

	/**
	 * Rename a permanent workspace.
	 *
	 * The built-in workshop is app-owned and its name is not user data: its entry
	 * is a fixed feature surface, so a rename would make the entry and the stored
	 * row disagree. Ordinary workspaces keep the old behaviour (display name
	 * only; the directory name is the id and never moves).
	 */
	suspend fun renameWorkspace(workspace: WorkspaceEntity, name: String) {
		if (workspace.kind != WorkspaceKinds.NONE) return
		val clean = name.trim()
		if (clean.isBlank()) return
		db.workspaces().rename(workspace.id, clean, System.currentTimeMillis())
	}

	/**
	 * Delete an empty permanent workspace.
	 *
	 * Refuses while any conversation still uses it, and refuses the built-in
	 * workshop entirely: deleting the workshop would take the scenes and
	 * materials that live there with it, and the entry would silently recreate an
	 * empty one. The alternative -- a cascade -- would turn one tap into the
	 * deletion of every transcript in the workspace along with files the user may
	 * have spent hours producing; that is a separate, explicit action if it is
	 * ever added.
	 */
	suspend fun deleteWorkspace(workspace: WorkspaceEntity): Boolean =
		withContext(Dispatchers.IO) {
			if (!workspace.isPermanent) return@withContext false
			if (workspace.kind != WorkspaceKinds.NONE) return@withContext false
			if (db.workspaces().conversationCount(workspace.id) > 0) return@withContext false
			paths.workspaceDir(workspace.id).deleteRecursively()
			db.workspaces().delete(workspace.id)
			true
		}

	/**
	 * The approval rules.
	 *
	 * Reached through this repository rather than constructed by the view model
	 * so that both use the one `InhumanDatabase` the host passed in, rather than
	 * opening a second instance against the same file.
	 */
	fun policies(): PolicyRepository = policyRepository

	private val policyRepository by lazy { PolicyRepository(db) }

	/**
	 * The approval audit.
	 *
	 * Reached through this repository for the same reason as [policies]: both
	 * share the one `InhumanDatabase` the host opened.
	 */
	fun approvals(): ApprovalAuditRepository = approvalRepository

	private val approvalRepository by lazy { ApprovalAuditRepository(db) }

	/**
	 * The saved system prompts.
	 *
	 * Reached through this repository for the same reason as the others: one
	 * Room instance per process. The library is global -- a prompt is not tied
	 * to a conversation -- but the host still opens one database.
	 */
	fun savedPrompts(): SavedPromptRepository = savedPromptRepository

	private val savedPromptRepository by lazy { SavedPromptRepository(db) }

	suspend fun rename(id: String, title: String) {
		val now = System.currentTimeMillis()
		db.conversations().rename(id, title, now)
		// A temporary workspace is displayed under its conversation's title (the
		// documents provider uses that name), so keep the two in step. A
		// permanent workspace has its own name and must not follow the title.
		val conversation = db.conversations().byId(id) ?: return
		val workspace = db.workspaces().byId(conversation.workspaceId) ?: return
		if (!workspace.isPermanent) {
			db.workspaces().rename(workspace.id, title, now)
		}
	}

	suspend fun setPinned(id: String, pinned: Boolean) = db.conversations().setPinned(id, pinned)

	/**
	 * Move a conversation out of the home list.
	 *
	 * The inverse of [delete], and deliberately not a step towards it: no row,
	 * message, file or snapshot is touched. Pinning is cleared and `updatedAt`
	 * is left alone, so [unarchive] returns the row to its old place rather
	 * than to the top of the list. There is no filesystem work and therefore no
	 * ordering to get wrong.
	 */
	suspend fun archive(id: String) {
		db.conversations().archive(id, System.currentTimeMillis())
	}

	/** Put an archived conversation back in the home list, at its old position. */
	suspend fun unarchive(id: String) {
		db.conversations().unarchive(id)
	}

	/**
	 * Archive several conversations in one statement.
	 *
	 * @return how many rows were archived. A row deleted between the selection
	 *   and the update is simply absent, which is why the caller compares the
	 *   count with the list it saw.
	 */
	suspend fun archiveConversations(conversations: List<ConversationEntity>): Int {
		val ids = conversations.map { it.id }.distinct()
		if (ids.isEmpty()) return 0
		return db.conversations().archiveAll(ids, System.currentTimeMillis())
	}

	/**
	 * Mark the last finished turn as unseen, for the home list's badge.
	 *
	 * Called at the turn's end, from the view model that actually knows whether
	 * the user was looking at the conversation. It is display state: no
	 * `updatedAt` bump, no message, no effect on the next request. A failure is
	 * still unseen -- the user has not looked at the error either -- so it is
	 * stored as its own value rather than folded into [UnreadState.READY].
	 */
	suspend fun markReplyUnread(conversationId: String, failed: Boolean) {
		val state = if (failed) UnreadState.FAILED else UnreadState.READY
		if (db.conversations().unreadState(conversationId) == state) return
		db.conversations().setUnreadState(conversationId, state)
	}

	/**
	 * Clear the unseen marker because the conversation is now on screen.
	 *
	 * Reads first so the ordinary "opened a conversation with nothing unseen"
	 * path does not write: Room invalidates the home list's query on any UPDATE
	 * against `conversations`, and a no-op write would re-query the list every
	 * time a chat is opened.
	 */
	suspend fun markReplySeen(conversationId: String) {
		if (db.conversations().unreadState(conversationId).isNullOrEmpty()) return
		db.conversations().setUnreadState(conversationId, UnreadState.NONE)
	}

	suspend fun setModel(id: String, model: String?) = db.conversations().setModel(id, model)

	suspend fun setProvider(id: String, providerId: String) =
		db.conversations().setProvider(id, providerId)

	suspend fun setReasoning(id: String, effort: String?, thinking: Boolean) =
		db.conversations().setReasoning(id, effort, thinking)

	/**
	 * Replace the conversation's tool selection.
	 *
	 * The list is the whole selection, not a delta: `null` means "all" at the
	 * column level, but an edited conversation stores an explicit list so a
	 * later release adding a tool does not silently hand it to this one.
	 */
	suspend fun setTools(id: String, tools: List<String>) =
		db.conversations().setTools(id, ToolsColumn.encode(tools))

	/**
	 * Store the pinned workspace-instructions block.
	 *
	 * Null clears the pin ("not pinned yet"); the empty string is the pinned
	 * "no file" state. Kept separate from [setTools] because a conversation's
	 * instructions and its tools are independent snapshots.
	 */
	suspend fun setWorkspaceInstructions(id: String, block: String?) =
		db.conversations().setWorkspaceInstructions(id, block)

	/**
	 * Switch how this conversation maintains its projection.
	 *
	 * Normalised through [SessionMode.parse] for the same reason as [create]:
	 * an unknown value must not turn automatic maintenance on.
	 */
	suspend fun setSessionMode(id: String, mode: String) =
		db.conversations().setSessionMode(id, SessionMode.parse(mode))

	/**
	 * Replace this conversation's role-play scene.
	 *
	 * Empty removes the scene. The value is prompt content: it cannot add a
	 * tool, change an approval or widen the workspace, and no capability check
	 * reads it. Only the user writes it (the scene dialog); a tool result or a
	 * message cannot.
	 */
	suspend fun setSceneJson(id: String, sceneJson: String) =
		db.conversations().setSceneJson(id, sceneJson)

	/**
	 * Freeze (or refresh) this conversation's role-play persona.
	 *
	 * The snapshot is the conversation's own copy of the assistant prompt, name
	 * and character card. Once written, editing the assistant no longer changes
	 * this conversation's system message; the scene-settings dialog is the
	 * deliberate way to replace it. Prompt content, not capability: no tool,
	 * approval or workspace check reads it.
	 */
	suspend fun setRoleplaySnapshot(id: String, json: String) =
		db.conversations().setRoleplaySnapshot(id, json)

	suspend fun setSshAllowed(id: String, allowed: Boolean) =
		db.conversations().setSshAllowed(id, allowed)

	suspend fun sshAllowed(id: String): Boolean? = db.conversations().sshAllowed(id)

	/**
	 * Persist this conversation's URL-download acknowledgement.
	 *
	 * A capability grant, not a per-call approval: after it, later `download_url`
	 * calls in this conversation follow the ordinary tool policy. Revoked by the
	 * chat menu, and cleared for every conversation when the global switch goes
	 * off -- the same rule as SSH, for the same reason ("consent that survives
	 * the capability being switched off is consent the user did not give").
	 */
	suspend fun setDownloadAllowed(id: String, allowed: Boolean) =
		db.conversations().setDownloadAllowed(id, allowed)

	suspend fun downloadAllowed(id: String): Boolean? =
		db.conversations().downloadAllowed(id)

	/** Turning the global download switch off revokes every conversation's consent. */
	suspend fun clearAllDownloadAllowed() = db.conversations().clearAllDownloadAllowed()

	/** Record or revoke the conversation's local page-fetch acknowledgement. */
	suspend fun setLocalFetchAllowed(id: String, allowed: Boolean) =
		db.conversations().setLocalFetchAllowed(id, allowed)

	suspend fun localFetchAllowed(id: String): Boolean? =
		db.conversations().localFetchAllowed(id)

	/** Turning the global local-fetch switch off revokes every conversation's consent. */
	suspend fun clearAllLocalFetchAllowed() = db.conversations().clearAllLocalFetchAllowed()

	/**
	 * The conversation's rehearsal budget; [TrialBudget.None] means not
	 * authorized and the next rehearsal asks.
	 *
	 * Read through [trialBudgetOf] rather than the columns: a row written by an
	 * older version has no unlimited flag, and "which of the two numbers is the
	 * grant" must have one answer.
	 */
	suspend fun trialBudget(id: String): TrialBudget =
		db.conversations().trialBudget(id)
			?.let { trialBudgetOf(it.trialBudgetRemaining, it.trialBudgetUnlimited) }
			?: TrialBudget.None

	/** Record the grant the user chose, or revoke it with [TrialBudget.None]. */
	suspend fun setTrialBudget(id: String, budget: TrialBudget) {
		when (budget) {
			TrialBudget.None -> db.conversations().setTrialBudget(id, 0, false)
			TrialBudget.Unlimited -> db.conversations().setTrialBudget(id, 0, true)
			is TrialBudget.Remaining ->
				db.conversations().setTrialBudget(id, budget.requests.coerceAtLeast(0), false)
		}
	}

	/**
	 * Replace the set of saved hosts this conversation may use.
	 *
	 * The whole set, not a delta, and empty means none: a conversation that has
	 * not been given a host gets no SSH tool at all. Only the chat's host sheet
	 * writes this; no tool and no model output can widen it.
	 */
	suspend fun setSshHosts(id: String, hosts: List<String>) =
		db.conversations().setSshHosts(id, HostsColumn.encode(hosts))

	suspend fun sshHosts(id: String): List<String> =
		db.conversations().sshHosts(id)?.let(HostsColumn::decode).orEmpty()

	/** Turning the global SSH switch off revokes every conversation's consent. */
	suspend fun clearAllSshAllowed() = db.conversations().clearAllSshAllowed()

	/**
	 * The conversations this workshop workspace may read.
	 *
	 * Workshop-level, not conversation-level: the share set is one list on the
	 * built-in workshop row, and every non-scene workshop conversation sees the
	 * same set. Empty means nothing is shared and the read helper is absent.
	 * The list is information, not a capability -- it is written only by the
	 * workshop sheet (`docs/proposals/conversation-references.md`).
	 */
	suspend fun sharedConversations(workspaceId: String): List<SharedConversation> =
		db.workspaces().byId(workspaceId)?.readableConversations.orEmpty()

	/** Replace the workshop's readable-conversation list; the sheet is the only writer. */
	suspend fun setSharedConversations(
		workspaceId: String,
		entries: List<SharedConversation>,
	) = db.workspaces().setReadableConversations(
		workspaceId,
		SharedConversationsColumn.encode(entries),
	)

	/**
	 * Create a conversation bound to an assistant.
	 *
	 * The assistant's model and reasoning settings are copied onto the
	 * conversation rather than read through the agent later. That copy is what
	 * makes editing an assistant safe: a model change must not silently rewrite
	 * conversations already held with it, because a transcript is a record of
	 * what was actually said and the settings that produced it are part of it.
	 *
	 * [sessionMode] defaults to [SessionMode.CLASSIC] and is normalised through
	 * [SessionMode.parse]. The safe direction matters: a caller that forgets to
	 * pass the user's choice gets a conversation that does no automatic
	 * maintenance, rather than one that starts spending on its own.
	 *
	 * [tools] is an explicit override for the copy made from the assistant: a
	 * role-play scene is created with [ToolsColumn.NONE] ("[]", a real empty
	 * selection) while `null` keeps the assistant's set. The distinction with
	 * `""` matters here -- `""` means every tool, including ones added later,
	 * which is the opposite of what a scene wants.
	 *
	 * [sceneJson] is the conversation's role-play scene; empty means an ordinary
	 * conversation. [greeting] is the character's first line, written as the
	 * only root assistant message in the same transaction as the conversation.
	 * It is the character actually speaking, not a faked user message: some
	 * providers reject a history that starts with an assistant turn, and that is
	 * handled on the wire by `RoleplayPrompt.KICKOFF`, never in the record.
	 */
	suspend fun create(
		title: String = "New conversation",
		agent: com.inhuman.core.data.db.AgentEntity? = null,
		workspaceId: String? = null,
		sessionMode: String = SessionMode.CLASSIC,
		tools: List<String>? = null,
		sceneJson: String = "",
		/**
		 * The frozen role-play persona written with a new scene, as JSON.
		 *
		 * A scene copies the assistant prompt, name and card at creation so a
		 * later edit to the assistant cannot rewrite the story. Empty for an
		 * ordinary conversation; a scene created before this parameter existed
		 * pins on its first turn instead.
		 */
		rpSnapshotJson: String = "",
		greeting: String? = null,
		/**
		 * The model configuration for the new conversation, or null to copy the
		 * assistant's.
		 *
		 * A scene proposed from a conversation the user is already having with
		 * the workshop assistant must spend on the same model as that
		 * conversation, not on whatever the assistant row says: the conversation
		 * copy is what the user sees and pays for, and a per-conversation model
		 * change must not silently revert when a scene is created from it.
		 */
		providerId: String? = null,
		model: String? = null,
		reasoningEffort: String? = null,
		thinking: Boolean? = null,
	): ConversationEntity {
		val now = System.currentTimeMillis()
		val conversationId = UUID.randomUUID().toString()
		val resolvedWorkspace = workspaceId ?: UUID.randomUUID().toString()

		if (workspaceId == null) {
			val workspace = WorkspaceEntity(
				id = resolvedWorkspace,
				name = title,
				isPermanent = false,
				ownerConversationId = conversationId,
				createdAt = now,
				updatedAt = now,
			)
			db.workspaces().upsert(workspace)
		} else {
			// A caller inside a workspace may not invent an id. Reusing a
			// temporary workspace is allowed only for its owner, and a permanent
			// one is shared deliberately.
			val workspace = db.workspaces().byId(resolvedWorkspace)
				?: error("Workspace $resolvedWorkspace does not exist.")
			if (!workspace.isPermanent && workspace.ownerConversationId != conversationId) {
				error("A temporary workspace can only be used by the conversation that owns it.")
			}
		}

		val conversation = ConversationEntity(
			id = conversationId,
			title = title,
			// Opaque and stable. Never derived from the title: renaming would
			// then have to move the directory, and a failed move orphans files.
			workspaceId = resolvedWorkspace,
			agentId = agent?.id,
			providerId = providerId
				?: agent?.providerId
				?: com.inhuman.core.data.db.ProviderIds.DEEPSEEK,
			model = model ?: agent?.model,
			reasoningEffort = reasoningEffort ?: agent?.reasoningEffort,
			thinking = thinking ?: agent?.thinking ?: false,
			// Copied, not read through the assistant later: editing an
			// assistant's tools must not change what a conversation already
			// held is able to do.
			toolsJson = ToolsColumn.encode(tools ?: agent?.tools),
			// Role-play data only tells the model about the story; it is not a
			// capability and no tool or approval reads it.
			sceneJson = sceneJson,
			rpSnapshotJson = rpSnapshotJson,
			sessionMode = SessionMode.parse(sessionMode),
			createdAt = now,
			updatedAt = now,
		)
		val firstMessage = greeting?.trim()?.takeIf { it.isNotEmpty() }?.let { text ->
			// The character's opening line is a real assistant row, not a
			// faked user message: the transcript must say who spoke. A history
			// that starts with an assistant turn is made legal on the wire by
			// the projection, not by inventing a user line here.
			MessageEntity(
				id = UUID.randomUUID().toString(),
				conversationId = conversationId,
				parentId = null,
				role = "assistant",
				content = text,
				model = model ?: agent?.model,
				// A greeting is a finished assistant turn, not a partial one.
				// Without this the row's null finishReason makes
				// `isInterruptedTurn` offer **Continue** on a scene that has
				// only just opened -- a control that exists for a killed turn.
				finishReason = "stop",
				createdAt = now,
			)
		}
		paths.workspaceDir(resolvedWorkspace).mkdirs()
		// One transaction for the row and its opening line: a scene that
		// exists without the greeting it was created with would open with the
		// user talking to nobody, and a retry would have to guess whether to
		// write it again.
		store.createConversation(conversation, firstMessage)
		return conversation
	}

	suspend fun appendMessage(message: MessageEntity, parentId: String?) =
		store.append(message, parentId)

	/**
	 * Fork a conversation into a new one with a copy of its active branch.
	 *
	 * Built for role-play scenes, where a fork is the non-destructive version of
	 * "what if the story went the other way": the original keeps every row, and
	 * the copy continues independently. The copy carries the frozen persona
	 * ([ConversationEntity.rpSnapshotJson]), the scene including its current
	 * status document, the model configuration and the pinned workspace
	 * instructions; its tool list is copied verbatim, which for a scene means
	 * the explicit empty selection.
	 *
	 * ## What is copied and what is not
	 *
	 * Only the **active path** is copied; abandoned branches stay in the source
	 * as history. Rows get new ids and a fresh parent chain, because two
	 * conversations' message ids must not collide, but every content field --
	 * reasoning, signatures, provider state, tool calls/results, changed-file
	 * lists, per-row status snapshots, attachments -- is copied verbatim so the
	 * fork's next request is the one the source would have sent.
	 *
	 * The workspace is **shared**, not copied: a permanent workspace keeps its
	 * id, and a temporary one (an old scene's own folder) is not reusable by
	 * another conversation, so the fork gets a temporary workspace of its own.
	 * A scene cannot write files through an empty tool set, so sharing the
	 * workshop tree is safe; a scene the user gave tools still forks, and the
	 * ordinary shared-workspace rewind rules apply to the copy.
	 *
	 * Consent flags, trial budget, usage accounting and compaction summaries
	 * are deliberately not copied: a new conversation has not answered a
	 * consent question, has spent nothing, and its transcript is copied whole
	 * (there is no summary boundary the copy could point at).
	 */
	suspend fun forkConversation(
		source: ConversationEntity,
		title: String,
	): ConversationEntity {
		// Read the row again rather than trusting the caller's copy: the pinned
		// instructions and the scene can be written from another screen, and a
		// fork must copy what is on disk now, not what was loaded when the chat
		// screen opened.
		val sourceRow = db.conversations().byId(source.id) ?: source
		val sourceWorkspace = db.workspaces().byId(sourceRow.workspaceId)
		val fork = create(
			title = title,
			// No live agent is read: every setting the wire uses is copied from
			// the source row below, including the model and the tool list, so a
			// later edit to the assistant cannot move the fork to another model.
			agent = null,
			workspaceId = sourceRow.workspaceId.takeIf { sourceWorkspace?.isPermanent == true },
			sessionMode = sourceRow.sessionMode,
			tools = ToolsColumn.decode(sourceRow.toolsJson),
			sceneJson = sourceRow.sceneJson,
			rpSnapshotJson = sourceRow.rpSnapshotJson,
			greeting = null,
			providerId = sourceRow.providerId,
			model = sourceRow.model,
			reasoningEffort = sourceRow.reasoningEffort,
			thinking = sourceRow.thinking,
		)
		// The pinned block describes the transcript being copied, so it moves
		// with it; re-pinning from the file would let an edit made yesterday
		// change a conversation forked today.
		sourceRow.workspaceInstructions?.let { block ->
			setWorkspaceInstructions(fork.id, block)
		}
		val active = store.activePath(db.messages().all(sourceRow.id))
		var parentId: String? = null
		for (message in active) {
			val copy = message.copy(
				id = UUID.randomUUID().toString(),
				conversationId = fork.id,
				parentId = parentId,
				// The branch pointer is rebuilt by the chain, not copied: the
				// source's pointers refer to rows that are not here.
				selectedChildId = null,
			)
			appendMessage(copy, parentId)
			parentId = copy.id
		}
		// `create` stamped the row; the copies kept their original times, and
		// the list should sort the fork by its own creation.
		return db.conversations().byId(fork.id) ?: fork
	}

	/**
	 * Delete a conversation, its messages and, when temporary, its workspace.
	 *
	 * A permanent workspace is deliberately left alone: its files belong to the
	 * workspace, not to this transcript, and another conversation may still be
	 * using it. A temporary workspace is owned by this conversation and goes
	 * with it.
	 *
	 * Files are removed before the rows for a temporary workspace. If the
	 * process dies in between, the result is an orphaned directory that
	 * [sweepOrphanedWorkspaces] finds; the other order would leave rows pointing
	 * at a directory that is already gone, and a file tool would then fail on a
	 * conversation the user can still open.
	 */
	suspend fun delete(conversation: ConversationEntity) = withContext(Dispatchers.IO) {
		// The filesystem walk is the expensive part: a workspace may hold
		// thousands of files. This used to run on the caller's dispatcher, which
		// for the view models is Main, so deleting a large conversation could
		// block the frame -- or trip an ANR -- before the row disappeared.
		val workspace = db.workspaces().byId(conversation.workspaceId)
		val temporary = workspace == null || !workspace.isPermanent
		if (temporary) {
			paths.workspaceDir(conversation.workspaceId).deleteRecursively()
		}
		rollbackDir(conversation.id).deleteRecursively()
		store.deleteConversation(conversation.id)
		// The row goes last: while it exists the sweep knows this directory is
		// not an orphan, and a retry can finish the delete.
		if (temporary) db.workspaces().delete(conversation.workspaceId)
	}

	/**
	 * Delete a conversation the user never wrote into.
	 *
	 * Creating a conversation opens it, so backing out of a brand-new one used
	 * to leave a "New conversation" row and a temporary workspace behind every
	 * time. The host calls this when the chat screen is left; the rule is narrow
	 * on purpose, because an automatic delete is the one delete nobody confirms:
	 *
	 * - **no messages at all.** The test is the row count because there is no
	 *   "was it ever used" flag to ask instead: a conversation whose only turn
	 *   was rewound to nothing therefore counts as untouched. What that removes
	 *   is an empty transcript; files are the separate guard below.
	 * - **a role-play scene is kept.** A scene is content the user created (card,
	 *   title, frozen persona) and may legitimately have no greeting row, so it
	 *   is not a blank conversation.
	 * - **an archived conversation is kept.** Archiving is an explicit
	 *   decision to put the conversation away, not to abandon it; an empty
	 *   archived row may be one the user is about to fill after restoring it.
	 *   Deleting it silently when they leave would undo that decision.
	 * - **a temporary workspace holding files is kept.** Files can be imported
	 *   through the Files screen without a message ever being sent, and deleting
	 *   them would be the one irreversible outcome this delete must not produce.
	 *   A permanent workspace is not deleted, so only its empty row goes.
	 *
	 * The row is read here rather than trusted from the caller: the caller is a
	 * view model that is being left, and a copy from before a send must not be
	 * the thing that decides a deletion.
	 *
	 * @return true when the conversation and everything it owned are gone.
	 */
	suspend fun deleteIfUntouched(conversationId: String): Boolean =
		withContext(Dispatchers.IO) {
			val conversation = db.conversations().byId(conversationId)
				?: return@withContext false
			// A conversation a timed task points at is not "untouched" even
			// with an empty transcript: leaving it would silently delete the
			// task's destination and, by the cascade, the task. The user
			// removes the schedule from the chat menu.
			if (db.scheduledTasks().byConversation(conversationId) != null) {
				return@withContext false
			}
			if (conversation.archivedAt != null) return@withContext false
			if (conversation.sceneJson.isNotBlank() ||
				conversation.rpSnapshotJson.isNotBlank()
			) {
				return@withContext false
			}
			if (db.messages().countFor(conversationId) > 0) return@withContext false
			val record = db.workspaces().byId(conversation.workspaceId)
			if (record == null || !record.isPermanent) {
				// Opening a workspace creates its directory, so a missing one is
				// not an error here. An unreadable workspace keeps the
				// conversation: "could not count the files" is not "empty".
				val usage = runCatching { workspace(conversation.workspaceId).usage() }
					.getOrNull() ?: return@withContext false
				if (usage.files > 0) return@withContext false
			}
			delete(conversation)
			true
		}

	/**
	 * What to do with the temporary workspace a conversation is leaving.
	 *
	 * The switch cannot guess: keeping it turns this one transcript's scratch
	 * folder into a permanent workspace, deleting it takes the agent's output and
	 * the user's own attachments with it. The caller asks.
	 */
	sealed interface LeaveWorkspace {
		/** Turn it permanent under this name; the directory does not move. */
		data class Keep(val name: String) : LeaveWorkspace

		/** Delete the directory and its row. */
		data object Delete : LeaveWorkspace
	}

	/** The result of [switchWorkspace]. */
	data class WorkspaceSwitch(
		val workspace: WorkspaceEntity,
		/**
		 * True when the conversation already points at [workspace] but the old
		 * temporary workspace could not be removed. Nothing points at it any
		 * more, so [sweepOrphanedWorkspaces] finishes the job next launch.
		 */
		val cleanupPending: Boolean = false,
	)

	/**
	 * Re-point [conversation] at [targetWorkspaceId].
	 *
	 * ## Order matters
	 *
	 * 1. Every turn already on disk is **tagged with the workspace being left**
	 *    before the row moves. A snapshot records paths inside its workspace and
	 *    `SnapshotStore.restore` replaces the whole directory with it, so a point
	 *    from another workspace must never be restorable here; the tag is what
	 *    says so, and switching back makes the same points usable again. A turn
	 *    written before this tag existed belongs to the workspace being left, so
	 *    it is tagged here too -- and a tag that cannot be written refuses the
	 *    switch rather than leave an ambiguous turn behind.
	 * 2. The conversation row moves next. From here on nothing points at the old
	 *    temporary workspace, so the sweep can finish a deletion that fails.
	 * 3. Only then is the old temporary workspace promoted or deleted -- never
	 *    before the row moves, which would leave the conversation pointing at a
	 *    directory that no longer exists. Deleting it deletes its tagged turns:
	 *    their bytes could never be used again.
	 * 4. Snapshots captured in a workspace that still exists are kept. They are
	 *    inert while the conversation is elsewhere and become rewind points again
	 *    if it switches back, which is the only reading under which the tag is
	 *    worth having.
	 *
	 * `conversations.workspaceInstructions` is kept for a conversation that has
	 * already had a turn: the pinned `AGENTS.md` block belongs to that transcript
	 * and its cache prefix, so the switch does not pay for a cold request. A
	 * conversation with **no messages** is the exception, and it is the only
	 * case in which the block can be stale rather than pinned: there is no
	 * system message yet, and what the row carries (after a rewind to empty, or
	 * a manual reload) describes the folder being left. It is dropped in the same
	 * UPDATE as the pointer, so the next request reads the new workspace's
	 * `AGENTS.md` -- lazily, at the first turn, never here
	 * (`docs/proposals/workspace-switch.md` §3.6).
	 *
	 * @return null when the switch is refused -- an unknown target, a temporary
	 *   workspace that belongs to another conversation, the same workspace, or a
	 *   temporary workspace being left without a [leave] decision. Nothing has
	 *   changed in any of those cases.
	 */
	suspend fun switchWorkspace(
		conversation: ConversationEntity,
		targetWorkspaceId: String,
		leave: LeaveWorkspace? = null,
	): WorkspaceSwitch? = withContext(Dispatchers.IO) {
		val target = db.workspaces().byId(targetWorkspaceId) ?: return@withContext null
		if (target.id == conversation.workspaceId) return@withContext null
		// A temporary workspace has exactly one owner; switching onto someone
		// else's would give it a second one, which is the rule that keeps
		// deleting its owner from deleting another conversation's files.
		if (!target.isPermanent && target.ownerConversationId != conversation.id) {
			return@withContext null
		}
		val current = db.workspaces().byId(conversation.workspaceId)
		val leavingTemp = current != null && !current.isPermanent &&
			current.ownerConversationId == conversation.id
		if (leavingTemp && leave == null) return@withContext null

		val snapshots = rollbackDir(conversation.id)
		// Tag every turn already on disk with the workspace being left, before the
		// row moves. Untagged turns are the pre-switch format and they belong to
		// this workspace; after this line a turn from another workspace can never
		// be restored by mistake, and switching back makes these usable again.
		if (snapshots.isDirectory &&
			!SnapshotStore.tagUntagged(snapshots, conversation.workspaceId)
		) {
			// Refusing beats moving the row with an ambiguous turn behind it: an
			// untagged turn would be restorable from the new workspace.
			Diag.w(
				"workspace",
				"switch refused: could not tag snapshots conv=${Diag.shortId(conversation.id)}",
			)
			return@withContext null
		}
		// A conversation that never sent a message has never pinned its
		// `AGENTS.md` block for a request, so any block on the row belongs to a
		// request that no longer has a transcript to describe. Read before the
		// UPDATE so the row and the block move together.
		val untouched = db.messages().countFor(conversation.id) == 0
		db.conversations().setWorkspace(
			id = conversation.id,
			workspaceId = target.id,
			now = System.currentTimeMillis(),
			dropInstructions = untouched,
		)

		var cleanupPending = false
		if (leavingTemp) {
			val done = when (leave) {
				is LeaveWorkspace.Keep -> runCatching {
					promoteWorkspace(conversation, leave.name)
				}.isSuccess

				LeaveWorkspace.Delete -> runCatching {
					// Files before the row, the same order `delete` uses: a crash
					// in between leaves an orphan directory the sweep finds, not a
					// row pointing at a directory that is gone.
					paths.workspaceDir(current.id).deleteRecursively()
					db.workspaces().delete(current.id)
					// Its rewind points can never be used again; drop their bytes
					// with it instead of letting them age out of retention.
					SnapshotStore.deleteTagged(snapshots, current.id)
				}.isSuccess

				null -> true
			}
			cleanupPending = !done
			if (cleanupPending) {
				Diag.w(
					"workspace",
					"switch cleanup incomplete conv=${Diag.shortId(conversation.id)} " +
						"old=${Diag.shortId(current.id)}",
				)
			}
		}
		val left = when (leave) {
			is LeaveWorkspace.Keep -> "keep"
			LeaveWorkspace.Delete -> "delete"
			null -> "none"
		}
		Diag.i(
			"workspace",
			"switch conv=${Diag.shortId(conversation.id)} " +
				"from=${Diag.shortId(conversation.workspaceId)} to=${Diag.shortId(target.id)} " +
				"leave=${if (leavingTemp) left else "permanent"}",
		)
		WorkspaceSwitch(db.workspaces().byId(target.id) ?: target, cleanupPending)
	}

	/**
	 * Create an empty temporary workspace owned by [ownerConversationId].
	 *
	 * Only the workspace switch creates a temporary workspace outside
	 * [create]: the conversation already exists and is about to point here. The
	 * row is written before the directory, the same order [createWorkspace] uses,
	 * so a crash leaves a row the sweep can collect rather than a directory no
	 * row knows about.
	 */
	suspend fun createTemporaryWorkspace(
		ownerConversationId: String,
		name: String,
	): WorkspaceEntity = withContext(Dispatchers.IO) {
		val now = System.currentTimeMillis()
		val workspace = WorkspaceEntity(
			id = UUID.randomUUID().toString(),
			name = name.trim().ifBlank { "Untitled workspace" },
			isPermanent = false,
			ownerConversationId = ownerConversationId,
			createdAt = now,
			updatedAt = now,
		)
		db.workspaces().upsert(workspace)
		paths.workspaceDir(workspace.id).mkdirs()
		workspace
	}

	/** Delete several conversations, keeping the permanent-workspace rules. */
	suspend fun deleteConversations(conversations: List<ConversationEntity>): Int {		var deleted = 0
		conversations.distinctBy { it.id }.forEach { conversation ->
			runCatching { delete(conversation) }
				.onSuccess { deleted++ }
				.onFailure { Diag.w("conv", "bulk delete failed id=${conversation.id}", it) }
		}
		return deleted
	}

	/**
	 * Delete permanent workspaces and everything inside them.
	 *
	 * This is the explicit bulk action that the single-workspace delete
	 * deliberately refuses while conversations remain. The caller must name the
	 * conversation count in its confirmation; this method then removes those
	 * conversations (their rollback snapshots included), the workspace
	 * directories, and finally the workspace rows.
	 *
	 * Built-in workspaces are never targets, even if a caller names one: the
	 * workshop is app-owned, and a bulk delete is exactly the path that would
	 * silently take its scenes and materials with it. The list UI also excludes
	 * it, so this is the data-layer half of the same rule.
	 */
	suspend fun deleteWorkspaces(workspaces: List<WorkspaceEntity>): WorkspaceBulkDelete =
		withContext(Dispatchers.IO) {
			val targets = workspaces
				.filter { it.isPermanent && it.kind == WorkspaceKinds.NONE }
				.distinctBy { it.id }
			val ids = targets.mapTo(mutableSetOf()) { it.id }
			if (ids.isEmpty()) return@withContext WorkspaceBulkDelete(0, 0)
			val conversations = db.conversations().all().filter { it.workspaceId in ids }
			var deletedWorkspaces = 0
			var deletedConversations = 0
			targets.forEach { workspace ->
				var clean = true
				conversations.filter { it.workspaceId == workspace.id }.forEach { conversation ->
					runCatching { delete(conversation) }
						.onSuccess { deletedConversations++ }
						.onFailure {
							clean = false
							Diag.w("workspace", "bulk delete conversation failed id=${conversation.id}", it)
						}
				}
				if (!clean) return@forEach
				runCatching {
					paths.workspaceDir(workspace.id).deleteRecursively()
					db.workspaces().delete(workspace.id)
				}.onSuccess { deletedWorkspaces++ }
					.onFailure {
						Diag.w("workspace", "bulk delete failed id=${workspace.id}", it)
					}
			}
			WorkspaceBulkDelete(deletedWorkspaces, deletedConversations)
		}


	/**
	 * Remove workspace directories that no workspace row refers to.
	 *
	 * ## Why this is needed rather than merely tidy
	 *
	 * Deleting a conversation removes its directory first and its rows second,
	 * deliberately -- see [delete]. If the process is killed in the window
	 * between the two, the rows survive and the directory does not, which is
	 * recoverable. But a delete can also be interrupted the other way by a
	 * crash *after* the rows go and before the directory does, and the
	 * workspace of a conversation that was abandoned mid-creation leaves one
	 * too.
	 *
	 * ## Permanent workspaces are not orphans
	 *
	 * The directory is kept if **any workspace row** names its id, not if a
	 * conversation does. A permanent workspace with no conversations is a
	 * valid state -- the user created it and has not started a session yet --
	 * and deleting it at startup would be the bug this method exists to avoid.
	 *
	 * A temporary workspace whose owner conversation is gone is the one case
	 * that is genuinely stale. Its row and directory are both removed here, so
	 * a crash during delete converges on the next launch.
	 *
	 * A temporary workspace the owner has **switched away from**
	 * ([switchWorkspace]) is stale for the same reason: the owner still exists,
	 * but it no longer points here, and a delete that failed halfway must not
	 * leave a directory nothing will ever collect.
	 *
	 * @return the ids of the directories it removed, for a caller that wants to
	 *   say so. Empty on a healthy install, which is the normal case.
	 */
	suspend fun sweepOrphanedWorkspaces(): List<String> {
		val conversations = db.conversations().all()
		val conversationIds = conversations.mapTo(mutableSetOf()) { it.id }
		// A temporary workspace is the *current* one of its owner. Reading the
		// owner's workspaceId is what makes a switch that failed halfway
		// recoverable: the conversation exists, but it no longer points here.
		val currentWorkspace = conversations.associate { it.id to it.workspaceId }
		val workspaces = db.workspaces().all().toMutableList()

		val staleTemp = workspaces.filter { workspace ->
			if (workspace.isPermanent) return@filter false
			val owner = workspace.ownerConversationId
			owner == null ||
				owner !in conversationIds ||
				currentWorkspace[owner] != workspace.id
		}
		staleTemp.forEach { workspace ->
			runCatching {
				paths.workspaceDir(workspace.id).deleteRecursively()
			}
			db.workspaces().delete(workspace.id)
		}
		val staleIds = staleTemp.mapTo(mutableSetOf()) { it.id }
		workspaces.removeAll { it.id in staleIds }

		val known = workspaces.mapTo(mutableSetOf()) { it.id }
		val doomed = orphanedWorkspaces(paths.workspacesRoot, known)

		doomed.forEach { dir ->
			runCatching { dir.deleteRecursively() }
		}
		return (doomed.map { it.name } + staleIds).distinct()
	}

	companion object {
		/**
		 * Which directories have no conversation behind them.
		 *
		 * Split out from [sweepOrphanedWorkspaces] because this is the part that
		 * decides what to delete, and it is the part that is wrong if the rule
		 * about UUIDs ever stops holding. It touches no database and no Android
		 * API, so it is unit-tested; the deleting is a one-liner on top.
		 */
		fun orphanedWorkspaces(root: File, knownWorkspaceIds: Set<String>): List<File> =
			root.listFiles().orEmpty()
				.filter { it.isDirectory && it.name !in knownWorkspaceIds }
	}

	/**
	 * Choose which reply to show under a message.
	 *
	 * The tree stores parent links plus a `selectedChildId` on each node, so
	 * switching a branch is one column on one row -- nothing is copied and
	 * nothing is deleted. The reply that was showing stays exactly where it was
	 * and comes back if this is switched again.
	 *
	 * Switching the selection changes the active path below it, so a branch
	 * chosen three replies up changes the whole tail of the conversation. That
	 * is the intended meaning: the alternatives are different continuations of
	 * the same point, not different annotations on one message.
	 */
	suspend fun selectBranch(parentId: String, childId: String) {
		db.messages().setSelectedChild(parentId, childId)
	}

	/**
	 * Delete one message and every descendant below it.
	 *
	 * A conversation rollback is a **tree** operation, not a row delete: a user
	 * message owns the assistant reply, its tool calls, the tool results and
	 * anything after them. Removing only the user row would leave an orphaned
	 * tail that no longer has a question, and the next request would send an
	 * assistant/tool sequence with no opening user message.
	 *
	 * The parent's selected child is cleared. `ConversationStore.activePath`
	 * then falls back to the newest surviving child, which is the branch the
	 * user was looking at before the rolled-back one; when there is no sibling,
	 * the parent becomes the end of the transcript.
	 *
	 * The workspace is deliberately untouched. A rollback rewinds the
	 * conversation so the user can re-edit the message; it is not a file-system
	 * undo, and the UI says so.
	 */
	suspend fun deleteSubtree(rootId: String, parentId: String?, conversationId: String) {
		val all = db.messages().all(conversationId)
		if (all.none { it.id == rootId }) return
		val doomed = descendantIds(all, rootId)
		transaction {
			for (id in doomed) db.messages().delete(id)
			if (parentId != null) db.messages().setSelectedChild(parentId, null)
			db.conversations().touch(conversationId, System.currentTimeMillis())
		}
	}

	/**
	 * Delete everything below [afterId] but keep the boundary row.
	 *
	 * Used by mid-turn regeneration: the selected tool result stays, the next
	 * assistant/tool subtree goes, and the parent's selected child is cleared
	 * so the new reply can occupy the same place.
	 */
	suspend fun deleteDescendants(afterId: String, conversationId: String) {
		val all = db.messages().all(conversationId)
		if (all.none { it.id == afterId }) return
		val doomed = descendantIds(all, afterId) - afterId
		transaction {
			for (id in doomed) db.messages().delete(id)
			db.messages().setSelectedChild(afterId, null)
			db.conversations().touch(conversationId, System.currentTimeMillis())
		}
	}

	/**
	 * Run [block] in one write transaction.
	 *
	 * `RoomDatabase.withTransaction` is an Android-only room-ktx extension, so it
	 * cannot live in this module. `useWriterConnection` plus an immediate
	 * transaction is the same operation through the KMP API: BEGIN IMMEDIATE
	 * avoids the upgrade deadlock a deferred transaction can hit when two
	 * writers both try to go from a read to a write lock.
	 */
	private suspend fun <R> transaction(block: suspend () -> R): R =
		db.useWriterConnection { transactor ->
			transactor.immediateTransaction { block() }
		}

	private fun descendantIds(all: List<MessageEntity>, rootId: String): Set<String> {
		val doomed = mutableSetOf(rootId)
		var changed = true
		while (changed) {
			changed = false
			for (message in all) {
				if (message.parentId in doomed && doomed.add(message.id)) {
					changed = true
				}
			}
		}
		return doomed
	}

	private fun rollbackDir(conversationId: String): File =
		paths.rollbackDir(conversationId)

	suspend fun hasStartCheckpoint(conversationId: String, token: String): Boolean =
		hasCheckpoint(conversationId, token, SnapshotStore.START)

	/**
	 * Store the workspace before the first mutating call of a turn.
	 *
	 * The caller refuses the mutation when this returns false. A mutating turn
	 * without a start checkpoint is exactly the case rollback must not silently
	 * delete.
	 */
	suspend fun captureStartCheckpoint(conversation: ConversationEntity, token: String): Boolean =
		withContext(Dispatchers.IO) {
			SnapshotStore.capture(
				workspaceRoot = workspace(conversation).rootPath(),
				turnDir = SnapshotStore.turnDir(rollbackDir(conversation.id), token),
				checkpointId = SnapshotStore.START,
			)
		}

	/** Store the workspace after a completed tool group. */
	suspend fun captureCheckpoint(
		conversation: ConversationEntity,
		token: String,
		checkpointId: String,
	): Boolean = withContext(Dispatchers.IO) {
		SnapshotStore.capture(
			workspaceRoot = workspace(conversation).rootPath(),
			turnDir = SnapshotStore.turnDir(rollbackDir(conversation.id), token),
			checkpointId = checkpointId,
		)
	}

	suspend fun hasCheckpoint(
		conversationId: String,
		token: String,
		checkpointId: String,
	): Boolean = withContext(Dispatchers.IO) {
		val turn = SnapshotStore.turnDir(rollbackDir(conversationId), token)
		// A point captured in another workspace is not offered: restoring it would
		// replace this workspace's tree with the old folder's contents.
		val current = db.conversations().byId(conversationId)?.workspaceId
		SnapshotStore.hasCheckpoint(turn, checkpointId) &&
			(current == null || SnapshotStore.isRestorableInto(turn, current))
	}

	/** Put the workspace back to a checkpoint, or false and leave rows untouched. */
	suspend fun restoreCheckpoint(
		conversation: ConversationEntity,
		token: String,
		checkpointId: String,
	): Boolean = withContext(Dispatchers.IO) {
		SnapshotStore.restore(
			workspaceRoot = workspace(conversation).rootPath(),
			turnDir = SnapshotStore.turnDir(rollbackDir(conversation.id), token),
			checkpointId = checkpointId,
		)
	}

	/** The turn's changed paths, computed against its start checkpoint. */
	suspend fun workspaceChanges(
		conversation: ConversationEntity,
		token: String,
		checkpointId: String = SnapshotStore.START,
	): List<WorkspaceChange> = withContext(Dispatchers.IO) {
		SnapshotStore.diff(
			workspaceRoot = workspace(conversation).rootPath(),
			turnDir = SnapshotStore.turnDir(rollbackDir(conversation.id), token),
			checkpointId = checkpointId,
		)
	}

	/** The retained turns, newest first, for the snapshots dialog. */
	suspend fun snapshotTurns(conversationId: String): List<SnapshotTurn> =
		withContext(Dispatchers.IO) { SnapshotStore.turns(rollbackDir(conversationId)) }

	/** Keep only the newest [keepTurns] turns, including the current one. */
	suspend fun pruneSnapshots(conversationId: String, keepTurns: Int) =
		withContext(Dispatchers.IO) {
			SnapshotStore.prune(rollbackDir(conversationId), keepTurns)
		}

	suspend fun deleteTurnSnapshot(conversationId: String, token: String) =
		withContext(Dispatchers.IO) {
			SnapshotStore.deleteTurn(rollbackDir(conversationId), token)
		}

	/** Remove checkpoints the rewritten transcript no longer refers to. */
	suspend fun retainCheckpoints(
		conversationId: String,
		token: String,
		keep: Set<String>,
	) = withContext(Dispatchers.IO) {
		SnapshotStore.retainCheckpoints(
			SnapshotStore.turnDir(rollbackDir(conversationId), token),
			keep,
		)
	}

	suspend fun setChangedFiles(messageId: String, json: String?) =
		db.messages().setChangedFiles(messageId, json)

	/**
	 * Record the status document after this turn on the message row.
	 *
	 * Display/context data only: no request reads it, and it must not bump a
	 * conversation's `updatedAt` or change the transcript.
	 */
	suspend fun setMessageRpState(messageId: String, json: String?) =
		db.messages().setRpState(messageId, json)

	/**
	 * Record that a reply changed the workspace.
	 *
	 * Called after its tools have run, which is after the row was written --
	 * the reply is stored when the model stops streaming, and the tools it asked
	 * for are executed once the stream is closed.
	 */
	suspend fun markMutated(messageId: String) = db.messages().markMutated(messageId)

	/**
	 * Where every branch point in a conversation stands, keyed by the parent.
	 *
	 * ## Why this replaced a per-message lookup
	 *
	 * The screen wants a [Branches] for each message that has alternatives --
	 * which is almost none of them. Asking [branches] once per message cost a
	 * query for the children of every message plus a second for the parent row
	 * whenever there happened to be more than one, so a two-hundred-message
	 * conversation paid ~400 round trips to be told "no" 200 times.
	 *
	 * One query finds the parents that actually branch, and the detailed
	 * question is asked only for those. The result is keyed by **parent** id
	 * rather than by message id, which is also the more honest key: the
	 * alternatives belong to the point in the conversation, not to any one of
	 * the replies, and a row looks its own up by `parentId` -- so the switcher
	 * lands under the message below the branch point, where it belongs.
	 */
	suspend fun branchesIn(conversationId: String): Map<String, Branches> =
		db.messages().branchParents(conversationId)
			.mapNotNull { parentId -> branches(parentId)?.let { parentId to it } }
			.toMap()

	/**
	 * The replies to a message, oldest first, with the selected one marked.
	 *
	 * @return null when [parentId] is null, which is the first message in a
	 *   conversation: it has no siblings by definition, and a switcher offering
	 *   to move between them would be offering nothing.
	 */
	suspend fun branches(parentId: String?): Branches? {
		if (parentId == null) return null
		val children = db.messages().childrenOf(parentId)
		if (children.size < 2) return null

		// Which child is showing. A parent with no selection set yet falls back
		// to the newest, matching ConversationStore.activePath -- if the two
		// disagreed, the switcher would highlight a reply that is not on screen.
		val parent = db.messages().byId(parentId)
		val selectedId = parent?.selectedChildId
			?.takeIf { id -> children.any { it.id == id } }
			?: children.last().id

		val index = children.indexOfFirst { it.id == selectedId }
		if (index < 0) return null

		return Branches(
			index = index,
			total = children.size,
			previousId = children.getOrNull(index - 1)?.id,
			nextId = children.getOrNull(index + 1)?.id,
		)
	}

	/**
	 * Derive a title from the first user message.
	 *
	 * Truncated rather than summarised: a summary would be another model call
	 * for a line of text, and the point is only that the list is scannable.
	 */
	suspend fun autoTitle(id: String, firstUserMessage: String) {
		val title = firstUserMessage
			.trim()
			.replace(Regex("\\s+"), " ")
			.take(48)
			.let { if (firstUserMessage.trim().length > 48) "$it…" else it }
		if (title.isNotBlank()) rename(id, title)
	}
}
