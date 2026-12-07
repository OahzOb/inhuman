package com.inhuman.core.engine.roleplay

import com.inhuman.core.files.SessionWorkspace
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The built-in example stories are shipped reference material, so this test is
 * their release gate: every fixture must pass the same validator the app and
 * `rp_validate` use, and the set as a whole must actually teach the vocabulary.
 *
 * The coverage half is deliberately about *authored* values: it reads the raw
 * `stage` object instead of the normalized one, because normalization fills
 * every axis with its default and would make "the example shows this axis" true
 * for an example that never set it. Adding a stage axis, a status field kind or
 * an opening kind without teaching it therefore fails here, not in a document
 * nobody re-reads.
 */
class BuiltinStoriesTest {

	@get:Rule
	val tmp = TemporaryFolder()

	private val json = Json { ignoreUnknownKeys = true }

	private fun workspace(name: String = "workspace"): Pair<SessionWorkspace, File> {
		val root = tmp.newFolder(name)
		return SessionWorkspace.open(root) to root
	}

	private fun rawStage(story: BuiltinStory): JsonObject? {
		val scene = story.sceneJson ?: return null
		val root = json.parseToJsonElement(scene) as? JsonObject ?: return null
		return root["stage"] as? JsonObject
	}

	private fun axisValues(stories: List<BuiltinStory>, axis: String): Set<String> =
		stories.mapNotNull { rawStage(it) }
			.mapNotNull { stage -> (stage[axis] as? JsonPrimitive)?.contentOrNull?.trim() }
			.filter { it.isNotEmpty() }
			.toSet()

	private fun documentedKinds(state: SceneState?): Set<String> =
		buildSet {
			state?.scene?.forEach { add(it.kind) }
			state?.people?.forEach { person -> person.fields.forEach { add(it.kind) } }
		}

	@Test
	fun `every example passes the validator the app and rp_validate use`() {
		BuiltinStories.all.forEach { story ->
			val card = RoleplayValidator.validateCard(story.cardJson)
			assertTrue(
				"${story.slug} card.json: ${card.render("card.json")}",
				card.ok,
			)
			val sceneJson = story.sceneJson ?: return@forEach
			val scene = RoleplayValidator.validateScene(sceneJson)
			assertTrue(
				"${story.slug} scene.json: ${scene.render("scene.json")}",
				scene.ok,
			)
		}
	}

	@Test
	fun `the shelf is distinct, addressable and decodable`() {
		val stories = BuiltinStories.all
		assertTrue("the shelf should teach more than a couple of pairings", stories.size >= 8)
		assertEquals(stories.size, stories.map { it.slug }.distinct().size)
		stories.forEach { story ->
			assertTrue("slug ${story.slug}", story.slug.matches(Regex("^[a-z0-9][a-z0-9-]*$")))
			assertTrue("${story.slug} needs a title", story.title.isNotBlank())
			assertTrue("${story.slug} needs a lesson", story.lesson.isNotBlank())
			assertFalse("${story.slug} decoded to a blank card", story.card.isBlank)
			assertEquals(
				"${story.slug} scene presence and scene.json must agree",
				story.sceneJson == null,
				story.scene == null,
			)
			story.scene?.let { assertTrue("${story.slug} has no story text", it.hasSetting) }
		}
		assertEquals(BuiltinStories.slugs, stories.map { it.slug })
		stories.forEach { assertEquals(it, BuiltinStories.bySlug(it.slug)) }
		assertNull(BuiltinStories.bySlug("no-such-example"))
		assertNull(BuiltinStories.bySlug(null))
	}

	@Test
	fun `no example ships the closed group-chat roster`() {
		assertTrue(
			BuiltinStories.all.none { story ->
				!story.scene?.cast.isNullOrEmpty()
			},
		)
	}

	@Test
	fun `every card field is demonstrated somewhere`() {
		val cards = BuiltinStories.all.map { it.card }
		assertTrue(cards.any { it.name.isNotBlank() })
		assertTrue(cards.any { it.description.isNotBlank() })
		assertTrue(cards.any { it.personality.isNotBlank() })
		assertTrue(cards.any { it.scenario.isNotBlank() })
		assertTrue(cards.any { it.greeting.isNotBlank() })
		assertTrue(cards.any { it.exampleDialogue.isNotBlank() })
		assertTrue(cards.any { it.boundaries.isNotBlank() })
		assertTrue(cards.any { it.authorNote.isNotBlank() })
		assertTrue(cards.any { it.temperature != null })
		assertTrue(cards.any { it.topP != null })
		assertTrue(cards.any { it.maxTokens != null })
	}

