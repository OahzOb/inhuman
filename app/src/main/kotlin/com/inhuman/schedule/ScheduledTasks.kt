package com.inhuman.schedule

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.inhuman.AppGraph
import com.inhuman.core.ai.tools.ToolCatalog
import com.inhuman.core.data.db.ScheduledTaskEntity
import com.inhuman.core.data.db.ToolsColumn
import com.inhuman.core.data.secret.SecureStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * The app-side half of a timed run: the row, the queue and the checks that do
 * not need a provider.
 *
 * WorkManager owns the trigger; this object owns the two facts WorkManager
 * cannot know -- which wall-clock time the user chose, and which tools a run is
 * not allowed to use -- so both the save path and the worker consult the same
 * functions instead of two readings of the same row.
 */
object ScheduledTasks {

	const val EXTRA_TASK_ID = "com.inhuman.schedule.TASK_ID"
	const val EXTRA_MANUAL = "com.inhuman.schedule.MANUAL"

	private const val WORK_PREFIX = "scheduled-task-"
	private const val NOW_PREFIX = "scheduled-now-"

	/**
	 * The tools a timed run may not hold.
	 *
	 * They are the capabilities whose first use needs a person: a remote
	 * connection, an app-proxied download, a page fetch. A scheduled run can
	 * ask nobody, so their presence is a configuration error, not a call to be
	 * refused later -- the task is not enabled until the user removes them.
	 *
	 * `null` is the assistant's "all" selection, which `ToolCatalog.permits`
	 * already keeps free of every remote and opt-in tool; only explicit names
	 * can be forbidden.
	 */
	fun forbiddenTools(tools: List<String>?): List<String> =
		tools.orEmpty().filter { name ->
			name.startsWith("ssh_") || ToolCatalog.all
				.firstOrNull { it.name == name }
				?.let { it.remote || it.gatedByDownload || it.gatedByLocalFetch } == true
		}

	/** The explicit tool names in a stored selection, or null for "all". */
	fun toolsOf(rawJson: String): List<String>? = ToolsColumn.decode(rawJson)

	/**
	 * Write a task and put its next occurrence in the queue.
	 *
	 * A task with no day, no prompt or the switch off is stored disabled rather
	 * than refused: the dialog can be closed half-finished, and a row that says
	 * "off" is a truer record of that than a vanished edit. The UI validates
	 * the same rules before saving and explains them.
	 */
	suspend fun save(context: Context, task: ScheduledTaskEntity): ScheduledTaskEntity =
		withContext(Dispatchers.IO) {
			val now = System.currentTimeMillis()
			val valid = task.prompt.isNotBlank() && task.daysMask != 0
			val enabled = task.enabled && valid
			val next = if (enabled) {
				TaskSchedule.nextRun(now, task.minuteOfDay, task.daysMask)
			} else {
				null
			}
			val stored = task.copy(enabled = enabled, nextRunAt = next, updatedAt = now)
			AppGraph.conversations(context).scheduledTasks().upsert(stored)
			// A run in flight is not cancelled by an edit: it is a paid turn
			// already writing a transcript. The worker re-reads the row when it
			// concludes and arms whatever the user just saved.
			if (!ScheduledRuns.isActive(stored.id)) {
				if (enabled && next != null) {
					enqueue(context, stored.id, next, replace = true)
				} else {
					cancel(context, stored.id)
				}
			}
			stored
		}

	/** Flip a stored task's switch, scheduling or cancelling with it. */
	suspend fun setEnabled(
		context: Context,
		taskId: String,
		enabled: Boolean,
	): ScheduledTaskEntity? = withContext(Dispatchers.IO) {
		val dao = AppGraph.conversations(context).scheduledTasks()
		val task = dao.byId(taskId) ?: return@withContext null
		val now = System.currentTimeMillis()
		val next = if (enabled) {
			TaskSchedule.nextRun(now, task.minuteOfDay, task.daysMask)
		} else {
			null
		}
		val stored = task.copy(
			enabled = enabled && next != null,
			nextRunAt = next,
			updatedAt = now,
		)
		dao.upsert(stored)
		if (!ScheduledRuns.isActive(taskId)) {
			if (stored.enabled && next != null) {
				enqueue(context, taskId, next, replace = true)
			} else {
				cancel(context, taskId)
			}
		}
		stored
	}

	suspend fun delete(context: Context, taskId: String) = withContext(Dispatchers.IO) {
		cancel(context, taskId)
		AppGraph.conversations(context).scheduledTasks().delete(taskId)
		Unit
	}

