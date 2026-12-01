package com.inhuman.core.engine.roleplay

import kotlinx.serialization.Serializable
import kotlin.math.pow
import kotlin.math.roundToInt

/** The stored stage shape; [RoleplayStage.VERSION] publishes the same number. */
private const val STAGE_VERSION = 1

/**
 * The appearance of one role-play scene page.
 *
 * ## What this is, and what it is not
 *
 * It is **display configuration**: how the transcript and the composer look while
 * the scene is open. It is not prompt content -- [RoleplayPrompt.renderScene]
 * never renders it, so changing it cannot change a request or a cache prefix --
 * and it is not capability: nothing here reaches a tool, an approval, a grant or
 * the network, and the app's own chrome is not affected.
 *
 * ## Why the values are names, not numbers
 *
 * The author of a stage may be the workshop agent, and an agent cannot see the
 * result it is producing. Handing it pixels, font sizes or hex colours would
 * make the user the agent's sensor: every iteration costs a human look, and the
 * loop does not converge (`docs/08-port-philosophy.md` §1.8, "freedom ends where
 * the feedback ends"). So the vocabulary is closed and semantic -- a mood, a
 * presentation, an ornament, a ground, a density -- and every combination here
 * is known to be readable. The perceptual values behind those names (the
 * palettes, the spacing each density selects, the contrast floor) live in the
 * app, where they are guaranteed by construction; the author only chooses one.
 *
 * ## Tolerance in one direction only
 *
 * A stored stage is read leniently: an unknown mood from a newer release falls
 * back to the default instead of making the scene fail to open. The authoring
 * path is strict: [validate] reports an unknown value so the model can fix the
 * file before the user ever sees it. [normalize] is the boundary between the
 * two.
 *
 * See `docs/proposals/rp-stage-authoring.md`.
 */
@Serializable
data class SceneStage(
    /** Bumped only if the stored shape's meaning changes. */
    val version: Int = STAGE_VERSION,
    /** One of [StageMood] ids; empty means the default. */
    val mood: String = "",
    /** One of [StagePresentation] ids; empty means the default. */
    val presentation: String = "",
    /** One of [StageOrnament] ids; empty means the default. */
    val ornament: String = "",
    /** One of [StageAccent] ids; empty means the default. */
    val accent: String = "",
    /** One of [StageTypeface] ids; empty means the default. */
    val typeface: String = "",
    /**
     * One of [StageGround] ids; empty means the default.
     *
     * Where the palette's second tone sits behind the words. It paints a
     * gradient between `background` and `surface` -- the two colours the
     * contrast check already measures -- so it adds range without adding a
     * readability risk.
     */
    val ground: String = "",
    /** One of [StageDensity] ids; empty means the default. */
    val density: String = "",
    /** One of [StageHeaderStyle] ids; empty means the default. */
    val header: String = "",
    /** One of [StagePanelPlacement] ids; empty means the default. */
    val panelPlacement: String = "",
    /** The small line above the title, e.g. "第三场 · 内景 · 旧宅门廊 · 黄昏". */
    val kicker: String = "",
    /** One or more [StagePanelField] ids, in display order. */
    val panel: List<String> = emptyList(),
    /**
     * The text under each panel field, keyed by [StagePanelField] id.
     *
     * A value without a matching id is added to [panel] by [RoleplayStage.normalize],
     * so an author cannot publish an invisible value. Empty values are dropped.
     */
    val panelValues: Map<String, String> = emptyMap(),
    /**
     * Stage mode: the page hides the app bar and owns the whole window.
     *
     * Display only, like the rest of the stage; the system back gesture and a
     * floating back control remain the way out.
     */
    val immersive: Boolean = false,
)

