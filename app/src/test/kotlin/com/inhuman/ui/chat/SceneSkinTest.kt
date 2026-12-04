package com.inhuman.ui.chat

import androidx.compose.ui.unit.dp
import com.inhuman.core.engine.roleplay.RoleplayStage
import com.inhuman.core.engine.roleplay.SceneStage
import com.inhuman.core.engine.roleplay.StageAccent
import com.inhuman.core.engine.roleplay.StageDensity
import com.inhuman.core.engine.roleplay.StageFooter
import com.inhuman.core.engine.roleplay.StageGround
import com.inhuman.core.engine.roleplay.StageHeaderStyle
import com.inhuman.core.engine.roleplay.StageMargin
import com.inhuman.core.engine.roleplay.StageMood
import com.inhuman.core.engine.roleplay.StageOrnament
import com.inhuman.core.engine.roleplay.StagePanelField
import com.inhuman.core.engine.roleplay.StagePanelPlacement
import com.inhuman.core.engine.roleplay.StageParagraph
import com.inhuman.core.engine.roleplay.StageSheet
import com.inhuman.core.engine.roleplay.StageSpeech
import com.inhuman.core.engine.roleplay.StageTexture
import com.inhuman.core.engine.roleplay.StageTitleStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The app-side mapping from a stored stage to what the page paints.
 *
 * The colour values themselves are the engine's and are covered by
 * `RoleplayStageTest`; the risks here are different -- the wrong scheme was
 * chosen, an override was dropped, or an unknown stored value produced nothing
 * instead of the default page.
 */
class SceneSkinTest {

	@Test
	fun `no stage means no page skin`() {
		assertNull(sceneSkin(null, dark = false))
		assertNull(sceneSkin(SceneStage(), dark = false))
	}

	@Test
	fun `the light and dark schemes select their own palettes`() {
		val stage = SceneStage(mood = "ink")

		val light = sceneSkin(stage, dark = false)!!
		val dark = sceneSkin(stage, dark = true)!!

		assertEquals(StageMood.Ink.light, light.palette)
		assertEquals(StageMood.Ink.dark, dark.palette)
	}

	@Test
	fun `an accent override replaces the mood accent in both schemes`() {
		val stage = SceneStage(mood = "paper", accent = "cyan")

		assertEquals(StageAccent.Cyan.light, sceneSkin(stage, dark = false)!!.palette.accent)
		assertEquals(StageAccent.Cyan.dark, sceneSkin(stage, dark = true)!!.palette.accent)
	}

	@Test
	fun `the reading face defaults to serif and sans is honoured`() {
		assertTrue(sceneSkin(SceneStage(mood = "paper"), dark = false)!!.serif)
		assertFalse(sceneSkin(SceneStage(mood = "paper", typeface = "sans"), dark = false)!!.serif)
	}

	@Test
	fun `ornament kicker and panel are carried to the page`() {
		val skin = sceneSkin(
			SceneStage(
				mood = "ink",
				ornament = "seal",
				kicker = "第三场 · 内景",
				panel = listOf("time", "place"),
				panelValues = mapOf("time" to "黄昏", "place" to "旧宅门廊"),
			),
			dark = false,
		)!!

		assertEquals(StageOrnament.Seal, skin.ornament)
		assertEquals("第三场 · 内景", skin.kicker)
		assertEquals(2, skin.panel.size)
		assertEquals(
			listOf(StagePanelField.Time to "黄昏", StagePanelField.Place to "旧宅门廊"),
			skin.panelEntries,
		)
	}

	@Test
	fun `a panel field with no value is not shown`() {
		val skin = sceneSkin(
			SceneStage(panel = listOf("time", "bond"), panelValues = mapOf("time" to "黄昏")),
			dark = false,
		)!!

		assertEquals(listOf(StagePanelField.Time to "黄昏"), skin.panelEntries)
	}

