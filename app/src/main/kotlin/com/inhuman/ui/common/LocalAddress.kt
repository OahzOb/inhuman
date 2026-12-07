package com.inhuman.ui.common

/**
 * Whether [host] is an address on the user's own network.
 *
 * One rule, two callers, because they had drifted: the media endpoints accepted
 * Tailscale's `100.64.0.0/10` and the update address did not, so pointing the
 * updater at `http://100.x.y.z:8787` was silently refused while the upload field
 * beside it accepted the same string. A user configuring "my own server over
 * Tailscale" hits both fields in the same dialog.
 *
 * The list is deliberately closed -- localhost, mDNS, the Tailscale name and
 * address space, RFC1918 and link-local -- because the caller is deciding
 * whether to permit **cleartext** http. A name that is not on it needs https:
 * "it is probably my LAN" is not a decision this function can make for a string.
 */
internal fun isLocalAddress(host: String): Boolean {
	val name = host.trim().lowercase().removeSurrounding("[", "]")
	if (name.isEmpty()) return false
	if (name == "localhost" || name.endsWith(".localhost")) return true
	// MagicDNS hands out `name.tailnet.ts.net`; `*.local` is mDNS on the LAN.
	if (name.endsWith(".local") || name.endsWith(".ts.net")) return true
	val parts = name.split('.')
	if (parts.size == 4) {
		val octets = parts.map { part ->
			if (part.isEmpty() || !part.all(Char::isDigit)) return false
			part.toIntOrNull()?.takeIf { it in 0..255 } ?: return false
		}
		val (a, b) = octets[0] to octets[1]
		return a == 127 || a == 10 || (a == 172 && b in 16..31) ||
			(a == 192 && b == 168) || (a == 169 && b == 254) ||
			// Tailscale and other overlay networks live here, not in RFC1918.
			(a == 100 && b in 64..127)
	}
	// IPv6 literals are the only names with a colon. Without the guard a public
	// name such as `fc2.example.com` reads as `fc00::/7` and becomes local.
	if (!name.contains(':')) return false
	return name == "::1" || name.startsWith("fe80:") ||
		name.startsWith("fc") || name.startsWith("fd") ||
		// The Tailscale interface's own prefix, which is not an ordinary ULA.
		name.startsWith("fd7a:115c:a1e0:")
}
