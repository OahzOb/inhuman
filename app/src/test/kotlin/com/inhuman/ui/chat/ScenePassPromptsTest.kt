package com.inhuman.ui.chat

import com.inhuman.core.ai.Role
import com.inhuman.core.engine.roleplay.RoleplayScene
import com.inhuman.core.engine.roleplay.SceneState
import com.inhuman.core.engine.roleplay.StateField
import com.inhuman.core.engine.roleplay.StatePerson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The recall and state passes' text contracts.
 *
 * These are the pieces a device cannot test cheaply: whether the cast index
 * names the right ids, whether a fenced JSON answer still parses, and whether an
 * unknown id or a malformed update is dropped instead of reaching the state.
 */
class ScenePassPromptsTest {

    private val state = SceneState(
        scene = listOf(
            StateField(id = "time", label = "Time", kind = "text", text = "dusk"),
            StateField(id = "weather", label = "Weather", kind = "enum", options = listOf("rain", "snow")),
        ),
        people = listOf(
            StatePerson(
                id = "shen",
                name = "Shen",
                aliases = listOf("the keeper"),
                fields = listOf(
                    StateField(id = "bond", label = "Bond", kind = "number", number = 42.0, min = 0.0, max = 100.0),
                    StateField(id = "thought", label = "Inner", kind = "text", text = "hidden", hidden = true),
                ),
            ),
            StatePerson(id = "lin", name = "Lin", present = false),
        ),
        pins = listOf("scene.time", "people.shen.bond"),
    )

    @Test
    fun `the cast index carries stable ids names aliases and presence`() {
        val index = ScenePassPrompts.castIndex(state)

        assertTrue(index, index.contains("shen: Shen / the keeper [present]"))
        assertTrue(index, index.contains("lin: Lin [off-screen]"))
        assertTrue(index, index.contains("fields: Bond"))
        assertFalse("a hidden field's label is not cast metadata", index.contains("Inner"))
        assertEquals("(none)", ScenePassPrompts.castIndex(null))
    }

    @Test
    fun `the recall answer is parsed tolerantly and unknown ids are dropped`() {
        val text = """
            Here is the plan:
            ```json
            {"recall": ["Shen", "nobody", "lin", "shen"], "why": "they are spoken to"}
            ```
        """.trimIndent()

        assertEquals(listOf("shen", "lin"), ScenePassPrompts.parseGmRecall(text, setOf("shen", "lin")))
        assertEquals(emptyList<String>(), ScenePassPrompts.parseGmRecall("no json", setOf("shen")))
        assertEquals(emptyList<String>(), ScenePassPrompts.parseGmRecall("""{"recall":"shen"}""", setOf("shen")))
    }

    @Test
    fun `the gm prompt names the user message and forbids rewriting it`() {
        val messages = ScenePassPrompts.gmMessages(state, "Shen: You are late.", "Do you remember the pier?")

        val system = messages.first { it.role == Role.System }.content
        val user = messages.last().content
        assertTrue(system, system.contains("recall planner"))
        assertTrue(system, system.contains("shen: Shen"))
        assertTrue(system, system.contains("\"recall\""))
        assertTrue(system, system.contains("never write story"))
        assertTrue(system, system.contains("rewritten user message"))
        assertTrue(user, user.contains("Shen: You are late."))
        assertTrue(user, user.contains("Do you remember the pier?"))
    }

    @Test
    fun `the state answer is parsed into a path map`() {
        val parsed = ScenePassPrompts.parseStateUpdates(
            """{"updates":{"scene.time":"midnight","people.shen.bond": 63,"people.lin.present":true}}""",
        )

        assertEquals(
            mapOf(
                "scene.time" to "midnight",
                "people.shen.bond" to "63",
                "people.lin.present" to "true",
            ),
            parsed,
        )
        assertEquals(emptyMap<String, String>(), ScenePassPrompts.parseStateUpdates("not json"))
        assertEquals(emptyMap<String, String>(), ScenePassPrompts.parseStateUpdates("""{"recall":[]}"""))
    }

    @Test
    fun `the field table names every path kind constraint and current value`() {
        val table = ScenePassPrompts.describeFields(state)

        assertTrue(table, table.contains("scene.time | text"))
        assertTrue(table, table.contains("scene.weather | enum | one of: rain, snow"))
        assertTrue(table, table.contains("people.shen.bond | number | number 0.0..100.0 | now: 42"))
        assertTrue(table, table.contains("people.shen.present | boolean | now: true"))
        // The state pass may update a hidden field; privacy is enforced at paint
        // and in the narrator note, not by hiding it from bookkeeping.
        assertTrue(table, table.contains("people.shen.thought | text"))
        assertTrue(table, table.contains("people.lin.present | boolean | now: false"))
    }

    @Test
    fun `the state prompt carries the reply and the current document`() {
        val messages = ScenePassPrompts.stateMessages(
            state,
            RoleplayScene(premise = "The lamp failed."),
            "I sit down.",
            "The keeper sets the lamp down.",
        )

        val system = messages.first { it.role == Role.System }.content
        val user = messages.last().content
        assertTrue(system, system.contains("status document"))
        assertTrue(system, system.contains("\"updates\""))
        assertTrue(system, system.contains("people.shen.bond"))
        assertTrue(system, system.contains("\"people\""))
        assertTrue(system, system.contains("\"pins\""))
        assertTrue(user, user.contains("The lamp failed."))
        assertTrue(user, user.contains("I sit down."))
        assertTrue(user, user.contains("The keeper sets the lamp down."))
    }
}
