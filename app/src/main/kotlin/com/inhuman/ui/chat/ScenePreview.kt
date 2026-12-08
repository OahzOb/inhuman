package com.inhuman.ui.chat

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.dp
import com.inhuman.core.design.Layout
import com.inhuman.core.engine.roleplay.RoleplayCastMember
import com.inhuman.core.engine.roleplay.SceneFront
import com.inhuman.core.engine.roleplay.SceneStage
import com.inhuman.core.engine.roleplay.StageFooter
import com.inhuman.core.engine.roleplay.StageHeaderStyle
import com.inhuman.core.engine.roleplay.StageOrnament
import com.inhuman.core.engine.roleplay.StagePanelField
import com.inhuman.core.engine.roleplay.StagePanelPlacement

/**
 * One scene page, painted from the same parts the conversation uses.
 *
 * The surface is the page itself: ground, header, front matter, one reply and
 * the strip. It is what [ScenePreviewCard] frames for the settings dialog and
 * what the offscreen renderer paints for `rp_preview` -- one painter, so the
 * preview, the workshop's eyes and the conversation cannot disagree about what
 * a stage draws.
 *
 * No border and no fixed height: the caller owns those. The dialog frames it in
 * a card, the renderer gives it the whole window.
 */
@Composable
internal fun ScenePageSurface(
    stage: SceneStage?,
    front: SceneFront?,
    name: String,
    premise: String,
    body: String,
    panelEntries: List<Pair<StagePanelField, String>>,
    /** The scene's group roster; the group layout draws one bubble per member. */
    cast: List<RoleplayCastMember> = emptyList(),
    /**
     * Force one scheme, or null to follow the device.
     *
     * The workshop preview renders both schemes, because a page that is only
     * checked in the mode the author happens to run is half-checked.
     */
    darkOverride: Boolean? = null,
    modifier: Modifier = Modifier,
    /**
     * True for the transcript viewport, where the page fills the window; false
     * for a preview card, which is sized by its content.
     */
    fillHeight: Boolean = true,
    /**
     * The character's portrait, when the card names one.
     *
     * Display data like the stage's palette: it is drawn from a workspace file
     * and never reaches the prompt. [avatarPresent] is true even while the
     * bitmap is still decoding or when the file is gone, because a card with
     * pictures must still name itself -- [SceneHeader] falls back to the
     * monogram. Tapping the portrait is a reading move (the gallery viewer);
     * null when there is nothing to open.
     */
    avatar: ImageBitmap? = null,
    avatarPresent: Boolean = false,
    onAvatarClick: (() -> Unit)? = null,
) {
    val skin = rememberSceneSkin(stage, darkOverride)
    val style = StageHeaderStyle.from(stage?.header ?: "")
    val placement = StagePanelPlacement.from(stage?.panelPlacement ?: "")
    val stripAtHeader = placement == StagePanelPlacement.Header
    val page: @Composable () -> Unit = {
        ScenePageFrame(
            skin = skin,
            modifier = modifier.fillMaxWidth(),
            fillHeight = fillHeight,
        ) {
            // The page is a reading column even on a tablet: the frame fills
            // the window, the text stops at the chat measure and centres.
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.TopCenter,
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = Layout.ChatMeasure)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    // A card with pictures always names itself, even with no
                    // stage and no front matter: the portrait is part of the
                    // page's opening block.
                    if (skin != null || front != null || avatarPresent) {
                        SceneHeader(
                            name = name,
                            premise = premise,
                            skin = skin,
                            style = style,
                            avatar = avatar,
                            avatarPresent = avatarPresent,
                            onAvatarClick = onAvatarClick,
                        )
                    }
                    if (front != null) {
                        SceneFrontMatter(
                            front = front,
                            ornament = StageOrnament.from(stage?.ornament ?: ""),
                        )
                    }
                    if (stripAtHeader && panelEntries.isNotEmpty()) {
                        ScenePanelStrip(entries = panelEntries)
                    }
                    RoleplayText(
                        text = body,
                        isStreaming = false,
                        stage = stage,
                        cast = cast,
                    )
                    if (!stripAtHeader && panelEntries.isNotEmpty()) {
                        ScenePanelStrip(entries = panelEntries)
                    }
                    if (skin?.footer == StageFooter.Running) {
                        SceneFooter(title = name)
                    }
                }
            }
        }
    }
    if (skin != null) SceneTheme(skin) { page() } else page()
}

/**
 * A small, real page: the stage header, one sample reply and the status strip.
 *
 * It renders through the same [SceneTheme] and [RoleplayText] the conversation
 * uses, so a preview cannot advertise a page the scene would not draw. That is
 * the whole point of showing it while the page is being chosen: the user has
 * eyes, and the existing options only feel like a range once they can be seen.
 *
 * A scene with no stage still previews the neutral page; with front matter it
 * also gets the (neutral) header, because a furnished page still names itself.
 * A card with a portrait gets that header too, so its face is on the page even
 * when the scene has no stage.
 *
 * The card is content-sized on purpose: a fixed height clips a line at 1.5x
 * font scale, which reads as a broken page rather than as "more below". The
 * dialog that hosts it scrolls; the sample is short so the card cannot run away.
 */
@Composable
internal fun ScenePreviewCard(
    stage: SceneStage?,
    front: SceneFront?,
    name: String,
    premise: String,
    body: String,
    panelEntries: List<Pair<StagePanelField, String>>,
    cast: List<RoleplayCastMember> = emptyList(),
    modifier: Modifier = Modifier,
    /** The card's portrait, passed through to the header; see [ScenePageSurface]. */
    avatar: ImageBitmap? = null,
    avatarPresent: Boolean = false,
    onAvatarClick: (() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape),
    ) {
        ScenePageSurface(
            stage = stage,
            front = front,
            name = name,
            premise = premise,
            body = body,
            panelEntries = panelEntries,
            cast = cast,
            fillHeight = false,
            avatar = avatar,
            avatarPresent = avatarPresent,
            onAvatarClick = onAvatarClick,
        )
    }
}
