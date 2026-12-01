package com.inhuman.ui.chat

import com.inhuman.core.engine.roleplay.SceneFront
import com.inhuman.core.engine.roleplay.SceneStage
import com.inhuman.core.engine.roleplay.StagePanelField

/**
 * Paints one scene page into a JPEG, offscreen.
 *
 * ## Why this is a seam
 *
 * Rendering Compose needs a window: a `ComposeView` must be attached to a
 * running activity before it composes, so the renderer cannot live in the view
 * model or in a pure module. The host that owns the window implements this and
 * hands it over; when it is absent the preview tool is **absent**, like every
 * other host-supplied capability.
 *
 * ## What it is not
 *
 * It is not a document export: the bytes are request payload for one vision
 * call and are never written into the workspace (the same rule `pdf_vision`
 * follows). It draws through [ScenePageSurface], the painter the settings
 * dialog and the conversation use, so the image cannot show a page the app
 * would not draw.
 */
fun interface ScenePageRenderer {
    /** The JPEG, or null when the page could not be rendered on this device. */
    suspend fun render(request: ScenePageRenderRequest): ByteArray?
}

/**
 * One page to render.
 *
 * Sizes are **dp**: the host converts them with a density capped so the longest
 * side stays at [ScenePageRenderHost.MAX_LONGEST_PX] pixels -- a 1280dp tablet
 * page is a wide layout, not a 3500-pixel bitmap the vision model will throw
 * away.
 */
data class ScenePageRenderRequest(
    val stage: SceneStage?,
    val front: SceneFront?,
    val name: String,
    val premise: String,
    val body: String,
    val panelEntries: List<Pair<StagePanelField, String>> = emptyList(),
    val widthDp: Int = PHONE_WIDTH_DP,
    val heightDp: Int = PHONE_HEIGHT_DP,
    /** Force one scheme, or null to follow the device. */
    val dark: Boolean? = null,
) {
    companion object {
        /** A phone-sized page, the layout most scenes are read on. */
        const val PHONE_WIDTH_DP = 393
        const val PHONE_HEIGHT_DP = 851
    }
}
