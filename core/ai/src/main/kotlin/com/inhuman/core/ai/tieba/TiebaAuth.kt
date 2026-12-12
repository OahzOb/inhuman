package com.inhuman.core.ai.tieba

import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Baidu's QR login, as a small pure-JVM client.
 *
 * ## Why QR only
 *
 * There is no public OAuth for third-party Tieba clients, and this app refuses a
 * password field and a webview login (the Bilibili login made the same call).
 * QR is the flow where the account is authenticated by Baidu's own app, the
 * credential never passes through a page we render, and the user confirms on
 * their own phone.
 *
 * ## The three calls
 *
 * 1. `getqrcode` hands out a `sign` and a PNG image of the QR. The user scans
 *    that with the Baidu app.
 * 2. `unicast` is a long poll (about 30 seconds): it answers "waiting",
 *    "scanned" or — once the phone confirms — a one-time `v` token. A read
 *    timeout is the normal waiting case, not an error.
 * 3. `qrbdusslogin` exchanges `v` for the session: `BDUSS`, `STOKEN` and the
 *    account's display name. The write/CSRF token it also returns is **not**
 *    kept (see [TiebaCredentials]).
 *
 * ## Why the protocol is a separate pure object
 *
 * The long poll body is JSONP-shaped, `channel_v` is itself a JSON string, and
 * the exchange answers with an HTML-escaped token list. Each of those is a
 * place where a small parsing mistake looks like "the QR never works", so the
 * parsing lives in [TiebaQrProtocol] where tests can pin it without a network.
 */
