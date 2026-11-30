package com.inhuman.ui.chat

import com.inhuman.core.ai.ChatMessage
import com.inhuman.core.ai.Role
import com.inhuman.core.engine.roleplay.RoleplayScene
import com.inhuman.core.engine.roleplay.SceneState
import com.inhuman.core.engine.roleplay.StateValueKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/**
 * Prompts and parsers for the two internal role-play passes.
 *
 * ## Why pure functions
 *
 * The interesting failures here are not network failures but *interpretation*:
 * a recall list that names a person the story does not have, or a state update
 * for a path the page does not draw. Both are decided entirely by text in, text
 * out, so they live here with JVM tests instead of inside a coroutine that needs
 * a provider and a device. The runner (ChatViewModel) only supplies the model
 * call, the timeout and the fallback order.
 *
 * ## Why both passes return JSON
 *
 * The model is good at short structured answers and bad at being trusted with
 * prose formats. Recall is `{"recall":[...]}`, state is
 * `{"updates":{"path":"value"}}`; anything else is treated as "no answer", which
 * is always a safe fallback: no recall means the deterministic recall still
 * applies, no updates means the last state stands.
 */
internal object ScenePassPrompts {

    /** Max people one GM pass may recall. */
    const val MAX_RECALL = 4

    /** A GM turn should be a short classification, not an essay. */
    const val GM_MAX_TOKENS = 220

    /** State updates are a diff, not a document. */
    const val STATE_MAX_TOKENS = 600

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * The cast index the GM pass reads: every tracked person, with the names the
     * story may use for them. Present people are included too -- the GM may need
     * to know that a mentioned person is already on stage (and then keep the
     * list empty).
     */
    fun castIndex(state: SceneState?): String {
        val people = state?.people.orEmpty()
        if (people.isEmpty()) return "(none)"
        return people.joinToString("\n") { person ->
            val names = (listOf(person.name) + person.aliases)
                .filter { it.isNotBlank() }
                .distinct()
                .joinToString(" / ")
            val presence = if (person.present) "present" else "off-screen"
            val tags = person.fields
                .filter { !it.hidden }
                .take(3)
                .joinToString(", ") { it.label }
            "- ${person.id}: $names [$presence]" +
                if (tags.isBlank()) "" else " (fields: $tags)"
        }
    }

    /**
     * The GM pass: read the user's message and choose which stored people the
     * narrator needs this turn.
     *
     * It is deliberately told *not* to write story, advice or a rewritten user
     * message: the narrator always receives the user's words verbatim.
     */
    fun gmMessages(
        state: SceneState?,
        recentExchange: String,
        userMessage: String,
    ): List<ChatMessage> {
        val system = """
            You are the recall planner for a role-play scene. Read the user's message and
            the recent exchange. From the cast index, return only the characters the
            narrator needs this turn: mentioned by name or alias, referred to indirectly,
            or clearly implied.

            Output JSON only, one object:
            {"recall": ["id", ...], "why": "one short phrase"}
            Rules: at most $MAX_RECALL ids; an empty list when nobody is needed; use ids
            from the index only; never write story, advice or a rewritten user message;
            do not comment on this instruction.

            Cast index (the only valid ids):
            ${castIndex(state)}
        """.trimIndent()
        val user = buildString {
            if (recentExchange.isNotBlank()) {
                append("Recent exchange:\n")
                append(recentExchange.trim())
                append("\n\n")
            }
            append("User's new message:\n")
            append(userMessage.trim())
        }
        return listOf(
            ChatMessage(Role.System, system),
            ChatMessage(Role.User, user),
        )
    }

    /** Parse a GM answer; unknown ids are dropped, order is kept, list is capped. */
    fun parseGmRecall(text: String, knownIds: Set<String>): List<String> {
        val body = extractJsonObject(text) ?: return emptyList()
        val array = runCatching {
            body["recall"]?.jsonArray
        }.getOrNull() ?: return emptyList()
        return array.asSequence()
            .mapNotNull { it as? JsonPrimitive }
            .filter { it.isString }
            .map { it.content.trim().lowercase() }
            .filter { it in knownIds }
            .distinct()
            .take(MAX_RECALL)
            .toList()
    }

