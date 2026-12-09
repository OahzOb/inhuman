package com.inhuman

import android.app.ActivityManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Process
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What one chat turn should show in the notification area. */
data class TurnStatus(
	val conversationId: String,
	val title: String,
	val phase: String,
	val startedAt: Long,
	val streaming: Boolean,
	val preview: String? = null,
	val failed: Boolean = false,
	/** A tool call or SSH consent is waiting; the notification offers Review. */
	val awaitingApproval: Boolean = false,
)

/**
 * Process-wide state for the turn notifications.
 *
 * The view models do not know about Android notifications; they report a
 * [TurnStatus] and MainActivity hands it here. The service reads [snapshot] and
 * renders one notification per active turn, with a summary when several turns
 * run at once.
 */
object TurnNotifications {
	const val CHANNEL_PROGRESS = "turn_progress"
	const val CHANNEL_COMPLETE = "turn_complete"
	const val ACTION_REFRESH = "com.inhuman.action.REFRESH_TURNS"
	const val ACTION_STOP = "com.inhuman.action.STOP_TURN"
	const val ACTION_STOP_ALL = "com.inhuman.action.STOP_ALL_TURNS"
	const val EXTRA_CONVERSATION_ID = "com.inhuman.extra.CONVERSATION_ID"
	const val EXTRA_TITLE = "com.inhuman.extra.TITLE"
	const val SUMMARY_ID = 41
	const val SUMMARY_COMPLETE_ID = 42

	private val active = LinkedHashMap<String, TurnStatus>()
	private val stops = mutableMapOf<String, () -> Unit>()

	/**
	 * Completed conversations whose "reply ready" notification is still posted.
	 *
	 * Kept so a summary can name them and so opening one conversation cancels
	 * exactly its own notification. Insertion order is the order they finished:
	 * the summary opens the newest one.
	 */
	private val completions = LinkedHashMap<String, TurnStatus>()

	private val _running = MutableStateFlow<List<TurnStatus>>(emptyList())

	/**
	 * The turns running right now, in start order.
	 *
	 * The home list renders this, so "which conversations are generating a reply"
	 * is the same fact the foreground service draws -- one registry, no second
	 * copy that can disagree. It is process memory on purpose: a turn cannot
	 * outlive the process that is running it, and after a restart nothing is
	 * generating.
	 */
	val running: StateFlow<List<TurnStatus>> = _running.asStateFlow()

	/** Called by the chat view model while a turn is running. */
	fun registerStop(conversationId: String, stop: () -> Unit) {
		synchronized(stops) { stops[conversationId] = stop }
	}

	fun clearStop(conversationId: String) {
		synchronized(stops) { stops.remove(conversationId) }
	}

	/** Called by the service's Stop action. */
	fun stopTurn(conversationId: String) {
		val action = synchronized(stops) { stops[conversationId] }
		action?.invoke()
	}

	fun stopAll() {
		val actions = synchronized(stops) { stops.values.toList() }
		actions.forEach { it() }
	}

	fun snapshot(): List<TurnStatus> = synchronized(active) { active.values.toList() }

	/**
	 * Apply a view-model status and update the foreground service.
	 *
	 * `streaming=false` is only meaningful when a turn was active; the initial
	 * idle state from a newly-created view model must not emit a completion.
	 */
	fun update(context: Context, status: TurnStatus) {
		ensureChannels(context)
		if (status.streaming) {
			synchronized(active) { active[status.conversationId] = status }
			publishRunning()
			runCatching {
				ContextCompat.startForegroundService(
					context,
					Intent(context, TurnForegroundService::class.java).setAction(ACTION_REFRESH),
				)
			}
			return
		}

		val previous = synchronized(active) { active.remove(status.conversationId) }
		publishRunning()
		if (previous == null) return
		if (snapshot().isNotEmpty()) {
			runCatching {
				ContextCompat.startForegroundService(
					context,
					Intent(context, TurnForegroundService::class.java).setAction(ACTION_REFRESH),
				)
			}
		} else {
			context.stopService(Intent(context, TurnForegroundService::class.java))
		}
		if (!isAppForeground(context)) postCompletion(context, status)
	}

	/** The home list's view of [active], published after every change. */
	private fun publishRunning() {
		_running.value = snapshot()
	}

