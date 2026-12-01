package com.inhuman.core.engine.roleplay

import kotlinx.serialization.Serializable

/**
 * The page's front matter: what sits between the scene header and the story.
 *
 * ## Why it is scene data, not stage vocabulary
 *
 * The stage names appearance (a palette, a layout, a density); the front matter
 * is text the author wrote -- a place, a time, an epigraph and its attribution.
 * Mixing prose into the stage would make an enum-keyed object carry free text
 * and would let a "page" grow without the validator that guards story text.
 *
 * ## Display only
 *
 * Like the stage and the status document, [RoleplayPrompt.renderScene] never
 * renders it: the model does not receive the page furniture, so adding an
 * epigraph cannot change a request or a cache prefix. It adds no capability.
 *
 * ## Why no cast list
 *
 * The status document already owns people (`scene.state.people`, with presence
 * and private fields) and the HUD renders who is in the scene. A second, static
 * cast list would be a second source of truth that could disagree with the
 * status page -- so it is deliberately not here (`docs/proposals/rp-visual-range.md` §6).
 */
@Serializable
data class SceneFront(
    /** Where the scene opens, e.g. "旧宅门廊". */
    val place: String = "",
    /** When, e.g. "黄昏" or "02:14". */
    val time: String = "",
    /** A short quotation or dedication shown above the story. */
    val epigraph: String = "",
    /** Who the epigraph is from; ignored without one. */
    val attribution: String = "",
) {
    /** True when nothing is set, i.e. there is no front matter. */
    val isBlank: Boolean
        get() = place.isBlank() && time.isBlank() && epigraph.isBlank() && attribution.isBlank()
}

/** Ceilings for the front matter; a page opening is not a chapter. */
object RoleplayFrontLimits {
    const val PLACE_MAX = 60
    const val TIME_MAX = 60
    const val EPIGRAPH_MAX = 160
    const val ATTRIBUTION_MAX = 60
}

/**
 * Front matter normalization, validation and description.
 *
 * Pure Kotlin, like [RoleplayStage]: the editor and `rp_create_scene` write
 * through [validate], a stored value is read through [normalize] (blank means
 * "no front matter"), and [describe] is the author's text feedback.
 */
object RoleplayFront {

    /** The canonical form, or null when there is nothing to draw. */
    fun normalize(raw: SceneFront?): SceneFront? {
        if (raw == null) return null
        val front = SceneFront(
            place = raw.place.trim(),
            time = raw.time.trim(),
            epigraph = raw.epigraph.trim(),
            attribution = raw.attribution.trim(),
        )
        return front.takeUnless { it.isBlank }
    }

    /**
     * Structural problems in authored front matter.
     *
     * Fields and limits only: the validator never echoes the prose, for the same
     * reason `rp_validate` does not -- it must not become a read path.
     */
    fun validate(raw: SceneFront): List<RoleplayValidator.Issue> {
        if (raw.isBlank) {
            return listOf(
                RoleplayValidator.Issue(
                    "front",
                    "front matter is empty; no page furniture is drawn",
                    warning = true,
                ),
            )
        }
        val issues = mutableListOf<RoleplayValidator.Issue>()
        check(issues, "front.place", raw.place, RoleplayFrontLimits.PLACE_MAX)
        check(issues, "front.time", raw.time, RoleplayFrontLimits.TIME_MAX)
        check(issues, "front.epigraph", raw.epigraph, RoleplayFrontLimits.EPIGRAPH_MAX)
        check(issues, "front.attribution", raw.attribution, RoleplayFrontLimits.ATTRIBUTION_MAX)
        if (raw.epigraph.isBlank() && raw.attribution.isNotBlank()) {
            issues += RoleplayValidator.Issue(
                "front.attribution",
                "attribution has no epigraph; it is not drawn",
                warning = true,
            )
        }
        return issues
    }

    /**
     * One line for the author, in the same style as [RoleplayStage.describe].
     *
     * Set/not-set and lengths, never the text: the summary appears in
     * `rp_validate` output, which is not a way to read back the file.
     */
    fun describe(raw: SceneFront?): String {
        val front = normalize(raw) ?: return "front: none"
        fun part(name: String, value: String, max: Int): String =
            if (value.isBlank()) "$name none" else "$name ${value.length}/$max"
        return "front: " + listOf(
            part("place", front.place, RoleplayFrontLimits.PLACE_MAX),
            part("time", front.time, RoleplayFrontLimits.TIME_MAX),
            part("epigraph", front.epigraph, RoleplayFrontLimits.EPIGRAPH_MAX),
            part("attribution", front.attribution, RoleplayFrontLimits.ATTRIBUTION_MAX),
        ).joinToString(", ")
    }

    private fun check(
        issues: MutableList<RoleplayValidator.Issue>,
        field: String,
        value: String,
        max: Int,
    ) {
        val length = value.trim().length
        if (length <= max) return
        issues += RoleplayValidator.Issue(
            field,
            "$length characters, over the $max-character limit",
        )
    }
}
