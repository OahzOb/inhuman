package com.inhuman.core.files.tools

import com.inhuman.core.ai.Tool
import com.inhuman.core.files.SessionWorkspace
import com.inhuman.core.files.WorkspaceArchive
import com.inhuman.core.files.WorkspaceTool
import kotlinx.serialization.json.JsonObject
import java.io.File

/**
 * `extract_archive`: unpack a zip that is already in the workspace.
 *
 * ## Why this tool exists, and why it is not a capability
 *
 * The app can already bring bytes in through two paths: the user's Files import
 * and the agent's `download_url`. Both stop at the archive: `download_url` saves
 * one file, and nothing in the file tools opens it. A repository zip from
 * GitHub is the common case -- one file in `downloads/`, thousands of files
 * wanted -- so the missing piece is unpacking, not fetching.
 *
 * It adds no capability. The archive is already in the workspace (somebody put
 * it there), the bytes land through the ordinary import rules, and the tool
 * takes no URL: it cannot reach the network, run anything, or name a path
 * outside the workspace. Its ceiling is the same workspace quota the model's
 * own writes obey.
 *
 * ## Why the destination must be new and cannot be the root
 *
 * All or nothing: extraction writes into a directory this call created (or an
 * empty one), so a failure can delete exactly what it wrote and leave no partial
 * tree. A non-empty destination is refused rather than merged, because "the user
 * put a file there" and "the archive has a file with that name" cannot both be
 * right and the tool cannot ask which one wins.
 *
 * The root is refused for a sharper reason: a root `AGENTS.md` is pinned as the
 * conversation's standing instruction on its first request, and an archive is
 * attacker-controlled content. Extracting a repository into a subdirectory
 * keeps that path out of the root without relying on the archive being benign.
 *
 * ## What it is not
 *
 * Zip only. `java.util.zip` cannot open tar/7z/rar, and a second decompressor
 * would be a second attacker-facing parser for no product reason -- GitHub and
 * most exporters offer a zip URL. Nothing is executed, nested archives are not
 * opened, and a symlink entry comes back as a regular file (see
 * [WorkspaceArchive] for why that is structural, not a promise).
 */
