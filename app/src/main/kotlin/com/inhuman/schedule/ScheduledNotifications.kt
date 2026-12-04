package com.inhuman.schedule

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import androidx.core.app.NotificationCompat
import androidx.work.ForegroundInfo
import com.inhuman.R
import com.inhuman.TurnNotifications

/**
 * The two notifications a timed run can post.
 *
 * Its own channels, not the chat turn's: a user who wants the app to run a
 * task at 08:00 may still not want a chat notification there, and Android's
 * per-channel switch is the only honest way to express that. The progress
 * channel is silent (the run is doing what it was scheduled to do); the
 * completion channel is the one that says "read this later".
 *
 * Nothing here is posted while the app is in the foreground: the home row and
 * the conversation itself carry the same fact, and the existing completion
 * notification follows the same rule.
 */
object ScheduledNotifications {

	const val CHANNEL_PROGRESS = "schedule_progress"
	const val CHANNEL_DONE = "schedule_done"

	private const val PROGRESS_ID = 71

	fun ensureChannels(context: Context) {
		val manager = context.getSystemService(NotificationManager::class.java) ?: return
		manager.createNotificationChannel(
			NotificationChannel(
				CHANNEL_PROGRESS,
				context.getString(R.string.schedule_channel_progress),
				NotificationManager.IMPORTANCE_LOW,
			).apply {
				description = context.getString(R.string.schedule_channel_progress_description)
				setShowBadge(false)
			},
		)
		manager.createNotificationChannel(
			NotificationChannel(
				CHANNEL_DONE,
				context.getString(R.string.schedule_channel_done),
				NotificationManager.IMPORTANCE_DEFAULT,
			).apply {
				description = context.getString(R.string.schedule_channel_done_description)
				setShowBadge(true)
			},
		)
	}

	/**
	 * What the foreground worker shows while the turn runs.
	 *
	 * The service type must be named explicitly on API 34+: a `dataSync`
	 * foreground service without its type throws at start, and the notification
	 * is the only thing keeping a multi-minute network turn alive in the
	 * background.
	 */
	fun progress(context: Context, conversationId: String, title: String): ForegroundInfo =
		ForegroundInfo(
			PROGRESS_ID,
			progressNotification(context, conversationId, title),
			ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
		)

	/**
	 * The same notice without a foreground service.
	 *
	 * Android 12+ refuses `startForegroundService` from a background app in
	 * many states, and a WorkManager job does not exempt it. The run itself
	 * still executes in the job's execution window -- that is what WorkManager
	 * schedules -- so the honest fallback is the notice, not a failed run. The
	 * notice is cancelled when the run ends; if the system kills the process
	 * instead, the stale notice is cleared by the next run and the completion
	 * path reports the interruption.
	 */
	fun postProgress(context: Context, conversationId: String, title: String) {
		ensureChannels(context)
		val manager = context.getSystemService(NotificationManager::class.java) ?: return
		manager.notify(PROGRESS_ID, progressNotification(context, conversationId, title))
	}

	fun clearProgress(context: Context) {
		context.getSystemService(NotificationManager::class.java)?.cancel(PROGRESS_ID)
	}

	private fun progressNotification(
		context: Context,
		conversationId: String,
		title: String,
	): Notification {
		ensureChannels(context)
		return NotificationCompat.Builder(context, CHANNEL_PROGRESS)
			.setSmallIcon(R.drawable.ic_stat_turn)
			.setContentTitle(context.getString(R.string.schedule_notif_running_title))
			.setContentText(title)
			.setContentIntent(TurnNotifications.openIntent(context, conversationId))
			.setOngoing(true)
			.setOnlyAlertOnce(true)
			.setSilent(true)
			.setCategory(NotificationCompat.CATEGORY_SERVICE)
			.setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
			.build()
	}

	/** How a run ended, for the notification's title. */
	enum class Outcome { OK, FAILED, SKIPPED }

	/** A finished, failed or deliberately skipped run, or nothing when watched. */
	fun finished(
		context: Context,
		conversationId: String,
		title: String,
		outcome: Outcome,
		body: String,
	) {
		if (TurnNotifications.isAppForeground(context)) return
		ensureChannels(context)
		val titleRes = when (outcome) {
			Outcome.OK -> R.string.schedule_notif_done_title
			Outcome.FAILED -> R.string.schedule_notif_failed_title
			Outcome.SKIPPED -> R.string.schedule_notif_skipped_title
		}
		val notification = NotificationCompat.Builder(context, CHANNEL_DONE)
			.setSmallIcon(R.drawable.ic_stat_turn)
			.setContentTitle(context.getString(titleRes, title))
			.setContentText(body)
			.setStyle(NotificationCompat.BigTextStyle().bigText(body))
			.setContentIntent(TurnNotifications.openIntent(context, conversationId))
			.setAutoCancel(true)
			.setCategory(NotificationCompat.CATEGORY_REMINDER)
			.setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
			.build()
		val manager = context.getSystemService(NotificationManager::class.java) ?: return
		manager.notify(doneId(conversationId), notification)
	}

	private fun doneId(conversationId: String): Int =
		7200 + (conversationId.hashCode() and 0x7fffffff) % 100_000
}
