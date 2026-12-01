package com.inhuman.core.engine.roleplay

import kotlinx.serialization.Serializable

/** The stored state shape; [RoleplayState.VERSION] publishes the same number. */
private const val STATE_VERSION = 1

/**
 * The role-play status document: typed fields for the scene and for the people
 * in it, plus the pins the HUD shows.
 *
 * ## What this is
 *
 * It is **display/context data**, not story text: [RoleplayPrompt.renderScene]
 * never renders it, so changing it cannot change the system prompt or a cache
 * prefix. The names and fields are authored by the user or the workshop agent;
 * the values are maintained by the scene (a reply tool, a post-turn pass, or the
 * user's own edits) and read back into the transcript only as a compact
 * wire-only note.
 *
 * ## Why the field kinds are closed
 *
 * An agent cannot judge a layout or a colour, but it can name what it wants to
 * track and pick a kind. The app owns how each kind is drawn (text row, number
 * bar, enum tag, checkbox, list chips), so the same document is readable on a
 * phone and on a tablet and every field has a bounded visual size. Unknown
 * kinds are dropped on read and reported by [RoleplayState.validate] on write.
 *
 * ## One document, two levels
 *
 * The conversation page shows only the pins (a glance); a status page shows the
 * whole document (scene fields, people and their fields). Multi-person is not a
 * group chat: one narrator voices the story, and these are story entities.
 *
 * See `docs/proposals/rp-state-page.md`.
 */
@Serializable
data class SceneState(
    /** Bumped only if the stored shape's meaning changes. */
    val version: Int = STATE_VERSION,
    /** Scene-level fields, e.g. time, place, weather. */
    val scene: List<StateField> = emptyList(),
    /** People currently tracked in this scene (present or recently present). */
    val people: List<StatePerson> = emptyList(),
    /** HUD pins as paths: `scene.<field id>` or `people.<person id>.<field id>`. */
    val pins: List<String> = emptyList(),
) {
    /** True when the document has no field and no person; not worth storing. */
    val isBlank: Boolean
        get() = scene.isEmpty() && people.isEmpty()
}

/** One tracked person in a scene. */
@Serializable
data class StatePerson(
    /** Stable slug; the reply protocol and the user use it to name this person. */
    val id: String = "",
    /** Display name. */
    val name: String = "",
    /** Other names the story may use for this person; merged to the same id. */
    val aliases: List<String> = emptyList(),
    /** Whether the person is in the current scene. */
    val present: Boolean = true,
    /** Typed fields for this person. */
    val fields: List<StateField> = emptyList(),
)

/**
 * One typed field and its current value.
 *
 * Exactly one value slot belongs to a [kind]; the others stay at their defaults
 * and are dropped by [RoleplayState.normalize]. Keeping separate slots (rather
 * than a stringly-typed `value`) is what lets the app validate a number range
 * without a second parse.
 *
 * An enum's [options] are **suggestions, not a closed set**: the state pass may
 * write a value the author did not predict (that is what a story does), so
 * [option] accepts any short text and the app paints a custom value as an
 * outlined tag. The suggestions still give the field its quick picks and its
 * initial value.
 */
@Serializable
data class StateField(
    /** Stable slug used by the reply protocol, e.g. `bond`. */
    val id: String = "",
    /** Human label, authored; the app never translates it. */
    val label: String = "",
    /** One of [StateValueKind] ids. */
    val kind: String = StateValueKind.Text.id,
    /** `text`: the value. */
    val text: String = "",
    /** `number`: the value. */
    val number: Double? = null,
    /** `enum`: the current value, one of [options] or a story-coined one. */
    val option: String = "",
    /** `boolean`: the value. */
    val flag: Boolean = false,
    /** `list`: the short items. */
    val items: List<String> = emptyList(),
    /** `enum`: suggested values, in display order. */
    val options: List<String> = emptyList(),
    /** `number`: optional bounds. */
    val min: Double? = null,
    val max: Double? = null,
    /** Show this field on the HUD. */
    val pin: Boolean = false,
    /** Hidden on the HUD and collapsed on the status page (inner thoughts). */
    val hidden: Boolean = false,
)

