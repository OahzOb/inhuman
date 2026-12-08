package com.inhuman.core.design

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Typography
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A skin is data, so its contract can be checked on a plain JVM, the same way
 * the palette's is. Three things are pinned here:
 *
 * 1. The default skin equals the pre-skin look value for value -- an install
 *    that has never opened Settings must not move by a pixel.
 * 2. The skins are strictly ordered on every perceptual axis: Instrument is
 *    flatter and tighter, Manuscript rounder and airier. This is what answers
 *    "not just a recolour" in code -- a future skin that fails the ordering is
 *    the same world in new colours and must not be added.
 * 3. Manuscript moves only the reading *face*: every size, line height and
 *    weight is the app's, and the monospace metadata voice never moves.
 */
class WorkbenchSkinTest {

	private fun cornerValues(skin: WorkbenchSkin): List<Dp> = workbenchCorners(skin).let {
		listOf(it.badge, it.chip, it.control, it.panel, it.bubble, it.pane, it.sheet)
	}

	private data class TypeSlot(
		val name: String,
		val size: TextUnit,
		val line: TextUnit,
		val weight: FontWeight?,
	)

	private fun slots(t: Typography) = listOf(
		TypeSlot("displaySmall", t.displaySmall.fontSize, t.displaySmall.lineHeight, t.displaySmall.fontWeight),
		TypeSlot("headlineMedium", t.headlineMedium.fontSize, t.headlineMedium.lineHeight, t.headlineMedium.fontWeight),
		TypeSlot("titleLarge", t.titleLarge.fontSize, t.titleLarge.lineHeight, t.titleLarge.fontWeight),
		TypeSlot("titleMedium", t.titleMedium.fontSize, t.titleMedium.lineHeight, t.titleMedium.fontWeight),
		TypeSlot("bodyLarge", t.bodyLarge.fontSize, t.bodyLarge.lineHeight, t.bodyLarge.fontWeight),
		TypeSlot("bodyMedium", t.bodyMedium.fontSize, t.bodyMedium.lineHeight, t.bodyMedium.fontWeight),
		TypeSlot("bodySmall", t.bodySmall.fontSize, t.bodySmall.lineHeight, t.bodySmall.fontWeight),
		TypeSlot("labelLarge", t.labelLarge.fontSize, t.labelLarge.lineHeight, t.labelLarge.fontWeight),
		TypeSlot("labelMedium", t.labelMedium.fontSize, t.labelMedium.lineHeight, t.labelMedium.fontWeight),
		TypeSlot("labelSmall", t.labelSmall.fontSize, t.labelSmall.lineHeight, t.labelSmall.fontWeight),
	)

	@Test
	fun `the default skin equals the pre-skin literals`() {
		val shapes = workbenchShapes(WorkbenchSkin.Workbench)
		assertEquals(RoundedCornerShape(3.dp), shapes.extraSmall)
		assertEquals(RoundedCornerShape(6.dp), shapes.small)
		assertEquals(RoundedCornerShape(10.dp), shapes.medium)
		assertEquals(RoundedCornerShape(16.dp), shapes.large)
		assertEquals(RoundedCornerShape(22.dp), shapes.extraLarge)

		assertEquals(
			listOf(4.dp, 6.dp, 8.dp, 10.dp, 12.dp, 20.dp, 22.dp),
			cornerValues(WorkbenchSkin.Workbench),
		)

		val spacing = workbenchSpacing(WorkbenchSkin.Workbench)
		assertEquals(10.dp, spacing.betweenMessages)
		assertEquals(6.dp, spacing.inMessage)
		assertEquals(4.dp, spacing.betweenCollapsed)
		assertEquals(5.dp, spacing.collapsedPadding)

		val texture = workbenchTexture(WorkbenchSkin.Workbench)
		assertEquals(0.55f, texture.hairlineAlpha, 0.0001f)
		assertEquals(48.dp, texture.gridStep)

		// The CompositionLocals default-construct these same classes
		// (`staticCompositionLocalOf { WorkbenchSpacing() }` etc.), so a
		// forgotten provider can only reproduce the original look. `.current`
		// cannot be read outside composition, so the constructors are pinned
		// here instead.
	}

	@Test
	fun `stored preferences fall back to the original look`() {
		assertEquals(WorkbenchSkin.Workbench, WorkbenchSkin.fromStored(null))
		assertEquals(WorkbenchSkin.Workbench, WorkbenchSkin.fromStored("not-a-skin"))
		assertEquals(WorkbenchSkin.Manuscript, WorkbenchSkin.fromStored("manuscript"))
		assertEquals(WorkbenchSkin.Instrument, WorkbenchSkin.fromStored("INSTRUMENT"))
		assertEquals(WorkbenchSkin.Page, WorkbenchSkin.fromStored("page"))
	}

