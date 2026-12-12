package com.inhuman.core.ai.tieba

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The QR flow's parsing, pinned without a network.
 *
 * A wrong mapping here is either a dialog that waits forever or a login that
 * silently drops a cookie; both look like "the QR does not work".
 */
class TiebaQrProtocolTest {

	@Test
	fun `jsonp wrappers and trailing semicolons are unwrapped`() {
		assertEquals("{\"errno\":1}", TiebaQrProtocol.trimJsonp("{\"errno\":1};"))
		assertEquals(
			"{\"errno\":1}",
			TiebaQrProtocol.trimJsonp("tangram_guid_1607686170040({\"errno\":1})"),
		)
		assertEquals(
			"{\"errno\":1}",
			TiebaQrProtocol.trimJsonp("  cb({\"errno\":1});  "),
		)
	}

	@Test
	fun `a blank poll or errno one is the normal waiting case`() {
		assertEquals(TiebaQrProtocol.Poll.Waiting, TiebaQrProtocol.parsePoll(""))
		assertEquals(TiebaQrProtocol.Poll.Waiting, TiebaQrProtocol.parsePoll("{\"errno\":1}"))
	}

	@Test
	fun `scanned and confirmed channel states map to the right poll result`() {
		assertEquals(
			TiebaQrProtocol.Poll.Scanned,
			TiebaQrProtocol.parsePoll("{\"errno\":0,\"channel_v\":\"{\\\"status\\\":1}\"}"),
		)
		assertEquals(
			TiebaQrProtocol.Poll.Confirmed("TOKEN-1"),
			TiebaQrProtocol.parsePoll(
				"{\"errno\":0,\"channel_v\":\"{\\\"status\\\":0,\\\"v\\\":\\\"TOKEN-1\\\"}\"}",
			),
		)
	}

	@Test
	fun `a confirmed state without a token is a readable failure, not a wait`() {
		val poll = TiebaQrProtocol.parsePoll(
			"{\"errno\":0,\"channel_v\":\"{\\\"status\\\":0}\"}",
		)
		assertTrue("expected a failure, got $poll", poll is TiebaQrProtocol.Poll.Failed)
	}

	@Test
	fun `the exchange parses BDUSS and the tieba STOKEN out of an escaped list`() {
		// The session's stokenList is a JSON array inside a JSON string, and the
		// string is HTML-escaped; the tb# entry is the one Tieba reads.
		val body = """
			{"code":"110000","message":"ok","data":{
			  "u":"https://tieba.baidu.com",
			  "userName":"老用户",
			  "session":{
			    "bduss":"BDUSS-VALUE",
			    "stokenList":"[&quot;tb#STOKEN-VALUE&quot;,&quot;pan#OTHER&quot;]"
			  }
			}}
		""".trimIndent()

		val result = TiebaQrProtocol.parseExchange(body, savedAtMillis = 1234L)
		assertTrue("expected success, got $result", result is TiebaQrProtocol.Exchange.Success)
		val credentials = (result as TiebaQrProtocol.Exchange.Success).credentials
		assertEquals("BDUSS-VALUE", credentials.bduss)
		assertEquals("STOKEN-VALUE", credentials.stoken)
		assertEquals("老用户", credentials.userName)
		assertEquals(1234L, credentials.savedAtMillis)
		assertTrue(credentials.isUsable)
	}

	@Test
	fun `an unconfirmed exchange is a failure carrying the server code`() {
		val body = """
			{"errInfo":{"no":"310005","msg":"验证信息已过期，请重新验证"},
			 "code":"310005","message":"验证信息已过期，请重新验证",
			 "data":{"u":"","userName":""}}
		""".trimIndent()

		val result = TiebaQrProtocol.parseExchange(body, savedAtMillis = 0L)
		assertTrue("expected a failure, got $result", result is TiebaQrProtocol.Exchange.Failure)
		val message = (result as TiebaQrProtocol.Exchange.Failure).message
		assertTrue("code missing from: $message", message.contains("310005"))
	}

	@Test
	fun `an exchange without a BDUSS is a failure`() {
		val result = TiebaQrProtocol.parseExchange(
			"{\"code\":\"110000\",\"data\":{\"session\":{\"bduss\":\"\"}}}",
			savedAtMillis = 0L,
		)
		assertTrue("expected a failure, got $result", result is TiebaQrProtocol.Exchange.Failure)
	}

	@Test
	fun `stoken parsing handles an escaped list, a plain list and nothing`() {
		assertEquals("S1", TiebaQrProtocol.stokenFrom("[&quot;tb#S1&quot;]"))
		assertEquals("S2", TiebaQrProtocol.stokenFrom("[\"tb#S2\"]"))
		assertEquals("", TiebaQrProtocol.stokenFrom("[]"))
		assertEquals("", TiebaQrProtocol.stokenFrom(""))
	}
}
