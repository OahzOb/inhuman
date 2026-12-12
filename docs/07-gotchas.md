# 07 — Gotchas: what is load-bearing, and what is currently wrong

Read this one when you are about to change something and have not read the rest.
Every entry was verified against the source, and the file and line are given so
you can re-verify cheaply.

Three sections: **A** is rules that will silently break something if undone,
**B** is things that are wrong today, and **C** is places where a comment claims
something the code does not do. Section C is this repository's definition of a
bug, not a nitpick.

---

## A. Load-bearing — undoing these restores a bug

### A1. A failure chunk must be `trySend`-ed *before* `close()`

`DeepSeekProvider.kt:87-102`. A chunk sent after the channel closes is **dropped**,
and the collector then sees the flow end normally. It previously read
`close()` then `trySend(...)`, so every DNS failure, refused connection and TLS
error arrived at the view model as an empty successful stream: no error, no
transcript entry, and a reply bubble deleted for being empty. It looked like the
model had nothing to say. Pinned by `CallbackFlowFailureDeliveryTest`, because the
rule is a fact about the coroutines library rather than about that file.

### A2. The closing `appendMessage` is wrapped in `NonCancellable` when a turn ends

`ChatViewModel.kt:1040`. A cancelled coroutine refuses to suspend, so without it
`appendMessage` throws and the part of the answer already received never reaches
the database — after the user was billed for it.

### A3. `SessionWorkspace.resolve()` is the only place a path becomes a `File`

`SessionWorkspace.kt:41-113`, and the rule is restated in `WorkspaceTool.kt:7-13`.
No symlinks, ever, plus a canonical-prefix check with the `+ separator` that
closes the sibling-prefix hole. Nothing else may construct a path from model
input — including `WorkspaceDocumentsProvider`, which routes its ids through
`resolve` for exactly this reason (`WorkspaceDocumentsProvider.kt:249-256`).

### A4. Message order needs its tie-break, and it is expressed twice

`ORDER BY createdAt ASC, id ASC` in both message queries must equal the Kotlin
comparator inside `ConversationStore.walkActive` (`InhumanDatabase.kt`). A tool
result and the turn that asked for it routinely share a millisecond. Two rules
that disagree would render the transcript in one order and choose branches by
another.

Note the second expression: `ConversationRepository.branches` cannot see the
private comparator and reproduces "newest" as `children.last()`, relying on
`childrenOf`'s ORDER BY. If you change one, change both. One walk now serves the
full rows, search's `BranchRow`s and the rewind gate's `MessageTurnRow`s, so
those three cannot disagree with each other.

### A5. `mutates` and `needsApproval` are different questions

`Tool.kt:43-84`. `mutates` = "would replaying this with tools change state?
afterwards"; `needsApproval` = "may this call happen?" *before*. `mutates`
deliberately has **no default**: a default `false` on a writer is how a retry
with tools writes twice. Regeneration keeps the tool definitions for prompt-cache
matching but suppresses calls, so this flag is a record about replay-with-tools,
not a blanket refusal. `needsApproval` **takes the arguments**, because "writing a
new file may be fine while overwriting an existing one is not".

### A6. The quota check walks the tree once

`SessionWorkspace.usage()` (`:155-167`). Asking for bytes and count separately
traversed the workspace twice per write: 106 ms per `write_file` in a 2,000-file
workspace, ~86 ms of it walks. `usedBytes()` and `fileCount()` each call `usage()`
again, so calling them in turn restores the cost — which `FilesViewModel.refresh()`
currently does (`FilesViewModel.kt:138-141`).

### A7. Tool-call arguments are fragments, and the first frame carries the opening one

`StreamChunk.kt:69-79` and `DeepSeekStreamDecoder.kt:130-160`. Parsing per
fragment is the most common way tool calling breaks. Emitting only the `Start`
chunk on the frame that opens a call drops the opening argument fragment, and the
assembled JSON then fails with a missing brace — a failure that only appears once
a tool is actually called with arguments. `ToolCallDelta` must also
**concatenate** the name fragments (`ChatViewModel.kt:945-949`); keeping only the
first produced a tool named `read_` instead of `read_file`.

### A8. `ToolCallStart.index` is the provider's ordering key, not arrival order

`StreamChunk.kt:56-62`. Parallel calls stream interleaved; keying on arrival order
silently corrupts every call after the first.

### A9. Reasoning must be persisted and replayed whenever thinking was on

`ChatTypes.kt:91-117`, measured: thinking on with `reasoning_content` omitted is
**HTTP 400 whether or not tools are present**. The documented rule ties it to
tools; the measurement says it follows the thinking state. A transcript that
drops reasoning works right up until a thinking turn is replayed, then fails with
a 400 that points at the wrong thing.

### A10. `image_url` is an object, not a string

`DeepSeekRequest.kt:114-124`. The bare-string form returns 422. And **vision is
checked before the image is built**, because sending an image to a text-only
model returns **200** and the model answers about `[Unsupported Image]` while
sounding like it looked (`ChatTypes.kt:55-61`).

### A11. `mutated` is stored, and written *after* the row exists

`Entities.kt:298-318`. Derived flags would silently reclassify history when a
tool is renamed or removed, and then re-run a real write. `markMutated` is a
separate statement (`InhumanDatabase.kt:101-108`) because tools run after the
stream closes; without it the record disappears on restart. It no longer gates
regeneration: the final-answer retry keeps definitions but suppresses calls.

### A12. `ToolsColumn` garbage decodes to "every tool"

`Entities.kt:163-182`: `""` → `null` → everything; `"[]"` → nothing; malformed →
`null` → **everything**. A typo widens permissions rather than narrowing them.
That is the safe direction and it is deliberate.

### A13. `null` and `[]` tool selections are different answers

`ToolCatalog.kt:66-92`. `null` = everything including tools added later; `[]` =
nothing. Collapsing them makes one of the two impossible to express.
`allSelection()` returns **`null`**, not the full list. A new assistant gets the
explicit ten-name list instead (`AgentRepository.kt:85-98`).

### A14. Workspace rows and directories are ordered for the sweep

`ConversationRepository.create` writes the temporary workspace row first, then
the conversation row, then `mkdirs()`; `delete` removes the directory first and
the rows second. That ordering is what makes the orphan sweep safe: an
interrupted operation leaves a directory with no workspace row, which the sweep
can find, rather than a row pointing at a missing directory, which nothing can.
A permanent workspace rows-first is also what lets an empty workspace survive
startup.

### A15. `runBlocking` appears only around two reads in the provider

`WorkspaceDocumentsProvider.kt`. Every method runs on a Binder thread that
DocumentsUI blocks on, hence `MAX_CHILDREN = 500` and the caps. The two are
`workspaces().byId(documentId)` — resolving the document id that the provider
itself publishes — and `workspaces().all()` for the root listing. Both are
primary-key or small-table reads; a conversation lookup must not be used here
because a permanent workspace can have several conversations.

### A16. The demo script reads the transcript, not a counter

`DemoProvider.kt:131-146`. A provider is stateless; a counter would desynchronise
the moment a reply was regenerated or a branch switched, then call delete on a
file that is already gone.

### A17. Vertical rhythm lives in `Layout.Space`

`Layout.kt:50-92`. It was literals once, and the transcript spent more vertical
space on the gaps than on the things: a one-line collapsed tool result stood 53dp
tall with an 18dp gap.

### A18. Web keys are not chat keys, and there is no fallback

`WebToolProviders` reads `web.deepseek.api_key` / `web.exa.api_key`, never
`deepseek.api_key` or `provider.<id>.api_key`. A "convenience" fallback would
silently authorize a paid service from a credential the user configured for
something else, and rotating the chat key would change who bills the search. The
chat key alone must leave the search tool unregistered; `WebToolProvidersTest`
pins that.

### A19. Reasoning fields are not universal

`thinking`, `reasoning_effort` and `reasoning_content` are three different
contracts. `reasoning_mode = none` must send none of them; an arbitrary
OpenAI-compatible server that rejects unknown fields otherwise fails on the first
message. The built-in DeepSeek profile is the only seeded row with
`reasoning_mode = deepseek`. The wire options are pinned by
`ProviderWireOptionsTest`.

### A20. The DeepSeek key has three lives, deliberately

The built-in profile keeps the legacy `deepseek.api_key` slot so an upgrade does
not ask for the key again. Custom profiles use `provider.<uuid>.api_key`. Web
tools use neither. Do not "simplify" these into one slot: the first is a chat
credential, the second is a per-profile credential, and the third is a paid-tool
credential with a different blast radius.

### A21. An automatic retry is per round, and it discards that round's output

`ChatEngine` retries a failed provider request itself, up to
`RetryPolicy.DEFAULT_MAX_RETRIES` (five re-sends). Three properties are
load-bearing:

- **The unit is a round, not the turn.** Retrying the turn would replay every
  completed round's tool calls, including a write or `ssh_exec`. The engine
  retries only the request that failed, before its assistant message is
  committed and before its tools run.
- **The failed attempt's bytes are dropped.** These APIs offer no resume. The
  engine clears its accumulators and emits `EngineEvent.Retrying`; the host
  simulates a fresh row by clearing `parts` and replacing the `deltas` channel.
  Appending a retry to the partial text produces `HiHi`-style duplicates that
  are invisible until the stream ends.
- **A `Finish` followed by an `IOException` is a clean answer.** The closing
  socket is not a reason to pay for the completion again; only an `IOException`
  after `Finish` is ignored this way, because a decoder failure can mean a lost
  tool call.

`ChatEngineTest` pins the tool execution count across a later-round retry, the
five-retry exhaustion, the permanent-failure path, and the post-`Finish` case.

### A22. Bilibili reads are absent when off, and they take ids — never URLs

The ten `bili_*` tools are an app-proxied external read, not a new remote
capability, and three rules keep them from becoming a general fetch:

- **The global switch hides them completely.** While it is off,
  `ToolCatalog.visible(includeBilibili = false)` and `ChatViewModel.buildTools`
  do not build them: no picker row, no approval row, no request schema, and no
  name in `unavailable_tools`. A greyed row (or a named gap) still advertises
  the capability.
- **`optIn` means `null` ("all tools") never includes them.** The null selection
  predates the names; an external read must not appear in every existing
  assistant because a release added it. `ToolCatalog.permits` answers false for
  a null selection and only a stored name turns one on.
- **Arguments are an id or a keyword, never a URL.** `bili_search` takes a
  keyword (plus filters), `bili_video`/`bili_comments`/`bili_transcript`/
  `bili_danmaku` a BV id, `bili_comments` an optional cv id, `bili_article` a cv
  id, `bili_up` a mid, `bili_bangumi` an ss/ep id, `bili_live` a room id or mid.
  A prompt injection cannot turn a read into "fetch this address", and the client
  only ever contacts its own fixed endpoints. The one download in the whole path
  is the subtitle file, and it is host-allowlisted (`*.hdslb.com` /
  `*.bilibili.com`) and fetched without cookies.

Two smaller rules follow from the content being third-party text:
`BilibiliHtml` flattens both HTML shapes to plain text (a renderer must never
see it as markup), and a refusal (`-352`/`-412`/`-509`/`-101`) is returned as
the mapped sentence from `BilibiliErrors` rather than as an empty page — "no
comments" and "the request was blocked" must stay distinguishable
(`BilibiliToolsTest`).

**Three invariants came with the second read surface** (uploader, discovery,
shows, live, danmaku), and undoing one silently makes a result overstate what it
knows:

- **`bili_danmaku` is a sample and says so.** Bilibili returns a bounded subset
  per six-minute window, so the result names the video's window count, which
  windows were read (first/middle/last by default, at most three, or those a
  `from`/`to` window touches) and that it is not every danmaku. The protobuf is
  decoded by the hand-written `BilibiliDanmakuParser` (varint reader, no
  dependency), which must stay total: a truncated body means "nothing parsed",
  not a thrown tool call.
- **The ranking's `rid` and the search's `tids` are different namespaces.** The
  same number means different buckets on the two endpoints (`188` is "digital" to
  the ranking and adjacent to it in search; `36` is "knowledge" to search and
  "social science/law" to the ranking). `BilibiliRankingCategory` maps friendly
  names only against verified ranking buckets, and `bili_search` takes the raw
  `tids` number with documented examples instead of sharing a name table. Do not
  "fix" this by reusing one enum for both.
- **The uploader page's dynamic section is optional.** The feed is a union of
  post shapes and can be empty; a failure there must not take the profile and
  videos down with it, so the client reads it with `runCatching` and the parser
  drops posts with no extractable text.

**The login is read-only by construction.** `BilibiliAuth` uses Bilibili's QR
flow only (no webview, no password field) and stores exactly `SESSDATA` and
`DedeUserID`. `bili_jct` is the write/CSRF token and is deliberately **not**
kept: the app has no Bilibili write path, so holding it would be capability with
no purpose. `bili_transcript` is `bilibiliLoginRequired`, so it is absent from
every picker while logged out, and the result names its source — an AI summary
is Bilibili's digest, not a transcript. Comment pages after the first are
another login-only read and say so when anonymous. The login *never* adds
history/favourites/following/message tools; those are account data, not public
content. Everything else — threads, article comments, related videos, uploader
pages, rankings, shows, live rooms, danmaku — was verified anonymous before its
tool was written and must not start requiring the login.

`BilibiliParsersTest`, `BilibiliMoreParsersTest`, `BilibiliToolsTest` and
`BilibiliMoreToolsTest` run offline against captured fixtures (the danmaku
fixtures are protobuf bytes). `BilibiliLiveTest` and `BilibiliLoginLiveTest` are
the only networked tests and are skipped unless `INHUMAN_BILI_LIVE` /
`INHUMAN_BILI_SESSION` are set; they are paced and open with a grace pause,
because anonymous request bursts are exactly what Bilibili's risk control blocks.
A `-509` on a deliberate run means the probe was throttled, not that the request
shape regressed.

### A23. A time hint is wire-only and decided from `createdAt`

A user message can carry a `[YYYY-MM-DD HH:mm]` line in the request
(`buildWireHistory` → `TimeHints.kt`). Two rules keep it from becoming a
transcript mutation or a cache-hostile one:

- **Never write the prefix into `messages.content`.** It would enter search,
  Markdown export, branches, Rewind, the auto-title and the next request's
  context, and the next turn would prefix the already-prefixed text a second
  time. The stored row is the user's words; the request is the only place the
  hint exists, which is also why the request viewer shows it.
- **Decide only from stored timestamps.** The gap is measured between
  consecutive user messages' `createdAt`, so a message that qualified once
  qualifies forever: the prefix stays byte-identical across turns and the
  provider's prefix cache still hits. Only the unstored draft uses the clock, so
  a preview and the following send agree. Recomputing stored rows against "now"
  would make every turn's prefix new — a silent cache loss on every message.

Changing the setting, or the device's time zone (the wall clock is rendered in
the current zone), rewrites the marked part of the prefix once; that is the only
intended cold request. `TimeHintsTest` pins the decision; `TimeHints.kt` carries
the reasoning.

### A24. Continuous-session invariants

Five rules keep the automatic projection from becoming a second transcript:

- **The record is authoritative and is never edited.** Maintenance writes only
  `context_summaries` (the brief) and `maintenance_runs` (the cost ledger).
  Earlier turns are omitted from the request, never deleted; the brief is
  derived and can be rebuilt from the record.
- **The boundary must be on the active branch and end a complete turn.**
  `planProjection` ignores a `throughMessageId` that is not in the transcript and
  puts the new boundary before the first kept user turn, so a tool call and its
  results cannot split. A branch switch or Rewind makes a stale brief inert
  (full history is sent) rather than applying it to the wrong prefix.
- **Maintenance spends only while the chat is visible, and never touches
  `conversations.updatedAt`.** `onChatHidden` cancels the job; a need found while
  hidden is deferred to the next visible moment. A background fold that bumped
  `updatedAt` would move the chat to the top of the list and look like the user
  spoke.
- **An automatic fold waits for the provider's window.** The planner's
  `ProjectionPolicy.assumedWindow` (64k) is a *send-safety* floor for a model
  that reports no window, not a description of the model. Folding automatically
  against it is permanent: the brief replaces the verbatim window and never
  un-folds, so the record stays but the model never sees it again. A fresh
  `ChatViewModel` starts with `contextWindow = null` and fills it in
  `publishModelState`; the chat's RESUMED effect can schedule maintenance before
  that fetch returns. On 2026-12-10 a 1M-window conversation (DeepSeek V4.1
  Flash) was folded on every open this way — the 21:24, 22:11, 23:24 and 07:49
  auto folds each started 100 ms–1.4 s before the model list resolved, leaving
  the request at 60–66k tokens (≈6%) and only the last two or three turns
  verbatim. `modelWindowResolved` gates `scheduleMaintenance`; the pre-send path
  deliberately still uses the fallback, because its job is to make the request
  sendable.
- **A read is not an event.** `recall` results go on the wire for that turn and
  are persisted as a stub (`ToolResult.persistedContent`); keeping the full text
  would make every lookup grow every later request and turn the record into its
  own echo. The tool is read-only, active-branch only, local, free, and absent
  from `ToolCatalog` and every picker.
- **`sessionMode` fails toward classic.** `SessionMode.parse` maps unknown or
  blank values to `classic`, and `ConversationRepository.create` defaults to
  classic, so a caller that forgets the user's choice cannot start automatic
  spending. The Create-sheet preference (`chat.new_conversation_continuous`) is
  read only when a conversation is created; the chat-menu switch writes the
  conversation column and never the preference.

### A25. Imported bundles and zips are untrusted

- **A conversation bundle imports the active branch only, under new ids.** The
  JSON has no message ids or branch pointers by design: it is a linear snapshot
  of what the user sees. `appendMessage` builds a fresh parent chain, so a
  bundle cannot splice into an existing conversation, and the target assistant
  is the local default because an assistant id from the source install would be
  meaningless here. Attachment files are copied into the new workspace with
  `WorkspaceTransfer`; only paths that the bundle's own `attachmentsJson`
  mentions are read, so an archive cannot smuggle unrelated files into the
  workspace.
- **The zip readers are fences, not convenience.** Both
  `ConversationBundleZip.read` and `WorkspaceZip.importInto` normalise entry
  names and reject absolute paths, `..`, drive prefixes, backslashes, control
  characters and unknown top-level entries; the workspace's `resolve()` is the
  last check. The conversation zip caps the JSON, each file and the total; the
  workspace zip caps the entry count and streams each entry through the ordinary
  quota/per-file path. A cap or unsafe entry must fail or be reported, never be
  silently truncated into a "complete" import.
- **Workspace zip import never merges.** It creates a permanent workspace named
  from the document display name. On a quota/IO/corrupt-archive failure the files
  that arrived are kept and the UI reports the failure; only a zero-file failure
  removes the empty workspace again. A merge would let one archive overwrite
  files in a workspace that may be shared with other conversations.
- **Deleting a key is not deleting its provider.** `clearProviderKey` removes
  the `SecureStore` slot only; the profile row, endpoint and model tags stay, and
  an OAuth session is a different credential ended by Sign out. The media dialog
  needs its own clear action because `saveMedia` treats a blank field as "keep
  the existing key"; without it, clearing the field and pressing Save silently
  keeps the credential. Web-tool keys are cleared together because one section
  with one Save would otherwise keep half of a deleted credential.

### A26. Role-play content is content, not capability

- **A card and a scene are prompt text and nothing else.** They live in
  `agents.rpJson` and `conversations.sceneJson`, are rendered by
  `RoleplayPrompt`, and no tool registry, approval rule, SSH check or workspace
  path reads them. Editing or importing one cannot add a tool or widen the
  fence; the rules block tells the model that, but the boundary is that the code
  never consults the text.
- **The greeting is a real assistant row; the start line is wire-only.** A scene
  opens with the character's greeting stored as the only root message, so the
  transcript says who spoke. When the request's first sent turn would be that
  assistant row, `buildWireHistory` prepends `RoleplayPrompt.KICKOFF` as a user
  message; it is never persisted. Faking a user row instead would put words in
  the user's mouth and show up in search, export and Rewind.
- **A scene is created with `ToolsColumn.NONE` (`"[]"`), not `""`.** `""` means
  every tool including future ones, which is the opposite of the scene default;
  `null` would copy the assistant's set. The conversation tool sheet remains the
  only post-creation writer.
- **Scenes get the story-state brief.** `summarizeBrief` chooses
  `RoleplayPrompt.STORY_BRIEF_PROMPT` when the assistant has a card, so a story
  is not summarized under "Decisions & constraints / Files & artifacts". The
  brief is still derived, capped and rebuildable; classic-mode scenes use the
  manual summary.
