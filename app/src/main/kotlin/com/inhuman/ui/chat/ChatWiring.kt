package com.inhuman.ui.chat

import android.content.Context
import androidx.activity.ComponentActivity
import com.inhuman.AppCapabilities
import com.inhuman.TurnNotifications
import com.inhuman.TurnStatus
import com.inhuman.core.ai.bilibili.BilibiliCredentials
import com.inhuman.core.ai.tieba.TiebaCredentials
import com.inhuman.core.ai.ssh.SshClient
import com.inhuman.core.ai.ssh.SshLimits
import com.inhuman.core.data.AgentRepository
import com.inhuman.core.data.ConversationRepository
import com.inhuman.core.data.secret.SecureStore
import com.inhuman.web.BilibiliReadProvider
import com.inhuman.web.TiebaReadProvider
import com.inhuman.web.LocalWebProviders
import com.inhuman.web.WebToolProviders
import com.inhuman.web.WebViewPageRenderer
import java.io.File

/**
 * The one place a [ChatViewModel]'s dependency graph is built.
 *
 * It used to live inside `MainActivity`'s composition. A timed run is the same
 * turn started by a `Worker`, and two copies of these twenty seams would drift:
 * the worker would quietly lose a capability the screen has, or acquire one it
 * does not. The optional renderers are the only difference -- Compose needs an
 * attached activity, and a headless run has none -- so a missing renderer
 * removes the tool that needs it rather than failing later.
 */
fun chatViewModel(
	context: Context,
	repository: ConversationRepository,
	agents: AgentRepository,
	secure: SecureStore,
	conversationId: String,
	/** `rp_preview` paints through the activity's window; null headless. */
	scenePageRenderer: ScenePageRenderer? = null,
	/** The WebView for `web_fetch_local`'s render mode; null headless. */
	pageRenderer: WebViewPageRenderer? = null,
	onTurnStatus: (TurnStatus) -> Unit = {},
	/** True for a timed run: no approval can be asked, no consent can be given. */
	unattended: Boolean = false,
): ChatViewModel {
	val app = context.applicationContext
	// One SSH client per view model: it owns only the TOFU host-key file, never
	// credentials. The exec and SFTP seams share it so both use one
	// known_hosts.
	val ssh = SshClient(File(app.filesDir, "ssh/known_hosts"))
	return ChatViewModel(
		context = app,
		repository = repository,
		agents = agents,
		secure = secure,
		conversationId = conversationId,
		scenePageRenderer = scenePageRenderer,
		searchProvider = { WebToolProviders.search(secure) },
		fetchProvider = { WebToolProviders.fetch(secure) },
		localSearchProvider = { LocalWebProviders.search(secure) },
		localSearchFallback = { LocalWebProviders.searchFallback(secure) },
		localFetchProvider = {
			pageRenderer?.let { renderer -> LocalWebProviders.fetch(secure, renderer) }
		},
		localSearchEnabled = { LocalWebProviders.searchEnabled(secure) },
		localFetchEnabled = { LocalWebProviders.fetchEnabled(secure) },
		bilibiliReadService = {
			BilibiliReadProvider.service {
				BilibiliCredentials.fromStoredJson(secure.get(SecureStore.KEY_BILIBILI_SESSION))
			}
		},
		bilibiliEnabled = { secure.get(SecureStore.KEY_BILIBILI_TOOL_ENABLED) == "1" },
		bilibiliLoggedIn = {
			BilibiliCredentials.fromStoredJson(secure.get(SecureStore.KEY_BILIBILI_SESSION)) != null
		},
		tiebaReadService = {
			TiebaReadProvider.service {
				TiebaCredentials.fromStoredJson(secure.get(SecureStore.KEY_TIEBA_SESSION))
			}
		},
		tiebaEnabled = { secure.get(SecureStore.KEY_TIEBA_TOOL_ENABLED) == "1" },
		sshTransport = ssh,
		sshFileTransport = ssh,
		sshToolEnabled = { secure.get(SecureStore.KEY_SSH_TOOL_ENABLED) == "1" },
		downloadEnabled = { secure.get(SecureStore.KEY_DOWNLOAD_TOOL_ENABLED) == "1" },
		sshLimits = {
			SshLimits.fromStored(
				commandTimeoutSeconds = secure.get(SecureStore.KEY_SSH_COMMAND_TIMEOUT_SECONDS),
				outputBytes = secure.get(SecureStore.KEY_SSH_OUTPUT_BYTES),
				listEntries = secure.get(SecureStore.KEY_SSH_LIST_ENTRIES),
				readBytes = secure.get(SecureStore.KEY_SSH_READ_BYTES),
			)
		},
		workspaceToolsEnabled = { AppCapabilities.workspaceOk },
		visionEnabled = { secure.get(SecureStore.KEY_VISION_TOOL_ENABLED) == "1" },
		suggestionsEnabled = { secure.get(SecureStore.KEY_SUGGESTIONS_ENABLED) == "1" },
		onTurnStatus = onTurnStatus,
		unattended = unattended,
	)
}

/** The activity-owned half of the wiring, kept out of the call sites. */
fun scenePageRenderer(context: Context): ScenePageRenderer? =
	(context as? ComponentActivity)?.let(::ScenePageRenderHost)

/** A process-owned WebView renderer; a timed run passes null instead. */
fun pageRenderer(context: Context): WebViewPageRenderer =
	WebViewPageRenderer(context.applicationContext)

/** The status callback the UI uses; a timed run owns its notification. */
fun turnNotifications(context: Context): (TurnStatus) -> Unit =
	{ status -> TurnNotifications.update(context.applicationContext, status) }
