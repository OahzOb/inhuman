package com.inhuman.ui.page

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A terminal theme is a promise about contrast, not only a mood: the text, the
 * role inks and the dim metadata all have to be readable on the ground the
 * scheme ships. Terminal has no ground of its own (it inherits the skin, which
 * `PaletteContrastTest` already checks), so it is skipped here.
 */
class ConsolePaletteContrastTest {

	@Test
	fun `every explicit ground carries readable text and role inks`() {
		ConsoleScheme.entries
			.filter { it.palette.background != null }
			.forEach { scheme ->
				val palette = scheme.palette
				val ground = palette.background!!
				val body = palette.text ?: error("${scheme.name} has no text colour")
				val muted = palette.muted ?: error("${scheme.name} has no muted colour")
				assertTrue(
					"${scheme.name}: body text ${contrastRatio(body, ground)}",
					contrastRatio(body, ground) >= 6.5,
				)
				listOf(
					"prompt" to palette.prompt,
					"user" to palette.user,
					"bot" to palette.bot,
					"exec" to palette.exec,
					"fail" to palette.fail,
				).forEach { (role, ink) ->
					assertTrue(
						"${scheme.name}: $role ${contrastRatio(ink, ground)}",
						contrastRatio(ink, ground) >= 4.5,
					)
				}
				assertTrue(
					"${scheme.name}: muted ${contrastRatio(muted, ground)}",
					contrastRatio(muted, ground) >= 3.0,
				)
			}
	}

	@Test
	fun `light schemes really declare light grounds`() {
		assertTrue(ConsoleScheme.SolarisLight.palette.isLight)
		assertTrue(ConsoleScheme.GnomeLight.palette.isLight)
		assertTrue(ConsoleScheme.UbuntuLight.palette.isLight)
		assertTrue(ConsoleScheme.GruvboxLight.palette.isLight)
		assertTrue(!ConsoleScheme.Dracula.palette.isLight)
		assertTrue(!ConsoleScheme.Terminal.palette.isLight)
	}

	@Test
	fun `terminal keeps the skin scheme and a theme replaces it whole`() {
		val base = androidx.compose.material3.lightColorScheme()
		org.junit.Assert.assertSame(base, ConsoleScheme.Terminal.palette.materialScheme(base))
		val dracula = ConsoleScheme.Dracula.palette.materialScheme(base)
		val palette = ConsoleScheme.Dracula.palette
		org.junit.Assert.assertEquals(palette.background, dracula.background)
		org.junit.Assert.assertEquals(palette.surface, dracula.surface)
		org.junit.Assert.assertEquals(palette.text, dracula.onBackground)
		org.junit.Assert.assertEquals(palette.prompt, dracula.primary)
		val light = ConsoleScheme.GnomeLight.palette.materialScheme(base)
		org.junit.Assert.assertEquals(ConsoleScheme.GnomeLight.palette.background, light.background)
		org.junit.Assert.assertEquals(ConsoleScheme.GnomeLight.palette.text, light.onSurface)
	}
}
