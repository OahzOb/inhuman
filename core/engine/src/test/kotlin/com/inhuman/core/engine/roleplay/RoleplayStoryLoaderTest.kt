package com.inhuman.core.engine.roleplay

import com.inhuman.core.files.SessionWorkspace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Reading a story folder is the user-facing twin of `rp_validate`, so these
 * tests pin the parts a dialog relies on: a card is required, every refusal
 * names the file or field at fault, unknown fields survive as warnings, and a
 * story without a scene is legal. The scan and import cases pin the card
 * list's bounds and the copy-never-reference rule.
 */
class RoleplayStoryLoaderTest {

	@get:Rule
	val tmp = TemporaryFolder()

	private fun workspace(name: String = "workspace"): Pair<SessionWorkspace, File> {
		val root = tmp.newFolder(name)
		return SessionWorkspace.open(root) to root
	}

	private fun story(root: File, folder: String, card: String, scene: String? = null): String {
		val dir = File(root, folder).apply { mkdirs() }
		File(dir, RoleplayStoryFiles.CARD).writeText(card)
		if (scene != null) File(dir, RoleplayStoryFiles.SCENE).writeText(scene)
		return folder
	}

	private val card = """{"name":"Archivist","description":"OLD-CARD","greeting":"You are late."}"""

	@Test
	fun `a folder with a card and a scene loads both`() {
		val (workspace, root) = workspace()
		val folder = story(
			root,
			"rp/archivist",
			card,
			"""{"world":"LEGACY","premise":"a flood"}""",
		)

		val outcome = RoleplayStoryLoader.load(workspace, folder) as StoryOutcome.Ok

		assertEquals("Archivist", outcome.story.card.name)
		assertEquals("LEGACY", outcome.story.scene?.world)
		assertEquals("OLD-CARD", outcome.story.card.description)
		assertTrue(outcome.story.sceneJson.contains("LEGACY"))
		assertTrue(outcome.story.warnings.isEmpty())
	}

	@Test
	fun `a scene file is optional and an absent one becomes an empty scene`() {
		val (workspace, root) = workspace()
		val folder = story(root, "rp/plain", card)

		val outcome = RoleplayStoryLoader.load(workspace, folder) as StoryOutcome.Ok

		assertNull(outcome.story.scene)
		assertEquals("{}", outcome.story.sceneJson)
	}

	@Test
	fun `a card file is required and the refusal names it`() {
		val (workspace, root) = workspace()
		val dir = File(root, "rp/empty").apply { mkdirs() }
		File(dir, RoleplayStoryFiles.SCENE).writeText("""{"world":"w"}""")

		val outcome = RoleplayStoryLoader.load(workspace, "rp/empty")

		assertTrue(outcome is StoryOutcome.Failed)
		assertTrue((outcome as StoryOutcome.Failed).reason.contains("card.json"))
	}

	@Test
	fun `malformed card JSON is invalid and does not echo the input`() {
		val (workspace, root) = workspace()
		val folder = story(root, "rp/bad", """{"description": ["TOP-SECRET"]}""")

		val outcome = RoleplayStoryLoader.load(workspace, folder) as StoryOutcome.Invalid
		val rendered = outcome.issues.joinToString { it.render() }

		assertTrue(
			rendered.contains("not valid JSON") || rendered.contains("JSON type") ||
				rendered.contains("JSON shape"),
		)
		assertTrue(!rendered.contains("TOP-SECRET"))
	}

	@Test
	fun `an over-limit card is invalid and names the field`() {
		val (workspace, root) = workspace()
		val huge = """{"description": "${"x".repeat(RoleplayLimits.DESCRIPTION_MAX + 1)}"}"""
		val folder = story(root, "rp/long", huge)

		val outcome = RoleplayStoryLoader.load(workspace, folder) as StoryOutcome.Invalid

		assertTrue(outcome.issues.any { it.field == "description" && !it.warning })
	}

	@Test
	fun `an unknown card field is a warning but the story loads`() {
		val (workspace, root) = workspace()
		val folder = story(
			root,
			"rp/newer",
			"""{"greeting":"hi","futureField":"kept by the copy"}""",
		)

		val outcome = RoleplayStoryLoader.load(workspace, folder) as StoryOutcome.Ok

		assertTrue(outcome.story.warnings.any { it.field == "futureField" })
		assertTrue(outcome.story.cardJson.contains("futureField"))
	}

