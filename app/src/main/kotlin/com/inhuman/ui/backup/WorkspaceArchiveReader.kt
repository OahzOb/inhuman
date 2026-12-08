package com.inhuman.ui.backup

import com.inhuman.ui.chat.ConversationBundleCodec
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import java.io.InputStream
import java.util.zip.ZipInputStream

/**
 * Read one `.iwsk` back into memory: manifest, files, conversations.
 *
 * Deliberately dumb. It does not touch the database or the filesystem, so the
 * importer can show what is inside and refuse a broken archive before anything
 * is written -- a half-imported workspace is worse than a refused one.
 *
 * The conversation entries are the ordinary bundle JSON, decoded with the same
 * codec the app already imports, which is what lets the importer reuse the
 * message-append path instead of a second schema.
 */
internal data class ParsedWorkspaceArchive(
	val manifest: WorkspaceManifest?,
	/** Workspace-relative path to bytes, in the order the archive listed them. */
	val files: List<Pair<String, ByteArray>>,
	/** Decoded bundle JSON, keyed by the manifest's entry name. */
	val conversations: Map<String, String>,
	val skipped: Int,
) {
	val hasManifest: Boolean get() = manifest != null
}

internal object WorkspaceArchiveReader {

	/** Larger than any single file the app will ever write into a workspace. */
	private const val MAX_TOTAL_BYTES = 512L * 1024 * 1024

	fun read(input: InputStream): ParsedWorkspaceArchive? {
		var manifest: WorkspaceManifest? = null
		val files = mutableListOf<Pair<String, ByteArray>>()
		val conversations = mutableMapOf<String, String>()
		var total = 0L
		var skipped = 0
		var sawEntry = false
		val zip = ZipInputStream(input.buffered())
		zip.use {
			while (true) {
				val entry = zip.nextEntry ?: break
				if (entry.isDirectory) continue
				sawEntry = true
				val name = entry.name
				// Cap the whole archive before reading: a zip bomb is a file the
				// user was handed, not necessarily one they made.
				val bytes = runCatching { zip.readBytes() }.getOrNull()
				if (bytes == null) {
					skipped++
					continue
				}
				total += bytes.size
				if (total > MAX_TOTAL_BYTES) return null
				when {
					name == WorkspaceArchive.MANIFEST_ENTRY ->
						manifest = WorkspaceArchive.decode(bytes)
					name.startsWith(WorkspaceArchive.FILES_PREFIX) -> {
						val path = name.removePrefix(WorkspaceArchive.FILES_PREFIX)
						if (path.isBlank() || path.startsWith("/") || path.contains("..")) {
							skipped++
						} else {
							files += path to bytes
						}
					}
					name.startsWith(WorkspaceArchive.CONVERSATION_PREFIX) &&
						name.endsWith(".json") -> conversations[name] = bytes.decodeToString()
					else -> skipped++
				}
			}
		}
		if (!sawEntry) return null
		return ParsedWorkspaceArchive(manifest, files, conversations, skipped)
	}

	/** The bundle inside one conversation entry, or null when it is not one. */
	fun decodeConversation(json: String) = ConversationBundleCodec.decode(json)

	/** A short human line for the confirmation dialog. */
	fun describe(archive: ParsedWorkspaceArchive): String {
		val m = archive.manifest ?: return "not a workspace archive"
		return "${m.name} (${m.kind}), ${archive.files.size} files, " +
			"${archive.conversations.size} conversations"
	}
}