	@Test
	fun `every scene text field is demonstrated somewhere`() {
		val scenes = BuiltinStories.all.mapNotNull { it.scene }
		assertTrue(scenes.any { it.world.isNotBlank() })
		assertTrue(scenes.any { it.premise.isNotBlank() })
		assertTrue(scenes.any { it.userPersona.isNotBlank() })
		assertTrue(scenes.any { it.format.isNotBlank() })
		assertTrue(scenes.any { it.notes.isNotBlank() })
	}

	@Test
	fun `every implemented layout is shown`() {
		val shown = axisValues(BuiltinStories.all, "presentation")
		StagePresentation.implemented.forEach { layout ->
			assertTrue("no example uses presentation=${layout.id}", layout.id in shown)
		}
	}

	@Test
	fun `every stage axis is shown at least once`() {
		val stories = BuiltinStories.all
		listOf(
			"mood", "presentation", "ornament", "accent", "typeface", "ground",
			"texture", "sheet", "density", "paragraph", "speech", "margin",
			"header", "title", "panelPlacement", "footer", "kicker",
		).forEach { axis ->
			assertTrue("no example sets stage.$axis", axisValues(stories, axis).isNotEmpty())
		}
		val panelUsed = stories.any { story ->
			val stage = rawStage(story) ?: return@any false
			stage["panel"] != null || stage["panelValues"] != null
		}
		assertTrue("no example shows the status strip", panelUsed)
		val immersive = stories.any { it.scene?.stage?.immersive == true }
		assertTrue("no example shows the immersive page", immersive)
	}

	@Test
	fun `the axes with a closed set of shapes show every shape`() {
		val stories = BuiltinStories.all
		val required = mapOf(
			"paragraph" to StageParagraph.entries.map { it.id },
			"speech" to StageSpeech.entries.map { it.id },
			"panelPlacement" to StagePanelPlacement.entries.map { it.id },
			"header" to StageHeaderStyle.entries.map { it.id },
			"title" to StageTitleStyle.entries.map { it.id },
			"sheet" to StageSheet.entries.map { it.id },
			"ground" to StageGround.entries.map { it.id },
			"density" to StageDensity.entries.map { it.id },
			"margin" to StageMargin.entries.map { it.id },
			"footer" to StageFooter.entries.map { it.id },
			"typeface" to StageTypeface.entries.map { it.id },
		)
		required.forEach { (axis, ids) ->
			val shown = axisValues(stories, axis)
			ids.forEach { id ->
				assertTrue("no example sets stage.$axis=$id", id in shown)
			}
		}
		// The range axes have too many values to teach exhaustively; the shelf
		// must still show a range rather than one material.
		listOf("mood" to 4, "ornament" to 4, "accent" to 3, "texture" to 3)
			.forEach { (axis, minimum) ->
				assertTrue(
					"stage.$axis shows fewer than $minimum distinct values",
					axisValues(stories, axis).size >= minimum,
				)
			}
	}

	@Test
	fun `front matter shows every field somewhere`() {
		val fronts = BuiltinStories.all.mapNotNull { it.scene?.front }
		assertTrue(fronts.isNotEmpty())
		assertTrue(fronts.any { it.place.isNotBlank() })
		assertTrue(fronts.any { it.time.isNotBlank() })
		assertTrue(fronts.any { it.epigraph.isNotBlank() })
		assertTrue(fronts.any { it.attribution.isNotBlank() })
	}

	@Test
	fun `every status-field kind, hidden fields, aliases and pins are demonstrated`() {
		val states = BuiltinStories.all.mapNotNull { it.scene?.state }
		assertTrue(states.isNotEmpty())
		val kinds = states.flatMap { documentedKinds(it) }.toSet()
		StateValueKind.entries.forEach { kind ->
			assertTrue("no example uses state kind ${kind.id}", kind.id in kinds)
		}
		val fields = states.flatMap { state ->
			state.scene + state.people.flatMap { it.fields }
		}
		assertTrue("no example hides a field", fields.any { it.hidden })
		assertTrue("no example uses a person alias", states.any { state -> state.people.any { it.aliases.isNotEmpty() } })
		assertTrue("no example has an off-screen person", states.any { state -> state.people.any { !it.present } })
		assertTrue("no example pins a field", states.any { it.pins.isNotEmpty() })
	}

