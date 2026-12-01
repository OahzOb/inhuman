package com.inhuman.ui.chat

import com.inhuman.core.engine.roleplay.RoleplayCodec
import com.inhuman.core.engine.roleplay.SceneState
import com.inhuman.core.engine.roleplay.StateField
import com.inhuman.core.engine.roleplay.StatePerson
import com.inhuman.core.engine.roleplay.StateValueKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The status page's history: which document each turn left behind.
 *
 * The load-bearing rules are the snapshot ownership (`messages.rpStateJson` is
 * written on the user row before a turn and on the reply row after it), the
 * dedupe of the live document against the newest snapshot, and the changed-path
 * set the page paints. A wrong owner makes the page narrate a turn that is not
 * on screen; a missing dedupe makes it show the same document twice; a changed
 * path computed from re-serialized JSON rather than normalized values would
 * highlight rows the story never touched.
 */
class SceneStateTimelineTest {

    @Test
    fun `an empty transcript and no live state produce no stops`() {
        assertTrue(SceneStateTimeline.build(emptyList(), null).isEmpty())
    }

    @Test
    fun `the live document alone is the current stop`() {
        val timeline = SceneStateTimeline.build(emptyList(), scene(text("time", "dawn")))

        assertEquals(1, timeline.size)
        val only = timeline.single()
        assertEquals(SceneStateEntryKind.Current, only.kind)
        assertNull(only.messageId)
        assertEquals(0, only.turnNumber)
        assertTrue(only.changedPaths.isEmpty())
    }

    @Test
    fun `the pre-turn snapshot is the start stop`() {
        val start = scene(text("time", "dawn"))
        val later = scene(text("time", "dusk"))
        val timeline = SceneStateTimeline.build(
            messages = listOf(user("u1", start)),
            live = later,
        )

        assertEquals(2, timeline.size)
        val first = timeline[0]
        assertEquals(SceneStateEntryKind.Start, first.kind)
        assertEquals("u1", first.messageId)
        assertEquals(0, first.turnNumber)
        assertEquals(start, first.state)
        assertTrue(first.changedPaths.isEmpty())

        val current = timeline[1]
        assertEquals(SceneStateEntryKind.Current, current.kind)
        assertEquals(setOf("scene.time"), current.changedPaths)
    }

    @Test
    fun `one completed turn adds the document its reply recorded`() {
        val start = scene(text("time", "dawn"))
        val after = scene(text("time", "dusk"))
        val timeline = SceneStateTimeline.build(
            messages = listOf(user("u1", start), reply("a1", after)),
            // The live document already equals the newest snapshot, so the stop
            // is relabeled current rather than repeated.
            live = after,
        )

        assertEquals(2, timeline.size)
        assertEquals(SceneStateEntryKind.Start, timeline[0].kind)
        val current = timeline[1]
        assertEquals(SceneStateEntryKind.Current, current.kind)
        assertEquals("a1", current.messageId)
        assertEquals(1, current.turnNumber)
        assertEquals(after, current.state)
        assertEquals(setOf("scene.time"), current.changedPaths)
    }

    @Test
    fun `a manual edit after the last turn adds a current stop`() {
        val start = scene(text("time", "dawn"))
        val after = scene(text("time", "dusk"))
        val edited = scene(text("time", "midnight"))
        val timeline = SceneStateTimeline.build(
            messages = listOf(user("u1", start), reply("a1", after)),
            live = edited,
        )

        assertEquals(3, timeline.size)
        assertEquals(SceneStateEntryKind.AfterTurn, timeline[1].kind)
        val current = timeline[2]
        assertEquals(SceneStateEntryKind.Current, current.kind)
        // The edit belongs to no row; the last snapshot is still the address.
        assertEquals("a1", current.messageId)
        assertEquals(1, current.turnNumber)
        assertEquals(setOf("scene.time"), current.changedPaths)
    }

    @Test
    fun `several turns are one stop each and the live duplicate is merged`() {
        val s0 = scene(text("mood", "calm"))
        val s1 = scene(text("mood", "tense"))
        val s2 = scene(text("mood", "afraid"))
        val s3 = scene(text("mood", "resolved"))
        val messages = listOf(
            user("u1", s0, text = "We approach the door."),
            reply("a1", s1),
            user("u2", s1, text = "The lock gives way."),
            reply("a2", s2),
            user("u3", s2, text = "She turns around."),
            reply("a3", s3),
        )

        val timeline = SceneStateTimeline.build(messages, live = s3)
        assertEquals(4, timeline.size)
        assertEquals(
            listOf(
                SceneStateEntryKind.Start,
                SceneStateEntryKind.AfterTurn,
                SceneStateEntryKind.AfterTurn,
                SceneStateEntryKind.Current,
            ),
            timeline.map { it.kind },
        )
        assertEquals(listOf(0, 1, 2, 3), timeline.map { it.turnNumber })
        assertEquals(listOf("u1", "a1", "a2", "a3"), timeline.map { it.messageId })
        assertEquals(listOf(s0, s1, s2, s3), timeline.map { it.state })
        // The merged current stop keeps the last turn's own diff, not an empty one.
        assertEquals(setOf("scene.mood"), timeline.last().changedPaths)
        // The user rows of turns 2 and 3 are not stops of their own.
        assertTrue(timeline.none { it.messageId == "u2" || it.messageId == "u3" })
    }

