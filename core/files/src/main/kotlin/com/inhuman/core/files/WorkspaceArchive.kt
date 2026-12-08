package com.inhuman.core.files

import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipInputStream

/**
 * Extracting a zip into a workspace: the one implementation.
 *
 * ## Why one function serves both callers
 *
 * Two things unzip into a workspace: the user's archive import
 * ([WorkspaceZip.importInto]) and the agent's `extract_archive` tool. They face
 * exactly the same hostile input -- an entry name is attacker-controlled text,
 * an entry can claim any size, and an archive can carry more entries than the
 * workspace has room for -- so they share this loop rather than two
 * implementations that drift. The only difference is [prefix]: the tool writes
 * under a destination directory, the user's import writes at the root.
 *
 * The bytes still go through [WorkspaceTransfer.import], so the per-file
 * ceiling, the workspace quota, the file-count ceiling, the free-space reserve
 * and the atomic staging-file replacement are the ordinary import rules. A
 * second write path here would be a second set of those rules.
 *
 * ## Why the name check is not the boundary
 *
 * [checkName] is the cheap filter that turns a zip full of bad names into a
 * list of skips instead of a run of resolved-path failures.
 * [SessionWorkspace.resolve], through `WorkspaceTransfer`, is still what decides
 * where bytes can land: an entry that survives this check is resolved again
 * before anything is written.
 *
 * ## What an archive cannot do here
 *
 * `java.util.zip` does not expose a Unix mode, so a symlink entry is written as
 * a regular file containing the target path -- nothing on this path can create
 * a symlink, junction or device node. Nested archives are not opened, and
 * nothing extracted is executed.
 */
internal object WorkspaceArchive {

	/** Most file entries one archive may carry; beyond this the import stops. */
	const val MAX_ENTRIES = 2_000

	/** What an entry name was normalised to, or why it was refused. */
	internal sealed interface NameCheck {
		data class Accepted(val name: String) : NameCheck
		data class Rejected(val reason: String) : NameCheck
	}

	/**
	 * Normalise and validate an entry name before it reaches the workspace.
	 *
	 * This is the cheap check, not the security boundary: `resolve` still
	 * decides where a file lands. It exists so a zip full of bad names produces
	 * a list of skips instead of a run of resolved-path failures.
	 */
	internal fun checkName(raw: String): NameCheck {
		if (raw.isEmpty()) return NameCheck.Rejected("empty name")
		val name = raw.replace('\\', '/')
		if (name.startsWith('/')) return NameCheck.Rejected("absolute path")
		if (name.indexOf('\u0000') >= 0) return NameCheck.Rejected("name contains a null byte")
		// A drive-qualified name (`C:...`) is not workspace-relative, and on
		// Windows it would resolve outside the root.
		if (name.length >= 2 && name[1] == ':' && name[0].isLetter()) {
			return NameCheck.Rejected("absolute path")
		}
		val parts = name.split('/')
		if (parts.any { it == "." || it == ".." }) {
			return NameCheck.Rejected("'.' or '..' in the path")
		}
		val cleaned = parts.filter { it.isNotEmpty() }.joinToString("/")
		if (cleaned.isEmpty()) return NameCheck.Rejected("empty name")
		return NameCheck.Accepted(cleaned)
	}