/** What the page is for: one palette pair, named by a mood. */
enum class StageMood(
    val id: String,
    /** One line of guidance for the author, published in `rp_format`. */
    val bestFor: String,
    val light: StagePalette,
    val dark: StagePalette,
) {
    /** Warm paper, ink, cinnabar; old stories, period settings, rainy memories. */
    Paper(
        "paper",
        "old stories, period settings, rainy memories; warm paper and ink",
        StagePalette(0xFFF1E9DA.toInt(), 0xFFE7DCC8.toInt(), 0xFF211D17.toInt(), 0xFF574C3C.toInt(), 0xFF9C3D2E.toInt()),
        StagePalette(0xFF171310.toInt(), 0xFF221C16.toInt(), 0xFFEFE6D6.toInt(), 0xFFB3A48D.toInt(), 0xFFD98168.toInt()),
    ),

    /** Deep night and amber lamplight; late conversations, suspense, quiet intimacy. */
    Night(
        "night",
        "late conversations, suspense, quiet intimacy; dark and lamplight",
        StagePalette(0xFFE6E3DB.toInt(), 0xFFDAD6CB.toInt(), 0xFF1F2229.toInt(), 0xFF4E5560.toInt(), 0xFF8A5A12.toInt()),
        StagePalette(0xFF0E1117.toInt(), 0xFF161C26.toInt(), 0xFFF3ECDD.toInt(), 0xFFB0A794.toInt(), 0xFFE0AE52.toInt()),
    ),

    /** Near-black with cold cyan and magenta; cyberpunk, urban, fast dialogue. */
    Neon(
        "neon",
        "cyberpunk, urban, fast dialogue; near-black with cold accents",
        StagePalette(0xFFE8F2F1.toInt(), 0xFFD9E8E6.toInt(), 0xFF0F1F1E.toInt(), 0xFF405B59.toInt(), 0xFF0B6E66.toInt()),
        StagePalette(0xFF070A0F.toInt(), 0xFF0F1720.toInt(), 0xFFE8FBF7.toInt(), 0xFF9DB6B3.toInt(), 0xFF56E8D5.toInt()),
    ),

    /** Rice paper and a red seal; wuxia, historical settings, confrontations. */
    Ink(
        "ink",
        "wuxia, historical settings, confrontations; rice paper and a red seal",
        StagePalette(0xFFF6F1E6.toInt(), 0xFFECE4D3.toInt(), 0xFF1D1914.toInt(), 0xFF5E5446.toInt(), 0xFFA63B2C.toInt()),
        StagePalette(0xFF12100D.toInt(), 0xFF1C1814.toInt(), 0xFFEFE6D6.toInt(), 0xFFB0A28C.toInt(), 0xFFD97A63.toInt()),
    ),
    ;

    companion object {
        fun fromOrNull(raw: String?): StageMood? {
            val id = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.id == id }
        }

        fun from(raw: String?): StageMood = fromOrNull(raw) ?: Paper
    }
}

/**
 * How a reply is laid out.
 *
 * All three layouts are implemented: [Novel] is the prose page, [Chat] puts
 * speech in bubbles and [Screenplay] gives each cue line a speaker. The
 * vocabulary is closed: a value outside this enum is refused by
 * [RoleplayStage.validate] rather than silently drawn as something else.
 */
enum class StagePresentation(val id: String) {
    /** Prose page: dialogue blocks, indented narration, stage directions. */
    Novel("novel"),

    /** Chat page: speech in bubbles, narration and direction as asides. */
    Chat("chat"),

    /** Screenplay page: a speaker cue, then the line; directions are asides. */
    Screenplay("screenplay"),
    ;

    companion object {
        /**
         * The layouts the app can actually draw.
         *
         * The schema and the picker publish exactly this list; a reserved value
         * would be the "greyed row" the catalogue refuses, in text form.
         */
        val implemented: List<StagePresentation> = entries.toList()

        fun fromOrNull(raw: String?): StagePresentation? {
            val id = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.id == id }
        }

        /** The stored fallback: an unknown value reads as the novel page. */
        fun from(raw: String?): StagePresentation =
            fromOrNull(raw)?.takeIf { it in implemented } ?: Novel
    }
}

/** A scene-break / page ornament. */
enum class StageOrnament(val id: String) {
    Rule("rule"),
    Dots("dots"),
    Seal("seal"),
    Frame("frame"),
    ;