/**
 * One pinned field as the HUD needs it: the label to print and the field whose
 * kind decides how to paint the value.
 *
 * The app never re-derives "is this a bar or a tag" from a formatted string; the
 * field carries the kind and the authored bounds, so both the HUD and the status
 * page read the same source.
 */
data class StateHudEntry(
    /** `Label` for a scene field, `Person · Label` for one of a person's. */
    val label: String = "",
    /** The pinned field itself, value included. */
    val field: StateField = StateField(),
)

/** What the conversation-page HUD shows: the pins and who is in the scene. */
data class StateHud(
    val pins: List<StateHudEntry> = emptyList(),
    /** Present people, in authored order; the HUD shows the first few. */
    val presentPeople: List<StatePerson> = emptyList(),
) {
    val isEmpty: Boolean get() = pins.isEmpty() && presentPeople.isEmpty()
}

/** The closed set of field kinds the app can draw. */
enum class StateValueKind(val id: String) {
    Text("text"),
    Number("number"),
    Enum("enum"),
    Boolean("boolean"),
    List("list"),
    ;

    companion object {
        fun fromOrNull(raw: String?): StateValueKind? {
            val id = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.id == id }
        }
    }
}

/**
 * The numbers the document's validation and rendering share.
 *
 * These are ceilings on a *page* and on a *request*, not a statement that a
 * scene needs this much: a document at the limit is large but still drawable
 * and still one glance per HUD. The sizes were raised from an earlier, too-tight
 * draft (12/8/12/4) because a scene with a cast can legitimately track more.
 */
object RoleplayStateLimits {
    /** Scene-level fields in one document. */
    const val MAX_SCENE_FIELDS = 24

    /** People in one document (archived people do not live here). */
    const val MAX_PEOPLE = 16

    /** Fields per person. */
    const val MAX_FIELDS_PER_PERSON = 24

    /** HUD pins; the HUD scrolls, so six fit without becoming a dashboard. */
    const val MAX_PINS = 6

    /** A label is a word, not a sentence. */
    const val LABEL_MAX = 12

    /** One text value. */
    const val TEXT_MAX = 80

    /** A person's display name. */
    const val NAME_MAX = 40

    /** Aliases per person. */
    const val MAX_ALIASES = 8

    /** A slug / id. */
    const val ID_MAX = 40

    /** Items in a list field. */
    const val MAX_ITEMS = 16

    /** One list item. */
    const val ITEM_MAX = 40

    /** Suggested values on an enum field, and the longest one. */
    const val MAX_OPTIONS = 24

    /**
     * One enum option or custom value. Options are suggestions, not a closed
     * set (the state pass may name a mood the author did not predict), so the
     * same ceiling applies to both: a tag, not a sentence.
     */
    const val OPTION_MAX = 40
}

/**
 * The state vocabulary: normalization, validation, description and the compact
 * hot-state note.
 *
 * Same direction as [RoleplayStage]: a stored document is read leniently (an
 * unknown kind from a newer release is dropped instead of making the scene fail)
 * while [validate] reports it to the author.
 */
object RoleplayState {

    const val VERSION = STATE_VERSION

    /**
     * The canonical form of a stored or authored state, or null for "no state".
     *
     * Unknown kinds are dropped, ids/labels are trimmed, values are clamped to
     * the kind's bounds, duplicate people/fields are removed and pins are kept
     * only when they point at something that survived.
     */
    fun normalize(raw: SceneState?): SceneState? {
        val state = raw ?: return null
        val scene = raw.scene.mapNotNull(::normalizeField).take(RoleplayStateLimits.MAX_SCENE_FIELDS)
        val people = raw.people
            .mapNotNull(::normalizePerson)
            .distinctBy { it.id }
            .take(RoleplayStateLimits.MAX_PEOPLE)
        if (scene.isEmpty() && people.isEmpty()) return null
        val paths = buildSet {
            scene.forEach { add("scene.${it.id}") }
            people.forEach { person -> person.fields.forEach { add("people.${person.id}.${it.id}") } }
        }
        val pins = state.pins
            .map { it.trim() }
            .filter { it in paths }
            .distinct()
            .take(RoleplayStateLimits.MAX_PINS)
        return SceneState(
            version = VERSION,
            scene = scene,
            people = people,
            pins = pins,
        )
    }

