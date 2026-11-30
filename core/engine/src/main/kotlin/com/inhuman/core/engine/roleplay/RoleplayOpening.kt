package com.inhuman.core.engine.roleplay

import kotlinx.serialization.Serializable

/**
 * The scene's opening questionnaire: a few structured questions the user answers
 * before the first turn.
 *
 * ## Why a document rather than prose
 *
 * A model can already ask "who are you and which road do you take?" in the story,
 * but the answer is then free text: the app cannot validate it, cannot put it on
 * the status page, and cannot tell a skipped question from a one-word answer. The
 * opening is authored by the user or the workshop agent (like the stage and the
 * status document), rendered by the app with closed widgets, and its answers are
 * applied to the scene's `userPersona` and/or typed status fields before the
 * story starts. The agent never draws the form; it only names the questions and
 * where their answers go.
 *
 * ## Limits
 *
 * The vocabulary is closed for the same reason as [StateField]: the app must be
 * able to draw every field and validate every answer. Unknown kinds are dropped
 * on read and reported by [RoleplayOpening.validate] for the author.
 */
@Serializable
data class SceneOpening(
    val version: Int = OPENING_VERSION,
    /** One short paragraph shown above the questions. */
    val intro: String = "",
    /** The questions, in presentation order. */
    val fields: List<OpeningField> = emptyList(),
) {
    val isBlank: Boolean
        get() = fields.isEmpty()
}

/** One question and where its answer is stored. */
@Serializable
data class OpeningField(
    /** Stable slug; the answer map is keyed by it. */
    val id: String = "",
    /** Authored label, shown above the input. */
    val label: String = "",
    /** One of [OpeningFieldKind] ids. */
    val kind: String = OpeningFieldKind.Text.id,
    /** `choice`: the options. */
    val options: List<String> = emptyList(),
    /** A required question blocks "Begin"; optional ones may be left blank. */
    val required: Boolean = false,
    /**
     * Where the answer goes: `userPersona`, `scene.<field id>` or
     * `people.<person id>.<field id>`.
     *
     * The path is validated against the scene's status document so a question
     * cannot promise a destination the app does not draw.
     */
    val target: String = TARGET_USER_PERSONA,
    /** Pre-filled answer for text/choice fields (blank for "no default"). */
    val default: String = "",
)

/** The closed set of opening-question kinds. */
enum class OpeningFieldKind(val id: String) {
    Text("text"),
    Choice("choice"),
    Boolean("boolean"),
    ;

    companion object {
        fun fromOrNull(raw: String?): OpeningFieldKind? {
            val id = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.id == id }
        }
    }
}

/** The constants the opening's validation and rendering share. */
object RoleplayOpeningLimits {
    const val MAX_FIELDS = 8
    const val INTRO_MAX = 400
    const val LABEL_MAX = 12
    const val MAX_OPTIONS = 8
    const val OPTION_MAX = 20
    const val ANSWER_MAX = 80
    const val ID_MAX = 40
    const val MAX_DEFAULT = 40
}

/** The target that writes the answers into the scene's free-text user persona. */
const val TARGET_USER_PERSONA = "userPersona"

/**
 * Normalization, validation, description and application of the opening form.
 *
 * Same direction as [RoleplayStage] and [RoleplayState]: stored/read data is
 * lenient (an unknown kind or malformed field is dropped rather than making the
 * scene unreadable), while the author-facing [validate] reports every problem.
 */
object RoleplayOpening {

    /**
     * The canonical form of an opening, or null for "no opening".
     *
     * Structural only: it does not know the status document, so a target that
     * points at a missing state field survives normalization and is reported by
     * [validate] instead. Dropping it here would let a typo silently delete a
     * question from the form.
     */
    fun normalize(raw: SceneOpening?): SceneOpening? {
        val opening = raw ?: return null
        val fields = raw.fields
            .mapNotNull(::normalizeField)
            .distinctBy { it.id }
            .take(RoleplayOpeningLimits.MAX_FIELDS)
        if (fields.isEmpty()) return null
        return SceneOpening(
            version = OPENING_VERSION,
            intro = raw.intro.trim().take(RoleplayOpeningLimits.INTRO_MAX),
            fields = fields,
        )
    }

