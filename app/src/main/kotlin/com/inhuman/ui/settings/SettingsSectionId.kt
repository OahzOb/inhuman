package com.inhuman.ui.settings

/**
 * A stable address for one Settings block.
 *
 * A caller that is not Settings -- the chat menu's key row, the model picker's
 * "no key" path, a usage link -- can ask the screen to open at this block
 * instead of at the top. Deliberately not an index: the order on screen is
 * presentation, and adding a section must not silently move an address.
 */
enum class SettingsSectionId {
	MODELS,
	WEB,
	RUNTIME,
	LIMITS,
	USAGE,
	BACKUP,
	APPROVALS,
	DIAGNOSTICS,
	LOCAL,
	DISPLAY,
	LANGUAGE,
	TIME,
	START,
	SCHEDULE,
}