    /** Structural problems in an authored document; never echoes a value. */
    fun validate(raw: SceneState): List<RoleplayValidator.Issue> {
        val issues = mutableListOf<RoleplayValidator.Issue>()
        if (raw.isBlank) {
            issues += RoleplayValidator.Issue(
                "state",
                "state is empty; no status page is configured",
                warning = true,
            )
            return issues
        }
        if (raw.scene.size > RoleplayStateLimits.MAX_SCENE_FIELDS) {
            issues += RoleplayValidator.Issue(
                "state.scene",
                "${raw.scene.size} fields, over the ${RoleplayStateLimits.MAX_SCENE_FIELDS}-field limit",
            )
        }
        validateFields("state.scene", raw.scene, issues)
        if (raw.people.size > RoleplayStateLimits.MAX_PEOPLE) {
            issues += RoleplayValidator.Issue(
                "state.people",
                "${raw.people.size} people, over the ${RoleplayStateLimits.MAX_PEOPLE}-person limit",
            )
        }
        val personIds = mutableSetOf<String>()
        raw.people.forEach { person ->
            val subject = "state.people.${person.id.ifBlank { "?" }}"
            if (person.id.isBlank()) {
                issues += RoleplayValidator.Issue("$subject.id", "a person needs an id")
            } else if (!personIds.add(person.id)) {
                issues += RoleplayValidator.Issue("$subject", "duplicate person id")
            }
            if (person.id.length > RoleplayStateLimits.ID_MAX) {
                issues += RoleplayValidator.Issue("$subject.id", "id is too long")
            }
            if (person.name.isBlank()) {
                issues += RoleplayValidator.Issue("$subject.name", "a person needs a name")
            }
            if (person.name.length > RoleplayStateLimits.NAME_MAX) {
                issues += RoleplayValidator.Issue("$subject.name", "name is too long")
            }
            if (person.aliases.size > RoleplayStateLimits.MAX_ALIASES) {
                issues += RoleplayValidator.Issue(
                    "$subject.aliases",
                    "over the ${RoleplayStateLimits.MAX_ALIASES}-alias limit",
                )
            }
            if (person.fields.size > RoleplayStateLimits.MAX_FIELDS_PER_PERSON) {
                issues += RoleplayValidator.Issue(
                    "$subject.fields",
                    "${person.fields.size} fields, over the " +
                        "${RoleplayStateLimits.MAX_FIELDS_PER_PERSON}-field limit",
                )
            }
            validateFields("$subject.fields", person.fields, issues)
        }
        val paths = buildSet {
            raw.scene.forEach { add("scene.${it.id}") }
            raw.people.forEach { person ->
                person.fields.forEach { add("people.${person.id}.${it.id}") }
            }
        }
        if (raw.pins.size > RoleplayStateLimits.MAX_PINS) {
            issues += RoleplayValidator.Issue(
                "state.pins",
                "${raw.pins.size} pins, over the ${RoleplayStateLimits.MAX_PINS}-pin limit",
            )
        }
        raw.pins.forEach { pin ->
            if (pin !in paths) {
                issues += RoleplayValidator.Issue("state.pins", "a pin points at no field")
            }
        }
        raw.pins.groupBy { it }.filterValues { it.size > 1 }.keys.firstOrNull()?.let {
            issues += RoleplayValidator.Issue("state.pins", "duplicate pin; the repeat is ignored", warning = true)
        }
        return issues
    }

