package com.inhuman.ui

import com.inhuman.core.data.db.AgentEntity
import com.inhuman.core.engine.roleplay.BuiltinStory
import com.inhuman.core.engine.roleplay.OpeningField
import com.inhuman.core.engine.roleplay.RoleplayCard
import com.inhuman.core.engine.roleplay.RoleplayCodec
import com.inhuman.core.engine.roleplay.RoleplayLimits
import com.inhuman.core.engine.roleplay.RoleplayScene
import com.inhuman.core.engine.roleplay.RoleplayStory
import com.inhuman.core.engine.roleplay.RoleplayValidator
import com.inhuman.core.engine.roleplay.SceneOpening
import com.inhuman.core.engine.roleplay.SceneStage
import com.inhuman.core.engine.roleplay.SceneState
import com.inhuman.core.engine.roleplay.StateField
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The card wall's draft rules: what Start would write, and when it refuses.
 *
 * The device can only show the end state of this, so the two load-bearing
 * properties are pinned here: a story's scene is its file's scene with only the
 * five text fields replaced (the page, the typed status and the opening must
 * survive), and an assistant card's scene is exactly the five typed fields.
 */
class ScenePickerStateTest {

	private val card = RoleplayCard(name = "Archivist", greeting = "You are late.")

	private fun agent(id: String = "a1", name: String = "Archivist", default: Boolean = false) =
		AgentEntity(
			id = id,
			name = name,
			systemPrompt = "prompt",
			rpJson = "{}",
			isDefault = default,
			createdAt = 0,
			updatedAt = 0,
		)

	private fun story(
		name: String = "Archivist",
		card: RoleplayCard = this.card,
		scene: RoleplayScene? = null,
		folder: String = "rp/archivist",
	) = RoleplayStory(
		folder = folder,
		cardJson = "{}",
		card = card,
		scene = scene,
		sceneJson = "{}",
		warnings = emptyList(),
	)

	private fun builtin(
		slug: String = "example",
		scene: RoleplayScene? = null,
	) = BuiltinStory(
		slug = slug,
		title = "Example",
		lesson = "shows one pairing",
		cardJson = """{"name":"Archivist","greeting":"hi"}""",
		sceneJson = scene?.let { RoleplayCodec.encodeScene(it).ifEmpty { null } },
	)

	private fun picker(
		assistantCards: List<SceneCard.Assistant> = listOf(SceneCard.Assistant(agent(), card)),
		storyCards: List<SceneCard> = emptyList(),
		builtinCards: List<SceneCard.Builtin> = emptyList(),
		selectedKey: String? = null,
		loading: Boolean = false,
		workshopId: String? = "workshop",
		world: String = "",
		premise: String = "",
		userPersona: String = "",
		format: String = "",
		notes: String = "",
		assistants: List<AgentEntity> = listOf(agent()),
		defaultAssistantId: String? = "a1",
		modelAssistantId: String? = null,
		creating: Boolean = false,
	) = ScenePickerState(
		assistantCards = assistantCards,
		storyCards = storyCards,
		builtinCards = builtinCards,
		assistants = assistants,
		defaultAssistantId = defaultAssistantId,
		modelAssistantId = modelAssistantId,
		workshopId = workshopId,
		loading = loading,
		selectedKey = selectedKey,
		world = world,
		premise = premise,
		userPersona = userPersona,
		format = format,
		notes = notes,
	)

	@Test
	fun `an assistant card scene is the five fields and nothing else`() {
		val state = picker(
			selectedKey = "agent:a1",
			world = "  a city  ",
			premise = "rain",
			format = "second person",
		)

		val scene = state.scene()

		assertEquals("a city", scene.world)
		assertEquals("rain", scene.premise)
		assertEquals("second person", scene.format)
		assertEquals("", scene.notes)
		assertNull(scene.stage)
		assertNull(scene.state)
		assertNull(scene.opening)
	}

	@Test
	fun `a story scene keeps its page, status and opening and replaces only the text`() {
		val storyScene = RoleplayScene(
			world = "from the file",
			premise = "from the file",
			stage = SceneStage(kicker = "rain"),
			state = SceneState(scene = listOf(StateField(id = "time", label = "Time", text = "dusk"))),
			opening = SceneOpening(fields = listOf(OpeningField(id = "who", label = "Who?"))),
		)
		val state = picker(
			storyCards = listOf(SceneCard.Story(story(name = "Bartender", scene = storyScene))),
			selectedKey = "story:rp/archivist",
			world = "edited world",
		)

		val scene = state.scene()

		assertEquals("edited world", scene.world)
		assertEquals("", scene.premise)
		assertEquals("rain", scene.stage?.kicker)
		assertEquals(1, scene.state?.scene?.size)
		assertEquals(1, scene.opening?.fields?.size)
	}

