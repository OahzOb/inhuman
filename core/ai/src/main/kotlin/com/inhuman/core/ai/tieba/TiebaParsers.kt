package com.inhuman.core.ai.tieba

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/**
 * Turns Tieba's two response shapes into the read types.
 *
 * The thread list is JSON from the mobile client endpoint; the thread itself is
 * the mobile web page, parsed with jsoup because the floors are real nested
 * markup in which a wrong selection would silently return half a comment. Both
 * shapes are *untrusted third-party text*: it becomes a tool result, so it
 * arrives as data the model reads, never as markup the UI might render.
 */
internal object TiebaParsers {

	private val WHITESPACE = Regex("\\s+")
	private val LONE_SURROGATES = Regex("[\\uD800-\\uDFFF]")

	/** First-post rich-text markers; images and links become readable placeholders. */
	private fun richText(parts: JsonArray?): String {
		if (parts == null) return ""
		val text = buildString {
			for (part in parts) {
				val element = part as? JsonObject ?: continue
				when (element.int("type")) {
					3 -> append("[图片]")
					else -> append(element.string("text").orEmpty())
				}
				append(' ')
			}
		}
		return text.replace(WHITESPACE, " ").trim()
	}

	fun parseForum(root: JsonObject): TiebaForum {
		val forum = root.obj("forum") ?: JsonObject(emptyMap())
		val page = root.obj("page") ?: JsonObject(emptyMap())
		val threads = (root.array("thread_list") ?: JsonArray(emptyList()))
			.mapNotNull { item -> (item as? JsonObject)?.let(::summary) }
		return TiebaForum(
			name = forum.string("name").orEmpty(),
			id = forum.number("id"),
			category = listOfNotNull(
				forum.string("first_class")?.takeIf { it.isNotBlank() },
				forum.string("second_class")?.takeIf { it.isNotBlank() },
			).joinToString(" / "),
			slogan = forum.string("slogan").orEmpty(),
			members = forum.number("member_num"),
			threadCount = forum.number("thread_num"),
			postCount = forum.number("post_num"),
			page = page.int("current_page").coerceAtLeast(1),
			totalPages = page.int("total_page").coerceAtLeast(1),
			totalThreads = page.number("total_count"),
			threads = threads,
		)
	}

	private fun summary(item: JsonObject): TiebaThreadSummary? {
		val tid = item.number("id").takeIf { it > 0 } ?: return null
		val author = item.obj("author")?.string("name_show").orEmpty()
			.ifBlank { item.obj("author")?.string("un").orEmpty() }
		return TiebaThreadSummary(
			tid = tid,
			title = item.string("title").orEmpty().ifBlank { "(untitled)" },
			author = author.ifBlank { "(unknown)" },
			replyCount = item.number("reply_num"),
			viewCount = item.number("view_num"),
			agreeCount = item.number("agree_num"),
			createdAtSeconds = item.number("create_time"),
			lastReplySeconds = item.number("last_time_int"),
			pinned = item.int("is_top") == 1,
			good = item.int("is_good") == 1 || item.int("is_excellent_thread") == 1,
			summary = richText(item.array("first_post_content")),
		)
	}

	/**
	 * The raw page says whether the server rendered a signed-in view, how many
	 * pages the thread has and which page came back. The floor numbers are the
	 * ground truth for the page; these markers are what the result states.
	 */
	fun isLoggedIn(html: String): Boolean =
		Regex("[\"']?is_login[\"']?\\s*:\\s*(true|1)").containsMatchIn(html)

	fun parseThread(tid: Long, html: String): TiebaThread {
		val document = Jsoup.parse(html)
		val floors = document.select("li.j_post_list_item")
			.mapNotNull(::floor)
			.sortedBy { it.floor }
		val currentPage = firstInt(html, "current_page") ?: 1
		val totalPages = firstInt(html, "total_page") ?: 1
		val totalFloors = firstLong(html, "total_num") ?: 0L
		val forumName = forumName(html)
		return TiebaThread(
			tid = tid,
			title = document.title().trim().ifBlank { titleFromPage(document) },
			forumName = forumName,
			floors = floors,
			returnedPage = currentPage,
			totalPages = totalPages.coerceAtLeast(1),
			totalFloors = totalFloors,
			loggedIn = isLoggedIn(html),
		)
	}

	/**
	 * The opening post's own title heading, when `<title>` is empty.
	 *
	 * Some threads render the title into the page instead of `<title>`; both are
	 * tried so a thread never comes back titled "(untitled)" only because the
	 * head was empty.
	 */
	private fun titleFromPage(document: org.jsoup.nodes.Document): String =
		document.selectFirst(".post_title_embed")?.text()?.trim().orEmpty()

