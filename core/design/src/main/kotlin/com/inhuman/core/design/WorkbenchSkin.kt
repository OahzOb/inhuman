package com.inhuman.core.design

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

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
	/**
	 * A printed work journal: masthead home, ruled reading column, footnotes,
	 * a writing-line composer and engraved icons. It is the first world whose
	 * difference is **composition**, not only colour and rhythm -- see
	 * [WorkbenchComposition] and `docs/proposals/app-composition.md`.
	 */
	Page,
	;

	companion object {
		fun fromStored(value: String?): WorkbenchSkin =
			entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: Workbench
	}
}

/**
 * The arrangement family a world draws in.
 *
 * A skin used to be tokens only: colour, corners, rhythm, a reading face. Those
 * axes cannot change where a masthead sits, whether messages are bubbles, or
 * what the composer looks like, so three skins necessarily read as three inkings
 * of one layout. A world now also names a composition; the screen composables
 * pick their arrangement from [LocalWorkbenchComposition], while behaviour,
 * state and callbacks stay in one implementation.
 *
 * [Workbench] is the original arrangement and must stay value-for-value
 * identical to the pre-composition code; [Page] is the print-journal world;
 * [Console] is the instrument bench: a session log and control panel.
 */
enum class WorkbenchComposition {
	/** Header rail, search field, indexed conversation list, bubbles, boxed composer. */
	Workbench,
	/** Masthead, contents block, ruled reading column, footnotes, writing-line composer. */
	Page,
	/** Status bar, indexed log rows, channel header, prompt-line composer. */
	Console,
	;
}

/** The arrangement a skin draws in. */
fun workbenchComposition(skin: WorkbenchSkin): WorkbenchComposition = when (skin) {
	WorkbenchSkin.Page -> WorkbenchComposition.Page
	WorkbenchSkin.Instrument -> WorkbenchComposition.Console
	WorkbenchSkin.Workbench,
	WorkbenchSkin.Manuscript,
	-> WorkbenchComposition.Workbench
}

/** Supplied once at the root next to the skin; screens read this, never the skin. */
val LocalWorkbenchComposition = staticCompositionLocalOf { WorkbenchComposition.Workbench }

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
	// The print journal keeps the original checked paper-and-ember pairing: its
	// difference is the composition and the letterpress reading face, not a new
	// colour -- a world may spend colour, but never invent it.
	WorkbenchSkin.Page -> WorkbenchIdentity(SurfaceFamily.Warm, ThemePalette.Ember, WorkbenchMaterial.None)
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
	// A printed page breathes: paragraph blocks separate more than chat bubbles
	// do, because the rules and the measure -- not the gaps -- are doing the
	// grouping. Collapsed rows keep the same 30dp tap-target floor.
	WorkbenchSkin.Page -> WorkbenchSpacing(
		betweenMessages = 20.dp,
		inMessage = 9.dp,
		betweenCollapsed = 6.dp,
		collapsedPadding = 7.dp,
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
	// Rules, not boxes: the slots exist so Material components still draw
	// something sane, but the Page composition gives them the smallest values
	// the world can carry.
	WorkbenchSkin.Page -> WorkbenchCorners(
		badge = 0.dp,
		chip = 2.dp,
		control = 2.dp,
		panel = 2.dp,
		bubble = 2.dp,
		pane = 2.dp,
		sheet = 2.dp,
	)
}

