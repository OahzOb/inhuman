package com.inhuman

import android.content.Context
import com.inhuman.core.ai.provider.comfy.ComfyRun
import com.inhuman.core.ai.provider.comfy.ComfyUiClient
import com.inhuman.core.common.diag.Diag
import com.inhuman.core.data.BackgroundJobWatcher
import com.inhuman.ui.chat.ComfySettings

/**
 * One sweep of the jobs the user left running.
 *
 * The loop lives in `InhumanApp` (in process, every 15 s while the app is alive) and
 * this class is the one step it runs. Keeping it this small is deliberate: the two
 * decisions worth reviewing -- "is this job finished?" and "may we report it?" -- are
 * in [BackgroundJobWatcher], where they are tested without a device, and this file
 * only supplies the server call and the notification.
 *
 * What it does **not** do: start a turn. A completion costs nothing here; a fired
 * turn would spend a request, and that step stays in
 * `docs/proposals/background-jobs.md` until it can be done with a consent the user
 * actually sees.
 */
class BackgroundJobRunner(private val context: Context) {

	/** Returns how many completions were reported. */
	suspend fun sweepOnce(): Int {
		val repository = AppGraph.conversations(context)
		val base = ComfySettings.baseUrl(AppGraph.secure(context))
		val jobs = runCatching { repository.backgroundJobs() }.getOrNull() ?: return 0
		if (runCatching { jobs.pending() }.getOrNull().isNullOrEmpty()) return 0
		if (base == null) {
			// No server configured any more: the jobs cannot be checked, and pretending
			// they are lost would lie about a render that may still be on the GPU.
			return 0
		}
		val client = ComfyUiClient(base)
		val watcher = BackgroundJobWatcher(jobs) { id -> probe(client, id) }
		val reported = runCatching { watcher.sweep(System.currentTimeMillis()) }
			.getOrElse {
				Diag.w("bgjob", "sweep failed", it)
				return 0
			}
		for (completion in reported) {
			val body = if (completion.detail.isBlank()) {
				completion.summary
			} else {
				"${completion.summary} — ${completion.detail}"
			}
			runCatching {
				TurnNotifications.notifyBackgroundJob(
					context = context,
					conversationId = completion.conversationId,
					title = context.getString(
						if (completion.failed) R.string.bg_job_failed else R.string.bg_job_ready,
					),
					body = body,
				)
			}
		}
		if (reported.isNotEmpty()) {
			Diag.i("bgjob", "reported=${reported.size} ids=${reported.joinToString(",") { it.id }}")
		}
		return reported.size
	}

	private suspend fun probe(client: ComfyUiClient, id: String): BackgroundJobWatcher.Outcome =
		when (val run = runCatching { client.run(id) }.getOrNull()) {
			null -> BackgroundJobWatcher.Outcome.Running
			is ComfyRun.Completed -> BackgroundJobWatcher.Outcome.Done(
				run.images.firstOrNull()?.filename ?: "",
			)
			is ComfyRun.Failed -> BackgroundJobWatcher.Outcome.Failed(run.message)
			ComfyRun.Pending -> {
				// Not in the queue and not in the history: the server forgot it (a
				// restart, most likely). That is a fact worth telling the user.
				val known = runCatching { client.queue()?.position(id) }.getOrNull()
				if (known == null) BackgroundJobWatcher.Outcome.Unknown
				else BackgroundJobWatcher.Outcome.Running
			}
		}
}
