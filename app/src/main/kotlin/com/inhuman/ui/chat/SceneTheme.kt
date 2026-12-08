package com.inhuman.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.inhuman.R
import com.inhuman.core.design.Eyebrow
import com.inhuman.core.design.Hairline
import com.inhuman.core.design.Layout
import com.inhuman.core.engine.roleplay.RoleplayStage
import com.inhuman.core.engine.roleplay.RoleplayState
import com.inhuman.core.engine.roleplay.SceneFront
import com.inhuman.core.engine.roleplay.SceneStage
import com.inhuman.core.engine.roleplay.SceneState
import com.inhuman.core.engine.roleplay.StageAccent
import com.inhuman.core.engine.roleplay.StageDensity
import com.inhuman.core.engine.roleplay.StageFooter
import com.inhuman.core.engine.roleplay.StageGround
import com.inhuman.core.engine.roleplay.StageHeaderStyle
import com.inhuman.core.engine.roleplay.StageMargin
import com.inhuman.core.engine.roleplay.StageMood
import com.inhuman.core.engine.roleplay.StageOrnament
import com.inhuman.core.engine.roleplay.StagePalette
import com.inhuman.core.engine.roleplay.StagePanelField
import com.inhuman.core.engine.roleplay.StagePanelPlacement
import com.inhuman.ui.roleplay.CardPortrait
import com.inhuman.core.engine.roleplay.StageParagraph
import com.inhuman.core.engine.roleplay.StageSheet
import com.inhuman.core.engine.roleplay.StageSpeech
import com.inhuman.core.engine.roleplay.StageTexture
import com.inhuman.core.engine.roleplay.StageTitleStyle
import com.inhuman.core.engine.roleplay.StageTypeface
import com.inhuman.core.engine.roleplay.StateField
import com.inhuman.core.engine.roleplay.StateHudEntry
import com.inhuman.core.engine.roleplay.StatePerson
import com.inhuman.core.engine.roleplay.StateValueKind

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
    val ground: StageGround,
    val texture: StageTexture,
    val sheet: StageSheet,
    val density: StageDensity,
    val paragraph: StageParagraph,
    val speech: StageSpeech,
    val margin: StageMargin,
    val header: StageHeaderStyle,
    val titleStyle: StageTitleStyle,
    val panelPlacement: StagePanelPlacement,
    val footer: StageFooter,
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
     * The gap between blocks inside one reply.
     *
     * Density is spacing, never the type scale: the sizes and line heights stay
     * the app's, because they were chosen against the window matrix and the
     * user's font scale.
     */
    val blockSpacing: Dp get() = density.blockSpacing()

    /** The gap between messages on the page. */
    val messageSpacing: Dp get() = density.messageSpacing()

    /**
     * The page's horizontal gutter: the window's own reading gutter moved by the
     * named margin, never below a readable minimum.
     *
     * The margin is a named width, not a number the author picks; the app scales
     * it on the window's gutter so a tablet's generous margin is larger than a
     * phone's in absolute terms while staying the same proportion.
     */
    fun pageGutter(base: Dp): Dp = (base + margin.delta()).coerceAtLeast(12.dp)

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
        ground = StageGround.from(normalized.ground),
        texture = StageTexture.from(normalized.texture),
        sheet = StageSheet.from(normalized.sheet),
        density = StageDensity.from(normalized.density),
        paragraph = StageParagraph.from(normalized.paragraph),
        speech = StageSpeech.from(normalized.speech),
        margin = StageMargin.from(normalized.margin),
        header = StageHeaderStyle.from(normalized.header),
        titleStyle = StageTitleStyle.from(normalized.title),
        panelPlacement = StagePanelPlacement.from(normalized.panelPlacement),
        footer = StageFooter.from(normalized.footer),
        ornament = StageOrnament.from(normalized.ornament),
        kicker = normalized.kicker,
        panel = normalized.panel.mapNotNull(StagePanelField::fromOrNull),
    )
}

