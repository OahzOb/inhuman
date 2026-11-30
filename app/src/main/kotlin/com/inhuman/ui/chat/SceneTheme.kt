package com.inhuman.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.inhuman.R
import com.inhuman.core.design.Eyebrow
import com.inhuman.core.design.Hairline
import com.inhuman.core.engine.roleplay.RoleplayStage
import com.inhuman.core.engine.roleplay.SceneStage
import com.inhuman.core.engine.roleplay.StageAccent
import com.inhuman.core.engine.roleplay.StageMood
import com.inhuman.core.engine.roleplay.StageOrnament
import com.inhuman.core.engine.roleplay.StagePalette
import com.inhuman.core.engine.roleplay.StagePanelField
import com.inhuman.core.engine.roleplay.StageTypeface

/**
 * One scene page's resolved appearance.
 *
 * The engine owns the vocabulary and the measured contrast; this class is the
 * app's reading of it: which scheme is active (the system's, not a per-scene
 * light/dark switch), which palette pair that selects, and whether the reading
 * face is serif. It is deliberately not persisted -- [SceneStage] is, and this
 * is derived from it every time the page is composed.
 */
@Immutable
internal data class SceneSkin(
    val stage: SceneStage,
    val mood: StageMood,
    val dark: Boolean,
    val palette: StagePalette,
    val serif: Boolean,
    val ornament: StageOrnament,
    val kicker: String,
    val panel: List<StagePanelField>,
) {
    val background: Color get() = Color(palette.background)
    val surface: Color get() = Color(palette.surface)
    val text: Color get() = Color(palette.text)
    val muted: Color get() = Color(palette.muted)
    val accent: Color get() = Color(palette.accent)

    /**
     * The status strip's visible fields: the authored order, with only the
     * fields that actually have a value. A field with no value is not shown:
     * an empty label is a row the reader has to ignore.
     */
    val panelEntries: List<Pair<StagePanelField, String>>
        get() = panel.mapNotNull { field ->
            val value = stage.panelValues[field.id]?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            field to value
        }
}

/**
 * Resolve a stage for the current scheme, or null when the scene has no stage.
 *
 * Separate from the composable wrapper so the mapping is testable on the JVM:
 * the interesting failures here are "the wrong palette was picked" and "an
 * unknown stored value produced nothing", not layout.
 */
internal fun sceneSkin(stage: SceneStage?, dark: Boolean): SceneSkin? {
    val normalized = RoleplayStage.normalize(stage) ?: return null
    val mood = StageMood.from(normalized.mood)
    val accent = StageAccent.from(normalized.accent)
    return SceneSkin(
        stage = normalized,
        mood = mood,
        dark = dark,
        palette = RoleplayStage.palette(mood, accent, dark),
        serif = StageTypeface.from(normalized.typeface) == StageTypeface.Serif,
        ornament = StageOrnament.from(normalized.ornament),
        kicker = normalized.kicker,
        panel = normalized.panel.mapNotNull(StagePanelField::fromOrNull),
    )
}

@Composable
internal fun rememberSceneSkin(stage: SceneStage?): SceneSkin? {
    val dark = isSystemInDarkTheme()
    val resolved = remember(stage) { RoleplayStage.normalize(stage) } ?: return null
    return remember(resolved, dark) { sceneSkin(resolved, dark) }
}

/**
 * Provide one scene page's visual language to everything inside it.
 *
 * The transcript and the composer both read `MaterialTheme`, so overriding the
 * scheme here re-skins Markdown, code, tables, LaTeX, tool rows, user bubbles
 * and the composer in one place instead of per component. The app's chrome
 * outside this subtree (top bar, menus, dialogs) keeps the workbench scheme:
 * the scene is a stage inside the tool, not a global theme.
 *
 * Sizes, weights, line heights and spacing are not touched -- the type scale is
 * the app's, and the stage only chooses the face and the colours. That is the
 * line between what an author may decide and what the app guarantees.
 */
@Composable
internal fun SceneTheme(skin: SceneSkin, content: @Composable () -> Unit) {
    val baseColors = MaterialTheme.colorScheme
    val baseTypography = MaterialTheme.typography
    val colors = remember(skin, baseColors) { skin.colorScheme(baseColors) }
    val typography = remember(skin, baseTypography) { skin.typography(baseTypography) }
    MaterialTheme(
        colorScheme = colors,
        typography = typography,
        shapes = MaterialTheme.shapes,
        content = content,
    )
}

/**
 * The scene's opening block: the kicker line, the character or scene name, and
 * the premise. It is app data, not model output, so it cannot be spoofed by a
 * reply.
 */
