package com.inhuman.core.engine.roleplay

/**
 * Product gates for role-play features that are built but not open yet.
 *
 * A gate is not a capability and not a deletion. The code, the stored data and
 * the scene format keep working, but nothing opens the feature: the picker and
 * the authoring schema do not publish it, the prompt does not ask for it and the
 * renderer does not draw it. A scene that already used the feature still opens
 * -- `RoleplayStage.from` falls back to an ordinary page, the stored
 * `scene.cast` is left untouched, and reopening the gate restores it.
 *
 * [groupChat] (the `scene.cast` roster and the `group` page) shipped in 0.53.0
 * and was closed on 2026-12-07 while the direction is re-examined
 * (`docs/proposals/rp-pages.md`). Flip it to true to reopen it. The pure cast
 * functions (`RoleplayCast`, `RoleplayLimits`, `groupSegments`) stay testable
 * either way; only the integration points read this gate.
 */
object RoleplayFeatures {
	/** The group-chat roster and page, built and currently closed. */
	const val groupChat: Boolean = false
}
