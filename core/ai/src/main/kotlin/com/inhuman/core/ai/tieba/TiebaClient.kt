package com.inhuman.core.ai.tieba

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * The anonymous (or read-only linked) Tieba client the read tools sit on.
 *
 * ## What it deliberately does not hold
 *
 * No cookie jar. The optional linked Baidu session is read from the supplier on
 * every request, so unlinking takes effect on the next call and a copied value
 * cannot keep sending a cookie the user just revoked. Nothing is written to
 * disk here.
 *
 * ## Why the two paths look different
 *
 * - **A forum's thread list** is a signed JSON call to the mobile client
 *   endpoint. It answers anonymously, paginates anonymously, and is cheap.
 * - **A thread** is the mobile web page. The old JSON thread endpoint answers
 *   `error_code 350004` ("thread may have been deleted") for ordinary threads
 *   since at least 2026-12, so it is not used at all; the page is the endpoint
 *   that actually works. Anonymous callers are only served its first page, and
 *   the page says so (`total_page`, `current_num`); the linked login is what
 *   makes a later page render.
 *
 * ## Pacing
 *
 * Baidu's risk control watches bursts. Requests are at least [PACE_MS] apart,
 * which is slower than the Bilibili client on purpose: a captcha page here is
 * sticky, and a tool loop can otherwise make several calls back to back. The
 * pause is not a user-visible setting; it is the cost of using an unofficial
 * endpoint set.
 */