	@Test
	fun `start needs a usable card, a workshop and no broken limit`() {
		assertTrue(picker(selectedKey = "agent:a1", workshopId = "workshop").canStart)
		assertFalse(picker(selectedKey = null).canStart)
		assertFalse(picker(selectedKey = "agent:a1", workshopId = null).canStart)
		assertFalse(picker(selectedKey = "agent:a1", loading = true).canStart)
		assertFalse(picker(selectedKey = "agent:a1", creating = false).copy(creating = true).canStart)
	}

	@Test
	fun `a broken story folder is selectable but cannot start`() {
		val broken = SceneCard.Broken(
			folder = "rp/bad",
			issues = listOf(RoleplayValidator.Issue("description", "too long")),
			reason = null,
		)
		val state = picker(storyCards = listOf(broken), selectedKey = "broken:rp/bad")

		assertFalse(state.canStart)
		assertTrue(broken.problem)
		assertEquals("bad", broken.name)
	}

	@Test
	fun `an over-long typed field blocks start and is reported by field`() {
		val state = picker(
			selectedKey = "agent:a1",
			world = "x".repeat(RoleplayLimits.WORLD_MAX + 1),
		)

		assertFalse(state.canStart)
		assertTrue(state.sceneErrors.any { it.max == RoleplayLimits.WORLD_MAX })
	}

	@Test
	fun `a story card falls back from the card name to the folder name`() {
		val unnamed = story(card = RoleplayCard(greeting = "hi"), folder = "rp/mute")
		val card = SceneCard.Story(unnamed)

		assertEquals("mute", card.name)
		assertEquals("hi".length, unnamed.card.greeting.length)
	}

	@Test
	fun `a story's model assistant falls back to the default one`() {
		val other = agent(id = "a2", name = "Writer")
		val state = picker(
			storyCards = listOf(SceneCard.Story(story())),
			selectedKey = "story:rp/archivist",
			assistants = listOf(other, agent()),
			defaultAssistantId = "a1",
			modelAssistantId = null,
		)

		assertEquals("a1", state.modelAssistant?.id)
	}

	@Test
	fun `the import candidate key names the workspace and the folder`() {
		val entry = com.inhuman.core.engine.roleplay.StoryEntry(
			folder = "rp/archivist",
			story = story(),
		)
		val candidate = SceneImportCandidate(workspaceId = "w1", workspaceName = "Notes", entry = entry)

		assertEquals("w1|rp/archivist", candidate.key)
		assertTrue(candidate.usable)
	}

	@Test
	fun `the list defaults to the wall presentation`() {
		assertEquals(ScenePickerLayout.Wall, picker().layout)
	}

	@Test
	fun `the deck opens on a page that still exists`() {
		assertEquals(0, deckStartIndex(cardCount = 0, rememberedIndex = 3))
		assertEquals(2, deckStartIndex(cardCount = 4, rememberedIndex = 2))
		assertEquals(3, deckStartIndex(cardCount = 4, rememberedIndex = 9))
		assertEquals(0, deckStartIndex(cardCount = 4, rememberedIndex = -1))
	}

	@Test
	fun `a built-in example keeps its page, status and opening like a story`() {
		val exampleScene = RoleplayScene(
			world = "from the example",
			premise = "from the example",
			stage = SceneStage(kicker = "rain"),
			state = SceneState(scene = listOf(StateField(id = "time", label = "Time", text = "dusk"))),
			opening = SceneOpening(fields = listOf(OpeningField(id = "who", label = "Who?"))),
		)
		val state = picker(
			builtinCards = listOf(SceneCard.Builtin(builtin(scene = exampleScene))),
			selectedKey = "builtin:example",
			world = "edited world",
		)

		val scene = state.scene()

		assertEquals("edited world", scene.world)
		assertEquals("", scene.premise)
		assertEquals("rain", scene.stage?.kicker)
		assertEquals(1, scene.state?.scene?.size)
		assertEquals(1, scene.opening?.fields?.size)
		assertTrue(state.canStart)
	}

	@Test
	fun `a built-in example is addressable but is not a workshop story`() {
		val state = picker(
			builtinCards = listOf(SceneCard.Builtin(builtin())),
			selectedKey = "builtin:example",
		)

		assertNull(state.selectedStory())
		assertNotNull(state.selectedBuiltin())
		assertEquals("Archivist", state.selected?.name)
		assertTrue(state.canStart)
	}

	@Test
	fun `built-in cards sit after the user's own material`() {
		val state = picker(
			storyCards = listOf(SceneCard.Story(story())),
			builtinCards = listOf(SceneCard.Builtin(builtin())),
		)

		assertEquals(
			listOf("agent:a1", "story:rp/archivist", "builtin:example"),
			state.cards.map { it.key },
		)
	}
}
