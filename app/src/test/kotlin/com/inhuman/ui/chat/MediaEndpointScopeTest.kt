package com.inhuman.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The endpoint classification four callers share.
 *
 * The cases exist because the rule is now about the host rather than the scheme:
 * a public host is HTTPS with a key, the user's own machine may be HTTP with no
 * credential, and a name that merely looks local must not become local by
 * resolving to a private address. Every one of those is a URL somebody will
 * type, so each is pinned here rather than inferred at the call site.
 */
class MediaEndpointScopeTest {

	@Test
	fun `https on any host is a public endpoint`() {
		assertEquals(MediaEndpointScope.Public, mediaEndpointScope("https://example.test/v1"))
		assertEquals(MediaEndpointScope.Public, mediaEndpointScope("HTTPS://example.test"))
		assertTrue(MediaEndpointScope.Public.needsKey)
		assertTrue(MediaEndpointScope.Public.usable)
	}

	@Test
	fun `http on a device or a private network is local`() {
		val local = listOf(
			"http://localhost:8190",
			"http://127.0.0.1:8190",
			"http://127.1.2.3:8190",
			"http://10.0.0.5:8190",
			"http://172.16.0.1:8190",
			"http://172.31.255.255:8190",
			"http://192.168.71.14:8190",
			"http://169.254.1.1:8190",
			"http://100.115.234.81:8190",
			"http://[::1]:8190",
		)
		for (url in local) {
			assertEquals(url, MediaEndpointScope.Local, mediaEndpointScope(url))
			assertFalse("$url is not billed", MediaEndpointScope.Local.needsKey)
		}
	}

	@Test
	fun `http to anybody else is refused, key or no key`() {
		val refused = listOf(
			"http://example.test/v1",
			"http://8.8.8.8:8190",
			"http://172.32.0.1:8190",
			"http://192.169.0.1:8190",
			"http://100.128.0.1:8190",
		)
		for (url in refused) {
			assertEquals(url, MediaEndpointScope.Invalid, mediaEndpointScope(url))
			assertFalse("$url is never usable", MediaEndpointScope.Invalid.usable)
		}
	}

	@Test
	fun `a name is classified by its text, never by a lookup`() {
		// The DNS-rebinding shape: a public name that resolves to 192.168.1.10.
		// Resolving it would also mean a settings dialog doing DNS.
		assertEquals(MediaEndpointScope.Invalid, mediaEndpointScope("http://192.168.1.10.nip.io:8190"))
		assertEquals(MediaEndpointScope.Invalid, mediaEndpointScope("http://localhost.example.test:8190"))
		assertTrue(isLocalHost("localhost"))
		assertFalse(isLocalHost("localhost.example.test"))
		// An IPv6 prefix check must not read a hostname that happens to start
		// with `fc` as an fc00::/7 address.
		assertFalse(isLocalHost("fc2.example.com"))
		assertEquals(MediaEndpointScope.Invalid, mediaEndpointScope("http://fc2.example.com:8190"))
	}

	@Test
	fun `credentials, queries and fragments are refused`() {
		assertEquals(MediaEndpointScope.Invalid, mediaEndpointScope("https://user:pw@example.test"))
		assertEquals(MediaEndpointScope.Invalid, mediaEndpointScope("https://example.test/?a=1"))
		assertEquals(MediaEndpointScope.Invalid, mediaEndpointScope("https://example.test/#x"))
	}

	@Test
	fun `a chinese keyboard's full-width punctuation is normalised`() {
		// The emulator produced exactly this string when the address was typed
		// through a pinyin IME; it is a readable URL that URI cannot parse.
		assertEquals("http://10.0.2.2:8190", normalizeEndpointText("http：／／10。0。2。2：8190"))
		assertEquals(MediaEndpointScope.Local, mediaEndpointScope("http：／／192.168.1.10：8190"))
		assertEquals(MediaEndpointScope.Public, mediaEndpointScope("ｈｔｔｐｓ：／／example.test"))
	}

	@Test
	fun `nonsense and other schemes are refused`() {
		assertEquals(MediaEndpointScope.Invalid, mediaEndpointScope(""))
		assertEquals(MediaEndpointScope.Invalid, mediaEndpointScope("not a url"))
		assertEquals(MediaEndpointScope.Invalid, mediaEndpointScope("ftp://192.168.1.10"))
		assertEquals(MediaEndpointScope.Invalid, mediaEndpointScope("http://"))
	}
}
