package com.inhuman.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.inhuman.R
import com.inhuman.core.design.Hairline
import com.inhuman.core.design.currentWindowFrame
import com.inhuman.core.engine.roleplay.RoleplayState
import com.inhuman.core.engine.roleplay.SceneState
import com.inhuman.core.engine.roleplay.StateField
import com.inhuman.core.engine.roleplay.StatePerson
import com.inhuman.core.engine.roleplay.StateValueKind
import com.inhuman.ui.common.FlowRowCompat

/**
 * The detailed status page: the whole typed document, not just the HUD pins.
 *
 * ## Shape follows the window
 *
 * A phone gets the page full screen; a wide window gets the same page as a
 * right-hand pane with a capped width, because the transcript behind it is still
 * useful context. Both read the same document through the same renderers, so a
 * field cannot look different in the two forms. Inside the pane, scene fields
 * and people become two columns once there is room for them.
 *
 * ## What it shows
 *
 * Scene fields first (one hairline-separated panel), then people split into
 * present and off-screen groups, each a card with a presence tag. A number gets
 * its bar, an enum a tag (an outlined one when the story coined the value), a
 * list a row of chips, and hidden fields a collapsed private section. Pinned
 * fields carry a small accent dot so the page explains the HUD.
 *
 * ## Through the turns
 *
 * The page is also the scene's history. [SceneStateTimeline] turns the snapshots
 * the app already records on messages into stops: the state before the first
 * turn, the state after each completed turn, and the live document at the end.
 * Previous/next move the page through those stops; the fields and people that
 * moved since the stop before are marked with an accent dot and a tinted label;
 * the jump action closes the page and lets the transcript reveal the row that
 * recorded the selected stop. Browsing is display-only -- it never writes the
 * scene, never requests a model completion and grants no capability.
 *
 * ## Read-only for now
 *
 * Values are the state pass's output. Editing and locking are a later phase
 * (docs/proposals/rp-state-page.md S3); until then this page is the reader's
 * answer to "where exactly did the story leave everyone", and the HUD remains
 * the glance.
 */
@Composable
internal fun SceneStatusPage(
    state: SceneState,
    skin: SceneSkin?,
    onDismiss: () -> Unit,
    /**
     * The transcript the history is read from. The caller guarantees these are
     * the active branch's rows; an empty list hides the history (there is no
     * snapshot the page can browse), while the live stop is still shown.
     */
    messages: List<ChatMessageUi> = emptyList(),
    /** Reveals the row that owns the selected stop; null hides the jump action. */
    onJumpToMessage: ((String) -> Unit)? = null,
) {
    val wide = currentWindowFrame().usesTwoPane
    val timeline = remember(messages, state) { SceneStateTimeline.build(messages, state) }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        // The pane is "62% of the window, capped at 640dp" -- and the cap must be
        // computed here, not written as widthIn after fillMaxWidth: a fill sets
        // minWidth = maxWidth and the later cap cannot reduce a forced minimum.
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = if (wide) Alignment.CenterEnd else Alignment.Center,
        ) {
            val paneWidth = if (wide) minOf(640.dp, maxWidth * 0.62f) else maxWidth
            Surface(
                modifier = Modifier
                    .fillMaxHeight()
                    .width(paneWidth),
                color = MaterialTheme.colorScheme.background,
            ) {
                val body: @Composable () -> Unit = {
                    SceneStatusBody(
                        timeline = timeline,
                        live = state,
                        onDismiss = onDismiss,
                        onJumpToMessage = onJumpToMessage,
                    )
                }
                if (skin != null) SceneTheme(skin) { body() } else body()
            }
        }
    }
}

