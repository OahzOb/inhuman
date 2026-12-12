package com.inhuman.core.ai.tieba

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * The signature is a fixed-salt MD5 over sorted `key=value` pairs. The vector
 * is pinned because a wrong signature comes back from the endpoint as an
 * auth-shaped refusal, which looks like a permissions problem and sends whoever
 * debugs it in the wrong direction.
 */
class TiebaSignerTest {

	@Test
	fun `the client parameter set signs to the pinned vector`() {
		val params = linkedMapOf(
			"_client_id" to "wappc_1700000000000_000",
			"_client_version" to "12.50.0.0",
			"_phone_imei" to "000000000000000",
			"kw" to "原神",
			"pn" to "2",
			"rn" to "30",
		)

		assertEquals("39a1404863af1476a502e32db92097a4", TiebaSigner.sign(params))
	}

	@Test
	fun `signing is order independent and ignores a previous sign`() {
		val first = linkedMapOf("kw" to "原神", "pn" to "1", "rn" to "30")
		val second = linkedMapOf("rn" to "30", "kw" to "原神", "pn" to "1", "sign" to "stale")
		val signed = TiebaSigner.sign(first)
		first["sign"] = "stale"

		assertEquals(signed, TiebaSigner.sign(second))
		assertNotEquals(signed, TiebaSigner.sign(linkedMapOf("kw" to "原神", "pn" to "2", "rn" to "30")))
	}
}
