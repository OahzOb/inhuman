package com.inhuman.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.inhuman.ui.page.BenchAlertDialog as AlertDialog
import androidx.compose.material3.MaterialTheme
import com.inhuman.ui.page.BenchOutlinedTextField as OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.inhuman.R
import com.inhuman.ui.chat.ComfyRecipeEdit

/**
 * The recipe editor: the whole JSON, in a text field.
 *
 * It offers no per-field form on purpose. A recipe is a ComfyUI graph plus
 * bindings, and the moment this app invents inputs for it, the graph a user can
 * write stops matching the graph ComfyUI exports -- which is exactly what makes
 * "export on the PC, edit on the phone" work. The field is monospace and the
 * scroll is the dialog's own, because a graph is tens of lines.
 *
 * Saving validates with the import's rules (`ComfyRecipeSource.User`), so
 * anything the import would accept, the editor accepts: the user may use any
 * node this server has. Refusals appear under the field and the text is kept.
 */
@Composable
internal fun ComfyRecipeEditorDialog(
	edit: ComfyRecipeEdit,
	onJson: (String) -> Unit,
	onSave: () -> Unit,
	onDelete: () -> Unit,
	onClose: () -> Unit,
) {
	AlertDialog(
		onDismissRequest = onClose,
		title = {
			Text(
				text = stringResource(
					if (edit.originalName == null) {
						R.string.settings_comfy_edit_new
					} else {
						R.string.settings_comfy_edit_title
					},
				),
			)
		},
		text = {
			Column(
				modifier = Modifier
					.fillMaxWidth()
					.heightIn(max = 520.dp)
					.verticalScroll(rememberScrollState()),
				verticalArrangement = Arrangement.spacedBy(8.dp),
			) {
				Text(
					text = stringResource(R.string.settings_comfy_edit_body),
					style = MaterialTheme.typography.bodySmall,
					color = MaterialTheme.colorScheme.onSurfaceVariant,
				)
				OutlinedTextField(
					value = edit.json,
					onValueChange = onJson,
					modifier = Modifier.fillMaxWidth(),
					textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
					minLines = 10,
					maxLines = 22,
					label = { Text(stringResource(R.string.settings_comfy_edit_json)) },
				)
				edit.error?.let { message ->
					Text(
						text = message,
						style = MaterialTheme.typography.bodySmall,
						color = MaterialTheme.colorScheme.error,
					)
				}
				if (edit.originalName != null) {
					TextButton(onClick = onDelete) {
						Text(
							text = stringResource(R.string.settings_comfy_delete),
							color = MaterialTheme.colorScheme.error,
						)
					}
				}
			}
		},
		confirmButton = {
			TextButton(onClick = onSave) {
				Text(stringResource(R.string.common_save))
			}
		},
		dismissButton = {
			TextButton(onClick = onClose) {
				Text(stringResource(R.string.common_cancel))
			}
		},
		containerColor = MaterialTheme.colorScheme.surface,
		titleContentColor = MaterialTheme.colorScheme.onSurface,
		textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
	)
}
