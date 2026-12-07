package com.inhuman.core.engine.roleplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The group-chat roster: canonical form, limits, prompt block and validation.
 *
 * The cast is text, so the interesting failures are structural: a nameless
 * member, a duplicate name (two avatars for one speaker), an over-long roster,
 * and a scene that stores a cast but renders no block.
 */
class RoleplayCastTest {

	@Test
	fun `normalize trims, drops nameless members and keeps the first duplicate`() {
		val cast = RoleplayCast.normalize(
			listOf(
				RoleplayCastMember(name = "  阿晚 ", persona = " dry "),
				RoleplayCastMember(name = "", persona = "orphan"),
				RoleplayCastMember(name = "阿晚", persona = "second"),
				RoleplayCastMember(name = "陈叔"),
			),
		)

		assertEquals(listOf("阿晚" to "dry", "陈叔" to ""), cast.map { it.name to it.persona })
	}

	@Test
	fun `two members make a group and one does not`() {
		assertFalse(RoleplayCast.isGroup(emptyList()))
		assertFalse(RoleplayCast.isGroup(listOf(RoleplayCastMember(name = "阿晚"))))
		assertFalse(RoleplayCast.isGroup(listOf(RoleplayCastMember(name = " "))))
		assertTrue(
			RoleplayCast.isGroup(
				listOf(RoleplayCastMember(name = "阿晚"), RoleplayCastMember(name = "陈叔")),
			),
		)
	}

	@Test
	fun `the scene's character is the first implicit member`() {
		val roster = RoleplayCast.roster(listOf(RoleplayCastMember(name = "陈叔")), "阿晚")

		assertEquals(listOf("阿晚", "陈叔"), roster.map { it.name })
		assertTrue(RoleplayCast.isGroup(listOf(RoleplayCastMember(name = "陈叔")), "阿晚"))

		// A cast that already names the character is not duplicated.
		val explicit = RoleplayCast.roster(listOf(RoleplayCastMember(name = "阿晚")), "阿晚")
		assertEquals(listOf("阿晚"), explicit.map { it.name })
	}

	@Test
	fun `scene limits cover count, name, persona and total`() {
		val tooMany = (1..RoleplayLimits.MAX_CAST + 1).map { RoleplayCastMember(name = "m$it") }
		assertTrue(
			RoleplayLimits.sceneErrors(RoleplayScene(cast = tooMany))
				.any { it.field == RoleplayField.Cast },
		)
		val longName = RoleplayCastMember(name = "n".repeat(RoleplayLimits.CAST_NAME_MAX + 1))
		assertTrue(
			RoleplayLimits.sceneErrors(RoleplayScene(cast = listOf(longName)))
				.any { it.field == RoleplayField.Cast },
		)
		val longPersona = RoleplayCastMember(
			name = "阿晚",
			persona = "p".repeat(RoleplayLimits.CAST_PERSONA_MAX + 1),
		)
		assertTrue(
			RoleplayLimits.sceneErrors(RoleplayScene(cast = listOf(longPersona)))
				.any { it.field == RoleplayField.Cast },
		)
		assertTrue(RoleplayLimits.sceneErrors(RoleplayScene(cast = listOf(longPersona))).isNotEmpty())
	}

	@Test
	fun `the prompt lists the cast and switches the rules to group`() {
		val scene = RoleplayScene(
			world = "A late counter.",
			cast = listOf(
				RoleplayCastMember(name = "阿晚", persona = "Dry, precise."),
				RoleplayCastMember(name = "陈叔", persona = "Warm, slow."),
			),
		)

		if (!RoleplayFeatures.groupChat) {
			// The feature is closed: the roster is kept in the data but nothing
			// opens it for the model or the page.
			assertNull(RoleplayPrompt.renderCast(scene, "阿晚"))
			val sections = RoleplayPrompt.systemSections(RoleplayCard(), scene, "阿晚")
			assertFalse(sections.any { it.startsWith(RoleplayPrompt.GROUP_MARKER) })
			assertFalse(sections.any { it.contains("group chat") })
			return
		}

		val block = RoleplayPrompt.renderCast(scene, "阿晚")!!
		assertTrue(block.startsWith(RoleplayPrompt.GROUP_MARKER))
		assertTrue(block.contains("- 阿晚: Dry, precise."))
		assertTrue(block.contains("- 陈叔: Warm, slow."))
		assertTrue(block.contains("Never write the player's"))

		assertTrue(RoleplayPrompt.renderRules("阿晚", group = true).contains("group chat"))
		assertFalse(RoleplayPrompt.renderRules("阿晚").contains("group chat"))

		val sections = RoleplayPrompt.systemSections(RoleplayCard(), scene, "阿晚")
		assertTrue(sections.any { it.startsWith(RoleplayPrompt.GROUP_MARKER) })
	}

	@Test
	fun `a single member renders no group block`() {
		assertNull(
			RoleplayPrompt.renderCast(
				RoleplayScene(cast = listOf(RoleplayCastMember(name = "阿晚"))),
				"",
			),
		)
		assertNull(RoleplayPrompt.renderCast(RoleplayScene(), ""))
		// The character alone is not a group either.
		assertNull(RoleplayPrompt.renderCast(RoleplayScene(), "阿晚"))
	}

	@Test
	fun `a cast-only scene is stored and survives the codec`() {
		val scene = RoleplayScene(cast = listOf(RoleplayCastMember(name = "阿晚", persona = "Dry.")))

		assertFalse(scene.isBlank)
		val decoded = RoleplayCodec.decodeScene(RoleplayCodec.encodeScene(scene))!!
		assertEquals("阿晚", decoded.cast.single().name)
	}

	@Test
	fun `the validator reports a duplicate name without echoing it`() {
		val result = RoleplayValidator.validateScene(
			"""{"cast":[{"name":"same"},{"name":"same"}]}""",
		)

		if (!RoleplayFeatures.groupChat) {
			// A stored roster is not authored while the feature is closed, so it
			// is not a finding either.
			assertFalse(result.issues.any { it.field == "cast" })
			return
		}
		assertTrue(result.issues.any { it.field == "cast" && !it.warning })
		assertFalse(
			"the validator must not quote the authored name",
			result.issues.joinToString { it.render() }.contains("same"),
		)
	}
}
