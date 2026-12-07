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
    /**
     * One of [StageTexture] ids; empty means the default.
     *
     * A pattern drawn from the same two contrast-checked page colours that
     * [ground] blends, so it cannot lower the text floor. A material (paper,
     * halftone, scanline) rather than a free-form image.
     */
    val texture: String = "",
    /**
     * One of [StageSheet] ids; empty means the default.
     *
     * Whether the page fills the window or sits on it as a sheet or a comic
     * panel. It only moves the page's edge; the text still sits on
     * `background`/`surface`.
     */
    val sheet: String = "",
    /** One of [StageDensity] ids; empty means the default. */
    val density: String = "",
    /**
     * One of [StageParagraph] ids; empty means the default.
     *
     * Whether a prose paragraph steps in (printed CJK) or runs flush and lets
     * the gap separate paragraphs (western/web). One block of leading
     * whitespace, not a type scale: the sizes stay the app's.
     */
    val paragraph: String = "",
    /**
     * One of [StageSpeech] ids; empty means the default.
     *
     * How a line of speech is drawn: the layout's own shape (auto), or one
     * treatment for every layout -- plain prose, an accent rail, a bubble.
     */
    val speech: String = "",
    /**
     * One of [StageMargin] ids; empty means the default.
     *
     * How much air the page keeps at its sides. The app owns the numbers; the
     * author chooses a named width.
     */
    val margin: String = "",
    /** One of [StageHeaderStyle] ids; empty means the default. */
    val header: String = "",
    /** One of [StageTitleStyle] ids; empty means the default. */
    val title: String = "",
    /** One of [StagePanelPlacement] ids; empty means the default. */
    val panelPlacement: String = "",
    /** One of [StageFooter] ids; empty means the default. */
    val footer: String = "",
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

