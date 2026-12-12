package com.inhuman.core.ai.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The picker must not merely disable SSH when the global switch is off; it must
 * not show the capability at all. That is a UI rule, but it is enforced by this
 * one catalogue list so every picker and the approval table agree.
 */
class ToolCatalogVisibilityTest {

	@Test
	fun sshIsAbsentFromTheVisibleCatalogueWhenDisabled() {
		val visible = ToolCatalog.visible(includeSsh = false).map { it.name }
		ToolCatalog.all.filter { it.remote }.forEach { entry ->
			assertFalse("${entry.name} was visible while disabled", entry.name in visible)
		}
		assertTrue("the ordinary tools disappeared too", "read_file" in visible)
	}

	@Test
	fun sshAppearsOnlyWhenTheGlobalCapabilityIsOn() {
		val visible = ToolCatalog.visible(includeSsh = true).map { it.name }
		ToolCatalog.all.filter { it.remote }.forEach { entry ->
			assertTrue("${entry.name} was not offered after enabling", entry.name in visible)
		}
		assertTrue("the ordinary tools disappeared too", "web_search" in visible)
	}

	@Test
	fun suggestionToolIsAbsentUntilItsGlobalSwitchIsOn() {
		// Same rule as SSH: while the switch is off the row is absent, not
		// greyed. A visible disabled row still advertises the capability.
		val off = ToolCatalog.visible(includeSsh = false).map { it.name }
		assertFalse("suggest_replies" in off)

		val on = ToolCatalog.visible(includeSsh = false, includeSuggestions = true).map { it.name }
		assertTrue("suggest_replies" in on)
	}

	@Test
	fun workspaceToolsAreAbsentWhenTheFenceCheckFailed() {
		val visible = ToolCatalog.visible(
			includeSsh = true,
			includeWorkspaceBound = false,
		).map { it.name }

		ToolCatalog.all.filter { it.workspaceBound }.forEach { entry ->
			assertFalse("${entry.name} was visible after a failed fence check", entry.name in visible)
		}
		// The tools that do not touch the workspace must survive: losing the
		// fence is not a reason to take away the clock or the web.
		assertTrue("read_time" in visible)
		assertTrue("web_search" in visible)
		assertTrue("decide" in visible)
	}

	@Test
	fun recoveringTheFenceOffersTheWorkspaceToolsAgain() {
		val visible = ToolCatalog.visible(
			includeSsh = true,
			includeWorkspaceBound = true,
		).map { it.name }

		assertTrue("read_file" in visible)
		assertTrue("generate_image" in visible)
		assertTrue("ssh_download" in visible)
	}

	@Test
	fun pdfVisionIsAbsentUntilTheHostOffersIt() {
		// A host without the renderer or vision request path must not show a
		// row it cannot execute; the Android pickers pass the flag.
		val without = ToolCatalog.visible(includeSsh = false).map { it.name }
		assertFalse("read_pdf_vision" in without)

		val with = ToolCatalog.visible(includeSsh = false, includePdfVision = true).map { it.name }
		assertTrue("read_pdf_vision" in with)
	}

	@Test
	fun everyWorkspaceDependentToolIsMarked() {
		val marked = ToolCatalog.all.filter { it.workspaceBound }.map { it.name }.toSet()

		listOf(
			"list_files",
			"read_file",
			"write_file",
			"extract_archive",
			"read_pdf_vision",
			"transcribe",
			"audio_info",
			"audio_silences",
			"edit_audio",
			"transcribe_segments",
			"generate_image",
			"generate_video",
			"video_status",
			"speak",
			"ssh_upload",
			"ssh_download",
			"download_url",
		).forEach { assertTrue("$it should be workspace-bound", it in marked) }

		assertFalse("read_time is workspace-free", "read_time" in marked)
		assertFalse("web_fetch is workspace-free", "web_fetch" in marked)
	}

	@Test
	fun downloadToolIsAbsentUntilItsSwitchIsOn() {
		// The global switch is the first gate for the same reason as SSH: while
		// it is off the row does not exist anywhere, so no picker, approval
		// table or gap report advertises a capability the user turned off.
		val off = ToolCatalog.visible(includeSsh = false).map { it.name }
		assertFalse("download_url" in off)

		val on = ToolCatalog.visible(includeSsh = false, includeDownload = true).map { it.name }
		assertTrue("download_url" in on)
		// Enabling one external read must not drag the others in with it.
		assertFalse("ssh_exec" in on)
		assertFalse("bili_search" in on)
	}

	@Test
	fun downloadToolIsOptInAndWritesOnlyTheWorkspace() {
		val entry = ToolCatalog.all.first { it.name == "download_url" }
		assertTrue("a new external path must be chosen, not inherited", entry.optIn)
		assertTrue("it writes a workspace copy", entry.mutates)
		assertTrue("the copy can be rolled back", entry.reversible)
		assertTrue("it needs the workspace to land in", entry.workspaceBound)
		assertFalse("the app pays no third party for it", entry.paid)
		assertFalse("it does not reach a remote machine", entry.remote)
		assertTrue("it belongs to the download capability", entry.gatedByDownload)
	}

