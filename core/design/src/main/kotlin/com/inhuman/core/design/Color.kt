package com.inhuman.core.design

import androidx.compose.ui.graphics.Color

/**
 * A deliberately small palette.
 *
 * A chat app is mostly text on a quiet background, so the accent is spent in
 * very few places: the primary action, a selected row, the send control, and a
 * live status dot. The neutrals are warm rather than blue-grey; blue-grey reads
 * as a stock developer tool, while a warm graphite/paper pair gives the same
 * restraint a little more character.
 *
 * The semantic colours (warn/danger/ok) are shared by everything.
 * [PaletteColors] moves the signal colours; [SurfaceColors] moves the neutral
 * graphite/paper pair underneath them. Both are opt-in, and the original warm
 * pair is the default, so an install that has never touched Settings looks
 * exactly as it did before either choice existed. Each slot of each family is
 * checked against the same contrast contract in `PaletteContrastTest`.
 */

// Dark scheme -- the working default. Graphite with a warm bone foreground.
val Ink900 = Color(0xFF0E0F0E)   // app background
val Ink850 = Color(0xFF151715)   // surface
val Ink800 = Color(0xFF1D201D)   // raised surface
val Ink700 = Color(0xFF30342E)   // dividers, inactive outlines
val Ink500 = Color(0xFF777B70)   // disabled text
val Ink300 = Color(0xFFA9AB9F)   // secondary text
val Ink200 = Color(0xFFC9C6BA)   // body text
val Ink50 = Color(0xFFF2EEE3)    // emphasis

// Signal accent. Burnt orange, not a generic blue. The light scheme uses a
// deeper step so links and the primary button still pass a contrast check on
// warm paper.
val Accent = Color(0xFFFF875B)
val AccentDeep = Color(0xFFB74720)
val AccentDim = Color(0xFF4A2418)

// Semantic, for tool results and errors. These do not move with the accent.
val Warn = Color(0xFFE3B567)
val Danger = Color(0xFFF27B6B)
val DangerDeep = Color(0xFFA83226)
val Ok = Color(0xFFA8C98B)

// Light scheme -- warm paper, ink, and the same signal accent.
val Paper100 = Color(0xFFF3EFE5)   // app background
val Paper200 = Color(0xFFEAE4D8)   // surface
val Paper300 = Color(0xFFD8CFBF)   // raised surface / outline
val PaperInk = Color(0xFF1B1A17)
// Secondary text on Paper100 *and* Paper200. The old value (0xFF6F685D) was
// 4.35:1 on the dialog surface -- below AA for body text -- while passing on
// the page background; every dialog uses the surface. This step is ~5.8:1.
val PaperMuted = Color(0xFF5E574D)

/**
 * The neutral pair a surface family supplies: what "graphite" and "paper"
 * mean for that family.
 *
 * These are the same Material roles [Theme.kt] always filled by hand rather
 * than taking from Material defaults -- defaults reintroduced a lavender chip
 * and a purple dialog. Changing a family changes all of them together, so a
 * text colour can never end up paired with a surface from another family.
 *
 * [lightButtonInk] is the text on the deep signal colours (the light
 * `primary`/`secondary`, and the fixed deep warn/error colours). For the
 * paper families it *is* [lightBackground], which is what the light scheme
 * always assumed; deep-ground families (Parchment, Night) pair their dark
 * grounds with a cream instead, and `PaletteContrastTest` machine-checks the
 * ink against every palette's deep colours, so a family cannot ship a button
 * it cannot label.
 *
 * [lightContainerInk] is the text on the fixed light containers (the warn and
 * error containers are family-independent ambers and pinks). The paper
 * families' dark page ink reads on those; Night's pale ink does not, so the
 * slot lets a deep family carry a dark ink for containers only.
 */
data class SurfaceColors(
	val darkBackground: Color,
	val darkSurface: Color,
	val darkRaised: Color,
	val darkOutline: Color,
	val darkDisabled: Color,
	val darkSecondaryText: Color,
	val darkBodyText: Color,
	val darkEmphasis: Color,
	val lightBackground: Color,
	val lightSurface: Color,
	val lightRaised: Color,
	val lightInk: Color,
	val lightMuted: Color,
	val lightButtonInk: Color,
	val lightContainerInk: Color,
)

