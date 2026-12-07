package com.inhuman

import com.inhuman.core.files.WorkspaceSelfCheck

/**
 * What the device proved about its own fences at start-up.
 *
 * Not a setting: the user cannot turn a failed fence check back on, and a
 * successful one is not a permission -- it is the result of asking the device
 * the same question the unit tests ask on a JVM. The value is fixed for the
 * process; a fresh start asks again.
 *
 * The default is **false**, so a screen that composes before the check has run
 * offers no workspace tools rather than assuming the best. `InhumanApp.onCreate`
 * records the answer before the first activity is created.
 */
object AppCapabilities {

	@Volatile
	private var workspaceReport: WorkspaceSelfCheck.Report? = null

	/** Null until the check has run. */
	val workspaceCheck: WorkspaceSelfCheck.Report? get() = workspaceReport

	val workspaceOk: Boolean get() = workspaceReport?.ok == true

	@Volatile
	var sandboxOk: Boolean? = null
		private set

	@Volatile
	var sandboxError: String? = null
		private set

	/**
	 * Whether the optional on-device recognition pack is present.
	 *
	 * This is a **configuration** gate, not a fence: it answers "is the model
	 * imported", which the user can change while the process runs, so unlike
	 * the two checks above it is re-recorded after an import or a removal. A
	 * pack that is present is not re-hashed on every launch -- the import
	 * verified it and it lives in app-private storage -- so this is a cheap
	 * size check; the tool re-verifies before it spends a minute decoding.
	 *
	 * Default false: a screen that composes before the start-up check offers no
	 * offline transcription rather than assuming one.
	 */
	@Volatile
	var offlineAsrReady: Boolean = false
		private set

	/**
	 * Whether a ComfyUI server address resolves.
	 *
	 * A **configuration** answer like [offlineAsrReady], not a fence: the user can
	 * type an address while the process runs, so it is re-recorded after the
	 * settings change as well as at start-up. The pickers read it because the two
	 * ComfyUI tools must be absent -- not greyed -- until there is something to
	 * call (`ToolCatalog.visible(includeComfy = …)`).
	 */
	@Volatile
	var comfyConfigured: Boolean = false
		private set

	fun record(report: WorkspaceSelfCheck.Report) {
		workspaceReport = report
	}

	/** Called at start-up and again after the pack is imported or removed. */
	fun recordOfflineAsr(ready: Boolean) {
		offlineAsrReady = ready
	}

	/** Called at start-up and after the ComfyUI address is saved or cleared. */
	fun recordComfyConfigured(configured: Boolean) {
		comfyConfigured = configured
	}

	/** Result of the platform JavaScript sandbox probe. */
	fun recordSandbox(ok: Boolean, error: String?) {
		sandboxOk = ok
		sandboxError = if (ok) null else error
	}
}