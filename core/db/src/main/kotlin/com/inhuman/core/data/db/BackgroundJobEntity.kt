package com.inhuman.core.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query

/**
 * Work that finishes after its turn has ended.
 *
 * The job is **intent, never authority**: it stores the parameters of the render and
 * what that render needs (`requires`), and the turn it later fires uses the
 * conversation's tool selection *as it stands then*. A captured tool set would let a
 * registration taken while a capability was on keep using it after the user turned
 * it off, which is the escalation the capability model forbids.
 *
 * `firedAt` is the idempotency guard: the firing query is an `UPDATE ... WHERE
 * firedAt IS NULL` and the caller acts only when it reports one row changed. A
 * watcher that restarts mid-pass must not fire the same completion twice, and a flag
 * read before the write cannot promise that.
 */
@Entity(
	tableName = "background_jobs",
	foreignKeys = [
		androidx.room.ForeignKey(
			entity = ConversationEntity::class,
			parentColumns = ["id"],
			childColumns = ["conversationId"],
			onDelete = androidx.room.ForeignKey.CASCADE,
		),
	],
	indices = [androidx.room.Index("conversationId")],
)
data class BackgroundJobEntity(
	/** The server's job id; one row per job, ever. */
	@PrimaryKey val id: String,
	val conversationId: String,
	/** What kind of job this is; only "comfy" exists today. */
	val kind: String,
	/** Caller path, so a collected file can be named and reported. */
	val path: String? = null,
	/** Human summary for the completion notice ("hires-fix, seed 812"). */
	val summary: String = "",
	/** JSON array of tool names the firing turn needs; checked against the live set. */
	val requires: String = "[]",
	/** 1 once the user has agreed that a completion may spend a request. */
	val consented: Int = 0,
	val requestedAt: Long,
	/** Set exactly once, by [BackgroundJobDao.fireOnce]. */
	val firedAt: Long? = null,
	val status: String = PENDING,
	val detail: String = "",
) {
	companion object {
		const val PENDING = "pending"
		const val COLLECTED = "collected"
		const val FAILED = "failed"
		const val LOST = "lost"
		const val FIRED = "fired"
	}
}

@Dao
interface BackgroundJobDao {

	@Insert(onConflict = OnConflictStrategy.IGNORE)
	suspend fun insert(job: BackgroundJobEntity)

	@Query("SELECT * FROM background_jobs WHERE status = :status ORDER BY requestedAt ASC")
	suspend fun byStatus(status: String): List<BackgroundJobEntity>

	/** Rows a watcher should look at: still running, whatever the consent says. */
	@Query("SELECT * FROM background_jobs WHERE status = 'pending' ORDER BY requestedAt ASC")
	suspend fun pending(): List<BackgroundJobEntity>

	@Query("SELECT * FROM background_jobs WHERE conversationId = :conversationId ORDER BY requestedAt DESC")
	suspend fun forConversation(conversationId: String): List<BackgroundJobEntity>

	@Query("SELECT * FROM background_jobs WHERE id = :id")
	suspend fun byId(id: String): BackgroundJobEntity?

	/** The user's tap on the consent card. */
	@Query("UPDATE background_jobs SET consented = 1 WHERE id = :id")
	suspend fun consent(id: String)

	@Query("UPDATE background_jobs SET status = :status, detail = :detail WHERE id = :id")
	suspend fun settle(id: String, status: String, detail: String = "")

	/**
	 * Claim the right to fire this completion.
	 *
	 * Returns 1 for exactly one caller in the whole lifetime of the row, and 0 for
	 * every other call -- including a second watcher after a process restart. The
	 * firing decision must hang off this, not off a field read earlier.
	 */
	@Query(
		"UPDATE background_jobs SET firedAt = :at, status = 'fired' " +
			"WHERE id = :id AND firedAt IS NULL AND consented = 1",
	)
	suspend fun fireOnce(id: String, at: Long): Int

	/** Forget everything for a conversation that is going away. */
	@Query("DELETE FROM background_jobs WHERE conversationId = :conversationId")
	suspend fun clear(conversationId: String)
}