private val WarmSurface = SurfaceColors(
	darkBackground = Ink900,
	darkSurface = Ink850,
	darkRaised = Ink800,
	darkOutline = Ink700,
	darkDisabled = Ink500,
	darkSecondaryText = Ink300,
	darkBodyText = Ink200,
	darkEmphasis = Ink50,
	lightBackground = Paper100,
	lightSurface = Paper200,
	lightRaised = Paper300,
	lightInk = PaperInk,
	lightMuted = PaperMuted,
	// The paper families' button ink *is* the page: the pre-slot behaviour,
	// kept value for value so an existing install does not move.
	lightButtonInk = Paper100,
	lightContainerInk = PaperInk,
)

// Cool graphite and cool paper. The neutrals are blue-grey here; the signal
// accents stay exactly the same, so this is a change of ground, not of voice.
private val SlateSurface = SurfaceColors(
	darkBackground = Color(0xFF0D1116),
	darkSurface = Color(0xFF151B22),
	darkRaised = Color(0xFF1E2630),
	darkOutline = Color(0xFF303B47),
	darkDisabled = Color(0xFF7B8794),
	darkSecondaryText = Color(0xFFA8B4C2),
	darkBodyText = Color(0xFFC6D0DA),
	darkEmphasis = Color(0xFFEFF3F7),
	lightBackground = Color(0xFFF0F3F6),
	lightSurface = Color(0xFFE5EBF1),
	lightRaised = Color(0xFFD3DDE7),
	lightInk = Color(0xFF151D26),
	lightMuted = Color(0xFF536173),
	lightButtonInk = Color(0xFFF0F3F6),
	lightContainerInk = Color(0xFF151D26),
)

// Brown ink and parchment. Distinct from the original warm pair, whose dark
// neutral is slightly green-grey rather than brown; both stay quiet enough to
// keep body text as the loudest thing on screen.
private val SepiaSurface = SurfaceColors(
	darkBackground = Color(0xFF15110C),
	darkSurface = Color(0xFF1E1812),
	darkRaised = Color(0xFF292119),
	darkOutline = Color(0xFF3A3025),
	darkDisabled = Color(0xFF8A7E6C),
	darkSecondaryText = Color(0xFFB8AB96),
	darkBodyText = Color(0xFFD6C9B4),
	darkEmphasis = Color(0xFFF7F0E2),
	lightBackground = Color(0xFFF7F1E4),
	lightSurface = Color(0xFFEFE6D4),
	lightRaised = Color(0xFFDED1BB),
	lightInk = Color(0xFF211B13),
	lightMuted = Color(0xFF645A49),
	lightButtonInk = Color(0xFFF7F1E4),
	lightContainerInk = Color(0xFF211B13),
)

// Antique parchment, a full step deeper than sepia: the light ground is a
// tan page rather than an off-white, so the Manuscript world reads as a
// different room, not the same room re-lit. Text neutrals are near-black
// browns, and every pair is checked by `PaletteContrastTest` like the rest.
private val ParchmentSurface = SurfaceColors(
	darkBackground = Color(0xFF14100A),
	darkSurface = Color(0xFF1D170E),
	darkRaised = Color(0xFF291F13),
	darkOutline = Color(0xFF3B2E1B),
	darkDisabled = Color(0xFF8A7B59),
	darkSecondaryText = Color(0xFFC4B183),
	darkBodyText = Color(0xFFDCC99B),
	darkEmphasis = Color(0xFFF5EAD0),
	lightBackground = Color(0xFFE8DBBD),
	lightSurface = Color(0xFFDFCFAC),
	lightRaised = Color(0xFFC9B488),
	lightInk = Color(0xFF241B0E),
	lightMuted = Color(0xFF5A4B2E),
	// Cream on the deep signal colours: the tan page itself is too deep to
	// label a burnt-orange button (3.9:1), and the test rejected that pair.
	lightButtonInk = Color(0xFFF7F0DC),
	// The page ink is dark, so it still reads on the fixed light containers.
	lightContainerInk = Color(0xFF241B0E),
)

