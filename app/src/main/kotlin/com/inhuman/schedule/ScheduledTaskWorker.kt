package com.inhuman.schedule

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.inhuman.AppGraph
import com.inhuman.R
import com.inhuman.TurnNotifications
import com.inhuman.core.common.diag.Diag
import com.inhuman.core.data.ConversationRepository
import com.inhuman.core.data.db.ScheduledRunStatus
import com.inhuman.core.data.db.ScheduledTaskEntity
import com.inhuman.core.data.db.WorkspaceKinds
import com.inhuman.core.data.secret.SecureStore
import com.inhuman.ui.chat.chatViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Runs one timed conversation where the app is not.
 *
 * This is a normal turn, not a second loop: it constructs the same
 * `ChatViewModel` the chat screen uses (through `chatViewModel`), sends the
 * task's prompt as an ordinary user message and waits for the job. Everything
 * that makes a turn safe -- the tool set, the workspace fence, snapshots,
 * compaction, persistence -- is therefore the same code, not a copy of it.
 *
 * The worker always returns success. A retry would be a second paid turn and a
 * second set of file writes; the only retry semantics this feature has is the
 * next scheduled occurrence, and a process death is reported once rather than
 * replayed (`docs/proposals/scheduled-runs.md`).
 */
class ScheduledTaskWorker(
	appContext: Context,
	params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

	/** True when the progress notice was posted by this worker, not by WorkManager. */
	private var progressFallback = false

	override suspend fun doWork(): Result {
		val taskId = inputData.getString(ScheduledTasks.EXTRA_TASK_ID) ?: return Result.success()
		val manual = inputData.getBoolean(ScheduledTasks.EXTRA_MANUAL, false)
		val context = applicationContext
		val repository = AppGraph.conversations(context)
		val dao = repository.scheduledTasks()
		val task = dao.byId(taskId) ?: return Result.success()
		if (!manual && !task.enabled) return Result.success()
		if (!ScheduledRuns.enter(taskId)) return Result.success()

		try {
			val conversation = repository.conversationEntity(task.conversationId)
				?: return Result.success()
			val title = conversation.title
			// The system gives a foreground worker ten seconds to post its
			// notification; do it before any database or network work. Android
			// 12+ can refuse the start when the app is in the background -- a
			// WorkManager job is not an exemption -- so a refusal falls back to
			// the same notice without a foreground service rather than failing
			// the run.
			val foreground = runCatching {
				setForeground(ScheduledNotifications.progress(context, conversation.id, title))
			}
			if (foreground.isFailure) {
				Diag.i(
					"schedule",
					"foreground denied; posting a plain progress notice " +
						"(${foreground.exceptionOrNull()?.javaClass?.simpleName})",
				)
				runCatching {
					ScheduledNotifications.postProgress(context, conversation.id, title)
				}
				progressFallback = true
			}

			// A scene's turn includes hidden state passes and a frozen persona;
			// a workshop conversation carries authoring helpers. Neither is an
			// ordinary chat, and the chat menu never offers them. A row edited
			// by hand still must not run.
			if (conversation.sceneJson.isNotBlank() ||
				conversation.rpSnapshotJson.isNotBlank()
			) {
				return conclude(
					task, ScheduledRunStatus.SKIPPED,
					context.getString(R.string.schedule_skip_scene),
					ScheduledNotifications.Outcome.SKIPPED,
					title, conversation.id, manual,
				)
			}
			val workspace = runCatching {
				repository.workspaceRecord(conversation.workspaceId)
			}.getOrNull()
			if (workspace?.kind == WorkspaceKinds.WORKSHOP) {
				return conclude(
					task, ScheduledRunStatus.SKIPPED,
					context.getString(R.string.schedule_skip_workshop),
					ScheduledNotifications.Outcome.SKIPPED,
					title, conversation.id, manual,
				)
			}

			// The previous attempt never reached its `recorded` write: the
			// process died inside the turn. Do not start a second paid turn;
			// say so once and wait for the next occurrence. A manual run is
			// exempt: the user is pressing the button now, deliberately.
			if (!manual && task.attemptAt != 0L) {
				return conclude(
					task, ScheduledRunStatus.FAILED,
					context.getString(R.string.schedule_skip_interrupted),
					ScheduledNotifications.Outcome.FAILED,
					title, conversation.id, manual,
				)
			}

			// The conversation is already generating a reply in this process.
			// Two turns writing one transcript is the thing `isStreaming`
			// prevents; a scheduled run waits for the next occurrence instead.
			if (TurnNotifications.running.value.any { it.conversationId == conversation.id }) {
				return conclude(
					task, ScheduledRunStatus.SKIPPED,
					context.getString(R.string.schedule_skip_busy),
					null, title, conversation.id, manual,
				)
			}

			val agents = AppGraph.agents(context)
			val agent = conversation.agentId?.let { id ->
				runCatching { agents.byId(id) }.getOrNull()
			}
			// The conversation's copy wins, exactly as it does for a screen
			// turn; a null is the assistant's "all", which already excludes
			// every remote and opt-in tool.
			val tools = conversation.tools ?: agent?.tools
			val forbidden = ScheduledTasks.forbiddenTools(tools)
			if (forbidden.isNotEmpty()) {
				return conclude(
					task, ScheduledRunStatus.SKIPPED,
					context.getString(
						R.string.schedule_skip_forbidden_tools,
						forbidden.distinct().joinToString(", "),
					),
					ScheduledNotifications.Outcome.SKIPPED,
					title, conversation.id, manual,
				)
			}

			val secure = AppGraph.secure(context)
			val demo = secure.get(SecureStore.KEY_DEMO_MODE) == "1"
			if (!demo && !agents.hasKey(conversation.providerId)) {
				return conclude(
					task, ScheduledRunStatus.FAILED,
					context.getString(R.string.schedule_skip_no_key),
					ScheduledNotifications.Outcome.FAILED,
					title, conversation.id, manual,
				)
			}

			dao.markAttempt(taskId, System.currentTimeMillis())
			Diag.i("schedule", "run task=${Diag.shortId(taskId)} conv=${Diag.shortId(conversation.id)}")
			val vm = chatViewModel(
				context = context,
				repository = repository,
				agents = agents,
				secure = secure,
				conversationId = conversation.id,
				// No window to compose in, and `web_fetch_local` is forbidden
				// for a timed run anyway: without the renderer the tool is
				// absent rather than present and inert.
				scenePageRenderer = null,
				pageRenderer = null,
				onTurnStatus = {},
				unattended = true,
			)
			val (error, preview) = try {
				vm.awaitReady()
				val failure = withContext(Dispatchers.Main) { vm.runScheduledTurn(task.prompt) }
				val last = vm.state.value.messages.lastOrNull { !it.fromUser && !it.isToolResult }
				failure to (last?.plainText.orEmpty().trim())
			} finally {
				vm.closeForHost()
			}

			return if (error == null) {
				conclude(
					task, ScheduledRunStatus.OK,
					// The row keeps a status, not a copy of the reply; the
					// preview belongs to the notification only.
					"",
					ScheduledNotifications.Outcome.OK,
					title, conversation.id, manual,
					notifyBody = preview.take(240)
						.ifBlank { context.getString(R.string.schedule_ok_empty) },
				)
			} else {
				conclude(
					task, ScheduledRunStatus.FAILED,
					error.take(240),
					ScheduledNotifications.Outcome.FAILED,
					title, conversation.id, manual,
				)
			}
		} catch (cancelled: kotlinx.coroutines.CancellationException) {
			throw cancelled
		} catch (failure: Exception) {
			Diag.w("schedule", "run failed", failure)
			return conclude(
				task, ScheduledRunStatus.FAILED,
				failure.message ?: failure.javaClass.simpleName.orEmpty(),
				ScheduledNotifications.Outcome.FAILED,
				"", task.conversationId, manual,
			)
		} finally {
			ScheduledRuns.leave(taskId)
		}
	}

	/**
	 * Write the outcome, arm the next occurrence and tell the user if they are
	 * not looking.
	 *
	 * The task row is re-read first: the user may have switched the task off
	 * while the turn was running, and re-arming it from the stale copy would
	 * undo that. A manual run never moves the schedule.
	 */
	private suspend fun conclude(
		task: ScheduledTaskEntity,
		status: String,
		detail: String,
		notify: ScheduledNotifications.Outcome?,
		title: String,
		conversationId: String,
		manual: Boolean,
		/** What the notification says when it deliberately differs from the row. */
		notifyBody: String = detail,
	): Result {
		val context = applicationContext
		val dao = AppGraph.conversations(context).scheduledTasks()
		if (progressFallback) ScheduledNotifications.clearProgress(context)
		val fresh = dao.byId(task.id)
		val now = System.currentTimeMillis()
		val next = when {
			manual -> fresh?.nextRunAt ?: task.nextRunAt
			fresh?.enabled == true ->
				TaskSchedule.nextRun(now, fresh.minuteOfDay, fresh.daysMask)
			else -> null
		}
		runCatching {
			dao.recordRun(task.id, now, status, detail.take(300), next)
		}.onFailure { Diag.w("schedule", "could not record the run", it) }
		if (!manual) {
			runCatching {
				if (next != null) {
					ScheduledTasks.enqueueAfterRun(context, task.id, next)
				} else {
					ScheduledTasks.cancel(context, task.id)
				}
			}.onFailure { Diag.w("schedule", "could not re-arm the next run", it) }
		}
		if (notify != null && !manual && conversationId.isNotEmpty()) {
			runCatching {
				ScheduledNotifications.finished(
					context,
					conversationId,
					title.ifBlank { context.getString(R.string.schedule_notif_default_title) },
					notify,
					notifyBody.ifBlank { context.getString(R.string.schedule_ok_empty) },
				)
			}
		}
		return Result.success()
	}
}

/**
 * The runs in flight in this process.
 *
 * WorkManager already serialises one unique work, but `bootstrap` runs from
 * `Application.onCreate` -- which a worker-only launch also passes through --
 * and must not replace an occurrence that is about to start. The queue check
 * covers ENQUEUED; this covers the window after `doWork` has begun.
 */
internal object ScheduledRuns {
	private val active = ConcurrentHashMap.newKeySet<String>()

	fun enter(taskId: String): Boolean = active.add(taskId)

	fun leave(taskId: String) {
		active.remove(taskId)
	}

	fun isActive(taskId: String): Boolean = active.contains(taskId)
}
