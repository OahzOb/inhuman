package com.inhuman.core.ai.tools

import com.inhuman.core.ai.tieba.TiebaApiException
import com.inhuman.core.ai.tieba.TiebaFloor
import com.inhuman.core.ai.tieba.TiebaThreadSummary
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The tools' side of the boundary: argument validation, caps and what the model
 * reads back.
 *
 * The service is faked so nothing here depends on Baidu's uptime or risk-control
 * mood. A URL must never reach the client as a name or a tid, a page the caller
 * cannot read must say why, and a truncation must be announced.
 */
class TiebaToolsTest {

	private fun forumWithThreads(vararg threads: TiebaThreadSummary) =
		FakeTiebaService().apply {
			forumResult = com.inhuman.core.ai.tieba.TiebaForum(
				name = "原神",
				id = 3_193_775L,
				category = "游戏 / 手机游戏",
				slogan = "找回遗落的命运吧",
				members = 2_864_317L,
				threadCount = 1_615_792L,
				postCount = 70_561_137L,
				page = 5,
				totalPages = 100,
				totalThreads = 1_615_792L,
				threads = threads.toList(),
			)
		}

	private val pinned = TiebaThreadSummary(
		tid = 11_232_082_531L,
		title = "贴吧年度评选提报即将开启",
		author = "贴吧用户_7QC47SV",
		replyCount = 62L,
		viewCount = 5_376L,
		agreeCount = 44L,
		createdAtSeconds = 1_795_684_770L,
		lastReplySeconds = 1_796_976_212L,
		pinned = true,
		good = false,
		summary = "2026贴吧23周年年度评选将于 11月26日 开启提名",
	)

	@Test
	fun `forum clamps the page and names each thread with its tid`() = runBlocking {
		val service = forumWithThreads(pinned)
		val tool = TiebaForumTool(service)

		val result = tool.execute(
			buildJsonObject {
				put("name", "原神")
				put("page", 99)
			},
		)

		assertFalse(result.isError)
		assertEquals(5, service.lastForumPage)
		assertEquals("原神", service.lastForumName)
		assertTrue("forum name missing", "原神" in result.content)
		assertTrue("page number missing", "page 5 / 100" in result.content)
		assertTrue("tid missing: ${result.content}", "tid=11232082531" in result.content)
		assertTrue("pinned tag missing", "pinned" in result.content)
		assertTrue("opening summary missing", "2026贴吧23周年" in result.content)
	}

	@Test
	fun `forum refuses a URL and an empty name before reaching the service`() = runBlocking {
		val service = FakeTiebaService()
		val tool = TiebaForumTool(service)

		val url = tool.execute(buildJsonObject { put("name", "https://tieba.baidu.com/f?kw=原神") })
		val blank = tool.execute(buildJsonObject { put("name", "   ") })

		assertTrue(url.isError)
		assertTrue(blank.isError)
		assertEquals(0, service.forumCalls)
	}

	@Test
	fun `thread reads page one anonymously and says so`() = runBlocking {
		val service = FakeTiebaService().apply {
			threadResult = tiebaThreadOf()
		}
		val tool = TiebaThreadTool(service)

		val result = tool.execute(buildJsonObject { put("tid", "11281536025") })

		assertFalse(result.isError)
		assertEquals(11_281_536_025L, service.lastTid)
		assertEquals(1, service.lastThreadPage)
		assertTrue("title missing", "璃月加强来了" in result.content)
		assertTrue("forum missing", "原神吧" in result.content)
		assertTrue("page markers missing", "page 1 / 2" in result.content)
		assertTrue("anonymous note missing", "read anonymously" in result.content)
		assertTrue("opening label missing", "楼主" in result.content)
	}

	@Test
	fun `thread page two without a login is refused with the fix`() = runBlocking {
		val service = FakeTiebaService().apply {
			threadResult = tiebaThreadOf()
		}
		val tool = TiebaThreadTool(service)

		val result = tool.execute(
			buildJsonObject {
				put("tid", "11281536025")
				put("page", 2)
			},
		)

		assertTrue(result.isError)
		assertTrue("the fix must be named: ${result.content}", "Baidu account" in result.content)
		assertTrue("settings path missing: ${result.content}", "贴吧登录" in result.content)
	}

	@Test
	fun `thread page two with a login passes through`() = runBlocking {
		val service = FakeTiebaService().apply {
			loggedIn = true
			threadResult = tiebaThreadOf(returnedPage = 2, loggedIn = true)
		}
		val tool = TiebaThreadTool(service)

		val result = tool.execute(
			buildJsonObject {
				put("tid", "11281536025")
				put("page", 2)
			},
		)

		assertFalse(result.isError)
		assertEquals(2, service.lastThreadPage)
		assertTrue("returned page missing", "page 2 / 2" in result.content)
	}

	@Test
	fun `a server that answers a different page than requested is stated, not hidden`() = runBlocking {
		val service = FakeTiebaService().apply {
			loggedIn = true
			threadResult = tiebaThreadOf(returnedPage = 1, loggedIn = true)
		}
		val tool = TiebaThreadTool(service)

		val result = tool.execute(
			buildJsonObject {
				put("tid", "1")
				put("page", 2)
			},
		)

		assertFalse(result.isError)
		assertTrue("mismatch note missing: ${result.content}", "returned page 1" in result.content)
	}

	@Test
	fun `a long thread is truncated with a stated marker`() = runBlocking {
		val longFloors = (1..40).map { index ->
			TiebaFloor(
				floor = index,
				postId = index.toLong(),
				author = "用户$index",
				time = "11-26 17:19",
				content = "内容".repeat(1_000),
				isThreadAuthor = index == 1,
			)
		}
		val service = FakeTiebaService().apply {
			threadResult = tiebaThreadOf(floors = longFloors)
		}
		val tool = TiebaThreadTool(service)

		val result = tool.execute(buildJsonObject { put("tid", "1") })

		assertFalse(result.isError)
		assertTrue("truncation note missing", "truncated" in result.content)
		assertTrue(
			"result is not bounded: ${result.content.length}",
			result.content.length < 25_000,
		)
	}

	@Test
	fun `thread refuses a URL or an empty tid before reaching the service`() = runBlocking {
		val service = FakeTiebaService()
		val tool = TiebaThreadTool(service)

		val url = tool.execute(buildJsonObject { put("tid", "https://tieba.baidu.com/p/11281536025") })
		val blank = tool.execute(buildJsonObject { put("tid", "") })

		assertTrue(url.isError)
		assertTrue(blank.isError)
		assertEquals(0, service.threadCalls)
	}

	@Test
	fun `a service refusal becomes the tool error sentence`() = runBlocking {
		val service = FakeTiebaService().apply {
			failure = TiebaApiException(TiebaApiException.RISK_CONTROL, "verification page")
		}
		val tool = TiebaThreadTool(service)

		val result = tool.execute(buildJsonObject { put("tid", "1") })

		assertTrue(result.isError)
		assertTrue("risk-control sentence missing: ${result.content}", "verification" in result.content)
	}
}