    companion object {
        fun fromOrNull(raw: String?): StageOrnament? {
            val id = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.id == id }
        }

        fun from(raw: String?): StageOrnament = fromOrNull(raw) ?: Rule
    }
}

/**
 * A named accent override.
 *
 * [Auto] follows the mood. The explicit values are curated pairs -- one for the
 * light scheme, one for the dark one -- because the same hue cannot pass
 * contrast against both a paper background and a near-black one.
 */
enum class StageAccent(val id: String, val light: Int?, val dark: Int?) {
    Auto("auto", null, null),
    Cinnabar("cinnabar", 0xFF9C3D2E.toInt(), 0xFFD98168.toInt()),
    Amber("amber", 0xFF8A5A12.toInt(), 0xFFE0AE52.toInt()),
    Jade("jade", 0xFF1F6B56.toInt(), 0xFF63C7AA.toInt()),
    Cyan("cyan", 0xFF0B6E66.toInt(), 0xFF56E8D5.toInt()),
    Rose("rose", 0xFF8E3B5A.toInt(), 0xFFE08CAB.toInt()),
    ;

    companion object {
        fun fromOrNull(raw: String?): StageAccent? {
            val id = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.id == id }
        }

        fun from(raw: String?): StageAccent = fromOrNull(raw) ?: Auto
    }
}

/**
 * The reading face.
 *
 * [Serif] uses the bundled Noto Serif SC; [Sans] is the system face. Sizes,
 * weights and line heights are not part of this: they are the app's type scale,
 * which the scene cannot override.
 */
enum class StageTypeface(val id: String) {
    Sans("sans"),
    Serif("serif"),
    ;

    companion object {
        fun fromOrNull(raw: String?): StageTypeface? {
            val id = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.id == id }
        }

        fun from(raw: String?): StageTypeface = fromOrNull(raw) ?: Serif
    }
}

/**
 * Where the page's second tone sits behind the words.
 *
 * A ground is not a colour: the renderer blends the palette's `background` into
 * its `surface`, and [RoleplayStage.validate] already proves text over both.
 * Any blend between two readable grounds is readable, so this axis adds range
 * without adding a contrast risk -- which is what lets an author who cannot see
 * the page choose it.
 */
enum class StageGround(val id: String, val bestFor: String) {
    /** The page is one even tone. */
    Plain("plain", "an even page; nothing between the reader and the words"),

    /** The second tone gathers at the top, like light over an opening. */
    Canopy("canopy", "a wash from above; an opening, a title page, dawn"),

    /** The second tone above and below, and the page reads as an interior. */
    Room("room", "washes above and below; an interior, a letter, a room at night"),
    ;

    companion object {
        fun fromOrNull(raw: String?): StageGround? {
            val id = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.id == id }
        }

        fun from(raw: String?): StageGround = fromOrNull(raw) ?: Plain
    }
}

/**
 * The page's reading rhythm.
 *
 * Only the gaps between blocks and between messages change; the type scale is
 * the app's. The values are named paces, not numbers: "compact" is a choice an
 * author can make from the story, "14dp" is one only a reader can judge.
 */
enum class StageDensity(val id: String, val bestFor: String) {
    /** Short beats: the page reads faster. */
    Compact("compact", "short beats, action, a chase; the page reads faster"),

    /** The app's default rhythm. */
    Balanced("balanced", "the default reading rhythm"),

    /** Room around every block: a slow scene. */
    Airy("airy", "slow scenes, silence, an elegy; the page leaves room"),
    ;

    companion object {
        fun fromOrNull(raw: String?): StageDensity? {
            val id = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.id == id }
        }

        fun from(raw: String?): StageDensity = fromOrNull(raw) ?: Balanced
    }
}

/**
 * How the page's opening block is set.
 *
 * All three are implemented by the same header composable; the values change
 * alignment and what is shown, never the type scale. They are named compositions
 * rather than alignment values because a page should be judged as a whole.
 */
enum class StageHeaderStyle(val id: String, val bestFor: String) {
    /** Left-aligned kicker, name and premise; the default page. */
    Editorial("editorial", "a field note or a novel's opening; kicker, name and premise"),

