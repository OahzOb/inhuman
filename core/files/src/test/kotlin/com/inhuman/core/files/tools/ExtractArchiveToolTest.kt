package com.inhuman.core.files.tools

import com.inhuman.core.ai.Tool
import com.inhuman.core.ai.ToolResult
import com.inhuman.core.files.SessionWorkspace
import com.inhuman.core.files.WorkspaceLimits
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * `extract_archive`: unpacking a zip that is already in the workspace.
 *
 * ## The properties pinned here
 *
 * - **Confinement is the interface's.** An entry name is attacker-controlled
 *   text; traversal, absolute and drive-qualified names are skipped, and the
 *   sandbox is the backstop behind the cheap name filter.
 * - **All or nothing.** The destination must be new or empty, and a failure
 *   deletes exactly what this call wrote, so a half-extracted tree can never be
 *   mistaken for a complete one.
 * - **The root is refused.** A root `AGENTS.md` becomes the conversation's
 *   standing instruction; an archive is not allowed to reach that path.
 * - **The archive is not a capability.** Bytes go through the ordinary import
 *   rules (per-entry ceiling, quota, file count), and a non-zip file is refused
 *   rather than reported as an empty extraction.
 */
class ExtractArchiveToolTest {

	@get:Rule
	val tmp = TemporaryFolder()

	private lateinit var root: File
	private lateinit var workspace: SessionWorkspace

	@Before
	fun setUp() {
		root = tmp.newFolder("workspace")
		workspace = SessionWorkspace.open(root)
	}

	// --- the ordinary path ----------------------------------------------------

	@Test
	fun `extracts a zip into a new directory and creates parents`() {
		putArchive("downloads/repo.zip", zip("README.md" to "# hi", "src/main.kt" to "fun main() {}"))

		val result = extract("downloads/repo.zip", "repos/repo")

		assertFalse(result.content, result.isError)
		assertTrue(result.content, result.content.contains("Extracted 2 files"))
		assertEquals("# hi", File(root, "repos/repo/README.md").readText())
		assertTrue(File(root, "repos/repo/src/main.kt").isFile)
	}

	@Test
	fun `a repository zip wrapper directory is kept as a directory`() {
		// GitHub archives carry one `repo-branch/` folder; the tool extracts what
		// the archive says rather than guessing which part is the wrapper.
		putArchive("downloads/repo.zip", zip("repo-main/README.md" to "hello"))

		val result = extract("downloads/repo.zip", "repos/repo")

		assertFalse(result.content, result.isError)
		assertTrue(File(root, "repos/repo/repo-main/README.md").isFile)
	}

	@Test
	fun `an empty zip extracts nothing and leaves an empty directory`() {
		// The zip signatures of an empty archive are only the end-of-central-
		// directory record, which must still be recognised as a zip.
		putArchive("downloads/empty.zip", buildZip(emptyList()))

		val result = extract("downloads/empty.zip", "repos/empty")

		assertFalse(result.content, result.isError)
		assertTrue(result.content, result.content.contains("Extracted 0 files"))
		assertTrue(File(root, "repos/empty").isDirectory)
	}

	@Test
	fun `an existing empty destination is accepted`() {
		putArchive("downloads/repo.zip", zip("a.txt" to "a"))
		File(root, "repos/repo").mkdirs()

		val result = extract("downloads/repo.zip", "repos/repo")

		assertFalse(result.content, result.isError)
		assertTrue(File(root, "repos/repo/a.txt").isFile)
	}

	// --- refusals -------------------------------------------------------------

	@Test
	fun `the workspace root is refused`() {
		putArchive("downloads/repo.zip", zip("a.txt" to "a"))

		val result = extract("downloads/repo.zip", ".")

		assertTrue(result.content, result.isError)
		assertTrue(result.content, result.content.contains("root"))
		assertFalse("nothing was extracted", File(root, "a.txt").exists())
	}

	@Test
	fun `a non-empty destination is refused rather than merged`() {
		putArchive("downloads/repo.zip", zip("a.txt" to "archive"))
		File(root, "repos/repo").mkdirs()
		File(root, "repos/repo/a.txt").writeText("user")

		val result = extract("downloads/repo.zip", "repos/repo")

		assertTrue(result.content, result.isError)
		assertTrue(result.content, result.content.contains("not empty"))
		assertEquals("the user's file is untouched", "user", File(root, "repos/repo/a.txt").readText())
	}

	@Test
	fun `a destination that is a file is refused`() {
		putArchive("downloads/repo.zip", zip("a.txt" to "a"))
		File(root, "repos").writeText("not a directory")

		val result = extract("downloads/repo.zip", "repos")

		assertTrue(result.content, result.isError)
		assertTrue(result.content, result.content.contains("not a directory"))
	}

	@Test
	fun `a missing archive is refused`() {
		val result = extract("downloads/missing.zip", "repos/repo")

		assertTrue(result.content, result.isError)
		assertTrue(result.content, result.content.contains("no such file"))
	}

	@Test
	fun `a file that is not a zip is refused`() {
		// `ZipInputStream` treats some short non-zip streams as empty archives;
		// "extracted 0 files" for a renamed text file would be a false success.
		putArchive("downloads/notes.zip", "this is not a zip".toByteArray())

		val result = extract("downloads/notes.zip", "repos/repo")

		assertTrue(result.content, result.isError)
		assertTrue(result.content, result.content.contains("not a zip"))
		assertFalse(File(root, "repos/repo").exists())
	}

