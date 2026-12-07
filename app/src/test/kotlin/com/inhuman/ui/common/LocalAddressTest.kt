package com.inhuman.ui.common

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The one rule for "is this the user's own network".
 *
 * It decides whether **cleartext http** is allowed, for two fields a few
 * centimetres apart in the same Settings dialog: the update address and the
 * upload address. They used to disagree about Tailscale -- the upload field
 * accepted `100.64.0.0/10` and the update field did not -- which is exactly the
 * pair someone fills in when they run their own server over a tailnet.
 */
class LocalAddressTest {

	@Test
	fun `tailscale's address space counts, and so does its mDNS name`() {
		assertTrue(isLocalAddress("100.115.234.81"))
		assertTrue(isLocalAddress("100.64.0.1"))
		assertTrue(isLocalAddress("100.127.255.254"))
		assertTrue(isLocalAddress("zby-mx.tail1234.ts.net"))
		assertTrue(isLocalAddress("fd7a:115c:a1e0::1"))
	}

	@Test
	fun `ordinary private networks count`() {
		assertTrue(isLocalAddress("192.168.71.14"))
		assertTrue(isLocalAddress("10.0.2.2"))
		assertTrue(isLocalAddress("172.16.0.1"))
		assertTrue(isLocalAddress("127.0.0.1"))
		assertTrue(isLocalAddress("localhost"))
		assertTrue(isLocalAddress("printer.local"))
	}

	@Test
	fun `a public address does not`() {
		assertFalse(isLocalAddress("8.8.8.8"))
		assertFalse(isLocalAddress("1.1.1.1"))
		// 100.200.x is outside the carrier-grade NAT block Tailscale uses.
		assertFalse(isLocalAddress("100.200.0.1"))
		assertFalse(isLocalAddress("github.com"))
		// The IPv6 prefix check needs a colon, or a host named `fc2…` would read
		// as a unique-local address.
		assertFalse(isLocalAddress("fc2.example.com"))
		assertFalse(isLocalAddress(""))
	}
}