	private fun floor(element: Element): TiebaFloor? {
		val info = dataInfo(element)
		val number = element.attr("fn").toIntOrNull()
			?: info?.int("floor_num")
			?: return null
		if (number <= 0) return null
		val content = element.selectFirst("div.content")
		val text = content?.let(::plainText).orEmpty()
		if (content == null && text.isBlank()) return null
		val author = info?.string("name_show").orEmpty()
			.ifBlank { info?.string("un").orEmpty() }
			.ifBlank { element.selectFirst("div.list_item_top_name a")?.text().orEmpty() }
		return TiebaFloor(
			floor = number,
			postId = element.attr("tid").toLongOrNull() ?: info?.number("pid") ?: 0L,
			author = author.trim().ifBlank { "(unknown)" },
			time = element.selectFirst("span.list_item_time")?.text()?.trim().orEmpty(),
			content = text,
			isThreadAuthor = content?.attr("lz") == "1",
		)
	}

	private fun dataInfo(element: Element): JsonObject? {
		val raw = element.attr("data-info")
		if (raw.isBlank()) return null
		parseObject(raw)?.let { return it }
		// jsoup normally decodes attribute entities; the fallback covers a parser
		// version that keeps `&quot;` in the value.
		return parseObject(org.jsoup.nodes.Entities.unescape(raw))
	}

	private fun parseObject(raw: String): JsonObject? = runCatching {
		kotlinx.serialization.json.Json.parseToJsonElement(raw) as JsonObject
	}.getOrNull()

	private val BLOCK_TAGS = setOf(
		"p", "div", "li", "blockquote", "tr", "h1", "h2", "h3", "h4", "h5", "h6", "section",
	)

	/**
	 * Floor content as readable text: `<br>` is a newline, an image is `[图片]`,
	 * a link keeps its text (never its address — the tool takes ids, not URLs),
	 * scripts and styles are dropped.
	 */
	private fun plainText(root: Element): String {
		val text = StringBuilder()
		fun walk(node: Node) {
			when (node) {
				is TextNode -> text.append(node.wholeText)
				is Element -> when (node.tagName()) {
					"br" -> text.append('\n')
					"img" -> text.append("[图片]")
					"script", "style", "noscript" -> Unit
					else -> {
						node.childNodes().forEach(::walk)
						if (node.tagName() in BLOCK_TAGS) text.append('\n')
					}
				}
				else -> Unit
			}
		}
		walk(root)
		return text.toString()
			.replace(Regex("[\\t\\u000B\\f\\r]"), " ")
			.replace(Regex(" *\\n *"), "\n")
			.replace(Regex("\\n{3,}"), "\n\n")
			.trim()
			.replace(LONE_SURROGATES, "")
	}

	/**
	 * Whether the page is Baidu's verification/risk-control page, not content.
	 *
	 * The markers alone are not enough: a real thread page carries login and
	 * captcha strings inside its own scripts, so a marker only means risk control
	 * when the page also lacks the thread page's own scaffolding (a floor list or
	 * its page config).
	 */
	fun looksLikeRiskControl(html: String): Boolean =
		RISK_MARKERS.any { html.contains(it) } && !looksLikeThreadPage(html)

	private fun looksLikeThreadPage(html: String): Boolean =
		html.contains("j_post_list_item") || html.contains("\"current_page\"")

	private val RISK_MARKERS = listOf(
		"百度安全验证",
		"安全验证",
		"wappass.baidu.com/passport",
		"请输入验证码",
		"captcha",
	)

	private fun forumName(html: String): String =
		Regex("forum_name\\s*:\\s*(?:\"([^\"]+)\"|'([^']+)')").find(html)
			?.let { it.groupValues[1].ifBlank { it.groupValues[2] } }
			.orEmpty()

	private fun firstInt(html: String, name: String): Int? =
		Regex("\"$name\"\\s*:\\s*(\\d+)").find(html)?.groupValues?.get(1)?.toIntOrNull()

	private fun firstLong(html: String, name: String): Long? =
		Regex("\"$name\"\\s*:\\s*(\\d+)").find(html)?.groupValues?.get(1)?.toLongOrNull()
}

/** Lenient accessors for the endpoint JSON; a missing field is a zero, never a throw. */
internal fun JsonObject.obj(name: String): JsonObject? = this[name] as? JsonObject

internal fun JsonObject.array(name: String): JsonArray? = this[name] as? JsonArray

internal fun JsonObject.string(name: String): String? =
	(this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content

internal fun JsonObject.int(name: String): Int =
	(this[name] as? JsonPrimitive)?.intOrNull ?: 0

/** The endpoints send ids and counts as either JSON numbers or decimal strings. */
internal fun JsonObject.number(name: String): Long {
	val primitive = this[name] as? JsonPrimitive ?: return 0L
	return primitive.longOrNull
		?: primitive.takeIf { it.isString }?.content?.toLongOrNull()
		?: 0L
}

internal fun JsonObject.bool(name: String): Boolean =
	(this[name] as? JsonPrimitive)?.booleanOrNull ?: false