    @Test
    fun `a live document that differs is appended as the current stop`() {
        val s0 = scene(text("mood", "calm"))
        val s1 = scene(text("mood", "tense"))
        val s2 = scene(text("mood", "afraid"))
        val messages = listOf(
            user("u1", s0),
            reply("a1", s1),
            user("u2", s1),
            reply("a2", s2),
        )

        val timeline = SceneStateTimeline.build(messages, live = s2.copy(
            scene = listOf(text("mood", "afraid"), text("time", "night")),
        ))

        assertEquals(4, timeline.size)
        assertEquals(SceneStateEntryKind.AfterTurn, timeline[2].kind)
        assertEquals(SceneStateEntryKind.Current, timeline[3].kind)
        assertEquals("a2", timeline[3].messageId)
        assertEquals(2, timeline[3].turnNumber)
        assertEquals(setOf("scene.time"), timeline[3].changedPaths)
    }

    @Test
    fun `a reply snapshot wins over the next turn's pre-turn row`() {
        val s0 = scene(text("mood", "calm"))
        val afterFirst = scene(text("mood", "tense"))
        // What the user row of turn 2 recorded (e.g. after an edit): close to,
        // but not the same as, what turn 1 actually left.
        val edited = scene(text("mood", "furious"))
        val afterSecond = scene(text("mood", "tired"))
        val messages = listOf(
            user("u1", s0),
            reply("a1", afterFirst),
            user("u2", edited),
            reply("a2", afterSecond),
        )

        val timeline = SceneStateTimeline.build(messages, live = afterSecond)

        assertEquals(afterFirst, timeline[1].state)
        assertEquals("a1", timeline[1].messageId)
        assertEquals(setOf("scene.mood"), timeline[1].changedPaths)
        assertEquals(afterSecond, timeline[2].state)
    }

    @Test
    fun `a turn without its own snapshot falls back to the next pre-turn row`() {
        val s0 = scene(text("mood", "calm"))
        val between = scene(text("mood", "tense"))
        val last = scene(text("mood", "tired"))
        val messages = listOf(
            user("u1", s0),
            reply("a1", null),
            user("u2", between),
            reply("a2", last),
        )

        val timeline = SceneStateTimeline.build(messages, live = null)

        assertEquals(3, timeline.size)
        assertEquals(SceneStateEntryKind.AfterTurn, timeline[1].kind)
        assertEquals(1, timeline[1].turnNumber)
        assertEquals(between, timeline[1].state)
        // The snapshot lives on the next turn's user row.
        assertEquals("u2", timeline[1].messageId)
        assertEquals(setOf("scene.mood"), timeline[1].changedPaths)
    }

    @Test
    fun `a turn with no snapshot anywhere carries the latest document forward`() {
        val s0 = scene(text("mood", "calm"))
        val messages = listOf(user("u1", s0), reply("a1", null))

        val timeline = SceneStateTimeline.build(messages, live = null)

        assertEquals(2, timeline.size)
        assertEquals(SceneStateEntryKind.AfterTurn, timeline[1].kind)
        assertEquals(s0, timeline[1].state)
        assertNull(timeline[1].messageId)
        assertTrue(timeline[1].changedPaths.isEmpty())
    }

    @Test
    fun `rows with no usable snapshot are skipped rather than invented`() {
        val messages = listOf(
            user("u1", null),
            reply("a1", null),
            user("u2", null),
            reply("a2", null),
        )

        assertTrue(SceneStateTimeline.build(messages, null).isEmpty())
    }

    @Test
    fun `an undecodable snapshot is ignored`() {
        val messages = listOf(
            ChatMessageUi(id = "u1", fromUser = true, rpStateJson = "{not a document"),
            ChatMessageUi(id = "a1", fromUser = false, rpStateJson = "[]"),
        )

        assertTrue(SceneStateTimeline.build(messages, null).isEmpty())
    }

    @Test
    fun `an unfinished turn is not a stop`() {
        val start = scene(text("time", "dawn"))
        val messages = listOf(
            user("u1", start),
            ChatMessageUi(id = "a1", fromUser = false, isStreaming = true),
        )

        // The live document has not moved past the start either, so the one
        // stop is relabeled current instead of duplicated.
        val timeline = SceneStateTimeline.build(messages, live = start)
        assertEquals(1, timeline.size)
        assertEquals(SceneStateEntryKind.Current, timeline.single().kind)
        assertEquals("u1", timeline.single().messageId)
    }