	/**
	 * Read [input] as a zip and write its file entries under [prefix].
	 *
	 * @param prefix workspace-relative directory every entry lands under, or
	 *   empty for the workspace root. The caller has already resolved and
	 *   validated it; this only joins names.
	 * @param maxEntryBytes per-file ceiling. An entry over it is skipped and the
	 *   rest of the archive continues; quota and free-space refusals stop the
	 *   whole import, and [WorkspaceZip.ImportResult.failed] says so.
	 * @param maxEntries most file entries to read. A directory entry does not
	 *   count: it writes nothing.
	 */
	internal fun importZip(
		workspace: SessionWorkspace,
		input: InputStream,
		prefix: String = "",
		maxEntryBytes: Long = workspace.limits.maxImportBytes,
		maxEntries: Int = MAX_ENTRIES,
	): WorkspaceZip.ImportResult {
		val transfer = WorkspaceTransfer(workspace)
		// One walk for the whole archive instead of one per entry: extracting a
		// repository zip is thousands of files, and each import would otherwise
		// re-walk the workspace it is itself growing. See `WorkspaceTransfer.Batch`.
		val batch = WorkspaceTransfer.Batch(workspace)
		val skipped = ArrayList<String>()
		var files = 0
		var bytes = 0L
		var fileEntries = 0
		val seen = HashSet<String>()
		val zip = ZipInputStream(BufferedInputStream(input))
		try {
			while (true) {
				val entry = zip.nextEntry ?: break
				val raw = entry.name.orEmpty()
				// Zip marks directories with a trailing separator. Windows-built
				// archives can use '\' instead, and either way there is no file
				// to write -- parent directories are created by the import. A
				// directory is not content that failed to arrive, so it is not
				// reported as a skipped entry: `skipped` means something the
				// archive carried did not make it.
				if (entry.isDirectory || raw.endsWith('/') || raw.endsWith('\\')) {
					continue
				}
				fileEntries++
				if (fileEntries > maxEntries) {
					return WorkspaceZip.ImportResult(
						files = files,
						bytes = bytes,
						skipped = skipped,
						failed = true,
						failure = "the zip contains more than $maxEntries file entries",
					)
				}

				val checked = checkName(raw)
				if (checked is NameCheck.Rejected) {
					skipped += "${display(raw)}: ${checked.reason}"
					continue
				}
				val name = (checked as NameCheck.Accepted).name
				val destination = if (prefix.isEmpty()) name else "$prefix/$name"
				if (!seen.add(destination)) {
					skipped += "$raw: duplicate name"
					continue
				}
				when (val resolution = workspace.resolve(destination)) {
					is SessionWorkspace.Resolution.Rejected -> {
						skipped += "$raw: ${resolution.reason}"
						continue
					}
					is SessionWorkspace.Resolution.Ok -> Unit
				}
				// -1 means the local header defers the size to a data
				// descriptor, which is the common case for a deflated entry;
				// the streaming check inside WorkspaceTransfer is what catches
				// those.
				if (entry.size > maxEntryBytes) {
					skipped += "$raw: file is larger than the $maxEntryBytes-byte limit"
					continue
				}
				val outcome = transfer.import(
					destinationPath = destination,
					maxBytes = maxEntryBytes,
					batch = batch,
				) { EntryStream(zip) }
				when (outcome) {
					is WorkspaceTransfer.Outcome.Ok -> {
						files++
						bytes += outcome.bytes
					}
					is WorkspaceTransfer.Outcome.Failed -> {
						val reason = outcome.reason
						when {
							isQuotaRefusal(reason) ->
								return WorkspaceZip.ImportResult(files, bytes, skipped, true, reason)
							isPerFileLimit(reason) ->
								skipped += "$raw: $reason"
							else ->
								return WorkspaceZip.ImportResult(files, bytes, skipped, true, reason)
						}
					}
				}
			}
		} catch (e: IOException) {
			// A corrupt or truncated archive is not a normal end of input: the
			// caller has to know the import stopped rather than finishing.
			return WorkspaceZip.ImportResult(
				files = files,
				bytes = bytes,
				skipped = skipped,
				failed = true,
				failure = e.message ?: "the zip could not be read",
			)
		} finally {
			// Closing the ZipInputStream closes the caller's stream; that is
			// stated in the caller's KDoc, and a close failure must not mask a
			// result that was already decided.
			runCatching { zip.close() }
		}
		return WorkspaceZip.ImportResult(files = files, bytes = bytes, skipped = skipped, failed = false)
	}

	private fun display(name: String): String = if (name.isEmpty()) "(empty name)" else name

	/**
	 * The current entry's bytes, without letting the importer close the archive.
	 *
	 * `WorkspaceTransfer.import` closes the stream it is given (`use`), which is
	 * correct for a one-file import and wrong here: the same [ZipInputStream]
	 * carries every later entry.
	 */
	private class EntryStream(private val zip: ZipInputStream) : InputStream() {
		override fun read(): Int = zip.read()

		override fun read(b: ByteArray, off: Int, len: Int): Int = zip.read(b, off, len)

		override fun close() = Unit
	}

	// The strings come from `WorkspaceTransfer` / `SessionWorkspace.quotaRefusal`
	// in this same module. If the wording ever changes, the fallback is "stop
	// and report", never "pretend it worked".
	private fun isQuotaRefusal(reason: String): Boolean =
		reason.startsWith("workspace is full:") ||
			reason.contains("-file limit") ||
			reason.startsWith("not enough free space:")

	private fun isPerFileLimit(reason: String): Boolean =
		reason.startsWith("file is larger than the")
}
