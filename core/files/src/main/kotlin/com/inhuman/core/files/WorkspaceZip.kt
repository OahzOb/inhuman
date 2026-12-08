package com.inhuman.core.files

import java.io.BufferedOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Writes a workspace as a plain, unencrypted zip.
 *
 * ## Why this is not a backup
 *
 * The backup is an encrypted database plus workspaces, for moving to another
 * install. This is an export: no database, no key material, no manifest, just
 * the files the user can already see in Files. Calling it a backup would invite
 * someone to delete the only copy of their data and trust it.
 *
 * ## Why the walk is not `File.walkTopDown()`
 *
 * A zip must not contain bytes from outside the workspace. The workspace's
 * tools refuse symlinks, but a user or another app can create one, and a
 * Windows junction is neither a symlink to `Files.isSymbolicLink` nor resolved
 * by `File.canonicalFile` (see `07-gotchas.md` B29). Every entry is therefore
 * checked with `toRealPath()` against the real root before it is added; a link
 * that points outside is skipped rather than followed, and the result says how
 * many entries were skipped.
 *
 * ## What it does not do
 *
 * It does not preserve timestamps, permissions or empty directories' metadata;
 * zip is a transport for the bytes. It does not compress beyond the default
 * deflate level, and it does not impose a second quota -- the workspace already
 * has one, and an export that refuses halfway is worse than a large file.
 */
object WorkspaceZip {

	/**
	 * What was written.
	 *
	 * [skipped] counts entries that could not be read or whose real path left
	 * the workspace. A non-zero value is disclosed to the user; silently
	 * dropping a file is how an export looks complete when it is not.
	 */
	data class Result(val files: Int, val bytes: Long, val skipped: Int)

	/**
	 * [prefix] puts every workspace entry under a directory (a workspace archive
	 * keeps its files under `files/`), and [extra] writes additional entries
	 * beside them (a manifest, one JSON per conversation). Both default to "no",
	 * so an ordinary workspace export is byte-for-byte what it always was.
	 */
	fun write(
		workspace: SessionWorkspace,
		output: OutputStream,
		prefix: String = "",
		extra: List<Pair<String, ByteArray>> = emptyList(),
	): Result {
		val root = workspace.rootPath().toPath()
		val realRoot = root.toRealPath()
		val entries = ArrayList<Entry>()
		// A junction can point back at the root or at a directory already
		// visited; walking it again would either loop or write the same bytes
		// twice under two names. The real path is the identity, so it is what
		// decides whether a directory has been seen.
		val visitedDirectories = HashSet<Path>().apply { add(realRoot) }
		var skipped = 0

		Files.walkFileTree(
			root,
			object : SimpleFileVisitor<Path>() {
				override fun preVisitDirectory(
					dir: Path,
					attrs: BasicFileAttributes,
				): FileVisitResult {
					if (dir == root) return FileVisitResult.CONTINUE
					val real = realInside(dir, realRoot)
					if (Files.isSymbolicLink(dir) || real == null || !visitedDirectories.add(real)) {
						skipped++
						return FileVisitResult.SKIP_SUBTREE
					}
					entries += Entry(
						name = relativeName(root, dir),
						path = dir,
						directory = true,
					)
					return FileVisitResult.CONTINUE
				}

				override fun visitFile(
					file: Path,
					attrs: BasicFileAttributes,
				): FileVisitResult {
					if (!attrs.isRegularFile || Files.isSymbolicLink(file) ||
						realInside(file, realRoot) == null
					) {
						skipped++
						return FileVisitResult.CONTINUE
					}
					entries += Entry(
						name = relativeName(root, file),
						path = file,
						directory = false,
					)
					return FileVisitResult.CONTINUE
				}

				override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult {
					skipped++
					return FileVisitResult.CONTINUE
				}
			},
		)

		var files = 0
		var bytes = 0L
		// Closing the ZipOutputStream closes `output`; the caller opened it for
		// exactly this one write, and a half-closed stream is not useful to it.
		ZipOutputStream(BufferedOutputStream(output)).use { zip ->
			// Extras first (a manifest, one JSON per conversation): they are what
			// makes the archive self-describing, so a reader that stops at the
			// first entry still knows what it has.
			for ((name, data) in extra) {
				zip.putNextEntry(ZipEntry(name))
				zip.write(data)
				zip.closeEntry()
				files++
				bytes += data.size
			}
			for (entry in entries.sortedBy { it.name }) {
				if (entry.directory) {
					zip.putNextEntry(ZipEntry(prefix + entry.name + "/"))
					zip.closeEntry()
					continue
				}
				// A file with an empty relative name cannot happen for a child
				// of the root, but writing an empty zip entry would be a
				// malformed archive rather than a harmless no-op.
				if (entry.name.isEmpty()) {
					skipped++
					continue
				}
				zip.putNextEntry(ZipEntry(prefix + entry.name))
				Files.newInputStream(entry.path).use { input ->
					bytes += input.copyTo(zip, 64 * 1024)
				}
				zip.closeEntry()
				files++
			}
		}
		return Result(files = files, bytes = bytes, skipped = skipped)
	}

