package com.inhuman.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import com.inhuman.ui.page.BenchOutlinedTextField as OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import com.inhuman.ui.page.BenchSwitch as Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.inhuman.R
import com.inhuman.core.design.currentWindowFrame
import com.inhuman.core.engine.roleplay.OpeningField
import com.inhuman.core.engine.roleplay.OpeningFieldKind
import com.inhuman.core.engine.roleplay.RoleplayOpening
import com.inhuman.core.engine.roleplay.RoleplayOpeningLimits
import com.inhuman.core.engine.roleplay.SceneOpening

/**
 * The opening questionnaire, asked once before the first turn.
 *
 * ## Why it blocks
 *
 * This is the one moment the app has structured information the narrator needs
 * (who the player is, which road they chose). Letting the user dismiss it would
 * mean either losing those answers or having the model ask the same questions in
 * prose -- the free-text path this feature exists to replace. A required question
 * therefore gates **Begin**; optional ones may be left blank. When every question
 * is optional the sheet also offers **Skip**, and skipping still consumes the
 * opening instead of asking again on the next open.
 *
 * ## What it writes
 *
 * Answers go to [com.inhuman.core.engine.roleplay.RoleplayOpening.applyAnswers]:
 * `userPersona` targets append `label：answer` lines to the player's persona;
 * typed targets write the scene's status document. The sheet itself never writes
 * -- the view model's `submitSceneOpening` is the only writer.
 */
@Composable
internal fun SceneOpeningSheet(
	opening: SceneOpening,
	onBegin: (Map<String, String>) -> Unit,
) {
	val wide = currentWindowFrame().usesTwoPane
	val answers = remember(opening) { mutableStateMapOf<String, String>() }
	var touched by remember(opening) { mutableStateOf(false) }
	val required = remember(opening) { opening.fields.filter { it.required } }
	val canBegin = RoleplayOpening.requiredSatisfied(opening, answers.toMap())

	Dialog(
		onDismissRequest = { /* the opening is the start; there is nowhere to dismiss to */ },
		properties = DialogProperties(
			usePlatformDefaultWidth = false,
			dismissOnBackPress = false,
			dismissOnClickOutside = false,
		),
	) {
		Box(
			modifier = Modifier.fillMaxSize(),
			contentAlignment = if (wide) Alignment.CenterEnd else Alignment.Center,
		) {
			Surface(
				modifier = if (wide) {
					Modifier
						.fillMaxHeight()
						.widthIn(max = 520.dp)
						.fillMaxWidth()
				} else {
					Modifier.fillMaxSize()
				},
				color = MaterialTheme.colorScheme.background,
			) {
				Column(modifier = Modifier.fillMaxSize()) {
					Column(
						modifier = Modifier
							.fillMaxWidth()
							.padding(horizontal = 20.dp, vertical = 16.dp),
						verticalArrangement = Arrangement.spacedBy(4.dp),
					) {
						Text(
							text = stringResource(R.string.scene_opening_title),
							style = MaterialTheme.typography.labelMedium,
							color = MaterialTheme.colorScheme.onSurfaceVariant,
						)
						if (opening.intro.isNotBlank()) {
							Text(
								text = opening.intro,
								style = MaterialTheme.typography.bodyLarge,
								color = MaterialTheme.colorScheme.onSurface,
							)
						}
					}
					HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
					Column(
						modifier = Modifier
							.weight(1f)
							.verticalScroll(rememberScrollState())
							.padding(horizontal = 20.dp, vertical = 16.dp),
						verticalArrangement = Arrangement.spacedBy(16.dp),
					) {
						opening.fields.forEach { field ->
							OpeningQuestion(
								field = field,
								value = answers[field.id] ?: field.default,
								onValueChange = {
									answers[field.id] = it
									touched = true
								},
							)
						}
					}
					HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
					Row(
						modifier = Modifier
							.fillMaxWidth()
							.padding(horizontal = 20.dp, vertical = 12.dp),
						horizontalArrangement = Arrangement.spacedBy(10.dp),
						verticalAlignment = Alignment.CenterVertically,
					) {
						Button(
							onClick = { onBegin(answers.toMap()) },
							enabled = canBegin,
						) {
							Text(stringResource(R.string.scene_opening_begin))
						}
						if (required.isEmpty()) {
							TextButton(onClick = { onBegin(emptyMap()) }) {
								Text(stringResource(R.string.scene_opening_skip))
							}
						}
						if (!canBegin && touched) {
							Text(
								text = stringResource(R.string.scene_opening_required_hint),
								style = MaterialTheme.typography.bodySmall,
								color = MaterialTheme.colorScheme.onSurfaceVariant,
							)
						}
					}
				}
			}
		}
	}
}

