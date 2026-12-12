package com.inhuman.core.data.db

import androidx.room.ColumnInfo
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/** Stable ids and wire names for the provider profiles. */
object ProviderIds {
	/** The seeded DeepSeek profile. It uses the legacy chat-key slot. */
	const val DEEPSEEK = "deepseek"
}

object ProviderKinds {
	const val DEEPSEEK = "deepseek"
	const val OPENAI_COMPATIBLE = "openai-compatible"
	/** Anthropic Messages wire API (`/v1/messages`, `x-api-key`). */
	const val ANTHROPIC_MESSAGES = "anthropic-messages"
	/** Google Generative AI wire API (`generateContent` / `streamGenerateContent`). */
	const val GOOGLE_GENERATIVE_AI = "google-generative-ai"
	/** OpenAI's Responses API (`/v1/responses`, typed input items). */
	const val OPENAI_RESPONSES = "openai-responses"
}

object ProviderReasoning {
	const val NONE = "none"

	/** The standard `reasoning_effort` field, nothing else. */
	const val EFFORT = "effort"

	/** DeepSeek's `thinking` object, `user_id` and `reasoning_content` replay. */
	const val DEEPSEEK = "deepseek"

	/**
	 * `reasoning_effort` plus `reasoning_content` replay, without DeepSeek's
	 * `thinking` object or `user_id`.
	 *
	 * OpenCode's gateway accepts the standard effort field and names the
	 * reasoning field `reasoning_content` in its model metadata, but it is not
	 * DeepSeek's API: sending `thinking` or `user_id` is a guess it does not
	 * need. The mode exists so a profile can say exactly that instead of
	 * choosing between "effort is dropped" and "DeepSeek fields are sent".
	 */
	const val OPENCODE = "opencode"
}

/**
 * A chat backend the user configured.
 *
 * Profiles are not secrets: the key is in `SecureStore` under a slot derived
 * from [id]. The built-in DeepSeek profile uses the legacy
 * `deepseek.api_key` slot so an existing install keeps working; every custom
 * profile gets its own slot.
 *
 * `kind` selects the seeded URL and reasoning defaults; the request is the same
 * OpenAI-compatible shape either way. `reasoningMode` exists because
 * `thinking` / `reasoning_effort` / `reasoning_content` are not universal:
 * sending a DeepSeek-specific field to a server that rejects unknown fields
 * makes the first message fail, so a custom profile starts with `none` and the
 * user can opt into the field its provider documents.
 */
@Entity(tableName = "provider_profiles")
data class ProviderProfileEntity(
	@PrimaryKey val id: String,
	val name: String,
	val kind: String = ProviderKinds.OPENAI_COMPATIBLE,
	val baseUrl: String,
	@ColumnInfo(defaultValue = ProviderReasoning.NONE)
	val reasoningMode: String = ProviderReasoning.NONE,
	@ColumnInfo(defaultValue = "1")
	val includeStreamUsage: Boolean = true,
	/** One model id per line, for endpoints without a usable `/models`. */
	@ColumnInfo(defaultValue = "")
	val manualModels: String = "",

	/**
	 * Per-model tags as JSON: `{"wan2.7-image":["image"]}`.
	 *
	 * A provider's model list is everything the account can call, not a list of
	 * chat models, and no field in `/models` says which is which. The app infers
	 * a guess from the id; this column is where the user corrects it.
	 * `ModelTagCodec` is the only reader and writer of the format.
	 */
	@ColumnInfo(defaultValue = "")
	val modelTags: String = "",
	/** The seeded DeepSeek profile cannot be deleted. */
	val isBuiltIn: Boolean = false,
	val createdAt: Long,
	val updatedAt: Long,
)

/**
 * A configured assistant.
 *
 * ## Why this is separate from a conversation
 *
 * A conversation is one thread; an agent is the standing configuration behind
 * it -- instructions, model, and how hard the model should think. Keeping them
 * apart is what lets someone have a "code review" assistant and a "translate"
 * assistant without either one's instructions leaking into the other, and lets
 * the same assistant be reused across many conversations.
 *
 * The conversation stores a copy of the provider, model and effort rather than
 * reading them through the agent on every turn. That copy is what makes editing
 * an agent safe: changing an agent's model must not silently rewrite the
 * settings of conversations already had with it, because a transcript is a
 * record of what was actually said.
 */