@Composable
internal fun SceneHeader(
    name: String,
    premise: String,
    skin: SceneSkin,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (skin.kicker.isNotBlank()) {
            Eyebrow(text = skin.kicker, color = MaterialTheme.colorScheme.primary)
        }
        Text(
            text = name,
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        if (premise.isNotBlank()) {
            Text(
                text = premise,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(2.dp))
        Hairline(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

/** The scene-break decoration, chosen by the stage's ornament. */
@Composable
internal fun SceneOrnament(ornament: StageOrnament, modifier: Modifier = Modifier) {
    val accent = MaterialTheme.colorScheme.primary
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    when (ornament) {
        StageOrnament.Rule -> Hairline(modifier = modifier.fillMaxWidth())
        StageOrnament.Dots -> Text(
            text = "·  ·  ·",
            modifier = modifier.fillMaxWidth(),
            color = muted,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
        )
        StageOrnament.Seal -> Text(
            text = "◆",
            modifier = modifier.fillMaxWidth(),
            color = accent.copy(alpha = 0.9f),
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
        )
        StageOrnament.Frame -> Column(modifier = modifier.fillMaxWidth()) {
            Hairline(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(3.dp))
            Hairline(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

/**
 * The scene's status strip: the fields the author filled in, in display order.
 *
 * App data, like the header, and painted only from the page's palette. Empty
 * fields are omitted by [SceneSkin.panelEntries], so a strip never shows a
 * label with nothing under it. It scrolls horizontally rather than wrapping:
 * the strip is a glance, not a second transcript.
 */
@Composable
internal fun ScenePanelStrip(
    entries: List<Pair<StagePanelField, String>>,
    modifier: Modifier = Modifier,
) {
    if (entries.isEmpty()) return
    Column(modifier = modifier.fillMaxWidth()) {
        Hairline(color = MaterialTheme.colorScheme.outlineVariant)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            entries.forEach { (field, value) ->
                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Eyebrow(
                        text = panelLabel(field),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = value,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** The localized label for one status-strip field. */
@Composable
private fun panelLabel(field: StagePanelField): String = stringResource(
    when (field) {
        StagePanelField.Time -> R.string.scene_panel_time
        StagePanelField.Place -> R.string.scene_panel_place
        StagePanelField.Mood -> R.string.scene_panel_mood
        StagePanelField.Bond -> R.string.scene_panel_bond
    },
)

/**
 * The status document's HUD: the pinned fields, in author order.
 *
 * Same place and chrome as the stage's four-field strip, but the entries come
 * from `sceneJson.state.pins`, so a scene can pin any authored field -- a scene
 * field or one person's field -- without a second rendering rule. Empty entries
 * render nothing (the caller falls back to the stage strip).
 */
@Composable
internal fun SceneStateHud(
    entries: List<Pair<String, String>>,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    if (entries.isEmpty()) return
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clickable(enabled = onClick != null) { onClick?.invoke() },
    ) {
        Hairline(color = MaterialTheme.colorScheme.outlineVariant)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            entries.forEach { (label, value) ->
                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Eyebrow(text = label, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        text = value.ifBlank { "—" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * The scene's reading face and colours, applied to the app's type scale.
 *
 * Only the face changes: the sizes and line heights are the app's, because they
 * were chosen against the window matrix and the user's font scale and a scene
 * must not be able to undo that.
 */
private fun SceneSkin.typography(base: Typography): Typography {
    if (!serif) return base
    // The bundled Chinese serif: a Noto Serif SC subset (`res/font`, see
    // THIRD-PARTY-NOTICES.md). A glyph outside the subset falls back to the
    // system font through the platform's fallback chain, so a rare character
    // renders in a different face rather than a tofu box.
    val family = FontFamily(Font(R.font.noto_serif_sc_subset))
    fun TextStyle.serif(): TextStyle = copy(fontFamily = family)
    return base.copy(
        displayLarge = base.displayLarge.serif(),
        displayMedium = base.displayMedium.serif(),
        displaySmall = base.displaySmall.serif(),
        headlineLarge = base.headlineLarge.serif(),
        headlineMedium = base.headlineMedium.serif(),
        headlineSmall = base.headlineSmall.serif(),
        titleLarge = base.titleLarge.serif(),
        titleMedium = base.titleMedium.serif(),
        titleSmall = base.titleSmall.serif(),
        bodyLarge = base.bodyLarge.serif(),
        bodyMedium = base.bodyMedium.serif(),
        bodySmall = base.bodySmall.serif(),
        // Labels stay the app's monospace metadata voice: they are chrome, and
        // a serif uppercase label is neither the app's language nor readable.
    )
}

/**
 * Map the stage palette onto the Material roles the transcript actually uses.
 *
 * Container roles are pinned to the page's surface and text as well, because
 * otherwise Material's baseline tints (the purple containers) would leak into
 * the page the moment a component touched a container slot. Semantic error
 * colours are inherited unchanged: a failure must stay the app's failure, not
 * become part of the scene's palette.
 */
private fun SceneSkin.colorScheme(base: androidx.compose.material3.ColorScheme) =
    base.copy(
        primary = accent,
        onPrimary = background,
        primaryContainer = surface,
        onPrimaryContainer = text,
        inversePrimary = accent,
        secondary = muted,
        onSecondary = background,
        secondaryContainer = surface,
        onSecondaryContainer = text,
        tertiary = accent,
        onTertiary = background,
        tertiaryContainer = surface,
        onTertiaryContainer = text,
        background = background,
        onBackground = text,
        surface = surface,
        onSurface = text,
        surfaceVariant = surface,
        onSurfaceVariant = muted,
        surfaceTint = accent,
        inverseSurface = text,
        inverseOnSurface = background,
        outline = muted.copy(alpha = 0.7f),
        outlineVariant = muted.copy(alpha = 0.35f),
        scrim = Color.Black,
    )
