package com.inhuman.schedule

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * When a timed conversation runs next.
 *
 * Pure, so the one question that cannot be checked by looking at the screen --
 * "does this fire on the day I chose, at the time I chose, after today's has
 * already passed?" -- is a unit test. The wall-clock fields are stored, not the
 * instant: "08:00" means eight in the morning wherever the phone is, and the
 * next occurrence is recomputed on every launch, save and finished run.
 *
 * Deliberately no RRULE, no interval and no seconds. A timed chat run that
 * fires twice because the arithmetic was clever is worse than one that fires a
 * few minutes late because WorkManager is inexact.
 */
object TaskSchedule {

	/** Monday through Sunday, the default for a new task. */
	const val EVERY_DAY: Int = 0b111_1111

	/** Monday through Friday. */
	const val WEEKDAYS: Int = 0b001_1111

	/**
	 * The next instant strictly after [nowMillis], or null when no day is
	 * selected.
	 *
	 * A time that has already passed today moves to the next selected day
	 * rather than to "now": saving a task at 09:00 for 08:00 must not run it
	 * immediately as a surprise. A DST gap (02:30 on a spring-forward morning)
	 * is resolved by the platform's zone rules, which shift the candidate
	 * forward inside the same day; a DST overlap picks the earlier of the two
	 * instants, which is what a person means by "half past two".
	 */
	fun nextRun(
		nowMillis: Long,
		minuteOfDay: Int,
		daysMask: Int,
		zone: ZoneId = ZoneId.systemDefault(),
	): Long? {
		if ((daysMask and EVERY_DAY) == 0) return null
		val minute = minuteOfDay.coerceIn(0, 24 * 60 - 1)
		val time = LocalTime.of(minute / 60, minute % 60)
		val now = Instant.ofEpochMilli(nowMillis).atZone(zone)
		for (offset in 0..7) {
			val date = now.toLocalDate().plusDays(offset.toLong())
			if (!occursOn(daysMask, date)) continue
			val candidate = ZonedDateTime.of(date, time, zone).toInstant().toEpochMilli()
			if (candidate > nowMillis) return candidate
		}
		return null
	}

	/** Whether [date]'s weekday is in [daysMask] (bit 0 = Monday). */
	fun occursOn(daysMask: Int, date: LocalDate): Boolean {
		val bit = 1 shl (date.dayOfWeek.value - 1)
		return (daysMask and bit) != 0
	}

	/** The mask for a set of weekdays; the UI's seven chips build this. */
	fun maskOf(days: Iterable<DayOfWeek>): Int =
		days.fold(0) { mask, day -> mask or (1 shl (day.value - 1)) }

	/** The weekdays a mask names, Monday first. */
	fun daysOf(daysMask: Int): List<DayOfWeek> =
		DayOfWeek.entries.filter { occursOn(daysMask, LocalDate.of(2024, 1, 1).with(it)) }

	/** A stable, human-readable key for tests and diagnostics (not UI copy). */
	fun describe(minuteOfDay: Int, daysMask: Int): String {
		val minute = minuteOfDay.coerceIn(0, 24 * 60 - 1)
		val time = "%02d:%02d".format(minute / 60, minute % 60)
		val days = daysOf(daysMask).joinToString(",") { it.name.take(3) }
		return "$time/$days"
	}
}
