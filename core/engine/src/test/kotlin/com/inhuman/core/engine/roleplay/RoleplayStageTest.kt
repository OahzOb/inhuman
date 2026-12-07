package com.inhuman.core.engine.roleplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The stage is the first surface whose author may be the agent, so these tests
 * pin the two things that make that safe: every combination is readable (the
 * palette floor), and an authoring mistake is a text the model can act on
 * rather than a page the user has to look at. They also pin that the stage is
 * display-only: it is stored with the scene, and it never reaches the prompt.
 */
class RoleplayStageTest {

	@Test
	fun `every mood and accent pair meets the contrast floor in both schemes`() {
		for (mood in StageMood.entries) {
			for (accent in StageAccent.entries) {
				for (dark in listOf(false, true)) {
					val palette = RoleplayStage.palette(mood, accent, dark)
					val scheme = if (dark) "dark" else "light"
					val where = "${mood.id}/$accent/$scheme"
					assertTrue(
						"$where text on background",
						RoleplayStage.contrastRatio(palette.text, palette.background) >=
							RoleplayStageLimits.TEXT_CONTRAST_MIN,
					)
					assertTrue(
						"$where text on surface",
						RoleplayStage.contrastRatio(palette.text, palette.surface) >=
							RoleplayStageLimits.TEXT_CONTRAST_MIN,
					)
					assertTrue(
						"$where muted on background",
						RoleplayStage.contrastRatio(palette.muted, palette.background) >=
							RoleplayStageLimits.SECONDARY_CONTRAST_MIN,
					)
					assertTrue(
						"$where muted on surface",
						RoleplayStage.contrastRatio(palette.muted, palette.surface) >=
							RoleplayStageLimits.SECONDARY_CONTRAST_MIN,
					)
					assertTrue(
						"$where accent on background",
						RoleplayStage.contrastRatio(palette.accent, palette.background) >=
							RoleplayStageLimits.SECONDARY_CONTRAST_MIN,
					)
				}
			}
		}
	}

	@Test
	fun `every mood is a distinct page material`() {
		// A duplicated palette would be a fifth name for the fourth world --
		// the exact failure the range work exists to remove. Plenty of moods
		// share a *role* (paper is warm, candy is warm) but no two pages may be
		// the same five colours in the same scheme.
		val pages = StageMood.entries.flatMap { listOf(it.light, it.dark) }
		assertEquals(pages.size, pages.toSet().size)
	}

	@Test
	fun `contrast ratio matches the WCAG anchors`() {
		assertEquals(21.0, RoleplayStage.contrastRatio(0xFF000000.toInt(), 0xFFFFFFFF.toInt()), 0.01)
		assertEquals(1.0, RoleplayStage.contrastRatio(0xFF123456.toInt(), 0xFF123456.toInt()), 0.0)
	}

	@Test
	fun `normalize fills defaults and drops unknown values`() {
		val stage = RoleplayStage.normalize(
			SceneStage(
				mood = "future-mood",
				presentation = "future-layout",
				ornament = "future-ornament",
				accent = "future-accent",
				typeface = "future-face",
				ground = "future-ground",
				density = "future-density",
				paragraph = "future-paragraph",
				speech = "future-speech",
				margin = "future-margin",
				header = "future-header",
				panelPlacement = "future-placement",
				kicker = "  The hall  ",
				panel = listOf("time", "future-field", "time"),
			),
		)!!

		assertEquals(RoleplayStage.VERSION, stage.version)
		assertEquals("paper", stage.mood)
		assertEquals("novel", stage.presentation)
		assertEquals("rule", stage.ornament)
		assertEquals("auto", stage.accent)
		assertEquals("serif", stage.typeface)
		assertEquals("plain", stage.ground)
		assertEquals("none", stage.texture)
		assertEquals("edge", stage.sheet)
		assertEquals("balanced", stage.density)
		assertEquals("indent", stage.paragraph)
		assertEquals("auto", stage.speech)
		assertEquals("regular", stage.margin)
		assertEquals("editorial", stage.header)
		assertEquals("quiet", stage.title)
		assertEquals("footer", stage.panelPlacement)
		assertEquals("none", stage.footer)
		assertEquals("The hall", stage.kicker)
		assertEquals(listOf("time"), stage.panel)
	}

	@Test
	fun `an explicit mood survives even when every other value is default`() {
		val stage = RoleplayStage.normalize(SceneStage(mood = "ink"))

		assertEquals("ink", stage?.mood)
	}

