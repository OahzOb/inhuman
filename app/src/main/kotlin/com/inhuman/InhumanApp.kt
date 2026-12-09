package com.inhuman

import android.app.Application
import android.app.LocaleManager
import android.os.LocaleList
import com.inhuman.core.common.diag.Diag
import com.inhuman.core.data.BackupRepository
import com.inhuman.core.data.secret.SecureStore
import com.inhuman.core.files.WorkspaceSelfCheck
import com.inhuman.diagnostics.AppDiagnostics
import com.inhuman.sandbox.SandboxRuntime
import com.inhuman.schedule.ScheduledTasks
import com.inhuman.ui.chat.audio.OfflineAsr
import com.inhuman.ui.chat.ComfySettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

/**
 * Application entry point.
 *
 * There is still no DI container: the graph is five objects constructed in
 * `InhumanRoot`, and a container would be more configuration than the thing it
 * configures. Objects that must be singular for correctness rather than for
 * tidiness -- `SecureStore`, `ConversationRepository`, `AgentRepository` -- are
 * each built once per process and passed down.
 *
 * Diagnostics is the one thing that genuinely belongs here. It must be
 * recording before the first view model exists, because the failures worth
 * reading about are exactly the ones that happen early: a database that will
 * not open, a migration that throws, a process that dies before the first
 * frame. `Application.onCreate` is the earliest point the app controls.
 */
class InhumanApp : Application() {

	private val startupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
	/**
	 * How often a pending background job is checked.
	 *
	 * Fifteen seconds is the compromise the whole feature rests on: fast enough that
	 * a 25-second render is reported while the user is still looking at the phone,
	 * cheap enough that it is one small HTTP request and one indexed query.
	 */
	private val backgroundSweepMillis = 15_000L

	/**
	 * Watch the jobs the user left running.
	 *
	 * In-process on purpose: a completion is reported by a notification, not by a
	 * fired turn, so nothing here spends a request. When the app is killed the loop
	 * stops with it, and the next launch discovers the truth (`ComfyUI` keeps no
	 * durable job record, so an id that is gone becomes `lost` rather than a promise).
	 */
	/**
	 * Run the turn a completion asked for.
	 *
	 * This mirrors `ScheduledTaskWorker` on purpose -- same `chatViewModel` factory,
	 * same `unattended = true`, same `closeForHost` -- because "a fired turn is the
	 * ordinary turn loop with nobody present" is the whole design. A second loop here
	 * would be the bug, not the feature.
	 */
	private suspend fun fireBackgroundNotice(conversationId: String, notice: String) {
		val vm = com.inhuman.ui.chat.chatViewModel(
			context = this,
			repository = AppGraph.conversations(this),
			agents = AppGraph.agents(this),
			secure = AppGraph.secure(this),
			conversationId = conversationId,
			scenePageRenderer = null,
			pageRenderer = null,
			onTurnStatus = {},
			unattended = true,
		)
		try {
			vm.awaitReady()
			val failure = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
				vm.runScheduledTurn(notice)
			}
			if (failure != null) Diag.w("bgjob", "turn ended with: $failure")
		} finally {
			vm.closeForHost()
		}
	}
	private fun watchBackgroundJobs() {
		startupScope.launch {
			while (true) {
				runCatching { BackgroundJobRunner(this@InhumanApp, ::fireBackgroundNotice).sweepOnce() }
				delay(backgroundSweepMillis)
			}
		}
	}

	override fun onCreate() {
		watchBackgroundJobs()

		super.onCreate()
		ensureDefaultLanguage()
		AppDiagnostics.install(this)
		runWorkspaceSelfCheck()
		runSandboxSelfCheck()
		// A configuration answer, not a fence: the offline recognition pack is
		// either imported or it is not, and the two offline-aware tools and the
		// settings row read this.
		AppCapabilities.recordOfflineAsr(OfflineAsr.installed(this))
		// Also a configuration answer: whether a ComfyUI address resolves. Read
		// off the main thread because it decrypts one SecureStore entry.
		startupScope.launch {
			runCatching {
				AppCapabilities.recordComfyConfigured(
					ComfySettings.isConfigured(SecureStore(this@InhumanApp)),
				)
			}.onFailure { Diag.w("comfy", "could not read the ComfyUI address", it) }
		}
		// Before any repository opens Room. A staged backup import replaces the
		// database file, which is only safe while no connection is open.
		BackupRepository.applyPendingRestore(this)
		// Re-arm a conversation's timed run. WorkManager's queue is not part
		// of the encrypted backup, so a restore (or a queue the system
		// dropped) needs the rows turned back into work. It never replaces a
		// queued or running occurrence.
		startupScope.launch {
			runCatching { ScheduledTasks.bootstrap(this@InhumanApp) }
				.onFailure { Diag.w("schedule", "could not re-arm scheduled runs", it) }
		}
	}

	/**
	 * Ask the platform sandbox the capability question before a tool is offered.
	 *
	 * The probe starts a JavaScript isolate with the 16 MiB ceiling and checks
	 * that `fetch`, `XMLHttpRequest`, `WebSocket`, `require` and `process` are
	 * absent. A failure is recorded in [AppCapabilities] and the tool is absent;
	 * Settings -> Diagnostics shows the reason. Running it here means a turn
	 * never has to turn "we could not ask" into "the sandbox is fine".
	 */
	private fun runSandboxSelfCheck() {
		startupScope.launch {
			val ok = SandboxRuntime.available(this@InhumanApp)
			if (ok) {
				Diag.i("capability", "javascript sandbox probe passed")
			} else {
				Diag.e(
					"capability",
					"javascript sandbox unavailable: ${SandboxRuntime.failureReason ?: "-"}",
				)
			}
		}
	}

	/**
	 * Ask the device whether the workspace fence still holds.
	 *
	 * A failure is not a warning: [AppCapabilities.workspaceOk] becomes false,
	 * and every tool that needs the workspace is absent from the request and
	 * from the pickers, with a banner in the chat explaining why. A check that
	 * could not run at all is a failure too -- "we could not ask" must not read
	 * as "the fence is fine".
	 */
	private fun runWorkspaceSelfCheck() {
		val report = try {
			WorkspaceSelfCheck.run(File(cacheDir, "self-check"))
		} catch (failure: Exception) {
			WorkspaceSelfCheck.Report.failed(failure.message ?: failure.javaClass.simpleName)
		}
		AppCapabilities.record(report)
		if (report.ok) {
			Diag.i("capability", "workspace self-check passed checks=${report.checks.size}")
		} else {
			Diag.e(
				"capability",
				"workspace self-check failed error=${report.error ?: "-"} " +
					"failed=${report.failed.joinToString(",") { it.id.name }}",
			)
			report.failed.forEach { Diag.e("capability", "check=${it.id.name} detail=${it.detail}") }
		}
	}

	/**
	 * Chinese is the product's default language.
	 *
	 * The system owns the per-app locale: an empty list means nobody has chosen
	 * one yet, so this is the first launch (or the user explicitly returned to
	 * "System default"). Set Chinese once here; a later English choice is stored
	 * by the system and is never overwritten, because the list is then non-empty.
	 *
	 * This runs before the first activity so the first frame is already Chinese;
	 * setting it after a screen has composed would show an English frame first.
	 */
	private fun ensureDefaultLanguage() {
		val locales = getSystemService(LocaleManager::class.java) ?: return
		if (locales.applicationLocales.isEmpty) {
			locales.applicationLocales = LocaleList.forLanguageTags("zh-CN")
		}
	}
}