fun workbenchTexture(skin: WorkbenchSkin): WorkbenchTexture = when (skin) {
	WorkbenchSkin.Workbench -> WorkbenchTexture()
	// Softer rules on a softer page; the step grows so the grid stays quiet.
	WorkbenchSkin.Manuscript -> WorkbenchTexture(hairlineAlpha = 0.40f, gridStep = 64.dp)
	// Crisper rules and a finer grid: an instrument reads as calibrated.
	WorkbenchSkin.Instrument -> WorkbenchTexture(hairlineAlpha = 0.80f, gridStep = 24.dp)
	// A printed page has visible rules and a very quiet grid: the line is the
	// structure, so it is the strongest of the four worlds, while the grid
	// retreats to the widest step.
	WorkbenchSkin.Page -> WorkbenchTexture(hairlineAlpha = 0.72f, gridStep = 72.dp)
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
	// The printed page has no rounded boxes; components that Material draws
	// anyway get the squarest scale the world can carry without being an
	// Instrument clone.
	WorkbenchSkin.Page -> Shapes(
		extraSmall = RoundedCornerShape(0.dp),
		small = RoundedCornerShape(2.dp),
		medium = RoundedCornerShape(2.dp),
		large = RoundedCornerShape(4.dp),
		extraLarge = RoundedCornerShape(6.dp),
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
fun workbenchTypography(
	skin: WorkbenchSkin,
	base: Typography,
	serifFace: FontFamily?,
	/** The coding face for the console; null falls back to platform mono. */
	consoleFace: FontFamily? = null,
): Typography =
	when (skin) {
		WorkbenchSkin.Workbench -> base
		WorkbenchSkin.Manuscript -> {
			val family = serifFace ?: FontFamily.Serif
			fun TextStyle.dressed(): TextStyle = copy(fontFamily = family)
			base.copy(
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
		WorkbenchSkin.Page -> pageTypography(base, serifFace)
		WorkbenchSkin.Instrument -> consoleTypography(base, consoleFace)
	}

/**
 * The print journal's type scale: a serif reading voice with a display masthead.
 *
 * Unlike Manuscript (face only), a composition world is allowed to move the
 * scale -- the difference between a chat and a page is largely *size and
 * measure*. The constraints are the ones the window matrix already owns:
 * body text never below the app's 16sp floor (17sp here), line height stays
 * above 1.35x, labels keep the monospace metadata voice, and the measure caps
 * are applied by the screens, not the type scale, so they cannot be undone.
 */
private fun pageTypography(base: Typography, serifFace: FontFamily?): Typography {
	val family = serifFace ?: FontFamily.Serif
	fun reading(
		size: TextUnit,
		line: TextUnit,
		weight: FontWeight,
		spacing: TextUnit,
	): TextStyle = base.bodyLarge.copy(
		fontFamily = family,
		fontSize = size,
		lineHeight = line,
		fontWeight = weight,
		letterSpacing = spacing,
	)
	return base.copy(
		displayLarge = reading(48.sp, 54.sp, FontWeight.Bold, 0.2.sp),
		displayMedium = reading(42.sp, 48.sp, FontWeight.Bold, 0.2.sp),
		displaySmall = reading(36.sp, 42.sp, FontWeight.SemiBold, 0.3.sp),
		headlineLarge = reading(30.sp, 38.sp, FontWeight.SemiBold, 0.2.sp),
		headlineMedium = reading(28.sp, 36.sp, FontWeight.SemiBold, 0.2.sp),
		headlineSmall = reading(24.sp, 32.sp, FontWeight.SemiBold, 0.2.sp),
		titleLarge = reading(22.sp, 30.sp, FontWeight.SemiBold, 0.2.sp),
		titleMedium = reading(18.sp, 26.sp, FontWeight.SemiBold, 0.2.sp),
		titleSmall = reading(16.sp, 23.sp, FontWeight.SemiBold, 0.2.sp),
		bodyLarge = reading(17.sp, 31.sp, FontWeight.Normal, 0.2.sp),
		bodyMedium = reading(15.sp, 25.sp, FontWeight.Normal, 0.2.sp),
		bodySmall = reading(13.sp, 20.sp, FontWeight.Normal, 0.2.sp),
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

/**
 * The instrument bench's type scale.
 *
 * The console is a log, not a page: every slot is monospace and set tighter and
 * smaller than the reading scale, because the reader scans rows and channels
 * rather than paragraphs. Sizes stay inside the window matrix the app already
 * validates; a world may change the face and the proportions it draws with, not
 * the idea that a body line has to stay readable at a phone width.
 */
fun consoleTypography(base: Typography, monoFace: FontFamily? = null): Typography {
	fun slot(
		size: TextUnit,
		line: TextUnit,
		weight: FontWeight,
		spacing: TextUnit,
	): TextStyle = base.bodyLarge.copy(
		fontFamily = monoFace ?: FontFamily.Monospace,
		fontSize = size,
		lineHeight = line,
		fontWeight = weight,
		letterSpacing = spacing,
	)
	return base.copy(
		displayLarge = slot(30.sp, 36.sp, FontWeight.Bold, 1.4.sp),
		displayMedium = slot(26.sp, 32.sp, FontWeight.Bold, 1.2.sp),
		displaySmall = slot(22.sp, 28.sp, FontWeight.SemiBold, 1.0.sp),
		headlineLarge = slot(20.sp, 26.sp, FontWeight.SemiBold, 0.8.sp),
		headlineMedium = slot(18.sp, 24.sp, FontWeight.SemiBold, 0.7.sp),
		headlineSmall = slot(16.sp, 22.sp, FontWeight.SemiBold, 0.6.sp),
		titleLarge = slot(16.sp, 22.sp, FontWeight.SemiBold, 0.4.sp),
		titleMedium = slot(14.sp, 20.sp, FontWeight.SemiBold, 0.3.sp),
		titleSmall = slot(13.sp, 18.sp, FontWeight.SemiBold, 0.3.sp),
		bodyLarge = slot(14.sp, 22.sp, FontWeight.Normal, 0.1.sp),
		bodyMedium = slot(13.sp, 20.sp, FontWeight.Normal, 0.1.sp),
		bodySmall = slot(12.sp, 18.sp, FontWeight.Normal, 0.1.sp),
		labelLarge = slot(12.sp, 16.sp, FontWeight.SemiBold, 0.6.sp),
		labelMedium = slot(11.sp, 14.sp, FontWeight.SemiBold, 0.6.sp),
		labelSmall = slot(10.sp, 13.sp, FontWeight.SemiBold, 0.5.sp),
	)
}