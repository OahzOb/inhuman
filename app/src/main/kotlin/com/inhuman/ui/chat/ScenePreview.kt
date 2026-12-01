package com.inhuman.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.inhuman.core.engine.roleplay.SceneStage
import com.inhuman.core.engine.roleplay.StagePanelField

/**
 * A small, real page: the stage header, one sample reply and the status strip.
 *
 * It renders through the same [SceneTheme] and [RoleplayText] the conversation
 * uses, so a preview cannot advertise a page the scene would not draw. That is
 * the whole point of showing it while the page is being chosen: the user has
 * eyes, and the existing options only feel like a range once they can be seen.
 *
 * A scene with no stage previews the neutral page -- no header, the app's own
 * background -- because "no page" is a choice the user should see rather than an
 * empty frame that looks broken.
 *
 * The card is content-sized on purpose: it is the whole page (header, one short
 * reply, the strip), and a fixed height clips a line at 1.5x font scale, which
 * reads as a broken page rather than as "more below". The dialog that hosts it
 * scrolls; the sample is short so the card cannot run away.
 */
@Composable
internal fun ScenePreviewCard(
    stage: SceneStage?,
    name: String,
    premise: String,
    body: String,
    panelEntries: List<Pair<StagePanelField, String>>,
    modifier: Modifier = Modifier,
) {
    val skin = rememberSceneSkin(stage)
    val shape = RoundedCornerShape(8.dp)
    val page: @Composable () -> Unit = {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .then(
                    if (skin != null) {
                        Modifier.sceneGround(skin)
                    } else {
                        Modifier.background(MaterialTheme.colorScheme.background)
                    },
                )
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (skin != null) {
                SceneHeader(name = name, premise = premise, skin = skin)
            }
            RoleplayText(text = body, isStreaming = false, stage = stage)
            if (panelEntries.isNotEmpty()) {
                ScenePanelStrip(entries = panelEntries)
            }
        }
    }
    Column(modifier = modifier.fillMaxWidth()) {
        if (skin != null) {
            SceneTheme(skin) { page() }
        } else {
            page()
        }
    }
}
