package com.inhuman.core.data.secret

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.inhuman.core.common.diag.Diag
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Stores secrets encrypted with a key held in the Android Keystore.
 *
 * ## Why not `EncryptedSharedPreferences`
 *
 * `androidx.security:security-crypto` is the obvious choice and it is in
 * perpetual alpha, with the library's own documentation warning against
 * building on it. This is roughly a hundred lines and has no such caveat, so
 * the dependency is not worth taking.
 *
 * ## What this actually protects against
 *
 * The Keystore key is generated inside the secure element or TEE where present,
 * so **the key material never enters the app's memory or its files**. An
 * attacker who reads the app's data directory -- through a backup, an
 * `adb backup`, a filesystem image, or a rooted device -- finds ciphertext and
 * no key.
 *
 * What it does **not** protect against: code running as this app on a live,
 * unlocked device. Such code can ask the Keystore to decrypt, because the
 * Keystore authorises by app identity, not by intent. That is a real limit and
 * the honest reason this is described as protection for data at rest rather
 * than a vault.
 *
 * ## What is stored
 *
 * `prefs` is a plain `SharedPreferences` and holds only `iv:ciphertext`, both
 * Base64. Nothing about the scheme is secret except the Keystore key.
 */
class SecureStore(
	context: Context,
	private val prefsName: String = "inhuman.secure",
) : SecretStore {

	private val prefs = context.applicationContext
		.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

	/**
	 * The Keystore key, held once per process.
	 *
	 * ## Why this is cached
	 *
	 * [secretKey] used to do `KeyStore.load(null)` and `getEntry` on **every**
	 * access, and an access happens on the main thread at the points a user
	 * actually waits on: opening a chat screen (`refreshConfiguration` asks
	 * twice), and pressing Send, where the key is read before the spinner
	 * appears. Each of those is a round trip into the keystore daemon.
	 *
	 * Holding the `SecretKey` handle does not weaken the reason the key can
	 * become unusable. The ciphertext is still decrypted on every call, so a
	 * key that has been invalidated -- device credential removed, app data
	 * restored onto another device -- still fails inside `doFinal`, and [get]
	 * still answers null so the caller can prompt again. What is cached is the
	 * handle, not any plaintext.
	 */
	@Volatile
	private var cachedKey: SecretKey? = null

	/** The key, generated on first use and reused after. */
	private fun secretKey(): SecretKey {
		cachedKey?.let { return it }
		return synchronized(this) {
			cachedKey ?: loadOrCreateKey().also { cachedKey = it }
		}
	}

	private fun loadOrCreateKey(): SecretKey {
		val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
		(keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)
			?.let { return it.secretKey }

		val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
		generator.init(
			KeyGenParameterSpec.Builder(
				KEY_ALIAS,
				KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
			)
				.setBlockModes(KeyProperties.BLOCK_MODE_GCM)
				.setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
				// No setUserAuthenticationRequired: requiring a credential to
				// read an API key would mean a prompt every time the app
				// foregrounds, which is the wrong trade for this app. It also
				// means the key survives a screen lock, which is what a user
				// expects from "I entered it once".
				.build(),
		)
		return generator.generateKey()
	}

	override fun put(key: String, value: String) {
		val cipher = Cipher.getInstance(TRANSFORMATION)
		cipher.init(Cipher.ENCRYPT_MODE, secretKey())

		val ciphertext = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
		// The IV is generated per encryption and must be stored alongside: GCM
		// is catastrophically broken by IV reuse under one key, so it can never
		// be a constant.
		val encoded = b64(cipher.iv) + ":" + b64(ciphertext)
		prefs.edit().putString(key, encoded).apply()
	}

	override fun get(key: String): String? {
		val stored = prefs.getString(key, null) ?: return null
		val parts = stored.split(':', limit = 2)
		if (parts.size != 2) return null

		return try {
			val cipher = Cipher.getInstance(TRANSFORMATION)
			cipher.init(
				Cipher.DECRYPT_MODE,
				secretKey(),
				GCMParameterSpec(TAG_BITS, unb64(parts[0])),
			)
			String(cipher.doFinal(unb64(parts[1])), Charsets.UTF_8)
		} catch (e: Exception) {
			// A value that will not decrypt is a value we cannot use: the key
			// was invalidated (device credential removed, app data restored to
			// a different device) or the blob is corrupt. Returning null lets
			// the caller re-prompt, which is the only recovery there is. The
			// alternative -- throwing -- turns a recovered-from backup into an
			// app that will not start.
			//
			// Logged because the visible symptom is "the app forgot my key",
			// which is otherwise indistinguishable from never having saved it.
			// The value is not logged; only the name of the entry.
			Diag.w("secret", "cannot decrypt stored entry '$key'", e)
			null
		}
	}

	override fun remove(key: String) {
		prefs.edit().remove(key).apply()
	}

	override fun has(key: String): Boolean = prefs.contains(key)

	/**
	 * Whether a secret is present, decryptable, **and non-empty**.
	 *
	 * The name used to be the only thing accurate about it: it was
	 * `get(key) != null`, so a stored-but-empty value read as configured while
	 * `send()` rejected it -- the composer enabled, the turn refused, and
	 * nothing on screen explaining the disagreement.
	 *
	 * The settings screen cannot produce that state (`SettingsViewModel.save()`
	 * removes the key when the field is blank), so nothing in the app reaches it
	 * today. It is fixed anyway because `get` is public and the invariant it
	 * encodes is the one the callers already assume: `ChatViewModel` uses this
	 * answer to decide whether the composer is usable.
	 */
	override fun hasUsable(key: String): Boolean = !get(key).isNullOrBlank()

	/**
	 * Whether a new conversation starts as a continuous session.
	 *
	 * **On unless stored as `"0"`.** The product decision made continuous
	 * sessions the default for new conversations, so absence means on. Reading
	 * `!= "0"` also means a value that cannot be decrypted -- [get] answers
	 * null in that case -- reads as on rather than silently turning the
	 * feature off.
	 */
	fun newConversationContinuous(): Boolean = get(KEY_NEW_CONVERSATION_CONTINUOUS) != "0"

	/** Remember the user's choice for the next new conversation. */
	fun setNewConversationContinuous(enabled: Boolean) {
		put(KEY_NEW_CONVERSATION_CONTINUOUS, if (enabled) "1" else "0")
	}

	/**
	 * Whether the app opens straight into a new conversation.
	 *
	 * **Off unless stored as `"1"`.** The conversation list is the app's home --
	 * search, delete, the workshop entry and the backup reminder all live there --
	 * so landing on a chat is a preference, not the default. It is where the app
	 * starts, not what a conversation may do: no tool, approval or workspace
	 * boundary reads this.
	 */
	fun startInNewChat(): Boolean = get(KEY_START_IN_NEW_CHAT) == "1"

	fun setStartInNewChat(enabled: Boolean) {
		put(KEY_START_IN_NEW_CHAT, if (enabled) "1" else "0")
	}

	private fun b64(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.NO_WRAP)

	private fun unb64(text: String): ByteArray = Base64.decode(text, Base64.NO_WRAP)

	companion object {
		private const val ANDROID_KEYSTORE = "AndroidKeyStore"
		private const val KEY_ALIAS = "inhuman.secret.v1"
		private const val TRANSFORMATION = "AES/GCM/NoPadding"
		private const val TAG_BITS = 128

		/** Preference key for the DeepSeek API key. The shared constant. */
		const val KEY_DEEPSEEK_API_KEY = SecretStore.KEY_DEEPSEEK_API_KEY

		/** Search/fetch credentials, deliberately independent of the chat key. */
		const val KEY_WEB_DEEPSEEK_API_KEY = "web.deepseek.api_key"
		const val KEY_WEB_EXA_API_KEY = "web.exa.api_key"
		const val KEY_WEB_SEARCH_BACKEND = "web.search_backend"
		const val KEY_WEB_FETCH_BACKEND = "web.fetch_backend"

		/**
		 * The app's own (keyless) web tools. Two independent switches, both off
		 * by default, and the engine choice for the local search page.
		 */
		const val KEY_WEB_LOCAL_SEARCH_ENABLED = "web.local_search_enabled"
		const val KEY_WEB_LOCAL_FETCH_ENABLED = "web.local_fetch_enabled"
		const val KEY_WEB_LOCAL_SEARCH_ENGINE = "web.local_search_engine"

		/** The last voice chosen for reply read-aloud; absent means the default. */
		const val KEY_SPEECH_VOICE = "speech.reply.voice"

		/** Whether the one-time paid read-aloud notice has been confirmed. */
		const val KEY_SPEECH_REPLY_CONSENT = "speech.reply.consent"

		/** Whether a finished reply is read aloud automatically. */
		const val KEY_SPEECH_AUTO_READ = "speech.auto_read"

		/**
		 * Preference key for demo mode.
		 *
		 * Not a secret, but it lives here because it appears nowhere else and
		 * giving it its own storage layer would be worse than the mild
		 * misnomer.
		 */
		const val KEY_DEMO_MODE = "demo.mode"

		/**
		 * Whether `suggest_replies` exists as a tool at all.
		 *
		 * **Off unless stored as "1".** This is the first of two gates, the same
		 * shape SSH uses: the switch makes the tool visible to the picker, and
		 * the assistant still has to select it. The inline text block this
		 * replaced needed no gate because it cost no extra request; this one
		 * does, so absence must mean the default and the default is off.
		 *
		 * Like demo mode it is not a secret; it lives here only because this is
		 * the app's one small key-value store.
		 */
		const val KEY_SUGGESTIONS_ENABLED = "chat.suggestions_enabled"

		/**
		 * How a request marks when each user message was sent.
		 *
		 * Two values: the mode (`off`, `every`, `gap`) and the gap threshold in
		 * minutes. They are read when the wire history is assembled and never
		 * written into a message row, so this is request formatting, not
		 * conversation content. Not a secret; it lives here because this is the
		 * app's only small preference store.
		 *
		 * The mode falling back to "gap" on garbage is deliberate: an
		 * unreadable preference must not stop a send, and the Settings screen
		 * can always overwrite it.
		 */
		const val KEY_TIME_HINTS_MODE = "chat.time_hints_mode"
		const val KEY_TIME_HINTS_GAP_MINUTES = "chat.time_hints_gap_minutes"

		/**
		 * Whether a new conversation starts as a continuous session.
		 *
		 * **On unless stored as "0"** (the 2026-11-23 product decision). Like
		 * the preferences above it is not a secret; it lives here because this
		 * is the app's only small key-value store. The
		 * [newConversationContinuous] helper owns the default so call sites
		 * cannot each invent one.
		 */
		const val KEY_NEW_CONVERSATION_CONTINUOUS = "chat.new_conversation_continuous"

		/**
		 * Whether the app opens straight into a new conversation.
		 *
		 * **Off unless stored as "1".** Not a secret, but this is the app's only
		 * small key-value store; the [startInNewChat] helper owns the default so
		 * the launch path and the settings switch cannot disagree.
		 */
		const val KEY_START_IN_NEW_CHAT = "chat.start_in_new_chat"

		/**
		 * Whether the anonymous Bilibili read tools exist at all.
		 *
		 * **Off unless stored as "1".** The same two gates as SSH and
		 * suggestions: this switch makes the four tools visible to the pickers,
		 * and each assistant still has to select one. Reading a third-party
		 * site is an external data path the user chooses, so it is not on by
		 * default and the app does not carry a key for it -- the absence of a
		 * key is exactly why a switch is needed here where the paid web tools
		 * have a configured backend instead.
		 */
		const val KEY_BILIBILI_TOOL_ENABLED = "bilibili.tool_enabled"

		/**
		 * The optional read-only Bilibili account session, as one JSON document.
		 *
		 * Written only by Settings after a QR confirmation and removed by
		 * "unlink". It holds the two cookies read endpoints need (`SESSDATA`,
		 * `DedeUserID`) and **not** the write token; backups exclude this
		 * store, diagnostics never see it, and the Bilibili client reads it per
		 * request so unlinking takes effect immediately.
		 */
		const val KEY_BILIBILI_SESSION = "bilibili.session"

		/**
		 * Whether the anonymous Tieba read tools may be offered.
		 *
		 * **Off unless stored as "1".** The same shape as the Bilibili switch:
		 * it makes `tieba_forum`/`tieba_thread` visible to the pickers, and each
		 * assistant still has to select one. Reading a third-party site is an
		 * external data path the user chooses, not a default.
		 */
		const val KEY_TIEBA_TOOL_ENABLED = "tieba.tool_enabled"

		/**
		 * The optional read-only Baidu account session, as one JSON document.
		 *
		 * Written only by Settings after a QR confirmation and removed by
		 * "unlink". It holds `BDUSS` and the Tieba `STOKEN` (read paths only) and
		 * **not** the write/CSRF material; backups exclude this store,
		 * diagnostics never see it, and the Tieba client reads it per request so
		 * unlinking takes effect immediately. It is what makes thread pages
		 * after the first render.
		 */
		const val KEY_TIEBA_SESSION = "tieba.session"

		/**
		 * When the last encrypted backup was written, in epoch milliseconds.
		 *
		 * Not a secret; stored here with the other small preferences. `"0"` or
		 * absent means the user has never exported a backup.
		 */
		const val KEY_BACKUP_LAST_EXPORT_AT = "backup.last_export_at"

		/** The reminder period in days; `0` means off. */
		const val KEY_BACKUP_REMINDER_DAYS = "backup.reminder_days"

		/**
		 * The first launch this install tracked, so "never backed up" has a
		 * baseline. Without it the app would either nag on day one or never
		 * remind a user who has never exported.
		 */
		const val KEY_BACKUP_TRACKING_SINCE = "backup.tracking_since"

		/** Suppresses the in-app reminder until this instant after "Later". */
		const val KEY_BACKUP_SNOOZED_UNTIL = "backup.snoozed_until"

		/**
		 * Persistable SAF tree URI for one-tap encrypted backup exports.
		 *
		 * Not a secret and deliberately excluded from the backup archive itself:
		 * a SAF tree grant is bound to this install and device, so a restored
		 * device must pick its own folder.
		 */
		const val KEY_BACKUP_FOLDER_URI = "backup.folder_uri"

		/**
		 * Whether the SSH tool is available at all.
		 *
		 * Default off. This is the first of two gates: the assistant still has
		 * to opt in, and the first call in each conversation asks the user.
		 */
		const val KEY_SSH_TOOL_ENABLED = "ssh.tool_enabled"

		/**
		 * Whether the URL-download tool is available at all.
		 *
		 * Default off. Turning it on makes `download_url` selectable on an
		 * assistant; the first call in each conversation still asks for a
		 * capability acknowledgement, because the app then makes an outbound
		 * request the model chose and a URL can carry data out.
		 */
		const val KEY_DOWNLOAD_TOOL_ENABLED = "download.tool_enabled"

	/**
	 * Whether the agent may attach a workspace image to its own request.
	 *
	 * Off by default and separate from the workspace fence: the fence decides
	 * which files the agent can reach, this decides whether a picture among them
	 * is sent to the model provider. Reading a file is local; looking is not.
	 */
	const val KEY_VISION_TOOL_ENABLED = "vision.tool_enabled"

		/**
		 * User ceilings for SSH work. The model may only ask for less.
		 *
		 * Seconds for the command ceiling, bytes for output and reads, and a
		 * row count for listings. Stored here for the same reason as the SSH
		 * switch: they are app-wide settings with no room of their own.
		 */
		const val KEY_SSH_COMMAND_TIMEOUT_SECONDS = "ssh.command_timeout_seconds"
		const val KEY_SSH_OUTPUT_BYTES = "ssh.output_max_bytes"
		const val KEY_SSH_LIST_ENTRIES = "ssh.list_max_entries"
		const val KEY_SSH_READ_BYTES = "ssh.read_max_bytes"

		/**
		 * How many past turns' checkpoints a conversation keeps.
		 *
		 * Minimum 1: the current turn needs its own start checkpoint before a
		 * local mutation. The setting controls the history, not whether the
		 * current turn is safe to undo.
		 */
		const val KEY_SNAPSHOT_TURNS = "rollback.snapshot_turns"

		/**
		 * How many tool-call rounds one turn may run.
		 *
		 * A loop budget, not a capability: every tool still goes through the
		 * assistant's selection and the approval policy. Stored globally
		 * because the alternative -- another conversation column and a schema
		 * migration -- buys little for a setting a user changes rarely.
		 */
		const val KEY_TOOL_ROUNDS = "tools.max_rounds"
		const val KEY_TOOL_CALLS = "tools.max_calls"
		const val KEY_LAYOUT_PREFERENCE = "layout.preference"

		/**
		 * Accent palette, neutral surface family, dark/light choice and the
		 * skin.
		 *
		 * Presentation only: no tool, approval or capability reads any of these
		 * keys. They live here rather than in a separate preferences file
		 * because this is the app's only settings store, and a theme choice is
		 * no more secret than the layout preference beside it.
		 */
		const val KEY_THEME_PALETTE = "theme.palette"
		const val KEY_THEME_MODE = "theme.mode"
		const val KEY_SURFACE_FAMILY = "theme.surface"
		const val KEY_WORKBENCH_SKIN = "theme.skin"
	const val KEY_CONSOLE_SCHEME = "theme.console_scheme"

	/** Conversation text size step (`ChatTextSize` name). */
	const val KEY_CHAT_TEXT_SIZE = "chat.text_size"

		/**
		 * Base URL for update checks, and the separate base URL for uploads.
		 *
		 * Two keys rather than one because the useful deployment is two
		 * servers: updates from the public release feed (or any mirror), logs
		 * and conversations to a dev server on the LAN or Tailscale. Neither
		 * is a secret, but they are app-wide configuration and this is the only
		 * settings store; giving two strings their own storage would be worse
		 * than the mild misnomer. Both are validated before every use.
		 */
		const val KEY_UPDATE_SERVER_URL = "updates.server_url"
		const val KEY_AGENT_TITLE = "chat.agent_title"
		const val KEY_UPLOAD_SERVER_URL = "uploads.server_url"

		/**
		 * The single address releases before the split used for everything.
		 *
		 * Read only to migrate an upgraded install: a release-feed address
		 * becomes [KEY_UPDATE_SERVER_URL] alone (the feeds have no `/log`), and
		 * a LAN/Tailscale address becomes both. Every reader migrates and then
		 * removes it, so a cleared field cannot resurrect the old value.
		 */
		const val KEY_LOCAL_SERVER_URL = "local.server_url"
	}
}