/**
 * What the page is for: one palette pair, named by a mood.
 *
 * The set deliberately spans two kinds of page. [Paper], [Night], [Neon] and
 * [Ink] are low-chroma materials -- warm paper, lamplight, a dark room, rice
 * paper -- and they are the literary end. The later entries are saturated
 * genre palettes (comic, synthwave, terminal, desert, ocean, candy, forest), so
 * a scene does not have to look like a novel. A mood is a *material*, not a
 * genre test: any story may pick any page.
 */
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

    /** Hard black, white and one signal red; comics, thrillers, action. */
    Graphic(
        "graphic",
        "comic pages, thrillers, action; hard black, white and signal red",
        StagePalette(0xFFF7F7F5.toInt(), 0xFFE9E9E6.toInt(), 0xFF0C0C0C.toInt(), 0xFF55555A.toInt(), 0xFFD7261E.toInt()),
        StagePalette(0xFF0A0A0B.toInt(), 0xFF161618.toInt(), 0xFFF7F7F4.toInt(), 0xFFA6A6AC.toInt(), 0xFFFF4438.toInt()),
    ),

    /** Deep violet with hot magenta; synthwave, cyber-city, neon romance. */
    Synth(
        "synth",
        "synthwave, cyber-city, neon romance; deep violet and hot magenta",
        StagePalette(0xFFF0E3FB.toInt(), 0xFFE4D2F5.toInt(), 0xFF241333.toInt(), 0xFF6B5580.toInt(), 0xFFB01E7A.toInt()),
        StagePalette(0xFF100819.toInt(), 0xFF1C0F2B.toInt(), 0xFFF7ECFF.toInt(), 0xFFB49BCB.toInt(), 0xFFFF5FC8.toInt()),
    ),

    /** Near-black and phosphor green; hacking, tactical, science-fiction console. */
    Terminal(
        "terminal",
        "hacking, tactical, science-fiction console; near-black and phosphor green",
        StagePalette(0xFFE5EFDF.toInt(), 0xFFD7E5D0.toInt(), 0xFF0D1A10.toInt(), 0xFF4B5E4F.toInt(), 0xFF137A3C.toInt()),
        StagePalette(0xFF050A06.toInt(), 0xFF0B130D.toInt(), 0xFFD9F7DF.toInt(), 0xFF83A78C.toInt(), 0xFF4BE38A.toInt()),
    ),

    /** Sand, burnt orange and ash; desert, road trip, post-apocalypse. */
    Ember(
        "ember",
        "desert, road trip, post-apocalypse; sand, burnt orange and ash",
        StagePalette(0xFFFFE6C8.toInt(), 0xFFFFD7AE.toInt(), 0xFF2A1508.toInt(), 0xFF7C4A2A.toInt(), 0xFFC2410C.toInt()),
        StagePalette(0xFF190C06.toInt(), 0xFF29150B.toInt(), 0xFFFFEADB.toInt(), 0xFFC99B7E.toInt(), 0xFFFF8A3D.toInt()),
    ),

    /** Ice blue and deep navy; ocean, space, calm science fiction. */
    Tide(
        "tide",
        "ocean, space, calm science fiction; ice blue and deep navy",
        StagePalette(0xFFE1EFF9.toInt(), 0xFFCDE5F2.toInt(), 0xFF0A2333.toInt(), 0xFF46697D.toInt(), 0xFF0B6E99.toInt()),
        StagePalette(0xFF05121B.toInt(), 0xFF0B1F2C.toInt(), 0xFFE6F4FB.toInt(), 0xFF8FB0C2.toInt(), 0xFF45C6F0.toInt()),
    ),

    /** Blush pink and candy magenta; romance, comedy, school, cute stories. */
    Candy(
        "candy",
        "romance, comedy, school, cute stories; blush pink and candy magenta",
        StagePalette(0xFFFFE5F0.toInt(), 0xFFFFD3E6.toInt(), 0xFF3A1426.toInt(), 0xFF8A4E66.toInt(), 0xFFD81B7A.toInt()),
        StagePalette(0xFF1A0A12.toInt(), 0xFF2A1120.toInt(), 0xFFFFE6F2.toInt(), 0xFFC98FAD.toInt(), 0xFFFF6EC0.toInt()),
    ),

    /** Sage paper and deep green; fantasy, forest, adventure. */
    Moss(
        "moss",
        "fantasy, forest, adventure; sage paper and deep green",
        StagePalette(0xFFEAF0D5.toInt(), 0xFFDEE7C1.toInt(), 0xFF1B2410.toInt(), 0xFF55663F.toInt(), 0xFF4C7A1F.toInt()),
        StagePalette(0xFF0A1207.toInt(), 0xFF14200E.toInt(), 0xFFEAF2DC.toInt(), 0xFF9CB18A.toInt(), 0xFFA8D45A.toInt()),
    ),

    /** Bone, graphite and silver; a film still, a document, a monochrome page. */
    Noir(
        "noir",
        "a film still, a document, monochrome; bone, graphite and silver",
        StagePalette(0xFFF3F3F0.toInt(), 0xFFE6E6E2.toInt(), 0xFF17181B.toInt(), 0xFF4D5057.toInt(), 0xFF34383E.toInt()),
        StagePalette(0xFF09090A.toInt(), 0xFF141416.toInt(), 0xFFF1F1ED.toInt(), 0xFFA4A4A0.toInt(), 0xFFDCDCD6.toInt()),
    ),

    /** Bone paper and oxblood; gothic, horror, a confession. */
    Blood(
        "blood",
        "gothic, horror, a confession; bone paper and oxblood",
        StagePalette(0xFFEFE6E5.toInt(), 0xFFE2D2D1.toInt(), 0xFF1B1111.toInt(), 0xFF5C4544.toInt(), 0xFF6E1B1A.toInt()),
        StagePalette(0xFF100808.toInt(), 0xFF1D0E0F.toInt(), 0xFFF2E3DE.toInt(), 0xFFB08A84.toInt(), 0xFFC4514B.toInt()),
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

    /**
     * Group chat: every `名字：` paragraph is that member's message, drawn with
     * an avatar and a bubble; a paragraph without a name is narration.
     *
     * Requires a cast of two or more in the scene; with fewer it draws as an
     * ordinary chat.
     */
    Group("group"),
    ;

    companion object {
        /**
         * The layouts the app can actually draw.
         *
         * The schema and the picker publish exactly this list; a reserved value
         * would be the "greyed row" the catalogue refuses, in text form. A
         * layout behind a closed product gate ([RoleplayFeatures]) is not in
         * this list, so `from` falls back to the ordinary page for a scene that
         * stored it and nothing offers it for a new one.
         */
        val implemented: List<StagePresentation> =
            entries.filter { it != Group || RoleplayFeatures.groupChat }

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

    /** A reference mark: a break that is a printed sign rather than a line. */
    Asterism("asterism"),

    /** A wave line: a softer break, like a tide or a hand-drawn rule. */
    Wave("wave"),

    /** A single star: a chapter mark with an accent. */
    Star("star"),

    /** A hollow square: a quiet, graphic break. */
    Square("square"),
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
 * contrast against both a paper background and a near-black one. The hues span
 * the wheel on purpose: the mood palettes carry the page's material, the accent
 * carries its signal, and a warm mood with a violet or lime signal is a
 * different page rather than a recolour.
 */
enum class StageAccent(val id: String, val light: Int?, val dark: Int?) {
    Auto("auto", null, null),
    Cinnabar("cinnabar", 0xFF9C3D2E.toInt(), 0xFFD98168.toInt()),
    Amber("amber", 0xFF8A5A12.toInt(), 0xFFE0AE52.toInt()),
    Jade("jade", 0xFF1F6B56.toInt(), 0xFF63C7AA.toInt()),
    Cyan("cyan", 0xFF0B6E66.toInt(), 0xFF56E8D5.toInt()),
    Rose("rose", 0xFF8E3B5A.toInt(), 0xFFE08CAB.toInt()),
    Violet("violet", 0xFF6B3FB8.toInt(), 0xFFB79AFF.toInt()),
    Magenta("magenta", 0xFFB01E73.toInt(), 0xFFFF6EC7.toInt()),
    Tangerine("tangerine", 0xFFB94A0C.toInt(), 0xFFFF9550.toInt()),
    Lime("lime", 0xFF4F7A0E.toInt(), 0xFFB6E85C.toInt()),
    Azure("azure", 0xFF1F5E9E.toInt(), 0xFF7CC4FF.toInt()),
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
 * The page's material: a pattern drawn from the palette's two page colours.
 *
 * A texture is not an image, a colour or an alpha overlay. It draws `surface`
 * (or a blend of `surface` and `background`) over `background`; both are
 * contrast-checked against the text, so the pattern cannot lower the floor. The
 * author only picks a named material, exactly as with [StageGround].
 */
enum class StageTexture(val id: String, val bestFor: String) {
    /** A flat page; the material comes from colour alone. */
    None("none", "a flat page; the material comes only from colour"),

    /** Paper fibre, cloth or film grain: a physical page. */
    Grain("grain", "paper fibre, cloth or film grain; a physical page"),

    /** A printed dot screen: comics, posters, a loud page. */
    Halftone("halftone", "a printed dot screen; comics, posters, a loud page"),

    /** Thin horizontal lines: a terminal, a monitor, a recording. */
    Scanline("scanline", "thin horizontal lines; a terminal, a monitor, a recording"),

    /** Faint ruled lines: a journal, a school page, a letter. */
    Ruled("ruled", "faint ruled lines; a journal, a school page, a letter"),

    /** A technical grid: a map, a deck, a synth page. */
    Grid("grid", "a technical grid; a map, a deck, a synth page"),

    /** Diagonal hatching: a print, an engraving, a pencil sketch. */
    Hatch("hatch", "diagonal hatching; a print, an engraving, a sketch"),

    /** A woven cross-hatch: cloth, linen, a bound page. */
    Linen("linen", "a woven cross-hatch; cloth, linen, a bound page"),
    ;

    companion object {
        fun fromOrNull(raw: String?): StageTexture? {
            val id = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.id == id }
        }

        fun from(raw: String?): StageTexture = fromOrNull(raw) ?: None
    }
}

/**
 * Whether the page fills the window or sits on it as an object.
 *
 * It moves the page's edge only: the text still sits on `background` and
 * `surface`, both already measured. [Page] and [Panel] are drawn by the app,
 * never supplied by the author as a size or a border width.
 */
enum class StageSheet(val id: String, val bestFor: String) {
    /** The page fills the window; the default. */
    Edge("edge", "the page fills the window; the default"),

    /** A sheet on the desk: margins, a hairline and a soft edge. */
    Page("page", "a sheet on the desk; margins, a hairline and a soft edge"),

    /** A comic panel: square corners and an accent border. */
    Panel("panel", "a comic panel; square corners and an accent border"),
    ;

    companion object {
        fun fromOrNull(raw: String?): StageSheet? {
            val id = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.id == id }
        }

        fun from(raw: String?): StageSheet = fromOrNull(raw) ?: Edge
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
 * How a prose paragraph is set on the novel page.
 *
 * Both are printed conventions, not preferences: [Indent] is the Chinese page
 * (the first line steps in two characters, paragraphs run on), [Flush] is the
 * western/web page (no indent, the paragraph gap separates). The type scale,
 * the line height and the measure stay the app's; this moves one block of
 * leading whitespace.
 */
enum class StageParagraph(val id: String, val bestFor: String) {
    /** The first line steps in; the printed Chinese page. */
    Indent("indent", "a printed Chinese page; the first line steps in, paragraphs run on"),

    /** No indent; the paragraph gap separates, as in a western book or on the web. */
    Flush("flush", "a western or web page; no indent, the paragraph gap separates"),
    ;

    companion object {
        fun fromOrNull(raw: String?): StageParagraph? {
            val id = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.id == id }
        }

        fun from(raw: String?): StageParagraph = fromOrNull(raw) ?: Indent
    }
}

/**
 * How the page draws a line of speech.
 *
 * [Auto] leaves the shape to the layout (the novel page uses [Rail], the chat
 * page uses [Bubble]); the explicit values give both layouts the same
 * treatment, so a scene can read as a script, a printed dialogue or a
 * messenger whichever page it picked. The screenplay layout ignores this axis:
 * its cue line already names the speaker.
 */
enum class StageSpeech(val id: String, val bestFor: String) {
    /** The layout's own shape: rail on the novel page, bubble in chat. */
    Auto("auto", "the layout's own shape: a rail on the novel page, a bubble in chat"),

    /** Speech set like prose: only the colour and the weight separate it. */
    Plain("plain", "speech set like prose, only colour and weight; a script, a transcript"),

    /** A thin accent rule beside the line; a printed conversation. */
    Rail("rail", "a thin accent rule marks the spoken line; a printed conversation"),

    /** A soft block behind the words; a messenger, a close conversation. */
    Bubble("bubble", "a soft block behind the speech; a messenger, a close conversation"),
    ;

    companion object {
        fun fromOrNull(raw: String?): StageSpeech? {
            val id = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.id == id }
        }

        fun from(raw: String?): StageSpeech = fromOrNull(raw) ?: Auto
    }
}

/**
 * How much air the page keeps at its sides.
 *
 * The app owns the numbers (and scales them with the window's own gutter); the
 * author chooses a named width. A margin never changes the reading face, the
 * type scale or the contrast -- it moves the column, it does not redraw it.
 */
enum class StageMargin(val id: String, val bestFor: String) {
    /** A narrow margin: a pocket book, a poster, a page filling its frame. */
    Tight("tight", "a narrow margin; a pocket book, a poster, a page that fills its frame"),

    /** The app's reading margin. */
    Regular("regular", "the app's reading margin; the default"),

    /** A wide margin: a letter, a title page, a page with air around it. */
    Generous("generous", "a wide margin; a letter, a title page, a page with air around it"),
    ;

    companion object {
        fun fromOrNull(raw: String?): StageMargin? {
            val id = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.id == id }
        }

        fun from(raw: String?): StageMargin = fromOrNull(raw) ?: Regular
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
 * How the title is set: the page's first line, not its body.
 *
 * The type scale is the app's. These are named compositions of the same
 * headline roles; a scene chooses one and the app guarantees it fits the
 * reading column, the window matrix and the user's font scale.
 */
enum class StageTitleStyle(val id: String, val bestFor: String) {
    /** The title at reading size; the page stays quiet. */
    Quiet("quiet", "the title at reading size; the page stays quiet"),

    /** A large opening title; a cover page. */
    Display("display", "a large opening title; a cover page"),

    /** A small stamped title; a dossier or a terminal label. */
    Stamp("stamp", "a small stamped title; a dossier or a terminal label"),
    ;

    companion object {
        fun fromOrNull(raw: String?): StageTitleStyle? {
            val id = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.id == id }
        }

        fun from(raw: String?): StageTitleStyle = fromOrNull(raw) ?: Quiet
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
 * What sits at the page's foot.
 *
 * A running foot is the scene title, app data, in the muted metadata voice; it
 * is deliberately not a page number, because a conversation is not paginated and
 * a number would be a lie. The content is decided by the app; the author only
 * chooses whether the page has one.
 */
enum class StageFooter(val id: String, val bestFor: String) {
    /** No page foot. */
    None("none", "no page foot"),

    /** A running foot with the scene title; a printed page. */
    Running("running", "a running foot with the scene title; a printed page"),
    ;

    companion object {
        fun fromOrNull(raw: String?): StageFooter? {
            val id = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.id == id }
        }

        fun from(raw: String?): StageFooter = fromOrNull(raw) ?: None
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
            stage.texture.isNotBlank() || stage.sheet.isNotBlank() ||
            stage.density.isNotBlank() || stage.paragraph.isNotBlank() ||
            stage.speech.isNotBlank() || stage.margin.isNotBlank() ||
            stage.header.isNotBlank() ||
            stage.title.isNotBlank() || stage.panelPlacement.isNotBlank() ||
            stage.footer.isNotBlank() || stage.kicker.isNotBlank() ||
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
            // A known id is kept even when its layout is behind a closed gate:
            // the stored page survives, and `from` falls back to the ordinary
            // one when drawing it. An unknown id still canonicalises to novel.
            presentation = (StagePresentation.fromOrNull(raw.presentation) ?: StagePresentation.Novel).id,
            ornament = StageOrnament.from(raw.ornament).id,
            accent = StageAccent.from(raw.accent).id,
            typeface = StageTypeface.from(raw.typeface).id,
            ground = StageGround.from(raw.ground).id,
            texture = StageTexture.from(raw.texture).id,
            sheet = StageSheet.from(raw.sheet).id,
            density = StageDensity.from(raw.density).id,
            paragraph = StageParagraph.from(raw.paragraph).id,
            speech = StageSpeech.from(raw.speech).id,
            margin = StageMargin.from(raw.margin).id,
            header = StageHeaderStyle.from(raw.header).id,
            title = StageTitleStyle.from(raw.title).id,
            panelPlacement = StagePanelPlacement.from(raw.panelPlacement).id,
            footer = StageFooter.from(raw.footer).id,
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
        when {
            raw.presentation.isBlank() -> Unit
            describedPresentation == null -> {
                val known = StagePresentation.implemented.joinToString(", ") { it.id }
                issues += RoleplayValidator.Issue(
                    "stage.presentation",
                    "unknown presentation; allowed: $known",
                )
            }
            // A closed layout is not silently drawn as another page: the author
            // is told it is unavailable in this build ([RoleplayFeatures]).
            describedPresentation !in StagePresentation.implemented -> {
                val known = StagePresentation.implemented.joinToString(", ") { it.id }
                issues += RoleplayValidator.Issue(
                    "stage.presentation",
                    "that presentation is not available in this build; allowed: $known",
                )
            }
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
        if (raw.texture.isNotBlank() && StageTexture.fromOrNull(raw.texture) == null) {
            issues += RoleplayValidator.Issue(
                "stage.texture",
                "unknown texture; allowed: " +
                    StageTexture.entries.joinToString(", ") { it.id },
            )
        }
        if (raw.sheet.isNotBlank() && StageSheet.fromOrNull(raw.sheet) == null) {
            issues += RoleplayValidator.Issue(
                "stage.sheet",
                "unknown sheet; allowed: " + StageSheet.entries.joinToString(", ") { it.id },
            )
        }
        if (raw.density.isNotBlank() && StageDensity.fromOrNull(raw.density) == null) {
            issues += RoleplayValidator.Issue(
                "stage.density",
                "unknown density; allowed: ${StageDensity.entries.joinToString(", ") { it.id }}",
            )
        }
        if (raw.paragraph.isNotBlank() && StageParagraph.fromOrNull(raw.paragraph) == null) {
            issues += RoleplayValidator.Issue(
                "stage.paragraph",
                "unknown paragraph style; allowed: " +
                    StageParagraph.entries.joinToString(", ") { it.id },
            )
        }
        if (raw.speech.isNotBlank() && StageSpeech.fromOrNull(raw.speech) == null) {
            issues += RoleplayValidator.Issue(
                "stage.speech",
                "unknown speech style; allowed: " +
                    StageSpeech.entries.joinToString(", ") { it.id },
            )
        }
        if (raw.margin.isNotBlank() && StageMargin.fromOrNull(raw.margin) == null) {
            issues += RoleplayValidator.Issue(
                "stage.margin",
                "unknown margin; allowed: " + StageMargin.entries.joinToString(", ") { it.id },
            )
        }
        if (raw.header.isNotBlank() && StageHeaderStyle.fromOrNull(raw.header) == null) {
            issues += RoleplayValidator.Issue(
                "stage.header",
                "unknown header; allowed: " +
                    StageHeaderStyle.entries.joinToString(", ") { it.id },
            )
        }
        if (raw.title.isNotBlank() && StageTitleStyle.fromOrNull(raw.title) == null) {
            issues += RoleplayValidator.Issue(
                "stage.title",
                "unknown title style; allowed: " +
                    StageTitleStyle.entries.joinToString(", ") { it.id },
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
        if (raw.footer.isNotBlank() && StageFooter.fromOrNull(raw.footer) == null) {
            issues += RoleplayValidator.Issue(
                "stage.footer",
                "unknown footer; allowed: " + StageFooter.entries.joinToString(", ") { it.id },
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
     * which ground, texture, sheet, title and footer, and the measured contrast
     * of the palette's text roles in both schemes.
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
            append("; texture ").append(stage.texture)
            append("; sheet ").append(stage.sheet)
            append("; density ").append(stage.density)
            append("; paragraph ").append(stage.paragraph)
            append("; speech ").append(stage.speech)
            append("; margin ").append(stage.margin)
            append("; header ").append(stage.header)
            append("; title ").append(stage.title)
            append("; placement ").append(stage.panelPlacement)
            append("; footer ").append(stage.footer)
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