    @Test
    fun `a changed scene field is reported by its path`() {
        val before = scene(text("time", "dawn"))
        val after = scene(text("time", "dusk"))

        assertEquals(
            setOf("scene.time"),
            SceneStateTimeline.changedStatePaths(before, after),
        )
    }

    @Test
    fun `a changed people field and a presence change are both reported`() {
        val before = scene(
            people = listOf(
                person("aria", present = true, fields = listOf(number("bond", 1.0))),
            ),
        )
        val after = scene(
            people = listOf(
                person("aria", present = false, fields = listOf(number("bond", 2.0))),
            ),
        )

        assertEquals(
            setOf("people.aria.present", "people.aria.bond"),
            SceneStateTimeline.changedStatePaths(before, after),
        )
    }

    @Test
    fun `a hidden flag change is reported for its field`() {
        val visible = scene(secret())
        val hidden = scene(secret().copy(hidden = true))

        assertEquals(
            setOf("scene.secret"),
            SceneStateTimeline.changedStatePaths(visible, hidden),
        )
    }

    @Test
    fun `an added field or person is reported, not ignored`() {
        val before = scene(text("time", "dawn"))
        val after = SceneState(
            scene = listOf(text("time", "dusk"), text("weather", "rain")),
            people = listOf(person("aria", present = true, fields = listOf(text("mood", "wary")))),
        )

        assertEquals(
            setOf("scene.time", "scene.weather", "people.aria.present", "people.aria.mood"),
            SceneStateTimeline.changedStatePaths(before, after),
        )
    }

    @Test
    fun `a document that only reorders or relabels is unchanged`() {
        val before = scene(text("time", "dawn"), text("weather", "clear"))
        val relabeled = scene(
            text("weather", "clear").copy(label = "Sky"),
            text("time", "dawn"),
        )

        assertTrue(SceneStateTimeline.changedStatePaths(before, relabeled).isEmpty())
    }

    @Test
    fun `the first stop has no changed paths`() {
        val start = scene(text("time", "dawn"))
        val timeline = SceneStateTimeline.build(listOf(user("u1", start)), start)

        assertEquals(1, timeline.size)
        assertTrue(timeline.single().changedPaths.isEmpty())
    }

    @Test
    fun `a turn stop carries the first user line as its preview`() {
        val start = scene(text("time", "dawn"))
        val after = scene(text("time", "dusk"))
        val text = "  第一行\nWe keep walking.\n"
        val timeline = SceneStateTimeline.build(
            messages = listOf(user("u1", start, text = text), reply("a1", after)),
            live = after,
        )

        assertEquals("第一行", timeline[1].preview)
        assertTrue(timeline[0].preview.isEmpty())
    }

    @Test
    fun `a long user line is truncated for the history strip`() {
        val start = scene(text("time", "dawn"))
        val after = scene(text("time", "dusk"))
        val timeline = SceneStateTimeline.build(
            messages = listOf(
                user("u1", start, text = "x".repeat(200)),
                reply("a1", after),
            ),
            live = after,
        )

        assertEquals(48, timeline[1].preview.length)
    }

    private fun secret(): StateField = StateField(
        id = "secret",
        label = "Secret",
        kind = StateValueKind.Text.id,
        text = "a",
    )

    private fun text(id: String, value: String): StateField = StateField(
        id = id,
        label = id,
        kind = StateValueKind.Text.id,
        text = value,
    )

    private fun number(id: String, value: Double): StateField = StateField(
        id = id,
        label = id,
        kind = StateValueKind.Number.id,
        number = value,
    )

    private fun person(
        id: String,
        present: Boolean = true,
        fields: List<StateField> = emptyList(),
    ): StatePerson = StatePerson(
        id = id,
        name = id.replaceFirstChar { it.uppercase() },
        present = present,
        fields = fields,
    )

    private fun scene(
        vararg fields: StateField,
        people: List<StatePerson> = emptyList(),
    ): SceneState = SceneState(scene = fields.toList(), people = people)

    private fun user(id: String, state: SceneState?, text: String = ""): ChatMessageUi =
        ChatMessageUi(
            id = id,
            fromUser = true,
            plainText = text,
            rpStateJson = state?.let { RoleplayCodec.encodeState(it) },
        )

    private fun reply(id: String, state: SceneState?): ChatMessageUi =
        ChatMessageUi(
            id = id,
            fromUser = false,
            plainText = "reply",
            rpStateJson = state?.let { RoleplayCodec.encodeState(it) },
        )
}