@Entity(tableName = "agents")
data class AgentEntity(
	@PrimaryKey val id: String,
	val name: String,
	/**
	 * The instructions sent as the system message.
	 *
	 * Stored and shown verbatim. An assistant whose instructions a user cannot
	 * read is one they cannot trust or fix, and hiding them behind a preset
	 * name is how a prompt ends up doing something nobody intended.
	 */
	val systemPrompt: String,
	/**
	 * The role-play character card, as JSON, or empty for a plain assistant.
	 *
	 * The card is content, not capability: it is rendered into the system
	 * message and cannot add tools, change approvals or widen the workspace.
	 * Stored here rather than in a `characters` table because an assistant is
	 * already "persona + model + tools + approvals", and a character is that
	 * same row with a card attached; a second table would immediately raise
	 * "which one owns the model" with no benefit until cards are shared.
	 *
	 * Empty is the only default that is safe for an upgraded install: no
	 * existing assistant suddenly starts acting in character. [com.inhuman.core.engine.roleplay.RoleplayCodec]
	 * decodes it; a malformed value reads as "no card" rather than breaking the
	 * assistant.
	 */
	@ColumnInfo(defaultValue = "")
	val rpJson: String = "",
	/** Which provider profile answers this assistant. */
	@ColumnInfo(defaultValue = ProviderIds.DEEPSEEK)
	val providerId: String = ProviderIds.DEEPSEEK,
	/** Model id, or null to use whatever the provider defaults to. */
	val model: String? = null,
	/**
	 * Reasoning effort, as the provider spells it, or null for the default.
	 *
	 * Free text rather than an enum on purpose: the levels are per-model and
	 * come from `GET /models`, so an enum here would be a hardcoded guess about
	 * someone else's API -- and would need a release to add a level.
	 */
	val reasoningEffort: String? = null,
	/** Whether thinking is on at all for this assistant. */
	val thinking: Boolean = false,

	/**
	 * Models the workshop may use for `trial_run`, as a JSON array of ids.
	 *
	 * Empty means **inherit this assistant's model**, which is the default: a
	 * rehearsal should test the configuration the user actually runs. One entry
	 * pins the rehearsal to that model; several are a candidate list the author
	 * model may choose from, one trial at a time. The user edits this list in the
	 * assistant editor -- the agent can only choose among the models the user
	 * listed, never add one (`docs/08-port-philosophy.md` §1.8, B tier).
	 */
	@ColumnInfo(defaultValue = "")
	val trialModelsJson: String = "",

	/**
	 * Which tools this assistant may use, as a JSON array of names.
	 *
	 * **Empty string means every tool; `"[]"` means none.** That is the same
	 * distinction a nullable list would carry, kept as a string because Room's
	 * converter lookup did not resolve for `List<String>` on this KSP.
	 * [ToolsColumn] owns the encoding so nothing else has to know it.
	 *
	 * ## Why an allow-list rather than a deny-list
	 *
	 * A deny-list would mean a tool added in a future release becomes available
	 * to every existing assistant the moment it ships. An allow-list means it
	 * becomes available only when someone chooses it -- so the default for a new
	 * capability is "not yet", which is the direction a security-relevant
	 * setting should fail in.
	 *
	 * ## Why names rather than ids
	 *
	 * The name is what the model calls and what the tool registry is keyed by. A
	 * name that no longer exists is ignored at load rather than treated as an
	 * error: a release that renames a tool should leave an assistant slightly
	 * less capable, not broken.
	 */
	@ColumnInfo(defaultValue = "")
	val toolsJson: String = "",

	/**
	 * Provider profile for `suggest_replies`, or null for this assistant's.
	 *
	 * The suggestion request is a separate, optional model call. Letting it use
	 * a different profile is what makes a genuinely cheaper model possible
	 * without changing the model that answers; null keeps the common case
	 * (same provider) from needing two rows.
	 */
	val suggestionProviderId: String? = null,

	/**
	 * Model for `suggest_replies`, or null for the conversation's model.
	 *
	 * Same reason as [suggestionProviderId]: the owner may want a small, fast
	 * model for three short lines while the answer keeps the larger one. Null
	 * is deliberately "inherit", not "unset": a conversation started before
	 * this feature existed keeps working without a choice.
	 */
	val suggestionModel: String? = null,

	/**
	 * Instructions for the suggestion model, or null for the built-in prompt.
	 *
	 * User text, so it is never logged (`docs/10-diagnostics.md`). It shapes
	 * only the extra request; it cannot change what the assistant is allowed to
	 * do, because the suggestion model is given no tools.
	 */
	val suggestionPrompt: String? = null,

	/**
	 * Whether the suggestion model is asked for text or for a tool call.
	 *
	 * `tool` is the default because the result is machine-read; `text` exists
	 * for a model that does not support tool calling, and the parser is the
	 * same one either way. A stored value the app does not know reads as `tool`
	 * rather than as an error.
	 */
	@ColumnInfo(defaultValue = "tool")
	val suggestionFormat: String = "tool",

	val createdAt: Long,
	val updatedAt: Long,
	/** The one seeded on first launch. Cannot be deleted from the UI. */
	val isDefault: Boolean = false,
) {
	/** The selection, or null for every tool. */
	val tools: List<String>? get() = ToolsColumn.decode(toolsJson)
}

