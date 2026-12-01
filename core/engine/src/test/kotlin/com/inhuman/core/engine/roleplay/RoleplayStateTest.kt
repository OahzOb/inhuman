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
        // Suggestions are advisory now, so an enum with none is informational.
        assertTrue(issues.any { it.field.endsWith("options") && it.warning })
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
    fun `updates are applied by kind and bad values are dropped`() {
        val updated = RoleplayState.applyUpdates(
            state,
            mapOf(
                "scene.time" to "midnight",
                "people.archivist.bond" to "140",
                "people.archivist.mood" to "calm",
                "people.archivist.present" to "no",
                "people.archivist.thought" to "still here",
                "scene.missing" to "ignored",
            ),
        )!!

        assertEquals("midnight", updated.scene.first { it.id == "time" }.text)
        // Clamped, not rejected: numbers are a range, not a gate.
        assertEquals(100.0, updated.people[0].fields.first { it.id == "bond" }.number!!, 0.0)
        assertEquals("calm", updated.people[0].fields.first { it.id == "mood" }.text)
        assertFalse(updated.people[0].present)
        // The hidden field is still just a text field; the note, not the merge,
        // keeps it private.
        assertEquals("still here", updated.people[0].fields.first { it.id == "thought" }.text)
    }

    @Test
    fun `unchanged or malformed updates are not a write`() {
        assertNull(RoleplayState.applyUpdates(state, emptyMap()))
        assertNull(RoleplayState.applyUpdates(state, mapOf("scene.time" to "dusk")))
        assertNull(RoleplayState.applyUpdates(state, mapOf("people.archivist.bond" to "not a number")))
        assertNull(RoleplayState.applyUpdates(state, mapOf("people.nobody.mood" to "x")))
    }

    @Test
    fun `an enum is a tag with suggestions, not a closed set`() {
        val authored = StateField(
            id = "weather",
            label = "Weather",
            kind = "enum",
            options = listOf("rain", "snow"),
        )
        // A stored value the author did not predict survives the read instead
        // of being emptied.
        val stored = RoleplayState.normalize(
            SceneState(scene = listOf(authored.copy(option = "a thin drizzle"))),
        )!!
        assertEquals("a thin drizzle", stored.scene[0].option)
        assertEquals(listOf("rain", "snow"), stored.scene[0].options)

        val base = RoleplayState.normalize(SceneState(scene = listOf(authored)))!!
        // The state pass may coin a value; suggestions stay suggestions.
        val changed = RoleplayState.applyUpdates(base, mapOf("scene.weather" to "fog"))!!
        assertEquals("fog", changed.scene[0].option)
        assertEquals(listOf("rain", "snow"), changed.scene[0].options)
        assertNull(RoleplayState.applyUpdates(changed, mapOf("scene.weather" to "fog")))
        // An authored suggestion still works like an option.
        assertEquals(
            "snow",
            RoleplayState.applyUpdates(base, mapOf("scene.weather" to "snow"))!!
                .scene[0].option,
        )
        // A story-coined value is an author-facing fact now, not a validation error.
        assertTrue(RoleplayState.validate(changed).none { !it.warning })
    }

    @Test
    fun `the caps admit the raised document sizes and drop the excess`() {
        val sceneFields = (1..RoleplayStateLimits.MAX_SCENE_FIELDS).map { index ->
            text("field$index", "value")
        }
        val oversized = RoleplayState.normalize(SceneState(scene = sceneFields + text("extra", "x")))!!
        assertEquals(RoleplayStateLimits.MAX_SCENE_FIELDS, oversized.scene.size)
        // The parts of the document a real scene needs are not squeezed: 24
        // fields per person, 16 people and 6 pins all fit.
        val personFields = (1..RoleplayStateLimits.MAX_FIELDS_PER_PERSON).map { index ->
            text("field$index", "value")
        }
        val people = (1..RoleplayStateLimits.MAX_PEOPLE).map { index ->
            StatePerson(id = "person$index", name = "Person $index", fields = personFields)
        }
        val pins = (1..RoleplayStateLimits.MAX_PINS).map { index -> "people.person1.field$index" }
        val large = RoleplayState.normalize(
            SceneState(scene = sceneFields, people = people, pins = pins + "people.nobody.x"),
        )!!
        assertEquals(RoleplayStateLimits.MAX_PEOPLE, large.people.size)
        assertEquals(RoleplayStateLimits.MAX_FIELDS_PER_PERSON, large.people[0].fields.size)
        assertEquals(RoleplayStateLimits.MAX_PINS, large.pins.size)
    }

    @Test
    fun `the hud keeps the field so the app can draw by kind`() {
        val hud = RoleplayState.hud(state)

        assertEquals(listOf("Time", "The Archivist · bond"), hud.pins.map { it.label })
        assertEquals(StateValueKind.Text, RoleplayState.kindOf(hud.pins[0].field))
        assertEquals(StateValueKind.Number, RoleplayState.kindOf(hud.pins[1].field))
        assertEquals(listOf("archivist"), hud.presentPeople.map { it.id })
        assertFalse(hud.isEmpty)

        assertTrue(RoleplayState.hud(null).isEmpty)
        assertTrue(RoleplayState.hud(SceneState()).isEmpty)
        // Pins are the glance; a document with only off-screen people has
        // nothing to put on it.
        val offscreenOnly = state.copy(
            pins = emptyList(),
            people = state.people.map { it.copy(present = false) },
        )
        assertTrue(RoleplayState.hud(offscreenOnly).isEmpty)
    }

    @Test
    fun `pinned entries follow pin order and name the person`() {
        val entries = RoleplayState.pinnedEntries(state)

        assertEquals(
            listOf(
                "Time" to "dusk",
                "The Archivist · bond" to "42",
            ),
            entries,
        )
        assertEquals(emptyList<Pair<String, String>>(), RoleplayState.pinnedEntries(null))
        assertEquals(
            emptyList<Pair<String, String>>(),
            RoleplayState.pinnedEntries(state.copy(pins = emptyList())),
        )
    }

    @Test
    fun `the hot note is present people and the recall note is the rest`() {
        val mixed = state.copy(
            people = state.people + StatePerson(
                id = "lin",
                name = "Lin",
                present = false,
                fields = listOf(text("mood", "wary"), text("secret", "x").copy(hidden = true)),
            ),
        )

        val hot = RoleplayState.hotNote(mixed)!!
        assertTrue(hot, hot.contains("The Archivist"))
        assertFalse("off-screen people are not hot", hot.contains("Lin ("))

        val recalled = RoleplayState.recallNote(mixed, listOf("lin", "nobody"))!!
        assertTrue(recalled, recalled.contains("Lin (lin) [off-screen]"))
        assertTrue(recalled, recalled.contains("mood=wary"))
        assertFalse("hidden fields stay out of the note", recalled.contains("secret="))
        assertNull(RoleplayState.recallNote(mixed, emptyList()))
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
        assertTrue(
            "enum suggestions must be described as advisory, not a closed set",
            text.contains("enum (suggested values"),
        )
        assertTrue(text, text.contains("options are suggestions, not a closed set"))
    }

    @Test
    fun `the state codec round-trips a snapshot`() {
        val encoded = RoleplayCodec.encodeState(state)
        val decoded = RoleplayCodec.decodeState(encoded)!!

        assertEquals("dusk", decoded.scene[0].text)
        assertEquals("archivist", decoded.people[0].id)
        assertEquals(listOf("scene.time", "people.archivist.bond"), decoded.pins)
        assertEquals("", RoleplayCodec.encodeState(null))
        assertNull(RoleplayCodec.decodeState(""))
        assertNull(RoleplayCodec.decodeState("not json"))
    }

    @Test
    fun `a validated example scene decodes with its state`() {
        val result = RoleplayValidator.validateScene(RoleplaySpec.exampleScene)

        assertTrue(result.issues.joinToString { it.render() }, result.ok)
        val decoded = RoleplayCodec.decodeScene(RoleplaySpec.exampleScene)!!
        val loaded = decoded.state!!
        assertEquals("archivist", loaded.people[0].id)
        assertEquals("dusk", loaded.scene[0].text)
    }
}
