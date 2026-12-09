package com.inhuman.ui.backup

import com.inhuman.ui.chat.ConversationBundle
import com.inhuman.ui.chat.ConversationBundleCodec
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream

/**
 * A `.iwsk` archive, read **one file at a time**.
 *
 * The first version kept every entry's bytes in a `List<ByteArray>` and capped the
 * whole archive at 512 MiB, because that was the most a phone could hold. That cap
 * stopped being acceptable when a workspace's quota became 4 GiB: an export the user
 * can make but cannot re-import is a promise the app cannot keep.
 *
 * So file bodies go to a staging directory as they arrive, and only the small things
 * -- the manifest and the conversation JSON -- stay in memory. Peak heap is one file
 * rather than one archive, and the total ceiling is the workspace quota instead of the
 * heap. The caller owns [ParsedWorkspaceArchive.staging] and must delete it.
 */
internal data class ParsedWorkspaceArchive(
	val manifest: WorkspaceManifest?,
	/** Workspace-relative path to the staged bytes, in the order the archive listed them. */
	val files: List<Pair<String, File>>,
	/** Decoded bundle JSON, keyed by the manifest's entry name. */
	val conversations: Map<String, String>,
	val skipped: Int,
	/** Where the file bodies live; null when the archive carried none. */
	val staging: File? = null,
) {
	val hasManifest: Boolean get() = manifest != null
}

internal object WorkspaceArchiveReader {

	/** One entry's ceiling: the same number a workspace will accept. */
	private const val MAX_ENTRY_BYTES = 512L * 1024 * 1024

	/** The whole archive's ceiling: room above the 4 GiB workspace quota. */
	private const val MAX_TOTAL_BYTES = 8L * 1024 * 1024 * 1024

	/** The manifest and the conversation JSON are small by construction. */
	private const val MAX_META_BYTES = 64L * 1024 * 1024

	fun read(input: InputStream, stagingRoot: File): ParsedWorkspaceArchive? {
		var manifest: WorkspaceManifest? = null
		val files = mutableListOf<Pair<String, File>>()
		val conversations = mutableMapOf<String, String>()
		var total = 0L
		var skipped = 0
		var sawEntry = false
		var staged: File? = null
		val zip = ZipInputStream(input.buffered())
		zip.use {
			while (true) {
				val entry = zip.nextEntry ?: break
				if (entry.isDirectory) continue
				sawEntry = true
				val name = entry.name
				when {
					name.startsWith(WorkspaceArchive.FILES_PREFIX) -> {
						val path = name.removePrefix(WorkspaceArchive.FILES_PREFIX)
						if (path.isBlank() || path.startsWith("/") || path.contains("..")) {
							skipped++
							continue
						}
						// Stream to disk: this is the only unbounded thing in an archive.
						stagingRoot.mkdirs()
						val target = File.createTempFile("entry-", ".bin", stagingRoot)
						val copied = runCatching { copyCapped(zip, target) }.getOrNull()
						if (copied == null || copied < 0) {
							target.delete()
							skipped++
							continue
						}
						total += copied
						if (total > MAX_TOTAL_BYTES) {
							target.delete()
							return null
						}
						staged = stagingRoot
						files += path to target
					}
					else -> {
						// Metadata: small, so memory is the right place for it.
						val bytes = runCatching { zip.readBytesCapped(MAX_META_BYTES) }.getOrNull()
						if (bytes == null) {
							skipped++
							continue
						}
						total += bytes.size
						if (total > MAX_TOTAL_BYTES) return null
						when {
							name == WorkspaceArchive.MANIFEST_ENTRY ->
								manifest = WorkspaceArchive.decode(bytes)
							name.startsWith(WorkspaceArchive.CONVERSATION_PREFIX) &&
								name.endsWith(".json") ->
								conversations[name] = bytes.decodeToString()
							else -> skipped++
						}
					}
				}
			}
		}
		if (!sawEntry) return null
		return ParsedWorkspaceArchive(manifest, files, conversations, skipped, staged)
	}

	/** Copy one entry to [target]; negative means it was over the per-entry ceiling. */
	private fun copyCapped(zip: ZipInputStream, target: File): Long {
		var written = 0L
		target.outputStream().buffered().use { out ->
			val buffer = ByteArray(64 * 1024)
			while (true) {
				val read = zip.read(buffer)
				if (read <= 0) break
				written += read
				if (written > MAX_ENTRY_BYTES) return -1
				out.write(buffer, 0, read)
			}
		}
		return written
	}

	/** Read at most [cap] bytes without trusting the declared entry size. */
	private fun ZipInputStream.readBytesCapped(cap: Long): ByteArray? {
		val out = java.io.ByteArrayOutputStream()
		val buffer = ByteArray(64 * 1024)
		var total = 0L
		while (true) {
			val read = read(buffer)
			if (read <= 0) break
			total += read
			if (total > cap) return null
			out.write(buffer, 0, read)
		}
		return out.toByteArray()
	}

	/** The bundle inside one conversation entry, or null when it is not one. */
	fun decodeConversation(json: String): ConversationBundle? = ConversationBundleCodec.decode(json)

	/** A short human line for the confirmation dialog. */
	fun describe(archive: ParsedWorkspaceArchive): String {
		val m = archive.manifest ?: return "not a workspace archive"
		return "${m.name} (${m.kind}), ${archive.files.size} files, " +
			"${archive.conversations.size} conversations"
	}
}