    /** The text an author gets back instead of a yes/no. */
    fun describe(raw: SceneState?): String {
        val state = normalize(raw) ?: return "state: none"
        val present = state.people.count { it.present }
        return buildString {
            append("state: ").append(state.scene.size).append(" scene field(s), ")
            append(state.people.size).append(" people (").append(present).append(" present), ")
            append(state.pins.size).append(" pin(s)")
            if (state.scene.isNotEmpty()) {
                append("; scene ").append(state.scene.joinToString(", ") { it.id })
            }
            if (state.people.isNotEmpty()) {
                append("; people ").append(state.people.joinToString(", ") { "${it.id}=${it.name}" })
            }
            if (state.pins.isNotEmpty()) append("; pins ").append(state.pins.joinToString(", "))
        }
    }

    /**
     * The compact hot-state note injected into the narrator request.
     *
     * Wire-only: it is not stored and not the system prompt, so a state change
     * cannot move the cache prefix. Format is plain labelled lines; values are
     * already normalized by [normalize]. Pinned fields first, then present
     * people; [hidden] fields are omitted (the narrator does not need them, and
     * they may be the user's private notes).
     */
    fun hotNote(raw: SceneState?): String? {
        val state = normalize(raw) ?: return null
        if (state.scene.isEmpty() && state.people.isEmpty()) return null
        val lines = mutableListOf<String>()
        lines += "Current scene state (app data, not the user's words):"
        state.scene.forEach { field ->
            lines += "  ${field.id} = ${renderValue(field)}"
        }
        state.people.filter { it.present }.forEach { person ->
            val visible = person.fields.filter { !it.hidden }
            if (visible.isEmpty()) return@forEach
            lines += "  ${person.name} (${person.id}): " +
                visible.joinToString("; ") { "${it.id}=${renderValue(it)}" }
        }
        if (lines.size == 1) return null
        return lines.joinToString("\n")
    }

    /**
     * Dossiers for the people a GM recall pass chose.
     *
     * Off-screen people are exactly the ones the hot note omits, so their fields
     * are what the narrator needs to bring them back; hidden fields stay out.
     */
    fun recallNote(raw: SceneState?, ids: Collection<String>): String? {
        val state = normalize(raw) ?: return null
        val wanted = ids.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
        if (wanted.isEmpty()) return null
        val lines = state.people
            .filter { it.id in wanted }
            .mapNotNull { person ->
                val visible = person.fields.filter { !it.hidden }
                if (visible.isEmpty()) return@mapNotNull null
                val presence = if (person.present) "present" else "off-screen"
                "  ${person.name} (${person.id}) [$presence]: " +
                    visible.joinToString("; ") { "${it.id}=${renderValue(it)}" }
            }
        if (lines.isEmpty()) return null
        return "Recalled people (app data, not the user's words):\n" + lines.joinToString("\n")
    }

    /** The kind a stored field declares, or null for an unknown one. */
    fun kindOf(field: StateField): StateValueKind? = StateValueKind.fromOrNull(field.kind)

    /** The display text of one field's value, by kind. */
    fun valueText(field: StateField): String = renderValue(field)

    /**
     * The HUD's content: the pinned fields in pin order and who is in the scene.
     *
     * The conversation page shows this at a glance; the detailed status page
     * reuses the same document but renders every field. Empty when the document
     * has no pins and nobody present (the page still opens from the chat menu).
     * The structure keeps the [StateField] itself so the app can draw a number
     * bar or an enum tag instead of a bare string.
     */
    fun hud(raw: SceneState?): StateHud {
        val state = normalize(raw) ?: return StateHud()
        if (state.pins.isEmpty() && state.people.isEmpty()) return StateHud()
        val pins = state.pins.mapNotNull { path ->
            val parts = path.split('.')
            when {
                parts.size == 2 && parts[0] == "scene" -> {
                    val field = state.scene.firstOrNull { it.id == parts[1] }
                    field?.let { StateHudEntry(it.label, it) }
                }
                parts.size == 3 && parts[0] == "people" -> {
                    val person = state.people.firstOrNull { it.id == parts[1] }
                    val field = person?.fields?.firstOrNull { it.id == parts[2] }
                    if (field == null) null else {
                        StateHudEntry("${person.name} · ${field.label}", field)
                    }
                }
                else -> null
            }
        }
        return StateHud(
            pins = pins,
            presentPeople = state.people.filter { it.present },
        )
    }

