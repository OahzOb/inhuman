package com.inhuman.core.ai.tieba

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Parsing is tested against responses captured from the live endpoints on
 * 2026-12-11: the thread list JSON and the mobile thread page.
 *
 * A fixture is a snapshot, not a contract. If Baidu renames a field, these tests
 * stay green and the parser returns a default; every default here is one whose
 * meaning is "not reported", never a fabricated fact.
 */
class TiebaParsersTest {

	private fun resource(name: String): String {
		val stream = javaClass.classLoader.getResourceAsStream("tieba/$name")
			?: error("missing fixture tieba/$name")
		return stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
	}

	@Test
	fun `the forum fixture parses its counters, page and pinned thread`() {
		val root = Json.parseToJsonElement(resource("forum.json")).jsonObject

		val forum = TiebaParsers.parseForum(root)

		assertEquals("原神", forum.name)
		assertEquals(3_193_775L, forum.id)
		assertEquals("游戏 / 手机游戏", forum.category)
		assertEquals("找回遗落的命运吧", forum.slogan)
		assertTrue("member count missing", forum.members > 0)
		assertEquals(1, forum.page)
		assertEquals(53_860, forum.totalPages)
		assertEquals(3, forum.threads.size)

		val pinned = forum.threads.first()
		assertEquals(11_232_082_531L, pinned.tid)
		assertEquals("贴吧年度评选提报即将开启", pinned.title)
		assertTrue("pinned flag lost", pinned.pinned)
		assertEquals(62L, pinned.replyCount)
		assertTrue("opening post summary missing", pinned.summary.contains("2026"))
		assertTrue("author missing", pinned.author.isNotBlank())

		val ordinary = forum.threads[1]
		assertEquals(11_281_536_025L, ordinary.tid)
		assertFalse(ordinary.pinned)
		assertEquals(69L, ordinary.replyCount)
	}

	@Test
	fun `the thread fixture parses its title, forum, page markers and floors`() {
		val thread = TiebaParsers.parseThread(11_281_536_025L, resource("thread.html"))

		assertEquals("璃月加强来了", thread.title)
		assertEquals("原神", thread.forumName)
		assertEquals(1, thread.returnedPage)
		assertEquals(2, thread.totalPages)
		assertEquals(60L, thread.totalFloors)
		assertFalse("a captured anonymous page must not read as logged in", thread.loggedIn)
		assertEquals("the page has 30 floors", 30, thread.floors.size)

		val opening = thread.floors.first()
		assertEquals(1, opening.floor)
		assertEquals(154_239_755_324L, opening.postId)
		assertEquals("我是你唯一爱你", opening.author)
		assertTrue("opening post not marked as the thread author", opening.isThreadAuthor)
		assertTrue("opening text lost: '${opening.content}'", opening.content.contains("如何评价"))
		assertTrue("floor time missing", opening.time.isNotBlank())
	}

	@Test
	fun `line breaks and images become readable placeholders`() {
		val html = """
			<html><head><title>t</title></head><body>
			<li class="x j_post_list_item" tid="900" fn="2" data-info="{&quot;name_show&quot;:&quot;Ann&quot;,&quot;floor_num&quot;:2}">
			  <span class="list_item_time">11-26 17:19</span>
			  <div class="content" lz="0">first<br/>second<img src="https://x/y.png"/>third</div>
			</li>
			<script>var conf={"page":{"current_page":2,"total_page":3,"total_num":45},"is_login":true};</script>
			</body></html>
		""".trimIndent()

		val thread = TiebaParsers.parseThread(1L, html)

		assertEquals(1, thread.floors.size)
		val floor = thread.floors.first()
		assertEquals(2, floor.floor)
		assertEquals("Ann", floor.author)
		assertEquals("first\nsecond[图片]third", floor.content)
		assertFalse("lz=0 is not the thread author", floor.isThreadAuthor)
		assertEquals(2, thread.returnedPage)
		assertEquals(3, thread.totalPages)
		assertEquals(45L, thread.totalFloors)
		assertTrue(thread.loggedIn)
	}

	@Test
	fun `a verification page is recognised as risk control, content is not`() {
		assertTrue(TiebaParsers.looksLikeRiskControl("<html><body>百度安全验证</body></html>"))
		assertTrue(TiebaParsers.looksLikeRiskControl("wappass.baidu.com/passport/?login"))
		assertFalse(TiebaParsers.looksLikeRiskControl(resource("thread.html")))
	}
}
