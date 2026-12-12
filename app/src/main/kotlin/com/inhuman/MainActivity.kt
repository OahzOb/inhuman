package com.inhuman

import com.inhuman.ui.page.ConsoleSchemeTheme
import com.inhuman.ui.page.LocalConsolePalette
import com.inhuman.ui.page.ConsoleScheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import com.inhuman.core.design.WorkbenchComposition
import com.inhuman.core.design.workbenchComposition
import com.inhuman.ui.page.PagePaperGrain
import android.app.LocaleManager
import android.content.Context
import android.graphics.drawable.ColorDrawable
import android.content.res.Configuration
import android.os.Bundle
import android.os.LocaleList
import android.content.Intent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.inhuman.core.ai.oauth.OAuthProtocol
import com.inhuman.core.ai.ssh.SshClient
import com.inhuman.core.ai.ssh.SshLimits
import com.inhuman.core.ai.bilibili.BilibiliCredentials
import com.inhuman.core.common.diag.Diag
import com.inhuman.core.data.AgentRepository
import com.inhuman.core.data.BackupRepository
import com.inhuman.core.data.ConversationRepository
import com.inhuman.core.data.DataPaths
import com.inhuman.core.data.db.ConversationEntity
import com.inhuman.core.data.db.Database
import com.inhuman.core.data.db.SessionMode
import com.inhuman.core.data.secret.SecureStore
import com.inhuman.core.design.Hairline
import com.inhuman.core.design.InhumanTheme
import com.inhuman.core.design.LayoutPreference
import com.inhuman.core.design.LocalLayoutPreference
import com.inhuman.core.design.SurfaceFamily
import com.inhuman.core.design.ThemeMode
import com.inhuman.core.design.ThemePalette
import com.inhuman.core.design.WorkbenchSkin
import com.inhuman.core.design.surfaceColors
import com.inhuman.core.design.WideDialog
import com.inhuman.ui.ConversationsScreen
import com.inhuman.ui.ConversationsViewModel
import com.inhuman.ui.NewConversation
import com.inhuman.ui.agents.AgentsScreen
import com.inhuman.ui.agents.AgentsViewModel
import com.inhuman.ui.common.LocalWorkbenchIcons
import com.inhuman.ui.common.workbenchIconSet
import com.inhuman.ui.backup.BackupReminderStore
import com.inhuman.ui.backup.BackupReminderUi
import com.inhuman.ui.chat.AssistantEditRequest
import com.inhuman.ui.chat.ChatScreen
import com.inhuman.ui.chat.ChatViewModel
import com.inhuman.ui.chat.chatViewModel
import com.inhuman.ui.chat.pageRenderer
import com.inhuman.ui.chat.scenePageRenderer
import com.inhuman.ui.chat.turnNotifications
import com.inhuman.ui.chat.ScenePageRenderHost
import com.inhuman.ui.chat.InstructionEditRequest
import com.inhuman.ui.chat.SettingsViewModel
import com.inhuman.ui.files.FilesScreen
import com.inhuman.ui.files.FilesViewModel
import com.inhuman.ui.files.SharedContent
import com.inhuman.ui.files.saveSharedContent
import com.inhuman.ui.files.sharedContentFrom
import com.inhuman.ui.settings.SettingsScreen
import com.inhuman.ui.settings.SettingsSectionId
import com.inhuman.ui.workspaces.WorkspaceDetailScreen
import com.inhuman.ui.workspaces.WorkspaceDetailViewModel
import com.inhuman.ui.workspaces.WorkspacesScreen
import com.inhuman.ui.workspaces.WorkspacesViewModel
import com.inhuman.web.BilibiliReadProvider
import com.inhuman.web.LocalWebProviders
import com.inhuman.web.WebToolProviders
import com.inhuman.web.WebViewPageRenderer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : ComponentActivity() {

	/**
	 * The one settings store for the process, created lazily so it is available
	 * both for the first-frame window colour and for every screen downstream.
	 * A second instance would duplicate the cached Keystore key handle.
	 */
	private val secure: SecureStore by lazy { AppGraph.secure(applicationContext) }

	/** A conversation requested by a notification tap, consumed by the root. */
	private val pendingConversationId = mutableStateOf<String?>(null)

	/** An `ACTION_SEND` item from the share sheet, consumed by the root. */
	private val pendingShare = mutableStateOf<SharedContent?>(null)

	/** An `inhuman://oauth` callback, consumed after the settings screen uses it. */
	private val pendingOAuth = mutableStateOf<String?>(null)

	/**
	 * Make the first frame the default language.
	 *
	 * `InhumanApp` persists `zh-CN` when the system has no per-app locale, but a
	 * locale set during `Application.onCreate` does not reconfigure the process
	 * that is already starting: the first launch after install stayed English
	 * until it was restarted. The Activity base context is the earliest place
	 * whose resources Compose actually reads, and it is also the context the
	 * platform recreates when the user switches language.
	 */
	override fun attachBaseContext(newBase: Context) {
		val locales = newBase.getSystemService(LocaleManager::class.java)
			?.applicationLocales
			?.takeUnless { it.isEmpty }
		val tag = locales?.toLanguageTags() ?: "zh-CN"
		val configuration = Configuration(newBase.resources.configuration)
		configuration.setLocales(LocaleList.forLanguageTags(tag))
		super.attachBaseContext(newBase.createConfigurationContext(configuration))
	}

	override fun onCreate(savedInstanceState: Bundle?) {
		enableEdgeToEdge()
		super.onCreate(savedInstanceState)
		// The window background is drawn before the first Compose frame. Without
		// this, a forced light theme on a dark system would flash graphite for
		// one frame -- the same flash `values-night/colors.xml` prevents for the
		// default look. The value is only a colour; Compose still owns the theme.
		val systemDark = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
			Configuration.UI_MODE_NIGHT_YES
		val firstSurface = surfaceColors(
			SurfaceFamily.fromStored(secure.get(SecureStore.KEY_SURFACE_FAMILY)),
		)
		window.setBackgroundDrawable(
			ColorDrawable(
				if (ThemeMode.fromStored(secure.get(SecureStore.KEY_THEME_MODE)).usesDark(systemDark))
					firstSurface.darkBackground.toArgb()
				else
					firstSurface.lightBackground.toArgb(),
			),
		)
		if (savedInstanceState == null) {
			pendingConversationId.value =
				intent?.getStringExtra(TurnNotifications.EXTRA_CONVERSATION_ID)
		}
		/*
		 * A launch, as opposed to a recreation: rotation and a restored process
		 * both arrive here with a saved bundle, and only a genuinely new start
		 * may open the "start a new conversation" landing. Read here rather than
		 * remembered as `rememberSaveable` in the root, because adding another
		 * saveable slot in the middle of that composition would shift the
		 * positional keys of every slot after it and map restored values to the
		 * wrong variables.
		 */
		val freshLaunch = savedInstanceState == null
		// Parsed on every create, not only the first: a share must survive the
		// activity being recreated (rotation, process death) while its
		// destination picker is open. `onSharedConsumed` clears the action and
		// extras, so a handled share is not offered again after a later
		// recreate.
		pendingShare.value = sharedContentFrom(this, intent)
		oauthCallbackFrom(intent)?.let { pendingOAuth.value = it }
		setContent {
			// Theme state lives above the root screen so a change in Settings
			// repaints the whole app immediately, the same way the layout
			// preference is held at the root. Both are stored in the one store.
			var themePalette by remember {
				mutableStateOf(ThemePalette.fromStored(secure.get(SecureStore.KEY_THEME_PALETTE)))
			}
			var themeMode by remember {
				mutableStateOf(ThemeMode.fromStored(secure.get(SecureStore.KEY_THEME_MODE)))
			}
			var surfaceFamily by remember {
				mutableStateOf(SurfaceFamily.fromStored(secure.get(SecureStore.KEY_SURFACE_FAMILY)))
			}
			var workbenchSkin by remember {
				mutableStateOf(WorkbenchSkin.fromStored(secure.get(SecureStore.KEY_WORKBENCH_SKIN)))
			}
			var consoleScheme by remember {
				mutableStateOf(ConsoleScheme.fromStored(secure.get(SecureStore.KEY_CONSOLE_SCHEME)))
			}
			// How large the transcript's text is drawn. Root state, like the
			// theme: a change in Settings must repaint the open conversation on
			// the next frame, not after leaving and coming back.
			var chatTextSize by remember {
				mutableStateOf(
					com.inhuman.core.design.ChatTextSize.fromStored(
						secure.get(SecureStore.KEY_CHAT_TEXT_SIZE),
					),
				)
			}
			// The bundled serif subset is resolved here, in the app layer where
			// `res/font` lives; the theme only spends it on skins whose reading
			// face is serif, and a glyph outside the subset falls back through
			// the platform chain (see `SceneTheme` for the same reasoning).
			val serifFace = remember { FontFamily(Font(R.font.noto_serif_sc_subset)) }
	// The console world's coding face: Cascadia Mono, the open-licensed
	// successor the Cascadia team built for terminals (Consolas itself is
	// proprietary and cannot be shipped inside an APK).
	val consoleFace = remember { FontFamily(Font(R.font.cascadia_mono)) }
			// The world's icons ride beside the theme, not inside it: the stock
			// set lives in this module because Material fallbacks do, and the
			// theme only knows which arrangement a skin draws in.
			val icons = remember(workbenchSkin) { workbenchIconSet(workbenchSkin) }
			CompositionLocalProvider(
					LocalWorkbenchIcons provides icons,
					LocalConsolePalette provides consoleScheme.palette,
					com.inhuman.core.design.LocalChatTextSize provides chatTextSize,
					com.inhuman.ui.page.LocalConsoleWorldState provides com.inhuman.ui.page.ConsoleWorldState(
						skin = workbenchSkin,
						palette = themePalette,
						mode = themeMode,
						surface = surfaceFamily,
						scheme = consoleScheme,
					),
				) {
				InhumanTheme(
					palette = themePalette,
					mode = themeMode,
					surface = surfaceFamily,
					skin = workbenchSkin,
					serifFace = serifFace,
				consoleFace = consoleFace,
				) {
				// Named Root, not InhumanApp: InhumanApp is the Application
				// class in this same package, and a composable of the same name
				// is an overload ambiguity rather than a shadowing warning.
				// A console theme with its own ground recolours the whole screen, including
				// chrome that reads Material colours; Terminal is a no-op wrapper so the
				// default instrument surface stays exactly the checked one.
				ConsoleSchemeTheme {
				Box(modifier = androidx.compose.ui.Modifier.fillMaxSize()) {
				InhumanRoot(
					secure = secure,
					freshLaunch = freshLaunch,
					onThemePaletteChange = { themePalette = it },
					onThemeModeChange = { themeMode = it },
					onSurfaceFamilyChange = { surfaceFamily = it },
					onWorkbenchSkinChange = { workbenchSkin = it },
					onConsoleSchemeChange = { consoleScheme = it },
					chatTextSize = chatTextSize,
					onChatTextSizeChange = { size ->
						chatTextSize = size
						secure.put(SecureStore.KEY_CHAT_TEXT_SIZE, size.name)
					},
					deepLinkedConversation = pendingConversationId.value,
					onDeepLinkConsumed = { pendingConversationId.value = null },
					shared = pendingShare.value,
					onSharedConsumed = {
						pendingShare.value = null
						intent?.let { handled ->
							handled.removeExtra(Intent.EXTRA_STREAM)
							handled.removeExtra(Intent.EXTRA_TEXT)
							handled.action = null
						}
					},
					oauthCallback = pendingOAuth.value,
					onOAuthConsumed = { pendingOAuth.value = null },
				)
				// The page's sheet texture rides above the screens but below the
				// pointer: it is drawn, never measured, and takes no touches.
				if (workbenchComposition(workbenchSkin) == WorkbenchComposition.Page) {
					PagePaperGrain(modifier = androidx.compose.ui.Modifier.fillMaxSize())
				}
				}
				}
				}
			}
		}
	}

	override fun onNewIntent(intent: Intent) {
		super.onNewIntent(intent)
		setIntent(intent)
		val conversation = intent.getStringExtra(TurnNotifications.EXTRA_CONVERSATION_ID)
		if (conversation != null) pendingConversationId.value = conversation
		sharedContentFrom(this, intent)?.let { pendingShare.value = it }
		oauthCallbackFrom(intent)?.let { pendingOAuth.value = it }
	}
}

