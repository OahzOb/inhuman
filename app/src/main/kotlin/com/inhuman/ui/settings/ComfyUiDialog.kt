package com.inhuman.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.inhuman.ui.page.BenchAlertDialog as AlertDialog
import androidx.compose.material3.MaterialTheme
import com.inhuman.ui.page.BenchOutlinedTextField as OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.inhuman.R
import com.inhuman.ui.chat.ComfyTemplates
import com.inhuman.ui.chat.ComfyUiState

/**
 * The ComfyUI server dialog: address, a test, and the recipe list.
 *
 * Recipes are files, not preferences, so this dialog is the only place they are
 * managed: added by pasting ComfyUI's API-format export, or written by the agent
 * (`comfy_recipe`) and listed here afterwards. Deleting is the user's gesture
 * only -- no tool removes one.
 */
@Composable
internal fun ComfyUiDialog(
	state: ComfyUiState,
	onUrl: (String) -> Unit,
	onSaveUrl: () -> Unit,
	onTest: () -> Unit,
	onPaste: (String) -> Unit,
	onImport: () -> Unit,
	onTestRecipe: (String) -> Unit,
	/** Open a built-in template and pick the server value it needs. */
	onTemplate: (String) -> Unit,
	onPickTemplate: (String) -> Unit,
	onCloseTemplate: () -> Unit,
	onEdit: (String) -> Unit,
	onEditJson: (String) -> Unit,
	onSaveEdit: () -> Unit,
	onDeleteEdit: () -> Unit,
	onCloseEdit: () -> Unit,
	onDelete: (java.io.File) -> Unit,
	/** The relay: a finished job may start a turn. Off by default. */
	reportBackground: Boolean,
	onReportBackground: (Boolean) -> Unit,
	onClose: () -> Unit,
) {
	AlertDialog(
		onDismissRequest = onClose,
		title = { Text(stringResource(R.string.settings_comfy_title)) },
		text = {
			Column(
				modifier = Modifier
					.heightIn(max = 520.dp)
					.verticalScroll(rememberScrollState()),
				verticalArrangement = Arrangement.spacedBy(10.dp),
			) {
				Text(
					text = stringResource(R.string.settings_comfy_note),
					style = MaterialTheme.typography.bodySmall,
					color = MaterialTheme.colorScheme.onSurfaceVariant,
				)
				OutlinedTextField(
					value = state.url,
					onValueChange = onUrl,
					modifier = Modifier.fillMaxWidth(),
					singleLine = true,
					label = { Text(stringResource(R.string.settings_comfy_url)) },
					placeholder = { Text(stringResource(R.string.settings_comfy_url_hint)) },
				)
				Row(
					horizontalArrangement = Arrangement.spacedBy(8.dp),
					verticalAlignment = Alignment.CenterVertically,
				) {
					TextButton(onClick = onSaveUrl) {
						Text(stringResource(R.string.settings_comfy_save))
					}
					TextButton(onClick = onTest) {
						Text(stringResource(R.string.settings_comfy_test))
					}
				}
				state.status?.let { status ->
					Text(
						text = status,
						style = MaterialTheme.typography.bodySmall,
						color = if (state.statusIsError) {
							MaterialTheme.colorScheme.error
						} else {
							MaterialTheme.colorScheme.primary
						},
					)
				}

				// The relay for background jobs. Off by default and it says what it
				// costs: with it on, a finished render spends a request the user did
				// not type; with it off, the completion is only a notification.
				Row(
					verticalAlignment = Alignment.CenterVertically,
					horizontalArrangement = Arrangement.spacedBy(10.dp),
				) {
					Column(modifier = Modifier.weight(1f)) {
						Text(
							text = stringResource(R.string.settings_comfy_report_title),
							style = MaterialTheme.typography.labelLarge,
						)
						Text(
							text = stringResource(R.string.settings_comfy_report_body),
							style = MaterialTheme.typography.bodySmall,
							color = MaterialTheme.colorScheme.onSurfaceVariant,
						)
					}
					Switch(checked = reportBackground, onCheckedChange = onReportBackground)
				}

				Text(
					text = stringResource(R.string.settings_comfy_recipes),
					style = MaterialTheme.typography.labelLarge,
					color = MaterialTheme.colorScheme.onSurfaceVariant,
				)
				if (state.recipes.isEmpty()) {
					Text(
						text = stringResource(R.string.settings_comfy_no_recipes),
						style = MaterialTheme.typography.bodySmall,
						color = MaterialTheme.colorScheme.onSurfaceVariant,
					)
				} else {
					state.recipes.forEach { recipe ->
						Row(
							modifier = Modifier.fillMaxWidth(),
							horizontalArrangement = Arrangement.SpaceBetween,
							verticalAlignment = Alignment.CenterVertically,
						) {
							Column(
								modifier = Modifier
									.weight(1f)
									.clickable { onEdit(recipe.name) },
							) {
								Text(
									text = recipe.name,
									style = MaterialTheme.typography.bodyMedium,
									color = MaterialTheme.colorScheme.onSurface,
								)
								Text(
									text = recipe.problem
										?: stringResource(
											R.string.settings_comfy_nodes,
											recipe.nodes,
										) + " · " + recipe.classes.take(3).joinToString(", ") +
										if (recipe.classes.size > 3) "…" else "",
									style = MaterialTheme.typography.labelSmall,
									color = if (recipe.problem != null) {
										MaterialTheme.colorScheme.error
									} else {
										MaterialTheme.colorScheme.onSurfaceVariant
									},
								)
							}
							TextButton(
								onClick = { onTestRecipe(recipe.name) },
								enabled = recipe.problem == null,
							) {
								Text(stringResource(R.string.settings_comfy_test))
							}
							TextButton(onClick = { onDelete(recipe.file) }) {
								Text(
									text = stringResource(R.string.settings_comfy_delete),
									color = MaterialTheme.colorScheme.error,
								)
							}
						}
					}
				}

				// Built-in templates: a shape with one blank the server answers.
				// Writing one produces an ordinary recipe, so nothing here is a
				// special kind the editor or the agent cannot see.
				Text(
					text = stringResource(R.string.settings_comfy_templates),
					style = MaterialTheme.typography.labelLarge,
					color = MaterialTheme.colorScheme.onSurfaceVariant,
				)
				ComfyTemplates.all.forEach { template ->
					Column(
						modifier = Modifier
							.fillMaxWidth()
							.clickable { onTemplate(template.id) }
							.padding(vertical = 4.dp),
					) {
						Text(
							text = template.label,
							style = MaterialTheme.typography.bodyMedium,
							color = MaterialTheme.colorScheme.tertiary,
						)
						Text(
							text = template.summary,
							style = MaterialTheme.typography.labelSmall,
							color = MaterialTheme.colorScheme.onSurfaceVariant,
						)
					}
				}

				OutlinedTextField(
					value = state.paste,
					onValueChange = onPaste,
					modifier = Modifier.fillMaxWidth(),
					minLines = 3,
					label = { Text(stringResource(R.string.settings_comfy_paste)) },
				)
				TextButton(onClick = onImport) {
					Text(stringResource(R.string.settings_comfy_import))
				}
			}
		},
		confirmButton = {
			TextButton(onClick = onClose) {
				Text(stringResource(R.string.common_cancel))
			}
		},
		containerColor = MaterialTheme.colorScheme.surface,
		titleContentColor = MaterialTheme.colorScheme.onSurface,
		textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
	)

	state.template?.let { template ->
		AlertDialog(
			onDismissRequest = onCloseTemplate,
			title = { Text(template.label) },
			text = {
				Column(
					modifier = Modifier
						.fillMaxWidth()
						.heightIn(max = 320.dp)
						.verticalScroll(rememberScrollState()),
				) {
					Text(
						text = stringResource(R.string.settings_comfy_template_pick),
						style = MaterialTheme.typography.bodySmall,
						color = MaterialTheme.colorScheme.onSurfaceVariant,
					)
					template.entries.forEach { entry ->
						Text(
							text = entry,
							style = MaterialTheme.typography.bodyMedium,
							color = MaterialTheme.colorScheme.onSurface,
							fontFamily = FontFamily.Monospace,
							modifier = Modifier
								.fillMaxWidth()
								.clickable { onPickTemplate(entry) }
								.padding(vertical = 8.dp),
						)
					}
				}
			},
			confirmButton = {
				TextButton(onClick = onCloseTemplate) {
					Text(stringResource(R.string.common_cancel))
				}
			},
			containerColor = MaterialTheme.colorScheme.surface,
			titleContentColor = MaterialTheme.colorScheme.onSurface,
			textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
		)
	}

	state.editing?.let { editing ->
		ComfyRecipeEditorDialog(
			edit = editing,
			onJson = onEditJson,
			onSave = onSaveEdit,
			onDelete = onDeleteEdit,
			onClose = onCloseEdit,
		)
	}
}