/** One question: a text field, a closed choice, or a boolean. */
@Composable
private fun OpeningQuestion(
	field: OpeningField,
	value: String,
	onValueChange: (String) -> Unit,
) {
	Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
		Row(verticalAlignment = Alignment.CenterVertically) {
			Text(
				text = field.label,
				style = MaterialTheme.typography.titleSmall,
				color = MaterialTheme.colorScheme.onSurface,
			)
			if (field.required) {
				Spacer(Modifier.width(4.dp))
				Text(
					text = stringResource(R.string.scene_opening_required),
					style = MaterialTheme.typography.labelSmall,
					color = MaterialTheme.colorScheme.primary,
				)
			}
		}
		when (OpeningFieldKind.fromOrNull(field.kind)) {
			OpeningFieldKind.Text -> OutlinedTextField(
				value = value,
				onValueChange = { onValueChange(it.take(RoleplayOpeningLimits.ANSWER_MAX)) },
				modifier = Modifier.fillMaxWidth(),
				singleLine = true,
				placeholder = {
					Text(
						text = if (field.default.isNotBlank()) field.default else field.label,
						style = MaterialTheme.typography.bodyMedium,
					)
				},
			)
			OpeningFieldKind.Choice -> Surface(
				color = MaterialTheme.colorScheme.surface,
				shape = RoundedCornerShape(8.dp),
			) {
				Column {
					field.options.forEach { option ->
						Row(
							modifier = Modifier
								.fillMaxWidth()
								.selectable(
									selected = value == option,
									onClick = { onValueChange(option) },
								)
								.padding(horizontal = 10.dp, vertical = 6.dp),
							verticalAlignment = Alignment.CenterVertically,
						) {
							RadioButton(selected = value == option, onClick = null)
							Text(
								text = option,
								style = MaterialTheme.typography.bodyMedium,
								color = MaterialTheme.colorScheme.onSurface,
								modifier = Modifier.padding(start = 6.dp),
							)
						}
					}
				}
			}
			OpeningFieldKind.Boolean -> Row(
				modifier = Modifier.fillMaxWidth(),
				verticalAlignment = Alignment.CenterVertically,
			) {
				Switch(
					checked = value == "true",
					onCheckedChange = { onValueChange(if (it) "true" else "false") },
				)
				Text(
					text = if (value == "true") {
						stringResource(R.string.scene_status_yes)
					} else {
						stringResource(R.string.scene_status_no)
					},
					style = MaterialTheme.typography.bodyMedium,
					color = MaterialTheme.colorScheme.onSurface,
					modifier = Modifier.padding(start = 10.dp),
				)
			}
			null -> Unit
		}
	}
}

/**
 * The read-only list of questions shown in the proposal preview.
 *
 * Same field metadata the real sheet renders, so the user can see what will be
 * asked before tapping Create.
 */
@Composable
internal fun OpeningSummary(opening: SceneOpening) {
	Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
		if (opening.intro.isNotBlank()) {
			Text(
				text = opening.intro,
				style = MaterialTheme.typography.bodyMedium,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
			)
		}
		opening.fields.forEach { field ->
			Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
				Text(
					text = buildString {
						append(field.label)
						if (field.required) {
							append(" · ").append(stringResource(R.string.scene_opening_required))
						}
					},
					style = MaterialTheme.typography.bodyMedium,
					color = MaterialTheme.colorScheme.onSurface,
				)
				val detail = when (OpeningFieldKind.fromOrNull(field.kind)) {
					OpeningFieldKind.Choice -> field.options.joinToString(" / ")
					OpeningFieldKind.Boolean -> stringResource(R.string.scene_status_yes) +
						" / " + stringResource(R.string.scene_status_no)
					else -> stringResource(R.string.scene_opening_text_kind)
				}
				Text(
					text = detail,
					style = MaterialTheme.typography.bodySmall,
					color = MaterialTheme.colorScheme.onSurfaceVariant,
				)
			}
		}
	}
}
