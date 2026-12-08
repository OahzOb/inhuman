package com.inhuman.updates

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.net.URI

/**
 * What the LAN/Tailscale update endpoint says is available.
 *
 * The manifest is deliberately tiny and static: the app is sideloaded, so the
 * only thing that needs to be reachable is one JSON file and one APK. There is
 * no account, no release service and no server-side state to keep.
 */
data class UpdateInfo(
	val versionCode: Long,
	val versionName: String,
	val apkUrl: String,
	val sha256: String,
	val notes: String,
)

private val json = Json { ignoreUnknownKeys = true; isLenient = true }
private val SHA256 = Regex("^[0-9a-f]{64}$")

/**
 * Trim and validate a server base URL.
 *
 * A trailing slash is removed so `base + "/update.json"` never produces a
 * double slash. Public hosts must use HTTPS; HTTP is accepted only for
 * addresses that are already on a private network, a Tailscale CGNAT address
 * or a Tailscale MagicDNS name. That keeps a typo from silently sending a log
 * or an update request in clear text across the internet.
 */
fun normalizeServerUrl(raw: String): String? {
	val text = raw.trim()
	if (text.isEmpty()) return null
	val uri = runCatching { URI(text) }.getOrNull() ?: return null
	val scheme = uri.scheme?.lowercase() ?: return null
	if (scheme != "http" && scheme != "https") return null
	if (uri.host.isNullOrBlank()) return null
	if (uri.userInfo != null) return null
	if (uri.query != null || uri.fragment != null) return null
	if (scheme == "http" && !isAllowedCleartext(uri)) return null
	return text.trimEnd('/')
}

/**
 * One upload address, with the dev server's default port and an optional scheme.
 *
 * The upload target is almost always `tools/dev-server.py`, which listens on
 * 8787 and is typed as a bare LAN address, so "192.168.1.20" means
 * `http://192.168.1.20:8787`. Requiring both every time was friction that
 * prevented no failure. The *update* address deliberately does not get this
 * treatment: a public release feed has no port, and appending one would break
 * the one address that must resolve from anywhere.
 */
fun normalizeUploadServerUrl(raw: String): String? {
	val text = raw.trim()
	if (text.isEmpty()) return null
	val withScheme = if (text.contains("://")) text else "http://$text"
	val normalized = normalizeServerUrl(withScheme) ?: return null
	val uri = runCatching { URI(normalized) }.getOrNull() ?: return null
	return if (uri.port == -1) "$normalized:8787" else normalized
}

/**
 * Several upload addresses, in the order they should be tried.
 *
 * A phone changes networks: the LAN address works at home, the Tailscale one
 * away from it, and a second dev machine may be running elsewhere. The field
 * takes any mix of commas, spaces and newlines; unusable lines are dropped
 * rather than failing the whole field, because a half-typed line while someone
 * edits should not silently disable the working ones.
 */
fun normalizeUploadServerUrls(raw: String): List<String> =
	raw.split(',', ';', ' ', '\n', '\r', '\t')
		.mapNotNull { normalizeUploadServerUrl(it) }
		.distinct()

/** What is stored: one address per line, so a reloaded field reads as a list. */
fun joinUploadServerUrls(urls: List<String>): String = urls.joinToString("\n")
/**
 * One update address.
 *
 * A feed needs no port and is always https. A **local** update server is typed
 * the way the upload one is -- `192.168.71.14:8787`, no scheme -- so a bare
 * address is read as the dev server: http, port 8787. Anything with a scheme
 * goes through the ordinary rule, which is what keeps the GitHub mirrors exact.
 */
fun normalizeUpdateServerUrl(raw: String): String? {
	val text = raw.trim()
	if (text.isEmpty()) return null
	return if (text.contains("://")) normalizeServerUrl(text) else normalizeUploadServerUrl(text)
}

/** Several update addresses, tried in the order they were written. */
fun normalizeUpdateServerUrls(raw: String): List<String> =
	raw.split(',', ';', ' ', '\n', '\r', '\t')
		.mapNotNull { normalizeUpdateServerUrl(it) }
		.distinct()

