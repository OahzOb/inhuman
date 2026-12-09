package com.inhuman.ui.backup

import com.inhuman.core.data.ConversationRepository
import com.inhuman.core.data.db.AgentEntity
import com.inhuman.core.data.db.MessageEntity
import com.inhuman.core.data.db.SessionMode
import com.inhuman.core.files.SessionWorkspace
import com.inhuman.core.files.WorkspaceTransfer
import com.inhuman.core.common.diag.Diag
import com.inhuman.ui.chat.ConversationBundle
import java.io.File
import java.io.InputStream
import java.util.UUID

/**
 * Land one `.iwsk` archive.
 *
 * The landing place is what the archive says it was:
 *
 * - **permanent** -- a new permanent workspace with the archive's name, files
 *   copied in, and each conversation created *bound to it*;
 * - **temp** -- one new conversation, and the files go into that conversation's
 *   own temporary workspace (a temporary workspace is a conversation's, so this
 *   archive holds exactly one);
 * - **workshop** -- the one workshop the app owns: merge into it, or replace its
 *   **files** first ([overwriteWorkshop]). Replacing never deletes a
 *   conversation; the files are what an archive owns.
 *
 * Files go through `WorkspaceTransfer`, so the per-file ceiling, total quota,
 * " (2)" naming and the free-space reserve are the ordinary import's rules. A
 * file the transfer refuses is reported and skipped rather than failing the
 * whole import: one oversized name should not lose the rest of a workspace.
 */
internal suspend fun importWorkspaceArchive(
	repository: ConversationRepository,
	input: InputStream,
	overwriteWorkshop: Boolean,
	agent: AgentEntity?,
	workshopName: String,
	/** Where the archive's file bodies are staged while they are imported. */
	stagingRoot: File,
): ImportedWorkspace {
	val archive = WorkspaceArchiveReader.read(input, stagingRoot)
		?: error("not a valid workspace archive")
	try {
		return importParsed(repository, archive, overwriteWorkshop, agent, workshopName)
	} finally {
		// The staged bodies exist only for this import.
		archive.staging?.deleteRecursively()
	}
}

/** The import itself, once the archive is parsed and its bodies staged. */
private suspend fun importParsed(
	repository: ConversationRepository,
	archive: ParsedWorkspaceArchive,
	overwriteWorkshop: Boolean,
	agent: AgentEntity?,
	workshopName: String,
): ImportedWorkspace {
	val manifest = archive.manifest
		?: error("the archive has no workspace.json")
	val bundles = manifest.conversations.mapNotNull { listed ->
		archive.conversations[listed.entry]?.let { WorkspaceArchiveReader.decodeConversation(it) }
	}
	if (bundles.isEmpty()) error("the archive has no conversations")

	if (manifest.kind == "temp") {
		val bundle = bundles.first()
		val conversation = repository.create(
			title = bundle.title.trim().ifBlank { manifest.name }.take(200),
			agent = agent,
			sessionMode = SessionMode.parse(bundle.sessionMode),
		)
		val workspace = repository.workspace(conversation)
		val copied = copyFiles(workspace, archive)
		appendBundle(repository, conversation.id, bundle)
		Diag.i(
			"import",
			"workspace temp files=${copied.files} refused=${copied.refused} " +
				"messages=${bundle.messages.size}",
		)
		return ImportedWorkspace(workspaceId = null, conversations = 1, files = copied.files)
	}

	val row = if (manifest.kind == "workshop") {
		repository.ensureWorkshop(workshopName)
	} else {
		repository.createWorkspace(manifest.name)
	}
	val workspace = repository.workspace(row.id)
	if (manifest.kind == "workshop" && overwriteWorkshop) {
		clearWorkspace(workspace)
	}
	val copied = copyFiles(workspace, archive)
	for (bundle in bundles) {
		val conversation = repository.create(
			title = bundle.title.trim().ifBlank { manifest.name }.take(200),
			agent = agent,
			workspaceId = row.id,
			sessionMode = SessionMode.parse(bundle.sessionMode),
		)
		appendBundle(repository, conversation.id, bundle)
	}
	Diag.i(
		"import",
		"workspace ${manifest.kind} files=${copied.files} refused=${copied.refused} " +
			"conversations=${bundles.size}",
	)
	return ImportedWorkspace(workspaceId = row.id, conversations = bundles.size, files = copied.files)
}

/** What an import did, for the line the user sees. */
internal data class ImportedWorkspace(
	val workspaceId: String?,
	val conversations: Int,
	val files: Int,
)

private data class CopyOutcome(val files: Int, val refused: Int)

private suspend fun copyFiles(
	workspace: SessionWorkspace,
	archive: ParsedWorkspaceArchive,
): CopyOutcome {
	val transfer = WorkspaceTransfer(workspace)
	var files = 0
	var refused = 0
	for ((path, staged) in archive.files) {
		// Streamed from the staged file, one at a time: peak memory is one file, not one
		// archive. The per-file ceiling still applies, so a single entry cannot exceed
		// what a workspace would ever accept.
		val outcome = transfer.import(
			destinationPath = path,
			maxBytes = workspace.limits.maxImportBytes,
		) { staged.inputStream() }
		if (outcome is WorkspaceTransfer.Outcome.Ok) files++ else refused++
	}
	return CopyOutcome(files, refused)
}

/** Empty the workspace before an overwrite, so the archive is what remains. */
private fun clearWorkspace(workspace: SessionWorkspace) {
	workspace.rootPath().listFiles()?.forEach { entry ->
		runCatching { entry.deleteRecursively() }
	}
}

/** Append one decoded bundle's messages, in order, as the ordinary import does. */
private suspend fun appendBundle(
	repository: ConversationRepository,
	conversationId: String,
	bundle: ConversationBundle,
) {
	var parent: String? = null
	var index = 0
	for (message in bundle.messages) {
		val id = UUID.randomUUID().toString()
		val createdAt = message.createdAt.takeIf { it > 0 }
			?: (System.currentTimeMillis() + index)
		repository.appendMessage(
			MessageEntity(
				id = id,
				conversationId = conversationId,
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
}
