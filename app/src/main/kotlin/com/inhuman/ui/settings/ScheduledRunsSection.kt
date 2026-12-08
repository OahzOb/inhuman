package com.inhuman.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import com.inhuman.ui.page.BenchAlertDialog as AlertDialog
import androidx.compose.material3.MaterialTheme
import com.inhuman.ui.page.BenchSwitch as Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.inhuman.R
import com.inhuman.core.design.Hairline
import com.inhuman.core.design.Layout
import com.inhuman.schedule.lastRunLabel
import com.inhuman.schedule.nextRunLabel
import com.inhuman.schedule.scheduleLabel
import com.inhuman.ui.chat.ScheduledTaskRow

/**
 * Settings -> Scheduled runs: every timed conversation, in one list.
 *
 * Read-only about capabilities: a row can be paused, run once or removed, but
 * its assistant, model and tools are edited in the conversation itself. The
 * screen says where to create one, because creating a schedule from here would
 * need a second assistant and tool picker -- and a second picker is how the
 * capability the run uses would drift from the conversation's.
 */
@Composable
fun ScheduledRunsSection(
	rows: List<ScheduledTaskRow>,
	onSetEnabled: (taskId: String, enabled: Boolean) -> Unit,
	onDelete: (taskId: String) -> Unit,
	onRunNow: (taskId: String) -> Unit,
	onOpen: (conversationId: String) -> Unit,
) {
	val context = LocalContext.current
	var pendingDelete by remember { mutableStateOf<String?>(null) }

	Column(
		modifier = Modifier
			.widthIn(max = Layout.ReadableMeasure)
			.fillMaxWidth(),
		verticalArrangement = Arrangement.spacedBy(Layout.Space.BetweenCollapsed),
	) {
		Text(
			text = stringResource(R.string.settings_schedule_body),
			style = MaterialTheme.typography.bodySmall,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
		)
		if (rows.isEmpty()) {
			Text(
				text = stringResource(R.string.settings_schedule_empty),
				style = MaterialTheme.typography.bodyMedium,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
			)
			return@Column
		}

		rows.forEach { row ->
			Hairline()
			Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
				Row(verticalAlignment = Alignment.CenterVertically) {
					Column(modifier = Modifier.weight(1f)) {
						Text(
							text = row.title,
							style = MaterialTheme.typography.titleSmall,
							maxLines = 1,
						)
						Text(
							text = scheduleLabel(
								context,
								row.task.minuteOfDay,
								row.task.daysMask,
							),
							style = MaterialTheme.typography.bodySmall,
							color = MaterialTheme.colorScheme.onSurfaceVariant,
						)
						Text(
							text = if (row.task.enabled) {
								stringResource(
									R.string.settings_schedule_next,
									nextRunLabel(context, row.task.nextRunAt),
								)
							} else {
								stringResource(R.string.schedule_menu_detail_paused)
							},
							style = MaterialTheme.typography.bodySmall,
							color = MaterialTheme.colorScheme.onSurfaceVariant,
						)
						lastRunLabel(context, row.task)?.let { line ->
							Text(
								text = line,
								style = MaterialTheme.typography.bodySmall,
								color = MaterialTheme.colorScheme.onSurfaceVariant,
							)
						} ?: Text(
							text = stringResource(R.string.settings_schedule_never),
							style = MaterialTheme.typography.bodySmall,
							color = MaterialTheme.colorScheme.onSurfaceVariant,
						)
					}
					Switch(
						checked = row.task.enabled,
						onCheckedChange = { onSetEnabled(row.id, it) },
					)
				}
				Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
					TextButton(onClick = { onOpen(row.conversationId) }) {
						Text(stringResource(R.string.settings_schedule_open))
					}
					TextButton(onClick = { onRunNow(row.id) }) {
						Text(stringResource(R.string.settings_schedule_run_now))
					}
					TextButton(onClick = { pendingDelete = row.id }) {
						Text(
							text = stringResource(R.string.settings_schedule_delete),
							color = MaterialTheme.colorScheme.error,
						)
					}
				}
			}
		}
	}

	val deleting = pendingDelete
	if (deleting != null) {
		AlertDialog(
			onDismissRequest = { pendingDelete = null },
			title = { Text(stringResource(R.string.schedule_delete_title)) },
			text = { Text(stringResource(R.string.schedule_delete_body)) },
			confirmButton = {
				TextButton(onClick = {
					pendingDelete = null
					onDelete(deleting)
				}) {
					Text(
						text = stringResource(R.string.schedule_delete),
						color = MaterialTheme.colorScheme.error,
					)
				}
			},
			dismissButton = {
				TextButton(onClick = { pendingDelete = null }) {
					Text(stringResource(R.string.schedule_cancel))
				}
			},
		)
	}
}