class TiebaClient(
	private val http: OkHttpClient = defaultClient(),
	private val now: () -> Long = System::currentTimeMillis,
	/**
	 * The read-only Baidu session the app linked, or null when anonymous.
	 *
	 * Read per request rather than copied: unlinking the account in Settings
	 * must take effect on the next call.
	 */
	private val credentials: () -> TiebaCredentials? = { null },
) : TiebaReadService {

	override val loggedIn: Boolean
		get() = credentials()?.isUsable == true

	private val json = Json {
		ignoreUnknownKeys = true
		isLenient = true
	}

	private val paceLock = Mutex()
	private var lastRequestAt = 0L

	override suspend fun forum(name: String, page: Int): TiebaForum {
		val values = linkedMapOf(
			"_client_id" to CLIENT_ID,
			"_client_version" to CLIENT_VERSION,
			"_phone_imei" to PHONE_IMEI,
			"kw" to name,
			"pn" to page.toString(),
			"rn" to "30",
		)
		values["sign"] = TiebaSigner.sign(values)
		val body = FormBody.Builder()
			.apply { values.forEach { (key, value) -> add(key, value) } }
			.build()
		val text = post(FORUM_URL, body)
		val root = parseObject(text) ?: throw refusal(text, "the forum list was not JSON")
		val code = apiCode(root)
		if (code != 0) {
			throw TiebaApiException(code, root.string("error_msg").orEmpty())
		}
		return TiebaParsers.parseForum(root)
	}

	override suspend fun thread(tid: Long, page: Int): TiebaThread {
		if (page > 1 && !loggedIn) {
			throw TiebaApiException(
				TiebaApiException.NEEDS_LOGIN,
				"page $page of thread $tid",
			)
		}
		val url = THREAD_URL + "?" +
			"kz=$tid" +
			"&pn=$page" +
			"&rn=30"
		val html = get(url, withCookie = loggedIn)
		if (TiebaParsers.looksLikeRiskControl(html) && !html.contains("j_post_list_item")) {
			throw TiebaApiException(
				TiebaApiException.RISK_CONTROL,
				"Baidu verification page",
			)
		}
		val thread = TiebaParsers.parseThread(tid, html)
		if (page > 1 && !thread.loggedIn) {
			// The request carried a cookie, but the page rendered anonymously
			// (expired link, or a server that does not honour the session). Saying
			// so is better than returning page one as if it were page two.
			throw TiebaApiException(
				TiebaApiException.NEEDS_LOGIN,
				"page $page of thread $tid (the linked Baidu session was not accepted; " +
					"link it again in Settings)",
			)
		}
		return thread
	}

	private suspend fun post(url: String, body: FormBody): String =
		withContext(Dispatchers.IO) {
			pace()
			val request = Request.Builder()
				.url(url)
				.post(body)
				.headers(commonHeaders())
				.build()
			try {
				http.newCall(request).execute().use { response ->
					val text = response.body.string()
					if (!response.isSuccessful) {
						throw TiebaApiException(
							TiebaApiException.TRANSPORT,
							"HTTP ${response.code}" + riskHint(text),
						)
					}
					text
				}
			} catch (failure: IOException) {
				throw TiebaApiException(
					TiebaApiException.TRANSPORT,
					failure.message ?: failure.javaClass.simpleName,
					failure,
				)
			}
		}

	private suspend fun get(url: String, withCookie: Boolean): String =
		withContext(Dispatchers.IO) {
			pace()
			val builder = Request.Builder().url(url).get().headers(commonHeaders())
			if (withCookie) {
				credentials()?.takeIf { it.isUsable }?.let { builder.header("Cookie", it.cookieHeader()) }
			}
			try {
				http.newCall(builder.build()).execute().use { response ->
					val text = response.body.string()
					if (!response.isSuccessful) {
						throw TiebaApiException(
							TiebaApiException.TRANSPORT,
							"HTTP ${response.code}" + riskHint(text),
						)
					}
					text
				}
			} catch (failure: IOException) {
				throw TiebaApiException(
					TiebaApiException.TRANSPORT,
					failure.message ?: failure.javaClass.simpleName,
					failure,
				)
			}
		}

	/** Serialises requests and enforces the gap between them. */
	private suspend fun pace() = paceLock.withLock {
		val wait = PACE_MS - (now() - lastRequestAt)
		if (wait > 0) delay(wait)
		lastRequestAt = now()
	}

	private fun apiCode(root: JsonObject): Int {
		val raw = root["error_code"] ?: root["no"] ?: return 0
		return (raw as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull() ?: 0
	}

	private fun parseObject(text: String): JsonObject? = runCatching {
		json.parseToJsonElement(text).jsonObject
	}.getOrNull()

	private fun refusal(text: String, fallback: String): TiebaApiException {
		if (TiebaParsers.looksLikeRiskControl(text)) {
			return TiebaApiException(TiebaApiException.RISK_CONTROL, "Baidu verification page")
		}
		return TiebaApiException(TiebaApiException.TRANSPORT, fallback)
	}

	private fun riskHint(text: String): String =
		if (TiebaParsers.looksLikeRiskControl(text)) " (verification page)" else ""

	private fun commonHeaders(): okhttp3.Headers = okhttp3.Headers.headersOf(
		"User-Agent", MOBILE_CLIENT_UA,
		"Referer", "https://tieba.baidu.com/",
		"Accept", "application/json, text/plain, */*",
	)

	companion object {
		private const val BASE = "https://c.tieba.baidu.com"
		private const val FORUM_URL = "$BASE/c/f/frs/page"
		private const val THREAD_URL = "https://tieba.baidu.com/mo/q/m/threadPage"

		/** The mobile client identity the signed endpoint expects. */
		private const val CLIENT_ID = "wappc_1700000000000_000"
		private const val CLIENT_VERSION = "12.50.0.0"
		private const val PHONE_IMEI = "000000000000000"
		private const val MOBILE_CLIENT_UA = "bdtb for Android $CLIENT_VERSION"

		/** At least this long between two requests (see the class comment). */
		const val PACE_MS = 1_500L

		private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
			.connectTimeout(10, TimeUnit.SECONDS)
			.readTimeout(30, TimeUnit.SECONDS)
			.callTimeout(40, TimeUnit.SECONDS)
			.build()
	}
}