    /** Centred name over a short accent rule; a title page. */
    Plate("plate", "a title page or a formal scene; the name centred over a short rule"),

    /** The name and a rule only; the title carries the scene. */
    Bare("bare", "the title carries the scene; no kicker or premise on the page"),
    ;

    companion object {
        fun fromOrNull(raw: String?): StageHeaderStyle? {
            val id = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.id == id }
        }

        fun from(raw: String?): StageHeaderStyle = fromOrNull(raw) ?: Editorial
    }
}

/**
 * Where the status surface sits: above the composer (the default) or under the
 * page header.
 *
 * It moves whatever the scene shows -- the typed status HUD or the four-field
 * strip -- so a scene never has two status surfaces at once.
 */
enum class StagePanelPlacement(val id: String, val bestFor: String) {
    /** Above the composer, near the player's hands. */
    Footer("footer", "the status stays near the composer; the default"),

    /** Under the header, like a game HUD. */
    Header("header", "a HUD under the header; the story reads below the status"),
    ;

    companion object {
        fun fromOrNull(raw: String?): StagePanelPlacement? {
            val id = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.id == id }
        }

        fun from(raw: String?): StagePanelPlacement = fromOrNull(raw) ?: Footer
    }
}

/**
 * One field of the optional status strip.
 *
 * The field ids are fixed; the labels and values are content the author may
 * write. Rendering is a later phase; the vocabulary is here so a stage can be
 * stored and validated today without a migration when the strip lands.
 */
enum class StagePanelField(val id: String) {
    Time("time"),
    Place("place"),
    Mood("mood"),
    Bond("bond"),
    ;

    companion object {
        fun fromOrNull(raw: String?): StagePanelField? {
            val id = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.id == id }
        }
    }
}

/** The opaque colours one scheme paints with. Alpha is always 0xFF. */
data class StagePalette(
    val background: Int,
    val surface: Int,
    val text: Int,
    val muted: Int,
    val accent: Int,
)

/** Ceilings the stage obeys; they are display limits, not prompt limits. */
object RoleplayStageLimits {
    /** The kicker is a page-header line, not a paragraph. */
    const val KICKER_MAX = 40

    /** A status strip with more than four fields is a dashboard, not a scene. */
    const val MAX_PANEL_FIELDS = 4

    /** One panel value is a word or a date, not a paragraph. */
    const val PANEL_VALUE_MAX = 40

    /** WCAG AA for body text. */
    const val TEXT_CONTRAST_MIN = 4.5

    /** WCAG AA for large or secondary text and for non-text ornament. */
    const val SECONDARY_CONTRAST_MIN = 3.0
}

/**
 * The stage vocabulary: normalization, validation, description and contrast.
 *
 * Pure Kotlin by design. The app maps a [StagePalette] to a Compose
 * `ColorScheme`; the engine owns the names and the numbers that make the
 * vocabulary checkable without a device.
 */
object RoleplayStage {

    const val VERSION = STAGE_VERSION

    /** True when the raw stage names something; a stage of only blanks is no stage. */
    private fun SceneStage?.namesSomething(): Boolean {
        val stage = this ?: return false
        return stage.mood.isNotBlank() || stage.presentation.isNotBlank() ||
            stage.ornament.isNotBlank() || stage.accent.isNotBlank() ||
            stage.typeface.isNotBlank() || stage.ground.isNotBlank() ||
            stage.density.isNotBlank() || stage.header.isNotBlank() ||
            stage.panelPlacement.isNotBlank() || stage.kicker.isNotBlank() ||
            stage.panel.any { it.isNotBlank() } ||
            stage.panelValues.values.any { it.isNotBlank() } || stage.immersive
    }