    /**
     * The HUD's pins as label/value pairs, for callers that only need text.
     *
     * Kept for the proposal preview and tests; the app's HUD itself uses [hud]
     * so it can paint by kind.
     */
    fun pinnedEntries(raw: SceneState?): List<Pair<String, String>> =
        hud(raw).pins.map { it.label to renderValue(it.field) }

    /**
     * Apply a batch of path/value updates, or null when nothing changed.
     *
     * Paths are `scene.<field>`, `people.<id>.<field>` or `people.<id>.present`.
     * Values arrive as strings (the state pass and the user both speak text) and
     * are interpreted by the target field's kind: numbers parse and clamp,
     * enums accept any short value (their options are suggestions), booleans
     * accept true/false/yes/no, lists split on commas. Unknown paths and
     * malformed values are dropped -- a bad update must never make the scene
     * fail.
     */
    fun applyUpdates(raw: SceneState?, updates: Map<String, String>): SceneState? {
        val state = normalize(raw) ?: return null
        if (updates.isEmpty()) return null
        var scene = state.scene
        var people = state.people
        var changed = false
        updates.forEach { (rawPath, value) ->
            val path = rawPath.trim()
            val parts = path.split('.')
            when {
                parts.size == 2 && parts[0] == "scene" -> {
                    val index = scene.indexOfFirst { it.id == parts[1] }
                    if (index >= 0) {
                        val updated = updatedField(scene[index], value)
                        if (updated != null) {
                            scene = scene.toMutableList().also { it[index] = updated }
                            changed = true
                        }
                    }
                }
                parts.size == 3 && parts[0] == "people" -> {
                    val personIndex = people.indexOfFirst { it.id == parts[1] }
                    if (personIndex >= 0) {
                        val person = people[personIndex]
                        if (parts[2] == "present") {
                            applyBoolean(value)?.let { present ->
                                if (present != person.present) {
                                    people = people.toMutableList().also {
                                        it[personIndex] = person.copy(present = present)
                                    }
                                    changed = true
                                }
                            }
                        } else {
                            val fieldIndex = person.fields.indexOfFirst { it.id == parts[2] }
                            if (fieldIndex >= 0) {
                                val updated = updatedField(person.fields[fieldIndex], value)
                                if (updated != null) {
                                    val fields = person.fields.toMutableList().also {
                                        it[fieldIndex] = updated
                                    }
                                    people = people.toMutableList().also {
                                        it[personIndex] = person.copy(fields = fields)
                                    }
                                    changed = true
                                }
                            }
                        }
                    }
                }
            }
        }
        if (!changed) return null
        return normalize(state.copy(scene = scene, people = people))
    }

    private fun updatedField(field: StateField, rawValue: String): StateField? {
        val value = rawValue.trim()
        return when (StateValueKind.fromOrNull(field.kind)) {
            StateValueKind.Text -> {
                val text = value.take(RoleplayStateLimits.TEXT_MAX)
                if (text == field.text) null else field.copy(text = text)
            }
            StateValueKind.Number -> {
                val number = value.toDoubleOrNull()
                    ?.let { clampNumber(it, field.min, field.max) }
                    ?: return null
                if (number == field.number) null else field.copy(number = number)
            }
            StateValueKind.Enum -> {
                if (value.isBlank()) return null
                val option = value.take(RoleplayStateLimits.OPTION_MAX)
                if (option == field.option) null else field.copy(option = option)
            }
            StateValueKind.Boolean -> {
                val flag = applyBoolean(value) ?: return null
                if (flag == field.flag) null else field.copy(flag = flag)
            }
            StateValueKind.List -> {
                val items = value.split(',')
                    .map { it.trim().take(RoleplayStateLimits.ITEM_MAX) }
                    .filter { it.isNotEmpty() }
                    .take(RoleplayStateLimits.MAX_ITEMS)
                if (items == field.items) null else field.copy(items = items)
            }
            null -> null
        }
    }

