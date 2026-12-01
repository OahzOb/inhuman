package com.inhuman.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.inhuman.core.engine.roleplay.SceneFront
import com.inhuman.core.engine.roleplay.SceneStage
import com.inhuman.core.engine.roleplay.StageOrnament
import com.inhuman.core.engine.roleplay.StagePanelField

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
    modifier: Modifier = Modifier,
) {
    val skin = rememberSceneSkin(stage)
    val page: @Composable () -> Unit = {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .then(
                    if (skin != null) {
                        Modifier.sceneGround(skin)
                    } else {
                        Modifier.background(MaterialTheme.colorScheme.background)
                    },
                )
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (skin != null || front != null) {
                SceneHeader(name = name, premise = premise, skin = skin)
            }
            if (front != null) {
                SceneFrontMatter(
                    front = front,
                    ornament = StageOrnament.from(stage?.ornament ?: ""),
                )
            }
            RoleplayText(text = body, isStreaming = false, stage = stage)
            if (panelEntries.isNotEmpty()) {
                ScenePanelStrip(entries = panelEntries)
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
    modifier: Modifier = Modifier,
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
        )
    }
}