    /**
     * The canonical form of a stored or authored stage, or null for "no stage".
     *
     * Unknown values become the defaults (a scene opened from a newer release
     * must not fail), blank values become the defaults, the kicker is trimmed,
     * unknown/duplicate panel fields are dropped, and the version is set to
     * [VERSION]. Nothing is truncated silently: [validate] reports an over-long
     * kicker instead.
     */
    fun normalize(raw: SceneStage?): SceneStage? {
        if (raw == null || !raw.namesSomething()) return null
        // A value without a field id is invisible; normalisation promotes it into
        // the order list so what was authored is what the page shows.
        val knownValues = raw.panelValues.entries
            .mapNotNull { (id, value) ->
                StagePanelField.fromOrNull(id)?.let { field -> field.id to value.trim() }
            }
            .filter { (_, value) -> value.isNotEmpty() }
            .toMap()
        val knownPanel = (raw.panel.mapNotNull { StagePanelField.fromOrNull(it)?.id } +
            knownValues.keys)
            .distinct()
            .take(RoleplayStageLimits.MAX_PANEL_FIELDS)
        return SceneStage(
            version = VERSION,
            mood = StageMood.from(raw.mood).id,
            presentation = StagePresentation.from(raw.presentation).id,
            ornament = StageOrnament.from(raw.ornament).id,
            accent = StageAccent.from(raw.accent).id,
            typeface = StageTypeface.from(raw.typeface).id,
            ground = StageGround.from(raw.ground).id,
            density = StageDensity.from(raw.density).id,
            header = StageHeaderStyle.from(raw.header).id,
            panelPlacement = StagePanelPlacement.from(raw.panelPlacement).id,
            kicker = raw.kicker.trim(),
            panel = knownPanel,
            panelValues = knownValues.filterKeys { it in knownPanel },
            immersive = raw.immersive,
        )
    }

