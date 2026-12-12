package com.inhuman.core.ai.tieba

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The Baidu account material a read-only Tieba login yields.
 *
 * ## What is stored, and what deliberately is not
 *
 * `BDUSS` is the session cookie every Tieba read endpoint recognises; `STOKEN`
 * is the per-service token some mobile endpoints expect beside it. Both are
 * read-path material. The login response also carries a CSRF/sign token used by
 * write endpoints — **it is not stored**, because this app has no write path to
 * Tieba, so keeping it would be capability with no use.
 *
 * [userName] is display-only (the settings row says which account is linked);
 * [savedAtMillis] lets the UI say when the link was made. All of it lives in the
 * platform secret store, never in a backup, a log or a prompt.
 */
@Serializable
data class TiebaCredentials(
	val bduss: String,
	val stoken: String = "",
	val userName: String = "",
	val savedAtMillis: Long = 0L,
) {

	/** The BDUSS is what authenticates; STOKEN alone authenticates nothing. */
	val isUsable: Boolean get() = bduss.isNotBlank()

	/** The `Cookie` header a Tieba request sends, without any other value. */
	fun cookieHeader(): String =
		buildString {
			append("BDUSS=").append(bduss)
			if (stoken.isNotBlank()) append("; STOKEN=").append(stoken)
		}

	fun toStoredJson(): String = STORED_JSON.encodeToString(this)

	companion object {
		private val STORED_JSON = Json { ignoreUnknownKeys = true }

		/**
		 * Decode what was stored, or null.
		 *
		 * A malformed or half-written value reads as "not logged in" rather than
		 * throwing: the next QR scan repairs it, and a settings screen that
		 * cannot open is worse than one that asks for a scan again.
		 */
		fun fromStoredJson(raw: String?): TiebaCredentials? {
			if (raw.isNullOrBlank()) return null
			val credentials = runCatching {
				STORED_JSON.decodeFromString<TiebaCredentials>(raw)
			}.getOrNull()
			return credentials?.takeIf { it.isUsable }
		}
	}
}

/**
 * A QR the passport endpoint handed out.
 *
 * [image] is the PNG the endpoint served for [sign]; the settings dialog draws
 * those bytes directly rather than re-encoding a payload, because Baidu's QR is
 * a passport URL the app never needs to understand.
 */
class TiebaQr(
	val sign: String,
	val image: ByteArray,
)

/** What one poll of that QR answered. */
sealed interface TiebaQrState {
	/** Nobody has scanned it yet (or the long poll timed out, which is normal). */
	data object Waiting : TiebaQrState

	/** Scanned; the user has not confirmed on the phone yet. */
	data object Scanned : TiebaQrState

	/** The endpoint refused or answered something unreadable. */
	data class Failed(val message: String) : TiebaQrState

	/** Confirmed; these are the credentials the exchange returned. */
	data class Confirmed(val credentials: TiebaCredentials) : TiebaQrState
}
