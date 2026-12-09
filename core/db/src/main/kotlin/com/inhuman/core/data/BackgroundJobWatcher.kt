package com.inhuman.core.data

import com.inhuman.core.data.db.BackgroundJobDao
import com.inhuman.core.data.db.BackgroundJobEntity

/**
 * Settle the jobs the user left running, and claim each completion exactly once.
 *
 * ## Why a sweep, not a thread per job
 *
 * A pending row is a fact in a table, so the work is "look at the rows and advance
 * them", not "keep a coroutine alive per job". That survives a process restart with
 * no bookkeeping: the next sweep sees the same rows, including the ones whose server
 * side has evaporated (ComfyUI keeps no durable job record, so those become
 * [BackgroundJobEntity.LOST] rather than pretending).
 *
 * ## Why the firing claim is an UPDATE
 *
 * Two sweeps can overlap -- a retry, a second process, a tester calling it twice. The
 * only safe way to fire once is to let the database decide: [BackgroundJobDao.fireOnce]
 * reports one row changed, and whoever gets that one fires. A flag read first and
 * written later cannot promise it.
 *
 * ## What this class does not do
 *
 * It does not collect images, does not touch a workspace, and does not start a turn.
 * It says "this job is finished and nobody has reported it yet" -- the caller decides
 * how to report, because that decision is where consent and cost live.
 */
class BackgroundJobWatcher(
	private val dao: BackgroundJobDao,
	private val probe: suspend (String) -> Outcome,
) {

	/** What one probe found. */
	sealed interface Outcome {
		/** Finished; [detail] is what the report should say (a file name, a path). */
		data class Done(val detail: String) : Outcome
		/** The server refused it, or the job errored. */
		data class Failed(val reason: String) : Outcome
		/** Still running or queued. */
		data object Running : Outcome
		/** Neither in the queue nor in the history: the server forgot it. */
		data object Unknown : Outcome
	}

	/** A finished job that this sweep claimed the right to report. */
	data class Completion(
		val id: String,
		val conversationId: String,
		val summary: String,
		val detail: String,
		val failed: Boolean,
	)

	/**
	 * Advance every pending row, then claim the reportable ones.
	 *
	 * [now] is passed in rather than read so the claim and the tests share a clock.
	 * A row that finishes without consent is settled but **not** claimed: the user
	 * asked for a render, not for a request they did not type.
	 */
	suspend fun sweep(now: Long): List<Completion> {
		val completed = mutableListOf<BackgroundJobEntity>()
		for (job in dao.pending()) {
			when (val outcome = probe(job.id)) {
				is Outcome.Done -> {
					dao.settle(job.id, BackgroundJobEntity.COLLECTED, outcome.detail)
					completed += job.copy(status = BackgroundJobEntity.COLLECTED, detail = outcome.detail)
				}
				is Outcome.Failed -> {
					dao.settle(job.id, BackgroundJobEntity.FAILED, outcome.reason)
					completed += job.copy(status = BackgroundJobEntity.FAILED, detail = outcome.reason)
				}
				Outcome.Unknown -> dao.settle(job.id, BackgroundJobEntity.LOST, "")
				Outcome.Running -> Unit
			}
		}
		return completed.mapNotNull { job ->
			if (job.consented == 0) return@mapNotNull null
			// The database decides, not this loop.
			if (dao.fireOnce(job.id, now) != 1) return@mapNotNull null
			Completion(
				id = job.id,
				conversationId = job.conversationId,
				summary = job.summary,
				detail = job.detail,
				failed = job.status == BackgroundJobEntity.FAILED,
			)
		}
	}

	/** Rows the UI shows as "running in the background". */
	suspend fun running(conversationId: String): List<BackgroundJobEntity> =
		dao.forConversation(conversationId)
			.filter { it.status == BackgroundJobEntity.PENDING }
}