	@Test
	fun `an empty stage is not a stage`() {
		assertNull(RoleplayStage.normalize(null))
		assertNull(RoleplayStage.normalize(SceneStage()))
		assertNull(RoleplayStage.normalize(SceneStage(kicker = "   ", panel = listOf(" ", "  "))))
	}

	@Test
	fun `validate reports an unknown value without echoing it`() {
		val issues = RoleplayStage.validate(
			SceneStage(
				mood = "secret-mood",
				ground = "secret-ground",
				texture = "secret-texture",
				sheet = "secret-sheet",
				density = "secret-density",
				paragraph = "secret-paragraph",
				speech = "secret-speech",
				margin = "secret-margin",
				header = "secret-header",
				title = "secret-title",
				panelPlacement = "secret-placement",
				footer = "secret-footer",
			),
		)

		val issue = issues.single { it.field == "stage.mood" }
		assertFalse(issue.warning)
		assertTrue(issue.message.contains("paper"))
		assertTrue(issues.any { it.field == "stage.ground" && !it.warning })
		assertTrue(issues.any { it.field == "stage.texture" && !it.warning })
		assertTrue(issues.any { it.field == "stage.sheet" && !it.warning })
		assertTrue(issues.any { it.field == "stage.density" && !it.warning })
		assertTrue(issues.any { it.field == "stage.paragraph" && !it.warning })
		assertTrue(issues.any { it.field == "stage.speech" && !it.warning })
		assertTrue(issues.any { it.field == "stage.margin" && !it.warning })
		assertTrue(issues.any { it.field == "stage.header" && !it.warning })
		assertTrue(issues.any { it.field == "stage.title" && !it.warning })
		assertTrue(issues.any { it.field == "stage.panelPlacement" && !it.warning })
		assertTrue(issues.any { it.field == "stage.footer" && !it.warning })
		assertFalse(
			"the validator must not quote the authored value",
			issues.joinToString { it.render() }.contains("secret-"),
		)
	}

	@Test
	fun `screenplay and chat are published, accepted layouts`() {
		for (layout in StagePresentation.implemented) {
			val stage = RoleplayStage.normalize(SceneStage(presentation = layout.id))!!
			assertEquals(layout.id, stage.presentation)
			assertTrue(
				"layout ${layout.id}",
				RoleplayStage.validate(SceneStage(presentation = layout.id)).none { !it.warning },
			)
		}
		// A closed layout is not published, normalize keeps the stored id so the
		// data survives, and the validator reports it as unavailable instead of
		// silently drawing another page.
		if (!RoleplayFeatures.groupChat) {
			assertFalse(StagePresentation.implemented.contains(StagePresentation.Group))
			assertEquals(
				StagePresentation.Group.id,
				RoleplayStage.normalize(SceneStage(presentation = StagePresentation.Group.id))!!
					.presentation,
			)
			assertTrue(
				RoleplayStage.validate(SceneStage(presentation = StagePresentation.Group.id))
					.any { it.field == "stage.presentation" && !it.warning },
			)
			// The renderer asks `from`, not `fromOrNull`: a stored closed layout
			// draws as the ordinary page instead of failing to open.
			assertEquals(StagePresentation.Novel, StagePresentation.from(StagePresentation.Group.id))
		}
	}