    /**
     * Structural problems in an authored stage.
     *
     * The findings name fields and allowed values but never echo a value the
     * model wrote -- the same rule `rp_validate` follows for prose, so the
     * validator cannot become a read path. An empty stage is a warning: it is
     * legal, it just means the default page.
     */
    fun validate(raw: SceneStage): List<RoleplayValidator.Issue> {
        val issues = mutableListOf<RoleplayValidator.Issue>()
        if (!raw.namesSomething()) {
            issues += RoleplayValidator.Issue(
                "stage",
                "stage is empty; the default page is used",
                warning = true,
            )
            return issues
        }
        if (raw.mood.isNotBlank() && StageMood.fromOrNull(raw.mood) == null) {
            issues += RoleplayValidator.Issue(
                "stage.mood",
                "unknown mood; allowed: ${StageMood.entries.joinToString(", ") { it.id }}",
            )
        }
        val describedPresentation = StagePresentation.fromOrNull(raw.presentation)
        if (raw.presentation.isNotBlank() && describedPresentation == null) {
            val known = StagePresentation.entries.joinToString(", ") { it.id }
            issues += RoleplayValidator.Issue(
                "stage.presentation",
                "unknown presentation; allowed: $known",
            )
        }
        if (raw.ornament.isNotBlank() && StageOrnament.fromOrNull(raw.ornament) == null) {
            issues += RoleplayValidator.Issue(
                "stage.ornament",
                "unknown ornament; allowed: ${StageOrnament.entries.joinToString(", ") { it.id }}",
            )
        }
        if (raw.accent.isNotBlank() && StageAccent.fromOrNull(raw.accent) == null) {
            issues += RoleplayValidator.Issue(
                "stage.accent",
                "unknown accent; allowed: ${StageAccent.entries.joinToString(", ") { it.id }}",
            )
        }
        if (raw.typeface.isNotBlank() && StageTypeface.fromOrNull(raw.typeface) == null) {
            issues += RoleplayValidator.Issue(
                "stage.typeface",
                "unknown typeface; allowed: ${StageTypeface.entries.joinToString(", ") { it.id }}",
            )
        }
        if (raw.ground.isNotBlank() && StageGround.fromOrNull(raw.ground) == null) {
            issues += RoleplayValidator.Issue(
                "stage.ground",
                "unknown ground; allowed: ${StageGround.entries.joinToString(", ") { it.id }}",
            )
        }
        if (raw.density.isNotBlank() && StageDensity.fromOrNull(raw.density) == null) {
            issues += RoleplayValidator.Issue(
                "stage.density",
                "unknown density; allowed: ${StageDensity.entries.joinToString(", ") { it.id }}",
            )
        }
        if (raw.header.isNotBlank() && StageHeaderStyle.fromOrNull(raw.header) == null) {
            issues += RoleplayValidator.Issue(
                "stage.header",
                "unknown header; allowed: " +
                    StageHeaderStyle.entries.joinToString(", ") { it.id },
            )
        }
        if (
            raw.panelPlacement.isNotBlank() &&
            StagePanelPlacement.fromOrNull(raw.panelPlacement) == null
        ) {
            issues += RoleplayValidator.Issue(
                "stage.panelPlacement",
                "unknown panel placement; allowed: " +
                    StagePanelPlacement.entries.joinToString(", ") { it.id },
            )
        }
        val kicker = raw.kicker.trim()
        if (kicker.length > RoleplayStageLimits.KICKER_MAX) {
            issues += RoleplayValidator.Issue(
                "stage.kicker",
                "${kicker.length} characters, over the " +
                    "${RoleplayStageLimits.KICKER_MAX}-character limit",
            )
        }
        val panelIds = raw.panel.filter { it.isNotBlank() }
        val knownPanel = panelIds.mapNotNull { StagePanelField.fromOrNull(it) }
        if (knownPanel.size != panelIds.size) {
            issues += RoleplayValidator.Issue(
                "stage.panel",
                "unknown panel field; allowed: " +
                    StagePanelField.entries.joinToString(", ") { it.id },
            )
        }
        if (knownPanel.size != knownPanel.distinct().size) {
            issues += RoleplayValidator.Issue(
                "stage.panel",
                "duplicate panel field; the repeat is ignored",
                warning = true,
            )
        }
        val panelValueIds = raw.panelValues.keys.mapNotNull { StagePanelField.fromOrNull(it)?.id }
        if (panelValueIds.size != raw.panelValues.size) {
            issues += RoleplayValidator.Issue(
                "stage.panelValues",
                "unknown panel field; allowed: " +
                    StagePanelField.entries.joinToString(", ") { it.id },
            )
        }
        raw.panelValues.forEach { (id, value) ->
            if (StagePanelField.fromOrNull(id) != null &&
                value.trim().length > RoleplayStageLimits.PANEL_VALUE_MAX
            ) {
                issues += RoleplayValidator.Issue(
                    "stage.panelValues",
                    "a panel value is over the " +
                        "${RoleplayStageLimits.PANEL_VALUE_MAX}-character limit",
                )
            }
        }
        val unionFields = (knownPanel.map { it.id } + panelValueIds).distinct()
        if (unionFields.size > RoleplayStageLimits.MAX_PANEL_FIELDS) {
            issues += RoleplayValidator.Issue(
                "stage.panel",
                "${unionFields.size} fields, over the " +
                    "${RoleplayStageLimits.MAX_PANEL_FIELDS}-field limit",
            )
        }
        issues += contrastIssues(raw)
        return issues
    }