	@Test
	fun `a path outside the workspace is refused`() {
		val result = extract("../outside.zip", "repos/repo")

		assertTrue(result.content, result.isError)
	}

	// --- hostile archive contents --------------------------------------------

	@Test
	fun `traversal and absolute names are skipped and nothing lands outside`() {
		putArchive(
			"downloads/evil.zip",
			zip(
				"../evil.txt" to "outside",
				"/abs.txt" to "absolute",
				"C:\\evil.txt" to "drive",
				"ok.txt" to "fine",
			),
		)

		val result = extract("downloads/evil.zip", "repos/evil")

		assertFalse(result.content, result.isError)
		assertEquals("fine", File(root, "repos/evil/ok.txt").readText())
		assertFalse("traversal escaped the workspace", File(tmp.root, "evil.txt").exists())
		assertFalse(File(tmp.root, "abs.txt").exists())
		assertTrue(result.content, result.content.contains("Skipped 3 entries"))
	}

	@Test
	fun `a repeated entry name is written once`() {
		putArchive(
			"downloads/dup.zip",
			patchName(
				buildZip(listOf("dup1.txt" to "one", "dup2.txt" to "two")),
				from = "dup2.txt",
				to = "dup1.txt",
			),
		)

		val result = extract("downloads/dup.zip", "repos/dup")

		assertFalse(result.content, result.isError)
		assertEquals("one", File(root, "repos/dup/dup1.txt").readText())
		assertTrue(result.content, result.content.contains("duplicate"))
	}

	@Test
	fun `an entry over the per-entry ceiling is skipped and the rest extracted`() {
		val small = SessionWorkspace.open(
			File(tmp.root, "small").apply { mkdirs() },
			WorkspaceLimits(maxImportBytes = 4),
		)
		File(small.rootPath(), "downloads").mkdirs()
		File(small.rootPath(), "downloads/repo.zip")
			.writeBytes(zip("big.txt" to "12345", "ok.txt" to "1234"))

		val result = extract("downloads/repo.zip", "repos/repo", ws = small)

		assertFalse(result.content, result.isError)
		assertEquals("1234", File(small.rootPath(), "repos/repo/ok.txt").readText())
		assertFalse(File(small.rootPath(), "repos/repo/big.txt").exists())
		assertTrue(result.content, result.content.contains("larger"))
	}

	@Test
	fun `a quota refusal deletes the partial tree and reports it`() {
		// The archive itself is inside the workspace and already uses more than
		// this tiny ceiling, so the first entry cannot be added.
		val tiny = SessionWorkspace.open(
			File(tmp.root, "tiny").apply { mkdirs() },
			WorkspaceLimits(maxTotalBytes = 8),
		)
		File(tiny.rootPath(), "repo.zip").writeBytes(zip("a.txt" to "hello", "b.txt" to "world"))

		val result = extract("repo.zip", "repos/repo", ws = tiny)

		assertTrue(result.content, result.isError)
		assertTrue(result.content, result.content.contains("nothing was imported"))
		assertFalse("the half-extracted tree is gone", File(tiny.rootPath(), "repos/repo").exists())
	}

	// --- helpers --------------------------------------------------------------

	private fun tool(ws: SessionWorkspace = workspace): Tool =
		FileTools.all(ws, freeSpaceBytes = { 1_000_000_000L })
			.first { it.name == "extract_archive" }

	private fun extract(
		path: String,
		destination: String,
		ws: SessionWorkspace = workspace,
	): ToolResult = runBlocking {
		tool(ws).execute(
			buildJsonObject {
				put("path", JsonPrimitive(path))
				put("destination", JsonPrimitive(destination))
			},
		)
	}

	private fun putArchive(path: String, bytes: ByteArray): File =
		File(root, path).apply {
			parentFile?.mkdirs()
			writeBytes(bytes)
		}

	private fun zip(vararg entries: Pair<String, String>): ByteArray =
		buildZip(entries.map { it.first to it.second })

	private fun buildZip(entries: List<Pair<String, String?>>): ByteArray {
		val out = ByteArrayOutputStream()
		ZipOutputStream(out).use { zip ->
			for ((name, content) in entries) {
				zip.putNextEntry(ZipEntry(name))
				if (content != null) zip.write(content.toByteArray(Charsets.UTF_8))
				zip.closeEntry()
			}
		}
		return out.toByteArray()
	}

	/**
	 * Replace an entry name in both the local header and the central directory.
	 *
	 * `ZipOutputStream` refuses duplicate names, so a duplicate entry is written
	 * under a distinct name and the name is patched afterwards. Binary-safe
	 * through ISO-8859-1, and the two names must be the same length so no
	 * offset in the archive moves.
	 */
	private fun patchName(bytes: ByteArray, from: String, to: String): ByteArray {
		require(from.length == to.length) { "patching must not change lengths" }
		val patched = String(bytes, Charsets.ISO_8859_1).replace(from, to)
		return patched.toByteArray(Charsets.ISO_8859_1)
	}
}
