package com.inhuman.updates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The upload address field: several addresses, and the dev server's port.
 *
 * These are the two things someone types by hand every time, so the rules are
 * pinned here rather than discovered as a failed upload: a bare LAN address
 * means `http://` on 8787, an explicit port is kept, a list is tried in the
 * order it was written, and a half-typed line does not disable the working ones.
 */
class UploadServerUrlsTest {

	@Test
	fun `a bare address gets http and the dev server port`() {
		assertEquals("http://192.168.1.20:8787", normalizeUploadServerUrl("192.168.1.20"))
		// A Tailscale address is private too, which is why the usual remote case
		// works without a scheme.
		assertEquals("http://100.115.234.81:8787", normalizeUploadServerUrl("100.115.234.81"))
		// A bare hostname is refused: cleartext is allowed only for a local
		// address, and a name could resolve anywhere (the same rule GuardedHttp
		// applies). The field says so by doing nothing rather than by failing an
		// upload later.
		assertNull(normalizeUploadServerUrl("zby-mx"))
	}

	@Test
	fun `an explicit port is kept`() {
		assertEquals("http://192.168.1.20:9000", normalizeUploadServerUrl("http://192.168.1.20:9000"))
		assertEquals("http://192.168.1.20:8787", normalizeUploadServerUrl("http://192.168.1.20:8787"))
	}

	@Test
	fun `https without a port also defaults, because the dev server is the target`() {
		assertEquals("https://example.test:8787", normalizeUploadServerUrl("https://example.test"))
	}

	@Test
	fun `a list keeps its order and drops duplicates`() {
		val urls = normalizeUploadServerUrls(
			"192.168.1.20\nhttp://100.115.234.81:8787, 192.168.1.20",
		)
		assertEquals(
			listOf("http://192.168.1.20:8787", "http://100.115.234.81:8787"),
			urls,
		)
	}

	@Test
	fun `unusable lines are dropped, not fatal`() {
		val urls = normalizeUploadServerUrls("192.168.1.20\nnot a url\n")
		assertEquals(listOf("http://192.168.1.20:8787"), urls)
		assertTrue(normalizeUploadServerUrls("").isEmpty())
	}

	@Test
	fun `a stored list reloads as the same list`() {
		val stored = joinUploadServerUrls(
			listOf("http://192.168.1.20:8787", "http://100.115.234.81:8787"),
		)
		assertEquals(
			listOf("http://192.168.1.20:8787", "http://100.115.234.81:8787"),
			normalizeUploadServerUrls(stored),
		)
	}

	@Test
	fun `the endpoints carry every address, with the first as the display value`() {
		val endpoints = resolveServerEndpoints(
			updateRaw = "https://github.com/OahzOb/inhuman/releases/latest/download",
			uploadRaw = "192.168.1.20\n100.115.234.81",
			legacyRaw = null,
		)
		assertEquals("http://192.168.1.20:8787", endpoints.uploadBaseUrl)
		assertEquals(2, endpoints.uploadBaseUrls.size)
		assertEquals(
			"https://github.com/OahzOb/inhuman/releases/latest/download",
			endpoints.updateBaseUrl,
		)
	}

	@Test
	fun `a single stored address from before the list still resolves`() {
		val endpoints = resolveServerEndpoints(
			updateRaw = null,
			uploadRaw = "http://192.168.1.20:8787",
			legacyRaw = null,
		)
		assertEquals(listOf("http://192.168.1.20:8787"), endpoints.uploadBaseUrls)
	}

	@Test
	fun `the update address is not given a default port`() {
		// Appending 8787 to a release feed would break the one address that has
		// to resolve from anywhere; the default is for the upload target only.
		assertNull(normalizeUploadServerUrl(""))
		assertEquals(
			"https://github.com/OahzOb/inhuman/releases/latest/download",
			resolveServerEndpoints(
				updateRaw = "https://github.com/OahzOb/inhuman/releases/latest/download",
				uploadRaw = null,
				legacyRaw = null,
			).updateBaseUrl,
		)
	}
}