    /** Structural and target problems; never echoes an answer. */
    fun validate(
        raw: SceneOpening,
        state: SceneState?,
    ): List<RoleplayValidator.Issue> {
        val issues = mutableListOf<RoleplayValidator.Issue>()
        if (raw.intro.length > RoleplayOpeningLimits.INTRO_MAX) {
            issues += RoleplayValidator.Issue("opening.intro", "intro is too long")
        }
        if (raw.fields.size > RoleplayOpeningLimits.MAX_FIELDS) {
            issues += RoleplayValidator.Issue(
                "opening.fields",
                "${raw.fields.size} questions, over the ${RoleplayOpeningLimits.MAX_FIELDS}-question limit",
            )
        }
        if (raw.fields.isEmpty()) {
            issues += RoleplayValidator.Issue("opening.fields", "an opening needs at least one question")
            return issues
        }
        val ids = mutableSetOf<String>()
        raw.fields.forEach { field ->
            val subject = "opening.fields.${field.id.ifBlank { "?" }}"
            if (field.id.isBlank()) {
                issues += RoleplayValidator.Issue("$subject.id", "a question needs an id")
            } else if (!ids.add(field.id)) {
                issues += RoleplayValidator.Issue(subject, "duplicate question id")
            } else if (!ID_PATTERN.matches(field.id.trim().lowercase())) {
                issues += RoleplayValidator.Issue("$subject.id", "id must be lower-case slug text")
            }
            if (field.label.isBlank()) {
                issues += RoleplayValidator.Issue("$subject.label", "a question needs a label")
            }
            if (field.label.length > RoleplayOpeningLimits.LABEL_MAX) {
                issues += RoleplayValidator.Issue("$subject.label", "label is too long")
            }
            if (field.default.length > RoleplayOpeningLimits.MAX_DEFAULT) {
                issues += RoleplayValidator.Issue("$subject.default", "default is too long")
            }
            when (OpeningFieldKind.fromOrNull(field.kind)) {
                OpeningFieldKind.Choice -> {
                    if (field.options.isEmpty()) {
                        issues += RoleplayValidator.Issue("$subject.options", "a choice needs options")
                    }
                    if (field.options.size > RoleplayOpeningLimits.MAX_OPTIONS) {
                        issues += RoleplayValidator.Issue(
                            "$subject.options",
                            "over the ${RoleplayOpeningLimits.MAX_OPTIONS}-option limit",
                        )
                    }
                    if (field.default.isNotBlank() && field.default !in field.options) {
                        issues += RoleplayValidator.Issue(
                            "$subject.default",
                            "the default is not one of the declared options",
                        )
                    }
                }
                OpeningFieldKind.Text, OpeningFieldKind.Boolean -> Unit
                null -> issues += RoleplayValidator.Issue(
                    "$subject.kind",
                    "unknown kind; allowed: " +
                        OpeningFieldKind.entries.joinToString(", ") { it.id },
                )
            }
            if (!targetExists(field.target, state)) {
                issues += RoleplayValidator.Issue(
                    "$subject.target",
                    "target must be userPersona, scene.<field>, or people.<id>.<field> " +
                        "that the status document defines",
                )
            }
        }
        return issues
    }

    /** Short description for rp_validate's summary. */
    fun describe(raw: SceneOpening?): String {
        val opening = normalize(raw) ?: return "opening: none"
        val required = opening.fields.count { it.required }
        return "opening: ${opening.fields.size} question(s), $required required; " +
            "targets " + opening.fields.map { it.target }.distinct().joinToString(", ")
    }

    /**
     * Apply the answers and consume the opening.
     *
     * `userPersona` answers are appended to the existing persona as
     * `label：answer` lines; typed targets go through
     * [RoleplayState.applyUpdates]. Skipping every optional question still
     * consumes the opening: "begin without answering" must not ask again on the
     * next open. The caller validates required answers first.
     */
    fun applyAnswers(
        scene: RoleplayScene,
        answers: Map<String, String>,
    ): RoleplayScene {
        val opening = normalize(scene.opening) ?: return scene
        val personaLines = mutableListOf<String>()
        val updates = mutableMapOf<String, String>()
        opening.fields.forEach { field ->
            val value = (answers[field.id] ?: field.default).trim()
                .take(RoleplayOpeningLimits.ANSWER_MAX)
            if (value.isEmpty()) return@forEach
            when (val target = field.target.trim()) {
                TARGET_USER_PERSONA -> personaLines += "${field.label}：$value"
                else -> updates[target] = value
            }
        }
        val persona = (listOf(scene.userPersona.trim()).filter { it.isNotEmpty() } +
            personaLines.joinToString("；").takeIf { it.isNotEmpty() }.orEmpty())
            .filter { it.isNotEmpty() }
            .joinToString("\n")
        val state = RoleplayState.applyUpdates(scene.state, updates) ?: scene.state
        return scene.copy(userPersona = persona, state = state, opening = null)
    }

    /** True when the answer map satisfies every required question. */
    fun requiredSatisfied(
        opening: SceneOpening,
        answers: Map<String, String>,
    ): Boolean = normalize(opening)?.fields.orEmpty()
        .filter { it.required }
        .all { (answers[it.id] ?: it.default).trim().isNotEmpty() }

    private fun normalizeField(raw: OpeningField): OpeningField? {
        val id = raw.id.trim().lowercase()
        if (id.isEmpty() || id.length > RoleplayOpeningLimits.ID_MAX) return null
        if (!ID_PATTERN.matches(id)) return null
        val kind = OpeningFieldKind.fromOrNull(raw.kind) ?: return null
        val options = raw.options.map { it.trim().take(RoleplayOpeningLimits.OPTION_MAX) }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(RoleplayOpeningLimits.MAX_OPTIONS)
        val default = raw.default.trim().take(RoleplayOpeningLimits.MAX_DEFAULT)
        return OpeningField(
            id = id,
            label = raw.label.trim().take(RoleplayOpeningLimits.LABEL_MAX).ifBlank { id },
            kind = kind.id,
            options = if (kind == OpeningFieldKind.Choice) options else emptyList(),
            required = raw.required,
            target = raw.target.trim().ifEmpty { TARGET_USER_PERSONA },
            default = if (kind == OpeningFieldKind.Choice && default !in options) "" else default,
        )
    }

    private fun targetExists(target: String, state: SceneState?): Boolean {
        val path = target.trim().ifEmpty { TARGET_USER_PERSONA }
        if (path == TARGET_USER_PERSONA) return true
        val parts = path.split('.')
        val normalized = state?.let(RoleplayState::normalize) ?: return false
        return when {
            parts.size == 2 && parts[0] == "scene" ->
                normalized.scene.any { it.id == parts[1] }
            parts.size == 3 && parts[0] == "people" ->
                normalized.people.firstOrNull { it.id == parts[1] }
                    ?.fields?.any { it.id == parts[2] } == true
            else -> false
        }
    }

    /** Lower-case slug, same shape as ids elsewhere in the role-play vocabulary. */
    private val ID_PATTERN = Regex("^[a-z0-9][a-z0-9_-]*$")
}

/** The stored shape version; published by `rp_format`. */
const val OPENING_VERSION = 1
