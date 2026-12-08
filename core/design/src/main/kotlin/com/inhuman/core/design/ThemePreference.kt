package com.inhuman.core.design

/**
 * An accent, one row of a skin's world.
 *
 * A palette moves only the signal colours, and a skin carries a whole world:
 * its [WorkbenchSkin] pairing selects a ground and an accent together with
 * every non-colour axis, and applying it writes this row (and the surface row)
 * to the world's defaults. The rows stay live below the skin row as the
 * within-world fine-tune, and no skin may invent a colour -- its pairing draws
 * from the checked families and palettes only.
 *
 * This is presentation state. No tool, approval, capability or workspace rule
 * reads it, and it never enters a request or a transcript.
 */
enum class ThemePalette {
	/** The original burnt orange. The default, so existing installs do not move. */
	Ember,
	/** Sage/teal, with a muted blue for the secondary signal. */
	Moss,
	/** A dusty indigo. */
	Indigo,
	/** Dusty violet. */
	Plum,
	;

	companion object {
		fun fromStored(value: String?): ThemePalette =
			entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: Ember
	}
}

/**
 * The neutral ground: what "graphite" and "paper" are made of.
 *
 * [Warm] is the original pair and the default. The other two change every
 * surface, outline and text neutral together, so no slot can come from a
 * different family. This is still presentation state: no tool, policy,
 * request or transcript reads it.
 */
enum class SurfaceFamily {
	Warm,
	Slate,
	Sepia,
	/** Deep antique tan: the Manuscript world's page. */
	Parchment,
	/** Blue-black in both schemes: the Instrument world's night panel. */
	Night,
	;

	companion object {
		fun fromStored(value: String?): SurfaceFamily =
			entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: Warm
	}
}

/**
 * Whether the chosen palette is painted on a dark or a light base.
 *
 * [System] keeps the old behaviour: Compose follows the platform's night mode.
 * The two overrides are a reading preference, the same kind of thing as
 * `LayoutPreference`, not an accessibility service or a capability flag.
 */
enum class ThemeMode {
	System,
	Light,
	Dark,
	;

	companion object {
		fun fromStored(value: String?): ThemeMode =
			entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: System
	}

	/** [systemDark] is the value `isSystemInDarkTheme()` would return. */
	fun usesDark(systemDark: Boolean): Boolean = when (this) {
		System -> systemDark
		Light -> false
		Dark -> true
	}
}
