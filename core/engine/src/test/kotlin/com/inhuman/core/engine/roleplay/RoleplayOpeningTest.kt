package com.inhuman.core.engine.roleplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The opening questionnaire.
 *
 * The risky parts are the same as the status document: a stored form from a newer
 * release must not make a scene unreadable, an answer must never land somewhere
 * the app does not draw, and skipping must consume the form instead of asking on
 * every open.
 */
class RoleplayOpeningTest {

    private val state = SceneState(
        scene = listOf(StateField(id = "route", label = "Route", kind = "text", text = "")),
        people = listOf(
            StatePerson(
                id = "user",
                name = "You",
                fields = listOf(StateField(id = "name", label = "Name", kind = "text")),
            ),
        ),
    )

    private fun form(vararg fields: OpeningField) =
        SceneOpening(intro = "Before the door opens.", fields = fields.toList())

    private fun text(id: String, required: Boolean = false, target: String = "userPersona") =
        OpeningField(id = id, label = id, kind = "text", required = required, target = target)

    private fun choice(id: String, options: List<String>, target: String = "userPersona") =
        OpeningField(id = id, label = id, kind = "choice", options = options, target = target)

    @Test
    fun `normalize drops unknown kinds and duplicate ids`() {
        val normalized = RoleplayOpening.normalize(
            form(
                text("name"),
                OpeningField(id = "future", label = "Future", kind = "slider"),
                text("name"),
                OpeningField(id = "", label = "Empty"),
            ),
        )!!

        assertEquals(listOf("name"), normalized.fields.map { it.id })
        assertEquals("name", normalized.fields[0].label)
    }

    @Test
    fun `normalize turns an empty form into no form`() {
        assertNull(RoleplayOpening.normalize(null))
        assertNull(RoleplayOpening.normalize(SceneOpening()))
        assertNull(RoleplayOpening.normalize(form(OpeningField(id = "x", kind = "slider"))))
    }

    @Test
    fun `validate names choice problems and undefined targets`() {
        val scene = RoleplayScene(
            state = state,
            opening = form(
                OpeningField(id = "route", label = "Route", kind = "choice", options = emptyList()),
                text("identity", target = "scene.missing"),
                text("name", target = "people.user.name"),
                text("bad", target = "people.nobody.name"),
                text("dup"),
                text("dup"),
            ),
        )
        val issues = RoleplayOpening.validate(scene.opening!!, state)

        assertTrue(issues.any { it.field.endsWith("options") })
        assertTrue(issues.any { it.field.endsWith("target") })
        assertTrue(issues.any { it.render().contains("duplicate") })
        // A target the document does define is fine.
        assertFalse(issues.any { it.field.contains("people.user.name") })
    }

    @Test
    fun `required questions gate Begin`() {
        val opening = form(text("name", required = true), text("note"))

        assertFalse(RoleplayOpening.requiredSatisfied(opening, emptyMap()))
        assertFalse(RoleplayOpening.requiredSatisfied(opening, mapOf("name" to "  ")))
        assertTrue(RoleplayOpening.requiredSatisfied(opening, mapOf("name" to "Ash")))
    }

    @Test
    fun `answers reach the persona and typed fields, and consume the opening`() {
        val scene = RoleplayScene(
            userPersona = "A traveller.",
            state = state,
            opening = form(
                text("name"),
                choice("road", listOf("archive", "quarter"), target = "scene.route"),
                text("title", target = "people.user.name"),
            ),
        )

        val applied = applyAnswers(
            scene,
            mapOf("name" to "Ash", "road" to "quarter", "title" to "Archivist"),
        )

        assertTrue(applied.userPersona, applied.userPersona.startsWith("A traveller."))
        assertTrue(applied.userPersona, applied.userPersona.contains("name：Ash"))
        val appliedState = applied.state!!
        assertEquals("quarter", appliedState.scene[0].text)
        assertEquals("Archivist", appliedState.people[0].fields[0].text)
        assertNull(applied.opening)
    }

    @Test
    fun `skipping every optional question still consumes the opening`() {
        val scene = RoleplayScene(opening = form(text("note")))

        val applied = RoleplayOpening.applyAnswers(scene, emptyMap())

        assertNull(applied.opening)
        assertEquals("", applied.userPersona)
    }

    @Test
    fun `the codec keeps the opening and an opening-only scene is stored`() {
        val scene = RoleplayScene(
            state = state,
            opening = form(text("name")),
        )
        val encoded = RoleplayCodec.encodeScene(scene)
        val decoded = RoleplayCodec.decodeScene(encoded)!!

        assertEquals(listOf("name"), decoded.opening!!.fields.map { it.id })
        assertFalse(decoded.isBlank)
        assertFalse(decoded.hasSetting)
    }

    @Test
    fun `the published format names the opening vocabulary`() {
        val text = RoleplaySpec.text

        assertTrue(text, text.contains("OPENING — optional"))
        assertTrue(text, text.contains("kind (one of text | choice | boolean"))
        assertTrue(text, text.contains("target (default \"userPersona\")"))
        assertTrue(text, text.contains("required"))
    }

    @Test
    fun `the example scene validates with its opening`() {
        val result = RoleplayValidator.validateScene(RoleplaySpec.exampleScene)

        assertTrue(result.issues.joinToString { it.render() }, result.ok)
        val scene = RoleplayCodec.decodeScene(RoleplaySpec.exampleScene)!!
        assertNotNull(scene.opening)
        assertEquals(
            listOf("name", "identity", "road"),
            scene.opening!!.fields.map { it.id },
        )
    }

    private fun applyAnswers(scene: RoleplayScene, answers: Map<String, String>) =
        RoleplayOpening.applyAnswers(scene, answers)
}
