package com.inhuman.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.inhuman.AppCapabilities
import com.inhuman.R
import com.inhuman.core.design.Eyebrow
import com.inhuman.core.design.Hairline
import com.inhuman.ui.chat.audio.OfflineAsr
import com.inhuman.ui.chat.audio.OfflineAsrStatus
import com.inhuman.ui.chat.audio.PackInstallResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings row for the optional on-device recognition pack.
 *
 * Self-contained on purpose: the pack is a file the user imports and can remove,
 * not saved configuration, so its state belongs to this row rather than to the
 * settings view model. Importing and verifying 26 MB happens on the IO
 * dispatcher; the row itself only holds "working" and the outcome message.
 *
 * The status text is the disclosure: without the pack the transcription tool is
 * absent from every picker, and this row is where the user learns why and
 * what to do about it.
 */
@Composable
fun OfflineAsrSection() {
	val context = LocalContext.current
	val scope = rememberCoroutineScope()
	var status by remember { mutableStateOf<OfflineAsrStatus?>(null) }
	var working by remember { mutableStateOf(false) }
	var message by remember { mutableStateOf<String?>(null) }
	var messageIsError by remember { mutableStateOf(false) }

	LaunchedEffect(Unit) {
		status = withContext(Dispatchers.IO) { OfflineAsr.status(context) }
	}

	val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
		if (uri == null) return@rememberLauncherForActivityResult
		working = true
		message = null
		scope.launch {
			val outcome = withContext(Dispatchers.IO) {
				val stream = runCatching { context.contentResolver.openInputStream(uri) }.getOrNull()
				if (stream == null) {
					PackInstallResult.Refused(context.getString(R.string.settings_offline_asr_open_failed))
				} else {
					stream.use { OfflineAsr.install(context, it) }
				}
			}
			AppCapabilities.recordOfflineAsr(OfflineAsr.installed(context))
			status = withContext(Dispatchers.IO) { OfflineAsr.status(context) }
			working = false
			messageIsError = outcome is PackInstallResult.Refused
			message = when (outcome) {
				is PackInstallResult.Installed -> context.getString(
					R.string.settings_offline_asr_installed,
					sizeLabel(outcome.bytes),
				)

				is PackInstallResult.Refused -> outcome.reason
			}
		}
	}

	Hairline(Modifier.padding(vertical = 10.dp))
	Eyebrow(stringResource(R.string.settings_offline_asr_title))
	Text(
		text = stringResource(R.string.settings_offline_asr_body),
		style = MaterialTheme.typography.bodySmall,
		color = MaterialTheme.colorScheme.onSurfaceVariant,
	)
	val current = status
	if (current != null) {
		val ready = current == OfflineAsrStatus.Ready
		Text(
			text = when (current) {
				OfflineAsrStatus.Ready -> stringResource(
					R.string.settings_offline_asr_status_ready,
					sizeLabel(OfflineAsr.pack.totalBytes),
				)

				OfflineAsrStatus.PackMissing -> stringResource(R.string.settings_offline_asr_status_missing)
				OfflineAsrStatus.RuntimeMissing ->
					stringResource(R.string.settings_offline_asr_status_runtime_missing)

				is OfflineAsrStatus.PackDamaged -> stringResource(
					R.string.settings_offline_asr_status_damaged,
					current.reason,
				)
			},
			style = MaterialTheme.typography.titleSmall,
			color = if (ready) {
				MaterialTheme.colorScheme.onBackground
			} else {
				MaterialTheme.colorScheme.onSurfaceVariant
			},
		)
	}
	Row(
		modifier = Modifier
			.fillMaxWidth()
			.padding(top = 6.dp),
		horizontalArrangement = Arrangement.spacedBy(8.dp),
	) {
		val canImport = status != OfflineAsrStatus.RuntimeMissing && !working
		Button(
			onClick = { picker.launch(arrayOf("application/zip", "application/octet-stream")) },
			enabled = canImport,
			shape = MaterialTheme.shapes.small,
		) { Text(stringResource(R.string.settings_offline_asr_import)) }
		if (status == OfflineAsrStatus.Ready && !working) {
			OutlinedButton(
				onClick = {
					scope.launch {
						withContext(Dispatchers.IO) { OfflineAsr.remove(context) }
						AppCapabilities.recordOfflineAsr(false)
						status = withContext(Dispatchers.IO) { OfflineAsr.status(context) }
						messageIsError = false
						message = null
					}
				},
				shape = MaterialTheme.shapes.small,
			) { Text(stringResource(R.string.settings_offline_asr_remove)) }
		}
	}
	if (working) {
		Text(
			text = stringResource(R.string.settings_offline_asr_working),
			style = MaterialTheme.typography.labelSmall,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
		)
	}
	message?.let { text ->
		Text(
			text = text,
			style = MaterialTheme.typography.labelSmall,
			color = if (messageIsError) {
				MaterialTheme.colorScheme.error
			} else {
				MaterialTheme.colorScheme.primary
			},
		)
	}
}

private fun sizeLabel(bytes: Long): String = "%.1f MB".format(bytes / 1024.0 / 1024.0)