/**
 * One derived summary of the earlier part of a conversation.
 *
 * This is **not** a replacement for the transcript and not a message: every
 * original row stays in `messages`. The summary is only a request projection
 * marker, so a branch switch, a rewind or a bad summary can be undone without
 * losing what was said. [throughMessageId] must be on the active path; a
 * summary whose boundary is not found is ignored rather than applied to the
 * wrong prefix.
 */
@Entity(
	tableName = "context_summaries",
	foreignKeys = [
		ForeignKey(
			entity = ConversationEntity::class,
			parentColumns = ["id"],
			childColumns = ["conversationId"],
			onDelete = ForeignKey.CASCADE,
		),
	],
	indices = [Index("conversationId")],
)
data class ContextSummaryEntity(
	@PrimaryKey val conversationId: String,
	/** Last active message covered by [summary]. */
	val throughMessageId: String,
	val summary: String,
	/** `manual` for the classic compaction, `auto` for automatic maintenance. */
	@ColumnInfo(defaultValue = "manual")
	val kind: String = "manual",
	/**
	 * How much the summary covers. Nullable rather than 0: a manual summary
	 * written before these columns existed has no recorded coverage, and "0
	 * turns" would be a claim it does not make.
	 */
	val coveredTurns: Int? = null,
	val coveredMessages: Int? = null,
	/** Estimated tokens, for display and the usage overview. */
	val summaryTokens: Int? = null,
	/** Set when the brief had to be cut at a section boundary. */
	@ColumnInfo(defaultValue = "0")
	val truncated: Boolean = false,
	val createdAt: Long,
	val updatedAt: Long,
)

/**
 * A workspace, independent of any one conversation.
 *
 * A temporary workspace is created with its first conversation and is deleted
 * with it. A permanent workspace outlives every conversation that uses it and
 * may be empty. The directory name is [id]; [name] is only what the user sees,
 * so renaming never moves files.
 *
 * This row is the source of truth for lifetime. The files themselves are still
 * plain directories under [Database.workspacesRoot]; a directory is an orphan
 * only when no workspace row names it, never because no conversation does.
 */
@Entity(
	tableName = "workspaces",
	indices = [Index("isPermanent")],
)
data class WorkspaceEntity(
	@PrimaryKey val id: String,
	val name: String,
	/** True for a workspace created on its own or promoted from a temporary one. */
	@ColumnInfo(defaultValue = "0")
	val isPermanent: Boolean = false,
	/**
	 * The one conversation that owns a temporary workspace.
	 *
	 * Null for a permanent workspace. A temporary workspace deliberately holds
	 * exactly one conversation: otherwise deleting its owner would delete files
	 * another conversation is still using.
	 */
	val ownerConversationId: String? = null,
	/**
	 * What this workspace is for, or [WorkspaceKinds.NONE] for an ordinary one.
	 *
	 * A workspace kind is a data attribute, not a permission level: it decides
	 * which *host-appended helpers* a conversation in this workspace gets
	 * ([WorkspaceKinds.WORKSHOP] adds the role-play authoring helpers, the
	 * scene-proposal tool and the app-configuration read/draft helpers). None of
	 * those helpers can reach the network, execute anything, or read a workspace
	 * file the conversation's tool set did not already allow. Capability-bearing
	 * tools still come from the assistant and the conversation's own tool list,
	 * so this column cannot widen what an agent may do -- see
	 * `docs/proposals/workshop-merge.md` and `docs/07-gotchas.md` A31.
	 *
	 * Empty is the default so every workspace an upgrade already has stays an
	 * ordinary one; nothing is promoted automatically.
	 */
	@ColumnInfo(defaultValue = "")
	val kind: String = WorkspaceKinds.NONE,
	val createdAt: Long,
	val updatedAt: Long,
	/**
	 * The conversations the built-in workshop may read, as JSON.
	 *
	 * Each entry is `{"id": <conversation id>, "from": <first turn>,
	 * "to": <last turn>}`; a null from/to means "from the beginning" / "to the
	 * end". The user's gesture in the workshop sheet is the only writer, the
	 * list is workshop-level (every non-scene workshop conversation sees the
	 * same set), and an empty value means nothing is shared -- the
	 * `read_conversation` helper is absent rather than present with nothing to
	 * show. Information, not capability: it adds no network, file or tool the
	 * workshop did not have, and the selected text is only sent to the
	 * provider the workshop conversation already uses. See
	 * `docs/proposals/conversation-references.md` and `docs/07-gotchas.md` A45.
	 */
	@ColumnInfo(defaultValue = "")
	val readableConversationsJson: String = "",
) {
	/** The conversations shared with the workshop; empty means none. */
	val readableConversations: List<SharedConversation>
		get() = SharedConversationsColumn.decode(readableConversationsJson)
}