	/**
	 * A reply finished while the app was not in front: say so, and keep saying
	 * so until the conversation is opened.
	 *
	 * The notification is the notification-area twin of the home row's unseen
	 * marker; [dismissCompletion] is called by the chat view model on the same
	 * "conversation is now visible" edge that clears that marker, so the two
	 * cannot disagree for long.
	 */
	/**
	 * Tell the user a background render finished.
	 *
	 * Deliberately separate from the turn-completion machinery above: that map
	 * belongs to turns, and a background job is not one. This posts one plain
	 * notification that opens the conversation. Nothing is read back into the
	 * transcript and **no request is made** -- the render was already paid for by
	 * the submit; only a fired turn would cost more.
	 */
	fun notifyBackgroundJob(
		context: Context,
		conversationId: String,
		title: String,
		body: String,
	) {
		ensureChannels(context)
		val manager = context.getSystemService(NotificationManager::class.java) ?: return
		val notification = NotificationCompat.Builder(context, CHANNEL_COMPLETE)
			.setSmallIcon(R.drawable.ic_stat_turn)
			.setContentTitle(title)
			.setContentText(body)
			.setStyle(NotificationCompat.BigTextStyle().bigText(body))
			.setContentIntent(openIntent(context, conversationId))
			.setAutoCancel(true)
			.setOnlyAlertOnce(true)
			.setCategory(NotificationCompat.CATEGORY_STATUS)
			.build()
		manager.notify(("bg:$conversationId:$title").hashCode(), notification)
	}
	private fun postCompletion(context: Context, status: TurnStatus) {
		val manager = context.getSystemService(NotificationManager::class.java) ?: return
		val open = openIntent(context, status.conversationId)
		val text = status.preview?.let(::plainPreview)?.takeIf { it.isNotBlank() }
			?: if (status.failed) {
				context.getString(R.string.notif_failed_body)
			} else {
				context.getString(R.string.notif_ready_body)
			}
		val public = NotificationCompat.Builder(context, CHANNEL_COMPLETE)
			.setSmallIcon(R.drawable.ic_stat_turn)
			.setContentTitle(context.getString(R.string.notif_reply_ready))
			.setContentText(context.getString(R.string.notif_open_to_read))
			.build()
		val notification = NotificationCompat.Builder(context, CHANNEL_COMPLETE)
			.setSmallIcon(R.drawable.ic_stat_turn)
			.setContentTitle(
				if (status.failed) {
					context.getString(R.string.notif_reply_failed)
				} else {
					status.title
				},
			)
			.setContentText(text)
			.setStyle(NotificationCompat.BigTextStyle().bigText(text))
			.setContentIntent(open)
			.setAutoCancel(true)
			.setOnlyAlertOnce(true)
			.setCategory(NotificationCompat.CATEGORY_MESSAGE)
			.setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
			.setGroup(GROUP_COMPLETE)
			.setPublicVersion(public)
			.build()
		manager.notify(completionId(status.conversationId), notification)
		synchronized(completions) {
			// Reinsert so the map's order stays "newest finished last", which is
			// what the summary opens.
			completions.remove(status.conversationId)
			completions[status.conversationId] = status
		}
		refreshCompletionSummary(context)
	}

	/**
	 * Cancel one conversation's "reply ready" notification because it is now open.
	 *
	 * Safe when there is nothing posted: cancel is a no-op and the summary is
	 * recomputed from what is left.
	 */
	fun dismissCompletion(context: Context, conversationId: String) {
		val manager = context.getSystemService(NotificationManager::class.java) ?: return
		val removed = synchronized(completions) { completions.remove(conversationId) != null }
		manager.cancel(completionId(conversationId))
		// The summary is always cleared, even when nothing was in the map: after
		// a process restart the posted summary outlives the map that described
		// it, and it must not be left behind with no conversation to open.
		manager.cancel(SUMMARY_COMPLETE_ID)
		// Only a removal that changed the set may re-post it; opening a
		// conversation with no notice must not repost a summary for other
		// conversations' notices.
		if (removed) refreshCompletionSummary(context)
	}

