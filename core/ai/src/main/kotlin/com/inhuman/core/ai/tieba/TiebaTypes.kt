package com.inhuman.core.ai.tieba

/**
 * The anonymous (or read-only linked) Tieba read surface the tools are written
 * against.
 *
 * ## Why an interface here
 *
 * The tools cap and format what they return, and that is the part worth testing
 * without a network in either direction. The implementation talks to an
 * unofficial endpoint set that answers with captchas, rate limits and deleted
 * threads; a fake is the only way to exercise those deterministically.
 *
 * ## What every method guarantees
 *
 * - **A refusal is an exception, never an empty value.** "This thread has no
 *   replies" and "Baidu blocked the request" must not look the same.
 * - **No account by default, and no write path.** The anonymous reads need no
 *   login; the optional linked Baidu session only unlocks thread pages after the
 *   first one. Nothing here posts, signs in a forum, likes or deletes.
 * - **Text in, text out.** No argument is a URL: the model supplies a forum name,
 *   a thread id and a page number, never an address to fetch.
 */
interface TiebaReadService {

	/**
	 * Whether a Baidu account is linked.
	 *
	 * Thread pages after the first exist only for a signed-in caller; the client
	 * refuses rather than sending a request the server will answer with page one
	 * again. It is not a permission: the anonymous reads work either way.
	 */
	val loggedIn: Boolean

	/**
	 * One page of a forum's thread list.
	 *
	 * @param name the forum's display name (`原神`), never a URL or an id.
	 * @param page 1-based; the client caps the range the tool allows.
	 */
	suspend fun forum(name: String, page: Int): TiebaForum

	/**
	 * One page of a thread.
	 *
	 * @param page 1-based. Page 1 is readable anonymously; a page past it needs
	 *   [loggedIn] and is refused with [TiebaApiException.NEEDS_LOGIN]
	 *   otherwise.
	 */
	suspend fun thread(tid: Long, page: Int): TiebaThread
}

/** One row of a forum's thread list, with its opening post as a short summary. */
data class TiebaThreadSummary(
	val tid: Long,
	val title: String,
	val author: String,
	val replyCount: Long,
	val viewCount: Long,
	val agreeCount: Long,
	val createdAtSeconds: Long,
	val lastReplySeconds: Long,
	val pinned: Boolean,
	val good: Boolean,
	/** First-post text: paragraphs joined, images shown as `[图片]`. */
	val summary: String,
)

/** A forum page: name, counters and the requested slice of its thread list. */
data class TiebaForum(
	val name: String,
	val id: Long,
	val category: String,
	val slogan: String,
	val members: Long,
	val threadCount: Long,
	val postCount: Long,
	val page: Int,
	val totalPages: Int,
	val totalThreads: Long,
	val threads: List<TiebaThreadSummary>,
)

/**
 * One floor of a thread.
 *
 * [time] is the server's own rendering (`11-26 17:19`, or a date for older
 * posts) rather than a parsed instant: Tieba answers a relative or absolute
 * string depending on age, and inventing a timestamp would be a guess.
 */
data class TiebaFloor(
	val floor: Int,
	val postId: Long,
	val author: String,
	val time: String,
	val content: String,
	/** The opening post (`楼主`), as the page's own `lz` marker says. */
	val isThreadAuthor: Boolean,
)

/** One page of a thread, plus what the page says about the rest of it. */
data class TiebaThread(
	val tid: Long,
	val title: String,
	/** The forum the page names; blank when the page did not carry it. */
	val forumName: String,
	val floors: List<TiebaFloor>,
	/** The page the server says it rendered. */
	val returnedPage: Int,
	val totalPages: Int,
	/** Total floors/replies the page reports, not the count returned here. */
	val totalFloors: Long,
	/** Whether the server is rendering a signed-in view (see [TiebaReadService.loggedIn]). */
	val loggedIn: Boolean,
) {
	/**
	 * Whether the requested page is the page that came back.
	 *
	 * A logged-in caller that is silently served page one must not have it
	 * presented as page two. False is an honest answer the tool states.
	 */
	fun matchesRequested(page: Int): Boolean = returnedPage == page
}

/**
 * A refusal from Tieba, or a failure to reach it.
 *
 * [code] is the endpoint's `error_code`, or one of the sentinel codes below when
 * the failure is the app's own (transport, risk control, a page that needs a
 * login). [apiMessage] is the server's own text where it gave one.
 */
class TiebaApiException(
	val code: Int,
	val apiMessage: String,
	cause: Throwable? = null,
) : Exception("Tieba code $code: $apiMessage", cause) {
	companion object {
		/** The request never got a usable answer. */
		const val TRANSPORT = -1

		/** The app's own answer: this page needs the linked Baidu account. */
		const val NEEDS_LOGIN = -101

		/** A captcha or risk-control page answered instead of content. */
		const val RISK_CONTROL = -352

		/** Tieba's own "thread may have been deleted" code. */
		const val DELETED = 350004
	}
}

/** Turns a refusal into the sentence the model should read. */
object TiebaErrors {

	fun describe(error: TiebaApiException): String = when (error.code) {
		TiebaApiException.TRANSPORT ->
			"Tieba request failed: ${error.apiMessage.ifBlank { "network error" }}"

		TiebaApiException.NEEDS_LOGIN ->
			"${error.apiMessage.ifBlank { "This page" }} needs a linked Baidu account. " +
				"The first page of a thread is readable anonymously; ask the user to link " +
				"Baidu in Settings → 贴吧登录 if they want more."

		TiebaApiException.RISK_CONTROL ->
			"Baidu answered with a verification page instead of content (risk control). " +
				"Wait a while and retry; do not hammer it."

		TiebaApiException.DELETED ->
			"Tieba says this thread may have been deleted (code ${error.code})."

		else ->
			"Tieba returned code ${error.code}: ${error.apiMessage.ifBlank { "no message" }}"
	}
}
