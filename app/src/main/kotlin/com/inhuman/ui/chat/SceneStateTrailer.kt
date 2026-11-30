package com.inhuman.ui.chat

import com.inhuman.core.engine.roleplay.RoleplayPrompt
import com.inhuman.core.engine.roleplay.RoleplayStageLimits
import com.inhuman.core.engine.roleplay.SceneStage
import com.inhuman.core.engine.roleplay.StagePanelField

/**
 * The machine line a scene reply uses to maintain the status strip.
 *
 * The model is told (only when the page has a strip) to end a reply with one
 * line such as `@@state time=黄昏; place=旧宅门廊`. The line is a protocol, not
 * story text: it is hidden at paint time and from user-facing copies, and it is
 * parsed after the turn to update `SceneStage.panelValues`. The stored reply is
 * not rewritten -- it keeps the line, so the next request carries the model's
 * own record of the current state without paying a second request or moving the
 * system prompt.
 *
 * The parser is deliberately one-way tolerant: an unknown field id, a missing
 * value or a malformed pair is dropped, because a story must still open when the
 * model writes the line slightly wrong. The authoring side is the prompt.
 */
internal data class SceneStateSplit(
    /** The story text with the trailer (and any partial marker) removed. */
    val visible: String,
    /** Field id to value, only known strip fields and only non-blank values. */
    val values: Map<String, String>,
    /** Whether a complete trailer marker was present. */
    val markerFound: Boolean,
)

/** Split a finished reply into story text and status-strip values. */
internal fun splitSceneState(text: String): SceneStateSplit {
    val match = TRAILER.find(text) ?: return SceneStateSplit(text, emptyMap(), false)
    val visible = text.substring(0, match.range.first).trimEnd()
    return SceneStateSplit(visible, parseValues(match.groupValues[1]), true)
}

/**
 * What to paint while a reply is still arriving.
 *
 * A partial marker must disappear as soon as it starts, or the reader watches
 * `@@sta` appear and then vanish when the line completes. The function therefore
 * hides from the first line-start suffix that is a prefix of the marker, as well
 * as from a complete trailer.
 */
internal fun sceneStateVisible(text: String): String {
    val split = splitSceneState(text)
    if (split.markerFound) return split.visible
    val partial = partialMarkerStart(text) ?: return text
    return text.substring(0, partial).trimEnd()
}

/** Apply a trailer to a stage, or null when this changes nothing. */
internal fun SceneStage.withSceneState(values: Map<String, String>): SceneStage? {
    if (values.isEmpty()) return null
    // Only fields already on the strip can be updated: the model cannot add a
    // row the author did not choose, and a page without a strip stays bare.
    val shown = panel.mapNotNull { StagePanelField.fromOrNull(it)?.id }.toSet()
    val merged = panelValues.toMutableMap()
    var changed = false
    values.forEach { (id, value) ->
        if (id in shown && value.isNotBlank() && merged[id] != value) {
            merged[id] = value
            changed = true
        }
    }
    if (!changed) return null
    return copy(panelValues = merged)
}

/** `@@state` at the start of a line, optional spaces before it, one line only. */
private val TRAILER = Regex(
	"(?im)^[ \\t]*" + Regex.escape(RoleplayPrompt.STATE_TRAILER) +
		"(?![A-Za-z0-9_])[ \\t:]*([^\\r\\n]*)$",
)

/** `field=value; field=value`, tolerant of newlines and unknown ids. */
private fun parseValues(body: String): Map<String, String> {
	val out = LinkedHashMap<String, String>()
	body.split(';', '\n').forEach { pair ->
		val equals = pair.indexOf('=')
		if (equals <= 0) return@forEach
		val id = pair.substring(0, equals).trim().lowercase()
		val field = StagePanelField.fromOrNull(id) ?: return@forEach
		val value = pair.substring(equals + 1).trim()
			.take(RoleplayStageLimits.PANEL_VALUE_MAX)
			.trim()
		if (value.isNotEmpty()) out[field.id] = value
	}
	return out
}

/** The earliest line-start index whose suffix begins the marker, or null. */
private fun partialMarkerStart(text: String): Int? {
	val marker = RoleplayPrompt.STATE_TRAILER
	var lineStart = 0
	while (lineStart <= text.length) {
		var at = lineStart
		while (at < text.length && (text[at] == ' ' || text[at] == '\t')) at++
		if (at < text.length) {
			var i = 0
			while (i < marker.length && at + i < text.length &&
				text[at + i].lowercaseChar() == marker[i].lowercaseChar()
			) {
				i++
			}
			if (i in 1 until marker.length) {
				val atEnd = at + i == text.length
				val next = if (atEnd) null else text[at + i]
				// A full marker is the regex's job; a shorter run is hidden only
				// when the next character cannot continue an ordinary word.
				if (atEnd || next == ' ' || next == '\t' || next == ':' || next == '@') {
					return at
				}
			}
		}
		val nextLine = text.indexOf('\n', lineStart)
		if (nextLine < 0) break
		lineStart = nextLine + 1
	}
	return null
}
