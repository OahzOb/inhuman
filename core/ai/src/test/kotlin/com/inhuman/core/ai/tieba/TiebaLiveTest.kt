package com.inhuman.core.ai.tieba

import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * The anonymous (and, when a session file is supplied, the linked) endpoints
 * against the live service.
 *
 * ## Why this is skipped by default
 *
 * It needs a network and it depends on a third party's risk control; repeated
 * anonymous calls are exactly what that system watches. A test that fails
 * because Baidu is having a bad day teaches people to ignore failures. The
 * parsing and formatting are covered by fixtures; what only a live run can say
 * is that the endpoints, signature, headers and page markers are right.
 *
 * ```
 * $env:INHUMAN_TIEBA_LIVE = '1'
 * .\gradlew.bat :core:ai:test --tests '*TiebaLiveTest'
 * ```
 *
 * With a linked account, point [SESSION_ENV] at a JSON file containing
 * `{"bduss":"…","stoken":"…"}` to prove that a thread page after the first
 * really renders with the session. That file is a credential: it is read from a
 * path the caller provides and never written here.
 */
class TiebaLiveTest {

	private val enabled: Boolean = System.getenv("INHUMAN_TIEBA_LIVE") == "1"
	private val sessionPath: String? = System.getenv(SESSION_ENV)

	@Test
	fun `anonymous forum list and one thread page`() = runBlocking {
		assumeTrue("INHUMAN_TIEBA_LIVE not set; skipping the live call", enabled)

		val client = TiebaClient()

		val forum = client.forum("原神", 1)
		assertTrue("the live forum list returned no threads; the request shape may be wrong", forum.threads.isNotEmpty())
		assertTrue("forum name missing", forum.name.isNotBlank())
		println("=== live forum: ${forum.name} page ${forum.page}/${forum.totalPages}; ${forum.threads.size} threads ===")
		for (thread in forum.threads.take(3)) {
			println("  ${thread.tid} · ${thread.title.take(40)} · replies ${thread.replyCount}")
		}

		val tid = forum.threads.first { !it.pinned }.tid
		delay(2_000)
		val thread = client.thread(tid, 1)
		assertTrue("the live thread returned no title", thread.title.isNotBlank())
		assertTrue("the live thread returned no floors", thread.floors.isNotEmpty())
		assertTrue("the opening floor is not marked as the author's", thread.floors.first().isThreadAuthor)
		println("=== live thread: $tid ${thread.title.take(40)}; page ${thread.returnedPage}/${thread.totalPages}; ${thread.floors.size} floors ===")
	}

	@Test
	fun `a linked session renders a thread page after the first`() = runBlocking {
		assumeTrue("INHUMAN_TIEBA_LIVE not set; skipping the live call", enabled)
		val path = sessionPath
			?: return@runBlocking assumeTrue("INHUMAN_TIEBA_SESSION not set; skipping the linked call", false)
		val session = File(path)
		assumeTrue("session file not found at $path", session.isFile)
		val credentials = TiebaCredentials.fromStoredJson(session.readText())
		assumeTrue("session file has no usable BDUSS", credentials != null)

		val client = TiebaClient(credentials = { credentials })
		val forum = client.forum("原神", 1)
		val tid = forum.threads.first { !it.pinned }.tid
		delay(2_000)
		val first = client.thread(tid, 1)
		if (first.totalPages <= 1) {
			println("=== live: thread $tid has one page; nothing to page ===")
			return@runBlocking
		}
		delay(2_000)
		val second = client.thread(tid, 2)
		println("=== live linked thread: $tid page ${second.returnedPage}/${second.totalPages}; ${second.floors.size} floors ===")
		assertEquals(
			"a linked session must render the requested page; the server returned page " +
				"${second.returnedPage} instead (login may be expired)",
			2,
			second.returnedPage,
		)
		assertTrue("the second page returned no floors", second.floors.isNotEmpty())
	}

	private companion object {
		const val SESSION_ENV = "INHUMAN_TIEBA_SESSION"
	}
}