class TiebaAuth(
	private val http: OkHttpClient = defaultClient(),
	private val now: () -> Long = System::currentTimeMillis,
) {

	private val json = Json { ignoreUnknownKeys = true; isLenient = true }

	/** Ask for a QR; the caller draws [TiebaQr.image] and polls [TiebaQr.sign]. */
	suspend fun generateQr(): TiebaQr = withContext(Dispatchers.IO) {
		val text = get(GENERATE_URL)
		val root = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
			?: throw TiebaApiException(TiebaApiException.TRANSPORT, "QR response was not JSON")
		val errno = (root["errno"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0
		if (errno != 0) {
			throw TiebaApiException(errno, root.string("errmsg").orEmpty().ifBlank { "QR refused" })
		}
		val sign = root.string("sign").orEmpty()
		val imgurl = root.string("imgurl").orEmpty()
		if (sign.isBlank() || imgurl.isBlank()) {
			throw TiebaApiException(TiebaApiException.TRANSPORT, "QR response was incomplete")
		}
		val imageUrl = if (imgurl.startsWith("http")) imgurl else "https://$imgurl"
		val image = getBytes(imageUrl)
		if (image.isEmpty()) {
			throw TiebaApiException(TiebaApiException.TRANSPORT, "QR image was empty")
		}
		TiebaQr(sign = sign, image = image)
	}

	/**
	 * Poll one QR state. The caller repeats this in a loop.
	 *
	 * A read timeout is [TiebaQrState.Waiting]: the endpoint holds the request
	 * until the state changes, so "no answer in 30 seconds" is the designed
	 * waiting case. The confirmed credentials come from the same poll, so no
	 * second round-trip is needed.
	 */
	suspend fun poll(sign: String): TiebaQrState = withContext(Dispatchers.IO) {
		val text = try {
			get("$POLL_URL?channel_id=$sign&callback=")
		} catch (timeout: SocketTimeoutException) {
			return@withContext TiebaQrState.Waiting
		} catch (failure: IOException) {
			return@withContext TiebaQrState.Failed(
				failure.message ?: failure.javaClass.simpleName,
			)
		}
		when (val poll = TiebaQrProtocol.parsePoll(text)) {
			TiebaQrProtocol.Poll.Waiting -> TiebaQrState.Waiting
			TiebaQrProtocol.Poll.Scanned -> TiebaQrState.Scanned
			is TiebaQrProtocol.Poll.Failed -> TiebaQrState.Failed(poll.message)
			is TiebaQrProtocol.Poll.Confirmed -> {
				val exchange = exchange(poll.token)
				when (exchange) {
					is TiebaQrProtocol.Exchange.Success -> TiebaQrState.Confirmed(exchange.credentials)
					is TiebaQrProtocol.Exchange.Failure -> TiebaQrState.Failed(exchange.message)
				}
			}
		}
	}

	private suspend fun exchange(token: String): TiebaQrProtocol.Exchange {
		val text = try {
			get("$EXCHANGE_URL?bduss=$token")
		} catch (failure: IOException) {
			return TiebaQrProtocol.Exchange.Failure(
				"login exchange failed: ${failure.message ?: failure.javaClass.simpleName}",
			)
		}
		return TiebaQrProtocol.parseExchange(text, now())
	}

	private suspend fun get(url: String): String {
		val request = Request.Builder().url(url).get().headers(commonHeaders()).build()
		return try {
			http.newCall(request).execute().use { response ->
				val text = response.body.string()
				if (!response.isSuccessful) {
					throw TiebaApiException(
						TiebaApiException.TRANSPORT,
						"HTTP ${response.code}",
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

	private suspend fun getBytes(url: String): ByteArray {
		val request = Request.Builder().url(url).get().headers(commonHeaders()).build()
		return try {
			http.newCall(request).execute().use { response ->
				if (!response.isSuccessful) {
					throw TiebaApiException(TiebaApiException.TRANSPORT, "QR image HTTP ${response.code}")
				}
				response.body.bytes()
			}
		} catch (failure: IOException) {
			throw TiebaApiException(
				TiebaApiException.TRANSPORT,
				failure.message ?: failure.javaClass.simpleName,
				failure,
			)
		}
	}

	private fun commonHeaders(): okhttp3.Headers = okhttp3.Headers.headersOf(
		"User-Agent", DESKTOP_UA,
		"Referer", "https://passport.baidu.com/",
		"Accept", "application/json, text/plain, */*",
	)

	companion object {
		private const val GENERATE_URL =
			"https://passport.baidu.com/v2/api/getqrcode?lp=pc&qrloginfrom=pc"
		private const val POLL_URL = "https://passport.baidu.com/channel/unicast"
		private const val EXCHANGE_URL = "https://passport.baidu.com/v3/login/main/qrbdusslogin"

		private const val DESKTOP_UA =
			"Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
				"(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

		private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
			.connectTimeout(10, TimeUnit.SECONDS)
			// The poll is a long poll of about 30 seconds; the read timeout must be
			// longer than one, and the call timeout longer still.
			.readTimeout(45, TimeUnit.SECONDS)
			.callTimeout(55, TimeUnit.SECONDS)
			.build()
	}
}

/**
 * The QR protocol's parsing, with no network in sight.
 *
 * Every function here is total and defensive: a stray `;`, a JSONP wrapper, a
 * body that is a JSON string containing more JSON, or an HTML-escaped token list
 * must all either produce the right value or a readable failure — never an
 * exception that turns "the QR expired" into "the app crashed".
 */
internal object TiebaQrProtocol {

	sealed interface Poll {
		data object Waiting : Poll
		data object Scanned : Poll
		data class Confirmed(val token: String) : Poll
		data class Failed(val message: String) : Poll
	}

	sealed interface Exchange {
		data class Success(val credentials: TiebaCredentials) : Exchange
		data class Failure(val message: String) : Exchange
	}

	private val CALLBACK = Regex("^[A-Za-z_$][A-Za-z0-9_$.]*\\(")

	/**
	 * Unwrap a JSONP response.
	 *
	 * The poll answers `callback({...})` when a callback is named and a bare
	 * object otherwise; the app sends an empty callback, but a wrapper has been
	 * observed, so both shapes are accepted rather than failing the login.
	 */
	fun trimJsonp(body: String): String {
		var text = body.trim().trimEnd(';').trim()
		if (text.startsWith("(") && text.endsWith(")")) text = text.substring(1, text.length - 1).trim()
		if (text.startsWith("{")) return text
		val match = CALLBACK.find(text) ?: return text
		text = text.substring(match.value.length).trim()
		if (text.endsWith(")")) text = text.dropLast(1).trim()
		return text.trimEnd(';').trim()
	}

	fun parsePoll(body: String): Poll {
		if (body.isBlank()) return Poll.Waiting
		val root = parseObject(trimJsonp(body))
			?: return Poll.Failed("unreadable QR poll response")
		val errno = (root["errno"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0
		if (errno != 0) {
			// 1 is the documented waiting state; anything else is a refusal (an
			// expired or unknown channel) rather than a silent wait forever.
			return if (errno == 1) Poll.Waiting else Poll.Failed("Baidu QR poll errno $errno")
		}
		val channel = root.string("channel_v")
			?: return Poll.Waiting
		val state = parseObject(channel)
			?: return Poll.Failed("unreadable QR channel state")
		val status = (state["status"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0
		// 0 is confirmed (the state carries `v`); any other status means the
		// phone has scanned but not confirmed yet.
		if (status != 0) return Poll.Scanned
		val token = state.string("v").orEmpty()
		if (token.isBlank()) return Poll.Failed("confirmed QR had no login token")
		return Poll.Confirmed(token)
	}

	/** Parse the exchange response: `code 110000` plus `data.session`. */
	fun parseExchange(body: String, savedAtMillis: Long): Exchange {
		val root = parseObject(body)
			?: return Exchange.Failure("the login exchange was not JSON")
		val code = (root["code"] as? JsonPrimitive)?.content?.trim()
			?: (root["errInfo"] as? JsonObject)?.string("no")?.trim()
			?: ""
		if (code != SUCCESS_CODE) {
			val message = root.string("message").orEmpty()
				.ifBlank { (root["errInfo"] as? JsonObject)?.string("msg").orEmpty() }
			return Exchange.Failure(
				"Baidu did not confirm the login (code ${code.ifBlank { "?" }})" +
					if (message.isBlank()) "" else ": $message",
			)
		}
		val data = root.obj("data") ?: return Exchange.Failure("login response had no data")
		val session = data.obj("session") ?: return Exchange.Failure("login response had no session")
		val bduss = session.string("bduss").orEmpty()
		if (bduss.isBlank()) return Exchange.Failure("the login response carried no BDUSS")
		return Exchange.Success(
			TiebaCredentials(
				bduss = bduss,
				stoken = stokenFrom(session.string("stokenList").orEmpty()),
				userName = data.string("userName").orEmpty(),
				savedAtMillis = savedAtMillis,
			),
		)
	}

	/** `stokenList` is an HTML-escaped JSON array; a `tb#` entry is Tieba's. */
	fun stokenFrom(raw: String): String {
		if (raw.isBlank()) return ""
		val unescaped = htmlUnescape(raw)
		val parsed = runCatching {
			Json.parseToJsonElement(unescaped) as JsonArray
		}.getOrNull()
		if (parsed != null) {
			for (item in parsed) {
				val value = (item as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
				if (value.startsWith("tb#")) return value.removePrefix("tb#")
			}
			return ""
		}
		// The list may be a JSON string inside the session object; a `tb#` value
		// is unambiguous enough to recover when the array shape is not.
		return Regex("tb#([A-Za-z0-9_\\-+/=]+)").find(unescaped)?.groupValues?.get(1).orEmpty()
	}

	private const val SUCCESS_CODE = "110000"

	private fun parseObject(text: String): JsonObject? {
		val body = trimJsonp(text)
		if (body.isBlank()) return null
		runCatching { Json.parseToJsonElement(body).jsonObject }.getOrNull()?.let { return it }
		// Baidu occasionally answers with single-quoted keys and escaped
		// ampersands; converting them is the documented fallback other clients
		// use. It only runs after strict parsing has failed, so it can never
		// corrupt a valid answer.
		val converted = body.replace("\\&", "&").replace('\'', '"')
		return runCatching { Json.parseToJsonElement(converted).jsonObject }.getOrNull()
	}

	/** Minimal HTML unescape for the escaped token list (`&quot;`, `&amp;`, …). */
	fun htmlUnescape(text: String): String {
		val replaced = NUMERIC_ENTITY.replace(text) { match ->
			val hex = match.groupValues[1].isNotEmpty()
			val code = match.groupValues[2].toLongOrNull(if (hex) 16 else 10)
			if (code == null || code <= 0 || code > 0x10FFFF) {
				match.value
			} else {
				String(Character.toChars(code.toInt()))
			}
		}
		return replaced
			.replace("\\&", "&")
			.replace("&nbsp;", " ")
			.replace("&lt;", "<")
			.replace("&gt;", ">")
			.replace("&quot;", "\"")
			.replace("&apos;", "'")
			.replace("&#39;", "'")
			// Last, so an encoded entity (`&amp;lt;`) stays text.
			.replace("&amp;", "&")
	}

	private val NUMERIC_ENTITY = Regex("&#(x?)([0-9a-fA-F]+);")

	private fun JsonObject.string(name: String): String? =
		(this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content

	private fun JsonObject.obj(name: String): JsonObject? = this[name] as? JsonObject
}
