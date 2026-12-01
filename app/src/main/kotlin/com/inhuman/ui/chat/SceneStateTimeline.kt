package com.inhuman.ui.chat

import com.inhuman.core.engine.roleplay.RoleplayCodec
import com.inhuman.core.engine.roleplay.RoleplayState
import com.inhuman.core.engine.roleplay.SceneState
import com.inhuman.core.engine.roleplay.StateField
import com.inhuman.core.engine.roleplay.StateValueKind

/**
 * One stop on the status page's history: a normalized status document, the
 * transcript row that owns it, and what moved since the stop before it.
 *
 * This is display data only. It is built from the snapshots the app already
 * stores on messages (`messages.rpStateJson`) and the live scene document; it
 * never writes, and it never asks a model for anything.
 */
internal data class SceneStateTimelineEntry(
    /**
     * The transcript row this document was recorded on, or null when no row
     * owns it (a state carried forward, or a live document no snapshot has
     * replaced yet). The jump action is shown only when this is non-null.
     */
    val messageId: String?,
    /** The normalized document this stop shows. */
    val state: SceneState,
    /**
     * 1-based completed turn this stop describes; 0 for [SceneStateEntryKind.Start].
     * The current stop keeps the number of the last completed turn.
     */
    val turnNumber: Int,
    val kind: SceneStateEntryKind,
    /** The turn's first user line, for the history strip; blank for Start. */
    val preview: String = "",
    /**
     * Paths whose normalized value, presence or hidden flag differs from the
     * previous stop: `scene.<field id>`, `people.<person id>.<field id>` and
     * `people.<person id>.present`. The first stop has no previous, so it is
     * empty.
     */
    val changedPaths: Set<String> = emptySet(),
)

/** Where one timeline stop's document came from. */
internal enum class SceneStateEntryKind {
    /** The document as it stood before the first completed turn. */
    Start,

    /** The document after a completed turn: its reply row's snapshot. */
    AfterTurn,

    /**
     * The live scene document. It usually equals the last snapshot, and
     * [SceneStateTimeline.build] then merges it into that stop instead of
     * repeating it; it is a separate stop only when a manual scene-settings
     * edit moved the document past every snapshot.
     */
    Current,
}

/**
 * Build the status page's history from the transcript and the live document.
 *
 * ## The stops
 *
 * The first stop is the snapshot on the first turn's user row: the user row is
 * written *before* the turn runs, so it is the state the story started from.
 * Each completed turn then adds the snapshot on its reply row -- the user row
 * after that turn shows the same document again, so it is not a separate stop.
 * The live document is always the last stop: when it equals the newest snapshot
 * that snapshot *is* current and is relabeled, rather than shown twice.
 *
 * A turn whose reply row has no snapshot falls back to the latest snapshot on
 * the active path: the next turn's pre-turn snapshot when there is one, else
 * the state carried from the previous stop. A turn with no document at all is
 * skipped, so a half-recorded transcript produces fewer stops rather than
 * invented ones.
 *
 * Every stop compares itself with the previous stop through
 * [changedStatePaths]. The comparison is on normalized values, so a store that
 * merely re-ordered fields or changed an authored label is not reported as a
 * story change; a value, presence or hidden-flag change is.
 */
internal object SceneStateTimeline {