	@Test
	fun `a malformed scene file invalidates the story`() {
		val (workspace, root) = workspace()
		val folder = story(root, "rp/badscene", card, """{"world": 3}""")

		val outcome = RoleplayStoryLoader.load(workspace, folder)

		assertTrue(outcome is StoryOutcome.Invalid)
	}

	@Test
	fun `a missing folder fails instead of reading the root`() {
		val (workspace, _) = workspace()

		assertTrue(RoleplayStoryLoader.load(workspace, "rp/nope") is StoryOutcome.Failed)
	}

	@Test
	fun `scan finds stories at the root and in nested groups`() {
		val (workspace, root) = workspace()
		story(root, "rp/archivist", card)
		story(root, "rp/rain/bar", """{"name":"Bartender"}""")
		File(root, "rp/notes").mkdirs()
		File(root, "rp/readme.txt").writeText("not a folder")

		val scan = RoleplayStoryLoader.scan(workspace)

		assertEquals(listOf("rp/archivist", "rp/rain/bar"), scan.entries.map { it.folder }.sorted())
		assertTrue(scan.entries.all { it.usable })
		assertEquals("Bartender", scan.entries.single { it.folder == "rp/rain/bar" }.name)
		assertTrue(!scan.truncated)
	}

	@Test
	fun `scan reports a broken story instead of hiding the folder`() {
		val (workspace, root) = workspace()
		story(root, "rp/broken", """{"description": ["nope"]}""")
		File(root, "rp/nocards").mkdirs()

		val scan = RoleplayStoryLoader.scan(workspace)

		val entry = scan.entries.single()
		assertEquals("rp/broken", entry.folder)
		assertTrue(!entry.usable)
		assertTrue(entry.issues.any { !it.warning })
		assertEquals("broken", entry.name)
	}

	@Test
	fun `scan does not descend into a folder that is itself a story`() {
		val (workspace, root) = workspace()
		story(root, "rp/archivist", card)
		story(root, "rp/archivist/extra", """{"name":"Nested"}""")

		val scan = RoleplayStoryLoader.scan(workspace)

		assertEquals(listOf("rp/archivist"), scan.entries.map { it.folder })
	}

	@Test
	fun `an absent story root is an empty scan, not an error`() {
		val (workspace, _) = workspace()

		val scan = RoleplayStoryLoader.scan(workspace)

		assertTrue(scan.entries.isEmpty())
		assertTrue(!scan.truncated)
	}

	@Test
	fun `scan reports truncation when a bound cuts the walk short`() {
		val (workspace, root) = workspace()
		story(root, "rp/group/one", card)
		File(root, "rp/other").mkdirs()

		val scan = RoleplayStoryLoader.scan(workspace, maxFolders = 1)

		assertTrue(scan.truncated)
		assertTrue(scan.entries.isEmpty())
	}

	@Test
	fun `story count is capped and says so`() {
		val (workspace, root) = workspace()
		story(root, "rp/one", """{"name":"One"}""")
		story(root, "rp/two", """{"name":"Two"}""")

		val scan = RoleplayStoryLoader.scan(workspace, maxStories = 1)

		assertEquals(1, scan.entries.size)
		assertTrue(scan.truncated)
	}

	@Test
	fun `import copies the card and scene and leaves the source alone`() {
		val (source, sourceRoot) = workspace("source")
		val (target, targetRoot) = workspace("target")
		story(sourceRoot, "rp/archivist", card, """{"world":"LEGACY"}""")
		File(sourceRoot, "rp/archivist/notes.md").writeText("not a story file")

		val result = RoleplayStoryLoader.importStory(source, "rp/archivist", target)

		val ok = result as StoryImport.Ok
		assertEquals("rp/archivist", ok.folder)
		assertEquals(listOf("card.json", "scene.json"), ok.files)
		assertNull(ok.sceneSkipped)
		assertTrue(File(targetRoot, "rp/archivist/card.json").isFile)
		assertTrue(File(targetRoot, "rp/archivist/scene.json").isFile)
		assertTrue(!File(targetRoot, "rp/archivist/notes.md").exists())
		assertTrue(File(sourceRoot, "rp/archivist/card.json").isFile)
		val loaded = RoleplayStoryLoader.load(target, "rp/archivist") as StoryOutcome.Ok
		assertEquals("Archivist", loaded.story.card.name)
		assertEquals("LEGACY", loaded.story.scene?.world)
	}

