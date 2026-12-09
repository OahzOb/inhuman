package com.inhuman.ui.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.File
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Reading a workspace archive back.
 *
 * The archive is written by `WorkspaceZip.write(prefix = "files/", extra = …)`,
 * so what matters here is the *reader's* contract: the manifest is found, file
 * entries lose their `files/` prefix, conversation entries are kept as JSON for
 * the bundle codec, and an entry that tries to leave the workspace is refused
 * rather than stored under a traversing name.
 */
class WorkspaceArchiveReaderTest {

	/** A fresh directory for the streamed bodies. */
	private fun staging(): File =
		java.nio.file.Files.createTempDirectory("iwsk-test").toFile()

	private fun zip(entries: List<Pair<String, ByteArray>>): ByteArray {
		val out = ByteArrayOutputStream()
		ZipOutputStream(out).use { zip ->
			for ((name, bytes) in entries) {
				zip.putNextEntry(ZipEntry(name))
				zip.write(bytes)
				zip.closeEntry()
			}
		}
		return out.toByteArray()
	}

	private val manifest = WorkspaceManifest(
		name = "工坊",
		kind = "permanent",
		exportedAt = 1_765_000_000_000,
		appVersion = "0.56.9 (127)",
		conversations = listOf(
			WorkspaceManifest.Conversation(
				id = "c1",
				title = "会话",
				messages = 3,
				entry = WorkspaceArchive.conversationEntry("c1"),
			),
		),
	)

	@Test
	fun `a manifest, its files and its conversations come back`() {
		val bytes = zip(
			listOf(
				WorkspaceArchive.MANIFEST_ENTRY to WorkspaceArchive.encode(manifest),
				"files/rp/story/card.json" to "{}".toByteArray(),
				"files/note.md" to "# hi".toByteArray(),
				WorkspaceArchive.conversationEntry("c1") to "{\"title\":\"会话\"}".toByteArray(),
			),
		)
		val staging = staging()
		val archive = WorkspaceArchiveReader.read(bytes.inputStream(), staging)
		assertNotNull(archive)
		assertEquals("工坊", archive!!.manifest?.name)
		assertEquals(
			listOf("rp/story/card.json", "note.md"),
			archive.files.map { it.first },
		)
		assertEquals(1, archive.conversations.size)
		assertTrue(archive.conversations.containsKey(WorkspaceArchive.conversationEntry("c1")))
		assertEquals(0, archive.skipped)
	}

	@Test
	fun `a path that tries to leave the workspace is refused`() {
		val bytes = zip(
			listOf(
				WorkspaceArchive.MANIFEST_ENTRY to WorkspaceArchive.encode(manifest),
				"files/../../escape.txt" to "x".toByteArray(),
				"files/ok.txt" to "x".toByteArray(),
			),
		)
		val staging = staging()
		val archive = WorkspaceArchiveReader.read(bytes.inputStream(), staging)!!
		assertEquals(listOf("ok.txt"), archive.files.map { it.first })
		assertEquals(1, archive.skipped)
	}

	@Test
	fun `a conversation bundle is not an archive`() {
		val bytes = zip(listOf("bundle.json" to "{}".toByteArray()))
		val staging = staging()
		val archive = WorkspaceArchiveReader.read(bytes.inputStream(), staging)
		assertNotNull(archive)
		assertFalse(archive!!.hasManifest)
		assertNull(archive.manifest)
	}

	@Test
	fun `rubbish is not an archive`() {
		val staging = staging()
		assertNull(WorkspaceArchiveReader.read("not a zip".toByteArray().inputStream(), staging))
		staging.deleteRecursively()
	}
}
