package com.inhuman.ui.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import com.inhuman.ui.page.BenchAlertDialog as AlertDialog
import com.inhuman.ui.page.BenchOutlinedTextField
import androidx.compose.material3.ExperimentalMaterial3Api
import com.inhuman.ui.page.BenchFilterChip as FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import com.inhuman.ui.page.BenchSwitch as Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.inhuman.R
import com.inhuman.core.design.LocalWorkbenchComposition
import com.inhuman.core.design.WorkbenchComposition
import com.inhuman.core.ai.tools.ToolCatalog
import com.inhuman.core.design.WideDialog
import com.inhuman.schedule.ScheduledTaskUi
import com.inhuman.schedule.ScheduledTasks
import com.inhuman.schedule.TaskSchedule
import com.inhuman.schedule.daysLabel
import com.inhuman.schedule.lastRunLabel
import com.inhuman.schedule.minuteLabel
import com.inhuman.schedule.nextRunLabel
import com.inhuman.schedule.scheduleLabel
import com.inhuman.ui.common.FlowRowCompat
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.format.TextStyle

/**
 * Create or edit one conversation's timed run.
 *
 * The conversation is the unit of capability, so this form deliberately has no
 * assistant, model or tool picker: those are the conversation's own, edited
 * where they always are. What it does offer is the disclosure that makes the
 * schedule honest -- the exact line, the wall clock, the days, the tools a
 * timed run cannot hold, and the paid tools every run may bill.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScheduledTaskDialog(
	task: ScheduledTaskUi?,
	/** The conversation's stored selection; null is the assistant's "all". */
	tools: List<String>?,
	/** Media tools whose backend resolves; null before the first resolution. */
	configuredMediaTools: Set<String>?,
	onDismiss: () -> Unit,
	onSave: suspend (prompt: String, minuteOfDay: Int, daysMask: Int, enabled: Boolean) -> String?,
	onDelete: suspend () -> Unit,
	onRunNow: () -> Unit,
) {
	val context = LocalContext.current
	val locale = context.resources.configuration.locales[0]
	var prompt by remember(task?.id) { mutableStateOf(task?.prompt.orEmpty()) }
	var minute by remember(task?.id) { mutableIntStateOf(task?.minuteOfDay ?: 8 * 60) }
	var days by remember(task?.id) {
		mutableIntStateOf(task?.daysMask ?: TaskSchedule.EVERY_DAY)
	}
	var enabled by remember(task?.id) { mutableStateOf(task?.enabled ?: true) }
	var error by remember(task?.id) { mutableStateOf<String?>(null) }
	var busy by remember { mutableStateOf(false) }
	var showTimePicker by remember { mutableStateOf(false) }
	var confirmDelete by remember { mutableStateOf(false) }
	val scope = rememberCoroutineScope()

	val forbidden = remember(tools) { ScheduledTasks.forbiddenTools(tools) }
	val paid = remember(tools, configuredMediaTools) {
		// "All" means every ordinary tool; opt-in tools only appear when they
		// were named, which is the same shape the request builder uses. A media
		// tool with no backend is not a tool this run can call, so listing it
		// as a possible charge would be a false warning.
		val selected = tools ?: ToolCatalog.all
			.filter { !it.optIn && !it.remote }
			.map { it.name }
		ToolCatalog.all.filter { entry ->
			entry.paid && entry.name in selected &&
				(
					!entry.gatedByMediaConfig ||
						configuredMediaTools == null ||
						entry.name in configuredMediaTools
					)
		}.map { it.name }
	}
	val stored = task

	WideDialog(
		onDismissRequest = { if (!busy) onDismiss() },
		title = stringResource(R.string.schedule_dialog_title),
		confirmLabel = stringResource(R.string.schedule_save),
		onConfirm = {
			if (!busy) {
				busy = true
				scope.launch {
					val failure = onSave(prompt, minute, days, enabled)
					busy = false
					if (failure == null) onDismiss() else error = failure
				}
			}
		},
		confirmEnabled = !busy,
		dismissLabel = stringResource(R.string.schedule_cancel),
		maxBodyHeight = 520.dp,
	) {
		Column(
			modifier = Modifier.fillMaxWidth(),
			verticalArrangement = Arrangement.spacedBy(10.dp),
		) {
			Text(
				text = stringResource(R.string.schedule_warning),
				style = MaterialTheme.typography.bodySmall,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
			)

			Text(
				text = stringResource(R.string.schedule_prompt_label),
				style = MaterialTheme.typography.labelLarge,
			)
			val pageWorld = LocalWorkbenchComposition.current != WorkbenchComposition.Workbench
			if (pageWorld) {
				BenchOutlinedTextField(
					value = prompt,
					onValueChange = { if (it.length <= 2000) prompt = it },
					modifier = Modifier.fillMaxWidth(),
					minLines = 3,
					maxLines = 8,
					placeholder = { Text(stringResource(R.string.schedule_prompt_hint)) },
				)
			} else {
				TextField(
					value = prompt,
					onValueChange = { if (it.length <= 2000) prompt = it },
					modifier = Modifier.fillMaxWidth(),
					minLines = 3,
					maxLines = 8,
					placeholder = { Text(stringResource(R.string.schedule_prompt_hint)) },
				)
			}

			Row(
				modifier = Modifier.fillMaxWidth(),
				verticalAlignment = Alignment.CenterVertically,
				horizontalArrangement = Arrangement.spacedBy(12.dp),
			) {
				Text(
					text = stringResource(R.string.schedule_time_label),
					style = MaterialTheme.typography.labelLarge,
					modifier = Modifier.padding(end = 4.dp),
				)
				if (LocalWorkbenchComposition.current != WorkbenchComposition.Workbench) {
					TextButton(onClick = { showTimePicker = true }) {
						Text(minuteLabel(minute), color = MaterialTheme.colorScheme.primary)
					}
				} else {
					OutlinedButton(onClick = { showTimePicker = true }) {
						Text(minuteLabel(minute))
					}
				}
				Text(
					text = daysLabel(context, days),
					style = MaterialTheme.typography.bodyMedium,
					color = MaterialTheme.colorScheme.onSurfaceVariant,
				)
			}

			Text(
				text = stringResource(R.string.schedule_days_label),
				style = MaterialTheme.typography.labelLarge,
			)
			FlowRowCompat {
				DayOfWeek.entries.forEach { day ->
					val bit = 1 shl (day.value - 1)
					FilterChip(
						selected = (days and bit) != 0,
						onClick = { days = days xor bit },
						label = {
							Text(day.getDisplayName(TextStyle.SHORT, locale))
						},
					)
				}
			}

			Row(
				modifier = Modifier.fillMaxWidth(),
				verticalAlignment = Alignment.CenterVertically,
			) {
				Text(
					text = stringResource(R.string.schedule_enabled),
					style = MaterialTheme.typography.labelLarge,
					modifier = Modifier.weight(1f),
				)
				Switch(checked = enabled, onCheckedChange = { enabled = it })
			}

			if (forbidden.isNotEmpty()) {
				Text(
					text = stringResource(
						R.string.schedule_forbidden,
						forbidden.distinct().joinToString(", "),
					),
					style = MaterialTheme.typography.bodySmall,
					color = MaterialTheme.colorScheme.error,
				)
			}
			if (paid.isNotEmpty()) {
				Text(
					text = stringResource(R.string.schedule_paid, paid.joinToString(", ")),
					style = MaterialTheme.typography.bodySmall,
					color = MaterialTheme.colorScheme.onSurfaceVariant,
				)
			}

			if (stored != null) {
				Text(
					text = stringResource(
						R.string.schedule_next,
						nextRunLabel(context, stored.nextRunAt),
					),
					style = MaterialTheme.typography.bodySmall,
					color = MaterialTheme.colorScheme.onSurfaceVariant,
				)
				Text(
					text = scheduleLabel(context, stored.minuteOfDay, stored.daysMask),
					style = MaterialTheme.typography.bodySmall,
					color = MaterialTheme.colorScheme.onSurfaceVariant,
				)
				lastRunLabel(context, stored)?.let { line ->
					Text(
						text = line,
						style = MaterialTheme.typography.bodySmall,
						color = MaterialTheme.colorScheme.onSurfaceVariant,
					)
				}
				Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
					TextButton(
						onClick = {
							onRunNow()
							onDismiss()
						},
					) {
						Text(stringResource(R.string.schedule_run_now))
					}
					TextButton(onClick = { confirmDelete = true }) {
						Text(
							text = stringResource(R.string.schedule_delete),
							color = MaterialTheme.colorScheme.error,
						)
					}
				}
			}

			error?.let {
				Text(
					text = it,
					style = MaterialTheme.typography.bodySmall,
					color = MaterialTheme.colorScheme.error,
				)
			}

			Spacer(Modifier.height(4.dp))
		}
	}

	if (showTimePicker) {
		val state = rememberTimePickerState(
			initialHour = minute / 60,
			initialMinute = minute % 60,
			is24Hour = true,
		)
		AlertDialog(
			onDismissRequest = { showTimePicker = false },
			text = { TimePicker(state = state) },
			confirmButton = {
				TextButton(onClick = {
					minute = state.hour * 60 + state.minute
					showTimePicker = false
				}) {
					Text(stringResource(R.string.schedule_save))
				}
			},
			dismissButton = {
				TextButton(onClick = { showTimePicker = false }) {
					Text(stringResource(R.string.schedule_cancel))
				}
			},
		)
	}

	if (confirmDelete) {
		AlertDialog(
			onDismissRequest = { confirmDelete = false },
			title = { Text(stringResource(R.string.schedule_delete_title)) },
			text = { Text(stringResource(R.string.schedule_delete_body)) },
			confirmButton = {
				TextButton(onClick = {
					confirmDelete = false
					scope.launch {
						onDelete()
						onDismiss()
					}
				}) {
					Text(
						text = stringResource(R.string.schedule_delete),
						color = MaterialTheme.colorScheme.error,
					)
				}
			},
			dismissButton = {
				TextButton(onClick = { confirmDelete = false }) {
					Text(stringResource(R.string.schedule_cancel))
				}
			},
		)
	}
}
