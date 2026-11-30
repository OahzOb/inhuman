package com.inhuman.ui.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.inhuman.R
import com.inhuman.core.design.currentWindowFrame
import com.inhuman.core.engine.roleplay.RoleplayState
import com.inhuman.core.engine.roleplay.SceneState
import com.inhuman.core.engine.roleplay.StateField
import com.inhuman.core.engine.roleplay.StatePerson
import androidx.compose.ui.res.stringResource

/**
 * The detailed status page: the whole typed document, not just the HUD pins.
 *
 * ## Shape follows the window
 *
 * A phone gets the page full screen; a wide window gets the same page as a
 * right-hand pane with a capped width, because the transcript behind it is still
 * useful context. Both read the same document through the same renderers, so a
 * field cannot look different in the two forms.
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
) {
	val wide = currentWindowFrame().usesTwoPane
	Dialog(
		onDismissRequest = onDismiss,
		properties = DialogProperties(usePlatformDefaultWidth = false),
	) {
		Box(
			modifier = Modifier.fillMaxSize(),
			contentAlignment = if (wide) Alignment.CenterEnd else Alignment.Center,
		) {
			Surface(
				modifier = if (wide) {
					Modifier
						.fillMaxHeight()
						.widthIn(max = 480.dp)
						.fillMaxWidth()
				} else {
					Modifier.fillMaxSize()
				},
				color = MaterialTheme.colorScheme.background,
			) {
				val body: @Composable () -> Unit = { SceneStatusBody(state = state, onDismiss = onDismiss) }
				if (skin != null) SceneTheme(skin) { body() } else body()
			}
		}
	}
}

@Composable
private fun SceneStatusBody(
	state: SceneState,
	onDismiss: () -> Unit,
) {
	Column(modifier = Modifier.fillMaxSize()) {
		Row(
			modifier = Modifier
				.fillMaxWidth()
				.padding(horizontal = 20.dp, vertical = 14.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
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
			}
			Spacer(Modifier.weight(1f))
			TextButton(onClick = onDismiss) {
				Text(text = stringResource(R.string.chat_close))
			}
		}
		HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
		SceneStatusContent(state = state, modifier = Modifier.fillMaxSize())
	}
}

/**
 * The document's sections, without page chrome.
 *
 * Shared by the status page and the proposal preview: a proposal has to show the
 * exact same fields the scene will show, or the user is approving a different
 * document from the one they get.
 */
@Composable
internal fun SceneStatusContent(
	state: SceneState,
	modifier: Modifier = Modifier,
) {
	LazyColumn(modifier = modifier) {
		item(key = "content") {
			SceneStatusColumn(
				state = state,
				modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
			)
		}
	}
}

/** The same sections as a plain column, for pages that already scroll. */
@Composable
internal fun SceneStatusColumn(
	state: SceneState,
	modifier: Modifier = Modifier,
) {
	Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(14.dp)) {
		if (state.scene.isNotEmpty()) {
			SectionHeading(text = stringResource(R.string.scene_status_scene))
			state.scene.forEach { field ->
				Surface(
					color = MaterialTheme.colorScheme.surface,
					shape = RoundedCornerShape(8.dp),
				) {
					StatusFieldRow(field = field, modifier = Modifier.padding(12.dp))
				}
			}
		}
		if (state.people.isNotEmpty()) {
			SectionHeading(text = stringResource(R.string.scene_status_people))
			state.people.forEach { person ->
				ScenePersonCard(person = person)
			}
		}
		if (state.scene.isEmpty() && state.people.isEmpty()) {
			Text(
				text = stringResource(R.string.scene_status_empty),
				style = MaterialTheme.typography.bodyMedium,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
			)
		}
	}
}