	@Test
	fun `only the composition worlds change the arrangement`() {
		// Composition is the axis the token-only skins do not have. Workbench
		// and Manuscript must stay on the original arrangement, or an untouched
		// install moves; Page prints and Console runs the bench.
		assertEquals(WorkbenchComposition.Page, workbenchComposition(WorkbenchSkin.Page))
		assertEquals(WorkbenchComposition.Console, workbenchComposition(WorkbenchSkin.Instrument))
		assertEquals(WorkbenchComposition.Workbench, workbenchComposition(WorkbenchSkin.Workbench))
		assertEquals(WorkbenchComposition.Workbench, workbenchComposition(WorkbenchSkin.Manuscript))
	}

	@Test
	fun `the console world types every slot in monospace`() {
		val console = workbenchTypography(WorkbenchSkin.Instrument, InhumanTypography, null)

		// A console is output, not prose: the whole scale is monospace.
		listOf(
			console.displaySmall,
			console.headlineMedium,
			console.titleSmall,
			console.bodyLarge,
			console.bodyMedium,
			console.labelMedium,
		).forEach { assertEquals(FontFamily.Monospace, it.fontFamily) }

		// Smaller than a page's reading column, but never below the app's
		// legibility floor for a body line.
		assertTrue(console.bodyLarge.fontSize >= 13.sp)
		assertTrue(console.bodyLarge.fontSize < InhumanTypography.bodyLarge.fontSize)
		// A log line is tighter than a page line: the reader scans rows.
		assertTrue(
			console.bodyLarge.lineHeight.value / console.bodyLarge.fontSize.value <
				(workbenchTypography(WorkbenchSkin.Page, InhumanTypography, FontFamily.Serif).bodyLarge.lineHeight.value /
					workbenchTypography(WorkbenchSkin.Page, InhumanTypography, FontFamily.Serif).bodyLarge.fontSize.value),
		)
	}
	@Test
	fun `the page world's letterpress scale respects the app's rules`() {
		val page = workbenchTypography(WorkbenchSkin.Page, InhumanTypography, FontFamily.Serif)

		// The whole reading column and the masthead are serif; the display
		// slots exist for the masthead, the body slots for the column.
		assertEquals(FontFamily.Serif, page.displaySmall.fontFamily)
		assertEquals(FontFamily.Serif, page.headlineMedium.fontFamily)
		assertEquals(FontFamily.Serif, page.bodyLarge.fontFamily)

		// Labels are chrome: the monospace metadata voice belongs to every
		// world, and a world may not repaint them as prose.
		assertEquals(FontFamily.Monospace, page.labelMedium.fontFamily)
		assertEquals(FontFamily.Monospace, page.labelSmall.fontFamily)

		// The app's reading floor holds: body text is never smaller than the
		// 16sp InhumanTypography bodyLarge, and its leading is generous enough
		// for a page of prose.
		assertTrue(page.bodyLarge.fontSize >= 16.sp)
		assertTrue(page.bodyLarge.lineHeight.value / page.bodyLarge.fontSize.value >= 1.35f)
		assertTrue(page.bodyMedium.fontSize >= 15.sp)

		// A composition world is *allowed* to move the scale (that is half of
		// what makes a page a page), but it must actually move something:
		// otherwise it is Manuscript again with a different name.
		assertTrue(page.titleLarge.fontSize != InhumanTypography.titleLarge.fontSize)
		assertTrue(page.bodyLarge.lineHeight > InhumanTypography.bodyLarge.lineHeight)

		// Colour is still chosen, not invented: the page world spends the
		// original checked pairing.
		val identity = workbenchIdentity(WorkbenchSkin.Page)
		assertEquals(SurfaceFamily.Warm, identity.surface)
		assertEquals(ThemePalette.Ember, identity.palette)
		assertEquals(WorkbenchMaterial.None, identity.material)
	}