/** What is stored: one address per line. */
fun joinUpdateServerUrls(urls: List<String>): String = urls.joinToString("\n")
fun updateManifestUrl(base: String): String = "$base/update.json"

/**
 * Release endpoints the settings screen offers as one-tap presets.
 *
 * The project publishes its own releases on GitHub, and the stable asset URL
 * `releases/latest/download` always resolves to the newest release, so a
 * phone's configured address never has to change between versions. Direct
 * GitHub asset downloads are unreliable from mainland China (measured at
 * ~13 KB/s with connection resets), while the two mirrors fetch the same
 * assets from the same release; they are listed after the canonical host in
 * measured speed order. The mirrors are third parties, which is why they are
 * a fallback and not the only address: the APK's signature and SHA-256 are
 * still verified, so a mirror cannot change what gets installed.
 *
 * These are presets in the settings UI, not hidden network calls: choosing one
 * only fills the same server-address field the user could type, and the field
 * remains visible and editable.
 */
val BUILT_IN_UPDATE_URLS: List<String> = listOf(
	"https://github.com/OahzOb/inhuman/releases/latest/download",
	"https://gh-proxy.com/https://github.com/OahzOb/inhuman/releases/latest/download",
	"https://ghfast.top/https://github.com/OahzOb/inhuman/releases/latest/download",
)

/**
 * The two server addresses the app keeps, each independently configured.
 *
 * Null means "not configured". Keeping them separate is the point: an update
 * can come from the public release feed while a log upload goes to a dev
 * server on the LAN or Tailscale, and pointing either at the other would
 * produce a 404 rather than a useful error.
 */
data class ServerEndpoints(
	val updateBaseUrl: String?,
	val uploadBaseUrl: String?,
	/** Every configured upload address, in the order the user wrote them. */
	val uploadBaseUrls: List<String> = listOfNotNull(uploadBaseUrl),
	/** Every configured update address, in the order the user wrote them. */
	val updateBaseUrls: List<String> = listOfNotNull(updateBaseUrl),
)

/**
 * Resolve the two addresses, including installs from before the split.
 *
 * The legacy single address is consulted only when neither new key exists. If
 * it is a release feed it becomes the update address **only** -- the feeds
 * serve releases and have no `/log` or `/conversation` endpoint, so carrying it
 * into the upload field would turn every upload into a 404 that reads like a
 * broken server. Any other legacy address (a LAN/Tailscale dev server) becomes
 * both, which is exactly what it already served.
 */
fun resolveServerEndpoints(
	updateRaw: String?,
	uploadRaw: String?,
	legacyRaw: String?,
): ServerEndpoints {
	val updates = normalizeUpdateServerUrls(updateRaw.orEmpty())
	val update = updates.firstOrNull()
	val uploads = normalizeUploadServerUrls(uploadRaw.orEmpty())
	val upload = uploads.firstOrNull()
	// Any stored new key means the split has happened. Falling back to the
	// legacy value here would resurrect an address the user cleared.
	if (update != null || upload != null) return ServerEndpoints(update, upload, uploads, updates)
	val legacy = normalizeServerUrl(legacyRaw.orEmpty())
		?: return ServerEndpoints(null, null)
	val legacyUpload = legacy.takeUnless { isReleaseFeedUrl(it) }
	return ServerEndpoints(
		updateBaseUrl = legacy,
		uploadBaseUrl = legacyUpload,
		uploadBaseUrls = listOfNotNull(legacyUpload),
		updateBaseUrls = listOfNotNull(legacy),
	)
}

/** Whether [url] is one of the public release feeds, which serve updates only. */
fun isReleaseFeedUrl(url: String): Boolean =
	BUILT_IN_UPDATE_URLS.any { it == url.trimEnd('/') }

fun logUploadUrl(base: String): String = "$base/log"