/**
 * The known workspace kinds.
 *
 * Deliberately a tiny closed set rather than free text: an unknown string is
 * treated as an ordinary workspace by every reader, so a kind added by a newer
 * release degrades to "no extra helpers" rather than to an error.
 *
 * At most one row has the workshop kind:
 * [ConversationRepository.workshop] finds the built-in one, and the app creates
 * it lazily from the home entry.
 */
object WorkspaceKinds {

	/** An ordinary workspace: no extra host helpers. */
	const val NONE = ""

	/**
	 * The one built-in workshop.
	 *
	 * At most one row has this kind; the app creates it lazily when the user
	 * opens the workshop entry (see [ConversationRepository.ensureWorkshop]) and
	 * is the only writer. It is app-owned: the user can neither create another
	 * one, rename this one nor delete it, because it is a feature surface rather
	 * than a shared folder, and deleting it would take the scenes and materials
	 * that live there with it.
	 *
	 * In a non-scene conversation there, the host appends the role-play
	 * authoring helpers and the app-configuration read/draft helpers: they can
	 * prepare a scene proposal, read the app's own configuration and prepare
	 * drafts, but no row is written by a tool and no capability is added -- see
	 * `docs/proposals/workshop-merge.md`.
	 *
	 * Schema v29 rewrites the v28 `"roleplay"` and `"studio"` values into this
	 * one (the role-play row is the survivor when both exist); no runtime code
	 * should ever see the legacy strings.
	 */
	const val WORKSHOP = "workshop"
}

/**
 * A conversation.
 *
 * [workspaceId] is the directory name on disk and points at a [WorkspaceEntity].
 * It is deliberately **not** the primary key: the id is the database's
 * business, the workspace directory is the filesystem's, and tying them
 * together means a future change to either forces a migration of the other.
 *
 * It is stable and opaque rather than derived from the title. A directory
 * named after a title would have to be renamed whenever the user renamed the
 * conversation, and every rename is a chance to orphan the files inside it.
 *
 * More than one conversation may name the same workspace: that is what a
 * permanent workspace is for. The index is therefore **not unique**; the old
 * unique index encoded the one-conversation-per-workspace model and had to be
 * replaced in the v11 migration.
 */