@Composable
internal fun rememberSceneSkin(stage: SceneStage?, darkOverride: Boolean? = null): SceneSkin? {
    val systemDark = isSystemInDarkTheme()
    val dark = darkOverride ?: systemDark
    val resolved = remember(stage) { RoleplayStage.normalize(stage) } ?: return null
    return remember(resolved, dark) { sceneSkin(resolved, dark) }
}

/**
 * Paints the page's ground and material behind the transcript or a preview.
 *
 * A ground only ever blends `background` into `surface`, the two colours
 * `RoleplayStage.validate` measures text against. A texture draws `surface` (or
 * a blend of `surface` and `background`) over the same two colours. Neither
 * introduces a third colour, an image or an arbitrary alpha: both are blends
 * of the checked page colours, so they cannot lower the text floor.
 *
 * The pattern is drawn here rather than as a bitmap because it has to follow
 * the page's own palette and size; the shapes are simple and the point arrays
 * are built once per size, not per frame.
 */
internal fun Modifier.scenePageBackground(skin: SceneSkin): Modifier = drawWithCache {
    val ground = when (skin.ground) {
        StageGround.Plain -> null
        StageGround.Canopy -> Brush.verticalGradient(0f to skin.surface, 0.55f to skin.background)
        StageGround.Room -> Brush.verticalGradient(
            0f to skin.surface,
            0.14f to skin.background,
            0.86f to skin.background,
            1f to skin.surface,
        )
    }
    val texture = skin.texture
    val grain = if (texture == StageTexture.Grain) {
        grainPoints(size, cell = 18.dp.toPx())
    } else {
        null
    }
    val halftone = if (texture == StageTexture.Halftone) {
        halftonePoints(size, step = 18.dp.toPx())
    } else {
        null
    }
    val surface = skin.surface
    val background = skin.background
    val oneDp = 1.dp.toPx()
    onDrawBehind {
        if (ground == null) drawRect(background) else drawRect(ground)
        when (texture) {
            StageTexture.None -> Unit
            StageTexture.Grain -> grain?.let {
                drawPoints(
                    points = it,
                    pointMode = PointMode.Points,
                    color = surface.copy(alpha = 0.55f),
                    strokeWidth = 1.4.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }
            StageTexture.Halftone -> halftone?.let {
                drawPoints(
                    points = it,
                    pointMode = PointMode.Points,
                    color = surface.copy(alpha = 0.7f),
                    strokeWidth = 3.2.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }
            StageTexture.Scanline -> {
                var y = 0f
                while (y < size.height) {
                    drawLine(surface.copy(alpha = 0.55f), Offset(0f, y), Offset(size.width, y), oneDp)
                    y += 4.dp.toPx()
                }
            }
            StageTexture.Ruled -> {
                var y = 24.dp.toPx()
                while (y < size.height) {
                    drawLine(surface.copy(alpha = 0.5f), Offset(0f, y), Offset(size.width, y), oneDp)
                    y += 28.dp.toPx()
                }
            }
            StageTexture.Grid -> {
                val step = 32.dp.toPx()
                var x = 0f
                while (x < size.width) {
                    drawLine(
                        surface.copy(alpha = 0.45f),
                        Offset(x, 0f),
                        Offset(x, size.height),
                        0.8.dp.toPx(),
                    )
                    x += step
                }
                var y = 0f
                while (y < size.height) {
                    drawLine(
                        surface.copy(alpha = 0.45f),
                        Offset(0f, y),
                        Offset(size.width, y),
                        0.8.dp.toPx(),
                    )
                    y += step
                }
            }
            StageTexture.Hatch -> {
                // One direction only: a plate, a pencil, an engraving. The line
                // starts above the page so the top-left corner is covered.
                val step = 12.dp.toPx()
                var y = -size.width
                while (y < size.height) {
                    drawLine(
                        surface.copy(alpha = 0.4f),
                        Offset(0f, y),
                        Offset(size.width, y + size.width),
                        1.dp.toPx(),
                    )
                    y += step
                }
            }
            StageTexture.Linen -> {
                // Two directions at a fine step: the weave reads as cloth
                // rather than as ruled paper. The crossing doubles the ink, so
                // the alpha is lower than hatch's -- but not so low that a dark
                // page swallows it; at 0.16 the weave was invisible on the
                // near-black palettes.
                val step = 7.dp.toPx()
                var y = -size.width
                while (y < size.height) {
                    drawLine(
                        surface.copy(alpha = 0.3f),
                        Offset(0f, y),
                        Offset(size.width, y + size.width),
                        1.dp.toPx(),
                    )
                    drawLine(
                        surface.copy(alpha = 0.3f),
                        Offset(0f, y + size.width),
                        Offset(size.width, y),
                        1.dp.toPx(),
                    )
                    y += step
                }
            }
        }
    }
}

/** Deterministic paper-grain points: the same page looks the same every frame. */
private fun grainPoints(size: Size, cell: Float): List<Offset> {
    val count = ((size.width * size.height) / (cell * cell)).toInt().coerceIn(120, 2_200)
    val points = ArrayList<Offset>(count)
    var seed = 0x2F6E2B1
    fun next(): Float {
        seed = seed * 1_664_525 + 1_013_904_223
        return ((seed ushr 8) and 0xFFFF) / 65_535f
    }
    repeat(count) {
        points += Offset(next() * size.width, next() * size.height)
    }
    return points
}

/** A staggered dot screen; one `drawPoints` call, not one draw per dot. */
private fun halftonePoints(size: Size, step: Float): List<Offset> {
    val rows = (size.height / (step * 0.866f)).toInt() + 2
    val columns = (size.width / step).toInt() + 2
    val points = ArrayList<Offset>(rows * columns)
    for (row in 0 until rows) {
        val y = row * step * 0.866f
        val offset = if (row % 2 == 0) 0f else step / 2f
        for (column in 0 until columns) {
            points += Offset(offset + column * step, y)
        }
    }
    return points
}

/**
 * The page as an object: edge-to-edge, a sheet on the desk, or a comic panel.
 *
 * The frame only changes the page's edge. The content still draws on the
 * checked page colours through [scenePageBackground]; the outer surface is the
 * desk, and the border is ornament (non-text), so no new contrast question is
 * introduced.
 *
 * [fillHeight] is true for the transcript viewport, where the content must
 * scroll inside the sheet, and false for a preview card, which is sized by its
 * content.
 */
@Composable
internal fun ScenePageFrame(
    skin: SceneSkin?,
    modifier: Modifier = Modifier,
    fillHeight: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    if (skin == null) {
        Box(
            modifier = modifier.background(MaterialTheme.colorScheme.background),
            contentAlignment = Alignment.TopCenter,
            content = content,
        )
        return
    }
    if (skin.sheet == StageSheet.Edge) {
        Box(
            modifier = modifier.scenePageBackground(skin),
            contentAlignment = Alignment.TopCenter,
            content = content,
        )
        return
    }
    val page = skin.sheet == StageSheet.Page
    val margin = if (page) 12.dp else 8.dp
    val shape = if (page) RoundedCornerShape(6.dp) else RectangleShape
    val border = if (page) {
        BorderStroke(1.dp, skin.muted.copy(alpha = 0.4f))
    } else {
        BorderStroke(2.dp, skin.accent)
    }
    Box(modifier.background(skin.surface), contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .widthIn(max = Layout.ChatMeasure)
                .fillMaxWidth()
                .then(if (fillHeight) Modifier.fillMaxHeight() else Modifier)
                .padding(margin)
                .then(if (page) Modifier.shadow(2.dp, shape) else Modifier)
                .clip(shape)
                .scenePageBackground(skin)
                .border(border, shape),
            contentAlignment = Alignment.TopCenter,
            content = content,
        )
    }
}

/**
 * One reply's inner rhythm; the painter reads this instead of its own constant.
 *
 * The values are absolute on purpose: a scene's named density is authored data
 * that travels with the story (`sceneJson`), so the same story keeps the same
 * page on every install. `Balanced` is the app's baseline rhythm -- the
 * numbers `WorkbenchSkin.Workbench` also serves -- rather than a live read of
 * the current skin, which would reflow one user's stories when another choice
 * changes and make the stage's own guarantee uncheckable.
 */
internal fun StageDensity.blockSpacing(): Dp = when (this) {
    StageDensity.Compact -> 3.dp
    StageDensity.Balanced -> 6.dp
    StageDensity.Airy -> 12.dp
}

/** The page's message-to-message rhythm; absolute for the same reason. */
internal fun StageDensity.messageSpacing(): Dp = when (this) {
    StageDensity.Compact -> 6.dp
    StageDensity.Balanced -> 10.dp
    StageDensity.Airy -> 20.dp
}

/**
 * The named margin as a delta on the window's reading gutter.
 *
 * Signed: tight removes 8dp, generous adds 12dp. [SceneSkin.pageGutter] clamps
 * the result, so a tight page still keeps a margin and no window can be driven
 * to zero.
 */
internal fun StageMargin.delta(): Dp = when (this) {
    StageMargin.Tight -> (-8).dp
    StageMargin.Regular -> 0.dp
    StageMargin.Generous -> 12.dp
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
 *
 * [skin] is nullable because front matter can furnish a page that has no stage:
 * the header then uses the app's own theme, and the name and premise still
 * identify the scene.
 */
@Composable
internal fun SceneHeader(
    name: String,
    premise: String,
    skin: SceneSkin?,
    style: StageHeaderStyle = StageHeaderStyle.Editorial,
    modifier: Modifier = Modifier,
    /**
     * The character's portrait, when the card names one.
     *
     * Display data: the card's images never reach the prompt. This is the same
     * `CardPortrait` the picker and the card editor draw, so the character has
     * one face everywhere; [avatarPresent] is true even while the picture is
     * still decoding, so the name and its portrait do not jump when it arrives.
     */
    avatar: ImageBitmap? = null,
    avatarPresent: Boolean = false,
    /** Tapping the portrait opens the gallery; null when it is decorative. */
    onAvatarClick: (() -> Unit)? = null,
) {
    val kicker = skin?.kicker.orEmpty()
    val accent = MaterialTheme.colorScheme.primary
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val titleStyle = skin?.titleStyle ?: StageTitleStyle.Quiet
    val stamp = titleStyle == StageTitleStyle.Stamp
    val titleText = if (stamp) name.uppercase() else name
    val titleTypography = when (titleStyle) {
        StageTitleStyle.Quiet -> MaterialTheme.typography.headlineMedium
        StageTitleStyle.Display -> MaterialTheme.typography.displaySmall
        StageTitleStyle.Stamp -> MaterialTheme.typography.titleMedium.copy(letterSpacing = 2.sp)
    }
    val titleAlign = if (style == StageHeaderStyle.Plate) TextAlign.Center else null
    val title = @Composable {
        if (stamp) {
            // A stamp is a label, not a headline: small type in a thin accent
            // rule. The box is the app's; the title is still the scene's name.
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = if (style == StageHeaderStyle.Plate) {
                    Alignment.Center
                } else {
                    Alignment.CenterStart
                },
            ) {
                Box(
                    modifier = Modifier
                        .border(1.dp, accent.copy(alpha = 0.8f), RoundedCornerShape(2.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = titleText,
                        style = titleTypography,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = titleAlign,
                    )
                }
            }
        } else {
            Text(
                text = titleText,
                style = titleTypography,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = titleAlign,
                modifier = if (style == StageHeaderStyle.Plate) {
                    Modifier.fillMaxWidth()
                } else {
                    Modifier
                },
            )
        }
    }
    val premiseLine = @Composable {
        if (premise.isNotBlank()) {
            Text(
                text = premise,
                style = MaterialTheme.typography.bodyMedium,
                color = muted,
                textAlign = if (style == StageHeaderStyle.Plate) TextAlign.Center else null,
                modifier = if (style == StageHeaderStyle.Plate) Modifier.fillMaxWidth() else Modifier,
            )
        }
    }
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = if (style == StageHeaderStyle.Plate) {
            Alignment.CenterHorizontally
        } else {
            Alignment.Start
        },
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        when (style) {
            StageHeaderStyle.Editorial -> {
                val words: @Composable () -> Unit = {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (skin != null && kicker.isNotBlank()) {
                            Eyebrow(text = kicker, color = accent)
                        }
                        title()
                        premiseLine()
                    }
                }
                if (avatarPresent) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CardPortrait(
                            image = avatar,
                            name = name,
                            size = 56.dp,
                            onClick = onAvatarClick,
                        )
                        Box(modifier = Modifier.weight(1f)) { words() }
                    }
                } else {
                    words()
                }
                Spacer(Modifier.height(2.dp))
                Hairline(color = MaterialTheme.colorScheme.outlineVariant)
            }
            StageHeaderStyle.Plate -> {
                if (avatarPresent) {
                    CardPortrait(
                        image = avatar,
                        name = name,
                        size = 64.dp,
                        onClick = onAvatarClick,
                    )
                }
                if (skin != null && kicker.isNotBlank()) {
                    Text(
                        text = kicker.uppercase(),
                        style = MaterialTheme.typography.labelMedium,
                        color = accent,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                title()
                premiseLine()
                Spacer(Modifier.height(4.dp))
                Box(
                    modifier = Modifier
                        .width(28.dp)
                        .height(1.dp)
                        .background(accent.copy(alpha = 0.8f)),
                )
            }
            StageHeaderStyle.Bare -> {
                title()
                Spacer(Modifier.height(2.dp))
                Hairline(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}

/**
 * The page's running foot: the scene title in the muted metadata voice.
 *
 * It is app data, not model text, and it is deliberately not a page number: a
 * conversation is not paginated, so a number would be a lie. Blank titles draw
 * nothing -- a hairline with no line above it is a row the reader has to ignore.
 */
@Composable
internal fun SceneFooter(title: String, modifier: Modifier = Modifier) {
    if (title.isBlank()) return
    val accent = MaterialTheme.colorScheme.primary
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(modifier = modifier.fillMaxWidth()) {
        Hairline(color = MaterialTheme.colorScheme.outlineVariant)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 20.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.sp),
                color = muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Box(
                modifier = Modifier
                    .width(14.dp)
                    .height(1.dp)
                    .background(accent.copy(alpha = 0.8f)),
            )
        }
    }
}

/**
 * The page's front matter: a place line, an epigraph and its attribution.
 *
 * The story follows it, so the block ends with the stage's ornament when there
 * is an epigraph to close. Every string is scene data the author wrote; the
 * renderer only chooses the type roles, which is the same split as the header.
 */
@Composable
internal fun SceneFrontMatter(
    front: SceneFront,
    ornament: StageOrnament,
    modifier: Modifier = Modifier,
) {
    val placeLine = listOf(front.place, front.time)
        .filter { it.isNotBlank() }
        .joinToString(" · ")
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (placeLine.isNotBlank()) {
            Eyebrow(text = placeLine, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (front.epigraph.isNotBlank()) {
            Text(
                text = front.epigraph,
                style = MaterialTheme.typography.bodyLarge.copy(fontStyle = FontStyle.Italic),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp),
            )
            if (front.attribution.isNotBlank()) {
                Text(
                    text = "— ${front.attribution}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.End,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            SceneOrnament(
                ornament = ornament,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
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
        StageOrnament.Asterism -> Text(
            text = "※",
            modifier = modifier.fillMaxWidth(),
            color = accent.copy(alpha = 0.9f),
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
        )
        StageOrnament.Wave -> Text(
            text = "〜",
            modifier = modifier.fillMaxWidth(),
            color = muted,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
        )
        StageOrnament.Star -> Text(
            text = "☆",
            modifier = modifier.fillMaxWidth(),
            color = accent.copy(alpha = 0.9f),
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
        )
        StageOrnament.Square -> Text(
            text = "□",
            modifier = modifier.fillMaxWidth(),
            color = muted,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
        )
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
 * Whether the status strip must move the cast and the door to a second line.
 *
 * At the default font the strip is one row: the pins, a divider, the present
 * cast, the door. At a large font those four no longer fit -- at 1.5x the last
 * pin was clipped mid-number while the fixed slots kept their width -- so the
 * cast and the door take a second line and the pins keep the whole width. The
 * threshold is a constant, not a measurement: what changes is the text scale,
 * and 1.2 is the first step where a three-pin strip with a cast name no longer
 * fits on a 393dp phone. Pinned by `SceneHudLayoutTest`.
 */
internal fun sceneHudStacks(fontScale: Float): Boolean = fontScale > 1.2f

/**
 * The status document's HUD: the pinned fields and who is in the scene.
 *
 * Same place and chrome as the stage's four-field strip, but every entry is
 * painted by its closed kind -- a number gets its bar, an enum a tag, a boolean
 * a word -- so a glance carries the value's shape as well as its text. Present
 * people and the **Status ›** door sit in fixed slots after the scrolling pins:
 * "who is in the scene" must not need a swipe. Empty when there is nothing to
 * glance at: the caller falls back to the stage strip.
 */
@Composable
internal fun SceneStateHud(
    state: SceneState,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val hud = remember(state) { RoleplayState.hud(state) }
    if (hud.isEmpty) return
    val openLabel = stringResource(R.string.scene_status_page)
    val pinScroll = rememberScrollState()
    val hudSurface = MaterialTheme.colorScheme.surface
    // One row has to hold the pins, the cast and the door. At a large font the
    // pins lose: at 1.5x the last value was clipped mid-number while the fixed
    // slots kept their width. Stacking the cast and the door onto a second line
    // gives the pins the whole width, and the strip grows taller instead of
    // pretending a half-drawn value is the value.
    val stacked = sceneHudStacks(LocalDensity.current.fontScale)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clickable(
                enabled = onClick != null,
                onClickLabel = if (onClick != null) openLabel else null,
                onClick = { onClick?.invoke() },
            ),
    ) {
        Hairline(color = MaterialTheme.colorScheme.outlineVariant)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(hudSurface),
        ) {
            if (stacked) {
                HudPins(
                    entries = hud.pins,
                    scroll = pinScroll,
                    surface = hudSurface,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (hud.presentPeople.isNotEmpty() || onClick != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 20.dp, end = 14.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (hud.presentPeople.isNotEmpty()) {
                            HudPresentPeople(
                                people = hud.presentPeople,
                                modifier = Modifier.weight(1f),
                            )
                        } else {
                            Spacer(Modifier.weight(1f))
                        }
                        if (onClick != null) HudDoor(label = openLabel)
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // The pins scroll; presence and the door stay put. The Box
                    // exists so the right-edge fade is drawn *over* the scrolled
                    // row instead of scrolling with it.
                    HudPins(
                        entries = hud.pins,
                        scroll = pinScroll,
                        surface = hudSurface,
                        modifier = Modifier.weight(1f),
                    )
                    // Presence is the one part that must stay visible: a pin can
                    // be scrolled to, but "who is in the scene" is the answer the
                    // strip exists for. It gets a fixed, capped slot before the
                    // door.
                    if (hud.presentPeople.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .height(22.dp)
                                .width(1.dp)
                                .background(MaterialTheme.colorScheme.outlineVariant),
                        )
                        HudPresentPeople(
                            people = hud.presentPeople,
                            modifier = Modifier
                                .padding(start = 12.dp)
                                .widthIn(max = 132.dp),
                        )
                    }
                    // The strip is tappable as a whole; this is the visible
                    // promise of it.
                    if (onClick != null) {
                        HudDoor(
                            label = openLabel,
                            modifier = Modifier.padding(start = 12.dp, end = 14.dp),
                        )
                    }
                }
            }
        }
    }
}

/**
 * The scrolling pins and the fade that says "there is more".
 *
 * The fade is drawn over the scrolled row, not with it, and is a fixed 48dp
 * band with absolute stops: `Brush.horizontalGradient` builds its shader for
 * the rect it paints, so fractional stops over a wider row would start past
 * the band and paint nothing.
 */
@Composable
private fun HudPins(
    entries: List<StateHudEntry>,
    scroll: ScrollState,
    surface: Color,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier) {
        Row(
            modifier = Modifier
                .horizontalScroll(scroll)
                .padding(start = 20.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            entries.forEach { entry -> HudPin(entry) }
        }
        Box(
            modifier = Modifier
                .matchParentSize()
                .drawWithContent {
                    drawContent()
                    if (!scroll.canScrollForward) return@drawWithContent
                    val fade = 48.dp.toPx()
                    drawRect(
                        brush = Brush.horizontalGradient(
                            0f to surface.copy(alpha = 0f),
                            1f to surface,
                            startX = size.width - fade,
                            endX = size.width,
                        ),
                    )
                },
        )
    }
}

/** The visible promise that the strip opens the status page. */
@Composable
private fun HudDoor(label: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Eyebrow(text = label, color = MaterialTheme.colorScheme.primary)
        Text(
            text = "›",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

/** One pinned field: its label and a value drawn by the field's kind. */
@Composable
private fun HudPin(entry: StateHudEntry) {
    val field = entry.field
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Eyebrow(text = entry.label, color = MaterialTheme.colorScheme.onSurfaceVariant)
        when (RoleplayState.kindOf(field)) {
            StateValueKind.Number -> {
                val number = field.number
                val min = field.min
                val max = field.max
                val fraction = if (number != null && min != null && max != null && max > min) {
                    ((number - min) / (max - min)).toFloat().coerceIn(0f, 1f)
                } else {
                    null
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (fraction != null) {
                        LinearProgressIndicator(
                            progress = { fraction },
                            modifier = Modifier
                                .width(44.dp)
                                .height(3.dp),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                        )
                    }
                    HudValue(text = RoleplayState.valueText(field))
                }
            }
            StateValueKind.Enum -> SceneEnumTag(field = field, small = true)
            StateValueKind.Boolean -> HudValue(
                text = stringResource(
                    if (field.flag) R.string.scene_status_yes else R.string.scene_status_no,
                ),
            )
            StateValueKind.List -> HudValue(
                text = field.items.joinToString(" · ").ifBlank { "—" },
            )
            StateValueKind.Text, null -> HudValue(text = field.text.ifBlank { "—" })
        }
    }
}

/** A short value in the HUD's body voice; one line. */
@Composable
private fun HudValue(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/**
 * An enum value as a tag, shared by the HUD and the status page.
 *
 * A value the author did not suggest is a story-coined value: it is drawn as an
 * outlined tag rather than a filled one, so the reader can tell "one of the
 * listed moods" from "the story invented this one" without a second label.
 * [small] is the HUD's compact glance; the status page uses the larger form.
 */
@Composable
internal fun SceneEnumTag(
    field: StateField,
    modifier: Modifier = Modifier,
    small: Boolean = false,
) {
    val value = field.option.ifBlank { "—" }
    val custom = field.option.isNotBlank() && field.option !in field.options
    Surface(
        modifier = modifier,
        color = if (custom) {
            Color.Transparent
        } else {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
        },
        contentColor = if (custom) {
            MaterialTheme.colorScheme.onSurface
        } else {
            MaterialTheme.colorScheme.primary
        },
        shape = RoundedCornerShape(if (small) 4.dp else 6.dp),
        border = if (custom) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
        } else {
            null
        },
    ) {
        Text(
            text = value,
            style = if (small) {
                MaterialTheme.typography.bodySmall
            } else {
                MaterialTheme.typography.bodyMedium
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(
                horizontal = if (small) 6.dp else 8.dp,
                vertical = if (small) 1.dp else 3.dp,
            ),
        )
    }
}

/** Present people, capped at three plus a `+N`: a cast summary, not a list. */
@Composable
private fun HudPresentPeople(
    people: List<StatePerson>,
    modifier: Modifier = Modifier,
) {
    val shown = people.take(3)
    val overflow = people.size - shown.size
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Eyebrow(
            text = stringResource(R.string.scene_status_in_scene),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = shown.joinToString(" · ") { it.name } +
                if (overflow > 0) " +$overflow" else "",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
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
