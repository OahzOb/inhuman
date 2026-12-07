package com.inhuman.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.inhuman.R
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
	onEdit: (String) -> Unit,
	onEditJson: (String) -> Unit,
	onSaveEdit: () -> Unit,
	onDeleteEdit: () -> Unit,
	onCloseEdit: () -> Unit,
	onDelete: (java.io.File) -> Unit,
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
