package com.inhuman.core.design

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * A whole visual world, not one axis.
 *
 * A skin is the theme-store shape of this app's look: choosing one swaps the
 * ground colour pairing, the signal accent, the corner scale, the vertical
 * rhythm, the reading face, the hairline's weight, the empty-canvas material
 * and the grid step together, so the app reads as a different instrument
 * rather than the same one re-tuned. Each entry is a complete, named preset
 * whose every value this file owns; the user picks a name, never a number.
 *
 * **Colour is chosen, never invented.** A skin's pairing is always one of the
 * checked [SurfaceFamily] × [ThemePalette] combinations, so applying a theme
 * cannot introduce a colour `PaletteContrastTest` has not already covered --
 * the same guarantee the scene stages make with their palettes. The palette,
 * surface and mode rows stay live below the skin row: they are the fine-tune
 * within a world, and choosing a skin simply sets them to that world's
 * defaults.
 *
 * This is presentation state. No tool, approval, capability or workspace rule
 * reads it, and it never enters a request or a transcript.
 */
enum class WorkbenchSkin {
	/** The original look. Every token equals the pre-skin literal, pinned by test. */
	Workbench,
	/** Brown ink on parchment, a serif reading face, soft corners and paper grain. */
	Manuscript,
	/** Cool graphite and an indigo signal, flat corners, a fine grid and scanlines. */
	Instrument,
	;

	companion object {
		fun fromStored(value: String?): WorkbenchSkin =
			entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: Workbench
	}
}

/**
 * The empty-canvas material a skin paints behind its grid.
 *
 * The lines and dots come from the outline colour at hairline-grade alpha, the
 * same rule the scene textures follow: a blend of checked colours at ink too
 * faint to read as content, so the material cannot lower any contrast floor.
 */
enum class WorkbenchMaterial {
	None,
	/** A fine, deterministic paper grain. */
	Grain,
	/** Fine horizontal lines, like an instrument's face. */
	Scanline,
	;
}

/**
 * A skin's colour pairing and material: which already-checked ground and
 * accent the world is built from.
 */
data class WorkbenchIdentity(
	val surface: SurfaceFamily,
	val palette: ThemePalette,
	val material: WorkbenchMaterial,
)

fun workbenchIdentity(skin: WorkbenchSkin): WorkbenchIdentity = when (skin) {
	// The original look, exactly what an untouched install already has.
	WorkbenchSkin.Workbench -> WorkbenchIdentity(SurfaceFamily.Warm, ThemePalette.Ember, WorkbenchMaterial.None)
	// A deep tan parchment page: a different room, not the same room re-lit,
	// with ember ink and a serif reading face.
	WorkbenchSkin.Manuscript -> WorkbenchIdentity(SurfaceFamily.Parchment, ThemePalette.Ember, WorkbenchMaterial.Grain)
	// A night lab: blue-black panel in both schemes, an indigo signal,
	// flat corners and a fine grid.
	WorkbenchSkin.Instrument -> WorkbenchIdentity(SurfaceFamily.Night, ThemePalette.Indigo, WorkbenchMaterial.Scanline)
}

/**
 * The app's vertical rhythm, in one place.
 *
 * These are the values `Layout.Space` serves; they are data rather than
 * constants so a skin can move the whole app's rhythm at once, the same way
 * `Layout.Space` once centralised literals that had drifted across three
 * screens. [Workbench] equals the pre-skin rhythm exactly.
 */
data class WorkbenchSpacing(
	val betweenMessages: Dp = 10.dp,
	val inMessage: Dp = 6.dp,
	val betweenCollapsed: Dp = 4.dp,
	val collapsedPadding: Dp = 5.dp,
)

/**
 * The corner scale for surfaces the Material `Shapes` slots cannot express.
 *
 * The audited call sites used to hardcode these as literals; they are tokens
 * now so a skin moves them together. [Workbench] equals the pre-skin literal
 * for every slot, so an existing install does not move by a single pixel.
 */
data class WorkbenchCorners(
	/** Small badges: PAID, REWIND, REMOTE and other tags. */
	val badge: Dp = 4.dp,
	/** Small inline chips and mono meta pills. */
	val chip: Dp = 6.dp,
	/** Controls: the context gauge, collapsible rows, smaller cards. */
	val control: Dp = 8.dp,
	/** Bordered panels and bubble surfaces. */
	val panel: Dp = 10.dp,
	/** Larger blocks inside sheets and the composer surface. */
	val bubble: Dp = 12.dp,
	/** The rounded edge of a wide two-pane window. */
	val pane: Dp = 20.dp,
	/** Bottom sheets and the largest surfaces. */
	val sheet: Dp = 22.dp,
)

/** The hairline's ink strength, and the empty-canvas grid's step. */
data class WorkbenchTexture(
	val hairlineAlpha: Float = 0.55f,
	val gridStep: Dp = 48.dp,
)

/** Supplied once at the root; `Layout.Space` and the shared chrome read these. */
val LocalWorkbenchSpacing = staticCompositionLocalOf { WorkbenchSpacing() }
val LocalWorkbenchCorners = staticCompositionLocalOf { WorkbenchCorners() }
val LocalWorkbenchSkin = staticCompositionLocalOf { WorkbenchSkin.Workbench }