    private fun applyBoolean(raw: String): Boolean? = when (raw.trim().lowercase()) {
        "true", "yes", "1", "present" -> true
        "false", "no", "0", "absent" -> false
        else -> null
    }

    private fun normalizeField(raw: StateField): StateField? {
        val id = raw.id.trim().lowercase()
        val kind = StateValueKind.fromOrNull(raw.kind) ?: return null
        if (id.isEmpty() || id.length > RoleplayStateLimits.ID_MAX) return null
        if (!ID_PATTERN.matches(id)) return null
        val options = raw.options.map { it.trim().take(RoleplayStateLimits.OPTION_MAX) }
            .filter { it.isNotEmpty() }
            .distinct().take(RoleplayStateLimits.MAX_OPTIONS)
        val items = raw.items.map { it.trim().take(RoleplayStateLimits.ITEM_MAX) }
            .filter { it.isNotEmpty() }
            .take(RoleplayStateLimits.MAX_ITEMS)
        val min = raw.min
        val max = raw.max
        return when (kind) {
            StateValueKind.Text -> StateField(
                id = id,
                label = labelOf(raw, id),
                kind = kind.id,
                text = raw.text.trim().take(RoleplayStateLimits.TEXT_MAX),
                pin = raw.pin,
                hidden = raw.hidden,
            )
            StateValueKind.Number -> {
                val number = raw.number?.let { value ->
                    clampNumber(value, min, max)
                }
                StateField(
                    id = id,
                    label = labelOf(raw, id),
                    kind = kind.id,
                    number = number,
                    min = min,
                    max = max,
                    pin = raw.pin,
                    hidden = raw.hidden,
                )
            }
            StateValueKind.Enum -> StateField(
                id = id,
                label = labelOf(raw, id),
                kind = kind.id,
                // Suggestions are a menu, not a gate: a story-coined value is
                // kept instead of being emptied, which is what the earlier
                // "must be one of the options" rule did.
                option = raw.option.trim().take(RoleplayStateLimits.OPTION_MAX),
                options = options,
                pin = raw.pin,
                hidden = raw.hidden,
            )
            StateValueKind.Boolean -> StateField(
                id = id,
                label = labelOf(raw, id),
                kind = kind.id,
                flag = raw.flag,
                pin = raw.pin,
                hidden = raw.hidden,
            )
            StateValueKind.List -> StateField(
                id = id,
                label = labelOf(raw, id),
                kind = kind.id,
                items = items,
                pin = raw.pin,
                hidden = raw.hidden,
            )
        }
    }

    private fun normalizePerson(raw: StatePerson): StatePerson? {
        val id = raw.id.trim().lowercase()
        if (id.isEmpty() || id.length > RoleplayStateLimits.ID_MAX) return null
        if (!ID_PATTERN.matches(id)) return null
        val fields = raw.fields.mapNotNull(::normalizeField)
            .distinctBy { it.id }
            .take(RoleplayStateLimits.MAX_FIELDS_PER_PERSON)
        return StatePerson(
            id = id,
            name = raw.name.trim().take(RoleplayStateLimits.NAME_MAX).ifBlank { id },
            aliases = raw.aliases.map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .take(RoleplayStateLimits.MAX_ALIASES),
            present = raw.present,
            fields = fields,
        )
    }