@Entity(
	tableName = "conversations",
	indices = [
		Index(value = ["workspaceId"]),
		Index("agentId"),
	],
)
data class ConversationEntity(
	@PrimaryKey val id: String,
	val title: String,
	/** The [WorkspaceEntity] this conversation uses. */
	val workspaceId: String,
	/** The assistant this conversation was started with. */
	val agentId: String? = null,
	/** The provider profile this conversation uses; copied at creation. */
	@ColumnInfo(defaultValue = ProviderIds.DEEPSEEK)
	val providerId: String = ProviderIds.DEEPSEEK,
	/**
	 * Model in use, copied from the agent at creation and editable per
	 * conversation.
	 *
	 * Copied rather than joined so that editing an agent does not rewrite the
	 * settings of conversations already held -- what was said is a record, and
	 * the settings that produced it are part of that record.
	 */
	val model: String? = null,
	/** Reasoning effort for this conversation. Null means the model default. */
	val reasoningEffort: String? = null,
	val thinking: Boolean = false,

	/**
	 * Tools available in this conversation, copied from the assistant at
	 * creation. Empty string means every tool.
	 *
	 * Copied for the same reason as the model, and more besides. Editing an
	 * assistant's tools must not silently change what a conversation already
	 * held can do -- and here that is not only record-keeping: a transcript
	 * contains tool calls that were permitted when they ran, and a later edit
	 * that removed the tool would leave the record describing something the app
	 * no longer allows.
	 */
	@ColumnInfo(defaultValue = "")
	val toolsJson: String = "",

	val createdAt: Long,
	val updatedAt: Long,
	val pinned: Boolean = false,

	/**
	 * The last finished turn the user has not looked at, if any.
	 *
	 * Empty is the ordinary state. [UnreadState.READY] means a turn ended while
	 * this conversation was not on screen and the list should mark it;
	 * [UnreadState.FAILED] is the same with the turn's failure, so the row can
	 * say the reply failed instead of claiming one is ready. Writing the state
	 * is a **display** decision -- which turn ended, and whether the user was
	 * watching it -- not a second copy of the transcript, and opening the
	 * conversation clears it.
	 *
	 * This is one column rather than a timestamp compared against the newest
	 * answer because the turn boundary, not the message row, is what the user
	 * experiences as "a reply arrived": a tool round appends rows too, and a
	 * "lastReadAt" rule would have to re-derive the answer boundary from the
	 * tree on every list query. Additive and defaulted to empty, so an upgrade
	 * starts with nothing unseen.
	 */
	@ColumnInfo(defaultValue = "")
	val unreadState: String = UnreadState.NONE,

	/**
	 * Whether this conversation's first SSH call has been acknowledged.
	 *
	 * Per conversation, not per assistant: consenting in one thread does not
	 * consent to the same assistant in another. The app does not configure
	 * remote hosts, so this is the only persistent state SSH adds.
	 */
	@ColumnInfo(defaultValue = "0")
	val sshAllowed: Boolean = false,

	/**
	 * Whether this conversation's first URL download has been acknowledged.
	 *
	 * Per conversation for the same reason [sshAllowed] is: the app makes an
	 * outbound request on the model's behalf, and a URL can carry data out.
	 * Consenting in one thread must not consent to the same assistant in
	 * another. Additive and defaulted, so an upgrade starts with downloads
	 * unallowed -- the only safe meaning for a consent flag.
	 */
	@ColumnInfo(defaultValue = "0")
	val downloadAllowed: Boolean = false,

	/**
	 * The once-per-conversation acknowledgement for `web_fetch_local`.
	 *
	 * The same capability as [downloadAllowed] -- a model-named URL the app
	 * requests from this device, free and unlimited -- so it is a separate
	 * consent flag, not a reused one: agreeing to save bytes to the workspace
	 * is not agreeing to put a page's text into the conversation. Additive and
	 * defaulted, so an upgrade starts with local fetches unallowed.
	 */
	@ColumnInfo(defaultValue = "0")
	val localFetchAllowed: Boolean = false,

	/**
	 * How many `trial_run` requests this conversation may still make.
	 *
	 * A budget, not a consent flag: the user authorizes a number of requests
	 * at the first rehearsal in a conversation, each request spends one, and
	 * zero means the next call asks again. Zero is also the upgrade default --
	 * an existing conversation has never been asked, and "not answered" is not
	 * a grant. The number is per conversation for the same reason the consent
	 * flags are: a rehearsal is spent in the thread that asked for it.
	 *
	 * Only meaningful while [trialBudgetUnlimited] is off; read the pair
	 * through `TrialBudget`/`trialBudgetOf`, never this field alone.
	 */
	@ColumnInfo(defaultValue = "0")
	val trialBudgetRemaining: Int = 0,

	/**
	 * Whether this conversation's rehearsal budget has no request cap.
	 *
	 * A separate column, not a sentinel count: "no limit" is a different
	 * authorization from a number, and a negative or maximum count in
	 * [trialBudgetRemaining] would be a value every `> 0` check and every
	 * `remaining - 1` silently misreads. Additive and defaulted off, so an
	 * upgraded conversation keeps the counted grant it has (or the absence of
	 * one) -- an uncapped spend is a choice the user makes in the consent
	 * dialogue, never an upgrade default.
	 */
	@ColumnInfo(defaultValue = "0")
	val trialBudgetUnlimited: Boolean = false,

	/**
	 * The saved SSH hosts this conversation may use, as ids.
	 *
	 * Empty means none, and that is a capability, not a preference: with no
	 * host selected the SSH tools are not registered at all, so an unlisted
	 * machine cannot be reached even if the model supplies credentials. Only
	 * the user writes this (the chat's host sheet), and a change takes effect
	 * on the next turn -- the same rule as [toolsJson], for the same reason.
	 */
	@ColumnInfo(defaultValue = "")
	val sshHostsJson: String = "",

	/**
	 * The `AGENTS.md` block pinned when this conversation first built a request.
	 *
	 * Null means "not pinned yet"; an empty string means "pinned, with no
	 * file". The block is stored whole, not re-read from the workspace, so a
	 * later edit to the file cannot change this conversation's system message
	 * (or invalidate its cache prefix). New conversations pin the file as it is
	 * then; the chat menu's reload replaces this string deliberately.
	 */
	val workspaceInstructions: String? = null,

	/**
	 * The role-play scene, as JSON, or empty for an ordinary conversation.
	 *
	 * The scene is additional setting for one story (world, premise, who the
	 * user plays, narration format) and belongs to the conversation, not the
	 * assistant: the same character can be dropped into several unrelated
	 * stories. A scene only changes what the model is told; it cannot add a
	 * tool or change an approval, and a scene conversation's tool list is the
	 * ordinary conversation tool sheet.
	 */
	@ColumnInfo(defaultValue = "")
	val sceneJson: String = "",

	/**
	 * The frozen role-play persona: the assistant prompt, display name and card
	 * that this conversation sends, as JSON.
	 *
	 * Empty means "not pinned yet": a scene created before this column existed
	 * reads the live assistant row until its first turn pins a copy, and a
	 * non-role-play conversation never pins. Once non-empty, editing the
	 * assistant -- its card, prompt or name -- no longer changes this
	 * conversation's system message, which is the promise a story needs: a card
	 * edit in scene 3 must not rewrite what was already said in scenes 1 and 2.
	 * The chat's scene-settings dialog can replace the snapshot deliberately.
	 *
	 * [com.inhuman.core.engine.roleplay.RoleplaySnapshot] is the shape; the card
	 * is kept as JSON text so a field from a newer release survives the copy.
	 */
	@ColumnInfo(defaultValue = "")
	val rpSnapshotJson: String = "",

	/**
	 * How this conversation maintains its request projection.
	 *
	 * [SessionMode.CLASSIC] keeps the manual compaction; [SessionMode.CONTINUOUS]
	 * lets the app maintain a rolling brief on its own. The column defaults to
	 * classic on purpose: an old conversation, or a caller that forgot to pass a
	 * mode, must not start spending on automatic maintenance. Only the user's
	 * explicit choice creates a continuous conversation.
	 */
	@ColumnInfo(defaultValue = SessionMode.CLASSIC)
	val sessionMode: String = SessionMode.CLASSIC,

	/**
	 * When the user archived this conversation, or null while it is in the home
	 * list.
	 *
	 * Archive is a **list state**, not a delete and not a capability: the row,
	 * its messages, its workspace (temporary or permanent), its rewind points
	 * and its settings all stay exactly where they were. The home list asks for
	 * `archivedAt IS NULL`; the archived view asks for the opposite, and
	 * restoring writes null. Nothing else in the app reads this column -- a
	 * scene still freezes its persona, an assistant still counts the
	 * conversation, a timed run still runs, and a backup still carries it.
	 *
	 * No `pinned` value is kept while archived (see [ConversationDao.archive]):
	 * pinned is an ordering rule for the home list, and a restored conversation
	 * that jumped back to the top of the pinned group would be a surprise the
	 * user did not ask for. `updatedAt` is untouched too, so a restore returns
	 * the row to its old place in the transcript order instead of making it
	 * look like it was just used.
	 */
	val archivedAt: Long? = null,
) {
	/** The selection, or null for every tool. */
	val tools: List<String>? get() = ToolsColumn.decode(toolsJson)

	/** The hosts this conversation may use; empty means none. */
	val sshHosts: List<String> get() = HostsColumn.decode(sshHostsJson)
}

