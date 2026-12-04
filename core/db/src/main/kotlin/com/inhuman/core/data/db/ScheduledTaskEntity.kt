package com.inhuman.core.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query

/**
 * One conversation's timed, unattended run.
 *
 * The conversation is the unit of capability: this row holds only *when* and
 * *what to say*, never an assistant, a provider, a model or a tool list. Those
 * stay on `conversations`, so a scheduled run can never hold a capability the
 * conversation does not hold, and editing the conversation's tools is visibly
 * the same act that changes what the next run may do.
 *
 * `nextRunAt` is display/cache state, not the trigger. WorkManager owns the
 * queue; every launch, save and finished run recomputes the next occurrence
 * from [minuteOfDay] and [daysMask] in the device's current zone. A stale value
 * is therefore wrong on screen for at most one scheduling pass, never a missed
 * run that the app could have known about.
 *
 * The conversation delete cascades: a task whose conversation is gone has no
 * transcript to write into, and a row that cannot run is a defect in the task
 * list rather than something to recover.
 */
@Entity(
	tableName = "scheduled_tasks",
	foreignKeys = [
		ForeignKey(
			entity = ConversationEntity::class,
			parentColumns = ["id"],
			childColumns = ["conversationId"],
			onDelete = ForeignKey.CASCADE,
		),
	],
	indices = [Index(value = ["conversationId"], unique = true)],
)
data class ScheduledTaskEntity(
	@PrimaryKey val id: String,
	val conversationId: String,
	/** Sent as one ordinary user message at the start of every run. */
	val prompt: String,
	/** Local wall-clock time, minutes since midnight: 480 is 08:00. */
	val minuteOfDay: Int,
	/** Bit 0 is Monday ... bit 6 is Sunday. 0 means "no day chosen". */
	val daysMask: Int,
	val enabled: Boolean,
	/** The next occurrence this app scheduled, or null before the first pass. */
	val nextRunAt: Long? = null,
	val lastRunAt: Long? = null,
	/** Empty, [ScheduledRunStatus.OK], [ScheduledRunStatus.FAILED] or [ScheduledRunStatus.SKIPPED]. */
	val lastStatus: String = "",
	/** A short user-facing reason for the last failure or skip; never a prompt. */
	val lastDetail: String = "",
	/**
	 * When the last attempt began, or 0 when idle.
	 *
	 * A worker that finds this non-zero did not start the run: the previous
	 * process died inside it. It reports the interruption instead of starting a
	 * second paid turn, because a retry would spend money and write files twice
	 * while the user is not watching (`docs/08-port-philosophy.md` §3.3).
	 */
	val attemptAt: Long = 0L,
	val createdAt: Long,
	val updatedAt: Long,
)

/** The values `lastStatus` can hold; empty means "never ran". */
object ScheduledRunStatus {
	const val OK = "ok"
	const val FAILED = "failed"
	const val SKIPPED = "skipped"
}

@Dao
interface ScheduledTaskDao {

	@Query("SELECT * FROM scheduled_tasks ORDER BY enabled DESC, nextRunAt ASC")
	suspend fun all(): List<ScheduledTaskEntity>

	@Query("SELECT * FROM scheduled_tasks WHERE enabled = 1 ORDER BY nextRunAt ASC")
	suspend fun enabled(): List<ScheduledTaskEntity>

	@Query("SELECT * FROM scheduled_tasks WHERE conversationId = :conversationId LIMIT 1")
	suspend fun byConversation(conversationId: String): ScheduledTaskEntity?

	@Query("SELECT * FROM scheduled_tasks WHERE id = :id")
	suspend fun byId(id: String): ScheduledTaskEntity?

	@Insert(onConflict = OnConflictStrategy.REPLACE)
	suspend fun upsert(task: ScheduledTaskEntity)

	@Query("DELETE FROM scheduled_tasks WHERE id = :id")
	suspend fun delete(id: String)

	@Query("DELETE FROM scheduled_tasks WHERE conversationId = :conversationId")
	suspend fun deleteForConversation(conversationId: String)

	@Query(
		"UPDATE scheduled_tasks SET enabled = :enabled, updatedAt = :now WHERE id = :id",
	)
	suspend fun setEnabled(id: String, enabled: Boolean, now: Long)

	@Query("UPDATE scheduled_tasks SET nextRunAt = :nextRunAt WHERE id = :id")
	suspend fun setNextRunAt(id: String, nextRunAt: Long?)

	@Query(
		"UPDATE scheduled_tasks SET lastRunAt = :at, lastStatus = :status, " +
			"lastDetail = :detail, attemptAt = 0, nextRunAt = :nextRunAt, " +
			"updatedAt = :at WHERE id = :id",
	)
	suspend fun recordRun(
		id: String,
		at: Long,
		status: String,
		detail: String,
		nextRunAt: Long?,
	)

	@Query("UPDATE scheduled_tasks SET attemptAt = :at WHERE id = :id")
	suspend fun markAttempt(id: String, at: Long)
}
