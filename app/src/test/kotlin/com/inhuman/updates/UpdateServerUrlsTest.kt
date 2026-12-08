package com.inhuman.updates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The update address field, which now holds a list.
 *
 * Two kinds of address live in it and they are typed differently: a release feed
 * is a full https URL with no port, and the user's own dev server is usually
 * `192.168.71.14:8787`. A bare address is therefore read as the dev server --
 * http, port 8787 -- while anything with a scheme is taken exactly as written,
 * which is what keeps the GitHub mirrors working unchanged.
 */
class UpdateServerUrlsTest {

	@Test
	fun `a release feed is kept exactly as written`() {
		val feed = "https://github.com/OahzOb/inhuman/releases/latest/download"
		assertEquals(feed, normalizeUpdateServerUrl(feed))
		val mirror = "https://ghfast.top/https://github.com/OahzOb/inhuman/releases/latest/download"
		assertEquals(mirror, normalizeUpdateServerUrl(mirror))
	}

	@Test
	fun `a bare address is the user's dev server`() {
		assertEquals("http://192.168.71.14:8787", normalizeUpdateServerUrl("192.168.71.14"))
		assertEquals("http://192.168.71.14:8787", normalizeUpdateServerUrl("192.168.71.14:8787"))
		assertEquals("http://100.115.234.81:8787", normalizeUpdateServerUrl("100.115.234.81"))
	}

	@Test
	fun `a list keeps its order and drops duplicates`() {
		val urls = normalizeUpdateServerUrls(
			"https://github.com/OahzOb/inhuman/releases/latest/download\n192.168.71.14",
		)
		assertEquals(
			listOf(
				"https://github.com/OahzOb/inhuman/releases/latest/download",
				"http://192.168.71.14:8787",
			),
			urls,
		)
	}

	@Test
	fun `unusable lines are dropped, not fatal`() {
		val urls = normalizeUpdateServerUrls("192.168.71.14\nnot a url\n")
		assertEquals(listOf("http://192.168.71.14:8787"), urls)
		assertTrue(normalizeUpdateServerUrls("").isEmpty())
		assertNull(normalizeUpdateServerUrl("   "))
	}

	@Test
	fun `the endpoints carry every update address, first as the display value`() {
		val endpoints = resolveServerEndpoints(
			updateRaw = "https://github.com/OahzOb/inhuman/releases/latest/download\n192.168.71.14",
			uploadRaw = null,
			legacyRaw = null,
		)
		assertEquals(
			"https://github.com/OahzOb/inhuman/releases/latest/download",
			endpoints.updateBaseUrl,
		)
		assertEquals(2, endpoints.updateBaseUrls.size)
	}

	@Test
	fun `a stored list reloads as the same list`() {
		val stored = joinUpdateServerUrls(
			listOf("https://example.test/feed", "http://192.168.1.5:8787"),
		)
		assertEquals(
			listOf("https://example.test/feed", "http://192.168.1.5:8787"),
			normalizeUpdateServerUrls(stored),
		)
	}
}