	@Test
	fun `validate accepts every published option`() {
		for (mood in StageMood.entries) {
			assertTrue(
				"mood ${mood.id}",
				RoleplayStage.validate(SceneStage(mood = mood.id)).none { !it.warning },
			)
		}
		for (ornament in StageOrnament.entries) {
			assertTrue(RoleplayStage.validate(SceneStage(ornament = ornament.id)).none { !it.warning })
		}
		for (accent in StageAccent.entries) {
			assertTrue(RoleplayStage.validate(SceneStage(accent = accent.id)).none { !it.warning })
		}
		for (typeface in StageTypeface.entries) {
			assertTrue(RoleplayStage.validate(SceneStage(typeface = typeface.id)).none { !it.warning })
		}
		for (ground in StageGround.entries) {
			assertTrue(RoleplayStage.validate(SceneStage(ground = ground.id)).none { !it.warning })
		}
		for (texture in StageTexture.entries) {
			assertTrue(RoleplayStage.validate(SceneStage(texture = texture.id)).none { !it.warning })
		}
		for (sheet in StageSheet.entries) {
			assertTrue(RoleplayStage.validate(SceneStage(sheet = sheet.id)).none { !it.warning })
		}
		for (density in StageDensity.entries) {
			assertTrue(RoleplayStage.validate(SceneStage(density = density.id)).none { !it.warning })
		}
		for (paragraph in StageParagraph.entries) {
			assertTrue(RoleplayStage.validate(SceneStage(paragraph = paragraph.id)).none { !it.warning })
		}
		for (speech in StageSpeech.entries) {
			assertTrue(RoleplayStage.validate(SceneStage(speech = speech.id)).none { !it.warning })
		}
		for (margin in StageMargin.entries) {
			assertTrue(RoleplayStage.validate(SceneStage(margin = margin.id)).none { !it.warning })
		}
		for (style in StageHeaderStyle.entries) {
			assertTrue(RoleplayStage.validate(SceneStage(header = style.id)).none { !it.warning })
		}
		for (title in StageTitleStyle.entries) {
			assertTrue(RoleplayStage.validate(SceneStage(title = title.id)).none { !it.warning })
		}
		for (placement in StagePanelPlacement.entries) {
			assertTrue(
				RoleplayStage.validate(SceneStage(panelPlacement = placement.id)).none {
					!it.warning
				},
			)
		}
		for (footer in StageFooter.entries) {
			assertTrue(RoleplayStage.validate(SceneStage(footer = footer.id)).none { !it.warning })
		}
		for (field in StagePanelField.entries) {
			assertTrue(RoleplayStage.validate(SceneStage(panel = listOf(field.id))).none { !it.warning })
		}
		for (layout in StagePresentation.implemented) {
			assertTrue(
				RoleplayStage.validate(SceneStage(presentation = layout.id)).none { !it.warning },
			)
		}
	}

	@Test
	fun `a panel value without a field id is promoted into the strip`() {
		val stage = RoleplayStage.normalize(
			SceneStage(
				panel = listOf("time"),
				panelValues = mapOf("time" to " 黄昏 ", "place" to "旧宅门廊", "future" to "x", "mood" to "  "),
			),
		)!!

		// Display order: the authored ids first, then the values that had no id.
		// Unknown fields and blank values are dropped, and values are trimmed.
		assertEquals(listOf("time", "place"), stage.panel)
		assertEquals(mapOf("time" to "黄昏", "place" to "旧宅门廊"), stage.panelValues)
	}

	@Test
	fun `panel values are validated by length and field id`() {
		val tooLong = "v".repeat(RoleplayStageLimits.PANEL_VALUE_MAX + 1)
		val issues = RoleplayStage.validate(
			SceneStage(panel = listOf("time"), panelValues = mapOf("future" to "x", "time" to tooLong)),
		)

		assertTrue(issues.any { it.field == "stage.panelValues" && !it.warning })
		assertFalse(
			"the validator must not quote the value",
			issues.joinToString { it.render() }.contains(tooLong),
		)
	}

	@Test
	fun `immersive is a display flag that survives normalization`() {
		val stage = RoleplayStage.normalize(SceneStage(immersive = true, kicker = "黄昏"))!!

		assertTrue(stage.immersive)
		assertTrue(RoleplayStage.validate(SceneStage(immersive = true)).none { !it.warning })
	}

	@Test
	fun `an over-long kicker is reported, never truncated`() {
		val kicker = "k".repeat(RoleplayStageLimits.KICKER_MAX + 1)
		val issue = RoleplayStage.validate(SceneStage(kicker = kicker))
			.single { it.field == "stage.kicker" }

		assertFalse(issue.warning)
		assertTrue(issue.message.contains("${RoleplayStageLimits.KICKER_MAX + 1}"))
		assertTrue(issue.message.contains("${RoleplayStageLimits.KICKER_MAX}"))
		assertFalse("the validator must not echo the prose", issue.render().contains(kicker))
	}

	@Test
	fun `panel duplicates warn and are collapsed`() {
		val duplicates = RoleplayStage.validate(
			SceneStage(panel = listOf("time", "time")),
		)
		assertTrue(duplicates.any { it.field == "stage.panel" && it.warning })

		val stage = RoleplayStage.normalize(SceneStage(panel = listOf("time", "time", "place")))!!
		assertEquals(listOf("time", "place"), stage.panel)
	}