	@Test
	fun `a second import gets a new folder instead of overwriting`() {
		val (source, sourceRoot) = workspace("source")
		val (target, targetRoot) = workspace("target")
		story(sourceRoot, "rp/archivist", card)

		RoleplayStoryLoader.importStory(source, "rp/archivist", target)
		val result = RoleplayStoryLoader.importStory(source, "rp/archivist", target)

		assertEquals("rp/archivist (2)", (result as StoryImport.Ok).folder)
		assertTrue(File(targetRoot, "rp/archivist (2)/card.json").isFile)
		assertTrue(File(targetRoot, "rp/archivist/card.json").isFile)
	}

	@Test
	fun `importing a folder without a card fails`() {
		val (source, sourceRoot) = workspace("source")
		val (target, _) = workspace("target")
		File(sourceRoot, "rp/empty").mkdirs()

		val result = RoleplayStoryLoader.importStory(source, "rp/empty", target)

		assertTrue(result is StoryImport.Failed)
		assertTrue((result as StoryImport.Failed).reason.contains("card.json"))
	}

	@Test
	fun `import carries the card's pictures and rewrites their paths`() {
		val (source, sourceRoot) = workspace("source")
		val (target, targetRoot) = workspace("target")
		File(sourceRoot, "rp/cards/archivist").mkdirs()
		File(sourceRoot, "rp/cards/archivist/avatar.png").writeBytes(png())
		File(sourceRoot, "rp/cards/archivist/one.jpg").writeBytes(jpeg())
		story(
			sourceRoot,
			"rp/archivist",
			"""{"name":"Archivist","avatar":"rp/cards/archivist/avatar.png",""" +
				""""gallery":["rp/cards/archivist/one.jpg"]}""",
		)

		val ok = RoleplayStoryLoader.importStory(source, "rp/archivist", target) as StoryImport.Ok

		assertEquals(2, ok.imagesCopied)
		assertTrue(ok.imagesSkipped.isEmpty())
		assertTrue(File(targetRoot, "rp/archivist/assets/avatar.png").isFile)
		assertTrue(File(targetRoot, "rp/archivist/assets/one.jpg").isFile)
		val loaded = RoleplayStoryLoader.load(target, "rp/archivist") as StoryOutcome.Ok
		assertEquals("rp/archivist/assets/avatar.png", loaded.story.card.avatar)
		assertEquals(
			listOf("rp/archivist/assets/one.jpg"),
			loaded.story.card.gallery,
		)
		// The source is a copy source, not a move: its files are still there.
		assertTrue(File(sourceRoot, "rp/cards/archivist/avatar.png").isFile)
	}

	@Test
	fun `a missing picture is dropped from the copied card and reported`() {
		val (source, sourceRoot) = workspace("source")
		val (target, targetRoot) = workspace("target")
		story(
			sourceRoot,
			"rp/archivist",
			"""{"name":"Archivist","gallery":["rp/cards/archivist/gone.png"]}""",
		)

		val ok = RoleplayStoryLoader.importStory(source, "rp/archivist", target) as StoryImport.Ok

		assertEquals(0, ok.imagesCopied)
		assertEquals(listOf("rp/cards/archivist/gone.png"), ok.imagesSkipped)
		assertTrue(File(targetRoot, "rp/archivist/card.json").isFile)
		val loaded = RoleplayStoryLoader.load(target, "rp/archivist") as StoryOutcome.Ok
		assertTrue(loaded.story.card.gallery.isEmpty())
	}

	private fun png(): ByteArray = byteArrayOf(
		0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
	) + ByteArray(8)

	private fun jpeg(): ByteArray = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()) + ByteArray(8)
}