    /** The history for this transcript; empty only when there is nothing to show. */
    fun build(messages: List<ChatMessageUi>, live: SceneState?): List<SceneStateTimelineEntry> {
        val entries = mutableListOf<SceneStateTimelineEntry>()
        val roots = messages.mapIndexedNotNull { index, message ->
            if (message.isTurnRoot) index else null
        }
        var carried: SceneState? = null

        // The state before the first turn. The row exists only after that turn
        // has started; a scene with no snapshot on it simply has no start stop.
        roots.firstOrNull()?.let { rootIndex ->
            val first = messages[rootIndex]
            val initial = RoleplayCodec.decodeState(first.rpStateJson) ?: return@let
            entries += SceneStateTimelineEntry(
                messageId = first.id,
                state = initial,
                turnNumber = 0,
                kind = SceneStateEntryKind.Start,
            )
            carried = initial
        }

        roots.forEachIndexed { turn, rootIndex ->
            val root = messages[rootIndex]
            val end = roots.getOrNull(turn + 1) ?: messages.size
            val replies = messages.subList(rootIndex + 1, end)
                .filter { !it.fromUser && !it.isToolResult && !it.isStreaming }
            // Nothing has answered the turn yet, so it is not a completed stop.
            if (replies.isEmpty()) return@forEachIndexed

            var owner: ChatMessageUi? = null
            var owned: SceneState? = null
            for (reply in replies) {
                val decoded = RoleplayCodec.decodeState(reply.rpStateJson) ?: continue
                owner = reply
                owned = decoded
            }
            // The latest snapshot the path holds after this turn, if any: the
            // next turn's user row snapshotted the document before that turn.
            val pathAfter: Pair<ChatMessageUi, SceneState>? = roots.getOrNull(turn + 1)
                ?.let { messages[it] }
                ?.let { row ->
                    RoleplayCodec.decodeState(row.rpStateJson)?.let { state -> row to state }
                }
            // Prefer this turn's own reply, then that snapshot, then carry forward.
            val state: SceneState
            val messageId: String?
            when {
                owned != null -> {
                    state = owned
                    messageId = owner?.id
                }
                pathAfter != null -> {
                    state = pathAfter.second
                    messageId = pathAfter.first.id
                }
                carried != null -> {
                    state = carried
                    messageId = null
                }
                else -> return@forEachIndexed
            }
            entries += SceneStateTimelineEntry(
                messageId = messageId,
                state = state,
                turnNumber = turn + 1,
                kind = SceneStateEntryKind.AfterTurn,
                preview = previewOf(root.plainText),
                changedPaths = changedStatePaths(entries.lastOrNull()?.state, state),
            )
            carried = state
        }

        val liveState = RoleplayState.normalize(live) ?: return entries
        val last = entries.lastOrNull()
        if (last != null && last.state == liveState) {
            // Same document: the final snapshot is current, so there is nothing
            // to append -- and a duplicate stop would lie about a change.
            entries[entries.lastIndex] = last.copy(kind = SceneStateEntryKind.Current)
            return entries
        }
        entries += SceneStateTimelineEntry(
            messageId = entries.lastOrNull { it.messageId != null }?.messageId,
            state = liveState,
            turnNumber = entries.lastOrNull()?.turnNumber ?: 0,
            kind = SceneStateEntryKind.Current,
            changedPaths = changedStatePaths(last?.state, liveState),
        )
        return entries
    }

    /**
     * The paths whose rendered content differs between two normalized documents.
     *
     * Only what the status page paints counts: a field's value, whether it is
     * hidden, and whether a person is present. Authored metadata (labels, enum
     * suggestions, number bounds, pin order) is not a story change, and people
     * who are added or removed are reported at their presence path plus their
     * fields, so a new card is visibly new.
     */
    fun changedStatePaths(previous: SceneState?, next: SceneState): Set<String> {
        val before = previous ?: return emptySet()
        val changed = mutableSetOf<String>()

        val sceneBefore = before.scene.associateBy { it.id }
        val sceneAfter = next.scene.associateBy { it.id }
        (sceneBefore.keys + sceneAfter.keys).forEach { id ->
            val was = sceneBefore[id]
            val now = sceneAfter[id]
            if (was == null || now == null || was.hidden != now.hidden || valueChanged(was, now)) {
                changed += "scene.$id"
            }
        }

        val peopleBefore = before.people.associateBy { it.id }
        val peopleAfter = next.people.associateBy { it.id }
        (peopleBefore.keys + peopleAfter.keys).forEach { id ->
            val was = peopleBefore[id]
            val now = peopleAfter[id]
            if (was == null || now == null) {
                changed += "people.$id.present"
                (was?.fields ?: now?.fields).orEmpty().forEach { changed += "people.$id.${it.id}" }
                return@forEach
            }
            if (was.present != now.present) changed += "people.$id.present"
            val fieldsBefore = was.fields.associateBy { it.id }
            val fieldsAfter = now.fields.associateBy { it.id }
            (fieldsBefore.keys + fieldsAfter.keys).forEach { fieldId ->
                val fieldWas = fieldsBefore[fieldId]
                val fieldNow = fieldsAfter[fieldId]
                if (fieldWas == null || fieldNow == null ||
                    fieldWas.hidden != fieldNow.hidden || valueChanged(fieldWas, fieldNow)
                ) {
                    changed += "people.$id.$fieldId"
                }
            }
        }
        return changed
    }

    /**
     * Whether two normalized fields still hold the same rendered value.
     *
     * Only the slot the field's kind uses is compared: `normalize` zeroes the
     * others, and a kind change is itself a change.
     */
    private fun valueChanged(was: StateField, now: StateField): Boolean {
        if (was.kind != now.kind) return true
        return when (RoleplayState.kindOf(now)) {
            StateValueKind.Text -> was.text != now.text
            StateValueKind.Number -> was.number != now.number
            StateValueKind.Enum -> was.option != now.option
            StateValueKind.Boolean -> was.flag != now.flag
            StateValueKind.List -> was.items != now.items
            null -> false
        }
    }

    /** One line of the turn's user text, short enough for the history strip. */
    private fun previewOf(text: String): String {
        val line = text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: return ""
        return if (line.length <= PREVIEW_MAX) line else line.take(PREVIEW_MAX)
    }

    private const val PREVIEW_MAX = 48
}
