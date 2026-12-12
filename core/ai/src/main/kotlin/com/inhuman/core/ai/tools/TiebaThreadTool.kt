package com.inhuman.core.ai.tools

import com.inhuman.core.ai.Tool
import com.inhuman.core.ai.ToolResult
import com.inhuman.core.ai.tieba.TiebaApiException
import com.inhuman.core.ai.tieba.TiebaErrors
import com.inhuman.core.ai.tieba.TiebaReadService
import com.inhuman.core.ai.tieba.TiebaThread
import kotlinx.serialization.json.JsonObject

/**
 * Read one page of a Baidu Tieba thread's floors.
 *
 * ## What "read a thread" means here
 *
 * The mobile page's floors: floor number, author, the server's own time string
 * and the floor's text. Nested replies (楼中楼) are **not** expanded — the page
 * carries them as a separate collapsed block and reading them would change what
 * "30 floors" means.
 *
 * ## The page-1 limit is stated, not hidden
 *
 * An anonymous caller is served page one only (`pn` is ignored by the server).
 * Page two and later need the linked Baidu account. Rather than return page one
 * as if it were page two, the client refuses and the tool says why; when a
 * signed-in server still answers with a different page than requested, the
 * result states both numbers.
 */
class TiebaThreadTool(
	private val service: TiebaReadService,
) : Tool {

	override val name = "tieba_thread"

	override val mutates = false

	override val description = """
		Read one page of a Baidu Tieba thread: at most 30 floors with floor number, author,
		time and text.

		`tid` is the numeric thread id from `tieba_forum`, never a URL. Page 1 is readable
		anonymously; page 2 and later need a linked Baidu account (Settings → 贴吧登录), and
		are refused with an explanation when none is linked. Nested replies inside a floor
		(楼中楼) are not expanded.

		${TiebaToolSupport.UNTRUSTED_NOTE}
	""".trimIndent()

	override val parameters: Map<String, Any?> = mapOf(
		"type" to "object",
		"properties" to mapOf(
			"tid" to mapOf(
				"type" to "string",
				"description" to "The thread's numeric id from tieba_forum.",
			),
			"page" to mapOf(
				"type" to "integer",
				"description" to "1-based page of floors (1-5, default 1; page 2+ needs the Baidu login).",
			),
		),
		"required" to listOf("tid"),
	)

	override suspend fun execute(arguments: JsonObject): ToolResult {
		val tid = TiebaToolSupport.tid(arguments)
			?: return ToolResult.error(
				"missing or invalid 'tid': expected the numeric thread id from tieba_forum",
			)
		val page = TiebaToolSupport.page(arguments)
		return try {
			ToolResult.ok(format(service.thread(tid, page), requestedPage = page))
		} catch (error: TiebaApiException) {
			ToolResult.error(TiebaErrors.describe(error))
		} catch (error: Exception) {
			ToolResult.error("Tieba thread read failed: ${error.message ?: error.javaClass.simpleName}")
		}
	}

	private fun format(thread: TiebaThread, requestedPage: Int): String {
		if (thread.floors.isEmpty()) {
			return "thread ${thread.tid} returned no floors. The thread may be unreadable, " +
				"empty, or the page is past the end of it."
		}
		val body = StringBuilder()
		body.appendLine(thread.title.ifBlank { "(untitled thread)" })
		val facts = buildList {
			if (thread.forumName.isNotBlank()) add("${thread.forumName}吧")
			add("page ${thread.returnedPage} / ${thread.totalPages}")
			add("${thread.floors.size} floors on this page")
			if (thread.totalFloors > 0) add("${TiebaToolSupport.number(thread.totalFloors)} floors total")
			if (!thread.loggedIn) add("read anonymously (only page 1 is readable anonymously)")
		}
		body.appendLine(facts.joinToString(" · "))
		if (requestedPage != thread.returnedPage) {
			body.appendLine(
				"note: the server returned page ${thread.returnedPage} for the requested " +
					"page $requestedPage; the floors below are from page ${thread.returnedPage}.",
			)
		}
		var truncated = false
		var currentFloor = 0
		for (floor in thread.floors) {
			val header = buildString {
				append(floor.floor).append("楼")
				append(" — ").append(TiebaToolSupport.oneLine(floor.author, MAX_AUTHOR))
				append(" · ").append(TiebaToolSupport.time(floor.time))
				if (floor.isThreadAuthor) append(" · 楼主")
				if (floor.postId > 0) append(" · post ").append(floor.postId)
			}
			val text = if (floor.content.isBlank()) {
				"(no text in this floor)"
			} else {
				TiebaToolSupport.clip(floor.content, MAX_FLOOR_CHARS)
			}
			val chunk = "\n$header\n$text\n"
			if (body.length + chunk.length > MAX_RESULT_CHARS) {
				truncated = true
				break
			}
			body.append(chunk)
			currentFloor = floor.floor
		}
		if (truncated) {
			body.appendLine()
			body.append(
				"[result truncated at ~$MAX_RESULT_CHARS characters after floor $currentFloor; " +
					"read a later page or a different thread for the rest]",
			)
		}
		return body.toString().trimEnd()
	}

	companion object {
		private const val MAX_AUTHOR = 40
		private const val MAX_FLOOR_CHARS = 1_200
		private const val MAX_RESULT_CHARS = 24_000
	}
}
