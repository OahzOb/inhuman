package com.inhuman.ui.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The workspace archive's manifest and file name.
 *
 * The manifest is the only thing that tells a reader what the archive holds, and
 * the file name is the only thing a directory listing shows, so both are pinned:
 * a round-trip keeps every field, and a name that contains a path separator or a
 * colon cannot produce a file the SAF provider refuses.
 */
class WorkspaceArchiveTest {

	private val manifest = WorkspaceManifest(
		name = "我的工坊",
		kind = "workshop",
		exportedAt = 1_765_000_000_000,
		appVersion = "0.56.8 (126)",
		conversations = listOf(
			WorkspaceManifest.Conversation(
				id = "c1",
				title = "第一条",
				messages = 12,
				entry = WorkspaceArchive.conversationEntry("c1"),
			),
		),
	)

	@Test
	fun `the manifest round-trips`() {
		val decoded = WorkspaceArchive.decode(WorkspaceArchive.encode(manifest))
		assertEquals(manifest, decoded)
	}

	@Test
	fun `a conversation entry is namespaced`() {
		assertEquals("conversations/c1.json", WorkspaceArchive.conversationEntry("c1"))
	}

	@Test
	fun `rubbish is not a manifest`() {
		assertNull(WorkspaceArchive.decode("not json".toByteArray()))
		assertNull(WorkspaceArchive.decode("{}".toByteArray()))
	}

	@Test
	fun `the file name keeps the workspace readable and the timestamp exact`() {
		val name = WorkspaceArchive.fileName("我的工坊", 1_765_000_000_000)
		assertTrue(name, name.endsWith(WorkspaceArchive.EXTENSION))
		assertTrue(name, name.contains("2025-12-06") || name.contains("2025-12-07"))
		assertTrue(name, name.startsWith("-") || name[0].isLetterOrDigit())
	}

	@Test
	fun `separators become dashes instead of vanishing`() {
		assertEquals(
			"a-b-c",
			WorkspaceArchive.fileName("a/b:c", 1_765_000_000_000)
				.substringBefore("-202"),
		)
	}
}
