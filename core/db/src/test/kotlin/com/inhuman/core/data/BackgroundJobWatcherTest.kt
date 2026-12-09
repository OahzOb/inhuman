package com.inhuman.core.data

import com.inhuman.core.data.db.BackgroundJobDao
import com.inhuman.core.data.db.BackgroundJobEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Advancing background jobs, and claiming each completion exactly once.
 *
 * The two properties that matter: a completion **without consent never fires** (the
 * user asked for a render, not for a request they did not type), and a second sweep
 * **cannot fire the same completion again** -- the claim is the database's verdict,
 * not a flag this class remembers.
 */
class BackgroundJobWatcherTest {

	private class FakeDao : BackgroundJobDao {
		val rows = linkedMapOf<String, BackgroundJobEntity>()
		var fireCalls = 0

		override suspend fun insert(job: BackgroundJobEntity) {
			rows.putIfAbsent(job.id, job)
		}

		override suspend fun byStatus(status: String) = rows.values.filter { it.status == status }

		override suspend fun pending() = rows.values.filter { it.status == BackgroundJobEntity.PENDING }

		override suspend fun forConversation(conversationId: String) =
			rows.values.filter { it.conversationId == conversationId }

		override suspend fun byId(id: String) = rows[id]

		override suspend fun consent(id: String) {
			rows[id]?.let { rows[id] = it.copy(consented = 1) }
		}

		override suspend fun settle(id: String, status: String, detail: String) {
			rows[id]?.let { rows[id] = it.copy(status = status, detail = detail) }
		}

		override suspend fun fireOnce(id: String, at: Long): Int {
			fireCalls++
			val row = rows[id] ?: return 0
			if (row.firedAt != null || row.consented == 0) return 0
			rows[id] = row.copy(firedAt = at, status = BackgroundJobEntity.FIRED)
			return 1
		}

		override suspend fun clear(conversationId: String) {
			rows.values.removeAll { it.conversationId == conversationId }
		}
	}

	private fun job(id: String, consented: Boolean = true) = BackgroundJobEntity(
		id = id,
		conversationId = "conv",
		kind = "comfy",
		summary = "hires-fix, seed 7",
		requires = """["comfy_job"]""",
		consented = if (consented) 1 else 0,
		requestedAt = 1L,
	)

	@Test
	fun `a finished consented job is reported once and only once`() = runBlocking {
		val dao = FakeDao().apply { insert(job("a")) }
		val watcher = BackgroundJobWatcher(dao) { BackgroundJobWatcher.Outcome.Done("art/x.png") }

		val first = watcher.sweep(now = 100)
		assertEquals(1, first.size)
		assertEquals("art/x.png", first.single().detail)
		assertEquals(BackgroundJobEntity.FIRED, dao.rows.getValue("a").status)

		val second = watcher.sweep(now = 200)
		assertTrue("a settled job must not be reported twice: $second", second.isEmpty())
	}

	@Test
	fun `a finished job without consent is settled but never fired`() = runBlocking {
		val dao = FakeDao().apply { insert(job("b", consented = false)) }
		val watcher = BackgroundJobWatcher(dao) { BackgroundJobWatcher.Outcome.Done("art/y.png") }

		assertTrue(watcher.sweep(now = 100).isEmpty())
		val row = dao.rows.getValue("b")
		assertEquals(BackgroundJobEntity.COLLECTED, row.status)
		assertEquals("the claim must not even be attempted", null, row.firedAt)
	}

	@Test
	fun `a failure is worth reporting, a vanished job is not`() = runBlocking {
		val dao = FakeDao().apply {
			insert(job("boom"))
			insert(job("gone"))
		}
		val watcher = BackgroundJobWatcher(dao) { id ->
			if (id == "boom") {
				BackgroundJobWatcher.Outcome.Failed("CUDA out of memory")
			} else {
				BackgroundJobWatcher.Outcome.Unknown
			}
		}

		val reported = watcher.sweep(now = 100)
		assertEquals(listOf("boom"), reported.map { it.id })
		assertTrue(reported.single().failed)
		assertEquals(BackgroundJobEntity.LOST, dao.rows.getValue("gone").status)
	}

	@Test
	fun `a job still running is left alone`() = runBlocking {
		val dao = FakeDao().apply { insert(job("busy")) }
		val watcher = BackgroundJobWatcher(dao) { BackgroundJobWatcher.Outcome.Running }

		assertTrue(watcher.sweep(now = 100).isEmpty())
		assertEquals(BackgroundJobEntity.PENDING, dao.rows.getValue("busy").status)
		assertEquals(0, dao.rows.getValue("busy").firedAt ?: 0)
	}

	@Test
	fun `three jobs finishing together report together`() = runBlocking {
		val dao = FakeDao().apply {
			insert(job("1"))
			insert(job("2"))
			insert(job("3"))
		}
		val watcher = BackgroundJobWatcher(dao) { BackgroundJobWatcher.Outcome.Done("f.png") }

		// One sweep, three claims: the caller can coalesce them into one report, and
		// must -- three completions must not become three paid requests.
		val reported = watcher.sweep(now = 100)
		assertEquals(3, reported.size)
		assertEquals("all three belong to one conversation", 1, reported.map { it.conversationId }.toSet().size)
	}

	@Test
	fun `running returns only pending rows for a conversation`() = runBlocking {
		val dao = FakeDao().apply {
			insert(job("live"))
			insert(job("done"))
			settle("done", BackgroundJobEntity.COLLECTED, "")
		}
		val watcher = BackgroundJobWatcher(dao) { BackgroundJobWatcher.Outcome.Running }
		assertEquals(listOf("live"), watcher.running("conv").map { it.id })
	}
}
