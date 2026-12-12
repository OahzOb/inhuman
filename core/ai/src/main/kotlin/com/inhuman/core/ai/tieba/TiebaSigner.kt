package com.inhuman.core.ai.tieba

import java.security.MessageDigest
import java.util.Locale

/**
 * The fixed-salt MD5 signature the classic `c.tieba.baidu.com` client endpoints
 * expect.
 *
 * `sign = md5(sorted("k1=v1k2=v2…") + "tiebaclient!!!")`, with values **not**
 * URL-encoded before hashing (the transport encodes them afterwards). The salt
 * is a constant shared by third-party Tieba clients; it is not a secret and it
 * is not an algorithm the app reverse-engineered per call — a wrong signature
 * comes back as an auth-shaped refusal, which is why a known vector is pinned in
 * `TiebaSignerTest`.
 */
internal object TiebaSigner {

	private const val SALT = "tiebaclient!!!"

	/** Sign [values] in place order? No: by key, excluding a previous `sign`. */
	fun sign(values: Map<String, String>): String {
		val raw = values.entries
			.asSequence()
			.filter { it.key != "sign" }
			.sortedBy { it.key }
			.joinToString(separator = "") { "${it.key}=${it.value}" } + SALT
		return md5Hex(raw)
	}

	internal fun md5Hex(text: String): String {
		val digest = MessageDigest.getInstance("MD5").digest(text.toByteArray(Charsets.UTF_8))
		return buildString(digest.size * 2) {
			for (byte in digest) append(String.format(Locale.ROOT, "%02x", byte))
		}
	}
}