    /**
     * The text an author gets back instead of a yes/no.
     *
     * It is how an agent checks a page it cannot see: which mood, which layout,
     * which ground and density, and the measured contrast of the palette's text
     * roles in both schemes.
     */
    fun describe(raw: SceneStage?): String {
        val stage = normalize(raw) ?: return "stage: default (no stage set)"
        val mood = StageMood.from(stage.mood)
        val accent = StageAccent.from(stage.accent)
        val light = palette(mood, accent, dark = false)
        val dark = palette(mood, accent, dark = true)
        return buildString {
            append("stage: ").append(stage.mood)
            append(" / ").append(stage.presentation)
            append("; typeface ").append(stage.typeface)
            append("; ornament ").append(stage.ornament)
            append("; accent ").append(stage.accent)
            append("; ground ").append(stage.ground)
            append("; density ").append(stage.density)
            append("; header ").append(stage.header)
            append("; placement ").append(stage.panelPlacement)
            append("; kicker ").append(stage.kicker.length).append('/')
            append(RoleplayStageLimits.KICKER_MAX)
            append("; panel ")
            append(
                if (stage.panel.isEmpty()) {
                    "none"
                } else {
                    stage.panel.joinToString(", ") { id ->
                        val value = stage.panelValues[id]
                        if (value.isNullOrBlank()) id else "$id=$value"
                    }
                },
            )
            append("; immersive ").append(if (stage.immersive) "yes" else "no")
            append("; contrast light text ").append(oneDecimal(contrastRatio(light.text, light.background)))
            append(":1 muted ").append(oneDecimal(contrastRatio(light.muted, light.background)))
            append(":1 accent ").append(oneDecimal(contrastRatio(light.accent, light.background)))
            append(":1, dark text ").append(oneDecimal(contrastRatio(dark.text, dark.background)))
            append(":1 muted ").append(oneDecimal(contrastRatio(dark.muted, dark.background)))
            append(":1 accent ").append(oneDecimal(contrastRatio(dark.accent, dark.background)))
            append(":1")
        }
    }

    /** The palette for one scheme, with the mood's accent or the named override. */
    fun palette(mood: StageMood, accent: StageAccent, dark: Boolean): StagePalette {
        val base = if (dark) mood.dark else mood.light
        val override = if (dark) accent.dark else accent.light
        return if (override == null) base else base.copy(accent = override)
    }

    /** WCAG relative luminance of an opaque ARGB colour. */
    fun relativeLuminance(argb: Int): Double {
        fun channel(shift: Int): Double {
            val value = ((argb shr shift) and 0xFF) / 255.0
            return if (value <= 0.04045) value / 12.92 else ((value + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
    }

    /** WCAG contrast ratio; 1.0 means identical colours, 21.0 black on white. */
    fun contrastRatio(foreground: Int, background: Int): Double {
        val a = relativeLuminance(foreground)
        val b = relativeLuminance(background)
        val high = maxOf(a, b)
        val low = minOf(a, b)
        return (high + 0.05) / (low + 0.05)
    }

    /**
     * Contrast findings for both schemes.
     *
     * The presets all pass today; this is the guard that keeps a future colour
     * edit from shipping an unreadable page. It reports the measured ratios
     * (numbers, not prose) so the author can see what failed.
     */
    private fun contrastIssues(raw: SceneStage): List<RoleplayValidator.Issue> {
        val mood = StageMood.from(raw.mood)
        val accent = StageAccent.from(raw.accent)
        val issues = mutableListOf<RoleplayValidator.Issue>()
        for (dark in listOf(false, true)) {
            val scheme = if (dark) "dark" else "light"
            val palette = palette(mood, accent, dark)
            checkContrast(issues, scheme, "text on background", palette.text, palette.background, RoleplayStageLimits.TEXT_CONTRAST_MIN)
            checkContrast(issues, scheme, "text on surface", palette.text, palette.surface, RoleplayStageLimits.TEXT_CONTRAST_MIN)
            checkContrast(issues, scheme, "muted on background", palette.muted, palette.background, RoleplayStageLimits.SECONDARY_CONTRAST_MIN)
            checkContrast(issues, scheme, "muted on surface", palette.muted, palette.surface, RoleplayStageLimits.SECONDARY_CONTRAST_MIN)
            checkContrast(issues, scheme, "accent on background", palette.accent, palette.background, RoleplayStageLimits.SECONDARY_CONTRAST_MIN)
        }
        return issues
    }

    private fun checkContrast(
        issues: MutableList<RoleplayValidator.Issue>,
        scheme: String,
        role: String,
        foreground: Int,
        background: Int,
        minimum: Double,
    ) {
        val ratio = contrastRatio(foreground, background)
        if (ratio >= minimum) return
        issues += RoleplayValidator.Issue(
            "stage.colour",
            "$scheme $role is ${oneDecimal(ratio)}:1, below the ${oneDecimal(minimum)}:1 minimum",
        )
    }

    private fun oneDecimal(value: Double): String =
        ((value * 10).roundToInt() / 10.0).toString()
}