/**
 * One conversation, deliberately not the diagnostics endpoint.
 *
 * The two bodies have different content and different retention: `/log` is
 * metadata with no message text, while a conversation is the transcript
 * itself. Keeping the paths separate makes the consent text and the server's
 * storage directory unambiguous.
 */
fun conversationUploadUrl(base: String): String = "$base/conversation"

fun isNewerVersion(remote: Long, current: Long): Boolean = remote > current

/**
 * Parse `update.json`.
 *
 * A missing field is a refusal rather than a default. In particular the
 * SHA-256 is required: an update endpoint that cannot state the hash is not
 * trusted to hand the app an APK, even if the APK's signature is checked
 * later. Relative URLs are resolved against the manifest's own base, so the
 * server can be moved without editing the file.
 */
fun parseUpdateInfo(text: String, baseUrl: String): UpdateInfo? {
	val root = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
		?: return null
	val versionCode = root["versionCode"]?.jsonPrimitive?.longOrNull ?: return null
	if (versionCode <= 0) return null
	val versionName = root["versionName"]?.jsonPrimitive?.contentOrNull
		?.takeIf { it.isNotBlank() }
		?: versionCode.toString()
	val rawUrl = root["url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
		?: return null
	val apkUrl = resolveUpdateUrl(baseUrl, rawUrl) ?: return null
	val sha = root["sha256"]?.jsonPrimitive?.contentOrNull
		?.trim()
		?.lowercase()
		?.takeIf { SHA256.matches(it) }
		?: return null
	val notes = root["notes"]?.jsonPrimitive?.contentOrNull.orEmpty()
	return UpdateInfo(
		versionCode = versionCode,
		versionName = versionName,
		apkUrl = apkUrl,
		sha256 = sha,
		notes = notes,
	)
}

/** Resolve an absolute or relative APK URL against the manifest base. */
fun resolveUpdateUrl(baseUrl: String, raw: String): String? {
	val text = raw.trim()
	if (text.isEmpty()) return null
	val absolute = runCatching { URI(text) }.getOrNull()
	val uri = if (absolute != null && absolute.scheme != null) {
		absolute
	} else {
		// A manual join rather than `URI.resolve`: resolution treats a repeated
		// slash in a path as redundant and collapses it, so the mirror base
		// `https://gh-proxy.com/https://github.com/...` turned its inner
		// `https://` into `https:/` and named a URL the mirror only accepted by
		// accident. The release script writes a plain file name, so the join is
		// the whole rule; a path from the host root is also supported.
		val base = baseUrl.trim()
		val joined = when {
			// Not produced by the release script; refused rather than guessed.
			text.startsWith("//") -> return null
			text.startsWith("/") -> {
				val host = runCatching { URI(base) }.getOrNull()
				if (host?.scheme.isNullOrBlank() || host.rawAuthority.isNullOrBlank()) return null
				"${host.scheme}://${host.rawAuthority}$text"
			}
			else -> base.trimEnd('/') + "/" + text
		}
		runCatching { URI(joined) }.getOrNull() ?: return null
	}
	val scheme = uri.scheme?.lowercase() ?: return null
	if (scheme != "http" && scheme != "https") return null
	if (uri.host.isNullOrBlank()) return null
	if (scheme == "http" && !isAllowedCleartext(uri)) return null
	return uri.toString()
}

/** Whether [url] may be used over plain HTTP. */
fun isAllowedCleartextUrl(url: String): Boolean {
	val uri = runCatching { URI(url) }.getOrNull() ?: return false
	return when (uri.scheme?.lowercase()) {
		"https" -> true
		"http" -> isAllowedCleartext(uri)
		else -> false
	}
}

private fun isAllowedCleartext(uri: URI): Boolean {
	val host = uri.host?.removeSurrounding("[", "]") ?: return false
	// One rule with the media endpoints (`isLocalAddress`): the same dialog
	// holds the update and the upload address, and they used to disagree about
	// Tailscale's 100.64.0.0/10 -- which is exactly the address someone points
	// both at when they run their own server over a tailnet.
	return com.inhuman.ui.common.isLocalAddress(host)
}