@Composable
private fun SceneStatusBody(
    timeline: List<SceneStateTimelineEntry>,
    live: SceneState,
    onDismiss: () -> Unit,
    onJumpToMessage: ((String) -> Unit)?,
) {
    // The page opens on the live stop. A reader already at the end follows a
    // new stop (a turn finishing behind the page); one who browsed back keeps
    // their place unless the list itself changed size.
    var selectedIndex by remember(timeline.size) {
        mutableStateOf(timeline.lastIndex.coerceAtLeast(0))
    }
    val entry = timeline.getOrNull(selectedIndex)
    val state = entry?.state ?: live
    val present = remember(state) { state.people.count { it.present } }
    val turnCount = remember(timeline) { timeline.maxOfOrNull { it.turnNumber } ?: 0 }
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 12.dp, top = 14.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = stringResource(R.string.scene_status_page),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = stringResource(R.string.scene_status_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = stringResource(
                        R.string.scene_status_summary,
                        state.scene.size,
                        state.people.size,
                        present,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val jumpId = entry?.messageId
            if (onJumpToMessage != null && jumpId != null) {
                // Close first: the callback reveals a row in the transcript
                // behind this dialog, so the page must not stay on top of it.
                TextButton(
                    onClick = {
                        onDismiss()
                        onJumpToMessage(jumpId)
                    },
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.Chat,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.scene_status_history_jump),
                        maxLines = 1,
                    )
                }
            }
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(R.string.chat_close))
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        if (entry != null) {
            HistoryBar(
                label = historyLabel(entry = entry, turnCount = turnCount),
                preview = entry.preview,
                canPrevious = selectedIndex > 0,
                canNext = selectedIndex < timeline.lastIndex,
                onPrevious = { selectedIndex = (selectedIndex - 1).coerceAtLeast(0) },
                onNext = { selectedIndex = (selectedIndex + 1).coerceAtMost(timeline.lastIndex) },
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
        // A new stop must start at its top: the reader is looking for what
        // changed, and the changed rows may be anywhere in the document.
        key(selectedIndex) {
            SceneStatusContent(
                state = state,
                modifier = Modifier.fillMaxSize(),
                changedPaths = entry?.changedPaths.orEmpty(),
            )
        }
    }
}

/** Position label for one stop: start, turn N of M, or current. */
@Composable
private fun historyLabel(entry: SceneStateTimelineEntry, turnCount: Int): String =
    when (entry.kind) {
        SceneStateEntryKind.Start -> stringResource(R.string.scene_status_history_start)
        SceneStateEntryKind.Current -> stringResource(R.string.scene_status_history_current)
        SceneStateEntryKind.AfterTurn -> stringResource(
            R.string.scene_status_history_position,
            entry.turnNumber,
            turnCount,
        )
    }

/**
 * The history strip: previous/next buttons around the stop's position and the
 * turn's first user line. The buttons are disabled at the ends rather than
 * hidden, so the strip keeps its shape and the position stays readable.
 */
@Composable
private fun HistoryBar(
    label: String,
    preview: String,
    canPrevious: Boolean,
    canNext: Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onPrevious, enabled = canPrevious) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                contentDescription = stringResource(R.string.scene_status_history_previous),
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            if (preview.isNotBlank()) {
                Text(
                    text = preview,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        IconButton(onClick = onNext, enabled = canNext) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = stringResource(R.string.scene_status_history_next),
            )
        }
    }
}

/**
 * The document's sections, without page chrome.
 *
 * Shared by the status page and the proposal preview: a proposal has to show the
 * exact same fields the scene will show, or the user is approving a different
 * document from the one they get. At a wide enough measure the sections become
 * two columns (scene fields on the left, people on the right); a phone keeps one
 * scrolling column.
 *
 * [changedPaths] is the selected history stop's diff; the rows it names are
 * marked. It defaults to empty so a caller that is not browsing history (the
 * proposal preview) renders the document exactly as before.
 */
@Composable
internal fun SceneStatusContent(
    state: SceneState,
    modifier: Modifier = Modifier,
    changedPaths: Set<String> = emptySet(),
) {
    BoxWithConstraints(modifier = modifier) {
        val twoColumns = maxWidth >= 560.dp &&
            state.scene.isNotEmpty() &&
            state.people.isNotEmpty()
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            item(key = "content") {
                if (twoColumns) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(20.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            SceneFieldsSection(state = state, changedPaths = changedPaths)
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            PeopleSections(state = state, changedPaths = changedPaths)
                        }
                    }
                } else {
                    SceneStatusColumn(
                        state = state,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                        changedPaths = changedPaths,
                    )
                }
            }
        }
    }
}

