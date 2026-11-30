package com.inhuman.ui.chat

import com.inhuman.core.engine.roleplay.RoleplayPrompt
import com.inhuman.core.engine.roleplay.RoleplayStageLimits
import com.inhuman.core.engine.roleplay.SceneStage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The status-strip protocol line.
 *
 * The line is machine data: the model writes it as the last line of a scene
 * reply, the app hides it from the story and uses it to update the page's strip.
 * Two failures are load-bearing here -- a partial marker flickering into the
 * narrative while a reply streams, and a malformed line taking the whole story
 * with it. The tests pin both, plus the merge rule that the model cannot add a
 * field the author did not choose.
 */
class SceneStateTrailerTest {

	private val strip = SceneStage(
		panel = listOf("time", "place"),
		panelValues = mapOf("time" to "02:14", "place" to "The drowned coast"),
	)

	@Test
	fun `a trailer is split off the story text`() {
		val split = splitSceneState("雨停了。\n\n$TRAILER time=02:20; place=The railing")

		assertEquals("雨停了。", split.visible)
		assertTrue(split.markerFound)
		assertEquals(mapOf("time" to "02:20", "place" to "The railing"), split.values)
	}

	@Test
	fun `a trailer with an unknown or malformed pair drops only that pair`() {
		val split = splitSceneState(
			"Hello.\n$TRAILER time=黄昏; future=x; bond; mood=; place=廊下",
		)

		assertEquals(mapOf("time" to "黄昏", "place" to "廊下"), split.values)
	}

	@Test
	fun `values are trimmed and capped`() {
		val long = "v".repeat(RoleplayStageLimits.PANEL_VALUE_MAX + 10)
		val split = splitSceneState("x\n$TRAILER time=  $long  ")

		assertEquals(RoleplayStageLimits.PANEL_VALUE_MAX, split.values.getValue("time").length)
	}

	@Test
	fun `a marker only counts at the start of a line`() {
		val text = "She says $TRAILER time=now and leaves."
		val split = splitSceneState(text)

		assertFalse(split.markerFound)
		assertEquals(text, split.visible)
	}

	@Test
	fun `a word beginning with the marker is not a trailer`() {
		val text = "The grid says ${RoleplayPrompt.STATE_TRAILER}x is invalid."
		assertFalse(splitSceneState(text).markerFound)
	}

	@Test
	fun `streaming hides a partial marker as soon as it starts`() {
		assertEquals("雨停了。", sceneStateVisible("雨停了。\n@"))
		assertEquals("雨停了。", sceneStateVisible("雨停了。\n@@sta"))
		assertEquals("雨停了。", sceneStateVisible("雨停了。\n@@state time=0"))
		// A word that merely starts with @ is still story text.
		assertEquals("@someone waves.", sceneStateVisible("@someone waves."))
	}

	@Test
	fun `a completed trailer stays hidden while streaming`() {
		val visible = sceneStateVisible("雨停了。\n$TRAILER time=02:20")
		assertEquals("雨停了。", visible)
	}

	@Test
	fun `the merge only touches fields already on the strip`() {
		val updated = strip.withSceneState(mapOf("time" to "02:20", "mood" to "压抑"))!!

		assertEquals("02:20", updated.panelValues["time"])
		// Not on the strip, so invisible even though it is a known field.
		assertFalse(updated.panelValues.containsKey("mood"))
		assertEquals("The drowned coast", updated.panelValues["place"])
	}

	@Test
	fun `an unchanged value is not a write`() {
		assertNull(strip.withSceneState(mapOf("time" to "02:14")))
		assertNull(strip.withSceneState(emptyMap()))
		assertNull(SceneStage().withSceneState(mapOf("time" to "02:20")))
	}
}

private const val TRAILER = RoleplayPrompt.STATE_TRAILER