/**
 * Where the app currently is.
 *
 * Plain state rather than a navigation library. With five screens and no deep
 * links, a navigation graph would be more machinery than the problem has -- and
 * Navigation 3's "you own the back stack" model means adopting it later is a
 * change of where this list lives, not a rewrite of the screens.
 */
@Composable
private fun InhumanRoot(
	secure: SecureStore,
	/** True only when this activity was started, not recreated. */
	freshLaunch: Boolean,
	onThemePaletteChange: (ThemePalette) -> Unit,
	onThemeModeChange: (ThemeMode) -> Unit,
	onSurfaceFamilyChange: (SurfaceFamily) -> Unit,
	onWorkbenchSkinChange: (WorkbenchSkin) -> Unit,
	onConsoleSchemeChange: (ConsoleScheme) -> Unit,
	/** The conversation's text size step, held at the root for instant repaint. */
	chatTextSize: com.inhuman.core.design.ChatTextSize,
	onChatTextSizeChange: (com.inhuman.core.design.ChatTextSize) -> Unit,
	deepLinkedConversation: String?,
	onDeepLinkConsumed: () -> Unit,
	shared: SharedContent?,
	onSharedConsumed: () -> Unit,
	oauthCallback: String?,
	onOAuthConsumed: () -> Unit,
) {
	val context = androidx.compose.ui.platform.LocalContext.current
	// The store is created by the activity, above the theme: the first frame's
	// window colour and every downstream screen must share one Keystore key
	// handle. Room is likewise one instance per process -- two against one file
	// would serialise badly and invite locking a single instance avoids.
	var layoutPreference by remember {
		mutableStateOf(
			LayoutPreference.fromStored(secure.get(SecureStore.KEY_LAYOUT_PREFERENCE)),
		)
	}
	val db = remember { AppGraph.database(context) }
	val repository = remember { AppGraph.conversations(context) }
	val agents = remember { AppGraph.agents(context) }
	val backup = remember { BackupRepository(context) }
	val backupReminders = remember(secure) { BackupReminderStore(secure) }

	// Clear out workspace directories that no conversation refers to.
	//
	// Deleting a conversation removes its files first and its rows second, and
	// a crash in that window -- or a conversation abandoned part-way through
	// creation -- leaves a folder of the user's files that nothing in the UI can
	// see or delete. This is the sweep the delete path has always said would
	// find them.
	//
	// Off the main thread and after the first frame: it lists a directory and
	// runs one query, and nothing on screen depends on it. Silence is the
	// expected outcome on a healthy install, which is why nothing is shown.
	//
	// The launch below waits for this to finish. The sweep decides which
	// directories are orphans from a snapshot of the tables; a conversation
	// created while that snapshot is being taken would have its brand-new (and
	// still empty) directory listed as an orphan and deleted underneath it.
	// Waiting costs a few milliseconds once, and only when the launch is about
	// to create something.
	val startupSweep = remember { CompletableDeferred<Unit>() }
	LaunchedEffect(Unit) {
		try {
			withContext(Dispatchers.IO) {
				runCatching { repository.sweepOrphanedWorkspaces() }
					.onFailure { Diag.w("workspace", "orphan sweep failed", it) }
				// Start the "never backed up" clock on this launch. Nothing is
				// written; this only makes the first reminder measurable.
				runCatching { backupReminders.ensureTracking(System.currentTimeMillis()) }
					.onFailure { Diag.w("backup", "reminder clock failed", it) }
			}
		} finally {
			startupSweep.complete(Unit)
		}
	}

	// Which conversation the chat screen is showing. Null means the list.
	//
	// ## Why these are `rememberSaveable` and not `remember`
	//
	// The Activity declares `android:configChanges` for rotation, so a rotation
	// re-measures this composition instead of recreating it -- and the flags
	// below would survive a rotation either way. `rememberSaveable` is for the
	// case no configuration attribute can cover: process death and a restored
	// process. Turning a tablet on its side used to recreate the Activity
	// before that attribute existed, which dropped the user back to the
	// conversation list while the view model -- and the turn it was running --
	// outlived the screen with nothing to show it; restoring from a Bundle is
	// the same bug in a form the manifest cannot fix.
	//
	// The same applies to the flags below: coming back from a restored process
	// with the Files browser open should leave it open.
	var openConversationId by rememberSaveable { mutableStateOf<String?>(null) }
	/** A message to reveal after opening from search or a notification. */
	var chatFocusMessageId by rememberSaveable { mutableStateOf<String?>(null) }
	var showSettings by rememberSaveable { mutableStateOf(false) }
	var showFiles by rememberSaveable { mutableStateOf(false) }
	var showAgents by rememberSaveable { mutableStateOf(false) }
	var showWorkspaces by rememberSaveable { mutableStateOf(false) }
	var startWorkspaceCreation by rememberSaveable { mutableStateOf(false) }
	var openWorkspaceId by rememberSaveable { mutableStateOf<String?>(null) }
	/**
	 * Whether the open workspace was entered from Home rather than the
	 * Workspaces list.
	 *
	 * Back must return where the user came from: the workshop has a persistent
	 * home entry, so opening it from Home and landing on the Workspaces list on
	 * Back would be a navigation the user never asked for.
	 */
	var workspaceFromHome by rememberSaveable { mutableStateOf(false) }
	/** Open Settings with the backup fold expanded, from the home reminder. */
	var startBackupSection by rememberSaveable { mutableStateOf(false) }
	// A Settings block another screen asked to open (the chat menu's key row,
	// a usage link). Stored by name so the one-shot survives recreation; the
	// screen consumes it once it has scrolled there.
	var startSettingsSectionName by rememberSaveable { mutableStateOf<String?>(null) }
	val startSettingsSection = startSettingsSectionName?.let { name ->
		runCatching { SettingsSectionId.valueOf(name) }.getOrNull()
	}

	// A sign-in callback is useless unless the provider editor is visible to
	// complete it. Show Settings; the screen consumes the URI once.
	LaunchedEffect(oauthCallback) {
		if (oauthCallback != null) showSettings = true
	}
	/** Non-null while the home screen is showing a due-backup prompt. */
	var backupReminder by remember { mutableStateOf<BackupReminderUi?>(null) }
	/** Files opened from a workspace rather than from a chat. */
	var filesWorkspaceId by rememberSaveable { mutableStateOf<String?>(null) }
	/**
	 * A configuration-workshop draft waiting for the assistants screen.
	 *
	 * Deliberately not `rememberSaveable`: a draft is a question asked by the card
	 * under the user's finger, and restoring one after a rotation would open an
	 * editor the user did not tap. The handoff is one-shot either way; the screen
	 * clears it after applying it to the editor.
	 */
	var pendingAssistantDraft by remember { mutableStateOf<AssistantEditRequest?>(null) }
	/** A proposed `AGENTS.md` waiting for the Files screen. Same one-shot rule. */
	var pendingInstructionEdit by remember { mutableStateOf<InstructionEditRequest?>(null) }

	// Called when the chat screen is really being left. The chat branch assigns
	// it; the system Back handler and the deep-link effect are composed before
	// that branch and cannot close over its view model. It is not a
	// `DisposableEffect`: a rotation disposes the screen but does not leave the
	// conversation, and the view model (and a running turn) must survive it.
	var chatLeave: () -> Unit by remember { mutableStateOf({}) }

	val pendingConversation = deepLinkedConversation
	LaunchedEffect(pendingConversation) {
		if (pendingConversation != null) {
			// A deep link that replaces an open chat leaves that conversation
			// behind exactly like Back does, so an untouched one is discarded
			// here too.
			if (openConversationId != null && openConversationId != pendingConversation) {
				chatLeave()
			}
			showSettings = false
			showAgents = false
			showFiles = false
			showWorkspaces = false
			openWorkspaceId = null
			workspaceFromHome = false
			chatFocusMessageId = null
			openConversationId = pendingConversation
			onDeepLinkConsumed()
		}
	}

	/*
	 * Landing: with *start a new conversation* on, a plain cold start goes
	 * straight into a conversation with the default assistant.
	 *
	 * Every other kind of launch names its own destination -- a notification
	 * names a conversation, a share names the workspace to copy into, a sign-in
	 * callback needs Settings -- and creating a conversation first would leave a
	 * blank row behind each of them. So those launches win, and this one only
	 * runs when there is nothing else to open.
	 */
	LaunchedEffect(Unit) {
		// A recreation is not a launch: rotation and a restored process keep the
		// screen the user was on (`openConversationId` is `rememberSaveable`),
		// and starting a conversation there would be a second one.
		if (!freshLaunch) return@LaunchedEffect
		if (deepLinkedConversation != null || shared != null || oauthCallback != null) {
			return@LaunchedEffect
		}
		if (openConversationId != null) return@LaunchedEffect
		if (!secure.startInNewChat()) return@LaunchedEffect
		// Never create a conversation while the startup sweep is still deciding
		// which workspace directories are orphans: see the note on the sweep.
		startupSweep.await()
		val started = withContext(Dispatchers.IO) {
			runCatching {
				startupConversation(
					repository = repository,
					agents = agents,
					secure = secure,
					title = context.getString(R.string.chat_title_fallback),
				)
			}.onFailure { Diag.w("conv", "launch: start failed", it) }.getOrNull()
		}
		if (started != null) openConversationId = started
	}

	// A share while a chat is the visible screen goes straight into that chat's
	// workspace: the user has already chosen the context by being there, and a
	// picker would be a second decision for the same act. Everywhere else the
	// target is chosen once, then the copy happens immediately -- no import
	// screen, no second copy step.
	var shareDestinations by remember { mutableStateOf<List<ConversationEntity>?>(null) }
	val shareScope = rememberCoroutineScope()
	LaunchedEffect(shared) {
		val content = shared ?: return@LaunchedEffect
		val target = openConversationId?.takeIf {
			!showSettings && !showAgents && !showWorkspaces && openWorkspaceId == null
		}
		if (target != null) {
			val saved = runCatching { saveSharedContent(context, repository, target, content) }
				.onFailure { Diag.w("share", "save threw", it) }
				.getOrDefault(false)
			Toast.makeText(
				context,
				if (saved) R.string.share_saved else R.string.share_save_failed,
				Toast.LENGTH_SHORT,
			).show()
			onSharedConsumed()
		} else {
			shareDestinations = withContext(Dispatchers.IO) {
				runCatching { repository.allActive() }
					.onFailure { Diag.w("share", "destination list failed", it) }
					.getOrElse { emptyList() }
			}
		}
	}

	// The backup reminder is evaluated when the home screen is the visible
	// screen: on launch, and after coming back from Settings. It is not a
	// background job and never writes a backup; a due reminder is a banner with
	// a button, and "Later" snoozes it for a few days.
	LaunchedEffect(
		openConversationId,
		showSettings,
		showAgents,
		showFiles,
		showWorkspaces,
		openWorkspaceId,
	) {
		val home = openConversationId == null && !showSettings && !showAgents &&
			!showFiles && !showWorkspaces && openWorkspaceId == null
		if (!home) return@LaunchedEffect
		backupReminder = withContext(Dispatchers.IO) {
			val hasData = runCatching { repository.all().isNotEmpty() }
				.onFailure { Diag.w("backup", "reminder check failed", it) }
				.getOrDefault(false)
			runCatching { backupReminders.evaluate(System.currentTimeMillis(), hasData) }
				.onFailure { Diag.w("backup", "reminder read failed", it) }
				.getOrNull()
		}
	}

	// Whether a screen has an internal dialog open, so Back closes that before
	// it navigates. Without this, Back on a screen showing a dialog would leave
	// the screen and discard whatever the dialog was asking about.
	//
	// Dialog flags are deliberately *not* saved: a dialog is a question being
	// asked right now, and its data (a pending call, a candidate, a typed name)
	// is transient Compose state that a Bundle cannot carry. A rotation keeps
	// them because the composition survives (`android:configChanges`); a
	// restored process drops them, which is the honest outcome -- there is no
	// question left to restore. Saving only the flag would leave Back pointing
	// at a dialog that is not there.
	var chatDialogOpen by remember { mutableStateOf(false) }
	var filesDialogOpen by remember { mutableStateOf(false) }

	// The file browser's current directory, so Back steps up a level before it
	// leaves the browser. Without it, Back from three folders deep would exit
	// the screen entirely, which is not what "up" means anywhere else.
	//
	// Transient for the same reason as the dialog flags: the browser's own
	// view model is keyed by conversation and re-derives its path.
	var filesAtRoot by remember { mutableStateOf(true) }

	// Assigned by the Files branch, called by the Back handler. A var rather
	// than passing the view model up, because the handler is composed before the
	// branch that creates it and cannot close over it.
	var filesUpOneLevel: () -> Unit by remember { mutableStateOf({}) }

	// Which screen is on top, in the same terms the `when` below uses. A crash
	// report without this cannot tell "the chat screen was open" from "the view
	// model was running in the background"; one line per navigation is enough.
	LaunchedEffect(openConversationId, showSettings, showFiles, showAgents, showWorkspaces, openWorkspaceId) {
		val screen = when {
			showSettings -> "settings"
			showAgents -> "agents"
			showFiles && filesWorkspaceId != null -> "workspace-files"
			showFiles && openConversationId != null -> "files"
			openConversationId != null -> "chat"
			openWorkspaceId != null -> "workspace"
			showWorkspaces -> "workspaces"
			else -> "conversations"
		}
		Diag.d(
			"ui",
			"screen=$screen conv=${Diag.shortId(openConversationId)} " +
				"workspace=${Diag.shortId(openWorkspaceId ?: filesWorkspaceId)}",
		)
	}

	/**
	 * Make the system Back button walk the app's own history.
	 *
	 * ## Why this is needed at all
	 *
	 * The screens are chosen by a `when` over state, not by a navigation
	 * library, so nothing has registered a back stack with the framework. With no
	 * `OnBackPressedCallback` installed, the default applies and Back finishes
	 * the Activity -- so from any screen, including four levels deep, one press
	 * closed the app. That is what the user hit.
	 *
	 * ## Why the order is reversed
	 *
	 * Registered once, at the root, rather than one handler per screen. Several
	 * enabled handlers all fire on a single press, so per-screen registration
	 * would run two or three levels of navigation at once -- Back from a
	 * conversation inside Files inside Settings would jump straight to the list.
	 * One handler reading the whole state makes the order explicit.
	 *
	 * The ordering itself: a dialog first because it is the most recent thing the
	 * user opened, then a directory level, then the overlays in the order they
	 * can be stacked, and finally the conversation. Only when nothing is left
	 * does the handler disable itself and let the press reach the framework,
	 * which closes the app from the list screen -- the one place that is right.
	 */
	BackHandler(
		enabled = openConversationId != null || showSettings || showFiles ||
			showAgents || showWorkspaces || openWorkspaceId != null,
	) {
		when {
			// AlertDialog handles its own dismissal through onDismissRequest and
			// registers its handler later in the composition, so it runs first.
			// Returning here only stops this handler from also navigating.
			chatDialogOpen || filesDialogOpen || shareDestinations != null -> Unit

			showFiles && !filesAtRoot -> filesUpOneLevel()

			showFiles -> {
				showFiles = false
				filesWorkspaceId = null
			}
			showAgents -> showAgents = false
			showSettings -> showSettings = false
			openConversationId != null -> {
				chatLeave()
				// One press leaves a conversation, whatever opened it. The old
				// unwind (conversation -> workspace -> workspaces list -> Home)
				// made a scene or a workshop chat cost three presses to leave;
				// the screens it passed through are re-enterable entries, not
				// steps in the task the user is doing.
				openConversationId = null
				chatFocusMessageId = null
				showWorkspaces = false
				openWorkspaceId = null
				workspaceFromHome = false
			}
			showWorkspaces && openWorkspaceId == null -> showWorkspaces = false
			openWorkspaceId != null -> {
				openWorkspaceId = null
				showWorkspaces = true
			}
		}
	}

	CompositionLocalProvider(LocalLayoutPreference provides layoutPreference) {
	when {
		showSettings -> {
			val factory = remember(secure, agents, repository) {
				viewModelFactory {
					SettingsViewModel(
						context = context.applicationContext,
						secure,
						agents,
						repository,
						backup,
						File(context.applicationContext.filesDir, "ssh/known_hosts"),
					)
				}
			}
			val vm: SettingsViewModel = viewModel(factory = factory)
			SettingsScreen(
				viewModel = vm,
				onBack = { showSettings = false },
				onLayoutPreferenceChange = { layoutPreference = it },
				onThemePaletteChange = onThemePaletteChange,
				onThemeModeChange = onThemeModeChange,
				onSurfaceFamilyChange = onSurfaceFamilyChange,
				onWorkbenchSkinChange = onWorkbenchSkinChange,
				onConsoleSchemeChange = onConsoleSchemeChange,
				chatTextSize = chatTextSize,
				onChatTextSizeChange = onChatTextSizeChange,
				startBackup = startBackupSection,
				onBackupStarted = { startBackupSection = false },
				startSection = startSettingsSection,
				onStartSectionConsumed = { startSettingsSectionName = null },
				oauthCallback = oauthCallback,
				onOAuthConsumed = onOAuthConsumed,
				onOpenConversation = { id ->
					showSettings = false
					showWorkspaces = false
					openWorkspaceId = null
					workspaceFromHome = false
					openConversationId = id
					chatFocusMessageId = null
				},
			)
		}

		showAgents -> {
			val factory = remember(agents, repository) {
				viewModelFactory {
					AgentsViewModel(context.applicationContext, agents, repository, secure)
				}
			}
			val vm: AgentsViewModel = viewModel(factory = factory)
			AgentsScreen(
				viewModel = vm,
				pendingDraft = pendingAssistantDraft,
				onPendingConsumed = { pendingAssistantDraft = null },
				onBack = { showAgents = false },
				onOpenSettings = { showSettings = true },
			)
		}

		showFiles && filesWorkspaceId != null -> {
			val id = filesWorkspaceId!!
			val factory = remember(id) {
				viewModelFactory {
					FilesViewModel(
						context = context.applicationContext,
						repository = repository,
						requestedWorkspaceId = id,
					)
				}
			}
			val vm: FilesViewModel = viewModel(key = "workspace-files-$id", factory = factory)
			filesUpOneLevel = { vm.navigateUp() }
			val filesState by vm.state.collectAsStateWithLifecycle()
			LaunchedEffect(filesState.currentPath) {
				filesAtRoot = filesState.currentPath.isEmpty()
			}
			FilesScreen(
				viewModel = vm,
				pendingEdit = pendingInstructionEdit,
				onPendingConsumed = { pendingInstructionEdit = null },
				onBack = {
					showFiles = false
					filesWorkspaceId = null
				},
				onDialogVisibilityChange = { filesDialogOpen = it },
			)
		}

		showFiles && openConversationId != null -> {
			val id = openConversationId!!
			val factory = remember(id) {
				viewModelFactory {
					FilesViewModel(
						context = context.applicationContext,
						repository = repository,
						conversationId = id,
					)
				}
			}
			val vm: FilesViewModel = viewModel(key = "files-$id", factory = factory)
			// An escape hatch for the one Back action that belongs to a screen
			// rather than to the navigation state: stepping up a directory.
			// Hoisted into a lambda the handler can call, because the handler
			// runs outside this branch.
			filesUpOneLevel = { vm.navigateUp() }
			val filesState by vm.state.collectAsStateWithLifecycle()
			LaunchedEffect(filesState.currentPath) {
				filesAtRoot = filesState.currentPath.isEmpty()
			}
			FilesScreen(
				viewModel = vm,
				onBack = { showFiles = false },
				onDialogVisibilityChange = { filesDialogOpen = it },
			)
		}

		openConversationId != null -> {
			// Keyed by conversation id so switching conversations creates a new
			// view model rather than reusing one that is still holding the
			// previous transcript.
			val id = openConversationId!!
			val factory = remember(id, agents, secure) {
				viewModelFactory {
					// One wiring function for both hosts: this screen and the
					// timed-run worker. Only the renderers differ -- a Worker
					// has no window to compose or host a WebView in.
					chatViewModel(
						context = context,
						repository = repository,
						agents = agents,
						secure = secure,
						conversationId = id,
						scenePageRenderer = scenePageRenderer(context),
						pageRenderer = pageRenderer(context),
						onTurnStatus = turnNotifications(context),
					)
				}
			}
			val vm: ChatViewModel = viewModel(key = "chat-$id", factory = factory)
			// The real "leaving this conversation" hook. Back below, the system
			// Back handler, the deep link and `onOpenConversation` all use it;
			// an untouched conversation is deleted by it (see
			// `ChatViewModel.discardIfUntouched`).
			chatLeave = { vm.discardIfUntouched() }
			ChatScreen(
				viewModel = vm,
				focusMessageId = chatFocusMessageId,
				onFocusConsumed = { chatFocusMessageId = null },
				onBack = {
					vm.discardIfUntouched()
					openConversationId = null
					chatFocusMessageId = null
					showWorkspaces = false
					openWorkspaceId = null
					workspaceFromHome = false
				},
				onOpenSettings = { section ->
					startSettingsSectionName = section?.name
					showSettings = true
				},
				onOpenFiles = { showFiles = true },
				onOpenConversation = { newId ->
					// Leaving this conversation for another one (a new scene, a
					// new conversation from the menu) is still leaving it.
					vm.discardIfUntouched()
					openConversationId = newId
					chatFocusMessageId = null
				},
				onOpenAssistantDraft = { draft ->
					// The chat stays underneath: Back from the assistants screen
					// returns to the conversation the card was in.
					pendingAssistantDraft = draft
					showAgents = true
				},
				onOpenInstructionEditor = { edit ->
					// Files opens over the chat, targeting the proposed
					// workspace; Back returns to the conversation.
					pendingInstructionEdit = edit
					filesWorkspaceId = edit.workspaceId
					showFiles = true
				},
				onDialogVisibilityChange = { chatDialogOpen = it },
			)
		}

		openWorkspaceId != null -> {
			val id = openWorkspaceId!!
			val factory = remember(id, repository, agents) {
				viewModelFactory {
					WorkspaceDetailViewModel(context.applicationContext, repository, agents, id, secure)
				}
			}
			val vm: WorkspaceDetailViewModel = viewModel(key = "workspace-$id", factory = factory)
			WorkspaceDetailScreen(
				viewModel = vm,
				onBack = {
					openWorkspaceId = null
					if (workspaceFromHome) {
						workspaceFromHome = false
					} else {
						showWorkspaces = true
					}
				},
				onOpenConversation = { conversationId ->
					openConversationId = conversationId
				},
				onOpenFiles = {
					filesWorkspaceId = id
					showFiles = true
				},
				onDeleted = {
					openWorkspaceId = null
					showWorkspaces = true
				},
			)
		}

		showWorkspaces -> {
			val factory = remember(repository) {
				viewModelFactory { WorkspacesViewModel(repository) }
			}
			val vm: WorkspacesViewModel = viewModel(factory = factory)
			WorkspacesScreen(
				viewModel = vm,
				startCreating = startWorkspaceCreation,
				onCreateStarted = { startWorkspaceCreation = false },
				onBack = { showWorkspaces = false },
				onOpenWorkspace = { id ->
					workspaceFromHome = false
					showWorkspaces = true
					openWorkspaceId = id
				},
			)
		}

		else -> {
			val factory = remember(repository, agents) {
				viewModelFactory {
					ConversationsViewModel(context.applicationContext, repository, agents, secure)
				}
			}
			val vm: ConversationsViewModel = viewModel(factory = factory)
			// The workshop display name is resolved from the activity's
			// resources, not the application context the view model holds: the
			// app has its own language setting, and a name created from the
			// system locale disagreed with the UI that showed the entry. It is
			// only used when the row does not exist yet; the workshop cannot be
			// renamed afterwards.
			val workshopName = stringResource(R.string.workshop_name)
			ConversationsScreen(
				viewModel = vm,
				onOpenConversation = {
					chatFocusMessageId = null
					openConversationId = it
				},
				onOpenSearchHit = { hit ->
					chatFocusMessageId = hit.messageId
					openConversationId = hit.conversationId
				},
				onOpenSettings = { showSettings = true },
				onOpenAgents = { showAgents = true },
				onOpenWorkspaces = { showWorkspaces = true },
				onNewWorkspace = {
					startWorkspaceCreation = true
					showWorkspaces = true
				},
				onOpenWorkshop = {
					// Resolved here, from the activity's resources: the view model
					// holds the application context, whose locale is the system's,
					// so reading the name there stored one language and displayed
					// another.
					vm.openWorkshop(workshopName) { workspaceId ->
						showSettings = false
						showFiles = false
						showAgents = false
						showWorkspaces = false
						workspaceFromHome = true
						openWorkspaceId = workspaceId
					}
				},
				// The row's primary action: a fresh workshop conversation,
				// created and opened without visiting the hub first.
				onNewWorkshopConversation = {
					vm.startWorkshopConversation(workshopName) { id ->
						chatFocusMessageId = null
						openConversationId = id
					}
				},
				sshToolEnabled = secure.get(SecureStore.KEY_SSH_TOOL_ENABLED) == "1",
				bilibiliEnabled = secure.get(SecureStore.KEY_BILIBILI_TOOL_ENABLED) == "1",
				downloadEnabled = secure.get(SecureStore.KEY_DOWNLOAD_TOOL_ENABLED) == "1",
				backupReminder = backupReminder,
				onOpenBackup = {
					backupReminder = null
					startBackupSection = true
					startSettingsSectionName = SettingsSectionId.BACKUP.name
					showSettings = true
				},
				onLaterBackup = {
					backupReminder = null
					shareScope.launch(Dispatchers.IO) {
						backupReminders.snooze(System.currentTimeMillis())
					}
				},
			)
		}
	}
		// The screen layer: on every console screen except the conversation,
		// scanlines, a vignette and viewfinder brackets sit above the content.
		// Drawn after the screen and never measured into it, so it costs no
		// width; the conversation keeps the plain ground because text there is
		// read for minutes rather than glanced at.
		if (com.inhuman.core.design.LocalWorkbenchComposition.current ==
			com.inhuman.core.design.WorkbenchComposition.Console &&
			(openConversationId == null || showSettings || showAgents || showFiles || showWorkspaces || openWorkspaceId != null)
		) {
			com.inhuman.ui.page.ConsoleCrtOverlay()
		}

		if (shared != null && shareDestinations != null) {
			ShareDestinationDialog(
				conversations = shareDestinations.orEmpty(),
				onPick = { conversation ->
					shareDestinations = null
					shareScope.launch {
						val saved = runCatching {
							saveSharedContent(context, repository, conversation.id, shared)
						}.onFailure { Diag.w("share", "save threw", it) }
							.getOrDefault(false)
						Toast.makeText(
							context,
							if (saved) R.string.share_saved else R.string.share_save_failed,
							Toast.LENGTH_SHORT,
						).show()
						onSharedConsumed()
					}
				},
				onDismiss = {
					shareDestinations = null
					onSharedConsumed()
				},
			)
		}
	}
}

