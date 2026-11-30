package com.inhuman.core.engine.roleplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The typed status document.
 *
 * The load-bearing risks are the same two as the stage: a stored document from a
 * newer release must not make the scene unreadable, and the author-facing
 * validator must name a problem without echoing the value. The rest is the merge
 * rule that makes the HUD note readable by a narrator without shipping the whole
 * document into the prompt.
 */
class RoleplayStateTest {

    private fun text(id: String, value: String, label: String = id) =
        StateField(id = id, label = label, kind = "text", text = value)

    private fun number(id: String, value: Double, min: Double = 0.0, max: Double = 100.0) =
        StateField(id = id, label = id, kind = "number", number = value, min = min, max = max)

    private val state = SceneState(
        scene = listOf(
            text("time", "dusk", "Time").copy(pin = true),
            text("place", "The floating archive", "Place").copy(pin = true),
        ),
        people = listOf(
            StatePerson(
                id = "archivist",
                name = "The Archivist",
                aliases = listOf("Archivist", "keeper"),
                fields = listOf(
                    number("bond", 42.0).copy(pin = true),
                    text("mood", "wary"),
                    text("thought", "she is lying", "Inner").copy(hidden = true),
                ),
            ),
        ),
        pins = listOf("scene.time", "people.archivist.bond"),
    )

    @Test
    fun `normalize keeps values and drops unknown kinds`() {
        val normalized = RoleplayState.normalize(
            state.copy(
                scene = state.scene + StateField(
                    id = "future",
                    label = "Future",
                    kind = "hologram",
                    text = "x",
                ),
            ),
        )!!

        assertEquals(listOf("time", "place"), normalized.scene.map { it.id })
        assertEquals("dusk", normalized.scene[0].text)
        assertEquals(listOf("archivist"), normalized.people.map { it.id })
    }

    @Test
    fun `a number is clamped to its authored bounds`() {
        val normalized = RoleplayState.normalize(
            state.copy(
                people = listOf(
                    state.people[0].copy(fields = listOf(number("bond", 140.0, 0.0, 100.0))),
                ),
            ),
        )!!

        assertEquals(100.0, normalized.people[0].fields[0].number!!, 0.0)
        assertEquals(listOf("scene.time"), normalized.pins.filter { it.startsWith("scene.") })
        // The bond pin pointed at a field that survived the clamp.
        assertTrue(normalized.pins.contains("people.archivist.bond"))
    }

    @Test
    fun `pins only survive when they point at a surviving field`() {
        val normalized = RoleplayState.normalize(
            state.copy(pins = listOf("scene.time", "scene.missing", "people.nobody.bond", "scene.time")),
        )!!

        assertEquals(listOf("scene.time"), normalized.pins)
    }

    @Test
    fun `an empty document is not a document`() {
        assertNull(RoleplayState.normalize(null))
        assertNull(RoleplayState.normalize(SceneState()))
        assertNull(RoleplayState.normalize(SceneState(scene = listOf(StateField(id = "x", kind = "hologram")))))
    }

    @Test
    fun `validate names the field without echoing the value`() {
        val issues = RoleplayState.validate(
            SceneState(
                scene = listOf(
                    StateField(id = "time", label = "Time", kind = "hologram", text = "secret-dusk"),
                    StateField(id = "bond", label = "Bond", kind = "number", number = 50.0, min = 90.0, max = 10.0),
                ),
                people = listOf(
                    StatePerson(id = "shen", name = "", fields = listOf(StateField(id = "mood", label = "Mood", kind = "enum"))),
                ),
                pins = listOf("scene.missing"),
            ),
        )

        assertTrue(issues.any { it.field.endsWith("kind") && !it.warning })
        assertTrue(issues.any { it.field.endsWith("range") && !it.warning })
        assertTrue(issues.any { it.field.contains("name") && !it.warning })
        assertTrue(issues.any { it.field.endsWith("options") && !it.warning })
        assertTrue(issues.any { it.field == "state.pins" && !it.warning })
        assertFalse(
            "the validator must not quote prose values",
            issues.joinToString { it.render() }.contains("secret-dusk"),
        )
    }

    @Test
    fun `an empty state is a warning`() {
        val issues = RoleplayState.validate(SceneState())

        assertEquals(1, issues.size)
        assertTrue(issues[0].warning)
    }

    @Test
    fun `the description and the hot note are author and narrator views`() {
        val described = RoleplayState.describe(state)
        assertTrue(described, described.contains("2 scene field(s)"))
        assertTrue(described, described.contains("people archivist=The Archivist"))
        assertTrue(described, described.contains("pins scene.time, people.archivist.bond"))

        val note = RoleplayState.hotNote(state)!!
        assertTrue(note, note.contains("app data, not the user's words"))
        assertTrue(note, note.contains("time = dusk"))
        assertTrue(note, note.contains("The Archivist (archivist)"))
        assertTrue(note, note.contains("bond=42"))
        assertTrue(note, note.contains("mood=wary"))
        // The private inner thought is not for the narrator.
        assertFalse(note, note.contains("she is lying"))
        assertNull(RoleplayState.hotNote(null))
        assertNull(RoleplayState.hotNote(SceneState()))
    }

    @Test
    fun `a state-only scene is stored but is not story setting`() {
        val scene = RoleplayScene(state = state)

        assertFalse(scene.isBlank)
        assertFalse(scene.hasSetting)
    }

    @Test
    fun `the codec keeps the state and normalizes it on read`() {
        val encoded = RoleplayCodec.encodeScene(RoleplayScene(world = "A drowned coast.", state = state))
        val decoded = RoleplayCodec.decodeScene(encoded)

        assertNotNull(decoded)
        assertEquals("dusk", decoded!!.state!!.scene[0].text)
        assertEquals("42", RoleplayState.hotNote(decoded.state)!!.substringAfter("bond=").take(2))

        // Unknown stored kinds fall back instead of making the scene unreadable.
        val hostile = """
            {"world":"A drowned coast.","state":{"scene":[{"id":"time","label":"Time","kind":"hologram","text":"x"}]}}
        """.trimIndent()
        assertNull(RoleplayCodec.decodeScene(hostile)!!.state)
    }

    @Test
    fun `the published format names the state kinds and limits`() {
        val text = RoleplaySpec.text

        assertTrue(text, text.contains("STATE — optional \"state\""))
        assertTrue(text, text.contains("kind (one of text | number | enum | boolean | list"))
        assertTrue(text, text.contains("at most ${RoleplayStateLimits.MAX_PEOPLE}"))
        assertTrue(text, text.contains("pins (array of field paths"))
        assertTrue(text, text.contains("\"state\""))
    }

    @Test
    fun `a validated example scene decodes with its state`() {
        val result = RoleplayValidator.validateScene(RoleplaySpec.exampleScene)

        assertTrue(result.issues.joinToString { it.render() }, result.ok)
        val scene = RoleplayCodec.decodeScene(RoleplaySpec.exampleScene)
        assertEquals("archivist", scene!!.state!!.people[0].id)
        assertEquals("dusk", scene.state!!.scene[0].text)
    }
}