    private fun validateFields(
        subject: String,
        fields: List<StateField>,
        issues: MutableList<RoleplayValidator.Issue>,
    ) {
        val ids = mutableSetOf<String>()
        fields.forEach { field ->
            if (field.id.isBlank()) {
                issues += RoleplayValidator.Issue("$subject.id", "a field needs an id")
            } else if (!ids.add(field.id)) {
                issues += RoleplayValidator.Issue("$subject", "duplicate field id")
            } else if (!ID_PATTERN.matches(field.id.trim().lowercase())) {
                issues += RoleplayValidator.Issue("$subject.id", "id must be lower-case slug text")
            }
            if (field.label.isBlank()) {
                issues += RoleplayValidator.Issue("$subject.label", "a field needs a label")
            }
            if (field.label.length > RoleplayStateLimits.LABEL_MAX) {
                issues += RoleplayValidator.Issue("$subject.label", "label is too long")
            }
            val kind = StateValueKind.fromOrNull(field.kind)
            if (kind == null) {
                issues += RoleplayValidator.Issue(
                    "$subject.kind",
                    "unknown kind; allowed: " +
                        StateValueKind.entries.joinToString(", ") { it.id },
                )
                return@forEach
            }
            if (kind == StateValueKind.Enum) {
                if (field.options.isEmpty()) {
                    issues += RoleplayValidator.Issue(
                        "$subject.options",
                        "an enum field has no suggested values; it behaves like a plain tag field",
                        warning = true,
                    )
                }
                if (field.options.size > RoleplayStateLimits.MAX_OPTIONS) {
                    issues += RoleplayValidator.Issue(
                        "$subject.options",
                        "over the ${RoleplayStateLimits.MAX_OPTIONS}-option limit",
                    )
                }
                if (field.options.any { it.length > RoleplayStateLimits.OPTION_MAX }) {
                    issues += RoleplayValidator.Issue(
                        "$subject.options",
                        "a suggested value is over the " +
                            "${RoleplayStateLimits.OPTION_MAX}-character limit",
                    )
                }
                // A value outside the suggestions is normal now: the state pass
                // coins values the author did not predict. Only its length is a
                // structural problem.
                if (field.option.length > RoleplayStateLimits.OPTION_MAX) {
                    issues += RoleplayValidator.Issue(
                        "$subject.option",
                        "the value is over the ${RoleplayStateLimits.OPTION_MAX}-character limit",
                    )
                }
            }
            if (kind == StateValueKind.Number) {
                val min = field.min
                val max = field.max
                if (min != null && max != null && min > max) {
                    issues += RoleplayValidator.Issue("$subject.range", "min is greater than max")
                }
                if (field.number != null && min != null && max != null &&
                    (field.number < min || field.number > max)
                ) {
                    issues += RoleplayValidator.Issue("$subject.number", "value is out of range")
                }
            }
            if (kind == StateValueKind.List && field.items.size > RoleplayStateLimits.MAX_ITEMS) {
                issues += RoleplayValidator.Issue(
                    "$subject.items",
                    "over the ${RoleplayStateLimits.MAX_ITEMS}-item limit",
                )
            }
            if (kind == StateValueKind.Text && field.text.length > RoleplayStateLimits.TEXT_MAX) {
                issues += RoleplayValidator.Issue("$subject.text", "text is too long")
            }
        }
    }

    private fun labelOf(raw: StateField, id: String): String =
        raw.label.trim().take(RoleplayStateLimits.LABEL_MAX).ifBlank { id }

    private fun clampNumber(value: Double, min: Double?, max: Double?): Double {
        var out = value
        if (min != null && out < min) out = min
        if (max != null && out > max) out = max
        return out
    }

    private fun renderValue(field: StateField): String = when (StateValueKind.fromOrNull(field.kind)) {
        StateValueKind.Text -> field.text
        StateValueKind.Number -> field.number?.let { formatNumber(it) } ?: ""
        StateValueKind.Enum -> field.option
        StateValueKind.Boolean -> if (field.flag) "yes" else "no"
        StateValueKind.List -> field.items.joinToString(", ")
        null -> ""
    }

    private fun formatNumber(value: Double): String =
        if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()

    /** Lower-case slug: letters, digits, `_` and `-`; used for ids. */
    private val ID_PATTERN = Regex("^[a-z0-9][a-z0-9_-]*$")
}