	@Test
	fun `every opening kind and answer target is demonstrated`() {
		val openings = BuiltinStories.all.mapNotNull { it.scene?.opening }
		assertTrue(openings.isNotEmpty())
		val kinds = openings.flatMap { opening -> opening.fields.map { it.kind } }.toSet()
		OpeningFieldKind.entries.forEach { kind ->
			assertTrue("no example asks an ${kind.id} question", kind.id in kinds)
		}
		val targets = openings.flatMap { opening -> opening.fields.map { it.target } }.toSet()
		assertTrue("no example answers into userPersona", TARGET_USER_PERSONA in targets)
		assertTrue("no example answers into the status document", targets.any { it.startsWith("scene.") })
		assertTrue(
			"opening coverage should ask at least one required question",
			openings.any { opening -> opening.fields.any { it.required } },
		)
		assertTrue(
			"opening coverage should allow at least one optional question",
			openings.any { opening -> opening.fields.any { !it.required } },
		)
	}

	@Test
	fun `copying an example writes an ordinary story folder`() {
		val (workspace, root) = workspace()
		val example = requireNotNull(BuiltinStories.bySlug("novel-page"))

		val copied = example.copyTo(workspace) as BuiltinCopy.Ok

		assertEquals("rp/novel-page", copied.folder)
		assertEquals(listOf("card.json", "scene.json"), copied.files)
		assertNull(copied.sceneSkipped)
		val loaded = RoleplayStoryLoader.load(workspace, copied.folder) as StoryOutcome.Ok
		assertEquals("守灯人", loaded.story.card.name)
		assertEquals("paper", loaded.story.scene?.stage?.mood)
		assertTrue(File(root, "rp/novel-page/card.json").isFile)
		assertTrue(File(root, "rp/novel-page/scene.json").isFile)
	}

	@Test
	fun `copying a card-only example writes only the card`() {
		val (workspace, root) = workspace()
		val example = requireNotNull(BuiltinStories.bySlug("minimal"))

		val copied = example.copyTo(workspace) as BuiltinCopy.Ok

		assertEquals(listOf("card.json"), copied.files)
		assertFalse(File(root, "rp/minimal/scene.json").exists())
		val loaded = RoleplayStoryLoader.load(workspace, copied.folder) as StoryOutcome.Ok
		assertNull(loaded.story.scene)
	}

	@Test
	fun `a second copy never overwrites the first`() {
		val (workspace, root) = workspace()
		val example = requireNotNull(BuiltinStories.bySlug("minimal"))
		val first = (example.copyTo(workspace) as BuiltinCopy.Ok).folder
		// The user's edit must survive the next copy: a copy is a new story.
		File(root, "$first/card.json").writeText("""{"name":"edited by the user"}""")

		val second = (example.copyTo(workspace) as BuiltinCopy.Ok).folder

		assertNotEquals(first, second)
		assertEquals("rp/minimal (2)", second)
		assertTrue(File(root, "$first/card.json").readText().contains("edited by the user"))
		assertTrue(File(root, "$second/card.json").readText().contains("拾光"))
	}

	@Test
	fun `the rendered example says it is read-only reference material`() {
		val story = requireNotNull(BuiltinStories.bySlug("screenplay"))
		val text = BuiltinStories.renderExample(story)

		assertTrue(text.startsWith("BUILT-IN EXAMPLE — screenplay"))
		assertTrue(text.contains("Read-only reference content"))
		assertTrue(text.contains(story.cardJson))
		assertTrue(text.contains(story.sceneJson!!))
	}

	@Test
	fun `rp_format returns one built-in example on request`() {
		val result = runBlocking {
			RoleplayFormatTool().execute(
				Json.parseToJsonElement("""{"example":"status-page"}""").jsonObject,
			)
		}

		assertFalse(result.isError)
		assertTrue(result.content.startsWith("BUILT-IN EXAMPLE — status-page"))
		assertTrue(result.content.contains("card.json"))
		assertTrue(result.content.contains("scene.json"))
		assertTrue(result.persistedContent!!.contains("status-page"))
	}

	@Test
	fun `rp_format refuses an unknown example and names the known slugs`() {
		val result = runBlocking {
			RoleplayFormatTool().execute(
				Json.parseToJsonElement("""{"example":"no-such-example"}""").jsonObject,
			)
		}

		assertTrue(result.isError)
		assertTrue(result.content.contains("known slugs"))
		assertTrue(result.content.contains("novel-page"))
	}
}