fun workbenchSpacing(skin: WorkbenchSkin): WorkbenchSpacing = when (skin) {
	WorkbenchSkin.Workbench -> WorkbenchSpacing()
	WorkbenchSkin.Manuscript -> WorkbenchSpacing(
		betweenMessages = 16.dp,
		inMessage = 9.dp,
		betweenCollapsed = 6.dp,
		collapsedPadding = 8.dp,
	)
	WorkbenchSkin.Instrument -> WorkbenchSpacing(
		betweenMessages = 7.dp,
		inMessage = 4.dp,
		betweenCollapsed = 2.dp,
		// Not lower than 4: docs/07 B42 records the collapsed-row tap target
		// as an owner decision at ~30dp; a skin may tighten it but not
		// silently re-litigate that floor.
		collapsedPadding = 4.dp,
	)
}

fun workbenchCorners(skin: WorkbenchSkin): WorkbenchCorners = when (skin) {
	WorkbenchSkin.Workbench -> WorkbenchCorners()
	WorkbenchSkin.Manuscript -> WorkbenchCorners(
		badge = 8.dp,
		chip = 10.dp,
		control = 16.dp,
		panel = 18.dp,
		bubble = 22.dp,
		pane = 28.dp,
		sheet = 30.dp,
	)
	WorkbenchSkin.Instrument -> WorkbenchCorners(
		badge = 0.dp,
		chip = 1.dp,
		control = 2.dp,
		panel = 3.dp,
		bubble = 4.dp,
		pane = 6.dp,
		sheet = 4.dp,
	)
}

fun workbenchTexture(skin: WorkbenchSkin): WorkbenchTexture = when (skin) {
	WorkbenchSkin.Workbench -> WorkbenchTexture()
	// Softer rules on a softer page; the step grows so the grid stays quiet.
	WorkbenchSkin.Manuscript -> WorkbenchTexture(hairlineAlpha = 0.40f, gridStep = 64.dp)
	// Crisper rules and a finer grid: an instrument reads as calibrated.
	WorkbenchSkin.Instrument -> WorkbenchTexture(hairlineAlpha = 0.80f, gridStep = 24.dp)
}

/**
 * The Material `Shapes` slots, per skin.
 *
 * These cover every component that reads the theme's shapes -- dialogs, chips,
 * switches, progress, cards -- which is most of the app's chrome without a
 * single call-site change. [WorkbenchSkin.Workbench] equals the old
 * `InhumanShapes` exactly.
 */
fun workbenchShapes(skin: WorkbenchSkin): Shapes = when (skin) {
	WorkbenchSkin.Workbench -> Shapes(
		extraSmall = RoundedCornerShape(3.dp),
		small = RoundedCornerShape(6.dp),
		medium = RoundedCornerShape(10.dp),
		large = RoundedCornerShape(16.dp),
		extraLarge = RoundedCornerShape(22.dp),
	)
	WorkbenchSkin.Manuscript -> Shapes(
		extraSmall = RoundedCornerShape(6.dp),
		small = RoundedCornerShape(10.dp),
		medium = RoundedCornerShape(18.dp),
		large = RoundedCornerShape(24.dp),
		extraLarge = RoundedCornerShape(30.dp),
	)
	WorkbenchSkin.Instrument -> Shapes(
		extraSmall = RoundedCornerShape(0.dp),
		small = RoundedCornerShape(1.dp),
		medium = RoundedCornerShape(2.dp),
		large = RoundedCornerShape(3.dp),
		extraLarge = RoundedCornerShape(4.dp),
	)
}

/**
 * The reading face, applied to the app's type scale.
 *
 * Only the face moves: sizes, weights and line heights are the app's, chosen
 * against the window matrix and the user's font scale, and a skin must not be
 * able to undo that. [serifFace] is supplied by the app layer because
 * `res/font` resources live there; `null` means "no bundled serif", and
 * Manuscript falls back to the platform serif rather than silently losing its
 * voice. Labels never move: they are chrome, and the monospace metadata voice
 * is part of every skin -- the same line `SceneTheme` drew for scene pages.
 */
fun workbenchTypography(skin: WorkbenchSkin, base: Typography, serifFace: FontFamily?): Typography {
	if (skin != WorkbenchSkin.Manuscript) return base
	val family = serifFace ?: FontFamily.Serif
	fun TextStyle.dressed(): TextStyle = copy(fontFamily = family)
	return base.copy(
		displayLarge = base.displayLarge.dressed(),
		displayMedium = base.displayMedium.dressed(),
		displaySmall = base.displaySmall.dressed(),
		headlineLarge = base.headlineLarge.dressed(),
		headlineMedium = base.headlineMedium.dressed(),
		headlineSmall = base.headlineSmall.dressed(),
		titleLarge = base.titleLarge.dressed(),
		titleMedium = base.titleMedium.dressed(),
		titleSmall = base.titleSmall.dressed(),
		bodyLarge = base.bodyLarge.dressed(),
		bodyMedium = base.bodyMedium.dressed(),
		bodySmall = base.bodySmall.dressed(),
	)
}

/**
 * The one colour a skin may mix: hairline ink, always from the outline slot.
 *
 * A stronger or softer rule is a perceptual choice, not a text choice, so it
 * is expressed as an alpha over the checked `outline` colour rather than a new
 * colour value. The outline slots stay hairline-grade for every skin, and no
 * text slot is ever drawn from this.
 */
fun workbenchHairline(skin: WorkbenchSkin, outline: Color): Color =
	outline.copy(alpha = workbenchTexture(skin).hairlineAlpha)