/**
 * Pick the conversation a shared item is copied into when no chat is on screen.
 *
 * The list is the app's own conversations, not a file browser: a share is one
 * item and the destination is a workspace, so the choice a user can actually
 * make is which conversation it belongs to. An empty list is the cold-start
 * case with no conversations yet; creating one is a separate action.
 */
@Composable
private fun ShareDestinationDialog(
	conversations: List<ConversationEntity>,
	onPick: (ConversationEntity) -> Unit,
	onDismiss: () -> Unit,
) {
	WideDialog(
		onDismissRequest = onDismiss,
		title = stringResource(R.string.share_destination_title),
		dismissLabel = stringResource(R.string.common_cancel),
		maxBodyHeight = 420.dp,
	) {
		if (conversations.isEmpty()) {
			Text(
				text = stringResource(R.string.share_destination_empty),
				style = MaterialTheme.typography.bodyMedium,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
			)
		} else {
			conversations.forEachIndexed { index, conversation ->
				if (index > 0) Hairline()
				Text(
					text = conversation.title,
					style = MaterialTheme.typography.bodyLarge,
					modifier = Modifier
						.fillMaxWidth()
						.clickable { onPick(conversation) }
						.padding(vertical = 12.dp),
				)
			}
		}
	}
}

/**
 * The conversation a launch with *start a new conversation* opens.
 *
 * Reopens the conversation that is already there and blank, and only creates one
 * when that is not an option. Without the reuse every launch would write a
 * conversation row and a temporary workspace: someone who opened the app to read
 * yesterday's thread would find a blank "New conversation" on the list after
 * every launch, and the list would slowly fill with rows nobody typed into.
 *
 * Off the main thread: it reads the assistants, the conversation list, one
 * message count and one workspace row, and -- when creating -- writes a
 * workspace row and a conversation row.
 *
 * A null return means "leave the list on screen": there is no assistant to
 * start with (only reachable if the seeded default was somehow lost), or the
 * read failed. The launch is a convenience; failing it must not also fail the
 * app's home screen.
 */