/**
 * How a conversation's last finished turn reads on the home list.
 *
 * Text rather than a boolean or an ordinal so a newer build's value cannot be
 * mistaken for one of these: an unknown stored state displays as "nothing
 * unseen", which is the reading that cannot invent a badge. [FAILED] is an
 * unread state too -- the user has not seen the failure -- so both are cleared
 * by the same "opened the conversation" event.
 */
object UnreadState {

	const val NONE = ""

	/** A turn finished normally while the conversation was not on screen. */
	const val READY = "ready"

	/** A turn ended with an error while the conversation was not on screen. */
	const val FAILED = "failed"
}

/**
 * The encoding for a tool selection, in one place.
 *
 * The distinction it preserves is the point: **empty is "no selection" and
 * means every tool**, while **`[]` is a selection of nothing**. Flattening the
 * two would turn a deliberately text-only assistant into an all-tools one, or
 * strip an assistant of everything, depending on which way it was flattened.
 *
 * A malformed value decodes to null -- absent -- rather than to an empty list,
 * because absent is the reading that fails toward keeping the assistant usable.
 */
object ToolsColumn {

	/** Every tool. What an assistant created before the column existed gets. */
	const val ALL = ""

	/** No tools at all. */
	const val NONE = "[]"

	fun encode(tools: List<String>?): String =
		if (tools == null) ALL else JsonArray(tools.map { JsonPrimitive(it) }).toString()

	fun decode(raw: String): List<String>? {
		if (raw.isBlank()) return null
		return runCatching {
			(Json.parseToJsonElement(raw) as? JsonArray)
				.orEmpty()
				.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
		}.getOrNull()
	}
}

