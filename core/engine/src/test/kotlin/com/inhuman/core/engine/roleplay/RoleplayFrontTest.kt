package com.inhuman.core.engine.roleplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The page's front matter: display-only scene data.
 *
 * These pin the two ways it could stop being display configuration -- reaching
 * the prompt, or being written back unnormalised -- plus the validator's two
 * promises: no prose echoed, and limits named by field.
 */
class RoleplayFrontTest {

	@Test
	fun `blank front matter is no front matter`() {
		assertNull(RoleplayFront.normalize(null))
		assertNull(RoleplayFront.normalize(SceneFront()))
		assertNull(RoleplayFront.normalize(SceneFront(place = "  ", epigraph = " ")))
	}

	@Test
	fun `normalize trims and keeps the four fields`() {
		val front = RoleplayFront.normalize(
			SceneFront(
				place = "  旧宅门廊 ",
				time = " 黄昏",
				epigraph = " 雨落在檐上。 ",
				attribution = " 佚名 ",
			),
		)!!

		assertEquals("旧宅门廊", front.place)
		assertEquals("黄昏", front.time)
		assertEquals("雨落在檐上。", front.epigraph)
		assertEquals("佚名", front.attribution)
	}

	@Test
	fun `validate names each over-limit field without echoing the text`() {
		val longPlace = "p".repeat(RoleplayFrontLimits.PLACE_MAX + 1)
		val longEpigraph = "e".repeat(RoleplayFrontLimits.EPIGRAPH_MAX + 1)
		val issues = RoleplayFront.validate(
			SceneFront(place = longPlace, epigraph = longEpigraph),
		)

		assertTrue(issues.any { it.field == "front.place" && !it.warning })
		assertTrue(issues.any { it.field == "front.epigraph" && !it.warning })
		assertFalse(
			"the validator must not echo the prose",
			issues.joinToString { it.render() }.contains(longPlace),
		)
		assertFalse(issues.joinToString { it.render() }.contains(longEpigraph))
	}

	@Test
	fun `an attribution without an epigraph is a warning`() {
		val issues = RoleplayFront.validate(SceneFront(attribution = "佚名"))

		val issue = issues.single { it.field == "front.attribution" }
		assertTrue(issue.warning)
		assertFalse(issue.message.contains("佚名"))
	}

	@Test
	fun `describe reports set and length, never the text`() {
		val text = RoleplayFront.describe(
			SceneFront(place = "旧宅门廊", epigraph = "雨落在檐上。"),
		)

		assertTrue(text.contains("place 4/${RoleplayFrontLimits.PLACE_MAX}"))
		assertTrue(text.contains("time none"))
		assertTrue(text.contains("epigraph 6/${RoleplayFrontLimits.EPIGRAPH_MAX}"))
		assertTrue(text.contains("attribution none"))
		assertFalse(text.contains("旧宅门廊"))
		assertEquals("front: none", RoleplayFront.describe(null))
	}

	@Test
	fun `front matter survives the scene codec and is not story setting`() {
		val scene = RoleplayScene(world = "A drowned coast.", front = SceneFront(place = "门廊"))

		val decoded = RoleplayCodec.decodeScene(RoleplayCodec.encodeScene(scene))!!

		assertEquals(SceneFront(place = "门廊"), decoded.front)
		assertTrue(decoded.hasSetting)
	}

	@Test
	fun `a front-only scene is stored but renders no prompt block`() {
		val scene = RoleplayScene(front = SceneFront(epigraph = "雨落在檐上。"))

		assertFalse("front matter makes the scene worth storing", scene.isBlank)
		assertFalse("front matter is not story text", scene.hasSetting)
		assertNull(RoleplayPrompt.renderScene(scene, "Aster"))
		assertEquals(scene, RoleplayCodec.decodeScene(RoleplayCodec.encodeScene(scene)))
	}

	@Test
	fun `the prompt does not change when front matter is added`() {
		val without = RoleplayScene(world = "A drowned coast.")
		val with = without.copy(front = SceneFront(place = "门廊", epigraph = "雨。"))

		assertEquals(
			RoleplayPrompt.renderScene(without, "Aster"),
			RoleplayPrompt.renderScene(with, "Aster"),
		)
	}

	@Test
	fun `the published format names the front fields and their limits`() {
		val text = RoleplaySpec.text
		assertTrue(text.contains("FRONT"))
		assertTrue(text.contains("front"))
		assertTrue(text.contains(RoleplayFrontLimits.PLACE_MAX.toString()))
		assertTrue(text.contains(RoleplayFrontLimits.EPIGRAPH_MAX.toString()))
	}

	@Test
	fun `validateScene reports bad front matter`() {
		val result = RoleplayValidator.validateScene(
			"""{"world":"w","front":{"place":"${"p".repeat(RoleplayFrontLimits.PLACE_MAX + 1)}"}}""",
		)

		assertTrue(result.issues.any { it.field == "front.place" && !it.warning })
	}
}