/** The same sections as a plain column, for pages that already scroll. */
@Composable
internal fun SceneStatusColumn(
    state: SceneState,
    modifier: Modifier = Modifier,
    changedPaths: Set<String> = emptySet(),
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        SceneFieldsSection(state = state, changedPaths = changedPaths)
        PeopleSections(state = state, changedPaths = changedPaths)
        if (state.scene.isEmpty() && state.people.isEmpty()) {
            Text(
                text = stringResource(R.string.scene_status_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Scene-level fields, hidden ones behind the private disclosure. */
@Composable
private fun SceneFieldsSection(state: SceneState, changedPaths: Set<String>) {
    if (state.scene.isEmpty()) return
    val visible = remember(state.scene) { state.scene.filter { !it.hidden } }
    val privateFields = remember(state.scene) { state.scene.filter { it.hidden } }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionHeading(text = stringResource(R.string.scene_status_scene))
        if (visible.isNotEmpty()) {
            StatusPanel {
                visible.forEachIndexed { index, field ->
                    if (index > 0) Hairline(color = MaterialTheme.colorScheme.outlineVariant)
                    StatusFieldRow(
                        field = field,
                        changed = "scene.${field.id}" in changedPaths,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                }
            }
        }
        if (privateFields.isNotEmpty()) {
            StatusPanel {
                PrivateFields(
                    fields = privateFields,
                    changedPaths = changedPaths,
                    pathPrefix = "scene.",
                    modifier = Modifier.padding(14.dp),
                )
            }
        }
    }
}

/** Present people first, then the ones off-screen; a group is omitted when empty. */
@Composable
private fun PeopleSections(state: SceneState, changedPaths: Set<String>) {
    if (state.people.isEmpty()) return
    val present = remember(state.people) { state.people.filter { it.present } }
    val offscreen = remember(state.people) { state.people.filter { !it.present } }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (present.isNotEmpty()) {
            SectionHeading(
                text = stringResource(R.string.scene_status_present_group, present.size),
            )
            present.forEach { person ->
                ScenePersonCard(person = person, changedPaths = changedPaths)
            }
        }
        if (offscreen.isNotEmpty()) {
            SectionHeading(
                text = stringResource(R.string.scene_status_offscreen_group, offscreen.size),
            )
            offscreen.forEach { person ->
                ScenePersonCard(person = person, changedPaths = changedPaths)
            }
        }
    }
}

/** One surface with no elevation: the page's card, built on a hairline border. */
@Composable
private fun StatusPanel(content: @Composable () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(10.dp),
    ) {
        Column { content() }
    }
}

@Composable
private fun ScenePersonCard(
    person: StatePerson,
    changedPaths: Set<String> = emptySet(),
) {
    val visible = remember(person) { person.fields.filter { !it.hidden } }
    val privateFields = remember(person) { person.fields.filter { it.hidden } }
    val presenceChanged = "people.${person.id}.present" in changedPaths
    StatusPanel {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = person.name,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        if (presenceChanged) ChangedDot()
                    }
                    if (person.aliases.isNotEmpty()) {
                        Text(
                            text = person.aliases.joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                PresencePill(present = person.present)
            }
            visible.forEach { field ->
                StatusFieldRow(
                    field = field,
                    changed = "people.${person.id}.${field.id}" in changedPaths,
                )
            }
            if (privateFields.isNotEmpty()) {
                if (visible.isNotEmpty()) Hairline(color = MaterialTheme.colorScheme.outlineVariant)
                PrivateFields(
                    fields = privateFields,
                    changedPaths = changedPaths,
                    pathPrefix = "people.${person.id}.",
                )
            }
        }
    }
}

/** The present/off-screen tag on a person card. */
@Composable
private fun PresencePill(present: Boolean) {
    Surface(
        color = if (present) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.10f)
        },
        shape = RoundedCornerShape(6.dp),
    ) {
        Text(
            text = stringResource(
                if (present) R.string.scene_status_present else R.string.scene_status_offscreen,
            ),
            style = MaterialTheme.typography.labelSmall,
            color = if (present) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

/**
 * One labelled field and its value, drawn by the field's closed kind.
 *
 * The label row carries a small accent dot for a pinned field, so the status page
 * and the HUD can be read against each other. A blank value is an em dash, not an
 * empty line. [changed] marks a field the selected history stop moved: the label
 * takes the accent colour and gains a dot after it.
 */
@Composable
private fun StatusFieldRow(
    field: StateField,
    changed: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (field.pin) {
                Box(
                    modifier = Modifier
                        .size(4.dp)
                        .background(
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.75f),
                            CircleShape,
                        ),
                )
            }
            Text(
                text = field.label,
                style = MaterialTheme.typography.labelMedium,
                color = if (changed) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            if (changed) ChangedDot()
        }
        when (RoleplayState.kindOf(field)) {
            StateValueKind.Number -> {
                val number = field.number
                if (number == null) {
                    EmptyValue()
                } else {
                    val min = field.min
                    val max = field.max
                    val fraction = if (min != null && max != null && max > min) {
                        ((number - min) / (max - min)).toFloat().coerceIn(0f, 1f)
                    } else {
                        null
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (fraction != null) {
                            LinearProgressIndicator(
                                progress = { fraction },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(4.dp),
                                color = MaterialTheme.colorScheme.primary,
                                trackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                            )
                        }
                        Text(
                            text = RoleplayState.valueText(field),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
            StateValueKind.Enum -> {
                if (field.option.isBlank() && field.options.isEmpty()) {
                    EmptyValue()
                } else {
                    SceneEnumTag(field = field)
                }
            }
            StateValueKind.Boolean -> Text(
                text = stringResource(
                    if (field.flag) R.string.scene_status_yes else R.string.scene_status_no,
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            StateValueKind.List -> {
                if (field.items.isEmpty()) {
                    EmptyValue()
                } else {
                    FlowRowCompat {
                        field.items.forEach { item ->
                            StatusChip(text = item)
                        }
                    }
                }
            }
            StateValueKind.Text, null -> {
                if (field.text.isBlank()) {
                    EmptyValue()
                } else {
                    Text(
                        text = field.text,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
}

/** One list item, as a compact chip. */
@Composable
private fun StatusChip(text: String) {
    Surface(
        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.10f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(6.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun EmptyValue() {
    Text(
        text = "—",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/**
 * The collapsed private section: hidden fields stay behind one tap.
 *
 * Used for both a scene-level hidden field and a person's inner thoughts; the
 * count is in the row so a folded section still says how much is in it.
 * [pathPrefix] is "scene." or "people.<id>." so an expanded row can still be
 * marked as changed at the right path.
 */
@Composable
private fun PrivateFields(
    fields: List<StateField>,
    changedPaths: Set<String> = emptySet(),
    pathPrefix: String = "",
    modifier: Modifier = Modifier,
) {
    var expanded by remember(fields) { mutableStateOf(false) }
    Column(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = if (expanded) {
                    stringResource(R.string.scene_status_private_hide)
                } else {
                    stringResource(R.string.scene_status_private_show, fields.size)
                },
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = if (expanded) "−" else "+",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        if (expanded) {
            Spacer(Modifier.height(4.dp))
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                fields.forEach { field ->
                    StatusFieldRow(
                        field = field,
                        changed = "$pathPrefix${field.id}" in changedPaths,
                    )
                }
            }
        }
    }
}

/**
 * A small accent dot marking a row whose value moved since the previous
 * history stop. The label is tinted too, so the mark does not rely on a 5dp
 * shape alone; the dot carries the description for a screen reader.
 */
@Composable
private fun ChangedDot() {
    val description = stringResource(R.string.scene_status_history_changed)
    Box(
        modifier = Modifier
            .size(5.dp)
            .background(MaterialTheme.colorScheme.primary, CircleShape)
            .semantics { contentDescription = description },
    )
}

@Composable
private fun SectionHeading(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
    )
}