/**
 * The encoding for an assistant's rehearsal model list.
 *
 * Empty is a real state -- "inherit the assistant's model" -- so unlike
 * [HostsColumn] this is not "no models": it is the default, and `[]` never
 * appears. Order is preserved because the first entry is the default choice
 * when the author model does not name one.
 */
object TrialModelsColumn {

	fun encode(models: List<String>): String =
		if (models.isEmpty()) "" else JsonArray(models.distinct().map { JsonPrimitive(it) }).toString()

	fun decode(raw: String): List<String> {
		if (raw.isBlank()) return emptyList()
		return runCatching {
			(Json.parseToJsonElement(raw) as? JsonArray)
				.orEmpty()
				.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
		}.getOrElse { emptyList() }
	}
}

/**
 * The encoding for a conversation's allowed SSH hosts.
 *
 * Deliberately unlike [ToolsColumn]: there is no "everything" state. An empty
 * string and `[]` both mean **no hosts**, because "all saved hosts" would be a
 * grant the user never made -- adding a host in Settings must not silently
 * widen an existing conversation.
 */
object HostsColumn {

	fun encode(hosts: List<String>): String =
		if (hosts.isEmpty()) "" else JsonArray(hosts.distinct().map { JsonPrimitive(it) }).toString()

	fun decode(raw: String): List<String> {
		if (raw.isBlank()) return emptyList()
		return runCatching {
			(Json.parseToJsonElement(raw) as? JsonArray)
				.orEmpty()
				.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
		}.getOrDefault(emptyList())
	}
}

/**
 * How a conversation maintains its request projection.
 *
 * Stored as text rather than an enum ordinal so a value written by a newer
 * build cannot silently become a different mode (the same reason
 * `ApprovalDecision` stores names). [parse] is deliberately one-way: anything
 * that is not the continuous marker reads as [CLASSIC], which is the mode that
 * does **not** spend money on automatic maintenance. A typo, a blank or an
 * unknown future value therefore fails toward "no extra requests".
 */
object SessionMode {

	/** Today's behaviour: the user triggers compaction manually. */
	const val CLASSIC = "classic"

	/** The app maintains a rolling brief and a bounded verbatim window. */
	const val CONTINUOUS = "continuous"

	fun parse(raw: String?): String = if (raw == CONTINUOUS) CONTINUOUS else CLASSIC
}

/**
 * One message, as a node in a tree.
 *
 * ## Why a node rather than a row per message
 *
 * The flat shape -- `messages(conversation_id, role, content)` ordered by
 * timestamp -- cannot express the three things a chat client is expected to do:
 * regenerate a reply, edit a message and re-run from there, and switch between
 * the results. All three produce a *branch*: several assistant replies for one
 * user turn, of which one is currently shown.
 *
 * Modelling that as a list means either duplicating the prefix on every
 * regeneration or bolting on a side table later. Modelling it as a tree makes
 * it fall out: [parentId] links a message to the turn it answers, and
 * [ConversationEntity]'s active path is the chain from a leaf to the root.
 *
 * [selectedChildId] is what records which branch is currently shown. It lives
 * on the parent because "which of my children is active" is a property of the
 * parent, not of the children.
 *
 * Retrofitting this is painful, which is why it is here in the first schema
 * rather than after a simpler version has been shipped.
 */