	/**
	 * What an import from a zip did.
	 *
	 * [skipped] names every entry that was not written, with a short reason: a
	 * directory entry, an unsafe name, a duplicate, or a file over the
	 * per-file ceiling. [failed] means the import stopped early -- quota, free
	 * space, IO or a corrupt archive -- and whatever was written before that
	 * point is kept and counted. A partial import must not look complete.
	 */
	data class ImportResult(
		val files: Int,
		val bytes: Long,
		val skipped: List<String>,
		val failed: Boolean,
		val failure: String? = null,
	)

	/**
	 * Import the files of a zip into an existing workspace.
	 *
	 * ## Why this is only a wrapper
	 *
	 * The loop lives in `WorkspaceArchive.importZip`, shared with the agent's
	 * `extract_archive` tool: an entry name is the same attacker-controlled
	 * text in both callers, and two implementations would be two sets of rules.
	 * The per-entry ceiling is `maxImportBytes` -- an archive is user material,
	 * not model-authored text, so it belongs to the import size class rather
	 * than the 4 MiB write class.
	 *
	 * ## What it reuses
	 *
	 * Every entry is written through [WorkspaceTransfer.import], so the
	 * per-file ceiling, the workspace quota, the free-space reserve, the atomic
	 * temporary-file replacement and the "replace an existing target" rule are
	 * the ones the rest of the app uses. A second write path would be a second
	 * set of those rules, and the day one changed the other would silently
	 * differ.
	 *
	 * ## What it refuses
	 *
	 * Entry names are normalised (`\` to `/`) and checked before anything is
	 * written: empty names, absolute paths, `.`/`..` segments, a Windows drive
	 * prefix and directory entries are skipped with a reason. A name that
	 * survives this check is still resolved through [SessionWorkspace.resolve]
	 * before it is written, so the sandbox is the backstop rather than this
	 * check alone.
	 *
	 * A name that appears twice is written once: the first occurrence claims
	 * it and later ones are reported as skipped rather than silently
	 * overwriting the earlier bytes.
	 *
	 * ## When it stops
	 *
	 * Quota, free-space, IO and corrupt-archive failures stop the import:
	 * continuing cannot succeed, and the result says so. A per-file ceiling
	 * refusal is entry-level -- the rest of the archive can still be imported,
	 * so that entry is skipped instead. At most
	 * [WorkspaceArchive.MAX_ENTRIES] file entries are read; beyond that the
	 * import stops.
	 *
	 * The [InputStream] is consumed and closed; the caller hands over a stream
	 * it no longer needs (the same contract as [write] and its output).
	 */
	fun importInto(workspace: SessionWorkspace, input: InputStream): ImportResult =
		WorkspaceArchive.importZip(
			workspace = workspace,
			input = input,
			maxEntryBytes = workspace.limits.maxImportBytes,
		)

	private fun relativeName(root: Path, path: Path): String =
		root.relativize(path).toString().replace('\\', '/')

	/**
	 * The real path if it is inside the workspace, or null.
	 *
	 * This is the one check that follows a Windows junction, which neither
	 * `Files.isSymbolicLink` nor `File.canonicalFile` does. Returning the real
	 * path as well lets the caller use it as the directory's identity.
	 */
	private fun realInside(path: Path, realRoot: Path): Path? = try {
		val real = path.toRealPath()
		if (real == realRoot || real.startsWith(realRoot)) real else null
	} catch (_: IOException) {
		null
	}

	private data class Entry(
		val name: String,
		val path: Path,
		val directory: Boolean,
	)
}
