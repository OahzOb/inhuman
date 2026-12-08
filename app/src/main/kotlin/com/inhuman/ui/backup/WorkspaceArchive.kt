package com.inhuman.ui.backup

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * A workspace archive: the folder, and optionally the conversations that live in it.
 *
 * The full `.ibak` backup was the only way to move anything, and it carries every
 * workspace at once -- which is what pushes it past the destination's file-size
 * limit. This archive is the same idea scoped to one workspace: its files under
 * `files/`, a manifest, and (when asked for) one conversation bundle per
 * conversation bound to it. The workshop is just a workspace here, and a
 * temporary workspace is the one-conversation case.
 *
 * The format is deliberately boring and self-describing: a reader can tell what
 * it has from `workspace.json` without the app, and the conversation entries are
 * the **same** bundles `ConversationBundleZip` already produces, so an importer
 * reuses that codec instead of inventing a second schema.
 */
@Serializable
internal data class WorkspaceManifest(
	val format: String = WorkspaceArchive.FORMAT,
	val version: Int = WorkspaceArchive.VERSION,
	val name: String,
	/** `permanent`, `workshop` or `temp`; the importer creates a permanent one. */
	val kind: String,
	val exportedAt: Long,
	val appVersion: String,
	val conversations: List<Conversation>,
) {
	@Serializable
	internal data class Conversation(
		val id: String,
		val title: String,
		val messages: Int,
		/** The entry in the archive holding this conversation's bundle. */
		val entry: String,
	)
}

internal object WorkspaceArchive {

	const val FORMAT = "inhuman.workspace"
	const val VERSION = 1

	/** The extension `Settings`' import uses to recognise a workspace archive. */
	const val EXTENSION = ".iwsk"

	const val MANIFEST_ENTRY = "workspace.json"

	/** Workspace files live under this, so the archive can hold other entries too. */
	const val FILES_PREFIX = "files/"

	const val CONVERSATION_PREFIX = "conversations/"

	private val json = Json {
		prettyPrint = true
		encodeDefaults = true
		ignoreUnknownKeys = true
	}

	private val STAMP: DateTimeFormatter =
		DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm").withZone(ZoneId.systemDefault())

	fun conversationEntry(id: String): String = "$CONVERSATION_PREFIX$id.json"

	fun encode(manifest: WorkspaceManifest): ByteArray =
		json.encodeToString(manifest).toByteArray()

	fun decode(bytes: ByteArray): WorkspaceManifest? = runCatching {
		json.decodeFromString<WorkspaceManifest>(bytes.decodeToString())
	}.getOrNull()

	/**
	 * `my-workshop-2026-12-08-0930.iwsk`.
	 *
	 * The name comes from the workspace, so a directory of these reads as a list
	 * of workspaces rather than a list of timestamps; characters a filesystem or
	 * a SAF provider may refuse are replaced, not dropped, so two names cannot
	 * collapse into one.
	 */
	fun fileName(name: String, at: Long): String {
		val cleaned = name.trim()
			.map { if (it.isLetterOrDigit() || it == '-' || it == '_') it else '-' }
			.joinToString("")
			.trim('-')
			.take(48)
			.ifBlank { "workspace" }
		return "$cleaned-${STAMP.format(Instant.ofEpochMilli(at))}$EXTENSION"
	}
}