	@Test
	fun bilibiliReadToolsAreAbsentUntilTheirSwitchIsOn() {
		// Same rule as SSH and follow-ups: a capability the user has not
		// switched on is absent, not greyed, so a model cannot learn the name
		// from a picker and an approval table has no row to configure.
		val off = ToolCatalog.visible(includeSsh = false).map { it.name }
		ToolCatalog.all.filter { it.gatedByBilibili }.forEach { entry ->
			assertFalse("${entry.name} was visible while its switch was off", entry.name in off)
		}

		val on = ToolCatalog.visible(
			includeSsh = false,
			includeBilibili = true,
			includeBilibiliLogin = true,
		).map { it.name }
		ToolCatalog.all.filter { it.gatedByBilibili }.forEach { entry ->
			assertTrue("${entry.name} was not offered after enabling", entry.name in on)
		}
	}

	@Test
	fun bilibiliReadToolsAreOptInAndNeitherPaidNorRemote() {
		// A new external read must not be inherited by an assistant whose
		// selection is null ("all tools" from before this name existed), and it
		// is not a remote operation: it reads public content, it does not reach
		// another machine the way SSH does.
		val bilibili = ToolCatalog.all.filter { it.gatedByBilibili }
		assertEquals("ten Bilibili read tools", 10, bilibili.size)
		listOf(
			"bili_search",
			"bili_video",
			"bili_comments",
			"bili_article",
			"bili_transcript",
			"bili_up",
			"bili_trending",
			"bili_danmaku",
			"bili_bangumi",
			"bili_live",
		).forEach { name ->
			assertTrue("$name is missing from the catalogue", name in bilibili.map { it.name })
		}
		bilibili.forEach { entry ->
			assertTrue("${entry.name} must be opt-in", entry.optIn)
			assertFalse("${entry.name} must not be paid", entry.paid)
			assertFalse("${entry.name} must not be remote", entry.remote)
			assertFalse("${entry.name} must not mutate", entry.mutates)
			assertFalse("${entry.name} is a read, not a workspace write", entry.workspaceBound)
		}

		assertFalse(ToolCatalog.permits(null, "bili_search"))
		assertFalse(ToolCatalog.permits(emptyList(), "bili_search"))
		assertTrue(ToolCatalog.permits(listOf("bili_search"), "bili_search"))
	}

	@Test
	fun transcriptIsAbsentUntilBothTheSwitchAndTheLoginArePresent() {
		val off = ToolCatalog.visible(includeSsh = false).map { it.name }
		assertFalse("bili_transcript" in off)

		val switchOnly = ToolCatalog.visible(includeSsh = false, includeBilibili = true).map { it.name }
		assertFalse("a login-only tool must not be offered anonymously", "bili_transcript" in switchOnly)
		// The anonymous reads are unaffected by the login state.
		assertTrue("bili_search" in switchOnly)
		assertTrue("bili_up" in switchOnly)
		assertTrue("bili_danmaku" in switchOnly)

		val withLogin = ToolCatalog.visible(
			includeSsh = false,
			includeBilibili = true,
			includeBilibiliLogin = true,
		).map { it.name }
		assertTrue("bili_transcript" in withLogin)
	}

	@Test
	fun tiebaToolsAreAbsentUntilTheSwitchIsOnAndAreOptIn() {
		val off = ToolCatalog.visible(includeSsh = false).map { it.name }
		assertFalse("tieba_forum" in off)
		assertFalse("tieba_thread" in off)

		val on = ToolCatalog.visible(includeSsh = false, includeTieba = true).map { it.name }
		assertTrue("tieba_forum" in on)
		assertTrue("tieba_thread" in on)

		val tieba = ToolCatalog.all.filter { it.gatedByTieba }
		assertEquals(
			setOf("tieba_forum", "tieba_thread"),
			tieba.map { it.name }.toSet(),
		)
		tieba.forEach { entry ->
			assertTrue("${entry.name} must be opt-in", entry.optIn)
			assertFalse("${entry.name} must not be paid", entry.paid)
			assertFalse("${entry.name} must not be remote", entry.remote)
			assertFalse("${entry.name} must not mutate", entry.mutates)
			assertFalse("${entry.name} is a read, not a workspace write", entry.workspaceBound)
		}

		assertFalse("a null selection must not inherit a new external read", ToolCatalog.permits(null, "tieba_forum"))
		assertFalse(ToolCatalog.permits(emptyList(), "tieba_thread"))
		assertTrue(ToolCatalog.permits(listOf("tieba_thread"), "tieba_thread"))
	}
}