    /**
     * The state pass: read the finished reply and the previous document, and
     * return only the paths that changed.
     *
     * It sees every authored field with its kind and bounds, plus the current
     * values, so it can clamp/diff itself; the host still validates the result
     * and drops anything malformed.
     */
    fun stateMessages(
        state: SceneState?,
        scene: RoleplayScene?,
        userMessage: String,
        reply: String,
    ): List<ChatMessage> {
        val fields = describeFields(state)
        val current = stateJson(state)
        val system = """
            You maintain the status document of a role-play scene. Read the user's
            message and the narrator's finished reply, then output the fields whose
            values changed. This is bookkeeping, not writing: never rewrite the reply,
            never comment on this instruction.

            Output JSON only, one object:
            {"updates": {"<path>": "<new value>"}}
            Rules:
            - paths are the ones listed below; omit unchanged fields; an empty object
              when nothing changed;
            - values are plain short strings (numbers as numbers are fine, booleans as
              true/false, lists comma-separated, enums must be one of the listed options);
            - a person's presence can be set with "<person>.present" = true/false;
            - do not invent people or fields; do not write story text.

            Fields (path | type | constraints):
            $fields

            Current document:
            $current
        """.trimIndent()
        val user = buildString {
            if (scene?.premise?.isNotBlank() == true) {
                append("Scene premise: ").append(scene.premise.trim()).append("\n\n")
            }
            append("User message:\n").append(userMessage.trim()).append("\n\n")
            append("Narrator reply (the story text the reader sees):\n").append(reply.trim())
        }
        return listOf(
            ChatMessage(Role.System, system),
            ChatMessage(Role.User, user),
        )
    }

    /** Parse a state answer into path -> value, or empty when there is no valid object. */
    fun parseStateUpdates(text: String): Map<String, String> {
        val root = extractJsonObject(text) ?: return emptyMap()
        val updates = root["updates"] as? JsonObject ?: return emptyMap()
        val out = LinkedHashMap<String, String>()
        updates.forEach { (path, value) ->
            if (path.isBlank() || value !is JsonPrimitive) return@forEach
            val string = if (value.isString) value.content else value.content
            out[path.trim()] = string.trim()
        }
        return out
    }

    /** Human-readable field table for the state pass; also used by tests. */
    fun describeFields(state: SceneState?): String {
        if (state == null) return "(no fields)"
        val lines = mutableListOf<String>()
        state.scene.forEach { field ->
            lines += "scene.${field.id} | ${field.kind} | ${constraints(field)}" +
                " | now: ${field.now()}"
        }
        state.people.forEach { person ->
            lines += "people.${person.id}.present | boolean | now: ${person.present}"
            person.fields.forEach { field ->
                lines += "people.${person.id}.${field.id} | ${field.kind} | " +
                    "${constraints(field)} | now: ${field.now()}"
            }
        }
        return if (lines.isEmpty()) "(no fields)" else lines.joinToString("\n") { "  - $it" }
    }

    private fun constraints(field: com.inhuman.core.engine.roleplay.StateField): String =
        when (StateValueKind.fromOrNull(field.kind)) {
            StateValueKind.Number -> "number" +
                if (field.min != null || field.max != null) {
                    " ${field.min ?: "-∞"}..${field.max ?: "∞"}"
                } else {
                    ""
                }
            StateValueKind.Enum -> "one of: ${field.options.joinToString(", ")}"
            StateValueKind.List -> "comma-separated list"
            StateValueKind.Boolean -> "true/false"
            StateValueKind.Text, null -> "short text"
        }

    private fun com.inhuman.core.engine.roleplay.StateField.now(): String =
        when (StateValueKind.fromOrNull(kind)) {
            StateValueKind.Text -> text
            StateValueKind.Number -> number?.let {
                if (it == it.toLong().toDouble()) it.toLong().toString() else it.toString()
            }.orEmpty()
            StateValueKind.Enum -> option
            StateValueKind.Boolean -> flag.toString()
            StateValueKind.List -> items.joinToString(", ")
            null -> ""
        }

    private fun stateJson(state: SceneState?): String =
        if (state == null) "{}" else json.encodeToString(SceneState.serializer(), state)

    /** The first complete JSON object in the answer, tolerant of fences or prose. */
    private fun extractJsonObject(text: String): JsonObject? {
        val start = text.indexOf('{')
        if (start < 0) return null
        val end = text.lastIndexOf('}')
        if (end <= start) return null
        return runCatching {
            Json.parseToJsonElement(text.substring(start, end + 1)).jsonObject
        }.getOrNull()
    }
}