internal class ExtractArchiveTool(workspace: SessionWorkspace) :
	WorkspaceTool(workspace), Tool {

	override val name = "extract_archive"

	/**
	 * Changes the workspace, so a turn that used it cannot be replayed.
	 */
	override val mutates = true

	override val description =
		"Extract a zip archive that is already in the conversation workspace into a new " +
			"directory. Use it after download_url saves a .zip (for example a repository " +
			"archive) or for a zip the user imported. destination must be a new or empty " +
			"directory and cannot be the workspace root. Zip only -- tar, 7z and rar are " +
			"refused. Entries that would escape, duplicate another entry or exceed the " +
			"per-file limit are skipped and listed; if the workspace quota is reached, " +
			"nothing is extracted. An archive carries no git history, so a repository zip " +
			"has no .git directory."

	override val parameters = mapOf(
		"type" to "object",
		"properties" to mapOf(
			"path" to pathProperty("Zip file to extract, relative to the workspace root."),
			"destination" to pathProperty(
				"Directory to extract into, relative to the workspace root. Must be new or " +
					"empty; cannot be the root.",
			),
		),
		"required" to listOf("path", "destination"),
	)

	override suspend fun execute(arguments: JsonObject) = guard {
		val archive = resolve(arguments.requireString("path")).getOrThrow()
		if (!archive.exists()) throw Refused("no such file: ${workspace.relativize(archive)}")
		if (!archive.isFile) throw Refused("${workspace.relativize(archive)} is not a file")
		// There is deliberately no archive-size check here: the archive is
		// already inside the workspace, so the workspace total has bounded it.
		// What an archive *expands to* is the thing that needs a ceiling, and
		// every entry goes through the import rules for that.
		val ceiling = workspace.limits.maxImportBytes
		if (!looksLikeZip(archive)) {
			throw Refused(
				"${workspace.relativize(archive)} is not a zip archive. extract_archive " +
					"reads zip only; tar, 7z and rar are not supported.",
			)
		}

		val destination = resolve(arguments.requireString("destination")).getOrThrow()
		if (destination.canonicalPath == workspace.rootPath().canonicalPath) {
			throw Refused(
				"refusing to extract into the workspace root; name a new directory " +
					"such as \"repos/name\"",
			)
		}
		if (destination.exists()) {
			if (!destination.isDirectory) {
				throw Refused("${workspace.relativize(destination)} is a file, not a directory")
			}
			if (destination.listFiles().orEmpty().isNotEmpty()) {
				throw Refused(
					"${workspace.relativize(destination)} already exists and is not empty; " +
						"extraction writes into a new or empty directory",
				)
			}
		}
		if (!destination.mkdirs() && !destination.isDirectory) {
			throw Refused("could not create ${workspace.relativize(destination)}")
		}

		val prefix = workspace.relativize(destination)
		if (prefix.isEmpty()) throw Refused("refusing to extract into the workspace root")

		val result = try {
			archive.inputStream().use { input ->
				WorkspaceArchive.importZip(
					workspace = workspace,
					input = input,
					prefix = prefix,
					maxEntryBytes = ceiling,
				)
			}
		} catch (e: Exception) {
			// The directory is ours: it was absent or empty and only this call
			// writes into it, so deleting it cannot take away anything the user
			// had. A half-extracted tree that looks extracted is the failure mode
			// this prevents.
			destination.deleteRecursively()
			throw Refused("the archive could not be read: ${e.message ?: "unknown error"}")
		}

		if (result.failed) {
			destination.deleteRecursively()
			throw Refused(
				"extraction stopped and nothing was imported: ${result.failure ?: "the archive failed"}. " +
					"Free some space or extract a smaller archive.",
			)
		}

		buildString {
			append("Extracted ")
			append(result.files)
			append(if (result.files == 1) " file " else " files ")
			append("(${humanSize(result.bytes)}) from ")
			append(workspace.relativize(archive))
			append(" into ")
			append(workspace.relativize(destination))
			if (result.skipped.isNotEmpty()) {
				appendLine()
				append("Skipped ${result.skipped.size} ")
				append(if (result.skipped.size == 1) "entry" else "entries")
				append(":")
				result.skipped.take(MAX_REPORTED_SKIPS).forEach { reason ->
					appendLine()
					append("  ").append(reason)
				}
				if (result.skipped.size > MAX_REPORTED_SKIPS) {
					appendLine()
					append("  … and ").append(result.skipped.size - MAX_REPORTED_SKIPS).append(" more")
				}
			}
		}
	}

	/**
	 * A cheap zip sniff before opening a stream that claims to be one.
	 *
	 * `ZipInputStream` treats a very short non-zip as an empty archive in some
	 * JDKs, which would report "extracted 0 files" for a text file somebody
	 * renamed to `.zip`. Refusing with a readable reason is the honest answer.
	 */
	private fun looksLikeZip(file: File): Boolean {
		val head = ByteArray(4)
		val read = runCatching {
			file.inputStream().use { input ->
				var filled = 0
				while (filled < head.size) {
					val n = input.read(head, filled, head.size - filled)
					if (n <= 0) break
					filled += n
				}
				filled
			}
		}.getOrDefault(-1)
		if (read < 4) return false
		if (head[0] != 'P'.code.toByte() || head[1] != 'K'.code.toByte()) return false
		val kind = ((head[2].toInt() and 0xff) shl 8) or (head[3].toInt() and 0xff)
		// Local file header, empty-archive (end of central directory) and
		// spanning marker are the three valid first signatures.
		return kind == 0x0304 || kind == 0x0506 || kind == 0x0708
	}

	private companion object {
		/** Most skipped entries a result lists; the rest is a count. */
		const val MAX_REPORTED_SKIPS = 20
	}
}
