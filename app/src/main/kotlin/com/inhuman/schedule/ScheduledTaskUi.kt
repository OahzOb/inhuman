package com.inhuman.schedule

import android.content.Context
import com.inhuman.R
import com.inhuman.core.data.db.ScheduledRunStatus
import com.inhuman.core.data.db.ScheduledTaskEntity
import java.text.DateFormat
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Date

/**
 * What the chat menu and the settings list render.
 *
 * The row keeps the stored wall clock, not a formatted string: the label is
 * built here with the app's own locale, so changing the app language relabels
 * an existing task rather than leaving the language it was created in.
 */
data class ScheduledTaskUi(
	val id: String,
	val prompt: String,
	val minuteOfDay: Int,
	val daysMask: Int,
	val enabled: Boolean,
	val nextRunAt: Long?,
	val lastRunAt: Long?,
	val lastStatus: String,
	val lastDetail: String,
)

fun ScheduledTaskEntity.toUi(): ScheduledTaskUi = ScheduledTaskUi(
	id = id,
	prompt = prompt,
	minuteOfDay = minuteOfDay,
	daysMask = daysMask,
	enabled = enabled,
	nextRunAt = nextRunAt,
	lastRunAt = lastRunAt,
	lastStatus = lastStatus,
	lastDetail = lastDetail,
)

/** `08:05` — the stored minute, as a clock reading. */
fun minuteLabel(minuteOfDay: Int): String {
	val minute = minuteOfDay.coerceIn(0, 24 * 60 - 1)
	return "%02d:%02d".format(minute / 60, minute % 60)
}

/** "Every day" or the short weekday names, in the app's locale. */
fun daysLabel(context: Context, daysMask: Int): String {
	if ((daysMask and TaskSchedule.EVERY_DAY) == TaskSchedule.EVERY_DAY) {
		return context.getString(R.string.schedule_every_day)
	}
	val locale = context.resources.configuration.locales[0]
	return DayOfWeek.entries
		.filter { bit -> (daysMask and (1 shl (bit.value - 1))) != 0 }
		.joinToString(context.getString(R.string.schedule_days_separator)) {
			it.getDisplayName(TextStyle.SHORT, locale)
		}
}

/** "Every day 08:00" — the schedule line, without a date. */
fun scheduleLabel(context: Context, minuteOfDay: Int, daysMask: Int): String =
	"${daysLabel(context, daysMask)} ${minuteLabel(minuteOfDay)}"

/** The next occurrence in the app's short date and time format. */
fun nextRunLabel(context: Context, millis: Long?): String {
	if (millis == null) return context.getString(R.string.schedule_never)
	val locale = context.resources.configuration.locales[0]
	return DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, locale)
		.format(Date(millis))
}

/** The one-line "last run" summary; the detail is the stored reason or empty. */
fun lastRunLabel(context: Context, task: ScheduledTaskUi): String? {
	if (task.lastRunAt == null) return null
	return when (task.lastStatus) {
		ScheduledRunStatus.OK -> context.getString(R.string.schedule_last_ok)
		ScheduledRunStatus.FAILED ->
			context.getString(R.string.schedule_last_failed, task.lastDetail)
		ScheduledRunStatus.SKIPPED ->
			context.getString(R.string.schedule_last_skipped, task.lastDetail)
		else -> null
	}
}
