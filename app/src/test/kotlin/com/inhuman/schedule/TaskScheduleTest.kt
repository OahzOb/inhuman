package com.inhuman.schedule

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * The one thing a screen cannot prove: that "08:00 every weekday" fires on the
 * right day, at the right local time, after today's occurrence has passed, and
 * survives a DST gap without skipping a week.
 */
class TaskScheduleTest {

	private val shanghai: ZoneId = ZoneId.of("Asia/Shanghai")

	/** 2026-12-03 09:00 in Shanghai (a Thursday). */
	private val thursdayNine: Long = at(2026, 12, 3, 9, 0, shanghai)

	private fun at(
		year: Int,
		month: Int,
		day: Int,
		hour: Int,
		minute: Int,
		zone: ZoneId,
	): Long = LocalDateTime.of(year, month, day, hour, minute).atZone(zone).toInstant().toEpochMilli()

	private fun local(millis: Long, zone: ZoneId = shanghai): LocalDateTime =
		Instant.ofEpochMilli(millis).atZone(zone).toLocalDateTime()

	@Test
	fun `later today is today`() {
		val next = TaskSchedule.nextRun(thursdayNine, 10 * 60 + 30, TaskSchedule.EVERY_DAY, shanghai)
		assertEquals(at(2026, 12, 3, 10, 30, shanghai), next)
	}

	@Test
	fun `a time already passed today moves to tomorrow`() {
		val next = TaskSchedule.nextRun(thursdayNine, 8 * 60, TaskSchedule.EVERY_DAY, shanghai)
		assertEquals(at(2026, 12, 4, 8, 0, shanghai), next)
	}

	@Test
	fun `the chosen weekdays are honoured`() {
		// Thursday 09:00, Friday only: tomorrow, not today.
		val fridayOnly = TaskSchedule.maskOf(listOf(DayOfWeek.FRIDAY))
		assertEquals(
			at(2026, 12, 4, 8, 0, shanghai),
			TaskSchedule.nextRun(thursdayNine, 8 * 60, fridayOnly, shanghai),
		)
		// Monday only: the next Monday, not a day this week already past.
		val mondayOnly = TaskSchedule.maskOf(listOf(DayOfWeek.MONDAY))
		assertEquals(
			at(2026, 12, 7, 8, 0, shanghai),
			TaskSchedule.nextRun(thursdayNine, 8 * 60, mondayOnly, shanghai),
		)
	}

	@Test
	fun `no day selected never fires`() {
		assertNull(TaskSchedule.nextRun(thursdayNine, 8 * 60, 0, shanghai))
	}

	@Test
	fun `a daily task saved at the exact minute does not fire twice`() {
		val exactlyEight = at(2026, 12, 3, 8, 0, shanghai)
		val next = TaskSchedule.nextRun(exactlyEight, 8 * 60, TaskSchedule.EVERY_DAY, shanghai)
		assertEquals(at(2026, 12, 4, 8, 0, shanghai), next)
	}

	@Test
	fun `a dst gap shifts inside the same day instead of skipping the week`() {
		// New York, 2026-03-08: 02:30 does not exist. A Sunday-only 02:30 task
		// must still fire that morning (at 03:30 local), not wait a week.
		val newYork = ZoneId.of("America/New_York")
		val saturdayNoon = at(2026, 3, 7, 12, 0, newYork)
		val sundayOnly = TaskSchedule.maskOf(listOf(DayOfWeek.SUNDAY))
		val next = TaskSchedule.nextRun(saturdayNoon, 2 * 60 + 30, sundayOnly, newYork)
		assertNotNull(next)
		val fired = Instant.ofEpochMilli(next!!).atZone(newYork)
		assertEquals(2026, fired.year)
		assertEquals(3, fired.monthValue)
		assertEquals(8, fired.dayOfMonth)
		assertEquals(3, fired.hour)
		assertEquals(30, fired.minute)
	}

	@Test
	fun `a dst overlap chooses the earlier instant`() {
		// New York, 2026-11-01: 01:30 occurs twice (04:30Z and 05:30Z). A
		// 01:30 task must fire once, at the first one.
		val newYork = ZoneId.of("America/New_York")
		val before = at(2026, 11, 1, 0, 0, newYork)
		val next = TaskSchedule.nextRun(before, 60 + 30, TaskSchedule.EVERY_DAY, newYork)
		assertEquals(
			Instant.parse("2026-11-01T05:30:00Z").toEpochMilli(),
			next,
		)
	}

	@Test
	fun `mask and days round-trip monday first`() {
		val weekdays = TaskSchedule.maskOf(
			listOf(
				DayOfWeek.MONDAY,
				DayOfWeek.TUESDAY,
				DayOfWeek.WEDNESDAY,
				DayOfWeek.THURSDAY,
				DayOfWeek.FRIDAY,
			),
		)
		assertEquals(0b001_1111, weekdays)
		assertEquals(
			listOf(
				DayOfWeek.MONDAY,
				DayOfWeek.TUESDAY,
				DayOfWeek.WEDNESDAY,
				DayOfWeek.THURSDAY,
				DayOfWeek.FRIDAY,
			),
			TaskSchedule.daysOf(weekdays),
		)
	}

	@Test
	fun `description is the stored wall clock`() {
		assertEquals("08:05/MON,WED", TaskSchedule.describe(
			8 * 60 + 5,
			TaskSchedule.maskOf(listOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY)),
		))
	}

	@Test
	fun `the local reading of the next run is the chosen wall clock`() {
		val next = TaskSchedule.nextRun(thursdayNine, 23 * 60 + 59, TaskSchedule.EVERY_DAY, shanghai)!!
		assertEquals(LocalDateTime.of(2026, 12, 3, 23, 59), local(next))
	}
}