@Entity(
	tableName = "messages",
	foreignKeys = [
		ForeignKey(
			entity = ConversationEntity::class,
			parentColumns = ["id"],
			childColumns = ["conversationId"],
			onDelete = ForeignKey.CASCADE,
		),
	],
	indices = [
		Index("conversationId"),
		Index("parentId"),
	],
)
data class MessageEntity(
	@PrimaryKey val id: String,
	val conversationId: String,
	/** The message this one answers, or null for the first turn. */
	val parentId: String?,
	/** Role as the wire format names it: user, assistant, system, tool. */
	val role: String,
	/** Visible answer text. */
	val content: String,
	/**
	 * Reasoning, kept because dropping it breaks replay.
	 *
	 * Measured against the live API: replaying a transcript that contains a
	 * thinking turn without its `reasoning_content` is rejected with HTTP 400,
	 * and the deciding factor is the previous turn's thinking state rather than
	 * whether tools were used. So this is not display state that can be
	 * discarded after rendering -- it is part of the request.
	 */
	val reasoning: String? = null,
	/**
	 * Anthropic's opaque signature for [reasoning].
	 *
	 * Replaying a thinking block without its signature is rejected; the column
	 * is nullable because every other provider, and every row written before
	 * this field existed, has no signature.
	 */
	val reasoningSignature: String? = null,
	/**
	 * Opaque provider input items to replay with this assistant message.
	 *
	 * OpenAI Responses reasoning items carry encrypted content that a tool turn
	 * must pass back. Stored as JSON for the adapter that produced it; no other
	 * part of the app interprets it.
	 */
	val providerState: String? = null,
	val model: String? = null,
	val finishReason: String? = null,
	val createdAt: Long,

	// Token accounting. Nullable because not every provider reports it, and a
	// zero would be indistinguishable from "not reported".
	val promptTokens: Int? = null,
	val completionTokens: Int? = null,
	val cachedPromptTokens: Int? = null,
	val reasoningTokens: Int? = null,

	/**
	 * Measured latency, stored because a number that is only computed live
	 * disappears the moment the message is reloaded -- and a user comparing two
	 * models wants yesterday's figures as much as this turn's.
	 */
	val timeToFirstTokenMs: Long? = null,
	val generationMs: Long? = null,

	/** Which child branch is currently shown beneath this message. */
	val selectedChildId: String? = null,
	/** Set when the turn ended in an error, so the UI can mark it. */
	val error: String? = null,

	/**
	 * Tool calls this assistant turn requested, as a JSON array.
	 *
	 * Stored as text rather than a child table because it is only ever read and
	 * written whole, alongside its message. A join would add a table and a
	 * query for something that is never queried independently.
	 */
	val toolCallsJson: String? = null,

	/**
	 * For a tool-result message: the id of the call it answers.
	 *
	 * The wire format requires every call to be answered, and answering the
	 * wrong one is worse than not answering -- the model then sees a result
	 * attached to an operation that did not produce it.
	 */
	val toolCallId: String? = null,

	/** For a tool-result message: which tool produced it, for display. */
	val toolName: String? = null,

	/**
	 * Paths this turn changed, as a JSON array of `{"path": ..., "kind": ...}`.
	 *
	 * Written on the final assistant row after the turn ends. Nullable because
	 * old rows predate the column and a read-only turn has nothing to report.
	 */
	val changedFilesJson: String? = null,

	/**
	 * The role-play status document's values after this turn, as JSON.
	 *
	 * A per-row snapshot rather than a mutable conversation-level copy, because
	 * Rewind and branch switching are row operations: deleting a turn must put
	 * the status page back to what it said before that turn, and switching a
	 * branch must show the state that branch ended in. Nullable: an ordinary
	 * chat has no status page, and rows written before schema v33 predate the
	 * column. Display/context data only, never part of a request.
	 */
	val rpStateJson: String? = null,

	/**
	 * Images attached to this message, as a JSON array of
	 * `{"path": ..., "mime": ...}`.
	 *
	 * Paths into the conversation's workspace rather than copies of the bytes: a
	 * screenshot inside a row would be duplicated state that can disagree with
	 * the file the user can see and delete, and a transcript is read on every
	 * screen open. The bytes are loaded when a request is built, which is the
	 * only time they are wanted.
	 */
	val attachmentsJson: String? = null,

	/**
	 * Whether this turn ran a tool that changed the workspace.
	 *
	 * ## Why this is stored rather than derived
	 *
	 * It could be recomputed by looking up each tool name from
	 * [toolCallsJson] and asking that tool whether it mutates -- but only while
	 * every tool still exists under the same name. A release that renames
	 * `write_file`, or drops the tool a stored call refers to, would silently
	 * reclassify history: an old reply that really did write a file would start
	 * being offered for regeneration, and the write would happen again.
	 *
	 * Recording the fact at the moment it happened cannot be invalidated by a
	 * later change to the tool list.
	 *
	 * ## What it guards
	 *
	 * Regenerating re-runs the whole turn, tools included. For a text answer
	 * that is free; for one that wrote or deleted files it means doing it twice.
	 */
	val mutated: Boolean = false,

	/**
	 * True for a user message sent *while the turn was already running*.
	 *
	 * The row is a real user message -- it is what the model read, and it is
	 * shown and exported as the user's words -- but it is **not a new turn**. It
	 * belongs to the turn whose user message precedes it, and the code that
	 * groups turns (the footer, the turn jump list, Rewind, compaction
	 * boundaries) reads this flag so one turn stays one turn. Without it, every
	 * such insertion would move `lastUser` forward, orphan the start checkpoint
	 * (which is keyed by the turn's user id) and offer a Rewind that cannot
	 * restore anything.
	 *
	 * Additive with a false default: an upgraded transcript has no insertions,
	 * so every existing row is a turn root, which is the shape it was written
	 * in.
	 */
	@ColumnInfo(defaultValue = "0")
	val injected: Boolean = false,
)