	@Test
	fun `the skins are strictly ordered on every perceptual axis`() {
		// Corners: flat < workbench < soft, slot by slot.
		val flat = cornerValues(WorkbenchSkin.Instrument)
		val base = cornerValues(WorkbenchSkin.Workbench)
		val soft = cornerValues(WorkbenchSkin.Manuscript)
		(0..6).forEach { slot ->
			assertTrue("corner slot $slot", flat[slot] < base[slot] && base[slot] < soft[slot])
		}

		// The Material shape slots are the authored values exactly; equality
		// against the literal is stronger than an ordering and pins the scale
		// the Material components will draw.
		val flatShapes = workbenchShapes(WorkbenchSkin.Instrument)
		assertEquals(RoundedCornerShape(0.dp), flatShapes.extraSmall)
		assertEquals(RoundedCornerShape(1.dp), flatShapes.small)
		assertEquals(RoundedCornerShape(2.dp), flatShapes.medium)
		assertEquals(RoundedCornerShape(3.dp), flatShapes.large)
		assertEquals(RoundedCornerShape(4.dp), flatShapes.extraLarge)
		val softShapes = workbenchShapes(WorkbenchSkin.Manuscript)
		assertEquals(RoundedCornerShape(6.dp), softShapes.extraSmall)
		assertEquals(RoundedCornerShape(10.dp), softShapes.small)
		assertEquals(RoundedCornerShape(18.dp), softShapes.medium)
		assertEquals(RoundedCornerShape(24.dp), softShapes.large)
		assertEquals(RoundedCornerShape(30.dp), softShapes.extraLarge)

		// The vertical rhythm moves the same direction.
		val tight = workbenchSpacing(WorkbenchSkin.Instrument)
		val even = workbenchSpacing(WorkbenchSkin.Workbench)
		val airy = workbenchSpacing(WorkbenchSkin.Manuscript)
		assertTrue(tight.betweenMessages < even.betweenMessages && even.betweenMessages < airy.betweenMessages)
		assertTrue(tight.inMessage < even.inMessage && even.inMessage < airy.inMessage)
		assertTrue(tight.betweenCollapsed < even.betweenCollapsed && even.betweenCollapsed < airy.betweenCollapsed)
		assertTrue(tight.collapsedPadding < even.collapsedPadding && even.collapsedPadding < airy.collapsedPadding)

		// Hairlines: crisper for the instrument, softer for the manuscript.
		assertTrue(
			workbenchTexture(WorkbenchSkin.Instrument).hairlineAlpha >
				workbenchTexture(WorkbenchSkin.Workbench).hairlineAlpha
		)
		assertTrue(
			workbenchTexture(WorkbenchSkin.Workbench).hairlineAlpha >
				workbenchTexture(WorkbenchSkin.Manuscript).hairlineAlpha
		)
		// The grid is the one purely decorative surface: finer when flat,
		// quieter when airy.
		assertTrue(
			workbenchTexture(WorkbenchSkin.Instrument).gridStep <
				workbenchTexture(WorkbenchSkin.Workbench).gridStep
		)
		assertTrue(
			workbenchTexture(WorkbenchSkin.Workbench).gridStep <
				workbenchTexture(WorkbenchSkin.Manuscript).gridStep
		)
	}

	@Test
	fun `each skin is a world of checked colours and a material`() {
		val wb = workbenchIdentity(WorkbenchSkin.Workbench)
		val soft = workbenchIdentity(WorkbenchSkin.Manuscript)
		val flat = workbenchIdentity(WorkbenchSkin.Instrument)

		// The default world is exactly the untouched install's pairing.
		assertEquals(SurfaceFamily.Warm, wb.surface)
		assertEquals(ThemePalette.Ember, wb.palette)
		assertEquals(WorkbenchMaterial.None, wb.material)

		// Every pairing is drawn from the checked families and palettes, so
		// applying a theme cannot introduce a colour the contrast test has
		// not covered -- the whole safety argument in one loop.
		listOf(wb, soft, flat).forEach { identity ->
			assertTrue(SurfaceFamily.entries.contains(identity.surface))
			assertTrue(ThemePalette.entries.contains(identity.palette))
		}

		// The two new worlds are distinct grounds with distinct materials, so
		// a theme switch moves colour at a glance: a deep tan page and a
		// blue-black night panel, not two shades of off-white.
		assertEquals(SurfaceFamily.Parchment, soft.surface)
		assertEquals(WorkbenchMaterial.Grain, soft.material)
		assertEquals(SurfaceFamily.Night, flat.surface)
		assertEquals(ThemePalette.Indigo, flat.palette)
		assertEquals(WorkbenchMaterial.Scanline, flat.material)
	}

	@Test
	fun `manuscript moves only the reading face`() {
		val base = InhumanTypography
		val serif = FontFamily.Serif
		val dressed = workbenchTypography(WorkbenchSkin.Manuscript, base, serif)

		// The bundled face is spent when it exists and the platform serif when
		// it does not; the point is that the voice is never silently dropped.
		assertEquals(serif, dressed.bodyLarge.fontFamily)
		assertEquals(serif, workbenchTypography(WorkbenchSkin.Manuscript, base, null).bodyLarge.fontFamily)

		// Labels are chrome: the monospace metadata voice belongs to every skin.
		assertEquals(FontFamily.Monospace, dressed.labelMedium.fontFamily)
		assertEquals(FontFamily.Monospace, dressed.labelSmall.fontFamily)

		// The type scale is the app's: no skin may move a size, a line height
		// or a weight, because they were chosen against the window matrix and
		// the user's font scale.
		val baseSlots = slots(base)
		val dressedSlots = slots(dressed)
		(0 until baseSlots.size).forEach { i ->
			assertEquals("fontSize ${baseSlots[i].name}", baseSlots[i].size, dressedSlots[i].size)
			assertEquals("lineHeight ${baseSlots[i].name}", baseSlots[i].line, dressedSlots[i].line)
			assertEquals("fontWeight ${baseSlots[i].name}", baseSlots[i].weight, dressedSlots[i].weight)
		}

		// Workbench does not spend the serif at all; Instrument types the
		// console scale instead, pinned by the console test above.
		assertSame(base, workbenchTypography(WorkbenchSkin.Workbench, base, serif))
	}
}
