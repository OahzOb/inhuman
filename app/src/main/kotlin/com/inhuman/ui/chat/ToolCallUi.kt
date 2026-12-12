package com.inhuman.ui.chat

/**
 * A tool call the model has asked for, on its way through the UI.
 *
 * Carries both the accumulated raw JSON and the parsed form, because they are
 * needed at different moments: the raw string while the arguments are still
 * streaming, and the parsed object once they are complete. Parsing early is the
 * classic mistake -- a fragment is not valid JSON.
 */
data class ToolCallUi(
	val index: Int,
	val id: String?,
	val name: String?,
	/** Raw fragments concatenated so far. Not valid JSON until complete. */
	val argumentsJson: String = "",
	/** Gemini's opaque signature for this call, when the provider returned one. */
	val thoughtSignature: String? = null,
	/** OpenAI Responses' `fc_...` item id, when the provider returned one. */
	val providerItemId: String? = null,
	val state: State = State.Streaming,
) {
	enum class State {
		/** Arguments still arriving. */
		Streaming,

		/** Complete, waiting for a decision or for execution. */
		Ready,

		/** Executing. */
		Running,

		/** Finished; see the result on the tool message. */
		Done,

		/** The user declined. */
		Declined,

		/** Execution failed. */
		Failed,
	}

	val displayName: String get() = name ?: "tool"
}

/**
 * A request for the user's consent.
 *
 * Held in state rather than raised as a modal as soon as it is detected: a
 * model may ask for several calls at once, and stacking dialogs on top of each
 * other is how a user ends up approving something they never read.
 */
data class PendingApproval(
	val messageId: String,
	val call: ToolCallUi,
	/** What the call would do, phrased for a human rather than for a model. */
	val summary: String,
	/**
	 * Which rule produced this question, already localised, or null when the
	 * tool's own requirement is the only reason and the caller chose not to
	 * name it.
	 *
	 * The user has to be able to tell a global rule from an assistant rule from
	 * a path rule: "a rule somewhere" is not actionable, and the three are
	 * edited on different screens. When two sources tie, all of them are named
	 * because the composition rule has no single winner.
	 */
	val rule: String? = null,
	/**
	 * Redacted arguments for the dialog, when the raw JSON contains a secret.
	 *
	 * SSH arguments can carry a password or private key. The approval dialog
	 * must show the command, not the credential, so the view model supplies a
	 * safe rendering here. Null means the raw JSON is safe to display.
	 */
	val details: String? = null,
)

/**
 * The once-per-conversation SSH acknowledgement.
 *
 * Separate from [PendingApproval]: this is a capability grant, not a question
 * about one call. The first call's host and operation are shown because they
 * are the most concrete warning available, but allowing this allows every
 * later SSH call in the conversation -- commands and file transfers alike.
 */
data class SshConsent(
	val messageId: String,
	val call: ToolCallUi,
	val host: String,
	val username: String,
	/** The first command, or the two paths and direction of the first transfer. */
	val operation: String,
	/** Whether `ssh_exec` is part of this conversation's selection. */
	val canExec: Boolean = false,
	/** Whether `ssh_upload` is part of this conversation's selection. */
	val canUpload: Boolean = false,
	/** Whether `ssh_write_file` is part of this conversation's selection. */
	val canWriteFile: Boolean = false,
	/** Present only when the model supplied an explicit host-key pin. */
	val hostKeyFingerprint: String? = null,
)

/**
 * The once-per-conversation URL-download acknowledgement.
 *
 * Separate from [SshConsent] and from [PendingApproval]: it is a capability
 * grant for one new outbound path. The first URL and its host are shown because
 * they are the most concrete warning available, but allowing this allows the
 * app to fetch any public https URL the model names for the rest of the
 * conversation -- which is why the dialogue also says that a URL can carry data
 * out.
 */
data class DownloadConsent(
	val messageId: String,
	val call: ToolCallUi,
	/** The validated URL, shown whole so the user can see what is being fetched. */
	val url: String,
	/** The host, for the one-line summary and the diagnostics line. */
	val host: String,
)

/**
 * The once-per-conversation acknowledgement for `web_fetch_local`.
 *
 * The same capability as [DownloadConsent] -- the model names a URL and the app
 * requests it from the device's network for free -- so it has the same shape:
 * one acknowledgement, the first URL and host shown, then the ordinary policy.
 * The difference the copy must carry is that the page's *text* enters the
 * conversation, and that the request leaves from this phone (a VPN changes what
 * is reachable).
 */
data class LocalFetchConsent(
	val messageId: String,
	val call: ToolCallUi,
	/** The validated URL, shown whole so the user can see what is being fetched. */
	val url: String,
	/** The host, for the one-line summary and the diagnostics line. */
	val host: String,
	/** Whether the first call asked for the browser engine as well. */
	val render: Boolean = false,
)

/**
 * The authorization for the workshop's rehearsal runs.
 *
 * Not a capability grant: a rehearsal adds no tool, file or network path the
 * conversation did not already have. What it adds is *spending* -- every
 * provider request is one completion -- so the dialogue names the
 * provider/model and lets the user choose what one authorization buys: a
 * counted grant from [choices], or no limit at all. A prompt trial spends one
 * request; a scene rehearsal spends about two per round (the simulated player
 * and the character). The chosen grant is persisted per conversation and
 * revoked from the chat menu, the same shape as the other grants.
 *
 * The choice is the user's, made at the dialogue; the host never widens it
 * and the model never sees it before the call that spends from it.
 */
data class TrialConsent(
	val messageId: String,
	val call: ToolCallUi,
	/** The assistant's model, shown so the user knows what is being spent. */
	val model: String,
	/** Counted grant sizes to offer; the uncapped choice is always offered too. */
	val choices: List<Int> = TRIAL_GRANT_CHOICES,
)