	/**
	 * One summary when several replies are waiting.
	 *
	 * A single finished reply is its own notification; from two up, the shade
	 * gets a grouped summary so "three replies ready" is one line instead of
	 * three that each have to be read to find out. The children stay, because
	 * each has its own tap target.
	 */
	private fun refreshCompletionSummary(context: Context) {
		val manager = context.getSystemService(NotificationManager::class.java) ?: return
		val finished = synchronized(completions) { completions.values.toList() }
		if (finished.size < 2) {
			manager.cancel(SUMMARY_COMPLETE_ID)
			return
		}
		val latest = finished.last()
		val inbox = NotificationCompat.InboxStyle()
			.setBigContentTitle(context.getString(R.string.notif_replies_ready, finished.size))
		finished.take(5).forEach { status ->
			val state = if (status.failed) {
				context.getString(R.string.notif_reply_failed)
			} else {
				context.getString(R.string.notif_reply_ready)
			}
			inbox.addLine(
				"${status.title.ifBlank { context.getString(R.string.notif_conversation) }} · $state",
			)
		}
		val public = NotificationCompat.Builder(context, CHANNEL_COMPLETE)
			.setSmallIcon(R.drawable.ic_stat_turn)
			.setContentTitle(context.getString(R.string.notif_replies_ready, finished.size))
			.setContentText(context.getString(R.string.notif_open_to_read))
			.build()
		val summary = NotificationCompat.Builder(context, CHANNEL_COMPLETE)
			.setSmallIcon(R.drawable.ic_stat_turn)
			.setContentTitle(context.getString(R.string.notif_replies_ready, finished.size))
			.setContentText(context.getString(R.string.notif_open_to_read))
			.setStyle(inbox)
			.setContentIntent(openIntent(context, latest.conversationId))
			.setAutoCancel(false)
			.setSilent(true)
			.setOnlyAlertOnce(true)
			.setCategory(NotificationCompat.CATEGORY_MESSAGE)
			.setGroup(GROUP_COMPLETE)
			.setGroupSummary(true)
			.setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
			.setPublicVersion(public)
			.build()
		manager.notify(SUMMARY_COMPLETE_ID, summary)
	}

	internal fun isAppForeground(context: Context): Boolean {
		val manager = context.getSystemService(ActivityManager::class.java) ?: return true
		val process = manager.runningAppProcesses
			?.firstOrNull { it.pid == Process.myPid() }
			?: return true
		return process.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
	}

	/** Keep completion text human; Markdown punctuation is noise in a notification. */
	private fun plainPreview(text: String): String = text
		.replace(Regex("```[\\s\\S]*?```"), "[code]")
		.replace(Regex("`([^`]*)`"), "$1")
		.replace(Regex("\\*\\*([^*]+)\\*\\*"), "$1")
		.replace(Regex("(?m)^#+\\s+"), "")
		.replace(Regex("\\[([^]]+)]\\([^)]+\\)"), "$1")
		.trim()

	fun ensureChannels(context: Context) {
		val manager = context.getSystemService(NotificationManager::class.java) ?: return
		manager.createNotificationChannel(
			NotificationChannel(
				CHANNEL_PROGRESS,
				context.getString(R.string.notif_channel_progress),
				NotificationManager.IMPORTANCE_LOW,
			).apply {
				description = context.getString(R.string.notif_channel_progress_description)
				setShowBadge(false)
			},
		)
		manager.createNotificationChannel(
			NotificationChannel(
				CHANNEL_COMPLETE,
				context.getString(R.string.notif_channel_complete),
				NotificationManager.IMPORTANCE_DEFAULT,
			).apply {
				description = context.getString(R.string.notif_channel_complete_description)
				setShowBadge(true)
			},
		)
	}

	fun openIntent(context: Context, conversationId: String): PendingIntent {
		val intent = Intent(context, MainActivity::class.java)
			.putExtra(EXTRA_CONVERSATION_ID, conversationId)
		return PendingIntent.getActivity(
			context,
			conversationId.hashCode(),
			intent,
			PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
		)
	}

	fun stopIntent(context: Context, conversationId: String): PendingIntent {
		val intent = Intent(context, TurnForegroundService::class.java)
			.setAction(ACTION_STOP)
			.putExtra(EXTRA_CONVERSATION_ID, conversationId)
		return PendingIntent.getService(
			context,
			conversationId.hashCode() xor 0x5f5f,
			intent,
			PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
		)
	}

	fun stopAllIntent(context: Context): PendingIntent {
		val intent = Intent(context, TurnForegroundService::class.java)
			.setAction(ACTION_STOP_ALL)
		return PendingIntent.getService(
			context,
			0x5f5f,
			intent,
			PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
		)
	}

	fun childId(conversationId: String): Int {
		val id = 1000 + (conversationId.hashCode() and 0x7fffffff) % 100_000
		return if (id == SUMMARY_ID) id + 1 else id
	}

	fun completionId(conversationId: String): Int =
		500_000 + (conversationId.hashCode() and 0x7fffffff) % 100_000

	/** One group for finished replies, so several of them collapse in the shade. */
	private const val GROUP_COMPLETE = "inhuman.completions"
}