- **A scene keeps its own title.** `send` skips auto-titling when the
  conversation has a scene value; otherwise the first player line ("I walk into
  the tavern") would rename the scene.
- **No cross-scene memory.** Each scene has its own transcript, workspace and
  brief. A card is reusable, but nothing learned in one scene is injected into
  another; that would be the personal-assistant feature the project has not
  built.

### A27. URL downloads are one shared rule and one capability grant

- **One validator, two callers.** `DownloadUrl` (`core/ai/.../tools/`) owns the
  scheme, length, credential, private-address and filename rules for both the
  user-facing Files download and `download_url`. Do not add a second copy: a
  missing private-address check is invisible in a working download, and the tool
  and the Files path drifting apart is exactly how one of them loses a check.
  The tool passes `requireHttps = true`; the Files path keeps accepting `http`.
- **The DNS check must stay at connect time.** Rejecting a literal private host in
  the string is not enough: a public name can resolve to `127.0.0.1` (DNS
  rebinding) and a redirect can point anywhere. `UrlDownloader`'s custom `Dns`
  refuses private/loopback/link-local/multicast/CGNAT/reserved answers before the
  socket, and every redirect is re-validated by hand. `download_url` reuses that
  client; do not give it a plain `OkHttpClient`.
- **The sink is `WorkspaceTransfer.import`, not a direct write.** That is what
  applies the per-file ceiling, total quota, file count, free-space reserve and
  the " (2)" naming while streaming, with a staging file so a failed download
  never leaves a truncated file that looks complete. The tool's declared
  `Content-Length` check is only a fast refusal: a server can lie, so the sink
  counts as it goes.
- **Consent is a capability grant, not `needsApproval`.** Four separate facts:
  the Settings switch (off by default), the catalogue's `optIn`/`gatedByDownload`
  flags, the per-conversation `conversations.downloadAllowed` persisted by the
  first-call dialogue, and the ordinary `ToolPolicy` after that. Writing a URL
  download as `needsApproval = true` would make the default per-call prompt the
  policy, which is the one thing `docs/09-approvals.md` says approvals are not.
- **The URL is an outbound channel, so it is not logged.** Diagnostics record the
  host and byte count only; the consent dialogue shows the URL because the user
  is the one deciding, but the transcript and logs must not become a second copy
  of query strings that may contain data. The tool result names the saved path and
  size, never the URL's contents.
- **It is not `web_fetch`.** `web_fetch` returns page text through a paid backend
  and is capped in characters; `download_url` streams bytes through the app's own
  client into the workspace. Do not fold them together, and do not route the
  download through the paid search/fetch key: that would make a free operation
  depend on a configured bill.

### A28. The update URL's relative join is a string join, and mirror bases need it

`resolveUpdateUrl` joins a manifest's relative APK URL onto the configured base
with plain string concatenation. `URI.resolve` was the obvious implementation
and is wrong here: Java's resolver treats a repeated slash inside a path as
redundant, so the mirror base `https://gh-proxy.com/https://github.com/...`
turned its inner `https://` into `https:/github.com/...`. One mirror happened to
accept that collapsed form, which is exactly the kind of accidental success that
makes a later mirror look broken. The release script writes a bare file name;
a root-relative path is combined with the base's scheme and authority. Do not
"simplify" this back to `URI.resolve`, and keep the built-in preset test
(`built-in update presets are valid HTTPS endpoints on the latest release`)
asserting that a mirror preset resolves to its own release directory.

### A29. A message sent during a turn is a user row but not a turn root

`messages.injected` (schema v26) marks a user message the user wrote while a turn
was running and that the engine appended before the next round's request
(`EngineTurn.beforeRound`, `ChatEngine.run`). The row is a real user message: it
is what the model read, it is searched, exported and rendered as the user's
words. It is **not** a new turn.

One flag, five readers -- and each one moves a Rewind point or a turn count if it
disagrees:

- `turnSummariesOf` used to close a turn at every `fromUser` row, so an insertion
  would draw one turn as two and put a usage footer mid-turn.
- `userTurnsOf` (the turn jump list) would offer a turn number with no start.
- `ChatViewModel.reload` / `refreshTurnMeta` take the **last user row** as the
  turn root. The insertion has no start checkpoint (the checkpoint is keyed by
  the root's user id), so Rewind would be hidden or pointed at the wrong row.
  `MessageTurnRow.injected` exists so the structural read can exclude it without
  loading prose.
- the compaction and continuous-session boundary must fall between complete
  turns; `ProjectionMessage.injected` keeps a fold boundary off an insertion.
- `isInterruptedTurn` still reports a tail insertion as interrupted -- the turn
  really is unfinished -- but `continueInterruptedTurn` must anchor on the root,
  not on the insertion.

The wire needs no new adapter shape: a user message after the tool messages is
legal in all four formats, and Anthropic/Gemini merge it into the tool-result
user turn. The engine appends the text to its live history *after* the host has
persisted the row inside the hook, so the record and the request cannot
disagree; returning before the write would leave a row the model saw and the
transcript lost. `closeDanglingCalls` stays safe because the hook runs only
after a complete tool group.

Do not "simplify" the marker away by starting a new turn at the insertion: that
moves `lastUser`, orphans the start checkpoint, and turns Continue into a second
kind of retry. The queue itself (`ChatUiState.queued`) is memory-only, exactly
like the composer draft; the draft has never been persisted either.

### A30. A role-play scene freezes its persona, and its helpers live in the workshop

`conversations.rpSnapshotJson` (schema v27) holds the assistant prompt, display
name and card copied when a scene is created. The projection reads the snapshot
instead of the live assistant, so editing a card or an assistant prompt cannot
rewrite a story already underway. Three rules follow, and each is a bug if
undone:

- **Empty means "not pinned yet", not "no persona".** A scene created before the
  column existed pins on its first turn; a malformed value is treated the same
  way and is repaired by that pin. Do not backfill the column in the migration:
  the values at upgrade time are the ones being used, and writing them from
  somewhere else would freeze a persona the conversation never sent.
- **A blank scene is `{}`, not `""`.** `""` is "ordinary conversation"; the
  scene-creation path and `setScene` normalise a blank scene to `{}`. The first
  version stored `""`, so a scene created with all fields empty was treated as a
  non-scene: the auto-title rule renamed it after the first message and the
  persona reload refused it. `{}` decodes as an empty `RoleplayScene` and keeps
  the conversation a scene.
- **The card wall and the tool share one validator.** `RoleplayStoryLoader`
  (`core/engine/.../roleplay/RoleplayStory.kt`) is what the new-scene card wall
  (`SceneGallery.kt`) uses for a workshop story (`rp/<story>/card.json` plus an
  optional `scene.json`); it calls the same
  `RoleplayValidator` and `RoleplayCodec` as `rp_validate`, so a story the
  assistant checked is accepted by the wall and both print the same
  field-level reason. `card.json` is required and `scene.json` is optional; a
  malformed/over-limit file is an invalid story, never silently "no card", and
  the card JSON is copied into the snapshot **verbatim**. A scene started this
  way binds the workshop, while its tools are still the explicit empty list.
- **The scan and the import are bounded and one-way.** `scan` reads only the
  workshop's `rp/` root and stops at depth 3, 200 opened folders and 60 stories,
  returning `StoryScan(entries, truncated)` instead of pretending the list is
  complete; it does not descend into a folder that is itself a story, skips
  dot-folders, and an absent root is an empty scan, not an error. `importStory`
  copies a story out of another permanent workspace's `rp/` through
  `WorkspaceCopy`/`WorkspaceTransfer` — a **copy, never a reference**, only
  `card.json` and the optional `scene.json`, and the source is untouched. That
  copy is how old material moves into the one home; it is a user gesture on the
  wall, not a second read path, and nothing migrates in the background.
- **A card file may carry its own `name`; a story scene uses it.** The
  assistant-sourced path keeps the assistant name, but a card that is not owned
  by an assistant needs to name its character: display name is card `name`,
  then the chosen assistant's name, then the folder name. `RoleplaySpec`
  publishes the optional field and its limit like every other card field.
- **A scene file is a creation template, not a live document.** `scene.json` is
  read once when the conversation is created; **Scene settings** edits the
  conversation's copy and never writes back, because two writable sources for
  one story would immediately disagree. The card export is the migration path
  for legacy assistant cards: it writes `rp/<folder>/card.json` into the
  workshop through `WorkspaceTransfer`, refuses to overwrite an existing file,
  and is a copy — later edits to either side do not propagate. An assistant card
  has no `name` field, so the export writes the assistant's name into the file;
  otherwise a scene started from that file would fall back to whichever
  assistant happened to be chosen and its title could change for an unrelated
  reason.
- **Once a snapshot exists, never fall back to the live row.** A cleared
  assistant card must not silently resurrect through the fallback; the scene's
  persona is the snapshot until the user hits **Reload card and assistant
  prompt**. The reload is the `AGENTS.md` pattern: one deliberate cold request,
  because it rebuilds the system prefix.
- **The copy keeps the card as JSON text**, not decoded fields, so an unknown
  field written by a newer release survives and the normal codec decides what it
  means.

`rp_format` and `rp_validate` (`core/engine/.../roleplay/RoleplayTools.kt`) are
authoring helpers, not selectable capabilities:

- They are appended **after** the allow-list, like `recall`, but only in a
  conversation whose workspace is the built-in workshop
  (`WorkspaceKinds.WORKSHOP`, A31) and which is **not** itself a role-play
  scene. An ordinary workspace gets no role-play tooling, even with file tools;
  a scene keeps its explicit empty tool set. `WorkshopToolsPlanTest` pins the
  truth table.
- `rp_validate` additionally requires `read_file` or `list_files`: it must not
  become a read path the user did not grant. `rp_format` is constant text and
  `rp_create_scene` only previews data, so neither needs a capability -- **except
  its `storyPath` source**, which reads `card.json`/`scene.json` out of a story
  folder and returns the card text. That source is offered only where
  `read_file` or `list_files` is already selected, and it is absent (not refused)
  otherwise, the same rule as the validator: a parameter that always errors is a
  greyed row in text form. `rp_rehearse` does not take a folder at all. Measured
  motivation: on 2026-12-02 a 3.4 KB card written into a tool call arrived
  truncated or mis-escaped three times in a row, while `{"storyPath":"rp/x"}` is
  33 bytes; the folder is also the material `rp_validate` and the scene picker
  already read, so the proposal and the validator cannot disagree.
- The validator resolves through `SessionWorkspace` and reports field names,
  lengths, JSON types and unknown-field warnings. It must not quote the file's
  prose; that would be a second read tool with different permission rules. Its
  persisted transcript line is a count, not the findings.
- The format text is generated from the serializers and `RoleplayLimits`
  (`RoleplaySpec.kt`), and `RoleplaySpecTest` fails if a field or a limit drifts.
  Do not hand-write a second description: the model writes files against this
  text and the same codec validates them.
- They are absent from the tool catalogue and from every picker. Listing them
  would turn an infrastructural helper into a capability row the user is asked
  to grant, which is the "greyed row" `docs/08-port-philosophy.md` §1.2.1
  refuses in spirit: there is nothing there to grant or refuse.
- **The reload button has a condition.** `ChatViewModel.reloadRoleplayPersona`
  copies the live assistant's card into the snapshot. A scene created from a
  workshop story or from an inline card has no live card; the dialog hides the
  button (`roleplayReloadable`) instead of letting it empty the frozen persona,
  and the method refuses as well. This also covers story scenes that existed
  before the guard.

### A31. The built-in workshop is a workspace kind, not a permission level

`workspaces.kind` (schema v29; `WorkspaceKinds.NONE = ""` and
`WorkspaceKinds.WORKSHOP = "workshop"`, `Entities.kt:310-368`) is a **data
attribute**, like `isPermanent`, and at most one row carries the workshop kind.
`MIGRATION_28_29` (`InhumanDatabase.kt:1377-1401`) rewrote the old v28 values
without changing a column: a `"roleplay"` row became `"workshop"`; a `"studio"`
row became an ordinary permanent workspace (`""`) when a role-play row existed,
and became the workshop otherwise. Nothing was moved or deleted — an old
configuration-workshop conversation keeps its transcript and files but loses the
host helpers and the context block. No runtime code may see the legacy strings.

Rules that make the kind safe (each is a bug if undone):

- **The kind gates only capability-free helpers.** In a non-scene conversation in
  the workshop the host appends sixteen helpers after the allow-list, decided by
  `planWorkshopHelpers` (`app/.../ui/chat/WorkshopToolsPlan.kt`): role-play's
  `rp_format`, `rp_validate` (only where the conversation already has
  `read_file`/`list_files`), `rp_create_scene` (A30), `rp_rehearse` (A44) and
  `rp_preview` (the page preview, absent without a renderer or a vision model);
  the configuration
  side's `app_list_assistants`, `app_read_assistant`, `app_propose_assistant`,
  `app_list_instructions`, `app_read_instruction` and `app_propose_instruction`;
  the saved-prompt set's `app_list_prompts`, `app_read_prompt` and
  `app_propose_prompt`; the two rehearsals' `trial_run`; and
  `read_conversation` (A45), which is attached only while the workshop row
  names a shared conversation -- an empty share list means absent, not empty.
  None is in `ToolCatalog`, so none appears in the assistant editor, the
  conversation tool sheet, approval rules or the gap report; all are
  `mutates = false`. Capability-bearing tools still come from the assistant and
  the conversation's own `toolsJson`; the kind adds none.
- **No tool writes configuration.** `app_list_assistants`/`app_read_assistant`
  return content fields only (name, prompt, card, model id — never tools,
  approvals or provider config). `app_propose_assistant` returns an
  `AssistantProposal`; the card's action calls `AgentsViewModel.openProposal`,
  which either opens the existing row and overwrites only the fields the proposal
  changed, or starts the New-assistant defaults. The proposal cannot name a tool,
  provider, model, reasoning level, suggestion setting or approval rule: those
  are the editor's fields and the user's alone. `app_list_instructions`/
  `app_read_instruction` read exactly one known file name (`AGENTS.md`) through
  that workspace's `SessionWorkspace`; `app_propose_instruction` returns text for
  `FilesViewModel.openProposedEditor`, whose Save still goes through
  `WorkspaceTransfer` (quota, per-file limit, atomic replace). There is no
  "apply" button and no repository write in a tool; do not add one, because
  writing configuration is a category change.
- **A workspace is named, never identified.** An instruction proposal carries the
  display name; the id is resolved at the tap
  (`resolveInstructionWorkspace`), and a missing or ambiguous name is an error on
  the card rather than a guess. The raw workspace id is the directory name and
  must not enter a request. A workspace renamed or deleted between the proposal
  and the tap is answered at the tap.
- **Only permanent workspaces can own instructions.** A temporary workspace
  belongs to one conversation; its `AGENTS.md` cannot outlive it, so it is
  neither listed nor written.
- **Saving `AGENTS.md` keeps the pin rule, and it reaches scenes too.** The file
  enters a conversation only through the pin: a save affects new conversations —
  and new scenes created in that workspace — while an existing one needs
  **Reload AGENTS.md** (one deliberate cold request). Do not add a watcher that
  re-pins, and do not have the save path touch any conversation row.
- **The saved-prompt library is readable and draftable, but tap-gated.** The
  three prompt helpers read `saved_prompts` (`app_list_prompts` returns titles,
  lengths and previews; `app_read_prompt` returns one text cut at 64,000
  characters and says whether it was truncated) and `app_propose_prompt` returns
  a `PromptProposal`; none of them writes. The proposal card's **Save to prompt
  library** calls `ChatViewModel.saveProposedPrompt`, which writes through
  `SavedPromptRepository.save` — the same title-unique upsert the assistant
  editor uses — only after the user's tap. An untapped proposal leaves no row;
  a same-title proposal updates the entry. The model may draft an entry, not
  curate the library: it still cannot delete a prompt, select one for an
  assistant, or make one an assistant's system prompt. This reverses the earlier
  "model-invisible" rule and amends `docs/proposals/config-workshop.md` §9; the
  record is `docs/proposals/prompt-library.md`.
- **The model cannot enter, create or retag the workshop.** There is no tool that
  creates a workspace or changes its kind. Entering is a user gesture (the one
  persistent home row or the Create-sheet choice), so there is no "convince the
  model to give you more" path — the thing
  `docs/08-port-philosophy.md` §1.1 warns about.
  `ConversationRepository.ensureWorkshop` (`:377-390`) is the only writer of the
  row, serialised by `builtInMutex` so two entry taps cannot create two
  workshops.
- **A scene says so in its tool list, and the proposal creates nothing.** A
  conversation that is itself a role-play scene gets **none** of the fifteen
  helpers and no workshop paragraph: the role-play prompt already describes the
  story, and "build me a scene" or "manage the assistants" inside it would be a
  second role. The scene-proposal tool returns data only; the conversation is
  created by the user's tap through `RoleplaySceneCreator` (the same writer the
  new-scene card wall uses), with `tools = emptyList()` (stored `"[]"`), the
  persona frozen and the greeting in the same transaction. A proposed-but-
  untapped card leaves no database row and no workspace behind. Never let the
  tool call `repository.create` itself: that would be the first tool writing app
  state, and it would need a new invariant decision.
- **Every new scene binds the workshop workspace.** The
  permanent workspace is where the materials and the transcripts live, so
  deleting the scene does not delete the cards; a story imported from another
  workspace is copied into that same `rp/`, so the binding does not depend on
  the character's source. Existing scenes keep whatever workspace they were
  created in.
- **The workshop is app-owned: no rename, no single delete, no bulk delete.**
  `renameWorkspace` returns early for any non-`NONE` kind, `deleteWorkspace`
  refuses the workshop even when empty, and `deleteWorkspaces` filters every
  built-in kind out (`ConversationRepository.kt:414-448`, `:779-823`). The
  Workspaces list shows the workshop with a built-in badge and never offers it a
  selection checkbox; the detail page hides Rename/Delete, shows an explainer
  block instead (`WorkspacesScreen.kt`, `WorkspaceDetailScreen.kt`), and the home
  screen has one persistent entry that opens the same hub. Without those guards
  one bulk delete would take the scenes and materials the feature lives in, and
  a rename would make the home entry, the list and the hub disagree about the
  name. The display name is the stored row name, created from the localized
  string; it is not editable.
- **The helper set is not a mode.** There is no global switch, no approval row
  and no picker entry; a workspace either has the kind or it does not. Ordinary
  workspaces lose all sixteen helpers by design — that is the management shape,
  not a removal of a capability (the helpers never were one).
- **The workshop says where it is.** A non-scene conversation in the workshop
  gets one host-written `Workshop context:` paragraph
  (`WorkshopPrompt.kt:36-71`), derived from `workspaces.kind` and the
  conversation's scene state. It covers both jobs — role-play authoring and
  app-configuration drafts — names the saved-prompt library as readable and
  draftable, and says that a proposal creates nothing until the user taps Create,
  saves in the editor, or taps **Save to prompt library**. It is appended after
  the role-play sections and the continuous-session instruction, and before the
  compaction summary and the pinned `AGENTS.md` block; a scene gets none. The
  text is identical on every turn, so it is not pinned and does not move the
  cache prefix. It is content-only: it cannot add a tool, change an approval or
  grant SSH/download. `WorkshopToolsPlanTest`, `WorkshopPromptTest` and
  `WireSheetSystemSplitTest` pin the plan, the text and the wire split;
  `WorkshopWorkspaceTest` covers the single row and the rename/delete/bulk-delete
  guards; `WorkshopKindMigrationTest` covers the v29 cases.

---

### A32. Local web tools are two gates over one guard, and `render` is a browser

- `web_search_local` is the Bilibili shape: query only, no URL, global switch +
  assistant `optIn`, no conversation grant. `web_fetch_local` is the
  `download_url` shape: a model-named URL, free and unlimited, so it keeps the
  global switch, the `optIn` row **and** the per-conversation acknowledgement in
  `conversations.localFetchAllowed` (schema v30, `MIGRATION_29_30`). Turning the
  global switch off clears every conversation's grant. Both are absent from
  every picker, request and `unavailable_tools` while off — never a greyed row —
  and demo mode does not register them.
- They use the one `GuardedHttp` guard extracted from `UrlDownloader`
  (`DownloadUrl.validate` for the URL rules, a connect-time DNS check and a
  manual redirect loop re-validating every hop). Do not add a second SSRF path,
  do not swap in a client with `followRedirects(true)`, and do not let the paid
  `web_fetch` reach a renderer it does not have: `render` is in the schema only
  when the provider is a `RenderingFetchProvider`.
- `render = true` executes the page's own JavaScript in a **fresh** WebView and
  returns only `innerText`. There is no `addJavascriptInterface`, no injected
  cookie/credential, no file access, no persistent storage, and the WebView is
  destroyed per call. Do not add a bridge or reuse the WebView: page script is
  the reason the path exists, and any app bridge would turn a fetched page into
  a caller. Public addresses are checked before the engine loads anything and
  main-frame navigation is re-validated; the page can still make its own
  requests (that is rendering, not a bug) and the Settings copy says so.
- Diagnostics record host, status, bytes and time only. The query/URL and the
  page text never go to the log.
- **Both tools share one per-turn budget** (`LocalWebBudget`, 0.35.0): ten
  requests in total, at least one second apart, of which at most three may be
  rendered. A call past the cap is refused before any request is made and says
  so in a result the model can act on; a refused call spends no request, and
  spacing is a wait inside the tool, not a failure. The budget is created once
  per `buildTools`, so it resets with each user message; do not move it to a
  process-wide cooldown, which would fail an ordinary question for a reason the
  user cannot see. The values are constants, not Settings.
- **The engine choice is a preference, and the fallback is disclosed.** If the
  selected local engine throws (DuckDuckGo's `anomaly` bot check is the common
  one on a flagged VPN exit), `WebSearchTool` makes one retry against the other
  built-in engine in the same call, takes a second permit from the same budget,
  and names both engines in the result. A cancelled turn is never retried; the
  retry must not become a free request past `LocalWebBudget`. Do not move this
  into the provider (the tool is what knows the second engine and what the user
  must be told) and do not give the paid `web_search` a fallback -- a retry
  there is a second bill.
- Tests: `GuardedHttpTest`, `HtmlTextTest`, the two search-parser tests,
  `LocalFetchApiTest`, `LocalWebToolsTest`, `LocalWebBudgetTest`,
  `LocalFetchConsentMigrationTest`;
  the real WebView path is device-only and needs a phone check.

### A37. A rehearsal spends a budget; it never grants capability

`trial_run` is the workshop's authoring helper (`docs/08` §1.8, `docs/13`
#13). It runs one system-prompt draft against one user message through the
turn's own provider -- the model the assistant inherits -- and returns the
rendered system, the reply and the usage.

- The request carries `tools = emptyList()`: no workspace, no file, no network
  beyond the completion the conversation already makes. The conversation's own
  `thinking`/effort travel with it (A50); a trial is a content check, not a
  second reasoning switch.
- **The draft is never persisted.** The only write is the conversation's budget
  row (`conversations.trialBudgetRemaining` plus `trialBudgetUnlimited`, schema
  v31 and v39). One authorization buys **the grant the user picks in the consent
  dialogue**: 24 requests (`TRIAL_DEFAULT_GRANT_REQUESTS`, the pre-choice
  default), 100 (`TRIAL_GRANT_CHOICES`), or **no limit**. "No limit" is its own
  column, not a sentinel count, and it survives every spend unchanged; a counted
  grant spends one before the request is made (the count is stored, so the
  result says "N request(s) left", not "N of 24"). Zero with no unlimited flag
  makes the next call ask again. The chat menu can revoke either kind. The scene
  rehearsal (`rp_rehearse`) spends the same grant, about two requests per round
  -- A44. Do not move the sizes into Settings: the number the dialogue names has
  to be the number the accounting stores.
- **A malformed call spends nothing; a request that was made spends one even
  if it failed.** Otherwise a retry loop would be free and the cap would lie.
- **Demo mode resolves the model for the tool and the dialogue alike.** It has
  no provider model row, so `buildTools` and the consent dialogue both fall back
  to the demo provider's model id; resolving it in only one place would either
  make the trial absent where the demo script needs it, or name an empty model
  in the dialogue. Fixed 2026-12-12, found by running the consent flow on the
  emulator.
- **The model comes from the user.** The assistant editor's rehearsal list is
  empty by default (inherit the assistant's own model); one entry pins the
  trial, several are a candidate list, and the tool's `model` argument is valid
  only inside that list. A model outside it is refused before any request is
  made. Do not let the tool or a proposal add a model to the list.
- **It is not a second turn loop or a catalogued capability.** It
  is appended after the allow-list only in the workshop, it cannot save, select
  or apply anything, and its result may only claim "these cases did not fail",
  never "the configuration is good". The scene rehearsal is the one
  subagent-shaped helper; its own shape and caps are A44.
## B. Defects that were found here — and where each one now stands

Every entry below was a real defect when it was written. Most are fixed; each one
says what the fix was and how far it was verified, which is **not** the same for
all of them. A "FIXED" with no test named means build and the full suite only;
where a defect sits inside a stream, or needs a fake that does not exist, saying
so is better than a test that asserts nothing.

**Status: B1-B10 fixed, B11 mostly fixed, B12 fixed.** The dates matter less than
the method, so each fixed entry names what convinced it — a test, a device
observation, or neither.

### B1. The regenerate control was disabled for the rest of the session after any mutating turn — **FIXED**

Three expressions of one fact: a stored field on `ChatUiState`, a private method
on `ChatViewModel` with the same arithmetic, and the assignment in `reload()`.
The field was raised in the old tool loop and never cleared, so after one mutating
turn every later reply claimed it could not be regenerated -- and reopening the
conversation did not help, because the chat view model is keyed and
activity-scoped, so the same instance came back without `reload()` running.

The fix is not to clear the flag in `send()`, which would break again the next
time a path starts a turn. It is to delete the field: `currentTurnMutated` is now
a **derived property** on `ChatUiState` (`ChatUiState.kt:117-122`) computed from
the transcript after the last user message, so there is no second copy to go
stale. `reload()` deliberately does not assign it, and the comment there says
why: rebuilding the transcript *is* recomputing it. `ChatUiStateTest` carries
five tests, including "the turn after a mutating turn can be regenerated" -- the
exact sequence that was broken.

**Verified on the emulator, because this one had a trap in the verifying.**
The demo script writes a file every turn, so *every* demo turn is legitimately
mutation-gated and shows "This reply changed files, so it cannot be regenerated."
That sentence appearing is therefore **not** evidence of the bug. The decisive
case is a turn that changes nothing, which the demo's `plain` path provides:

```
after a mutating turn   'cannot be regenerated' present
send "plain"            a turn with no tool calls
after it                'cannot be regenerated' absent, "Answer again" offered
```

A version of this entry previously described the two-named-flags bug as still
current, directly beneath the paragraph announcing the fix. Both halves were in
the same file for a week; the lesson is that fixing an entry means replacing it,
not appending to it.

**Superseded on 2026-10-18.** The derived `currentTurnMutated` property and its
UI sentence were removed entirely, together with the five `ChatUiStateTest`
cases that existed only for it. Regeneration now sends the request with
`includeTools = false`, so a pure-text reply can be retried after SSH or a file
write without any chance of replaying the tool. The old property was protecting
against a replay that is now structurally impossible.

### B2. The last ~40 ms of every reply was missing from the live transcript — **FIXED**

`publishIfDue` throttles to one update per 40 ms and was a **local function
declared inside the `try`**. The comment at the throttle claimed "the `finally`
block publishes regardless, so the last partial window is never lost", but a
local function is not in scope in the `finally`, so the finally only called
`updateMessage(… isStreaming, finishReason, usage)`. Up to 40 ms of tokens were
therefore absent from `plainText`, from `parts` and from the delta channel after
the turn ended, while the database row (written from the same `StringBuilder`s)
was complete. The bubble stayed a few words short until something reloaded the
transcript, which reads as a rendering delay rather than as lost state.

The fix hoists the publish into `publishParts(...)` and calls it from the
`finally` before the channel closes (`ChatViewModel.kt:1690-1707`), so the
throttle is no longer lossy. No test isolates the last 40 ms: the loss lives
inside a stream, which adb cannot sample at any rate, so this rests on the code
path rather than on a test that asserts nothing.

### B3. `MarkdownText` never switched to the plain renderer when the stream ended — **FIXED**

`MarkdownText.kt:48-52` documents a switch. Nothing performed it: `deltas` was
captured into the message when it was built, so removing the map entry at the end
of the turn left the field holding a closed channel — the reply kept rendering
through the incremental parser until something reloaded the transcript, and the
anti-flicker `retainState` path applied only to transcripts loaded from the
database.

Two fixes, because there were two causes. The closing update now sets
`deltas = null` with `isStreaming = false` (`ChatViewModel.kt:1009-1021`), which
is the switch the renderer's documentation describes. Separately, **a rotation
mid-stream lost the text received before it**: the delta channel is a queue with
no replay, and a rebuilt composition started empty while `text` was ignored. So
`MarkdownText` now appends `text` through a `DeltaCursor` before following the
channel (`:113-132`); the cursor only emits what the renderer does not already
have.

Adding the rewind case to `DeltaCursorTest` immediately caught a regression in
that fix — on a shrinking buffer it reset `sent` to zero and re-emitted the
prefix, which is one of the two failure modes that file's own documentation
names. Verified by build and the full suite. **Not verified on a device:** this
is inside a stream, which `AGENTS.md` records as unobservable through adb at any
sampling rate.

### B4. Declining the first of several tool calls persisted an unanswered call — **FIXED**

The engine now answers every unrun call itself: `EngineEvent.ToolCallSkipped` is
emitted for the calls after a decline, and for the calls a budget will not
allow, so the host appends a `[skipped]` result for each. The chip goes to
`Failed` rather than `Declined` -- the user refused one call, and reporting the
others as refused too would be untrue.

The older loop did the same from a `finally` under `NonCancellable`, because by
then the coroutine was already cancelled and each answer was an insert; the
engine emits the results as ordinary events before it ends the turn, so that
workaround is gone with it.

The old shape was this: `executeCalls` returned immediately on the first decline
while all calls of the round were already in `toolCallsJson`, so calls after the
declined one got no result; `Stop` during `tool.execute` left the same gap. That
transcript is a request the API rejects, so the next user message after either
was likely a 400.

### B5. The 640dp measure cap was inert at seven call sites — **FIXED**

`fillMaxWidth()`/`fillMaxSize()` before `widthIn(max = 640.dp)` sets
`minWidth = maxWidth = incoming max`, so the following `widthIn` clamps back and
the cap does nothing. The sites were: `WideDialog.kt:86-87`,
`AgentsScreen.kt:123-124`, `FilesScreen.kt:206-207`,
`ConversationsScreen.kt:315-316` and `:450-454`, `SettingsScreen.kt:95-98` and
`:189-190`; two of them (`WideDialog` and `ConversationsScreen`) carried comments
claiming the cap is what makes the tablet layout readable, which is section C's
problem in its purest form — the comment described behaviour the code did not
have.

All seven now constrain first and fill second, plus a check that no new site
reintroduces the order. The chat screen's two sites (`ChatScreen.kt:349-351` and
`:387-389`) were already correct and carry the original measurement in their
comment (2208px vs 1232px).

**Verified on the tablet AVD** (`emulator-5554`, 2560x1600 @ 320dpi = 1280dp),
measuring the conversations empty state through `uiautomator`:

```
text column    1152px = 576dp, centred at 1280px (the screen centre)
```

576dp is `ReadableMeasure` (640dp) less the 32dp gutter on each side, which is
the expected result and exactly what the cap was supposed to produce. Before the
fix this text ran the full 2560px.

### B6. The provider could rename or delete a workspace folder — **FIXED**

Folders carried `directoryFlags()`, so the Files app offered both. A workspace
directory's name *is* its `workspaceId`, so renaming it orphans the row -- the
next tool call recreates an empty workspace under the old id, and the renamed
directory matches no row, so the sweep eventually deletes the files -- and
deleting it leaves the inverse orphan the sweep cannot see.

Workspace roots now carry `workspaceFlags()`: create only, since creating files
inside the directory is the case the provider exists for. `deleteDocument` and
`renameDocument` also refuse a workspace root outright, because a flag is a
request and the provider should not rely on a caller honouring it. Deleting a
workspace is something the app does, through the repository, which removes
files and row together and refuses while conversations remain.

**The first version of that refusal checked the wrong id, so it never fired.**
A conversation row carries two UUIDs: `id`, the transcript's key, and
`workspaceId`, the workspace's directory name and the document id this provider
publishes. The refusal called `conversations().byId(id)`, which compares against
the first; a folder URI carries the second, so every check returned null and
execution fell through to `resolveFile(...)`. `includeDocument`'s "a bare id is a
conversation" branch had the same mismatch, so a re-queried folder fell through
to `includeFile` and reported its display name as a raw UUID rather than the
title.

The provider now resolves a bare document id through `WorkspaceDao.byId`, and
the root lists workspaces rather than conversations. That is the only correct
lookup once a permanent workspace can be named by several conversations; the old
unique `workspaceId` index is gone in schema v11. `ConversationLookupTest` still
pins the id distinction; `WorkspaceDocumentsProviderTest` covers a re-queried
folder keeping its name and both `deleteDocument` and `renameDocument` throwing
`FileNotFoundException` for the id the provider publishes.

The flags are what stop the system Files app offering rename or delete at all;
the guard is the second line for a caller that does not honour them. The
provider is additionally protected by `android.permission.MANAGE_DOCUMENTS`,
which limits callers to the system, so this was defence-in-depth rather than an
open door.

### B7. `import` was a quota side door — **FIXED**

It enforced only `maxWriteBytes` -- no `maxTotalBytes`, no `maxFileCount`, no
free-space check -- and its failure path deleted the target, which for a
destination resolving to an existing empty directory deleted that directory.

Import now streams into a staging file in the same directory and renames it into
place, so the destination is only replaced by a complete import and the cleanup
cannot reach anything the user already had. The quota arithmetic moved to
`SessionWorkspace.quotaRefusal`, shared with `WorkspaceTool`, because the rule
existed in one place and not the other.

`WorkspaceTransferTest` carries seven tests, two of them stated as behaviour
rather than as implementation ("the original file still exists and still has its
contents", "the directory is still there"). It also caught two bugs in the fix
itself: `usage()` counts the staging file, so a 2 KB import into a 3 KB
workspace was told 4 KB was over the limit, and the file count was wrong the
same way. The caller now declares what it staged and what it replaces.

### B8. `1.json` was not a v1, and the fix was smaller than I claimed — **FIXED**

`core/db/schemas/…/1.json` and `2.json` differed only in the `version` field,
and `1.json` already declared `toolCallsJson`, `toolCallId` and `toolName` — the
three columns `MIGRATION_1_2` adds. The exported v1 was v1's schema re-taken after
the entities gained those fields.

**It was functional, not cosmetic.** `MigrationTestHelper.createDatabase` builds
the starting database *from that file*, so a test beginning at v1 failed with
`duplicate column name: toolCallsJson` — the migration could not run against the
schema the export claimed. A test that cannot start is worse than no test,
because it looks like coverage.

**Two things I got wrong along the way, both worth keeping.**

First, I claimed `5.json` also drifted because it "already contained
`thinking`/`agentId`". It should: `MIGRATION_3_4` adds both, so v5 has them. That
was a correct file read as a defect, and only an audit against what each migration
adds — run for all eight versions at once — showed all of them clean on that
axis.

Second, I said fixing this needed "a derived entity class per historical version,
because the `identityHash` cannot be hand-written". The experiment says otherwise:
`MigrationTestHelper` does **not** verify the stored hash when building a starting
database. It reads the file's `version` and its DDL. Removing the three columns
from `1.json`'s `createSql` and `fields` was enough — the v1 path now builds, and
`the exported v1 schema can build a database` is the test that keeps it that way.

So the entry cost two lines of JSON and a wrong estimate of a day's work. The
`identityHash` is genuinely stale in that file (`26d8a4e9…`, identical to
`2.json`'s, which cannot be right for two different schemas); it simply is not
consulted on this path, and recomputing it would need Room to export the file
itself.

**Verified:** eleven device tests in `:core:data/src/androidTest/…/MigrationTest.kt`,
including the new schema check, plus an audit of all eight exports against the
columns each migration adds. The other eight still build their own DDL rather than
trusting the exports, which is the safer default even now that `1.json` is
correct.

**The one remaining caveat:** a schema file that is right about its columns and
wrong about its hash is right by accident. Anything that later starts verifying
hashes will reject `1.json` and `2.json`, and the fix then is to let Room re-export
them from genuine per-version entities. Recorded rather than pre-empted.

### B9. Two sources of truth for "can this model see" — **FIXED**

Two defects under one heading, both the same shape.

**`SecureStore.hasUsable` was not name-accurate.** It was `get(key) != null`, so
a stored-but-empty value read as configured while `send()` rejected it -- the
composer enabled, the turn refused, nothing on screen explaining the
disagreement. It is now `!get(key).isNullOrBlank()`. The settings screen cannot
produce that state (`SettingsViewModel.save()` removes the key when the field is
blank), so nothing in the app reached it; it is fixed because `get` is public and
the invariant is the one the callers already assume.

**The vision check consulted a different source than the button did.** In demo
mode the composer's attach button was **enabled** -- the demo model advertises
image input and `publishModelState` falls back to the demo model list -- while
`attachImage` called `agents.models()` itself and could not find that model, so
every attempt was refused with "The model in use cannot read images."

`publishModelState` already computed the answer and put it in state as
`modelSupportsVision`; `attachImage` simply did not read it. It does now, so the
button's enablement and the refusal come from one expression. Note which way the
fix went: the demo model genuinely accepts images
(`DemoProvider.listModels` declares `inputModalities = listOf("text", "image")`),
so the button was right and the refusal was wrong -- the published answer was the
authoritative one, which is why the fix is to read it rather than to make the
button lie.

### B10. `FilesViewModel` blocked the main thread and walked twice — **FIXED**

`workspace()` wrapped a database read in `runBlocking`, and every caller --
refresh, open, delete, import -- reached it from `viewModelScope`, whose
dispatcher is `Dispatchers.Main.immediate`, so each parked the thread that draws
the UI. It is now `suspend` and reads on `Dispatchers.IO`.

`refresh()` also called `usedBytes()` and `fileCount()` separately, and both call
`usage()`, so every refresh traversed the whole workspace twice -- the cost A6
exists to remove, reintroduced here. It now asks for `usage()` once and takes
both numbers off the result.

### B11. Smaller ones — **MOSTLY FIXED** (this entry corrected twice)

Fixed in this pass, each verified by reading the code rather than by the commit
message:

- `ConversationDao.observeAll` and both `AgentDao` orderings gained `id ASC` as a
  tie-break (`InhumanDatabase.kt:25`, `:167`, `:170`). Two rows saved in the same
  millisecond compare equal on `updatedAt`, and SQLite may return them in either
  order, so an emission could reorder equal keys and make the list appear to
  shuffle with nothing having changed.
- The model picker's error path is reachable: `reloadModels()` now returns a
  `Result` (`ChatViewModel.kt:326`) and the dialog reads
  `result.exceptionOrNull()?.message` into a visible error line
  (`ModelPickerDialog.kt:82`, `:104-110`). Selecting a model also dismisses, in
  both the default option and a listed one (`:118-121`, `:150-153`).
- The two-sources-of-truth bug behind "cannot read images" in demo mode is gone:
  `attachImage` reads `_state.value.modelSupportsVision`, the same published
  answer the attach button was enabled from (`ChatViewModel.kt:376`, `:388`).
- The failed turn that left no trace is fixed: a turn that fails before
  producing text, reasoning or tool calls now gets a row with the reason and
  empty content (`ChatViewModel.kt:1067-1078`). **No test covers it** — nothing in
  any test source mentions the case — so this one rests on the code comment and
  the rendered path, not on a green suite. Recorded that way on purpose.

Still open, each re-verified in the code as of this pass:

- **`pendingApproval` is a single field** (`ChatUiState.kt`), written at one
  place (`ChatViewModel.gateEngineCall`) against a single `approvalContinuation`,
  so several approval-needing calls produce **sequential** dialogs rather than a
  collected batch. The old note that `continueAfterApproval` accepted a `pending`
  parameter it never read no longer applies: it now takes only the answer, and
  the audit row is the record of which call was asked about.
- **Dead code, verified repo-wide** (`grep` over every `.kt`, excluding `build/`
  and `_research/`): five fields of `TurnOutcome` are constructed and never read
  — `text`, `reasoning`, `usage`, `finish`, `failure` (`ChatViewModel.kt:764-772`;
  the only construction site passes `usage = null`). Also unreferenced:
  `DeepSeekProvider.json`, `DeepSeekRequest.EmptyArray` (a declaration and nothing
  else, `:167`), `ReasoningType.Raw`, `ConversationRepository.observeConversation`
  (definition only — `:82`), `MessageDao.update`, `MessageDao.delete`,
  `ConversationDao.observe`, `SecureStore.has`, `Database.DEFAULT_SYSTEM_PROMPT`
  (a duplicate of the companion's, which is the one bound at
  `InhumanDatabase.kt:468`; the copy in `Database.kt` is unreferenced),
  `FilePreview.truncated`. Two are **test-only reads** rather than dead:
  `RemoteModel.maxOutputTokens` (read by `DeepSeekModelsTest`) and
  `SseFrame.id`/`retryMillis` (read by `SseParserTest`). `StreamChunk.Raw` is
  never emitted — its only reference is the `when` branch that ignores it.

Five things that *were* on this list and are now clean, recorded because a
stale entry is how this list loses its authority (each was re-read, not assumed):

- the `UsageLine` locale stragglers are gone: its `"%.1f tok/s"` and `"%.1fs"`
  figures are built by a `tenths` helper with the same integer arithmetic as
  `TokenFormat.compact`, so a comma-decimal locale can no longer bend a
  technical readout. The dead `ChatScreen.kt:1039` reference went with them;
- the duplicated doc comments on `replyDeltas`, `regenerate` and `selectBranch`
  are gone — each KDoc is now single and describes its own function;
- the `attachImage` / composer disagreement about vision is gone with the
  single-source fix;
- `DeltaCursor`'s `seen`/`sent` pair: `sent` is the only state the slice needs
  (the shrink case re-sends the new buffer whole), so `seen` was a write-only
  copy of the reply, and every publish paid an O(n) copy for it. **Removed.** An
  earlier entry here claimed the field was load-bearing; re-reading the code
  settled it the other way.- the transcript's per-publish scan is **incremental** now. The old note was
  right that a cheap key (size, last id, a flag count) cannot see an older row
  rewritten in place; the fix avoids keys altogether — `TranscriptIndexer`
  compares rows by reference and only recognises the three shapes a publish can
  take (same list, one appended row, the open turn's tail), falling back to a
  full pass for everything else, so a future mutation path can be slower but
  cannot be mis-derived. See B50.

### B12. Files showed a stale list after the assistant wrote a file — **FIXED**

The report: the transcript said a file was saved, and Files was empty. Both were
true at their moment. `FilesViewModel` refreshed only in `init`, and the view
model is activity-scoped and keyed by conversation (`files-$id`), so leaving the
screen and returning reused the same instance with the list from before the
write. The workspace on disk held `notes/g-dropping-用法笔记.md`; the screen was
still showing the state from its first composition.

The fix has two halves. `FilesScreen` refreshes on every resume
(`LifecycleResumeEffect`), and `FilesViewModel` no longer refreshes in `init`;
otherwise the first open would walk the workspace twice. `refresh()` also logs
the path, entry count, file count and bytes, so "the screen is stale" can be
told from "the file is not there" in the log.

**Verified on the pad**: reopening Files on that conversation shows `notes` and
`1/5000 files · 5 KB`; inside, `g-dropping-用法笔记.md`, 5 KB. The log line is
`D/files refresh path=/ entries=1 files=1 bytes=5440`. No unit test covers this;
the invariant is a screen-resume lifecycle, which a JVM test cannot drive.

### B13. SSH was green on the JVM and failed on Android at key exchange — **FIXED**

The 8-test `SshClientTest` passed against embedded MINA SSHD, including Ed25519
and TOFU, and the APK built. The first real device connection — an otherwise
valid password-auth server on the other side of `adb reverse` — failed with:

```
no such algorithm: X25519 for provider BC
```

Android ships a **stripped** BouncyCastle under the provider name `BC`; sshj
checks `SecurityUtils.isBouncyCastleRegistered()`, sees that name and assumes the
full provider. On the JVM the full provider is on the test classpath, so no test
could see the difference. The fix is in `SshClient.ensureBouncyCastle()`: replace
the stripped `BC` with the full `org.bouncycastle.jce.provider.BouncyCastleProvider`
before the first connection. Verified on the pad: `installed full BouncyCastle
provider`, handshake, TOFU fingerprint written, command returned exit 0.

The lesson is not "test on a device" in general; it is that a JVM SSH test
answers questions about sshj and the server, not about Android's security
providers.

### B14. A model wrapped the whole SSH argument object, and consent showed an empty call — **FIXED**

After a failed command, the model began emitting:

```json
{"arguments":"{\"hostname\":\"127.0.0.1\", ...}"}
```

— the function-call envelope as an argument, plus `hostname` instead of `host`.
`SshExecTool` was made tolerant (unwrap one string level, accept `hostname`), but
the consent dialogue read the raw parsed object and rendered "connect to @",
with a blank first command. It could therefore ask the user to authorize a call
that the tool would then reject.

`SshArguments.normalize` was the single normalisation for SSH. It is exposed
through `Tool.normalize`, so the engine, the consent gate, the policy check,
`describeCall` and the tool itself all read the same object. `SshExecTool`'s
duplicate `normalizeArguments` was removed when SSH turns moved onto the engine.
A call still missing host/user/command gets an error result and **no** consent
dialog. Verified on the pad by re-sending after the fix: the dialog showed
`tester@127.0.0.1` and `uname -a`, then the command ran.

The envelope half of that rule is no longer SSH's: it became the `Tool` default
in A48, and `SshArguments.normalize` keeps only the `hostname` alias on top.

### B15. Global SSH off→on inherited a revoked consent — **FIXED**
`sshAllowed` was mirrored in `ChatViewModel` and only reloaded with the
transcript. Turning the global switch off cleared the database column but not
that field; turning it back on made the next call trust the stale `true` and skip
the consent dialog the user had just revoked.

The call path now re-reads `conversations.sshAllowed` before the consent gate
when the in-memory flag is true. A revoked row clears the flag and asks again.
`SettingsViewModel.setSshToolEnabled(false)` clears every row. Verified on the
pad: off→on, next SSH call showed the consent dialog again.

### B16. Killing the app during consent made every later turn HTTP 400 — **FIXED**

The assistant row with `tool_calls` is persisted as it streams; the tool rows are
not. Force-stopping the app while the SSH consent dialog was open left the
conversation with two calls and no results. The next request was rejected:

```
An assistant message with 'tool_calls' must be followed by tool messages
responding to each 'tool_call_id'. (insufficient tool messages ...)
```

`ChatViewModel.closeDanglingCalls` now validates the **wire history**: after each
assistant `tool_calls` block it keeps the real tool results and inserts an
`[interrupted]` result for any call id still missing. This works even when a
later user message exists, where appending to the database tail would put the
result in the wrong place. `repairDanglingToolCalls` separately closes a dangling
tail in storage so the transcript can be reopened cleanly.

The residual is display-only: a mid-history dangling call can still render as an
unanswered call in the transcript; the request is valid, but the UI does not
rewrite history. That is preferable to branching the conversation by inserting a
synthetic child and changing which message is selected.

### B17. A live Thinking/tool accordion expanded below the fold without following — **FIXED**

Reported as: "拖到底部时默认跟随最新，手动移动后停住，点回到底部也跟随；但 thinking
之类的临时展开部分似乎不会跟随最新." The follow effect was keyed only on
`messageCount` and the last answer's text length. A `Thinking` or tool accordion
expanding or collapsing changes the row's measured height without changing
either key, so the transcript stayed put while the newest content grew below the
fold.

Two changes in `ChatScreen`:

1. `followLatest` is now an explicit intent. `NestedScrollConnection` turns it
   off on `NestedScrollSource.UserInput`, and a scroll-end observer turns it
   back on if the gesture landed at the bottom. Content growth never changes it;
   deriving follow from `atBottom` would stop following when a growing row
   pushed its own bottom below the viewport. A `programmaticScroll` flag keeps
   the jump/follow callbacks from counting as user input; without it the jump
   requested follow and its own scroll immediately cancelled it.
2. The follow effect also keys on the last visible row's measured height and
   offset, and `atBottom` now requires the actual last item's bottom at the
   viewport bottom, not "within two items".

Verified on the pad during a live thinking answer: no jump button appeared while
the accordion expanded, a manual swipe up held its position for five seconds of
continued streaming, and the jump button restored follow.

### B18. Rollback deleted the turn but left tool effects behind — **FIXED**

The first rollback implementation was transcript-only: Edit deleted the user
message and descendants and restored the composer, but files written by the turn
stayed written and SSH commands stayed run. That is not a rollback; it is
hiding the evidence. The correction is structural:

- before the first **reversible mutating** tool of a turn, capture a
  content-addressed `start` checkpoint under
  `filesDir/rollback/<conversation>/<user-id>/`; if it fails, refuse the
  mutation; after each completed tool group capture another checkpoint;
- rollback restores `start` **before** deleting any rows; a failed restore
  leaves the conversation intact;
- `ssh_exec`, `ssh_upload` and `ssh_write_file` are tagged `reversible = false`;
  a turn containing any of them gets no Edit/rollback point, only the reason.
  `ssh_download` is remote but writes a workspace copy, so it stays reversible.
  **Answer again** is still available.

Snapshots are per turn and per tool group. The chat menu lists each stored turn
with its checkpoint count, bytes and timestamp, totals them, and sets retention
(1/3/5/10); pruning keeps the newest turns and compacts unreferenced blobs. Rewinding a turn deletes only that turn's
directory, leaving older snapshots intact. A checkpoint's existence is also
treated as evidence of a mutation, because a process can die after the file
changed and before `markMutated` was written; relying on the row alone would
recreate the same half-rollback.

Verified on the pad with a throwaway conversation: a real `write_file` created
`notes.txt`; Edit restored the empty `start` checkpoint, removed `notes.txt`,
deleted the turn, and restored the prompt.

### B19. Rewind was described only in prose, and the changed files were invisible

Three related UI failures, reported together:

- Whether a turn could be rewound lived in the tool description, which is
  collapsed by default. The name of an SSH tool says what it runs, not that its
  effects are permanent. Every mutating tool now carries **REWIND** or **NO
  REWIND** in the same badge row as PAID and REMOTE, in the assistant editor,
  the approval-rule row, and the approval dialog. `ssh_exec`, `ssh_upload` and
  `ssh_write_file` show both REMOTE and NO REWIND; `ssh_download`, `ssh_probe`,
  `ssh_list` and `ssh_read_file` show REMOTE (the reads are reversible, and the
  badge row does not add a REWIND badge to a non-mutating tool).
- Edit restored a snapshot without naming what it would revert. The turn's
  changed paths are now compared against the snapshot by content hash, stored
  on the final assistant row (`messages.changedFilesJson`, schema v10), shown
  under the answer as `+`/`~`/`- path`, and listed in the confirmation dialog.
  The comparison is content-based because checkpoints store hashes, not
  modification times.
- Agent answers were still 640dp chat bubbles. User messages remain bubbles
  because they are short; an assistant answer is the document, so it has no
  background or width cap and fills the transcript. Tool-result rows and the
  composer remain capped.

Verified on the pad: the file turn showed `Changed files / + notes.txt`, the
dialog repeated the same path under "Files that will be restored", and the
assistant text ran to the transcript edge. On the phone AVD the assistant
answer did the same while the user bubble stayed capped; the tool editor showed
`REWIND` on file tools, `REMOTE` + `NO REWIND` on `ssh_exec`/`ssh_upload`/
`ssh_write_file`, and `REMOTE` + `REWIND` on `ssh_download`. The persisted list
survived a force-stop and relaunch.

### B20. Regeneration could only retry the last text, and one snapshot overwrote all history

The next report was about control and history:

- The refresh button could only produce another **final text** answer. It could
  not resume from after the first tool call, or before the second, even when
  everything discarded was reversible. The answer was a checkpoint picker, now
  surfaced inside Rewind: it lists `From your message` and each completed tool
  group. Selecting one restores its checkpoint, deletes the suffix, and reruns
  **with tools**. A suffix containing SSH disables the point.
- One snapshot per conversation meant the previous turn disappeared on the next
  send, and there was no way to see or choose how much history was kept.
  Checkpoints are now content-addressed per turn and per tool group; the chat
  menu lists each turn's checkpoints/bytes and offers 1/3/5/10.
- Rewinding called a full-conversation discard, deleting every snapshot. It now
  deletes only the rewound turn's directory. A later regeneration of that turn
  trims manifests the rewritten transcript no longer references, so the turn's
  checkpoints are replaced rather than accumulating or truncating older turns.

Verified on the pad with two tool rounds: the picker showed `After tool group 1:
write_file` and `…2…`; selecting group 1 restored `a.txt` without `b.txt`,
deleted the old suffix, and reran with tools. The second turn was then rewound:
snapshot count went `2 turns` → `1 turn`, proving only the rewound turn was
discarded. The old second-group manifest was replaced, leaving `start` plus the
two current group manifests.

### B21. The transcript flashed when the reply completed

Two independent causes, found in sequence.

The completion path called `reload()` after the last token. `reload` re-reads
every row and replaces the whole `messages` list, so the streamed row was
swapped for an equal reconstructed row and the LazyColumn re-laid out -- a
visible flash at the exact moment the user starts reading.

The transcript is already current and persisted when the stream ends. The send
and mid-turn-regeneration paths now call `refreshTurnMeta()` instead: it
recomputes only checkpoints, rollback availability, the changed-file section's
source state and the context gauge, and does not touch `messages`. Final-answer
regeneration also avoids `reload`: it fetches the new reply's branch metadata
with `refreshReplyBranches()` and patches that one row. A full `reload` remains
for paths that genuinely replace the tree (initial load, branch switch,
rewind).

After that fix the regenerate path still flashed. The remaining switch was
`deltas = null`: it handed the finished message to `rememberMarkdownState`,
which parses asynchronously. For one composition the new state was empty and
the reply disappeared. The completed message now keeps its closed streaming
channel and its `StreamingMarkdownState`; the plain parser is used only when a
row is rebuilt from the database, before it is drawn. `MarkdownText`'s claim
that the swap is invisible was the comment that was the bug.

Keeping the streaming state exposed a latent duplicate in the delta protocol.
When the first composition landed after the first token, the catch-up appended
the accumulated `text` and the still-queued first delta was appended again:
the reply read `HiHi there!`. The channel now carries accumulated snapshots
(conflated) rather than slices; `DeltaCursor` decides the missing suffix, so a
late catch-up and a queued snapshot reconcile instead of overlapping. Verified
after a regenerate: the reply read `Hi there!`, not `HiHi`. The branch switcher
still showed `3 of 3` without a reload.

### B22. Rewind deleted the user row's descendants but kept the user row

Adding `deleteDescendants()` for mid-turn regeneration accidentally changed
`deleteSubtree()` to `doomed - rootId`, so Edit restored the workspace, deleted
the assistant/tool subtree, and left the user message on screen. The two
operations are now distinct: `deleteSubtree` deletes the root plus descendants;
`deleteDescendants` keeps the selected boundary and removes the rest.

### B23. The final-answer retry removed its tool definitions and lost the cache

The retry was "tool-less": it dropped the `tools` definitions to guarantee no
call. DeepSeek's cache is a prefix cache, so that changed the request from
`prompt=2201 cache=2048` to `prompt=191 cache=0` after a tool turn. The cache
was not reset; the cached tool-bearing prefix simply was not the request.

Keeping the definitions but appending a **transient** system instruction after
the cached prefix preserves it. The same retry then measured
`prompt=2148 cache=1920` (89%) and returned no tool calls. The app still refuses
any call before execution, so the cache is not paid for with a replayed write.
If the model violates the instruction, the turn stops with an error; nothing is
executed.

### B24. The composer sat under the keyboard, and Material's purple leaked through the theme — **FIXED**

Two failures found by opening the app rather than by reading the modifier chain.

The chat column applied `windowInsetsPadding(WindowInsets.safeDrawing)` before
`imePadding()`. `safeDrawing` includes the IME inset, so the first modifier
consumed exactly the inset the second needed; with the keyboard open, the
composer stayed behind it. Removing the redundant `safeDrawing` padding fixed the
phone layout. The same over-padding was making every other screen's content start
one status bar too low; it has been removed from those too.

The same class of bug appeared again in **Settings → Local**: the screen is
edge-to-edge, so `adjustResize` does not shrink it, and the settings scroll
column had no `imePadding()`. Focusing the server URL put the field behind the
keyboard. The scroll column now applies `imePadding()` before `verticalScroll`;
verified on the phone-sized emulator with the keyboard open. Any new scrollable
form with a bottom field needs the same check.

Separately, the new warm scheme still showed a lavender `FilterChip` and a
generic purple dialog. `InhumanTheme` set `primary`, `background`, `surface` and
a few roles, but Material reads `secondaryContainer` for a selected chip and the
`surfaceContainer*` family for menus/dialogs. An unset role is not "neutral": it
falls back to Material's stock purple. All container roles are now filled in both
schemes. The check is visual: a selected chip must be beige/orange, never
lavender.

### B25. The launcher icon was still the Android robot — **FIXED**

The manifest had no `android:icon`, so the system supplied the default robot on a
blue grid. The app now ships an adaptive icon: the wordmark's cream lowercase `i`
on the deep signal-orange background, with a monochrome layer for themed icons.
The foreground stays inside the adaptive safe zone, because the first version's
dot was clipped by a circular mask.

### B26. Fast scrolling in the transcript snapped/skipped — **FIXED**

The follow logic had three compounding problems. `onPreScroll` compared the
source to `NestedScrollSource.UserInput`, but current Compose reports a manual
drag/fling as `Drag`/`Fling`; following therefore stayed on. The auto-scroll
effect was also keyed on the last visible row's height and offset, which change
*during* the programmatic scroll, so each scroll cancelled and restarted the
effect. Finally, an `atBottom` effect re-armed following when a fast fling passed
through the bottom for a frame.

The result was a list that moved under the gesture and then jumped back. Now any
source except `SideEffect` turns following off, one stable layout observer with
`conflate()` replaces the geometry-keyed effect, and reaching the bottom is only
recognised after the scroll ends. `scrollToLatest` also skips `scrollToItem`
when the newest row is already visible, so a streaming tick no longer jumps to
that row's top before scrolling back down.

### B27. Backup import wrote the database into `filesDir` — **FIXED**

The restore copied the staged database to `filesDir/inhuman.db`, while Room
opens `context.getDatabasePath(...)` under `databases/`. The first round-trip
looked successful because the original database was still in place and Room kept
opening it; a clean install followed by the same backup restored zero
conversations. `applyPendingRestore` now swaps the database under `databases/`
(and creates that directory when absent), and a clean-install restore was
verified to recover 1 conversation / 18 messages / 1 summary.

### B28. Width was treated as the whole window — **FIXED**

`currentFormFactor()` reduced the window to `screenWidthDp`, so a 16:9 phone in
landscape (640×360) and a 700×700 square foldable both got the tablet shell. The
first had almost no vertical room for a rail; both lost the primary Create action
because the FAB was keyed to Compact width while the header only showed Create in
the two-pane layout.

`WindowFrame` now carries width and height classes plus font scale. The shell uses
`usesTwoPane` (Expanded width **and** at least Medium height), `usesFab` (Compact
width only), and `usesHeaderOverflow` (Compact width with font scale >1.2).
Medium single-pane windows get Create in the header. The `WideDialog` body
ceiling is also derived from window height.

**The regression that made this visible was a screenshot matrix, not a type
check:** at 360×640, 640×360, 700×700, 1024×768, and 1280×800 with one AVD, the
landscape and foldable home screens had no Create action at all. `WindowFrameTest`
now covers those classifications; the screenshots are still required because the
missing control was a composition decision no pure classifier could catch.

---

### B29. A Windows junction escaped the workspace — **FIXED**

`SessionWorkspace.resolve()` rejected symlinks and compared `canonicalFile()`
prefixes. A Windows directory junction is neither: `Files.isSymbolicLink()` says
false, and `File.canonicalFile` does not resolve a reparse point, so a junction
inside the workspace pointing at `C:\...\outside` resolved as an ordinary
directory. A `mklink /J` test on Windows failed with `Ok` for
`junction/secret.txt`.

The walk now calls `toRealPath()` on every existing component and compares it
with the real root; the final target is also realpath'd when it exists. The test
pins the junction case and skips on non-Windows filesystems. This is the reason
the `SessionWorkspace` invariant is no longer phrased as "canonical prefix": on
Windows, canonical is not enough.

### B30. The engine path answered the previous user message — **FIXED**

The first Android real-provider transcript on the phone showed this:

```text
user:      你好
assistant: I'll start by looking at what's in the workspace.
tool:      . is empty
assistant: Your workspace is empty, and your message didn't include a request...
user:      帮我搜搜今天的新闻
assistant: 你好！工作区目前是空的，你的消息里没有具体要求...
```

The new question got the previous turn's answer. The cause was history
construction, not the model: the engine path calls `buildWireHistory()` before
it creates the assistant placeholder, while the legacy path creates the
placeholder first. `buildWireHistory()` defaults to `dropLast(1)` because it
assumes that placeholder is present; on the engine path it dropped the **user's
just-committed message** instead.

The engine path now calls `buildWireHistory(includeCurrent = true)`. The phone
transcript is the reason the parameter is visible at that call site rather than
hidden behind a default.

### B31. Moving the checkpoint store to `:core:db` silently disabled every checkpoint — **FIXED**

`SnapshotStore` serialises its manifests with kotlinx.serialization. The file
moved to `:core:db`, which applied the JVM and KSP plugins but not
`kotlin.plugin.serialization`; `:core:data` had applied it, so the move compiled
clean. At runtime `Json.encodeToString(manifest)` threw `SerializationException`
because no serializer had been generated, and `capture()` wraps its work in
`runCatching` and returned `false` -- which the caller reads as "the snapshot
could not be taken". The visible result on Android would have been every local
mutation refused, a workspace that could not be written, while the build and
every compile check passed.

Four `SnapshotStoreTest` cases in `:core:data` caught it on the first full run,
at `assertTrue(SnapshotStore.capture(...))`. The serialization plugin is now in
`core/db/build.gradle`, with a comment at the plugin declaration. The general
trap: moving a file can lose a **compiler** plugin the old module supplied, and a
`runCatching` on the moved code turns that exception into a silent `false`.

### B32. The composer's trailing icon reserved a blank column beside every line — **FIXED**

The context ring lived in `OutlinedTextField`'s `trailingIcon`. That slot is not
a corner badge: Material lays it out as a 48dp column for the field's *whole
height*. With attach, send and a configured microphone beside the field, a
360dp phone gave the text about 70dp -- five characters a line -- and a
three-line message sat beside an empty 48dp-wide strip as tall as the message.
The ring now shares the composer's 48dp action row with Send; attach and
microphone are on the left of that row, and the text field spans the full width
of a single hairline-bounded surface. The field is a `BasicTextField` rather
than `OutlinedTextField`, because the Material box's own 56dp minimum and
decoration padding are what made the old row tall and its placeholder sit low.

Multiline is the case the trailing slot broke, so verify it with three lines:
one line hides the column because the field is only one line tall.

### B33. A finishing reply could still pull the reader to a newer turn — **FIXED**

`followLatest` was cleared only from `onPreScroll`, which needs a non-zero
vertical delta from a source other than `SideEffect`. A fling whose first
nested event arrived with a zero delta (or a source the connection treated as
ours) left the flag true. When the reply finished and the layout changed, the
stable observer saw "not at bottom" and scrolled to the newest turn; on the
phone this read as the transcript jumping away from the message being read
while the turn marker changed.

The list now also collects `LazyListState.interactionSource` and clears
following on `DragInteraction.Start`. Programmatic `scrollToItem`/`scrollBy`
do not emit a drag interaction, so the app's own scroll is unaffected. Verified
by scrolling up while a demo reply streamed: the view stayed on the older turn
after the reply completed. The nested-scroll path remains, but it is no longer
the only signal.

### B34. The transcript could jump to an adjacent turn — **FIXED**

The 2026-11-03 diagnostics recording (110 lines, 73 items / 17 turns) showed
`first index=67` at 13:30:06.402, `62` at .416 and `59` at .477, while a
drag/fling was in progress. There was no `jump effect`, no turn-picker/search
entry and no `follow scroll`; `follow=false` throughout. The turn marker changed
at 59 -- the normal boundary -- not at 67 -> 62.

A 4,000 dp/s fling cap (0.8.2) made the feel slower but did not stop the jump, so
it was reverted. The remaining possibilities were a real fling crossing short
rows and a layout shift during lazy composition; the old log's index/offset alone
could not distinguish them.

The 0.8.3 index logs could not separate a real scroll from a layout shift: their
`delta` covered everything since the previous index change. The 0.8.4 speed cap
and 0.8.5 distance cap did not stop the user's visual jump and changed the feel;
both were reverted in 0.8.6.

0.8.6 samples once per frame: the pixels actually scrolled in that frame, the
first/last offsets and sizes, and every visible item's size. On the emulator it
caught assistant item `9c841108` growing from 380 to 3,864 px with `delta=0`
right after a drag; the first/last offsets and the turn marker changed while no
scroll was consumed. That is a layout jump, not inertia.

The frame log's `resized=...` names the item whose height changed, and
`offsetJump=true` marks a large offset move with a near-zero delta. The next
phone recording will identify the item that resizes at the jump. The likely
source is a message row changing height when it enters composition (collapsible
sections and `animateContentSize`), not the fling.

0.8.7 caches each measured row height (`itemHeights`) and uses it as
`heightIn(min = cached)`; that removed the repeated jump but not the first one.

0.8.8 fixes the first measure. The m3 `Markdown` wrapper and
`rememberMarkdownState` parse from an effect, so a row entering `LazyColumn`
composes short. The finished path now calls the core `Markdown` overload with
`immediate = true`, which parses in the composition. The emulator's first frame
for `9c841108` is already 3,778 px and no `resized` line follows; the row no
longer grows after it is placed. The streaming path is untouched.

### B35. Scrolling past a user message stuttered — **FIXED**

The B34 instrumentation was itself part of the cost: a per-frame
`withFrameNanos` loop read `layoutInfo`, built a map of visible item sizes and
ran `Diag.i` for every first-row change, and the turn-index effect wrote a
`Diag` line at every user-message boundary. `Diag` writes synchronously, so the
work happened on the main thread exactly when a turn crossed the viewport. On
top of that, `immediate = true` parsed finished Markdown in the composition of
each row that scrolled into view.

0.8.9 removes the per-frame sampler and the scroll/turn diagnostic writes, and
moves finished Markdown parsing off the composition: `ChatScreen` parses each
distinct finished answer on `Dispatchers.Default` into a `State`, caches it by
text, and `MarkdownText` renders the ready state. A miss still falls back to the
immediate parse so a cold row cannot compose short. The follow logic, fling
feel and streaming path are unchanged.

**The same class of jump returned with images (0.56.40).** Bitmap decoding is
also a side effect: a row composed as a small placeholder and grew to a 96dp
attachment square or a 420dp reply picture when the decode landed, moving every
row below it under a fling. Decode placeholders now reserve the finished size --
the attachment preview composes its square immediately, and a reply image
reserves `min(width / headerRatio, 420dp)` from a header-only ratio pass. The
first attempt fetched the ratio per row and still jumped -- the row composed
short and grew when the ratio arrived -- so the screen now prefetches ratios for
the whole transcript into one state map (`transcriptImageRatios`) and passes them
down; a row that needs a picture reserves the final height on its first
composition. Confirmed on the phone at 0.56.43: fast flings past image replies no
longer push the text below them.

### B36. Two FileProvider declarations with the same class silently lose the second — **FIXED**

The camera provider was first declared as a second
`androidx.core.content.FileProvider` with authority
`${applicationId}.capture`. The manifest merged and `dumpsys package` showed
both authorities, but PackageManager logged "Provider
ComponentInfo{com.inhuman/androidx.core.content.FileProvider} already defined;
ignoring": providers are keyed by **component name**, not by authority. The
surviving diagnostics instance served `com.inhuman.capture`, and the camera app
crashed while saving with `SecurityException: The authority
com.inhuman.capture does not match the one of the contentProvider:
com.inhuman.diagnostics`. The camera app died and nothing was staged, so the
only visible symptom was a missing attachment.

The capture provider is now `CaptureFileProvider`, a distinct subclass with its
own `capture_paths` meta-data. `CameraCaptureTest` performs the write/read round
trip through `content://com.inhuman.capture/camera/...`, which fails if the
registration is lost again.

### B37. A typed server URL was invisible to conversation upload — **FIXED**

`SettingsViewModel.onLocalServerUrlChange` updated the field but only
`requireServerUrl` wrote SecureStore, and that ran when Check for updates or
Upload log was pressed. Conversation upload reads SecureStore from
`ChatViewModel`, so a freshly typed address made the upload dialog say "set the
server URL first" even though the field was filled. Every valid edit is now
normalized and persisted; an invalid or cleared field removes the old value so
a hidden target cannot outlive the visible one.

### B38. Fixed-height dialog bodies put their own buttons off a short window — **FIXED**

The `AlertDialog` family capped its bodies at fixed 380–520dp — the SSH and
URL-download consents, the conversation tool sheet, the SSH host picker, the
model picker, the rewind picker, the compaction summary, the snapshot list,
the provider editor, the OAuth form, the provider picker, the host-key list,
the agents preview, the workspace assistant picker — and the five paid-media
dialogs (image, video, speech, decision, the speak-reply first-use notice) had
no cap and no scroll at all. M3 lays the action row below the text slot and
never moves it, so on a 640×360 landscape window — a required matrix ratio —
the body plus title plus buttons exceeded the whole dialog area: the SSH
consent's **Allow** sat below the screen edge, and the only reachable gesture,
a tap outside, *declines* a capability question. The same defect class had
been fixed twice before (`WideDialog`'s window-derived ceiling, the approval
dialog's `heightDp * 0.4f` details limit) without the rest of the family
following.

The fix is one helper, `dialogBodyMaxHeight(cap)` in `core/design/Layout.kt`,
which applies `WideDialog`'s measured 220dp reserve and 120dp floor to every
`AlertDialog` body; each fixed literal became `dialogBodyMaxHeight(<same
number>)`, so tall windows keep exactly the heights they had and only a short
window gets a short, scrollable body. The rewind picker and the snapshot list
moved their cap from an inner list to the whole text slot (fixed intro plus
list is one scroll region), the host-key list did the same, and the media
dialogs gained the scroll as well as the cap. The consent dialogs deliberately
stay `AlertDialog`s: their warning-above-checkbox order was tuned on a phone,
and a `WideDialog` move would have reordered the very text the consent exists
to make someone read.

**Verified on the phone AVD at 640×360dp** with the new
`tools/verify-dialog-heights.ps1` (uiautomator bounds, screenshots in
`.shots/`): the model picker's 完成, the conversation tool sheet's 应用/取消
and the snapshot list's 取消 all sit inside the window, and each dialog's dump
reports no node past the screen edge; the workbench itself already used the
window-derived ceiling. The SSH and download consents cannot be driven without
a live host or key, but their Allow row is slot-identical to the dialogs driven
here, and the unreachable button was the fixed cap, which is gone. Driving note
for the next script: a swipe that starts below a centered dialog lands on the
scrim and scrolls nothing — start it from a visible row's centre.

### B39. Three write paths had no failure handling — a failed save could crash the app — **FIXED**

`ConversationsViewModel.create`, the assistant read in its
`startNewConversation`, and `AgentsViewModel.save`/`delete` launched
repository writes with no `runCatching` inside a `viewModelScope`, so a Room
or disk failure was an uncaught coroutine exception, which ends the process.
The non-crash half was worse for the editor: the Create sheet had already
closed, so a failed create did nothing at all with no message, and a failed
assistant save lost the whole editing draft — prompt, tools and rules — at
the moment the user had the most to lose. `startScene` on the same screen
already had the right shape, and `ConversationsViewModel`'s own delete carried
the comment "a delete that fails is a thing to report, not to crash on";
these four paths now match their neighbours: create failures surface in the
home screen's existing error row, the assistant editor stays open with the
message above the name field, and the agents list gained the same dismissible
row. `AgentsUiState` gained the `error` field for this — its old namesake in
`CardExportDraft` was a different dialog's message, and no screen had ever
rendered a screen-level one. **Verified by build and the unit suite; not
device-driven** — the failure needs a fault injection the test set does not
have, and each fix is a `runCatching` around a single call.

### B40. Files blanked the whole screen on every revisit, and a failed delete said nothing — **FIXED**

`refresh()` set `loading = true` unconditionally and the screen rendered
`loading` as nothing at all, so every folder open, every back navigation and
every resume to Files drew an empty surface for the length of the workspace
walk before the list appeared — on the exact path where someone goes to see
what the assistant just wrote, the first frame said "no files". There was no
per-path memory, so even a folder seen seconds ago reloaded from white.

`refresh()` now keeps a per-path listing cache: a path seen before shows its
last rows while the walk runs, a first visit loads into a spinner instead of
a blank, and a result that finished after the user navigated is dropped
rather than shown under the wrong header. A delete that `deleteRecursively()`
refused used to leave the row in place with no explanation — the next
refresh then read as "the delete was refused" rather than "it did not work" —
and now reports itself through the existing error line (`files_delete_failed`).
The file's private non-atomic `MutableStateFlow.update` extension went in the
same change: it was the only `update` in scope (the library import was absent
entirely, not shadowed), and moving any state write off the main thread later
would have silently lost updates to it. **Verified by build and the unit
suite; the flash itself is a rendering timing uiautomator cannot sample
(§D11), so the pinned invariant is the cache logic: a revisit never sets
`loading` again.**

### B41. A three-line draft pushed the composer's action row off a short window — **FIXED**

`docs/06` carried this as the last open main-path defect: on a 640×360dp
landscape window with the soft keyboard up, a multi-line draft (the field was
`maxLines = 6` with no window-derived limit) plus the 48dp action row exceeded
what the IME left, the transcript's `weight(1f)` collapsed to zero, and send /
stop sat below the screen edge. The composer is a one-surface layout
(hairline-bounded field above a 48dp row, B32), so the fix belongs in the
field's line cap, not in moving controls back beside the text.

`composerMaxLines(heightClass)` in `app/.../ui/chat/ComposerLayout.kt` gives a
Compact-height window two lines and every other window six. The rule is the
height class rather than a fraction of the window because a proportional cap
also binds on a 360×800dp portrait phone, where the composer has the room;
`ComposerMaxLinesTest` asserts the whole matrix, including that 640×360 is the
only cell that is capped.

**Not device-driven, and recorded as such.** The intent was to type a
three-line draft at 1280×720@320dpi and assert the send row's bounds, and
`tools/verify-composer-touch.ps1` does exactly that. The emulator session used
for it could not inject text at all: the field reports `focused="true"`,
`dumpsys input_method` reports `mInputShown=true`, and neither
`adb shell input text` nor hardware keyevents arrived (`input text` was
confirmed working earlier in this same session for the file-tools message, so
the regression is in the emulator's input layer, not in the app). The pure
half is tested; the rendering half is the honest gap.

### B42. The most-tapped rows in the transcript were under half the recommended touch target — **FIXED, THEN DELIBERATELY UNDONE**

Measured against Material's 48dp minimum: a collapsed section header
(`CollapsibleSection`) was ~30dp of touch and the turn usage line (`UsageLine`)
~26dp, both of them the rows a reader taps most. `Layout.Space.CollapsedPadding`
is 5dp of *visual* padding and is correct as such — but the comment above it
justified that number with arithmetic that did not hold: "a 14sp label plus
this is past 40dp" is 30dp, and the wrong claim is what kept the row small
(this repository's C-section standard: the comment was the bug).

Both rows then called `minimumInteractiveComponentSize()`, which supplied the
48dp target without re-inflating the visual padding A17 compressed, and the
`Layout.kt` comment stated what the padding is for. The same pass removed two
explicit `Modifier.height(28.dp)` presses in `WireSheet` and gave the
read-aloud progress slider a `contentDescription` (an unnamed scrub control
reads as decoration to TalkBack).

**Revised 2026-11-28 by the owner's decision: the 48dp inflation came back
out.** A transcript with several tool sections read as a stack of tall bars —
each label floated in the middle of an otherwise empty 48dp band — and the
one-line usage readout, a footnote by weight, took a band under every reply.
The compact shape was preferred, so the headers are ~30dp again and the usage
line ~26dp. The tradeoff is explicit rather than a silent reversion: both tap
targets are below 48dp, which is the cost of the density. Do not re-add
`minimumInteractiveComponentSize()` here without asking the owner; if the small
target ever becomes a real complaint, the fix is a larger *visual* row (which
is what they asked to remove), not an invisible inflation.

**Verified by build and the unit suite only.** Touch-target height is
measurable in principle, but it needs a transcript with a collapsed section,
which needs a driven message — blocked by the same emulator input failure as
B41, so that pass was claimed as a framework guarantee, not as a measurement.
The 2026-11-28 revision was measured on a demo-mode turn instead: a collapsed
tool header reports 31dp and the usage line 26dp (the pre-B42 heights).

### B43. Fixed-width text columns clipped at large font scale

The turn picker's number column was a fixed `width(30.dp)` and the in-chat
search's role column a fixed `width(84.dp)`. At 1.5× font scale a
three-digit turn number and the word `ASSISTANT` no longer fit, so the number
clipped and the role label wrapped onto a second line, pushing the snippet
down. Both are now `widthIn(min = …)`: the column still starts at its designed
width and grows with the text instead of cutting it. Part of the same
large-font matrix row `WindowFrameTest` classifies.

### B44. The list screens had drifted from the shell's own rules — **FIXED**

Five smaller inconsistencies, each verified against the files that already
had the correct shape:

- **`ConversationsUiState.agentNames` was maintained and never read.**
  `ConversationsViewModel` builds the map on every list emission and its own
  doc comment says "so a row can say which assistant it belongs to", but no
  row read it — two conversations with different models were
  indistinguishable on the home screen. The row's meta line now shows the
  assistant name when it adds information (it is hidden when it duplicates
  the title).
- **The home list could not rename.** Pin and delete were in the row menu;
  rename existed only inside the chat screen, so changing a title meant
  loading the whole transcript. The row menu now has Rename (a dialog with the
  current title, `ConversationsViewModel.rename`, failures reported through
  the same error row as delete), and `docs/13-product.md`'s "pin, rename,
  delete" line is finally true of the list it describes.
- **The assistant row's trailing control was a one-tap Delete.** Files and the
  home list both keep a destructive action in a menu — Files' comment says
  "a destructive action one tap away from the row that opens a file is a
  mis-tap waiting to happen" — and the assistant row was the exception. It is
  an overflow menu now, with Edit beside Delete.
- **The assistants and workspaces screens ignored
  `prefersFabForPrimaryAction()`.** They floated a Create FAB on every window,
  including 640×360 landscape and 1024dp tablets where the home screen puts
  Create in the header and `Layout`'s own comment explains that a floating
  button over a short list covers a row. Both screens now follow the same
  rule: FAB on a compact-width window, header action elsewhere.
- **A folder over `maxListEntries` said nothing, and the workspace detail's
  usage line had no ceilings.** The user's browser truncated at 500 entries
  silently while the agent's `list_files` discloses its own truncation — the
  same "a partial result must not look complete" rule A25 states for
  archives. Files now counts before capping and renders
  `files_truncated_notice`; the workspace detail shows `N / max files ·
  X / max bytes`, the pair Files' header already shows.

Also in this pass: the assistant editor's "no provider configured" sentence
pointed at Settings with no way to get there (the dialog has no navigation),
so it gained an **Open Settings** button wired through `MainActivity`'s
existing `showSettings` state.

**Verified by build and the unit suite.** Every item here is a composition or
string choice; the list screens were not device-driven in this pass (the
emulator's input injection was broken — see B41), and none of the five changes
alters a capability, a policy or the persisted schema.

### B46. Every picker listed media tools whose backend could not run — **FIXED**

`docs/13-product.md` promised that a media tool whose backend is unsupported or
unconfigured "does not appear in the list", and `ChatViewModel.buildTools`
already omitted it from the *request*; the assistant editor, the conversation
tool sheet and the Settings approval table still offered it. Ticking such a row
changed nothing, and the empty result looked like a broken tool rather than an
unconfigured one.

The gate has three pieces, deliberately separated so the two questions cannot
collapse:

- **`MediaToolConfig.isConfigured`** (`app/.../ui/chat/MediaTools.kt`) asks the
  same question `mediaBackend`/`speechBackend` answer without building a client:
  a key with no endpoint, a provider kind that cannot serve the capability, an
  unresolved profile and plain HTTP all count as not configured, and the four
  file-writing tools additionally require a workspace (the same condition
  `buildTools` uses before registering them). `mediaConfiguredToolNames` maps
  that per-capability answer to the six catalogue names.
- **`ToolCatalog.Entry.gatedByMediaConfig`** marks `decide`, `transcribe`,
  `generate_image`, `generate_video`, `video_status` and `speak`, and
  `visible(mediaConfigured = ...)` drops the gated rows not in the set. A null
  set keeps them all.
- **The three pickers pass a real set** — resolved per context: the sheet uses
  the conversation's provider, model and workspace (`ChatUiState.configuredMediaTools`),
  the editor uses the assistant being edited, the global approval table asks
  "could any assistant run this?".

Two decisions worth keeping:

- **The gap report passes `null` on purpose.** `unavailable_tools` keeps its
  universe (`ToolCatalog.visible` without the media set), so a media tool the
  user selected but has not configured is still reported as
  `NeedsConfiguration` — it is the one place the model may name an unusable tool,
  because the user can fix it in Settings. Folding the media gate into
  `unavailable_tools`' universe would make the app unable to say why the tool
  vanished, and reusing `gatedBySsh`'s "switched off, never named" rule here
  would be wrong: this is a configuration gate, not a capability switch.
- **A hidden media name survives in storage.** Hiding the row does not rewrite
  the conversation's tool list (`mergeConversationTools` keeps names the sheet
  cannot show, exactly as SSH and download names survive their switches), so
  configuring the backend later restores the selection without re-picking.
  `ConversationToolsTest` pins both the absence and the survival.

**Verified by build and the unit suites** (`ToolCatalogMediaConfigTest`,
`MediaAvailabilityTest`, three new `ConversationToolsTest` cases) **and on the
phone AVD for the absence half**: `tools/verify-media-gate.ps1` installs a
clean build, opens the default assistant's editor, scrolls its tool list and
asserts none of the six names appears while `read_file` renders — the exact
state the product promise describes for a fresh install. The positive half is
**not** device-driven: this emulator's Gboard is in Chinese mode and converts
`:` `/` `.` to full-width characters, so the media dialog's https URL cannot be
typed, and the provider-key route did not complete either (the same
input-injection class as D13). `MediaAvailabilityTest` pins each resolution
branch instead, including DeepSeek serving speech but not image.

### B47. The conversation tool sheet hid a grant reset and listed thirty flat rows — **FIXED**

Two gaps in the one screen where the user decides what the agent may do:

- **Ticking `ssh_exec`, `ssh_upload` or `ssh_write_file` resets the
  conversation's SSH grant**, and the sheet said nothing about it. The reset is
  correct and load-bearing (`widensDangerousSsh`, `setConversationTools`), and
  the Settings paragraph mentioned it — but the moment it happens is the tick,
  so the sheet now shows the sentence there, driven by the same
  `widensDangerousSsh(selected, checked)` predicate the view model uses.
- **Thirty undifferentiated rows** turned the sheet into a settings panel. It
  now groups by family — Read, Write, External, Media, Remote, Other — with a
  heading per group. `toolFamilyOf` derives the family from the catalogue's own
  flags (`remote`/`gatedBySsh`, `gatedByMediaConfig`, `gatedByBilibili`/
  `gatedByDownload`, `workspaceBound` + `mutates`), so a new tool lands in the
  right group without a second table to maintain; `conversationToolGroups`
  keeps display order and drops empty groups, and a test asserts the grouping is
  a partition of the offered rows (nothing dropped, nothing repeated).

The workbench dialog got the matching one-line explanation: several of its rows
are greyed while a turn, maintenance or an export runs, and the dialog now says
so above them instead of leaving the grey unexplained (`chat_workbench_busy`).

**Verified by build and the unit suite.** The grouping test pins the partition
and the family order; the sheet's layout is the existing dialog body with
headings added, no new surface.

### B48. Settings search could not find a setting by the name people use for it — **FIXED**

The search matched a section's number, title and one-sentence summary. Those
sentences cannot name every control, so "音色", "B 站", "弹幕", "地址簿",
"javascript" and "Tailscale" all returned "no matching section" while the
setting sat inside one — on the page whose only navigation aid is that field.

Each of the twelve sections now carries a `keywords` resource (both languages)
holding the words for what is inside it, `SettingsSectionText` gained the field,
and the match itself moved into `settingsSectionMatches`
(`app/.../ui/settings/SettingsSearch.kt`) so `SettingsSearchTest` can pin it
without a composition: an empty query keeps everything, code/title/summary still
match, a keyword matches where the prose does not (and the same word does not
match without the keyword), unrelated words match nothing, and a query with
surrounding whitespace still matches.

**Verified by build and the unit suite.** The end-to-end drive was blocked by
this emulator's input injection failing again (taps and dumps work, typed text
does not land — D13): the keyword lists are resources and the predicate is
tested, so what remains unverified is only that the field wires the query
through, which is one line above the predicate.

### B49. A message's picture was drawn as its file name — **FIXED**

A user message with an image attachment rendered as `📎 photo.jpg`, on the
screen where the transcript is the record of what was said. The bytes were
deliberately never in `ChatUiState` (paths only), and the previous pass left the
thumbnail as "a small feature": that feature is now here, with the two decisions
that can go silently wrong extracted and tested.

- **Which attachments are images** — `isImageAttachment(mimeType, name)`: the
  reported MIME first, the extension as fallback, so a camera file with
  `application/octet-stream` still previews and `notes.txt` never tries to
  decode as a picture. An unreadable or non-image attachment keeps the chip it
  had before.
- **How large the decode may be** — `previewInSampleSize` returns a power of two
  (never zero, the value `BitmapFactory` rejects as a crash) that brings a photo
  under 384px on its long side, and `decodeAttachmentPreview` reads bounds first
  so a 4000px photo never allocates full size inside a `LazyColumn` item. The
  loader (`ChatViewModel.attachmentPreviewBytes`) goes through
  `SessionWorkspace.resolve` — the only path-to-File step — and refuses above
  8 MiB rather than reading a camera raw into the transcript.

The decode is a `LaunchedEffect` keyed by the attachment path, so a row that
scrolls out and back re-runs it at most once per composition instance, and the
bitmap lives in the row, not in state.

**Verified by build and the unit suite** (`AttachmentPreviewTest` pins the
classification and the sample arithmetic). The device half is not driven: an
image attachment can only be produced through the attach picker or the camera,
and this emulator's synthetic input is broken (D13) — so the rendering is
unverified on a device, which is recorded rather than implied.

### B50. The transcript was re-derived from scratch on every publish — **FIXED**

`ChatViewModel` publishes up to every 40 ms while a reply streams, and each
publish re-ran `turnSummariesOf`, `userTurnsOf` and `isInterruptedTurn` over the
whole transcript (off the main thread, but O(transcript) four times a tick on a
long conversation). B11 recorded why the obvious memo is wrong and why this
needed its own change: a key cheap enough to compute cannot see an **older** row
rewritten in place, which is what a reload or a rewind does, and a stale footer
is worse than a scan.

`TranscriptIndexer` (`app/.../ui/chat/TranscriptIndex.kt`) takes the opposite
approach — no key at all. It compares the new message list against the previous
one **by reference**, which is sound because of how the view model builds it
(`messages + row` reuses every earlier row object; a streaming row is the last
one). Three shapes are recognised, everything else falls back to a full pass:

1. the same list instance — only the streaming flag changed, so reuse the turn
   map and jump list and recompute the interrupted answer (O(tail));
2. one appended row with a shared prefix — patch the open turn; when the row is
   a turn root, rebuild the jump list (once per user message, not per tick);
3. the same rows with a changed tail inside the open turn — recompute that one
   turn (the per-tick case while streaming).

The fallback is *every* shape the class does not positively recognise — a
shorter list, a changed older row, a structurally equal but rebuilt list — so a
future mutation path can only be slower, never silently mis-derived.
`turnSummaryFor` was extracted from `turnSummariesOf` so both paths compute the
`complete` rule with one piece of code.

This closes the last item of the former B45 list, which is why B45 is absent
from the numbering above.

**Verified by build and the unit suites.** `TranscriptIndexerTest` has a
deterministic case per shape plus a 500-step randomised edit sequence (append
user/injected/assistant/tool rows, tail rewrites, older-row rewrites, whole-list
rebuilds, shrinks, streaming toggles) that compares the incremental index against
`turnSummariesOf`/`userTurnsOf`/`isInterruptedTurn` **after every step**,
including the turn-map key order. The existing `TurnSummaryTest`,
`InterruptedTurnTest` and `ChatUiStateTest` still pass unchanged, so the
extraction did not move any behaviour.

### B51. Three small drifts from the project's own rules — **FIXED**

- **Tool results were drawn in monospace even when they were prose.** A
  `web_search` snippet or a `web_fetch` article is the largest body-text area on
  a tool-heavy turn, and `AGENTS.md` says mono is for metadata. The wire
  inspector already rendered long text in sans, so the result row was the
  exception. `toolResultIsMachinery` now decides: JSON (parsed, not
  pattern-matched — `[see the notes]` is a sentence) and indented output keep
  monospace because alignment is the point; everything else uses the body font.
  `ToolResultTextTest` pins the boundary.
- **`anyDialogOpen` did not cover every modal.** That flag is what
  `MainActivity`'s BackHandler reads to decide whether Back belongs to a dialog,
  so a missing dialog is a correctness hole in the one place Back behaviour is
  decided — the media, upload, speech and retention dialogs were absent. They
  are covered now, with a comment saying why every new dialog must be added.
- **The context gauge's "faint" caveat was 0.9 alpha against 1.0**, which no
  screen can distinguish; 0.6 is the first step that reads as an aside. The
  comment claimed the branch existed for a reason the value did not deliver.

**Verified by build and the unit suite** (403 tests); the two visual changes are
opacity and font selection on existing rows, and the third is a boolean
expression, so no device drive was needed.

### B52. More palettes would have multiplied the two contrast bugs already found here — **FIXED**

- The original palette had two hand-found defects: `PaperMuted` at 4.35:1 on
  the dialog surface (it passed on the page background, but every dialog uses
  the surface), and `Ink700` at about 1.3:1 reused as placeholder text in
  twelve places. Adding three accent palettes and three neutral surface families
  would have repeated both mistakes thirty-six times over, so the text/background
  pairs for every palette × family × scheme are now checked in
  `PaletteContrastTest` on a plain JVM; the same test asserts the outline slots
  *stay* hairline-grade, because "fixing" their low contrast would make every
  divider loud.
- A surface family must move **every** neutral together. `SurfaceColors` carries
  background, surface, raised, outline and all text neutrals as one value, and
  `Theme.kt` reads nothing else for those roles: mixing a slate text colour
  onto a sepia surface is exactly how a "variant" becomes unreadable. The
  `defaultsAreTheOriginalLook` test pins the warm slots to the legacy constants.
- Forcing light on a dark system (or the reverse) used to flash the wrong
  window colour before the first Compose frame. `MainActivity.onCreate` now
  paints the window background from the stored `ThemeMode` and `SurfaceFamily`
  before `setContent`; the stored values are only colours — Compose still owns
  the theme.
- Choosing a palette or a ground is presentation, not capability: `ThemePalette`,
  `ThemeMode` and `SurfaceFamily` are read only by the theme and Settings, never
  by a tool, policy or request. The defaults are the original burnt orange and
  warm graphite/paper, so an install that has never touched the setting looks
  exactly as it did before.

**Verified by `:core:design:testDebugUnitTest` and the full build.** The theme
change is visual, so the device check is a screenshot, not a unit test; the
contrast numbers are the part worth pinning in code.

### B53. A tool checked on the assistant was missing from a conversation that was already open — **FIXED**

- The chat view model is keyed and activity-scoped; B1 recorded the same fact
  from the other side. `init` read the assistant row once, so editing the
  assistant while the process lived left this conversation holding the old row.
  Reopening the conversation did not help: the same instance came back, and
  `init` did not run again.
- Two symptoms, one cause. The conversation tool sheet builds its ceiling from
  `agentTools` (`conversationToolPlan`), so a newly checked tool was not offered
  there until the app restarted; and `buildTools` falls back to the assistant
  while the conversation has no explicit list, so the next request still used
  the old set. A tool unchecked on the assistant likewise stayed in the request
  while the sheet still showed it -- the sheet and the wire agreed with each
  other and both disagreed with the editor.
- `ChatViewModel.refreshAssistant()` re-reads the conversation's assistant
  (`agentId`, falling back to the current default), assigns the row, and
  publishes `agentTools` and `roleplayReloadable`. It runs when the chat screen
  appears (the existing `refreshConfiguration` effect) and at the start of every
  turn, the same shape settings and the SSH switch already use.
- What did not change: a conversation's own `toolsJson` still wins, and
  provider/model/reasoning/thinking are still the copies taken at creation. An
  assistant edit widens the ceiling and the inherited fallback; it does not
  select a tool in a conversation that already has its own list
  (`docs/11-conversation-tools.md`).

**Verified on the emulator** (`dsh_phone`, Android 15), and by the full build and
`:app:testDebugUnitTest` (both green). The device run: a workshop conversation
was created while the assistant had 20 tools -- its sheet showed 文件读取 7 / 7;
the assistant was then given `read_scanned` (21 tools) from **Assistants**, and
the *same* conversation reopened without leaving the activity -- its sheet showed
**7 / 8** with `read_scanned` listed and unchecked, and ticking it applied as
8 / 8. The pre-fix failure itself was not re-observed on this build (the fix was
already in it); what the run establishes is that the sheet now reads the edited
row, which is the half that used to require an app restart.

### B54. A hard swipe up in a chat snapped back to the newest turn — **FIXED**

The follow flag was re-armed in the one-frame gap between a drag ending and its
fling starting. `LazyListState.isScrollInProgress` reports `false` at the drag's
end while the list has not moved yet, so `atBottom` was still true and the
scroll-end observer set `followLatest` back on; the fling then carried the
reader up, the layout observer saw "not at bottom", and `scrollToLatest` pulled
the list to the bottom. Page-world transitions show it first because the heavier
rows drop frames around that gap. The re-arm now waits 160ms and re-checks both
`isScrollInProgress` and `atBottom`, a fling cancels it within a frame; the
auto-scroll branch additionally refuses while a real `DragInteraction.Start` is
younger than 500ms, so a gesture stays authoritative even if the flag is
wrongly set. Verified on the pad: a hard fling stays where it lands and the
newest turn is one tap of the jump button away.

### B55. Inline pictures moved the transcript because the ratio prefetch never ran — **FIXED**

The transcript-wide image-ratio prefetch ran inside `LaunchedEffect(messages)` and
exited when `workspaceId` was still null. On a cold conversation open the
message list is published before the workspace id, so the prefetch was skipped
and never retried (the messages then did not change). Every inline picture
therefore rendered its one-line "missing" note and grew into a 420dp image when
its bitmap decoded; every row below moved, which reads as the scroll being
pulled around near replies with pictures. The prefetch is its own effect keyed
on `(workspaceId, messages)`, skips paths already measured, and logs
`image ratios msgs=… missing=… loaded=…`; the follow pull now logs
`scroll follow pull first=… total=…`, so a future report can be told apart from
layout movement in an uploaded log.

### B56. Choosing a console theme from Terminal recreated the navigation tree — **FIXED**

`ConsoleSchemeTheme` wrapped its content in `MaterialTheme` only when the chosen
palette carried its own ground, and Terminal carries none. Switching between
Terminal and a themed scheme therefore changed the composition structure under
the wrapper, so the whole subtree -- `InhumanRoot` and its navigation state --
was disposed and recreated. Tapping Terminal or Phosphor from the settings
palette row landed the user in a fresh conversation instead of recolouring the
screen. The wrapper now always emits one `MaterialTheme` (Terminal passes the
scheme through unchanged) and the system-bar effect is unconditional with a
themed guard inside, so changing a palette never changes the layout tree.

### B57. A picture whose header cannot be measured still moved the rows — **FIXED**

The ratio prefetch is best-effort: a conversation with 184 messages reported
`missing=37 loaded=33`, so four inline images never received a ratio. For those
the transcript showed a one-line missing note (or the renderer placeholder) and
the row grew into a picture when the bitmap decoded, moving every row below —
the jump that survived the prefetch fix. Both image paths now decide the height
before the bitmap exists: a measured ratio reserves the exact height, an
unmeasured one reserves a fixed 16:9 box and the picture is fitted inside it.
A fixed box is a visible placeholder while a picture is missing, which is
honest; a row that changes height under the reader is not. The prefetch log now
also reports `failed=` so an unreadable header is visible in an uploaded log.

### B58. Scrolling an old reply into view collapsed its tool sections — **FIXED**

`CollapsibleSection` treats `autoExpand = false` as an instruction to collapse:
the `LaunchedEffect(autoExpand)` writes `expanded = false`. Chat passed
`autoExpand = live == LiveAssistantSection.Tools` (and Reasoning) for every row,
so a historical turn received `false` on every composition. Scrolling such a
reply back into view therefore collapsed a tool block the reader had opened --
hundreds of pixels of `animateContentSize` height change under the finger. Root
row-height probes in 0.56.60 caught it as `row height id=… from=4774 to=5347`
(and back) while nothing was scrolling. Only the turn currently being produced
now receives the accordion policy (`liveTurn`); a historical row gets `null`,
which leaves the reader's own expanded state untouched. The probes stay one
release so a remaining report can still be named from a log.

### B59. A picture row changed height when its bitmap arrived — **FIXED**

Image rows reserved a height from the file header (`min(width / ratio, 420dp)`)
but drew the picture with `Modifier.fillMaxWidth().heightIn(max = 420.dp)`. That
layout takes the height from the painter's intrinsic size coerced by the cap,
not from the width and the ratio, so the reserved and drawn heights could
differ. During a scroll the row is re-mounted repeatedly; each mount showed the
reserved height first and the drawn height after the decode, and the difference
moved every row below — the pull a finger feels while still down. The 0.56.63
log fingerprint named it (`row height id=… img=3`), and the probe showed the
same 573px delta on several picture replies. Both image paths now draw inside a
box of the reserved height (`BoxWithConstraints` + `height(reserved)` +
`fillMaxSize`, `ContentScale.Fit`), so the placeholder and the picture are the
same size by construction.

### B60. A vision request ceiling is reasoning plus the answer — **FIXED**

`read_image` asked for 1,500 output tokens while inheriting the conversation
reasoning setting. Two calls returned 6,589 and 6,566 characters of reasoning
and no text at all, because thinking consumed the whole ceiling; the tool then
reported "the vision model returned no text" while the model had in fact worked
the whole time. The ceiling is now 8,192 with one retry at 16,384 used only
when the first answer is empty and reasoning reached `FinishReason.Length`. The
retry keeps the conversation thinking setting (an auxiliary request may not
choose its own "off", see `AuxiliaryReasoning`) and asks for a brief answer
instead. The PDF page reader already used 8,000 and the scene preview 16,384;
`read_image` was the outlier. `ImageLookCeilingTest` pins the headroom.

## C. Comments that contradict the code

By this repository's standard, the comment is the bug. These were all verified.
An entry leaves this table when the fix makes its comment true, rather than
staying as history.

| Comment | Reality |
| --- | --- |
| `WorkspaceTool.kt:68-70`: "the requested lines are over the ${ceiling}-byte read limit" | `out.length` counts UTF-16 characters, not bytes; a non-ASCII file can exceed a byte ceiling while passing this check. The streaming half of the old complaint — `readText()` before the slice — is fixed. |
| `SessionWorkspace.kt:151-153`: "anything behind a symlink is not charged to its quota" | Only symlinked *directories* are skipped; symlinked files are still counted (`:158-165`). |
| `SessionWorkspace.kt:20-22`: "[root] is never exposed" | `rootPath()` exposes it (`:175-184`) — deliberately, for `StatFs`, with the argument written out. |
| `SessionWorkspace.kt:26-33`: a symlink "can never be swapped in between the check and the open()" | The walk refuses to *traverse* links; nothing stops another same-UID writer creating one, and there is no re-check or `O_NOFOLLOW` at open. |
| `Tool.kt:81-82`: "Anything that writes, deletes or reaches outside the workspace should override this" | **No tool overrides `needsApproval` to return true**, `delete_file` included — it returns `false` (`FileTools.kt:355`). The advice is now historical: approval is decided by the user's configured rules, and `needsApproval` survives as an unused "must always ask" hook. |

---

## D. Traps in the build and the verification loop

1. **AGP 9 has built-in Kotlin.** No `kotlin-android` plugin, no kapt, and
   compiler options go in a top-level `kotlin { compilerOptions {} }` with
   `jvmTarget` deliberately unset. A comment is at `app/build.gradle:41-52` and
   the reason is in `README.md:109-133`.
2. **`compileSdk = 37` is required** by current AndroidX AAR metadata;
   `platforms;android-37.0` is not in a default SDK install. `targetSdk` is 36 on
   purpose.
3. **The Gradle wrapper points at a local `file:` distribution.** Regenerating it
   needs `tar -a -c -f` — `Compress-Archive` omits directory entries and the
   wrapper's unzip dies on the first file.
4. **`--rerun-tasks` matters.** With the build cache warm, a plain
   `test` / `testDebugUnitTest` can report `BUILD SUCCESSFUL` without compiling the file
   you changed. Check that the warning output is empty too.
5. **`xml` comments in `AndroidManifest.xml` cannot contain `--`.**
6. **Build scripts are Groovy, not Kotlin DSL.**
7. **Symlink tests are vacuous where symlinks cannot be created**
   (`SessionWorkspaceTest.kt:151-154`, `:165-167`), and the Windows drive-letter
   test is Windows-only green. There is no CI in this repository: run the
   Linux-only symlink tests and the Windows junction test locally, because each
   environment skips the other's case.
8. **Parse UI attributes, not quote characters.** uiautomator switches to single
   quotes when a value contains a double quote, which the delete dialog's title
   does. "The title did not change" was reported three times on the strength of a
   value that was never read (`tools/UiDump.psm1:1-17`).
9. **Remember `UiDump.psm1` with `Import-Module`**, not by dot-sourcing: dot
   sourcing runs it without putting its functions in the caller's scope.
10. **`adb shell input` is blocked on some OEM builds** (HyperOS), so a physical
    phone may be deployable and inspectable but not drivable.
11. **Screenshots cannot see inside a stream** — ~700ms per dump against a ~3.6s
    demo reply. Extract the invariant and test it instead.
12. **The `dsh_tablet` AVD does not start on this machine's current GPU setup**
    (2026-11-26): the emulator logs `Critical: Failed to load opengl32sw`,
    falls back to system OpenGL, and then opens a crash dialog, leaving a
    qemu process at ~176 MB with no adb device. `inhuman_phone` starts with
    `-gpu swiftshader_indirect -no-window`, which is what the tablet-ratio
    checks in `tools/verify-tablet-shell.ps1` now use on a resized phone AVD
    — `wm size 2560x1600` + `wm density 320` is 1280×800dp, the ratio
    [06-agent-loop-ui.md](06-agent-loop-ui.md) allows as a supplement, not the
    two-device-profile substitute.
13. **`adb shell input text` can stop landing while the UI still reports a
    focused field and a shown IME.** Seen on 2026-11-26 in the phone AVD after
    a long driven session: `dumpsys input_method` said `mInputShown=true`, the
    composer's `EditText` was `focused="true"`, and neither `input text` nor
    hardware keyevents changed its value — while the same command had worked
    earlier in the same session for the same app. Nothing in the app changed;
    a fresh emulator boot cleared it. When a drive stops typing mid-session,
    check the injection layer before reading the app's code (B41's composer
    check was blocked by exactly this).

### A33. `edit_audio` copies coded packets, so it reports where the cut landed

`edit_audio` writes a new file instead of modifying one, and it never re-encodes:
PCM WAV is spliced sample-exactly, everything else is a `MediaMuxer` stream copy.
Two things about that are load-bearing.

**A container cut cannot be sample-exact.** A coded frame is 20-32 ms (an AAC
frame at 48 kHz is 1024/48000 = 21.3 ms), so the tool snaps each boundary to a
packet and reports the applied spans and the largest error. Silently moving a
cut by one frame teaches the model the wrong thing about the file, and a "cut at
14.0 s" that is really 14.021 s is not a bug worth hiding.

**The next span must start after the last written packet, not after the span's
nominal end.** The first version advanced the output timeline by
`end - start` per span. The last packet written for a span starts *before* its
end, so the next span's first packet was rebased into the past -- and
`MPEG4Writer` answers a non-increasing timestamp by failing the whole audio
track (`writeSampleData` then throws, stop() returns -1007, and the file is
unusable). The fix is to rebase against the last packet actually written plus
one frame. `AudioRewriteAndroidTest` pins the MP4 and OGG paths on a device; a
JVM test cannot catch this because the failure lives in the platform muxer.

### A34. This Zipformer pack's `tokens` are vocabulary bytes, and its times come from endpoints

The offline recognizer is a streaming Zipformer CTC with a **byte-level BPE** vocabulary.
`sherpa-onnx`'s `OnlineRecognizerResult.tokens` for it is vocabulary syntax, not text: the
first transcript the app produced was a page of `ƌŊōƌĶŋ`, and it looked like an encoding
bug because it was one. `result.text` is correct. The two cannot be aligned by a fixed
mapping (the vocabulary symbols are not bytes with a constant offset, and a character can
span tokens), so the app does **not** use `tokens` at all: it feeds the engine one second
at a time, closes a segment when `isEndpoint` says speech paused, and uses that segment's
`result.text` with `SegmentSlicer` spreading its characters over the segment's duration.
Row times are approximate inside a segment; a cut is expected to snap out of the last
second with `audio_silences`. If a future pack has textual tokens, replacing the slicer
with per-token times is an improvement, not a bug fix.

Two smaller traps in the same path. The AAR (2.0.3) exposes **only** `AssetManager`
constructors, but its JNI has a private `newFromFile(config)`; `SherpaTranscriber` allocates
the recognizer without its constructor and hands in the pointer, so R8 must keep the
library whole (`app/proguard-rules.pro`) and an AAR upgrade must re-check that method
exists. And a pack is verified against hashes compiled into the app, never against the
manifest inside the zip: the zip comes from a manual download, so its own manifest proves
nothing.

### A35. A workspace switch tags the old rewind points, and moves four things in one order

`conversations.workspaceId` was written once at creation; the switch
(`ConversationRepository.switchWorkspace`) re-points it, and the order is the whole
safety property:

1. every turn already on disk is **tagged with the workspace being left** before the
   row moves. A checkpoint records paths inside its workspace and
   `SnapshotStore.restore` replaces the whole directory with it, so a point captured
   in another workspace must never be restorable here; the tag is what says so, and
   switching back makes the same points usable again. A turn written before the tag
   existed belongs to the workspace being left, so it is tagged here too, and a tag
   that cannot be written refuses the switch rather than leave an ambiguous turn;
2. the row moves next, so a delete that fails afterwards leaves a directory nothing
   points at (the sweep collects it) instead of a conversation pointing at a
   directory that is gone;
3. only then is the old temporary workspace promoted or deleted -- deleting it also
   deletes its tagged turns, which could never be used again;
4. snapshots from a workspace that still exists are kept. They are inert while the
   conversation is elsewhere (the rewind gate and `restore` itself compare the tag)
   and become rewind points again after switching back.

The rest of the contract, each of which a "simplification" would break: staged
attachments are cancelled **and their copies deleted** (dropping the chips alone
would leave pictures no message refers to in a workspace that stays), except when
the user chose **Keep** -- that answer asks to save the folder's contents, so the
copy stays as an ordinary file; `conversations.workspaceInstructions` is **kept for a conversation that
has had a turn** (the pinned block belongs to that transcript and its cache
prefix, so it keeps describing the old folder; reloading it is the chat menu's
separate action) and **dropped for one with no messages**, in the same UPDATE as
the pointer -- that is the only case where the block can only describe the folder
being left, and the first request then pins the new one; a scene has no switch
entry and no workspace surface; and a temporary workspace whose owner no longer
points at it counts as stale, which is how a half-done switch converges on the
next launch.

The tag rewrite flushed out a Windows trap in the same store: `writeAtomically`
used `File.renameTo`, which **fails when the target already exists** on Windows, so
a second write to the same path reported "could not create a rollback snapshot".
It now uses `Files.move(..., REPLACE_EXISTING, ATOMIC_MOVE)` with a plain-replace
fallback.

### A36. An untouched conversation deletes itself when it is left, with its empty temporary workspace

Creating a conversation opens it, and Back used to leave the row and its temporary
workspace behind: every "New conversation" that was closed without typing became a
blank row in the list and an empty directory on disk. `ChatViewModel.discardIfUntouched`
is now called from every path that really leaves the chat -- the screen's Back, the
system Back handler, opening another conversation, and a notification deep link --
and `ConversationRepository.deleteIfUntouched` decides. Four rules, each of which
an "obvious" simplification gets wrong:

- **No messages at all**, checked in the repository rather than from the caller's
  state. A view model that has just been left may not have loaded the transcript
  yet, and an empty in-memory list is not evidence of an empty row. The count is
  the only test there is: a conversation whose only turn was rewound to nothing
  also counts as untouched, and what that removes is an empty transcript.
- **A role-play scene is kept** even with no messages. A scene is created content
  (card, title, frozen persona) and may legitimately have no greeting row; it is
  not a blank conversation.
- **A temporary workspace with files is kept.** Files can be imported through the
  Files screen without a message being sent; an automatic delete is the one delete
  nobody confirms, and taking those files is the one irreversible outcome it must
  not produce. A permanent workspace is never deleted, so its files are safe and
  only the empty conversation row goes.
- **The caller's guards are part of the rule.** `isStreaming`, `isCompacting`, a
  non-empty queue and a non-empty composer draft all refuse the delete:
  `startSend` sets `isStreaming` before the user row is persisted, so without the
  first three Send-then-Back could delete a turn in flight, and the draft is
  memory-only (the composer has no stored copy), so deleting the row on the way
  out would throw away text the user typed without ever asking. The hook is the
  navigation action, never a composition `DisposableEffect`: leaving the
  composition is not the same as leaving the conversation -- a restored process
  rebuilds it, and the view model (and a running turn) must survive that. A
  rotation no longer disposes it at all (the manifest re-measures the
  composition, `B61`); the distinction still matters for every other way the
  composition can go away.

Deleting the conversation goes through the ordinary `delete`, so the files-before-rows
order, the permanent-workspace rule and the startup sweep all still apply.

### A38. A scene's stage is display configuration, and the page is not the window

`conversations.sceneJson` may carry a `stage` (mood, ground, texture, sheet,
density, header, title, panelPlacement, footer, ornament, accent, typeface,
kicker, panel) and `front` (place,
time, epigraph, attribution); `RoleplayStage` owns the vocabulary, the palettes
and the contrast floor, `RoleplayFront` owns the front matter's limits. These
rules keep it from becoming a second source of truth, and each is a failure the
code now prevents:

- **It never reaches the model.** `RoleplayPrompt.renderScene` renders the story
  fields only; a page change therefore cannot change a request or its cache
  prefix. Do not add the stage to the scene block "for completeness" -- that
  would turn a cosmetic choice into a cold request.
- **Tolerance points one way.** `RoleplayCodec` normalises a stored stage (an
  unknown mood from a newer release falls back to the default page), while
  `rp_validate` reports the unknown value for the author. Reading must never make
  a scene unopenable; authoring must never silently accept a typo.
- **Saving the story must not delete the page.** `SceneSettingsDialog` edits the
  story text, the whole page vocabulary (mood, texture, sheet, title, layout,
  ornament, accent, typeface, ground, density, header, footer), the status
  strip's values and the window mode; it
  carries every stage field it does not show over. Without that, opening the dialog
  and saving would silently drop a page designed elsewhere.
- **A ground or a texture cannot lower the contrast floor.** `stage.ground` and
  `stage.texture` use only the palette's `background` and `surface` -- the two
  colours `RoleplayStage.validate` measures text against -- with no alpha over
  text, no image and no third colour. A blend between two readable grounds is
  readable; a scrim or a new colour would break that proof, so do not add one
  without extending the validation. An accent may appear in a texture only in
  margins or frames no text crosses.
- **The page frame is not the window.** `sheet` moves the transcript's edge
  (`edge`/`page`/`panel`); the status surface, composer and app chrome stay
  outside it. `title` and `footer` change only the header and the running foot,
  never the body type. All are `sceneJson.stage` display fields and never reach
  `renderScene`.
- **The shelf and home spines are views, not a second store.** The scene picker's
  shelf is the third `ScenePickerLayout` over the same `SceneCard` list; the home
  Scenes row decodes at most four scene stages from the already-loaded
  `conversations.sceneJson`. Neither scans the workshop directory, writes a row,
  adds a tool or changes a grant. A cover with no stage is neutral on purpose: it
  must not promise a palette the scene does not have.
- **The dialog previews the page with the painter it will use.** `ScenePreviewCard`
  renders through `SceneTheme` / `ScenePageFrame` / `RoleplayText` /
  `SceneFooter` / `ScenePanelStrip`, and the
  proposal preview page paints the greeting with the same painter. If a preview
  ever grows its own layout, the user is approving a page they will not get.
- **Front matter is page furniture, not story text.** `scene.front` is rendered
  by `SceneFrontMatter` between the header and the transcript and is never
  rendered by `renderScene`; a scene with front matter but no stage still shows
  the header, because a furnished page names itself. The save carries `front`
  over like `state`/`opening`. Do not add a static cast list: `scene.state.people`
  already owns people and a duplicate would disagree with the HUD.
- **`rp_preview` paints the same surface and saves nothing.** The host renders
  `ScenePageSurface` offscreen three times (phone light, phone dark, tablet
  1280x800 in the device scheme; a one-pixel `ComposeView` in the activity's
  decor, drawn to a bitmap, then removed; longest side capped at 1600px), sends
  the three JPEGs in one message to the turn's vision model and returns its text.
  The images are request payload, not workspace files; the call spends one
  authoring request (the `trial_run` budget) and is absent -- not
  present-and-failing -- when the model cannot see images, demo mode is on, or
  the host has no renderer. Do not give it a second painter: a preview that does
  not match the conversation is worse than none.
- **The header and the status placement move real surfaces, not pictures.**
  `stage.header` changes what `SceneHeader` draws (editorial shows kicker/name/
  premise, plate centres them over a short accent rule, bare draws the name and
  a rule); `stage.panelPlacement` moves whatever status surface the scene shows
  (`SceneStateHud` or `ScenePanelStrip`) into the transcript under the header or
  keeps it above the composer -- never both. The proposal preview page uses the
  same `SceneHeader`, so a proposal cannot advertise a header the scene would not
  draw (`docs/07-gotchas.md` A42).
- **The override is scoped to the transcript and composer.** `SceneTheme` wraps
  those two subtrees only: the app bar, menus and dialogs keep the workbench
  scheme. A staged reply also drops its per-message eyebrow, because the scene
  header already names the single speaker -- and in a group scene the bubble
  names its own speaker; the transcript's chat grammar is not a page's.
- **The page's identity is the frozen name.** The header and the staged message
  label read `ChatUiState.roleplayName`, which comes from `rpSnapshotJson` --
  not the scene title, not the live assistant. A scene titled "The lamp is lit"
  still introduces "The Lamp Keeper"; a title is a label for the conversation
  list, and the chapter title belongs in the kicker. Falling back to the title is
  only for a scene that has not pinned a snapshot yet.
- **Panel values are scene content, and the strip is not a channel.** `panel` is
  the field order and `panelValues` is a short text per field; both live in the
  stage and are authored by the user or the workshop's proposal, never by the
  live model. The strip is app data like the header: it cannot be spoofed by a
  reply, and it is not updated at generation time. Keep it that way until the
  state-channel design in §C of the proposal exists; do not let a reply write
  panel values.
- **Stage mode must keep its exits.** `immersive` hides the app bar, so the page
  floats its own back control and the chat-menu control; the system back gesture
  also works. Removing either exit, or gating the menu behind a second tap, turns
  the feature into a trap. The stage remains display configuration: the system
  status bar and the composer behave as they do on any page.

Verified on 360x640, 360x640 at 1.5x font and 1280x800, light and dark; the
2026-12-01 `ground`/`density` axes and the dialog preview were verified on
393x851 (1080x2340 @440), the same phone at 1.5x font, and 1280x800, light and
dark; the front matter, the `plate` header and the header-placed status surface
were verified on 393x851 dark; the offscreen render is pinned by
`ScenePageRenderHostTest` (light and dark pages from a live activity, capped at
1600px).
`RoleplayStageTest` pins the vocabulary, the contrast floor and the tolerant
normalisation; `RoleplayFrontTest` pins the front matter; `SceneSkinTest` pins
the scheme selection, the accent override, the ground/density mapping and the
spacing order; `RoleplayPreviewToolTest` pins the preview's render-then-spend
order and its strict vocabulary.

### A39. Leaving a conversation is one press, and the home's two authoring rows are doors

The home screen keeps **Scenes** and **Workshop** as persistent rows above the
conversation record: scenes are conversations with a frozen persona and cannot be
found in a mixed list by scrolling, and the workshop is where the agent prepares
the cards and pages those scenes use. Each row's body opens its destination
(scene filter / workshop hub), and its trailing action starts the thing in one
tap (`New` opens the new-scene card wall; `New chat` creates a workshop
conversation and opens it). Both were reachable before, but only through the
Create sheet or a second screen, and the entry the user wanted most often was
the last thing they could see.

**Back from any conversation returns Home, in one press.** The previous stack
unwound conversation → workspace detail → Workspaces list → Home, so a scene or
a workshop chat cost three presses to leave. The screen a conversation was
opened from is an entry, not a step in a task; `chatOriginWorkspaceId` and its
origin chaining were removed with that rule. Do not reintroduce origin tracking
to make Back retrace: the workspace and workshop hubs are re-enterable, and the
cost of the extra hop is paid on every exit, while the benefit is skipping one
tap only when the user wanted the hub.

The scene filter is a view over the same list, not a second list: search,
selection and deletion keep operating on what is shown, and the row says how many
scenes exist even while the filter is off. Scene rows carry a scene badge so a
scene is recognisable before it is opened.

### A40. The status strip is updated by a protocol line, and that line is not story

When the scene page has a status strip, `RoleplayPrompt.stateInstruction` tells
the model to end a reply with one line such as
`@@state time=02:20; place=旧宅门廊`. Five rules keep this from becoming a second
transcript or a broken format:

- **The line is machine data.** `SceneStateTrailer` removes it (and a partial
  marker while the reply streams) before `RoleplayText` parses; copy, TTS and the
  Markdown export remove it too. The stored message keeps it unchanged -- rewriting
  the row would erase the model's own record of the state, which is exactly what
  the next turn reads back for continuity.
- **Only fields already on the strip can be merged.** The model cannot add a row
  the author did not choose, and a scene without a strip gets no instruction at
  all. Unknown ids, missing `=`, blank or over-long values drop only that pair; an
  unparseable line is "no update this turn", never a failed reply.
- **The update runs after the row is stored, through the unguarded scene write.**
  `applySceneStateFromReply` calls `storeScene`, not `setScene` (which refuses
  while streaming). It must not bump `updatedAt`, touch the transcript or change
  the request: the stage is never rendered by `renderScene`, so a strip update is
  not a cold request.
- **The prompt and the parser share one constant.** `RoleplayPrompt.STATE_TRAILER`
  is what the instruction prints and what the parser looks for. Rename one side
  only and the strip silently stops updating while the protocol line leaks into
  the story.
- **The line stays in the assistant history sent to the provider.** It is how the
  model knows the current values; do not strip it from requests. Conversely, a
  user's manual edit in Scene settings is not fed back to the model in this
  version -- the model only learns it if it writes the values again.

### A41. The typed status document is display data with two hidden passes, and nothing may block the turn

`sceneJson.state` (`SceneState`) is richer than A40's strip: typed scene fields,
people with stable ids/aliases/presence/hidden fields, and pins. The rules that
keep it from becoming a second prompt, a second turn loop or a broken page:

- **It is display/context data, never story text.** `RoleplayPrompt.renderScene`
  does not render it; the narrator receives at most a compact wire-only note
  (`RoleplayState.hotNote` plus `recallNote` for GM-recalled people) appended to
  the newest user message. The block is labelled app data, is not stored and is
  not part of the system message, so a state change cannot move the cache
  prefix. Never inject the document into the system prompt "for continuity".
- **Closed kinds, authored vocabulary, app rendering.** `text/number/enum/
  boolean/list` and the caps in `RoleplayStateLimits` (scene fields, people,
  fields per person, pins, list items and enum suggestions; the current numbers
  live there, not here). The app draws the HUD, status page and proposal
  preview. A stored unknown kind is dropped on read; `rp_validate` reports it.
  Do not let a model or a user invent a widget/HTML skin.
- **An enum's options are suggestions, not a gate.** `StateField.option` accepts
  any short value (`RoleplayStateLimits.OPTION_MAX`); `normalize`, the state
  pass's `applyUpdates` and the user paths keep a value the author did not list,
  and an authored `option` outside `options` is not an error. The suggestions
  give the field its quick picks and shape the state pass's hint ("suggested:
  ...; a new short value is accepted"). The app paints a story-coined value as an
  outlined tag instead of a filled one. Do not reintroduce a membership check:
  it silently emptied exactly the state changes a story needs (new moods,
  invented titles), and `rp_validate` now reports enum suggestions only by
  count/length. Omitting options entirely is a warning, not a blocker.
- **Values have exactly two writers.** The post-turn state pass (a hidden
  completion that returns a JSON diff, merged by `applyUpdates`) and the user's
  eventual status-page edits. The narrator does not call tools and does not
  write `@@state` for a new-style document; A40's line remains the legacy strip
  path only.
- **The state pass is also the recommended-reply channel, and it adds no
  request.** The same hidden completion that reads the finished reply returns
  `{"updates":{...},"suggestions":[...]}`: up to three short player-voice lines
  (actions or quoted speech) shown as chips on the reply. They run through
  `Advice.sanitize` (the one sanitiser, shared with `suggest_replies`: bullets
  and numbering stripped, at most three, 80 characters each). They are
  **transient** `ChatMessageUi.suggestions` -- not stored, not in the request,
  not a grant -- and a tap only fills the composer through `useSuggestion`; it
  never sends. They are attached to the reply they were written for until a
  newer **finished** reply supersedes them; a later user message or a reply still
  streaming does not drop them, so a pass that lands after the next send still
  shows its lines (the earlier tail-only rule lost them in fast conversations).
  The pass runs for every scene, not only one with a status document: the
  suggestions are the recommendation channel, and a scene without a document
  simply returns no updates. Starting a new pass cancels the previous one
  instead of skipping, so every completed turn gets its own pass. Do
  not add a second recommendation request for scenes, and do not let the pass
  turn suggestions into narrator prose: they are the player's possible next
  move, not the story's next page. Malformed suggestions must not stop the
  updates from applying (the two halves parse independently).
- **Both passes fail safe.** A failed/slow/malformed GM recall is an empty
  list; a failed state pass leaves the last document standing. Nothing about
  either pass may fail, delay or abort the narrator turn: the GM pass has a 4 s
  timeout and the state pass runs after the turn gate is released, one per
  conversation, merging onto the latest document.
- **A scene hides reasoning and tool rows by default.** `ChatScreen` passes
  `hideInternals = roleplayActive && !showRoleplayInternals`; the chat menu's
  **Show thinking and tools** row flips it. The flag is memory-only. A scene's
  status page/HUD is the intended way to see the outcome, not the tool rows.
- **The scene-settings save must carry `state` over.** It edits story text and
  stage, not the status document; dropping it on save silently deletes the HUD
  and the pins (the same failure A38 records for `stage`).
- **State snapshots follow the row, not the conversation.** The whole document
  still lives in `sceneJson.state` as the current copy, but every turn's user row
  snapshots it *before* the turn and the assistant row snapshots it after the
  state pass (`messages.rpStateJson`, schema v33). `rollbackTo` restores the
  target user row's snapshot and `selectBranch` restores the active path's newest
  one; without both, a rewind or a branch switch leaves the page describing a
  turn that is no longer on screen. A missing snapshot means "no state recorded",
  which is different from an empty document -- do not decode `""` as a state.
- **The status page is read-only and window-shaped.** `SceneStatusPage` opens
  full-screen on a phone and as a right pane on a wide window (62% of the width,
  capped at 640dp); both forms read the same document through the same
  `StatusFieldRow`, so a field cannot look different in the two. Inside the pane,
  scene fields and people split into two columns once the content measure reaches
  560dp. People are grouped present-first, a pinned field carries an accent dot,
  number fields get a bar, enum fields a tag (outlined for a story-coined value),
  lists chips, and hidden fields a folded private section at both levels. The HUD
  is `RoleplayState.hud` -> `SceneStateHud`, so the glance and the page cannot
  disagree about pins or presence. It opens from the HUD (the strip is tappable
  and prints a **Status ›** door) or the chat menu's **状态页** row, and it is a
  reader, not a writer: editing and locking are a later phase. Values are the
  state pass's output; do not add a second painter for the same field kinds.
- **The page walks the per-row snapshots as a timeline.** `SceneStateTimeline`
  builds the stops from `messages.rpStateJson`: **Start** from the first
  turn-root user row (the pre-turn document), one **AfterTurn** stop per
  completed turn from its reply row (fallback: the next turn's pre-turn row,
  then the carried-forward document; a turn with no document anywhere is
  skipped, an unfinished turn is not a stop), and a live **Current** entry merged
  into the last snapshot when the documents are equal. `changedPaths` are
  computed on **normalized** documents (`scene.<id>`, `people.<id>.<fieldId>`,
  `people.<id>.present`, including hidden flips and added/removed people), not
  raw JSON, so reorder/option-list edits are not "changed". Jumping only sets
  `ChatScreen`'s `jumpToMessageId`; the page itself writes nothing and issues no
  request. Do not make the timeline read the live scene for every stop or write
  a snapshot back.

### A42. A scene proposal must preview the scene it will create, not a thumbnail of it

`rp_create_scene` returns a proposal, not a scene, and a thumbnail shows maybe a
tenth of what the user is approving: the stage header and one line of premise. The
status document, the card's voice and the story settings were invisible unless the
user opened the transcript's raw tool result. `SceneProposalPreviewPage` (opened
from the card's **预览** row) is the fix and the rule:

- It renders the page exactly as the created scene will: stage header, greeting
  and the conversation page's own `SceneStateHud`, so the preview cannot promise
  a HUD the created scene would not paint.
- The status document goes through `SceneStatusColumn`, the same composable the
  status page uses, so the proposal cannot describe a field the scene does not
  draw; a blank document says so instead of showing an empty section.
- Story and card text are shown in full, every blank field named as *not set* --
  "the agent left narration format empty" is a decision, not a gap.
- It is **read-only**. Create is still the ordinary creation path; the preview
  never writes a row or a file, and an ignored proposal still leaves no trace.
- Window rule: full screen on a phone, capped right pane on a wide window.
- If a new field kind or setting is added to scene creation, add it here in the
  same commit: a proposal that hides a setting is the user approving something
  they did not see.

### A43. The opening questionnaire is asked once, blocks Begin, and is consumed on submit

`sceneJson.opening` (`SceneOpening`) is the one structured input at scene start:
who the player is, which road they take. It is display/context data and is never
rendered by `RoleplayPrompt`; answers reach the narrator through `userPersona`
and the wire-only state note. Rules:

- **The app draws it, the author names the questions.** Closed kinds (text /
  choice / boolean) and limits in `RoleplayOpeningLimits`; unknown kinds are
  dropped on read and reported by `rp_validate`. Never hand the agent HTML or a
  free-form layout.
- **Targets must exist.** `userPersona` appends `label：answer` lines to the
  player's persona; `scene.<field>` / `people.<id>.<field>` go through
  `RoleplayState.applyUpdates` and must be fields the STATE object defines.
  `rp_validate` is the authority; a target the page does not draw is a bug.
- **Required gates Begin.** `SceneOpeningSheet` disables **Begin** until
  `RoleplayOpening.requiredSatisfied`; the view model repeats the check because
  it is the only writer. All-optional forms also offer **Skip**.
- **Submitting consumes the opening.** `submitSceneOpening` applies the answers
  and clears `opening`, so a reopened scene (or a scene-settings save) never asks
  again. Skipping consumes it too: "begin without answering" must not re-prompt.
- **Scene settings must carry `opening` over**, like `state`/`stage`; deleting it
  on an unrelated save would silently drop the questionnaire.
- The proposal's **预览** shows the same questions before Create, so approving
  the proposal means approving the form the user will be asked.

### A44. The rehearsal player is a subagent with one staging tool, and its transcript is not a message row

`rp_rehearse` (`docs/proposals/rp-rehearsal-subagent.md`) is the first
subagent-shaped runtime in the app, and it is deliberately a narrow one: the
workshop helper runs a **child player** whose only tool is `speak`; each `speak`
makes the host run one real character completion with the same
`RoleplayPrompt.systemSections` projection a created scene sends. The player
reads each reply as a tool result and decides the next line. Rules:

- **Q4 shape: one, serial, non-recursive.** One child run per tool call, inside
  the ordinary serial tool loop; the child's tool set is constructed by the host
  and contains exactly `speak` -- never the parent's tools, never a `subagent`
  name, and no depth argument. Do not attach the parent's tool list "for
  convenience": the child is not a second conversation.
- **Budget counts requests, not rounds.** Both the player's request and the
  character's request call `takeBudget()` before they are made; a failed request
  still counts and a malformed call spends nothing. A three-round run is
  six or seven requests. The grant is whatever the user chose in the consent
  dialogue (A37: 24, 100, or no limit), and the dialogue names that choice, so a
  second number here could only lie about the spend. An uncapped grant passes
  through `takeBudget()` unchanged, so the run still stops at its own round cap,
  never at a missing budget.
- **The child transcript never reaches `messages`.** Only the outer tool result
  is persisted. Writing the child's assistant/tool rows would create tool calls
  the parent model never made and would grow every later request (`A4`/`A7`
  class of wire bug). Within the child's in-memory history, opaque provider
  state travels with the turn it belongs to -- Gemini's per-call signature,
  OpenAI Responses' `fc_...` item id and its reasoning items -- because the
  next child request replays them and those providers reject a tool turn
  without them. The character side has no tools, so it needs none of this.
- **The character wire is the real projection.** System = assistant prompt +
  `RoleplayPrompt.systemSections`; a greeting is the stored assistant turn and
  the wire-only `KICKOFF` comes first; `tools = emptyList()`; thinking off;
  temperature/topP/maxTokens from the card. The result explicitly lists what a
  real turn adds that this does not: continuous brief/recall, GM and state
  passes, workspace `AGENTS.md`, the opening questionnaire, and the stage (never
  in the prompt anyway). Do not include them silently and do not let the result
  claim the rehearsal proved quality.
- **The numbers are constants and must match the tool description:** three
  rounds, 400-character player line, 1,200-character goal, 512 child output
  tokens, five-minute total timeout. A run past the timeout returns the
  transcript so far; it never retries the whole rehearsal.
- **The models are the user's:** the player always uses this conversation's
  model; the character uses the rehearsal list/inherit rule from `trial_run`
  (`chooseRehearsalModel`). The child cannot add a model.
- **Demo mode does not register it.** `DemoProvider` has no player script, so
  the tool is absent rather than present-and-failing; the prompt trial remains
  the demo's rehearsal path.
- **Evidence:** the parent receives the transcript (first-hand) and the child's
  closing observation, which is labelled a model observation and is not
  evidence. The child may be the same model as the character; the value is the
  isolated player context, not a better judge.

### A45. A shared conversation is information the user handed over, not capability

`read_conversation` is the workshop helper behind "let the agent look at my RP
session" (`docs/proposals/conversation-references.md`). The user picks
conversations and turn windows in the workshop sheet; the helper reads them.
It adds no network, file, write or approval path -- the only egress is the
selected text travelling with the workshop conversation's existing provider
request, disclosed in the sheet. Rules:

- **The set is one workshop row, written only by the sheet.**
  `workspaces.readableConversationsJson` (schema v34) is workshop-level: every
  non-scene workshop conversation sees the same list. Empty means nothing is
  shared and the helper is **not built at all** -- absent, not
  present-and-failing. No tool, proposal or message can add an entry; a change
  applies to the next turn because the host builds the tool from the row.
- **Read only what was shared, on the active branch.** The tool accepts only
  ids from the list. An unshared id is refused without naming any other
  conversation or title; a requested range outside the window the user chose is
  refused rather than clamped; a deleted conversation reports that it no longer
  exists. `list` returns only the shared ids, titles and windows.
- **The content is the story, not the machinery.** Player and narrator text
  with per-turn numbering; a scene additionally gets the **frozen**
  `rpSnapshotJson` and `sceneJson` (status document and display-only stage
  included, both labelled data). Reasoning, tool calls, tool results,
  attachments and error rows are excluded; the stored `@@state` protocol line
  is stripped from a narrator reply (the status document already carries it).
  Title/message order follows the active branch, so a rewound-away branch is
  never read.
- **A read is turn-bounded and capped.** Per message 2,000 characters; per
  transcript 10,000; per tool result 14,000; a truncated read names the next
  `from_turn`, and the model may continue inside the same window but not
  outside it. The full text goes in `content` for this turn only; the
  transcript keeps one `persistedContent` line (`recall`'s shape), so a shared
  conversation is not re-sent on every later request.
- **The range is data, not a promise of freshness.** Sharing stores turn
  numbers, so a later Rewind can make the active branch shorter than the window;
  the result says so and the model must not invent the missing turns. Re-share
  to change the window.
- **Not a catalogue tool.** Host-appended only in a non-scene workshop
  conversation, `mutates = false`, no approval, absent from every picker,
  approval table and gap report. Do not add URL import, a general conversation
  browser, transitive reads (A shared with the workshop does not let A read
  anything), or a write-back path.
- **Diagnostics record shape only**: short id, turns, characters, material yes/
  no -- never the transcript, titles or the share list.

### A46. A scene's Rewind is row-and-status only, and forking copies the active branch

Binding every scene to the permanent workshop re-armed the older shared-workspace
gate: `sharedWorkspace = workspace.isPermanent && workspaceConversationCount > 1`
had been written to protect **file** rollback, because restoring a checkpoint
replaces the whole workspace tree. A scene is created with the explicit empty
tool list (`ToolsColumn.NONE`), so no turn of it can call a mutating tool and no
checkpoint is ever captured for it; its Rewind is "delete the turn's rows and
restore the status snapshot". `sceneCannotTouchWorkspace` (scene + decoded empty
tool list) is subtracted from **both** computations -- `reload()` and
`refreshTurnMeta()` -- and `rollbackTo` already skips the restore when the turn
is neither mutated nor checkpointed. Do not drop that predicate: without it every
scene under the workshop loses Rewind again. A scene the user gave tools keeps
the conservative refusal. Do not "fix" this by copying the workshop tree per
scene turn -- the gate exists so a restore cannot clobber another conversation's
files.

Fork is the other half: `ConversationRepository.forkConversation` copies the
active path only, with new ids and a rebuilt parent chain, and copies the frozen
persona, scene/status, model settings, pinned `AGENTS.md` and every message
content field (reasoning, signatures, provider state, tool calls/results,
changed-file lists, per-row `rpStateJson`, attachments). It re-reads the source
row so a pin written from another screen is copied, not the caller's stale copy.
It does **not** copy abandoned branches, consent flags, trial budget, usage or
the compaction summary, and it shares a permanent workspace but never copies
workspace files; a scene whose source still owns a temporary workspace gets a
new temporary one. Copying message ids or branch pointers would make two
conversations address the same rows -- new ids and `selectedChildId = null` are
load-bearing.

### A47. Player input marks are ordinary text, and unmarked input is a stated default

The scene composer stays plain text; selecting a span shows **台词/动作/剧情/清除**
chips that wrap it in `「…」`/`（…）`/`【导演：…】` (a toggle that unwraps rather
than double-wraps; edge whitespace stays outside). The row lives **below** the
field: Android's selection toolbar floats above the selection, and the first
build put the chips there and both rows overlapped on a device. The marks are characters in
the stored row -- they are not parsed, not stripped and not a second request
field, so copy/export/search/rewind see exactly what was typed, and the user can
delete a wrapper by hand. What makes them mean anything is the static
`RoleplayPrompt.PLAYER_INPUT_CONVENTIONS` section in `systemSections`: it is
included in both the real scene request and `rp_rehearse`'s character side, and
it states the unmarked case too ("ordinary input") so the model does not guess
that an unmarked message is a director note. Keep it static (a per-turn or
per-message convention note would move the cache prefix) and keep the composer's
public contract a `String`: the local `TextFieldValue` exists only to know the
selection.

### A48. Tool arguments are read through one normaliser, and a wrapped call is named as wrapped

A call's arguments are a JSON object the model wrote; three other shapes arrive
with it. Measured in one 260k-token workshop conversation: **fourteen** calls
sent `{"arguments":"{…}"}` (`write_file` 9, `rp_create_scene` 3, `rp_validate`
2), **seven** sent `card` as a JSON string, **two** stopped mid-object. Every one
of the first group was answered `missing required string argument 'path'` -- a
field the call did contain, one layer down -- and the agent concluded that an
app update had stopped reading arguments. It had not:
`DeepSeekStreamDecoder` passes `function.arguments` fragments through verbatim
and `ChatEngine` only concatenates them, so the stored row is exactly what the
provider sent. The same tool with the same two-byte payload succeeded three
seconds after it failed; a parser defect does not alternate.

So the reading is one function, in the places that judge a call:

- `ToolCallArguments.parse` -- the arguments text to an object, decoding a
  whole-document-as-a-string once. A truncated document keeps the provider's own
  parse failure (offset and input included), because that is the useful part.
- `ToolCallArguments.normalize` -- the **default** `Tool.normalize`, not SSH's
  private copy: a single-key `arguments` string holding a JSON object is
  unwrapped, up to two envelopes. Narrow on purpose -- one key, one string,
  decodes to an object -- so a tool with a real `arguments` parameter is never
  rewritten by name. "Decodes to an object" includes the **double-encoded**
  form: a value that is not JSON as written but is, once the string literal is
  unescaped one more time. Measured on 2026-12-02 in a 956 KB workshop export:
  the model lost count while writing a large JSON document inside a string
  (`{"arguments":"{\\\"path\\\":\\\"rp/x\\\"}"}`) and reused the shape for
  **nineteen** calls; 18 decoded at that second level and would have been
  refused for nothing, 1 was internally inconsistent and stays refused.
  `objectIn` is that one reading, and it never runs a call whose content does not
  decode at some level -- repairing inconsistent escaping would mean choosing
  what the model meant.
- `ToolCallArguments.envelopeProblem` -- read **after** normalising: an envelope
  that did not decode at either level is refused with "the arguments came wrapped
  in a string field named `arguments`" by both the gate and the engine. The gate
  answers first, so the refusal the model reads does not depend on which layer
  replied.
- `objectArgument` (app) decodes a string that holds an object, and still
  refuses a number, boolean or array. A string is not a different value, it is
  the same value one encode deeper; refusing it ended whole authoring turns on
  calls whose content was complete. `rp_create_scene`, `rp_rehearse`, the
  configuration proposals and `rp_preview`'s `stage`/`front` all read through it,
  and it calls `ToolCallArguments.objectIn` rather than keeping its own copy, so
  a nested `card` gets the same two-level reading the envelope does.

A repaired call is not silent: the gate logs `arguments normalised` to
diagnostics (tool name only, never the payload). Do not move the unwrap back
into individual tools and do not add a copy for a new one -- `SshArguments` keeps
only the `hostname` alias on top of the shared rule, which is what B14's fix
was for.

Not repaired, deliberately: a truncated call. There is nothing to decode, the
provider's message is the accurate one, and the model has to resend. The same
goes for a document whose escaping is inconsistent in the middle (one of the
nineteen above): it is refused with the envelope sentence, not patched, because
a patch would be the app inventing the missing level.
`ToolCallArgumentsTest` pins the shapes, the double-encoded level, the narrow
rule, and that an undecodable envelope is refused without running, two
`ChatEngineTest` cases pin that a tool with no `normalize` override still gets the
unwrap and that an undecodable envelope is refused as wrapped without running,
and `RoleplaySceneProposalToolTest` / `RoleplayPreviewToolTest` pin the stringified
object reaching the proposal and the renderer.

### A49. "Generating" is process memory and "unread" is a row; one rule decides what the list shows

The home row's two extra questions look alike and must not share a store:

- **Is something running now?** Only the process can answer. The registry is
  `TurnNotifications` -- the same map the foreground service renders -- exposed
  as the `running` `StateFlow` and collected by `ConversationsViewModel`. A
  persisted "running" flag would spin forever after a process death, and a
  second copy of the flag (in the list, or in each chat view model) is how the
  row and the notification start disagreeing. Do not derive it from
  `isStreaming` in the list's own state.
- **Did a reply arrive unseen?** Only the row can answer, because it must
  survive a restart: `conversations.unreadState` (`ready` / `failed`). It is
  written at the **turn's end**, with the visibility the chat view model already
  keeps for continuous-session maintenance (`chatVisible`, set by the screen's
  `LifecycleResumeEffect`), and cleared by `onChatVisible`.

Three things about the write are load-bearing:

1. **The edge is `wasRunning && !streaming`.** A new `ChatViewModel` publishes an
   idle status immediately; without the guard, merely opening a conversation
   would mark it unread. The guard is in the status collector, not in the
   notification layer, because that is where the transition is known.
2. **Visibility is read on the main thread at the edge.** `onChatVisible` and
   `onChatHidden` are main-thread events too; reading `chatVisible` later inside
   the launched coroutine could describe a screen the turn did not end under.
3. **`markReplySeen` reads before it writes.** Room's invalidation trigger
   fires on a row UPDATE even when the new value equals the old one, so an
   unconditional "seen" write would re-query the whole home list every time a
   chat is opened. Neither the seen nor the unread write
   touches `updatedAt`: opening a reply is not activity, and a timestamp bump
   would move the row the user just left to the top.

The same edge dismisses the completion notification
(`TurnNotifications.dismissCompletion`), so the shade and the row cannot stay
out of step; `ConversationsViewModel` also dismisses it when the conversation is
deleted, because a notice that opens nothing is a dead end. The state rule
itself is `ConversationSignal.of` and it is pure on purpose: the row, its
accessibility description and the notification name the same fact, and a device
screenshot can only sample one of them.

### A50. An auxiliary request inherits the conversation's reasoning; a private "thinking off" eats the ceiling

`rp_preview` painted three pages, spent one authorized request, and reported
"[the model returned no description]". Nothing had failed: three JPEGs had been
rendered, the request had gone out, the stream had ended cleanly. The cause was
one line -- `thinking = false` -- that the provider never received.

The OpenAI-compatible adapter sends `thinking` **only** in `deepseek` mode
(`DeepSeekRequest.kt`). The conversation ran on OpenCode Go, whose model id
`deepseek-v4.1-flash` appears nowhere in DeepSeek's own `/models`; that mode
carries `reasoning_effort` and `reasoning_content`, and the flag is dropped. The
model did what it does by default -- it reasoned -- and with `maxTokens = 700`
the reasoning was the entire answer.

Measured against the live API with the same three-image payload, system prompt
and ceiling: `thinking` omitted (what an OpenCode profile sends) gave
`finish_reason=length`, 700 completion tokens of which **700 were reasoning**
and **0 characters** of text; `thinking: disabled` gave `stop`, 265 tokens and
1275 characters. The first row is the report.

Three rules follow, and the summary pass had already learned the first one (it
follows the conversation's settings today, in the brief and compaction
requests):

1. **Auxiliary requests take the conversation's settings.**
   `AuxiliaryReasoning` (`app/.../ui/chat/AuxiliaryRequest.kt`) is the one
   carrier of `thinking` + effort, applied with `applyTo`. `rp_preview`,
   `trial_run`, `suggest_replies`, `read_pdf_vision` and the rehearsal's
   character turn use it. The rehearsal's **player** is the one deliberate
   exception -- it is a simulator, not the character being rehearsed -- and its
   ceiling, not the flag, carries a provider that reasons anyway.
2. **A ceiling is headroom, not a length.** All of them were sized beside the
   false flag: 700 for the page preview, 300 for the suggestion chips, 512 for
   the rehearsal player. They became 4,000 / 1,200 / 1,500, and `read_pdf_vision`
   doubled to 8,000, because a page plus reasoning is not a page. The page
   preview's 4,000 then failed the same way one effort level up: the 2026-12-02
   log records `text=0chars reasoning=16415 finish=Length tokens=2643/4000` on a
   conversation running at `effort = max`, so it is now **16,384**, the number
   the summary pass already settled on for a model that thinks first. Size a
   ceiling for the settings the request actually carries, not for the output it
   is expected to write.
3. **A blank answer must say why.** `AuxiliaryAnswer.whyEmpty` names the cause
   ("the model wrote N characters of reasoning and no text before the
   4000-token output ceiling"), and `rp_preview` returns it as an **error** with
   "do not call rp_preview again with the same page": the old
   ok-with-a-parenthetical taught the agent to shrug at the user. The placeholder
   `[the model returned no description]` is gone.

The evidence that did not exist is now written per request by
`collectAuxiliary`: `auxiliary text=…chars reasoning=… finish=… tokens=…/…
thinking=… effort=…`. The provider's own `stream end` line counts bytes and
chunks, and the transcript keeps only the sentence the tool wrote; between the
two, "thought until the ceiling" and "said nothing" were indistinguishable in
every artifact a bug report can carry -- which is why the first report could
only say the vision model "returned nothing".

`RoleplayPreviewToolTest` pins the request's settings and the error text;
`TrialRunToolTest` pins the honest empty reply; `RoleplayRehearsalToolTest`
pins the character/player split. The two scene passes (`textPass`, the GM recall
and the status recorder) keep their private `thinking = false` **on purpose**:
they are latency-capped at 4 s and 20 s and fail safe, so a model that reasons
there times out into the fallback rather than into a wrong answer.

### A51. A tool call had no diagnostic line, and `docs/10` said it did

`docs/10-diagnostics.md` listed a Tools row -- "run (name, normalised path,
argument bytes), done (ok, result bytes, duration), error text" -- and nothing
wrote it. The 2026-12-02 reports show both halves: 413 KB and 956 KB of logs
contain **no `I/tool` line at all**, across six successful `rp_validate` calls
in one conversation and five refused ones in another. What the log could say
about a turn was `engine round=2 provider=… history=229 tools=56`; what it could
not say was which of those 56 tools ran, in what order, whether each one
succeeded, or how long it took. Reconstructing the double-encoded arguments
needed the whole conversation export -- and the argument *shape* is exactly what
a `tool` line could have carried without any content.

Three things were wrong, and they are fixed together:

1. **The host logged only its own refusals.** `ChatViewModel`'s gate wrote one
   line for a wrapped envelope and nothing for a call that ran, so the record
   was a list of oddities rather than a list of calls.
2. **The engine logged nothing.** `ChatEngine` had no `Diag` import at all; the
   `:core:engine` module did not depend on `:core:common`.
3. **The doc was the promise, the code was not.** Nobody noticed because a
   missing line looks like a quiet turn.

Now `ChatEngine.execute` writes **one line per call**, after it returns, so
every branch is covered -- unknown tool, host refusal, unparsable arguments,
executed, thrown:

```
I/tool done name=write_file ok=true ms=14 exec=12 args=59 bytes=12 stop=false
W/tool done name=rp_validate ok=false ms=1 args=44 bytes=112 stop=false msg=invalid tool arguments: …
```

`args=` is the argument text's length (a call, or a document?), `bytes=` the
result's, `ms=` the whole call including the approval dialogue while `exec=` is
the tool's own time (absent when no tool body ran), `stop=` whether the turn
ended after it, `declined=true` when the user refused, `unwrapped=true` when the
arguments arrived wrapped and were peeled (A48), and `msg=` the failure's own
sentence, capped at 160 characters. A call
the loop never ran says so instead: `skipped name=… reason=call-limit|turn-stopped`.
The gate's own envelope line is **gone** on purpose: two lines for one call makes
a count ambiguous, and the carriage of the message into the transcript is the
same either way. Do not add a second per-call line anywhere -- "how many tool
calls" has to be "how many lines".

Two smaller gaps went with it, both visible in the same reports:

- **The UI line was localized.** `section '思考' autoExpand=false` on one device
  and `section 'Thinking'` on the next cannot be grepped together. The section
  now logs a stable name (`reasoning`, `tools`) passed by its caller, never the
  translated summary.
- **Timestamps had no zone.** Every line is local time with no offset, and both
  uploaded logs started with a start line that did not say which zone it was.
  The start line now ends `zone=Asia/Shanghai offset=+08:00`, and the upload
  appends one trailing line saying what the file is: build, zone, line count,
  and the span it covers. That footer is the only part of the uploaded body the
  device's own file does not contain (`docs/10-diagnostics.md`).

`ChatEngineTest` pins both shapes: a turn that runs two tools writes two `done`
lines with `ok=true`, and a refusal writes one `done … declined=true msg=…` plus
one `skipped … reason=turn-stopped`.

### A52. A timed run reuses the turn loop; it must not become a second one

`scheduled_tasks` stores only *when* and *what to say*. The assistant, model
and tool list stay on the conversation, and `ScheduledTaskWorker` builds the
same `ChatViewModel` through `ChatWiring.chatViewModel` with
`unattended = true`. The consequences are load-bearing:

- **No second loop.** Do not add a worker-local request builder, approval
  policy or tool set. `ChatViewModel.runScheduledTurn` is `startSend` plus
  `join(streamJob)` -- the screen's own path, including snapshots, compaction
  and error rows.
- **No one can answer.** In an unattended turn the approval gate and the
  SSH/download/local-fetch/trial consent gates refuse immediately
  (`UNATTENDED_MARKER`) instead of publishing a dialog and waiting ten
  minutes. The refusal records `unattendedRefusal`, so the run is reported
  **failed**, not "finished with an empty answer". A screen's Run now sets the
  same per-turn flag (`unattendedTurn`), never the host's.
- **No automatic retry.** The worker always returns success. A non-zero
  `attemptAt` means the previous process died inside the turn; the next
  occurrence reports it once and does not start a second paid turn. Do not
  "fix" that with `Result.retry()`.
- **A refused foreground start is not a failed run.** Android 12+ can deny
  `startForegroundService` to a background app and a WorkManager job is not an
  exemption. The worker catches that, posts the same notice without a
  foreground service (`ScheduledNotifications.postProgress`) and runs in the
  job window; turning the denial into an error or a retry would fail a run the
  system still executes.
- **`APPEND_OR_REPLACE`, not `REPLACE`, when re-arming from inside the
  worker.** Replacing the unique work that is running cancels the worker as it
  concludes; appending puts the next occurrence after this one.
- **The schedule is the authorization.** No background "ask later", no silent
  auto-approval, no tool that creates a schedule. The user's save is the only
  writer; SSH, `download_url` and `web_fetch_local` are refused at save and
  re-checked before every run.
- **WorkManager is the only scheduler.** No second alarm or receiver path.
  `ScheduledTasks.bootstrap` must leave a queued or running occurrence alone
  (`hasPending` and `ScheduledRuns.isActive`), or an app launch cancels the
  run that is starting.

### A53. Archive is a list state; it is not a delete, a trash can, or a capability

`conversations.archivedAt` (schema v37) exists because the only way out of the
home list used to be deletion, and deletion is the one action that cannot be
undone. The column is the whole mechanism; the invariants are what keep it from
becoming a second deletion route:

- **One list filter, two callers.** `ConversationDao.observeAll` returns every
  row; `ConversationsViewModel` splits the flow through
  `splitConversations` (`ui/ConversationArchive.kt`) into the home list and the
  archive. Do not add `archivedAt IS NULL` to `observeAll` or to
  `db.conversations().all()`: the workspace hubs' conversation counts, the
  orphan sweep (`sweepOrphanedWorkspaces`) and the bulk workspace delete need
  the archived rows, and a count that omits them understates what a bulk delete
  removes. `allActive()` is the deliberately separate query for launch and the
  share picker.
- **Archive never touches files, messages or snapshots.** It is one `UPDATE`
  of `archivedAt` (and `pinned = 0`); `unarchive` writes `NULL`. If you find
  yourself deleting a workspace, a rollback directory or an approval audit row
  here, you have re-implemented delete under a safer-sounding name. The archive
  window's Delete uses the ordinary `ConversationRepository.delete`, with its
  confirmation and file count.
- **`pinned` is cleared, `updatedAt` is not.** A pin orders the home list only,
  and a restore must return the row to its old position; touching `updatedAt`
  would also move it above genuinely newer conversations. Both rules live in
  `ConversationDao.archive`.
- **Search filters before `LIMIT`, and each list searches itself.** The home
  field passes `archived = false`, the archive window `true`; both the title
  query and the message query carry the CASE condition. Dropping the SQL filter
  and filtering results afterwards would let home hits exhaust the limit and
  make the archive report no match.
- **`deleteIfUntouched` refuses an archived conversation.** The auto-delete
  when leaving a conversation with no messages was written for an abandoned
  draft; an archived empty row is a decision, not an abandoned draft, and
  deleting it would silently reverse that decision.
- **Archive changes no capability.** No tool, approval, SSH/download/local-fetch
  consent, trial budget, scene snapshot or schedule is read or written.
  A timed run on an archived conversation still runs and still notifies;
  opening that notification is the ordinary chat, and the conversation stays
  archived until the user restores it. Opening a row from the archive window
  does not auto-restore it either.
- **Backups keep the column; a single-conversation bundle does not.** The
  encrypted backup copies the database, so archived rows come back archived.
  `ConversationBundle` is a transcript document, not list state, so importing
  one creates an active conversation -- that is intentional, and the bundle
  format does not change.

### A54. A media endpoint is classified once, and the keyboard writes full-width characters

The media tools' third mode ("Separate API") used to accept only `https://` with
a key. It now also accepts plain `http` on the user's own network -- loopback,
private, link-local, Tailscale's `100.64.0.0/10`, or `localhost` by name -- with
no credential, because that endpoint is the user's own machine and there is no
third-party account to authenticate to. Four call sites had to agree and only
one function may decide:

- **`MediaEndpointScope` / `mediaEndpointScope` (`MediaTools.kt`) is the one
  classification.** `https` anywhere is `Public` and needs a key; `http` on a
  local host is `Local` and needs none; everything else is `Invalid`, so `http`
  to a public host stays refused *even with a key*. `isConfigured`, both
  resolvers in `ChatViewModel` (`mediaBackend`, `speechBackend`) and
  `SettingsViewModel.saveMedia` all call it. A second copy of this test is how a
  dialog accepts a URL the resolver then refuses -- a tool that is offered and
  then fails, which shows up nowhere as a failure.
- **The host is never resolved.** A public name that resolves to
  `192.168.1.10` is the DNS-rebinding shape `GuardedHttp` exists to refuse, and a
  settings dialog must not do DNS to decide what is local. `localhost` is the
  only name that is local by definition.
- **The keyboard writes full-width punctuation, and the field used to refuse
  the result.** Typing `http://10.0.2.2:8190` through the emulator's pinyin IME
  produced `http：／／10。0。2。2：8190` -- readable to a person, unparseable by
  `java.net.URI`, and rejected by the very dialog that had just asked for it.
  `normalizeEndpointText` narrows U+FF01..U+FF5E, U+3000 and U+3002 to ASCII
  before classification *and* on save, so the stored value and the predicate see
  the same string. Same class of bug as the `uiautomator` quote lesson (02):
  the input is not what the code assumed, and the failure blamed the user.
- **A local endpoint needs no key, and the dialog stops claiming a bill.** The
  `PAID` badge is static per tool and still appears on a local backend; the
  media dialog swaps the per-call billing note for a local one at the point of
  choice and hides the key field entirely. Making the badge follow the backend
  means threading the media config into every picker -- a separate change
  (`docs/08-port-philosophy.md` §1.4 records it as a known wart).
- **A client's default model name is not a checkpoint.** The image tool sends
  its capability default (`wan2.7-image`) when the field is blank, and a local
  adapter must not fail on a name that means nothing to it; the ComfyUI bridge
  logs the substitution and answers with the checkpoint it actually used, so
  the result row is honest.

### A55. A recipe is code on someone's machine; the whitelist is the fence

`comfy_image` and `comfy_recipe` (2026-12-07) let the agent build and run a
ComfyUI graph on the user's machine. The graph is not text: `/prompt` executes it
with that machine's privileges. Five invariants keep that from being remote code
execution with the model holding the pen:

- **A model-authored recipe may only use `ComfyNodeWhitelist.classes`.** Loaders,
  encoders, samplers, scalers, `LoraLoader`, `LoadImage`, `VAE*`, `SaveImage` —
  nothing that reads an arbitrary path, starts a process or opens a socket. The
  check is by `class_type` before anything is submitted, and a user-imported
  recipe is deliberately *not* held to it: that file is the user's own trust
  decision (`ComfyRecipeSource.User` vs `.Model`). Do not merge the two paths.
- **Exactly one `SaveImage`, and its `filename_prefix` is the app's.** The output
  name is how the app finds the file it just made; a recipe that chose it could
  collide with another recipe's output. `ComfyWorkflowBuilder` forces it, and
  validation refuses 0 or 2 output nodes.
- **Bindings are validated twice, and neither check guesses.** Structurally the
  node and the input must exist in the graph; then `ComfyUiClient.validate` asks
  `/object_info/{class}` whether that class exists on that server and whether the
  bound input is one of its inputs. `/prompt`'s `node_errors` is still the final
  word, but a readable failure before a 20-second render is the difference
  between "your recipe needs a node you do not have" and "HTTP 400".
- **The app does not queue and does not jump the queue.** ComfyUI runs one prompt
  at a time per machine (measured: three concurrent 832×1216 submits finished at
  20.7/28.2/35.6 s, strictly serial). `/prompt` accepts `front`/`number`
  priority and the app must not use it: that would push the user's own ComfyUI
  work to the back. Cancelling a turn calls `/interrupt` only when this job is the
  only one in the queue, because the endpoint is global.
- **The address is configuration, not a capability switch.** `gatedByComfy` hides
  both rows while no address resolves, `AppCapabilities.comfyConfigured` is the
  answer the pickers read (re-recorded on save/clear), and the address is
  classified by `MediaEndpointScope` — https anywhere, http on the user's own
  network. Both tools are `optIn`, so a null "everything" selection does not
  grant them.

- **One render pipeline, three callers.** `comfy_image`, the chat menu's manual
  dialog and the settings dialog's per-recipe test all call `ComfyRender.run`.
  A second copy of validate/build/submit/poll/fetch would let "works from the
  agent but not by hand" exist, and that is the bug this shape prevents. The
  pipeline writes no file: each caller decides where the bytes go, which is why
  the manual path can land in a conversation workspace and the test can save
  nothing.
- **The user owns the recipe, including the agent's.** The editor edits the whole
  JSON with the import's rules (`ComfyRecipeSource.User`), so a user may use any
  node their server has; the model's whitelist applies at `comfy_recipe save`,
  never to a user edit. A changed `name` is a rename: `ComfyRecipeStore.deleteByName`
  removes the old file, because a rename changes the file name and deleting by
  path would leave the old one as a ghost. A refused edit keeps the text.
`ComfyRecipeTest`, `ComfyUiClientTest`, `ToolCatalogTest` and the media
availability tests pin the pieces; the device run that proved it (Settings →
ComfyUI → 测试 → 4 checkpoints, 试渲染 → 832×1216 in 22.6 s) is in
`docs/proposals/comfyui-backend.md` §10.
### A56. A built-in example is a constant, not a folder; it gets no protected path

The nine role-play examples in `BuiltinStories.kt` are shipped reference material.
The first instinct was to write them into the workshop's `rp/` on first launch and
mark them undeletable. That needs a protected-path rule in Files, the home bulk
delete, `WorkspaceTransfer` and every write tool; it still cannot satisfy "the
user may edit it" (a destructive edit has no recovery and no update story) or
"the model may only read it" without a second enforcement layer. They stay
constants instead: no file exists to delete, no write path exists for the agent,
and a release update replaces them safely.

The only writes are the two user gestures — **Start scene** freezes a copy into
the conversation (`rpSnapshotJson` + `sceneJson`, as any story does), and **Copy
to workshop** calls `BuiltinStory.copyTo`, which writes `rp/<slug>/card.json`
plus the optional scene through `WorkspaceTransfer` (" (2)" naming, never
overwrite). `rp_format(example=<slug>)` is read-only reference content; it is not
a file read and it does not make the examples visible to the file tools. Do not
reintroduce a seeded or protected example folder, and do not make the picker read
them from a second source (assets or `rp/`): `BuiltinStoriesTest` validates every
fixture and fails when a stage axis, status kind or opening kind has no example.

### A57. A reply may draw a workspace image; it may not fetch one

The assistant's Markdown now renders images, and that is a capability decision
dressed as a renderer feature. The fence is the URL shape, in `ReplyImages`:

- **Only a workspace-relative path with an image suffix is drawn.** No scheme,
  no `data:`, no leading `/`, no `..`, and the extension decides. A reply that
  writes `![](https://example.test/x.png)` keeps a link, because the agent has no
  network and an answer must not become one; a path outside the workspace is
  refused for the same reason the file tools refuse it.
- **The bytes go through `workspaceFileUri`, the same `DocumentsProvider` door
  Files and the audio player use.** Do not add a `File` path here: the provider is
  what makes the file readable by the viewer and unreadable by anything else.
- **Bounded on purpose:** at most four images per reply, downsampled to 1200 px,
  loaded off the main thread once per text. A reply is a message, not a gallery;
  an unbounded loop over a long answer would decode until the app died.
- **A missing or undecodable file stays a link.** That is the correct failure: a
  broken image link is what a person expects, and a placeholder box would claim
  the file exists.
- **A bounded list must be reported, never silently cut.** The cap is forty
  images per reply (downsampled to 1000/720 px, because forty full-size pictures
  is a hundred megabytes), and `ReplyImages.omitted` counts what the cap left out so
  the bubble can say so. This was a real bug: the cap was four with no notice,
  and a reply carrying eleven `![](…)` lines drew four and turned the rest into
  un-clickable placeholders, which a user correctly reported as "the images are
  missing and cannot be opened". A hidden bound reads as data loss.
- The model is told the syntax in the tool result (`comfy_image` ends with "write
  ![]($path) to show it"), not in a static prompt block, so the instruction is
  only present when there is an image to show and it costs no cache prefix.

`ReplyImagesTest` pins the four rules; the renderer side is `MarkdownText`'s
`workspaceImages` parameter, which draws only what the caller resolved.
**The viewer is one gesture further, not a second source.** `ImageViewerDialog`
decodes each page through the same `loadWorkspaceImage` the inline copy uses and
walks `ReplyImages.paths(text)` -- the paths the reply named, in order -- so it
can only ever show what the transcript could already show. Two details are
load-bearing: a page's zoom **disables the pager's horizontal drag** while it is
zoomed (`userScrollEnabled = scale <= 1.01f`), because otherwise a pinch makes
the next swipe jump to another image mid-zoom; and the dialog is hosted by
`ReplyMarkdown`, not `MessageBubble`, so the tool-result image gets the same
gestures without threading state through the bubble. A missing file shows "no
longer in the workspace" rather than an empty black page.

### A58. A tool result is text; a picture rides the round boundary

`ToolResult` is a string in every wire format and in the transcript, so no tool
may hand an image back through it. `view_image` therefore stages: the tool
validates and answers "attached ... for your next round", the host reads the
bytes after the call and keeps a `ChatMessage(Role.User, ..., images)` in
`pendingVision`, and `EngineBeforeRound` (now `List<ChatMessage>`, not
`List<String>`) drains it into the next request. Two rules follow:

- **Do not "simplify" this into a persisted user row.** The bytes would join the
  transcript, enter every later request and every export, and a conversation that
  looked at twenty images would carry them forever. The tool result is the record;
  the image is one round's context.
- **Drain it even when the user typed nothing.** The model was told it would see
  the picture; dropping it because no injection arrived makes the tool result a
  lie. `deliverInjections` returns staged images first, then the queued lines.
### A58. A Moments post is a workspace file; the tool result is only a manifest

The chat can show a post set as a card, but the posts are not in the card, not in the
system prompt and not in a table. The agent writes `moments/<slug>.json` with the ordinary
file tools, `post_moments` validates that file and returns
`{"path":...,"posts":N,"images":M}`, and the separate Moments page scans the folder when
it opens. That is what makes reload, rewind and export work without a second content
model: the card is rebuilt from the manifest (`ChatUiState.momentsProposal` /
`toUi`), and a rewind that restores the workspace restores the posts with it.

It is a host-attached workshop helper (`WorkshopToolsPlan`), not a `ToolCatalog` entry: it must stay absent from every picker and from ordinary workspaces and scenes, and it attaches only when the conversation already has a write tool, because the posts file comes from that tool.

Do not parse posts out of the reply text (this is the "do not depend on the model obeying
a format" rule again), do not render the full posts in the transcript, and do not accept
a URL or an absolute path as an image or an `avatar`: both are workspace-relative paths drawn by
`loadWorkspaceImage`, normally a path an image tool just returned; an `avatar` is one more such workspace image (round-cropped), never a fetched URL. Keep the format parser
and the tool's checks in `Moments.kt`, keep the root flat and bounded
(`moments/<slug>.json`, 100 files, 8 MiB), and remember the richer kinds are display
content: a quote block (its `ref` is a same-page jump, never a fetch), frozen poll results,
generated counts and an article get no controls, and their nested images are validated
like the post's own. A long-form article places pictures as ordinary Markdown image
syntax inside `body` (drawn after the paragraph that names them) and may also have an
`article.images` lead gallery; there is no count cap on either, only the body/file
ceilings, and the viewer opens over the whole article's pictures. Remember comments are post content in the same file: do not add likes,
writable replies or a second turn loop to the page without a separate product decision.

### A59. `inJustDecodeBounds` returns null; that is not a failure

`BitmapFactory.decodeStream(stream, null, options)` with `inJustDecodeBounds`
fills `options.outWidth` / `outHeight` and **returns null on purpose**. For one
release `loadWorkspaceImage` treated that null as "the stream failed" and returned
before the real decode, so every image in every reply disappeared and the Files
viewer opened nothing -- for files that were perfectly fine.

The success signal of a bounds pass is `outWidth > 0`. Keep the stream-null check
before the first decode (that one *is* a failure) and never re-use the decode
result as the signal. The log said `inline image opened nothing path=…` for every
image, which is what a false negative looks like.

### A60. A speed is visible tokens over visible time, and the two halves must be the same tokens

`UsageUi.tokensPerSecond` used to divide the provider's **whole** completion by a
window that started at the first **text** delta. Every adapter's completion count
includes reasoning -- DeepSeek's `completion_tokens_details.reasoning_tokens`,
Anthropic's `output_tokens_details.thinking_tokens`, Gemini's `thoughtsTokenCount`
and the Responses API's `reasoning_tokens` are all subsets of the completion they
price -- so a thinking model was reporting its thinking tokens as prose: a turn
that thought 2000 tokens and then wrote 300 in three seconds showed 766 tok/s.

The rule is now:

- **Numerator:** `completionTokens - reasoningTokens`. Each adapter normalizes
  `completionTokens` to the billed total and reports the reasoning share as a
  subset of it (Gemini's decoder adds `thoughtsTokenCount` to
  `candidatesTokenCount`; Anthropic's decoder reads
  `output_tokens_details.thinking_tokens`; never add the two fields together).
- **Denominator:** measured by `ChatEngine` from the first *visible* token -- a
  text delta or a tool-call fragment, **never** a reasoning token -- to the end of
  the stream, with `System.nanoTime`. Both facts matter: the host never receives a
  chunk for a tool-call fragment, and its old timestamp was taken inside the 40 ms
  publish throttle and only on text, so a tool-only round reported tokens with no
  window at all and the turn footer divided them by the *other* rounds' writing
  time. The engine sees every chunk, so every round with output has a window.

A round that only thought has no visible window and no visible tokens: it adds the
same count to `completion` and `reasoning` and no time, so `aggregateUsage` is
neutral on it. `MIN_SPEED_WINDOW_MS = 100` still withholds jitter, and "too short
to measure" appears only when there *were* visible tokens. Rows stored before this
keep the numbers they were written with; the footer re-aggregates stored rows, so
only turns answered after the fix are measured this way.

### A61. An archive may only be unpacked into a fresh, non-root directory

`extract_archive` is the first tool that can write thousands of files in one
call, and the rules that make that safe are not obvious. Each of them was chosen
against a concrete failure:

- **The destination must be new or empty, and is never the workspace root.**
  All-or-nothing is the reason: the call deletes exactly the tree it created on
  a quota or corrupt-archive failure, so a half-extracted repository cannot look
  complete. The root is separate: a root `AGENTS.md` is pinned as the
  conversation's standing instruction on its first request, and an archive is
  attacker-controlled content. A non-empty destination is refused rather than
  merged, because "the user's file" and "the archive's file" cannot both win and
  the tool cannot ask.
- **There is one unzip loop, `WorkspaceArchive.importZip`.** The user's
  `WorkspaceZip.importInto` and the tool both call it; a second implementation
  would be a second set of entry-name rules, ceilings and stop conditions.
  `WorkspaceArchive.checkName` is the cheap filter that turns bad names into a
  skip list; `SessionWorkspace.resolve` (through `WorkspaceTransfer`) is still
  the boundary, and an entry that survives the filter is resolved again.
- **The per-entry ceiling is `maxImportBytes`, not `maxWriteBytes`.** Archive
  bytes are user material; the 4 MiB class is what the *model* may author. A zip
  entry is neither text nor a captured exception: it is a file the user asked to
  unpack.
- **An archive costs one workspace walk, not one per entry.**
  `WorkspaceTransfer.import` asks the workspace for `usage()` on every call —
  measured at ~86 ms on a 2,000-file workspace — so a repository archive through
  the per-import path would take minutes. `WorkspaceTransfer.Batch` carries the
  running totals: its totals do not include the in-flight staging file, a
  replacement is charged by its growth, and only successful imports commit. A
  batch is valid only while nothing else writes that workspace; never keep one
  across turns.
- **It is not a capability.** The tool takes no URL, opens no socket, executes
  nothing and does not recurse into nested archives. `java.util.zip` exposes no
  Unix mode, so a symlink entry lands as a regular file — nothing on this path
  can create a link. Do not add tar/7z/rar, URL import or "extract and run" here
  without a product decision; `docs/proposals/git-tools.md` records what a real
  git implementation would additionally need.
- **A directory entry is not a loss.** `ImportResult.skipped` means something the
  archive carried did not make it; directory entries carry no bytes and are
  dropped silently. Reporting them as skipped made an ordinary archive look like
  a partial import.
- **Nothing extracted is git.** There is no `.git`, so an unpacked repository has
  no history and nothing can be pushed. That is the deliberate v1 shape; what a
  real git implementation would additionally need is
  `docs/proposals/git-tools.md`.

### A62. `CreateDocument("application/zip")` rewrites the name it is given

Verified on a Xiaomi Pad 6 Pro (Android 15): a suggested name ending in `.iwsk`
came back as `foo.iwsk.zip` in Downloads, because DocumentsUI appends the MIME's
own extension when the name does not already end in it. The app then could not
recognise its own export by extension.

Both workspace exports already carry their extension (`.zip`, `.iwsk`), so the
picker is opened with `application/octet-stream`, which appends nothing. Also
name an archive from the **workspace** and a timestamp
(`WorkspaceArchive.fileName`), not from the conversation title: a title holds
`:` and `/`, which the provider silently rewrites (`https---`).

### A63. A renderer that is never called looks exactly like a renderer that is broken

The reply image tap was "fixed" twice (0.56.1 and 0.56.5) and stayed broken on a
real device. The 0.56.5 work built `ReplyMarkdown` and `ReplyImages.segments` --
and **never called them**: the assistant body still used `MarkdownText`, so the
markdown library drew the picture (fine) and the app's clickable never existed.
A log line inside the new composable would have shown zero hits; what showed it
was `git grep -n 'ReplyMarkdown(' app/src/main/kotlin`, which returned the
definition only.

Two rules from that:

- a new renderer must land in the same commit as its call site, and the commit
  message names the call site;
- when a tap "does nothing", check the touch tree before the code:
  `uiautomator dump` lists every `clickable="true"` node with bounds, and a
  picture that is inside the bubble's node instead of its own is not tappable.
  One `Diag.i("image", "tap url=…")` per tap then says whether the callback ever
  ran.

The guard `if (isStreaming || deltas != null)` was the second half of the bug:
`deltas` can stay non-null on a stored message, so a finished reply kept the
library renderer even after the wiring existed.

### A64. A card picture is a workspace path, display-only, and the card is not a file browser

A role-play card's `avatar` / `gallery` are **workspace-relative image paths**,
never device content URIs, URLs, app-private files or base64 in the card JSON.
The editor copies the picked picture into the workshop through
`WorkspaceTransfer` (so the quota, per-file ceiling and atomic replace are the
ordinary import's), and the app draws it through the same provider URI as every
other workspace image. Three consequences are load-bearing:

- **`RoleplayPrompt` never renders the fields.** They are display data, so they
  cannot change a request or a cache prefix, and a scene's frozen
  `rpSnapshotJson.card` carries the paths without the prompt ever seeing one.
  A test pins that the rendered card contains neither the path nor the word.
- **Removing a reference does not delete the file.** An exported story folder
  may reference the same picture; deleting on "remove from card" would silently
  break that story. The workshop is user-visible, so cleanup is a user action.
- **A bad reference is reported, not fetched.** `RoleplayCardImages.findings`
  refuses URLs, absolute paths, `..`, backslashes and non-image suffixes, and
  `rp_validate` prints them; a path that is well-formed but missing is a
  monogram placeholder at paint time, never a network read and never a crash.
  The type is decided by the bytes (signature), not by the picker's MIME or the
  file name.

Cross-workspace story import is part of the same rule: `importStory` copies the
card's pictures into the copy's `assets/` and rewrites the paths in the copied
card, so a copied story does not arrive with a gallery of references into the
source workspace. A picture that cannot be copied is dropped from the copied card
and reported (`imagesSkipped`); keeping the old path would be the broken-page
bug this invariant exists to prevent. Design: `docs/proposals/rp-card-images.md`.

### A66. Tieba's thread is the mobile page, and page 1 is all an anonymous caller gets

Revalidated against the live endpoints on 2026-12-11. Three facts the client is
built around, each of which looks like a bug when "fixed":

- **The classic JSON thread endpoint is dead.** `POST c.tieba.baidu.com/c/f/pb/page`
  answers `{"error_code":350004,"error_msg":"贴子可能已被删除"}` for ordinary,
  live threads — not only deleted ones, and not a login problem (the same answer
  with a cookie-shaped request). Do not switch the client back to it; the thread
  is read from `tieba.baidu.com/mo/q/m/threadPage`, parsed with jsoup.
- **`pn` is ignored while anonymous.** Pages 1 and 2 of the mobile thread page
  are byte-identical apart from ads; the page says so itself (`total_page`,
  `total_num` in its page config). The client refuses `page > 1` without the
  linked Baidu session rather than returning page 1 under a page-2 label, and
  when a signed-in server still answers a different page the result states the
  returned page. Anonymous reads are: forum list (paginated, 30/page) plus a
  thread's first 30 floors.
- **The forum list is still a signed JSON call.** `c/f/frs/page` needs the
  fixed-salt MD5 over sorted `k=v` pairs plus `tiebaclient!!!`; it answers
  anonymously and paginates anonymously, unlike the thread. The two paths are
  deliberately different and one parser does not serve both.

The optional login collects `BDUSS` + the Tieba `STOKEN` only (the exchange also
returns write/CSRF material, which is dropped), and it exists only for thread
pages after the first. Requests are paced at 1.5 s; a verification page
(百度安全验证) is surfaced as risk control, never as "no content". Mechanism:
`docs/03-ai-provider.md`; the live check is `TiebaLiveTest`, skipped unless
`INHUMAN_TIEBA_LIVE=1`, with `INHUMAN_TIEBA_SESSION` proving the linked path.
## A65. An unescaped apostrophe in a string resource reads as a unicode error

aapt2 fails the build with **"Invalid unicode escape sequence in string"** when the real
problem is a bare apostrophe in a `<string>` (`the recipe's own`). The message names
neither the apostrophe nor the line, and it sent this author hunting for a `\u` that was
never there -- twice, in two different releases. Escape it, or reword; a new string
containing an apostrophe is worth checking before the build rather than after it.