	@Test
	fun `the description is the author's feedback channel`() {
		val text = RoleplayStage.describe(
			SceneStage(
				mood = "ink",
				ground = "canopy",
				texture = "grain",
				sheet = "page",
				density = "compact",
				paragraph = "flush",
				speech = "bubble",
				margin = "generous",
				header = "plate",
				title = "display",
				panelPlacement = "header",
				footer = "running",
				kicker = "黄昏",
				panel = listOf("time", "place"),
				panelValues = mapOf("time" to "黄昏", "place" to "旧宅门廊"),
				immersive = true,
			),
		)

		assertTrue(text.contains("ink / novel"))
		assertTrue(text.contains("ground canopy"))
		assertTrue(text.contains("texture grain"))
		assertTrue(text.contains("sheet page"))
		assertTrue(text.contains("density compact"))
		assertTrue(text.contains("paragraph flush"))
		assertTrue(text.contains("speech bubble"))
		assertTrue(text.contains("margin generous"))
		assertTrue(text.contains("header plate"))
		assertTrue(text.contains("title display"))
		assertTrue(text.contains("placement header"))
		assertTrue(text.contains("footer running"))
		assertTrue(text.contains("kicker 2/${RoleplayStageLimits.KICKER_MAX}"))
		assertTrue(text.contains("panel time=黄昏, place=旧宅门廊"))
		assertTrue(text.contains("immersive yes"))
		assertTrue(text.contains("contrast light text"))
		assertEquals("stage: default (no stage set)", RoleplayStage.describe(null))
	}

	@Test
	fun `a scene keeps its stage across the codec`() {
		val stage = RoleplayStage.normalize(
			SceneStage(mood = "night", kicker = "Rain", panel = listOf("time")),
		)!!
		val scene = RoleplayScene(world = "A drowned coast.", stage = stage)

		val decoded = RoleplayCodec.decodeScene(RoleplayCodec.encodeScene(scene))!!

		assertEquals(scene, decoded)
	}

	@Test
	fun `a stage-only scene is stored but renders no prompt block`() {
		val stage = RoleplayStage.normalize(SceneStage(mood = "paper"))!!
		val scene = RoleplayScene(stage = stage)

		assertFalse("the stage makes the scene worth storing", scene.isBlank)
		assertFalse(scene.hasSetting)
		assertNull(RoleplayPrompt.renderScene(scene, "Aster"))
		assertEquals(scene, RoleplayCodec.decodeScene(RoleplayCodec.encodeScene(scene)))
	}

	@Test
	fun `the stage never changes the rendered prompt`() {
		val without = RoleplayScene(world = "A drowned coast.")
		val with = without.copy(stage = SceneStage(mood = "neon", kicker = "Dusk"))

		assertEquals(
			RoleplayPrompt.renderScene(without, "Aster"),
			RoleplayPrompt.renderScene(with, "Aster"),
		)
	}

	@Test
	fun `a stored unknown mood falls back instead of disabling the scene`() {
		val decoded = RoleplayCodec.decodeScene(
			"""{"world":"A drowned coast.","stage":{"mood":"future","kicker":"Dusk"}}""",
		)!!

		assertEquals("paper", decoded.stage?.mood)
		assertEquals("Dusk", decoded.stage?.kicker)
	}

	@Test
	fun `the published format names every stage option`() {
		val text = RoleplaySpec.text
		val ids = buildList {
			addAll(StageMood.entries.map { it.id })
			// Published layouts, not every enum entry: a closed one is absent.
			addAll(StagePresentation.implemented.map { it.id })
			addAll(StageOrnament.entries.map { it.id })
			addAll(StageAccent.entries.map { it.id })
			addAll(StageTypeface.entries.map { it.id })
			addAll(StageGround.entries.map { it.id })
			addAll(StageTexture.entries.map { it.id })
			addAll(StageSheet.entries.map { it.id })
			addAll(StageDensity.entries.map { it.id })
			addAll(StageParagraph.entries.map { it.id })
			addAll(StageSpeech.entries.map { it.id })
			addAll(StageMargin.entries.map { it.id })
			addAll(StageHeaderStyle.entries.map { it.id })
			addAll(StageTitleStyle.entries.map { it.id })
			addAll(StagePanelPlacement.entries.map { it.id })
			addAll(StageFooter.entries.map { it.id })
			addAll(StagePanelField.entries.map { it.id })
		}

		ids.forEach { id -> assertTrue("format text must name stage option $id", text.contains(id)) }
		assertTrue(text.contains("STAGE"))
		assertTrue(text.contains("appearance only"))
	}
}