	@Test
	fun `ground and density are resolved and an unknown value falls back`() {
		val skin = sceneSkin(
			SceneStage(mood = "night", ground = "room", density = "airy"),
			dark = true,
		)!!

		assertEquals(StageGround.Room, skin.ground)
		assertEquals(StageDensity.Airy, skin.density)
		// Density is spacing only: the page's gaps order compact < balanced < airy,
		// and the message gap stays wider than the block gap in every case.
		assertTrue(skin.messageSpacing > skin.blockSpacing)
		assertTrue(
			sceneSkin(SceneStage(density = "compact"), dark = false)!!.blockSpacing <
				sceneSkin(SceneStage(density = "balanced"), dark = false)!!.blockSpacing,
		)
		assertTrue(
			sceneSkin(SceneStage(density = "balanced"), dark = false)!!.blockSpacing <
				sceneSkin(SceneStage(density = "airy"), dark = false)!!.blockSpacing,
		)

		val fallback = sceneSkin(
			SceneStage(mood = "night", ground = "future-ground", density = "future-density"),
			dark = false,
		)!!
		assertEquals(StageGround.Plain, fallback.ground)
		assertEquals(StageDensity.Balanced, fallback.density)
		// The canonical stored form, so this release does not write a newer value back.
		assertEquals("plain", fallback.stage.ground)
		assertEquals("balanced", fallback.stage.density)
	}

	@Test
	fun `header style and status placement are resolved and fall back`() {
		val skin = sceneSkin(
			SceneStage(mood = "paper", header = "plate", panelPlacement = "header"),
			dark = false,
		)!!
		assertEquals(StageHeaderStyle.Plate, skin.header)
		assertEquals(StagePanelPlacement.Header, skin.panelPlacement)

		val fallback = sceneSkin(
			SceneStage(mood = "paper", header = "future", panelPlacement = "future"),
			dark = false,
		)!!
		assertEquals(StageHeaderStyle.Editorial, fallback.header)
		assertEquals(StagePanelPlacement.Footer, fallback.panelPlacement)
		assertEquals("editorial", fallback.stage.header)
		assertEquals("footer", fallback.stage.panelPlacement)
	}

	@Test
	fun `texture sheet title and footer are resolved and fall back`() {
		val skin = sceneSkin(
			SceneStage(
				mood = "terminal",
				texture = "scanline",
				sheet = "panel",
				title = "stamp",
				footer = "running",
			),
			dark = true,
		)!!

		assertEquals(StageTexture.Scanline, skin.texture)
		assertEquals(StageSheet.Panel, skin.sheet)
		assertEquals(StageTitleStyle.Stamp, skin.titleStyle)
		assertEquals(StageFooter.Running, skin.footer)

		val fallback = sceneSkin(
			SceneStage(
				mood = "paper",
				texture = "future-texture",
				sheet = "future-sheet",
				title = "future-title",
				footer = "future-footer",
			),
			dark = false,
		)!!
		assertEquals(StageTexture.None, fallback.texture)
		assertEquals(StageSheet.Edge, fallback.sheet)
		assertEquals(StageTitleStyle.Quiet, fallback.titleStyle)
		assertEquals(StageFooter.None, fallback.footer)
		assertEquals("none", fallback.stage.texture)
		assertEquals("edge", fallback.stage.sheet)
		assertEquals("quiet", fallback.stage.title)
		assertEquals("none", fallback.stage.footer)
	}

	@Test
	fun `paragraph speech and margin are resolved, fall back, and move the gutter`() {
		val skin = sceneSkin(
			SceneStage(mood = "paper", paragraph = "flush", speech = "bubble", margin = "generous"),
			dark = false,
		)!!
		assertEquals(StageParagraph.Flush, skin.paragraph)
		assertEquals(StageSpeech.Bubble, skin.speech)
		assertEquals(StageMargin.Generous, skin.margin)

		val fallback = sceneSkin(
			SceneStage(mood = "paper", paragraph = "future", speech = "future", margin = "future"),
			dark = false,
		)!!
		assertEquals(StageParagraph.Indent, fallback.paragraph)
		assertEquals(StageSpeech.Auto, fallback.speech)
		assertEquals(StageMargin.Regular, fallback.margin)
		// The stored form is canonical, so this release does not write a newer
		// value back into an older scene.
		assertEquals("indent", fallback.stage.paragraph)
		assertEquals("auto", fallback.stage.speech)
		assertEquals("regular", fallback.stage.margin)

		// The margin is a signed delta on the window's own gutter, clamped so a
		// tight page still keeps a margin.
		assertEquals(12.dp, StageMargin.Tight.delta() + 20.dp)
		assertEquals(20.dp, StageMargin.Regular.delta() + 20.dp)
		assertEquals(32.dp, StageMargin.Generous.delta() + 20.dp)
		val tight = sceneSkin(SceneStage(mood = "paper", margin = "tight"), dark = false)!!
		assertEquals(12.dp, tight.pageGutter(4.dp))
	}
}