	/**
	 * Queue the occurrence that follows the one just finished.
	 *
	 * `APPEND_OR_REPLACE` rather than `REPLACE`: replacing a unique work from
	 * inside that same work would cancel the worker as it concludes, and the
	 * new occurrence would be enqueued into a chain that is being torn down.
	 * Appending puts the next run after this one, which is exactly the
	 * relationship between two occurrences.
	 */
	fun enqueueAfterRun(context: Context, taskId: String, atMillis: Long) {
		val delay = (atMillis - System.currentTimeMillis()).coerceAtLeast(0L)
		val request = OneTimeWorkRequestBuilder<ScheduledTaskWorker>()
			.setInputData(
				workDataOf(
					EXTRA_TASK_ID to taskId,
					EXTRA_MANUAL to false,
				),
			)
			.setInitialDelay(delay, TimeUnit.MILLISECONDS)
			.setConstraints(networkConstraints(context))
			.build()
		WorkManager.getInstance(context).enqueueUniqueWork(
			WORK_PREFIX + taskId,
			ExistingWorkPolicy.APPEND_OR_REPLACE,
			request,
		)
	}

	/** Queue the next occurrence, replacing a stale one. */
	fun enqueue(context: Context, taskId: String, atMillis: Long, replace: Boolean) {
		val delay = (atMillis - System.currentTimeMillis()).coerceAtLeast(0L)
		val request = OneTimeWorkRequestBuilder<ScheduledTaskWorker>()
			.setInputData(
				workDataOf(
					EXTRA_TASK_ID to taskId,
					EXTRA_MANUAL to false,
				),
			)
			.setInitialDelay(delay, TimeUnit.MILLISECONDS)
			.setConstraints(networkConstraints(context))
			.build()
		WorkManager.getInstance(context).enqueueUniqueWork(
			WORK_PREFIX + taskId,
			if (replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
			request,
		)
	}

	/**
	 * Run one task now, without disturbing its schedule.
	 *
	 * A separate unique name: "run now" is the user checking the prompt, and
	 * replacing the scheduled work would silently move the daily run to
	 * whenever they pressed the button.
	 */
	fun runNow(context: Context, taskId: String) {
		val request = OneTimeWorkRequestBuilder<ScheduledTaskWorker>()
			.setInputData(
				workDataOf(
					EXTRA_TASK_ID to taskId,
					EXTRA_MANUAL to true,
				),
			)
			.setConstraints(networkConstraints(context))
			.build()
		WorkManager.getInstance(context).enqueueUniqueWork(
			NOW_PREFIX + taskId,
			// A second tap while a manual run is in flight must not cancel it;
			// the first is already spending.
			ExistingWorkPolicy.KEEP,
			request,
		)
	}

	fun cancel(context: Context, taskId: String) {
		WorkManager.getInstance(context).cancelUniqueWork(WORK_PREFIX + taskId)
		WorkManager.getInstance(context).cancelUniqueWork(NOW_PREFIX + taskId)
	}

	/**
	 * Demo mode needs no network, and requiring one would leave a demo task
	 * permanently "waiting for network" on a flight or on an emulator without
	 * a validated connection -- the exact opposite of what demo mode promises.
	 */
	private fun networkConstraints(context: Context): Constraints {
		val demo = AppGraph.secure(context).get(SecureStore.KEY_DEMO_MODE) == "1"
		return Constraints.Builder()
			.setRequiredNetworkType(if (demo) NetworkType.NOT_REQUIRED else NetworkType.CONNECTED)
			.build()
	}

	/**
	 * Re-arm every enabled task after a launch.
	 *
	 * Necessary because WorkManager's own queue is not part of the encrypted
	 * backup: a restore brings the rows back but not their scheduled work. The
	 * `hasPending` check is what makes this safe on an ordinary launch -- a
	 * queued or running occurrence is left alone instead of being replaced
	 * while it starts. A stored occurrence in the past and no queued work is
	 * the "device was off / queue was lost" case, and runs once now rather than
	 * replaying the days that were missed.
	 */
	suspend fun bootstrap(context: Context) = withContext(Dispatchers.IO) {
		val dao = AppGraph.conversations(context).scheduledTasks()
		val now = System.currentTimeMillis()
		for (task in dao.enabled()) {
			if (ScheduledRuns.isActive(task.id)) continue
			if (TaskSchedule.nextRun(now, task.minuteOfDay, task.daysMask) == null) {
				dao.upsert(task.copy(enabled = false, nextRunAt = null, updatedAt = now))
				continue
			}
			if (hasPending(context, task.id)) continue
			val stored = task.nextRunAt
			val at = when {
				stored == null -> TaskSchedule.nextRun(now, task.minuteOfDay, task.daysMask)
					?: continue
				// The occurrence the queue lost is due now: catch up once.
				stored <= now -> now
				else -> stored
			}
			dao.setNextRunAt(task.id, at)
			enqueue(context, task.id, at, replace = false)
		}
	}

	/** Whether the queue already holds an occurrence for this task. */
	private fun hasPending(context: Context, taskId: String): Boolean {
		val infos = runCatching {
			WorkManager.getInstance(context)
				.getWorkInfosForUniqueWork(WORK_PREFIX + taskId)
				.get()
		}.getOrElse { emptyList() }
		return infos.any { info ->
			info.state == WorkInfo.State.ENQUEUED ||
				info.state == WorkInfo.State.RUNNING ||
				info.state == WorkInfo.State.BLOCKED
		}
	}
}
