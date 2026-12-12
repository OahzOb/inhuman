package com.inhuman.core.ai.tools

import com.inhuman.core.ai.Tool
import com.inhuman.core.ai.ToolResult
import com.inhuman.core.ai.tieba.TiebaApiException
import com.inhuman.core.ai.tieba.TiebaErrors
import com.inhuman.core.ai.tieba.TiebaReadService
import kotlinx.serialization.json.JsonObject

/**
 * Read one page of a Baidu Tieba forum's thread list.
 *
 * ## What "read a forum" means here
 *
 * The thread list, not the threads: each row carries the title, author, reply
 * and view counts and the opening post's first lines. That is enough to answer
 * "what is being discussed" and it names the `tid` that `tieba_thread` reads.
 *
 * Pagination is anonymous and real: page 2 of a forum is a different page of
 * threads, unlike the thread reader, where a login is what makes a later page
 * render.
 */
class TiebaForumTool(
	private val service: TiebaReadService,
) : Tool {

	override val name = "tieba_forum"

	override val mutates = false

	override val description = """
		Read one page of a Baidu Tieba forum's thread list: at most 30 threads with title,
		author, reply/view counts and the beginning of the opening post.

		`name` is the forum's display name (for example 原神), never a URL. Page 1-5.
		Returns each thread's numeric `tid` for `tieba_thread`.

		${TiebaToolSupport.UNTRUSTED_NOTE}
	""".trimIndent()

	override val parameters: Map<String, Any?> = mapOf(
		"type" to "object",
		"properties" to mapOf(
			"name" to mapOf(
				"type" to "string",
				"description" to "The forum's display name, for example 原神.",
			),
			"page" to mapOf(
				"type" to "integer",
				"description" to "1-based page of the thread list (1-5, default 1).",
			),
		),
		"required" to listOf("name"),
	)

	override suspend fun execute(arguments: JsonObject): ToolResult {
		val name = TiebaToolSupport.forumName(arguments)
			?: return ToolResult.error(
				"missing or invalid 'name': expected a forum display name such as 原神, not a URL",
			)
		val page = TiebaToolSupport.page(arguments)
		return try {
			ToolResult.ok(format(service.forum(name, page)))
		} catch (error: TiebaApiException) {
			ToolResult.error(TiebaErrors.describe(error))
		} catch (error: Exception) {
			ToolResult.error("Tieba forum read failed: ${error.message ?: error.javaClass.simpleName}")
		}
	}

	private fun format(forum: com.inhuman.core.ai.tieba.TiebaForum): String = buildString {
		val label = forum.name.ifBlank { "(unnamed forum)" }
		appendLine("$label 吧 — page ${forum.page} / ${forum.totalPages}")
		val facts = buildList {
			if (forum.category.isNotBlank()) add(forum.category)
			if (forum.members > 0) add("${TiebaToolSupport.number(forum.members)} members")
			if (forum.threadCount > 0) add("${TiebaToolSupport.number(forum.threadCount)} threads")
			if (forum.postCount > 0) add("${TiebaToolSupport.number(forum.postCount)} posts")
		}
		if (facts.isNotEmpty()) appendLine(facts.joinToString(" · "))
		if (forum.slogan.isNotBlank()) {
			appendLine("motto: ${TiebaToolSupport.oneLine(forum.slogan, MAX_SLOGAN)}")
		}
		if (forum.threads.isEmpty()) {
			appendLine()
			appendLine("this page returned no threads; the forum may not exist or the page is past the end.")
			return@buildString
		}
		for ((index, thread) in forum.threads.withIndex()) {
			val tags = buildList {
				if (thread.pinned) add("pinned")
				if (thread.good) add("featured")
			}
			appendLine()
			appendLine(
				"${index + 1}. " + (if (tags.isEmpty()) "" else "[${tags.joinToString(",")}] ") +
					"tid=${thread.tid} — ${TiebaToolSupport.oneLine(thread.title, MAX_TITLE)}",
			)
			appendLine(
				"   ${TiebaToolSupport.oneLine(thread.author, MAX_AUTHOR)}" +
					" · replies ${TiebaToolSupport.number(thread.replyCount)}" +
					if (thread.viewCount > 0) " · views ${TiebaToolSupport.number(thread.viewCount)}" else "",
			)
			if (thread.summary.isNotBlank()) {
				appendLine("   opening post: ${TiebaToolSupport.oneLine(thread.summary, MAX_SUMMARY)}")
			}
		}
	}

	companion object {
		private const val MAX_TITLE = 100
		private const val MAX_AUTHOR = 40
		private const val MAX_SLOGAN = 120
		private const val MAX_SUMMARY = 160
	}
}