private suspend fun startupConversation(
	repository: ConversationRepository,
	agents: AgentRepository,
	secure: SecureStore,
	title: String,
): String? {
	val assistant = runCatching { NewConversation.assistant(agents.all()) }
		.onFailure { Diag.w("conv", "launch: assistant read failed", it) }
		.getOrNull()
		?: return null
	// Only the newest conversation is considered: if the user has left an old
	// blank conversation behind, reopening it would look like the app restored
	// something they had abandoned. The one a previous launch created is the
	// first row, because creation touches `updatedAt`. The row alone is not
	// enough to call it reusable: a no-greeting scene and a blank conversation
	// in a permanent workspace are both "no messages" and neither is a new chat
	// (`NewConversation.reuse`). Archived rows are not considered at all: the
	// app must not reopen a conversation the user put away.
	val newest = runCatching {
		repository.allActive().firstOrNull()?.let { conversation ->
			val workspace = repository.workspaceRecord(conversation.workspaceId)
			NewConversation.Candidate(
				id = conversation.id,
				agentId = conversation.agentId,
				hasMessages = repository.messageCount(conversation.id) > 0,
				isScene = conversation.sceneJson.isNotBlank() ||
					conversation.rpSnapshotJson.isNotBlank(),
				isTemporaryWorkspace = workspace != null && !workspace.isPermanent,
			)
		}
	}.onFailure { Diag.w("conv", "launch: conversation read failed", it) }
		.getOrNull()
	NewConversation.reuse(listOfNotNull(newest), assistant.id)?.let { return it }

	val created = runCatching {
		repository.create(
			title = title,
			agent = assistant,
			sessionMode = if (secure.newConversationContinuous()) {
				SessionMode.CONTINUOUS
			} else {
				SessionMode.CLASSIC
			},
		)
	}.onFailure { Diag.w("conv", "launch: create failed", it) }
		.getOrNull()
		?: return null
	Diag.i(
		"conv",
		"launch: created id=${Diag.shortId(created.id)} " +
			"agent=${Diag.shortId(created.agentId)}",
	)
	return created.id
}

/**
 * The `inhuman://oauth?code=...&state=...` callback, or null.
 *
 * The manifest filter is deliberately narrow, but an exported activity can be
 * started with any intent; the state check and the pending flow live in
 * `OAuthSession`, not here.
 */
private fun oauthCallbackFrom(intent: Intent?): String? {
	val data = intent?.data ?: return null
	return data.takeIf {
		it.scheme == OAuthProtocol.CALLBACK_SCHEME &&
			it.host == OAuthProtocol.CALLBACK_HOST
	}?.toString()
}

/**
 * A [ViewModelProvider.Factory] for a view model with constructor arguments.
 *
 * Written by hand rather than pulled from a DI framework, which is why the
 * app declares no DI dependency at all: the graph is small enough to read in
 * one screen, and a container would be more configuration than the thing it
 * configures.
 */
private inline fun <reified VM : ViewModel> viewModelFactory(
	crossinline create: () -> VM,
): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
	@Suppress("UNCHECKED_CAST")
	override fun <T : ViewModel> create(modelClass: Class<T>): T = create() as T
}