// A night panel: both schemes are deep blue-black, because a night world is
// the point -- the "light" variant is the same instrument with the lamps on,
// not a paper page. The scene stages already prove deep grounds pass AA; the
// text neutrals here are pale blues over near-black, all machine-checked.
private val NightSurface = SurfaceColors(
	darkBackground = Color(0xFF080D11),
	darkSurface = Color(0xFF0E161C),
	darkRaised = Color(0xFF152028),
	darkOutline = Color(0xFF223140),
	darkDisabled = Color(0xFF647684),
	darkSecondaryText = Color(0xFF9FB2BF),
	darkBodyText = Color(0xFFC3D3DC),
	darkEmphasis = Color(0xFFE9F1F6),
	lightBackground = Color(0xFF0C1216),
	lightSurface = Color(0xFF131C22),
	lightRaised = Color(0xFF1B2731),
	lightInk = Color(0xFFE9F1F4),
	lightMuted = Color(0xFF9FB4C1),
	// The night panel's own pale ink: a dark ground cannot label deep signal
	// colours, so buttons carry cream like the page families carry paper.
	lightButtonInk = Color(0xFFE9F1F4),
	// Pale ink cannot read on the fixed light warn/error containers; the
	// night family carries a deep ink for those surfaces only.
	lightContainerInk = Color(0xFF10181E),
)

fun surfaceColors(family: SurfaceFamily): SurfaceColors = when (family) {
	SurfaceFamily.Warm -> WarmSurface
	SurfaceFamily.Slate -> SlateSurface
	SurfaceFamily.Sepia -> SepiaSurface
	SurfaceFamily.Parchment -> ParchmentSurface
	SurfaceFamily.Night -> NightSurface
}

// The small set of slots a theme palette changes. Everything else comes from
// the surface family, which is what keeps the accents siblings rather than
// five different visual languages.
data class PaletteColors(
	val darkPrimary: Color,
	val lightPrimary: Color,
	val onDarkPrimary: Color,
	val darkPrimaryContainer: Color,
	val darkSecondary: Color,
	val lightSecondary: Color,
	val darkSecondaryContainer: Color,
)

private val OnDarkPrimary = Color(0xFF24110A)
private val SecondaryLightTeal = Color(0xFF3E665C)

private val EmberColors = PaletteColors(
	darkPrimary = Accent,
	lightPrimary = AccentDeep,
	onDarkPrimary = OnDarkPrimary,
	darkPrimaryContainer = AccentDim,
	darkSecondary = Ok,
	lightSecondary = SecondaryLightTeal,
	// The original dark scheme used the accent dim for the secondary container.
	// Keeping it is what makes choosing Ember a no-op for existing installs.
	darkSecondaryContainer = AccentDim,
)

private val MossColors = PaletteColors(
	darkPrimary = Color(0xFF7FAE9C),
	lightPrimary = Color(0xFF2F6A5D),
	onDarkPrimary = Color(0xFF0A1E18),
	darkPrimaryContainer = Color(0xFF16352E),
	// Moss must not use Ok as its secondary: two greens for different meanings
	// would make the status dot ambiguous. The muted blue is distinct.
	darkSecondary = Color(0xFF8FA9C4),
	lightSecondary = Color(0xFF3E5C78),
	darkSecondaryContainer = Color(0xFF1E3540),
)

private val IndigoColors = PaletteColors(
	darkPrimary = Color(0xFF93A9DB),
	lightPrimary = Color(0xFF3F5B8C),
	onDarkPrimary = Color(0xFF0B1426),
	darkPrimaryContainer = Color(0xFF1D2B49),
	darkSecondary = Ok,
	lightSecondary = SecondaryLightTeal,
	darkSecondaryContainer = Color(0xFF1D3328),
)

private val PlumColors = PaletteColors(
	darkPrimary = Color(0xFFC3A4CE),
	lightPrimary = Color(0xFF6E4C86),
	onDarkPrimary = Color(0xFF1B1024),
	darkPrimaryContainer = Color(0xFF33203F),
	darkSecondary = Ok,
	lightSecondary = SecondaryLightTeal,
	darkSecondaryContainer = Color(0xFF1D3328),
)

fun paletteColors(palette: ThemePalette): PaletteColors = when (palette) {
	ThemePalette.Ember -> EmberColors
	ThemePalette.Moss -> MossColors
	ThemePalette.Indigo -> IndigoColors
	ThemePalette.Plum -> PlumColors
}