@Composable
private fun ScenePersonCard(person: StatePerson) {
	val visible = remember(person) { person.fields.filter { !it.hidden } }
	val privateFields = remember(person) { person.fields.filter { it.hidden } }
	var showPrivate by remember(person.id) { mutableStateOf(false) }
	Surface(
		color = MaterialTheme.colorScheme.surface,
		shape = RoundedCornerShape(10.dp),
	) {
		Column(
			modifier = Modifier.padding(14.dp),
			verticalArrangement = Arrangement.spacedBy(10.dp),
		) {
			Row(verticalAlignment = Alignment.CenterVertically) {
				Column(modifier = Modifier.weight(1f)) {
					Text(
						text = person.name,
						style = MaterialTheme.typography.titleMedium,
						color = MaterialTheme.colorScheme.onSurface,
					)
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
				Surface(
					color = if (person.present) {
						MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
					} else {
						MaterialTheme.colorScheme.surfaceVariant
					},
					shape = RoundedCornerShape(6.dp),
				) {
					Text(
						text = stringResource(
							if (person.present) R.string.scene_status_present else R.string.scene_status_offscreen,
						),
						style = MaterialTheme.typography.labelSmall,
						color = if (person.present) {
							MaterialTheme.colorScheme.primary
						} else {
							MaterialTheme.colorScheme.onSurfaceVariant
						},
						modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
					)
				}
			}
			visible.forEach { field -> StatusFieldRow(field = field) }
			if (privateFields.isNotEmpty()) {
				Text(
					text = stringResource(
						if (showPrivate) R.string.scene_status_private_hide else R.string.scene_status_private_show,
						privateFields.size,
					),
					style = MaterialTheme.typography.labelLarge,
					color = MaterialTheme.colorScheme.primary,
					modifier = Modifier
						.fillMaxWidth()
						.clickable { showPrivate = !showPrivate }
						.padding(vertical = 2.dp),
				)
				if (showPrivate) {
					privateFields.forEach { field -> StatusFieldRow(field = field) }
				}
			}
		}
	}
}

/** One labelled field and its value, drawn by the field's closed kind. */
@Composable
private fun StatusFieldRow(
	field: StateField,
	modifier: Modifier = Modifier,
) {
	Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
		Text(
			text = field.label,
			style = MaterialTheme.typography.labelMedium,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
		)
		when (RoleplayState.kindOf(field)) {
			com.inhuman.core.engine.roleplay.StateValueKind.Number -> {
				val number = field.number
				if (number == null) {
					Text("—", style = MaterialTheme.typography.bodyMedium)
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
							)
						}
						Text(
							text = formatNumber(number),
							style = MaterialTheme.typography.bodyMedium,
							color = MaterialTheme.colorScheme.onSurface,
						)
					}
				}
			}
			com.inhuman.core.engine.roleplay.StateValueKind.Enum -> {
				Surface(
					color = MaterialTheme.colorScheme.secondaryContainer,
					shape = RoundedCornerShape(6.dp),
				) {
					Text(
						text = field.option.ifBlank { "—" },
						style = MaterialTheme.typography.labelMedium,
						color = MaterialTheme.colorScheme.onSecondaryContainer,
						modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
					)
				}
			}
			com.inhuman.core.engine.roleplay.StateValueKind.Boolean -> {
				Text(
					text = if (field.flag) {
						stringResource(R.string.scene_status_yes)
					} else {
						stringResource(R.string.scene_status_no)
					},
					style = MaterialTheme.typography.bodyMedium,
					color = MaterialTheme.colorScheme.onSurface,
				)
			}
			com.inhuman.core.engine.roleplay.StateValueKind.List -> {
				Text(
					text = field.items.joinToString(" · ").ifBlank { "—" },
					style = MaterialTheme.typography.bodyMedium,
					color = MaterialTheme.colorScheme.onSurface,
				)
			}
			com.inhuman.core.engine.roleplay.StateValueKind.Text, null -> {
				Text(
					text = field.text.ifBlank { "—" },
					style = MaterialTheme.typography.bodyMedium,
					color = MaterialTheme.colorScheme.onSurface,
				)
			}
		}
	}
}

@Composable
private fun SectionHeading(text: String) {
	Text(
		text = text,
		style = MaterialTheme.typography.labelLarge,
		color = MaterialTheme.colorScheme.primary,
	)
}

private fun formatNumber(value: Double): String =
	if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()
