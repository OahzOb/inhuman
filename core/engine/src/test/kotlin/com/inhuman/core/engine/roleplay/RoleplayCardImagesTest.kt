package com.inhuman.core.engine.roleplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Card images are display data, but their *references* are file paths, and a
 * path is not prose: an absolute path, a URL or a traversal segment must be
 * refused by the validator rather than painted as a broken page.
 */
class RoleplayCardImagesTest {

	@Test
	fun `a card round-trips with its portrait and gallery`() {
		val card = RoleplayCard(
			description = "A lighthouse keeper.",
			avatar = "rp/cards/keeper/avatar.png",
			gallery = listOf("rp/cards/keeper/1.jpg", "rp/cards/keeper/2.webp"),
		)

		val decoded = RoleplayCodec.decodeCard(RoleplayCodec.encodeCard(card))

		assertEquals(card, decoded)
	}

	@Test
	fun `a card with only images is still a stored card`() {
		val card = RoleplayCard(avatar = "rp/cards/keeper/avatar.png")

		assertEquals(card, RoleplayCodec.decodeCard(RoleplayCodec.encodeCard(card)))
	}

	@Test
	fun `paths are trimmed, deduplicated and blanks dropped`() {
		val card = RoleplayCard(
			avatar = "  rp/cards/keeper/avatar.png ",
			gallery = listOf(" rp/cards/keeper/1.png ", "", "rp/cards/keeper/1.png"),
		)

		val normalized = RoleplayCardImages.normalize(card)

		assertEquals("rp/cards/keeper/avatar.png", normalized.avatar)
		assertEquals(listOf("rp/cards/keeper/1.png"), normalized.gallery)
	}

	@Test
	fun `workspace-relative image paths are accepted`() {
		listOf(
			"rp/cards/keeper/avatar.png",
			"generated/local/art.jpg",
			"a/b/c.jpeg",
			"x.webp",
			"g.gif",
		).forEach { path ->
			assertNull("expected $path to be accepted", RoleplayCardImages.problem(path))
		}
	}

	@Test
	fun `absolute, traversal, URL and non-image paths are refused`() {
		assertEquals(
			RoleplayCardImages.Problem.NotRelative,
			RoleplayCardImages.problem("/etc/passwd"),
		)
		assertEquals(
			RoleplayCardImages.Problem.NotRelative,
			RoleplayCardImages.problem("../outside.png"),
		)
		assertEquals(
			RoleplayCardImages.Problem.NotRelative,
			RoleplayCardImages.problem("rp/../outside.png"),
		)
		assertEquals(
			RoleplayCardImages.Problem.NotRelative,
			RoleplayCardImages.problem("C:/pictures/a.png"),
		)
		assertEquals(
			RoleplayCardImages.Problem.NotRelative,
			RoleplayCardImages.problem("rp\\cards\\a.png"),
		)
		assertEquals(
			RoleplayCardImages.Problem.NotRelative,
			RoleplayCardImages.problem("https://example.com/a.png"),
		)
		assertEquals(
			RoleplayCardImages.Problem.UnsupportedType,
			RoleplayCardImages.problem("rp/cards/a.txt"),
		)
		assertEquals(
			RoleplayCardImages.Problem.UnsupportedType,
			RoleplayCardImages.problem("rp/cards/a"),
		)
		assertEquals(
			RoleplayCardImages.Problem.Empty,
			RoleplayCardImages.problem("  "),
		)
		assertEquals(
			RoleplayCardImages.Problem.TooLong,
			RoleplayCardImages.problem(
				"rp/cards/" + "a".repeat(RoleplayLimits.IMAGE_PATH_MAX) + ".png",
			),
		)
	}

	@Test
	fun `the validator reports a bad reference and an over-full gallery`() {
		val badPath = RoleplayCodec.decodeCard(
			"""{"description":"Keeper","avatar":"../outside.png"}""",
		)!!
		val badFinding = RoleplayCardImages.findings(badPath).single()
		assertEquals("avatar", badFinding.field)
		assertEquals(RoleplayCardImages.Problem.NotRelative, badFinding.problem)

		val tooMany = RoleplayCard(
			description = "Keeper",
			gallery = List(RoleplayLimits.MAX_GALLERY + 1) { "rp/cards/$it.png" },
		)
		assertTrue(RoleplayCardImages.findings(tooMany).any {
			it.field == "gallery" && it.problem == RoleplayCardImages.Problem.TooMany
		})

		val result = RoleplayValidator.validateCard(
			"""{"description":"Keeper","gallery":["rp/cards/a.txt"]}""",
		)
		assertFalse(result.ok)
		assertTrue(result.issues.any { it.field == "gallery[0]" })
	}

	@Test
	fun `an image reference never reaches the prompt`() {
		val card = RoleplayCard(
			description = "A lighthouse keeper.",
			greeting = "You are late.",
			avatar = "rp/cards/keeper/avatar.png",
			gallery = listOf("rp/cards/keeper/1.png"),
		)
		val prompt = RoleplayPrompt.renderCard(card, "Aster").orEmpty()

		assertTrue(prompt.contains("lighthouse keeper"))
		assertFalse(prompt.contains("rp/cards"))
		assertFalse(prompt.contains("avatar"))
	}

	@Test
	fun `the format text names both image fields`() {
		val names = RoleplaySpec.cardFields.map { it.jsonName }
		assertTrue(names.contains("avatar"))
		assertTrue(names.contains("gallery"))
		assertNotNull(RoleplaySpec.exampleCard)
	}
}
