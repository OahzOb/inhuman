# 06 — The agent loop, the chat UI, and the other screens

Module: `:app`. All ViewModels live here, which is deliberate: there is no DI
framework and the graph is small enough to read at the root.

## The turn lifecycle

Everything below is in `app/src/main/kotlin/com/inhuman/ui/chat/ChatViewModel.kt`.

### `send` (`:683-743`)

Refuses empty text with no attachments, or a send while streaming (`:688`);
refuses without a key and without demo mode; takes `parent` = the last message id
(`:697`); publishes the user message and clears `input` **and**
`pendingAttachments` only at that commit, because clearing earlier would lose the
attachments if the send were refused (`:708-719`).

**The job is assigned to `streamJob`** (`:729`). The comment records why that
matters: it once was not, so `stop()` cancelled a field that was null for the
life of the view model and the button did nothing at all — the answer went on
growing, and because `isStreaming` was cleared the composer unlocked, so a second
turn could start while the first was still writing into the same message tree
(`:721-728`).

### `runTurn`, and the shared engine

`runTurn` resolves the provider (`DemoProvider()` or the assistant's profile) and
the model, refuses a missing key or model **before** a turn starts, then hands
the turn to `runTurnWithEngine`. There is no second loop: every provider turn,
SSH included, runs through `:core:engine`'s `ChatEngine`.

The two budgets are read once at the start of the turn from `toolRoundLimit()` /
`toolCallLimit()` — the Settings screen and the chat menu write the same
`SecureStore` keys, so they cannot disagree. Round limit default
`DEFAULT_TOOL_ROUNDS = 8` (4–64); call limit `DEFAULT_TOOL_CALLS = 32` (1–256).
A round is one model response plus its calls; a round that asks for more calls
than remain executes the rest and answers the remainder as skipped before
stopping with the call-limit cause.

`runTurnWithEngine` is the Android host. It builds the request history with
`buildWireHistory(includeCurrent = true)`: this path creates no assistant
placeholder before the request, so the default `dropLast(1)` would drop the
user's just-sent message — the "answered the previous turn" bug, B30. On a
text-only retry a real provider keeps the tool definitions so the prefix still
matches the cache, and a transient system instruction plus the engine's guard
stop execution; demo turns get no tools, because the script reacts to
`request.tools` rather than to instructions.

### Time hints on the wire

A user message may carry a `[YYYY-MM-DD HH:mm]` line at its start **in the
request only** (`buildWireHistory`, `app/.../TimeHints.kt`). The stored row and
the transcript keep the user's exact words, so search, Markdown export,
branches, Rewind and the auto-title are untouched; the request viewer shows
what the model actually received. The prefix is app-generated metadata, not
user input and not a capability — it cannot add a tool, change an approval or
widen the workspace.

The rule is a setting (**Settings → `12 / Time`**, `SecureStore.KEY_TIME_HINTS_MODE`
and `KEY_TIME_HINTS_GAP_MINUTES`): **after a gap** (the default), **every
message**, or **never**; the gap thresholds offered are 5/10/30/60 minutes,
default 10. `timeHintPrefixes`/`planTimeHints` are the pure half and
`TimeHintsTest` pins it.

The decision is deterministic from `messages.createdAt`: each message is
compared with the **previous user message**, so a message that qualified once
carries the same prefix on every later request and the provider's prefix cache
still matches. Two consequences are deliberate:

- The conversation's **first** user message always carries its time in gap mode:
  with no previous message there is no gap to compare, and without an anchor a
  conversation whose gaps are all short would never tell the model what day it
  is.
- The only timestamp taken from the clock is the **draft's**, because it has not
  been stored yet; the preview path (`previewNextRequest`) uses the same build,
  so a preview is exactly the body a send would produce.

Changing the setting — or the device's time zone, because the wall clock is
rendered in the current zone — rewrites the user-message part of the prefix and
costs **one cold request**, the same price as editing the `AGENTS.md` block. It
is the only way the hint can cause a cache miss: the prefix itself is stable
across turns. An install that upgrades into the on-by-default setting pays that
one cold request per existing conversation the first time it is used, because
the conversation's first message gains its anchor and any long gap gains its
line. The text carries no zone offset; the model needs the user's wall clock,
and an offset would be tokens on every marked message. Demo mode builds the
history the same way, so the prefix is inspectable without a key.

The engine's events are rendered and persisted here:

- **`RoundStarted`** closes the previous round's delta channel, appends the
  streaming placeholder and resets the accumulators. From round 2 on it first
  saves the checkpoint for the group that just completed, which is what makes an
  "after tool group N" Rewind point possible.
- **`ReasoningDelta` / `TextDelta`** append and publish through the same
  `DeltaCursor` and 40 ms throttle as before.
- **`AssistantMessage`** carries the assembled calls; **`RoundFinished`**
  persists the assistant row once, closes the channel, attaches usage and moves
  the context gauge. A round that produced no text, reasoning or calls persists
  nothing, so a failed provider request does not leave a blank row.
- **`ToolCallResult`** appends the result row, marks the chip `Done`/`Failed`,
  and records `mutated` for a mutating tool: the engine executed it, the host
  records it.
- **`ToolCallDeclined`** is the user's refusal: chip `Declined`, result carries
  `DECLINED_MARKER`, turn ends. It is deliberately not `Failed`; see the gate.
- **`ToolCallSkipped`** answers calls that will not run with `SKIPPED_MARKER`,
  because every recorded call needs a result on the wire.
- **`Failed`** carries an `EngineFailure` cause. The host translates
  `RoundLimit`, `CallLimit` and `ToolCallsSuppressed` into string resources;
  `Provider` keeps the provider's message. Routing real turns through the engine
  had briefly replaced those localised errors with the loop's English text.
- The **`finally`** is the Stop path: it publishes the last window, then, inside
  `NonCancellable`, persists whatever arrived when the flow was cancelled before
  `RoundFinished` (with `STOPPED_MESSAGE`), writes an empty error row if the
  first request failed before a token, or removes the placeholder when nothing
  arrived at all. The whole block is wrapped in `runCatching` and the failure is
  logged: a database error raised from it used to skip both the row close and
  `isStreaming = false`, leaving the composer disabled until the screen was
  recreated, with the exception escaping into the process.

### `gateEngineCall` — the one gate

Before every call the engine asks the host. `gateEngineCall` runs, in order:

1. Parse the arguments; a parse failure is a refused result, not an exception.
   `ToolCallArguments.parse` reads the text (one whole-document-as-a-string is
   decoded), and `tool.normalize` unwraps provider envelopes — by default the
   `{"arguments":"..."}` string for **every** tool, plus SSH's `hostname` alias
   — so the gate, the consent dialogue and the tool all read the same object.
   That hook replaced `SshExecTool`'s duplicate normaliser and the legacy loop's
   separate call. An envelope that still does not decode after normalising is
   refused here as an envelope (`envelopeProblem`), because "missing required
   argument 'path'" describes a field the call did send — `docs/07-gotchas.md`
   A48.
2. For a remote tool: the tool's required fields are checked **before** the
   dialogue (`SshArguments.missingRequired`). The consent dialogue is the
   strongest warning in the app and must not describe a call that cannot happen;
   a call missing host/username/`command`/paths gets an error result instead.
3. The global SSH switch is re-read, because Settings can change while a turn is
   running.
4. A persisted `conversations.sshAllowed` is re-read when the in-memory flag is
   true, so an off→on round trip cannot inherit a revoked consent.
5. Policy: `Deny`/`Blind` refuse with `REFUSED_MARKER`; the chip is `Failed`, and
   the turn continues so the model can adapt.
6. **SSH capability grant**: `pendingSshConsent` is set and `awaitSshConsent()`
   suspends. Allow persists `conversations.sshAllowed` and continues; Cancel
   returns `Deny(declined = true)` and ends the turn.
7. Ordinary approval (`policy == Ask` or `tool.needsApproval(parsed)`):
   `pendingApproval`, an `asked` audit row, and `awaitApproval()`. For SSH the
   dialog carries a `details` string built without credentials. Ten minutes
   without an answer is `timed_out`: the call does not run and the turn ends.
8. `mutates`: an irreversible tool flags the turn; a reversible one captures the
   `start` checkpoint, and a capture failure refuses the call.
9. `Running`, then `Allow`; the engine executes on `Dispatchers.IO`.

**Declined vs refused.** A policy refusal is a tool result (`ToolCallResult`,
chip `Failed`, `stopTurn = false`). A user refusal is a capability answer
(`Deny(declined = true)` → `ToolCallDeclined`, chip `Declined`, turn ends). The
two used to be one event with different text, which made a call the user stopped
look like one that ran and broke.

### Resuming an interrupted turn

The turn is persisted at round boundaries, so a process death leaves the active
branch ending at one of three shapes: a user message (no round saved yet), a
tool result (a round ran, the next did not), or an assistant row whose
`tool_calls` have no results. `isInterruptedTurn` (`InterruptedTurn.kt`, tested
by `InterruptedTurnTest`) recognises exactly those tails. An assistant row with
`error` is deliberately excluded: a provider failure or a user stop already has
Retry, and Continue would be a second retry path with different tool semantics.

The banner above the composer calls `continueInterruptedTurn`. It adds **no user
message**; it builds the wire history from the transcript, appends a transient
`CONTINUE_INSTRUCTION` system message (not stored), and runs the normal engine
turn. The new assistant row is a child of the tail, so the branch model is
unchanged; `closeDanglingCalls` and the reload-time `[interrupted]` repair make
the request valid.

What resumes is the last *saved* step. Text still streaming when the process died
was never written -- persistence is per round, not per token -- and the banner
says so rather than implying a seamless continuation. The original start
checkpoint is reused when it exists (`turnSnapshotReady` is set from
`hasStartCheckpoint`), so Rewind still goes back to before the user's message
instead of treating the resume point as the beginning of the turn.

### Concurrency ceilings

Three hard numbers, none of them a setting:

| Scope | Limit | Where it is enforced |
| --- | --- | --- |
| One conversation | 1 turn | `ChatViewModel.isStreaming`; `regenerate`, `regenerateFrom` and `continueInterruptedTurn` refuse while it is true, and `send` queues instead of starting a second turn |
| The process | 2 turns | `TurnConcurrency.tryAcquire()` in `runTurn`, released in `finally`; the third turn gets `chat_error_too_many_turns` and is **not queued** |
| One turn | 1 tool at a time | The engine's sequential `for (call in calls)`; `ChatEngineTest`'s "two calls in one round run one at a time" measures overlap |
| One rehearsal tool call | 1 player child, 3 rounds max | `RoleplayRehearsalTool`'s loop: one child per call, each round one player request and one character request; the child's tool set is constructed there and is exactly `speak` |

Two is one visible turn plus one in the background. A queue of *turns* was
rejected: the user would believe a turn had started when it had not, and no
screen would show the queue. The permit is taken after the cheap refusals (no
key, no model) and released on stop, cancellation and failure, so a stopped turn
cannot keep a slot. A queue of **messages** written while one turn runs is a
different thing and does exist -- see "Messages sent while a turn runs" below.

**The general `subagent` tool does not exist**, so its ceiling is 0. If one is
ever added, `docs/08-port-philosophy.md` Q4 already fixes its shape: one at a
time, serial, and no recursion. The first **special-purpose** subagent-shaped run
landed in 2026-12-01: `rp_rehearse`'s player (`docs/proposals/rp-rehearsal-subagent.md`)
runs inside one tool call, one child, serial, non-recursive, with a
host-constructed single tool (`speak`) and no parent tool list; its messages are
never persisted. That is the shape any future subagent must keep. Parallel tool
calls are likewise not ported: the engine's
approval, checkpoint and cancellation ordering all assume one call at a time,
and the "2–3" from that note was spent on concurrent *conversations* instead.

### Messages sent while a turn runs

The composer stays usable while a reply streams. Send then means "deliver this,
not start a second turn": the current turn's tool set and request prefix are
already fixed (`docs/11-conversation-tools.md`), so a new turn mid-stream is
still refused. There are two deliveries, and the UI names both:

- **After this turn** (the filled arrow while streaming): the message joins an
  in-memory queue shown above the composer and is sent as the next turn when
  this one ends. Each row is cancellable, the cap is five, and the strip is
  visible -- the failure mode this replaces is a message that was "sent" but is
  nowhere on screen. The queue is memory-only, like the composer draft: neither
  has ever been persisted, and a durable queue would need a reconciliation with
  the turn it was queued against.
- **Insert** (the text button while streaming, or a queued row's Insert): the
  message is shown to the model before this turn's next round. `ChatEngine`
  calls `EngineTurn.beforeRound` at the top of every round after the first --
  after a tool group ran, before the request is built -- and appends the
  returned lines as user messages. The host persists each row **before** the
  hook returns, so the record and the wire cannot disagree. The row carries
  `messages.injected` (schema v26): a real user message that is not a new turn
  (`docs/07-gotchas.md` A29). No adapter changed: a user message after the tool
  messages is legal in all four formats, and Anthropic/Gemini merge it into the
  tool-result user turn.
- Insertion is **text only**. An image would have to be added to a request whose
  cache prefix is fixed, so an attachment queues instead; the button is disabled
  and the view model refuses it too.
- Delivery needs a later round. A turn that answers in one round has no "next
  call": the entry is demoted to "after this turn" at the end of the turn rather
  than pretending to deliver. Same for a turn stopped before its next round.
- **Stop still stops**, and the queued messages are then sent -- the user did
  press send. A **failed** turn holds the queue instead, and the strip offers
  Send per row, so a configuration error is not retried automatically once per
  queued message.
- Capability does not change. An inserted message cannot add a tool, change an
  approval, or grant SSH/download consent; the tool set is still fixed per turn.
  The insertion cannot be used to change what this turn may do, only what it is
  asked to do.

Because the insertion lands between a tool result and the next assistant row,
`WireHistory.closeDanglingCalls` must keep working: the hook runs only after the
whole tool group ran, so the run of `Role.Tool` messages is complete before the
user line. The engine appends to its live history only after the host's write
succeeds; a failed write leaves the entry queued and the turn continues without
it.

**Short-landscape caveat, now closed:** on a 640×360dp window with the soft
keyboard open the IME consumes the remaining height, and a six-line draft used
to push the composer's action row below the screen edge — reachable only by
blind tapping. The field's line cap now follows the window's height class
(`composerMaxLines`: two lines on a Compact-height window, six everywhere
else), so the row stays put. The cap binds only on short windows because the
class does — a proportional cap would also have cost a line on a portrait
phone. `ComposerMaxLinesTest` pins the matrix cells; see
[07-gotchas.md](07-gotchas.md) B41 for what was and was not verified on a
device.

### The approval plumbing

One `CancellableContinuation<Boolean>` field, set by `awaitApproval()`.
`approvePendingCall` / `declinePendingCall` clear `pendingApproval` and resume
the continuation only if it is still active.

`awaitApproval()` returns `Allowed`, `Declined` or `TimedOut`; the third comes
from `withTimeoutOrNull` around the suspension, so a dialogue nobody answers
cannot hold the turn (and its foreground-service notification) forever. Before
`pendingApproval` is published, the gate writes an `asked` row to
`approval_audit`; each answer moves that row to its terminal value, guarded in
SQL by `decision = 'asked'`. Both writes are best-effort -- a failed audit never
changes the decision. The dialog names the winning rule(s) from
`PolicySet.resolve`, and the same names go into the audit row.

Because `pendingApproval` is a single field, several approval-needing calls
produce **sequential dialogs**, not a collected batch. The audit is readable
from the chat menu (**Approval history**).

### The SSH consent plumbing

SSH has its own `CancellableContinuation<Boolean>` and its own state field,
`pendingSshConsent`, because it asks a different question. The ordinary gate
asks "may this call happen?"; this asks "may this conversation use SSH at all?".
`allowSshConsent`/`denySshConsent` clear the state and resume; `stop()` cancels
the continuation and clears the state, so a cancelled turn cannot leave a
dialog that does nothing.

The grant is persisted (`ConversationRepository.setSshAllowed`) and shown in
`ChatUiState.sshAllowed`; the top-bar overflow menu exposes **Revoke SSH
access** while it is true. Turning the global switch off clears every
conversation's grant, and the next SSH call re-reads the column so an off→on
round trip cannot inherit the old consent.

The gate lives in `ChatViewModel.gateEngineCall`; the engine only knows the
`EngineApproval` callback and `EngineDecision`, which is what keeps the shared
loop free of Android policy.

### The URL-download consent plumbing

`download_url` has the same shape for a different reason: its own
`CancellableContinuation<Boolean>`, its own `pendingDownloadConsent` state and
its own `allowDownloadConsent`/`denyDownloadConsent`/`revokeDownloadAccess`.
The gate validates the URL first (a malformed one is refused without showing a
dialogue), re-reads the global switch after the answer, and persists
`ConversationRepository.setDownloadAllowed`. `ChatUiState.downloadAllowed` feeds
the chat menu's **Revoke URL download access** item; turning the Settings switch
off clears every conversation's grant, and the next call re-reads the column so
an off→on round trip cannot inherit the old consent. `stop()` cancels this
continuation too, and `reload()` clears any pending consent like an approval.

### The URL-download consent dialog

Separate from the approval dialog and from the SSH consent, because it grants a
different capability: the app will fetch the **https URL the model names** for
the rest of the conversation. It shows the first URL whole and its host, says
that the agent has no network of its own and the app makes the request, and
warns in the error colour that a URL can carry data out — anything encoded into
it leaves the device when the request is made. The required checkbox carries
the risk sentence itself — "I understand a URL can carry data out of the
device" — so the one control the user must touch is the one that states the
outbound channel, not just the action; Cancel and Back decline. The warning is
deliberate and is the reason the capability is a consent rather than a
default-on read: a URL is not inert, and this is the only place the user sees
that stated before the first request happens.

## Regeneration, without re-running tools

`regenerate()` refuses while streaming; targets the last non-user, non-tool
message; requires a key or demo mode; truncates state to just before the old
reply; runs the turn with the **tool definitions still present**; and then
patches the new reply's branch metadata instead of reloading the transcript.

The safety rule is no longer "offer no tools". The request keeps the same tool
definitions and history so its prefix matches the original tool-bearing prompt
and can hit the context cache. A transient system instruction (not persisted)
then asks for prose and forbids calls; if the model returns a call anyway, the
app refuses it before execution. Nothing is written and no SSH command runs.

A tool-call-only tail is safe for the same reason: the model has the tools in
context but is instructed not to use them, and the app enforces that instruction
at the execution boundary. The old answer is kept as a sibling and remains
reachable through the branch switcher.

## Rollback and checkpoint regeneration

Before the first **reversible mutating** call of a turn, the app captures a
content-addressed `start` checkpoint. After each completed tool group it
captures another checkpoint keyed by the last tool-result id. If the start
capture fails, the mutation is refused rather than run without an undo record.
Read-only turns need no checkpoint.

The last turn has one **Rewind** action (an undo icon) on the newest answer's
action row, beside Source, Copy and Speak. For a turn whose answer has not
arrived yet, the same icon falls back to the last user message. Tapping it opens
a picker of restart points; each point is a prefix that the next request can
reuse from the provider's cache, and everything after that point is removed:

- **Answer again** keeps every tool result and asks only for a new final answer.
  The tools stay in the request for prefix-cache matching, but calls are
  suppressed, so no SSH command, write or paid search can run again.
- **From your message** restores the start checkpoint, removes the turn's tools
  and answer, and runs the turn again **with tools**, so new calls are possible.
- **After tool group N** restores that group's checkpoint, keeps the prefix and
  its tool results, and asks again with tools. The suffix is replaced, not kept
  as a branch, because its tool results would no longer match the restored
  workspace.
- **Edit your message** restores the start checkpoint, removes the user message
  and every descendant, clears the parent's selected child, and puts the text and
  attachments back in the composer. A restore failure leaves the rows untouched.
  Only that turn's checkpoint directory is deleted; older turns remain according
  to the retention setting.

Points whose discarded suffix contains an irreversible tool are disabled with the
reason shown. The picker remains the home of every restart point. Since
2026-12-02 the newest completed answer's action row also carries a visible
**Answer again** text button, which calls the same `regenerate()`; the undo icon
still opens the picker, and the long-press sheet (below) lists **Answer again**
too. There is still no separate refresh or history icon.

`Tool.reversible` / `ToolCatalog.Entry.reversible` is the gate. `ssh_exec` and
`ssh_upload` are the irreversible tools: a turn containing either shows the reason
and **no Rewind**. `ssh_download` is remote but writes a workspace copy, so it is
reversible. A checkpoint after an SSH call can still be selected if only
reversible work is discarded; the SSH call stays in the prefix.

The chat menu lists every retained turn with its checkpoint count, size and
timestamp, plus the total, and lets the user keep 1/3/5/10 turns. Rewinding one
turn replaces only that turn; older turns are not truncated. A mid-turn
regeneration trims manifests the rewritten transcript no longer references, so
that turn's checkpoints are replaced.

The action row also carries **Speak** (a speaker icon) on every completed
assistant reply with text. It is a per-reply action, not a turn action. The
first tap shows a one-time paid notice and the voice picker; after that is
confirmed a tap **synthesizes and starts playback immediately** -- there is no
per-reply dialog. The speaker becomes Stop while that reply plays (Play again
while paused), and a one-row mini bar above the composer carries Pause/Resume
and Stop as icon buttons, the **sentence currently being read** as its label,
and a **seekable progress row** with `current / total` time under it. The bar
does not carry the voice picker: a picker costs a row, and a voice is chosen
before or after listening. Settings -> Network & media -> Reply read-aloud
keeps it, and the first-use dialog already offers it.

Playback also appears in the media notification and on the lock screen: the
screen owns one `MediaSession` and a `MediaStyle` notification while a reply is
being read, so the system's transport controls pause/resume/stop the same
player. One ticker publishes the position about once a second to both surfaces;
the media metadata carries the duration, the playback state carries the
position, and the notification shows the **caption currently being read** as
its second line, with the voice and `1:23 / 4:56` in the subtext. The in-app
mini bar shows the same caption, so the screen and the notification never
disagree about which sentence is playing. The caption comes from
`SpeechCaptions`: the projected reply is split into sentence-sized
pieces and the known duration is distributed over them by visible character
count, because the TTS API returns audio and a duration but no word timestamps.
It is an estimate for reading along, not forced alignment; the lock-screen
metadata title carries the same caption. The lock-screen scrubber is a seek, and
the caption is recomputed from the new position; pausing keeps the current
caption. The session and the notification are released when the chat screen
leaves, so audio never outlives the screen that started it. Starting another
reply stops the first; starting a new turn stops whatever was playing.

Synthesis is a view-model job, not a coroutine in this composition: switching
conversations does not cancel a request that has already been billed. The
completion event starts playback only if the screen is still there to collect
it; a screen that left misses the event, and the file waits in the workspace.
When the conversation is reopened, a reply with audio for the current voice
carries a filled speaker (tapping it is free), and the home list marks a
conversation whose workspace has any speech file with a small speaker.

Audio is cached by message id and voice under `generated/speech/`, so replaying
the same reply in the same voice makes no request and is instant; changing the
voice synthesizes a second file and re-reads the reply. The reply is projected
to speech text by `SpeechText` before it is sent: heading/bullet/emphasis/link
syntax is removed, and code blocks and tables are announced once rather than
read token by token. That projection is also what the billed character count
is based on, so Markdown syntax is not paid for.

**Auto-read** is a Settings switch (Settings -> Network & media -> Reply
read-aloud), on the same section as the voice. Enabling it accepts the paid
per-request billing and records the one-time consent. It fires only on the
streaming -> finished edge of a turn, skips a failed/stopped turn, and does not
replay the last answer when a conversation is merely opened. Voice and auto-read
are read from `SecureStore`, so the chat picks up a Settings change on resume.

The manual "text to speech" chat-menu dialog still exists for arbitrary text:
it keeps Play/Stop and Transcribe, and starts from the stored voice. It is a
separate path from the reply action, not a second implementation of it.

The two regeneration paths have different cache behaviour, and the turn's usage
line says so. The final-answer refresh keeps the tool definitions and appends a
transient no-tool instruction after the prefix, so the prefix can hit (measured
`prompt=2148 cache=1920`, 89%). A checkpoint regeneration keeps the tools and
prefix without the instruction; it measured `cache 93%`. A retry that removed
the definitions used to produce `prompt=191 cache=0`, which was a different
request rather than a cache reset. Zero is displayed rather than hidden; the
expanded line shows `from cache N of M`. A multi-round turn sums its rounds, so
its percentage is the turn's cache share rather than any one request's.

The final assistant row carries the turn's changed paths (`changedFilesJson`,
schema v10), computed by hashing the workspace against `start`. They are shown
under the answer and listed in the Rewind confirmation.

`ConversationRepository.deleteSubtree` walks the conversation rows and deletes
the root plus descendants in one transaction; `deleteDescendants` keeps the
chosen boundary and removes what is below it. An empty conversation keeps its
stored title until the next send updates it.

## The stream-inside-the-UI invariants

`AGENTS.md` explains why these are pure functions: a demo reply streams for about
3.6s and a UI dump costs ~700ms, so intermediate states are unobservable at any
sampling rate the tooling allows. Extract the invariant, test that, and use the
device only to confirm the path renders.

### `DeltaCursor` (`app/src/main/kotlin/com/inhuman/ui/chat/DeltaCursor.kt:27-57`)

One invariant: **the slices it emits, concatenated, equal the reply, exactly once
each.** "Send the part that is new" has two ways to be wrong — re-sending a
prefix duplicates the reply, skipping a slice loses text — and after the stream
both look identical in a screenshot. A shrinking buffer is treated as a new
document (`:44-48`), which is what a regeneration or a reload looks like.

`DeltaCursor` holds exactly one number: `sent` (`:27-70`). It used to keep a
`seen` copy of the whole reply as well; the shrink case is decided by `sent`
alone, so that copy was written on every publish and never read — an O(n) copy
of a growing reply, 25 times a second. `initialText` is still never passed by
production code (`ChatViewModel.kt`), even though `DeltaCursorTest` covers it
"as it does after a reload" — no reload path passes it.

### `ContextUsage` (`app/src/main/kotlin/com/inhuman/ui/chat/ContextUsage.kt:34-93`)

Three-case arithmetic, because a ring drawn naively from `used/window` turns
"unknown" into "0% used" (`:3-15`):

1. No window → no percentage at all.
2. A window with nothing measured yet → an empty ring, and `isKnown` is true
   while the fraction is not computable.
3. A real number → `percent` rounds **down** but never shows 0% for a non-zero
   amount, and clamps at 100 (`:59-77`).

`window` treats `0` as absent (`:39`); `summary` degrades to a bare token count
when there is no window (`:87-93`). `TokenFormat` avoids `String.format` on
purpose — Turkish locale (`:129-131`). `UsageLine` follows the same rule through
its `tenths` helper: the speed and seconds figures are built by integer
arithmetic, so a comma-decimal locale cannot bend them.

### `MarkdownText`

While streaming: `rememberStreamingMarkdownState()` plus a manual
`for (snapshot in deltas) streaming.append(...)` loop, because
`collectAsStreamingMarkdownState` exists in the artifact but is not visible
through this module's Kotlin metadata. The channel carries accumulated
snapshots, and `DeltaCursor` slices them. The streaming `Markdown` call is still
**positional** because four overloads defeat named arguments; `components` and
`imageTransformer` are named.

The flicker fix is `retainState = true` on the non-streaming path. The switch to
the plain path does **not** happen when the stream ends: `ChatViewModel` leaves
`deltas` non-null, because the plain path parses asynchronously and a blank frame
was visible at the handover. The finished reply keeps its streaming state until
the row is rebuilt from the database (reopen, branch switch, reload), which has
no deltas and takes the plain path once. `isStreaming = false` is still passed so
the LaTeX rewrite can flush an unfinished formula.

**A rotation mid-stream no longer loses the text received before it.** The delta
channel is a queue with no replay, and a rebuilt composition starts with an empty
streaming state — so `MarkdownText` appends the message's text through a
`DeltaCursor` before it starts following the channel; the cursor emits only what
the renderer does not already have. Since the manifest handles rotation in place
(`docs/07-gotchas.md` B61) a rotation no longer rebuilds the composition at all,
but the cursor still covers every other rebuild (reopening a conversation, a
restored process, branch switch), so it is not redundant. The cursor's rewind
cases have unit tests, but the composition itself has no device observation,
because this happens inside a stream.

**Table cells wrap rather than truncate.** The renderer's 0.45.0 defaults are
`maxLines = 1` and `TextOverflow.Ellipsis` for every cell, so with its fixed
160dp column any cell longer than a few words became "…" — while the table
itself still scrolled horizontally, and scrolling only helps if there is content
left to scroll to. `chatMarkdownComponents` replaces only the `table` component:
the header and row blocks pass `maxLines = Int.MAX_VALUE` and `Clip`. It also
re-supplies the m3 checkbox, because `markdownComponents()` would otherwise fall
back to the base renderer's. Verified on both AVDs: the tablet renders the full
two-line cost cell, and the phone scrolls the same table horizontally and shows
that cell wrapped, not ellipsized.

**Malformed Markdown stays readable, and is never silently rewritten.** If a
finished reply leaves a fence open, `openFence` (`MarkdownFence.kt`) finds the
unmatched opening line and the answer shows a small banner: the rest is being
displayed as code. **Render rest** removes that stray opening fence for the
rendered view only; the Source icon switches the answer to the raw Markdown,
selectable in a monospace block. The stored message is untouched in both cases,
which is the point: a transcript is a record of what the model said, not a
document the app is entitled to repair. Appending a closing fence at the end was
the first idea and is wrong for the shape that prompted this — a model that
writes one opening fence too many and then continues with headings and a table;
the close must be removed, not moved to EOF. `MarkdownFenceTest` covers the
paired, unclosed, info-string and longer-close cases.

**LaTeX is rendered on-device, including while the answer streams.**
`LatexMarkdown` rewrites `$...$` and `$$...$$` into Markdown image links, and
`MathImageTransformer` draws those links with JLaTeXMath-Android at the formula's
own size. The renderer already gives an inline image a real inline placeholder in
a paragraph, which is why this is an image link rather than a second layout path:
text on either side wraps around the formula, and a formula alone in its
paragraph becomes a block. A tall inline construct (a fraction, for example) is
promoted to its own line by the renderer; the sentence order is preserved.

The rewrite must satisfy the append-only streaming parser, so `LatexMarkdown`
withholds a construct whose closing delimiter has not arrived and `finished`
flushes it as literal text at the end. Code fences, inline code, `\$` and
currency-shaped text are left alone. `LatexMarkdownTest` asserts that every
longer prefix of a corpus extends the previous output, which is the property the
parser cannot check for itself. The formulas use bundled fonts only: there is no
network request, and the `.invalid` image host is intercepted before any loader
could see it. The font licences and the GPLv2 linking exception are in
`app/src/main/assets/THIRD-PARTY-NOTICES.md` and are readable from Settings →
Diagnostics → **Third-party notices**.

Mermaid is deliberately out for weight: it needs a JavaScript engine in a
WebView, and a WebView per diagram destroys scroll performance.

### Role-play replies: `RoleplayText`

A conversation with a character card (a role-play scene, or an assistant that
has a card) does not paint the answer with `MarkdownText`. Its text goes through
`RoleplayText` (`app/.../ui/chat/RoleplayText.kt`), which gives the reply the
hierarchy a scene is written in: narration is secondary text, quoted speech is
the normal reading colour, parenthetical or `*...*` actions are secondary and
italic, `**...**` is bold, and a paragraph containing only `---`/`***` is a
hairline scene break.

Two rules are load-bearing:

- **Display-only.** The parser and the renderer never rewrite the message: the
  stored text, the request, the export, the search index and the copy buffer all
  keep the raw reply; the Source toggle still shows it verbatim. The only
  characters not painted are the markup delimiters `*` and `**` -- every Markdown
  renderer hides those too -- and the scene-break marker line. This is the same
  principle as the unclosed-fence repair above.
- **It does not depend on the model obeying a format instruction.** The parser
  recognises the conventions models already write in role-play (`"..."`,
  `“...”`, `「...」`, `（...）`, `*...*`, `**...**`, `---`) and falls back to
  `MarkdownText` when the reply actually uses block Markdown (fences, tables,
  headings, quotes, dash lists). A reply with no conventions at all is simply
  one paragraph of narration -- it is never mangled into looking structured.

The parser is a pure object (`RoleplayTypography`) with a total, linear scan: an
unclosed quote is speech while the reply is streaming and plain text once it is
finished, an unclosed `*` is always literal, and every prefix round-trips to
itself. The composable re-parses each snapshot rather than building a second
incremental renderer: there is no AST and a reply is a few kilobytes, so this is
cheaper than the Markdown path and the live view never has to jump from plain to
styled at the end. `RoleplayTypographyTest` pins the conventions, the
unclosed/streaming cases, the display-only round-trip and the Markdown fallback;
the result was checked on 1280x800, 360x640 and 360x640 at 1.5x font.

**The player's input is plain text, with optional marks.** In a scene the
composer's focused state shows a compact four-chip row -- **Line**, **Action**,
**Director**, **Clear** -- below the text field; an unfocused composer pays no
height and there is no mode to switch. It sits **below** the field on purpose:
Android's own selection toolbar (`Cut / Copy / Read aloud`) floats above the
selection, and a row placed above the field was covered by it on a device --
the first build put it there and the chips could not be tapped reliably.
**Marking does not require selecting text** (2026-12-07): with a plain caret a
chip inserts an empty pair and leaves the caret inside (`「」`, `（）`,
`【导演：】`), so the next typed characters are the marked span, and tapping the
same chip again on the empty pair removes it. Dragging selection handles is the
awkward part on a phone; this makes the common case two taps plus typing. With a
selection the chip still wraps the selected span in `「…」`, `（…）` or
`【导演：…】` and the same chip unwraps it instead of nesting; whitespace at the
ends of the selection stays outside the brackets. **Clear** removes one wrapper
-- at the caret, or the one the selection touches. `SceneInputMarks.kt` is the
pure edit (`applyMark` for a selection, `applyMarkAtCursor` for a caret,
`clearMark` for both), pinned by `SceneInputMarksTest`; the composer tracks a
`TextFieldValue` internally so the caret and selection are known, and an
external `value` change (a queued message, voice text, a follow-up suggestion)
resyncs it with the cursor at the end. The stored, sent, copied, exported and
searched message is the same characters: no syntax is parsed and nothing is
rewritten. What teaches the model the marks is the fixed
`RoleplayPrompt.PLAYER_INPUT_CONVENTIONS` block (one static section after the
scene; Chinese; the player's input format only, not a reply format); design
record: [proposals/rp-input-marks.md](proposals/rp-input-marks.md).

### A scene page: `SceneTheme` and the staged painter

A scene may carry a `stage` (`conversations.sceneJson`; design and decisions in
`docs/proposals/rp-stage-authoring.md`). When it does, the transcript and the
composer are wrapped in `SceneTheme` (`app/.../ui/chat/SceneTheme.kt`), which
overrides the Material scheme and the reading face **for that subtree only**: the
top bar, menus and dialogs keep the workbench scheme, so a scene is a stage
inside the tool rather than a global theme. Everything inside follows because it
reads `MaterialTheme` -- Markdown, code, tables, LaTeX, tool rows, user bubbles
and the composer -- while the type scale, sizes and spacing stay the app's.

The staged painter in `RoleplayText` gives the page its hierarchy: a paragraph
that is only dialogue becomes a block with a thin accent rule, an action
paragraph keeps the page's reading size and takes the secondary colour, prose
gets a two-character first-line indent, a scene break uses the stage's ornament,
and the streaming tail gets a caret. `stage.presentation` picks the layout:
`novel` (the above), `chat`, where the same dialogue paragraph becomes a bubble
on the page's surface with an accent hairline and narration is a muted aside at
the same reading size, or `screenplay`, where a line that starts with `名字：`
becomes a speaker label over its line and every other line is an indented,
muted stage direction. **Type size is the app's and a story paragraph is never
shrunk below the reading size** (2026-12-07): narration, actions and directions
are differentiated by colour, indent and shape, not by a smaller font, because
device use showed that a 14sp serif aside next to 16sp prose reads as "too
small" rather than as hierarchy. Only chrome (HUD labels, panel strip, footer,
usage line, status-page labels) keeps the smaller label sizes. Four axes were
added on 2026-12-01
(`docs/proposals/rp-visual-range.md`): `stage.ground` is a gradient between the
palette's `background` and `surface` (`plain`, `canopy`, `room`), so it cannot
lower the contrast floor; `stage.density` (`compact`, `balanced`, `airy`) changes
only the gaps between blocks and between messages, never the type scale;
`stage.header` (`editorial`, `plate`, `bare`) sets the opening block (left,
centred over a short accent rule, or name-and-rule only); and
`stage.panelPlacement` (`footer`, `header`) moves the status surface above the
composer or under the page header. The scene header (kicker + character name +
premise) is an app-data row above the transcript, and a staged reply drops its
per-message eyebrow because the one speaker is already named once. The page is
capped at `ReadableMeasure` (640dp) and centred, and the composer is capped to
the same column. A scene's composer also speaks the scene's language: its
placeholder is **直接输入即可；选中文字后可标记台词、动作、剧情。** (*Type
normally; select text to mark line, action or director note.*), not "Message the
assistant…", because in a scene the player writes what their character does
rather than addressing a helper, and marking a selection is the optional extra
the paragraph above describes. A stage with `panelValues`
paints a status strip between the
page and the composer (mono labels, values, only filled fields); when the page
has a strip, the model is told to end a reply with one machine line
(`@@state time=...; place=...`), which the painter hides and the turn applies to
the strip after the reply is stored. The line is protocol, not story: copy, TTS
and export remove it too, and the stored row keeps it so the next request
carries the model's own record without a second request or a prompt change. A
stage with `immersive` hides the app bar, gives the window to the page and
floats a back control plus the chat menu over it, so the reader cannot be locked
into a page.

The stage is display configuration: `RoleplayPrompt.renderScene` never renders
it, so changing a page cannot change a request or a cache prefix.
`SceneSettingsDialog` edits the page's vocabulary (mood, texture, sheet, title,
layout, ornament, accent, typeface, ground, density, header, footer, status
placement), the front matter (place, time, epigraph,
attribution), the kicker, the status strip's four values and
the window mode; every row has a default, so a scene with no stage keeps none, and
fields the dialog does not edit are carried over, so saving the story text cannot
delete a page designed elsewhere. The palette row is labelled and every chip
carries a three-band swatch (background, surface, accent) resolved for the
active scheme, so the eleven page materials are visible before a tap. The
appearance section renders a live
`ScenePreviewCard` through the same `SceneTheme` / `RoleplayText` painter the
conversation uses, so a chip change is visible before saving and the preview
cannot promise a page the scene would not draw. Colours are contrast-checked in the engine
(`RoleplayStage.validate`), and an unknown stored value falls back to the default
page instead of failing the scene. The serif face is a bundled Noto Serif SC
subset. The page itself is drawn by `ScenePageFrame`: `texture` is a Canvas
pattern built only from `background`/`surface` (the two colours the contrast
check measures), `sheet` chooses edge-to-edge, a sheet on the surface, or a
comic panel, and `title`/`footer` change only the opening block and the running
foot. The scene picker's shelf is the third presentation of the same card list,
drawing each card as a cover from its own stage; the home Scenes row shows the
first four scenes' palettes as spines from `conversation.sceneJson` (no file
scan). Verified on 360x640, 360x640 at 1.5x font and 1280x800, light and
dark; the 2026-12-01 `ground`/`density` axes and the live preview were verified
on 393x851 (1080x2340 @440), the same phone at 1.5x font, and 1280x800, light
and dark; the front matter, the `plate` header and the header-placed status
surface were verified on 393x851 (dark); the offscreen render is pinned by
`ScenePageRenderHostTest` (light and dark pages from a live activity, capped at
1600px); the v1.2 texture/sheet/title/footer and the shelf were verified on the
same phone in both schemes, at 1.5x font, and on 1280x800;
`RoleplayStageTest` / `SceneSkinTest` pin the vocabulary, the contrast
floor and the light/dark selection.

Front matter is page furniture, not story text: `scene.front` is drawn by
`SceneFrontMatter` between the header and the transcript (a mono place/time line,
a centred epigraph, a right-aligned attribution, then the stage's ornament), and
it is never rendered by `renderScene`. A scene with front matter but no stage
still shows the header, because a furnished page names itself. There is
deliberately no static cast list: `scene.state.people` owns people and a second
list would disagree with the HUD.

On the workshop side the page is designed by the agent: `rp_create_scene` takes
an optional `stage` and an optional `front` inside its `scene` argument (the
vocabulary is documented in the tool schema, the same way `rp_format` documents
the file format), the proposal card renders a small real preview through
`SceneTheme` before the user taps **Create**, and the created scene keeps both.
The page header takes
the character name from the frozen snapshot (`ChatUiState.roleplayName`), not
from the scene title or the live assistant: a scene titled "The lamp is lit"
still shows its character, "The Lamp Keeper".

The agent also gets the page back as **text**, not as a canvas: `rp_preview`
takes the same `stage`/`front` plus a short sample reply, the host paints
`ScenePageSurface` offscreen three times -- phone in the light scheme, phone in
the dark scheme, and a 1280x800 tablet page in the device's scheme (a one-pixel
`ComposeView` added to the activity's decor, drawn to a bitmap, removed again;
the longest side is capped at 1600px) -- and the three JPEGs go into one message
to the turn's vision model with a prompt that labels the views and asks it to
describe the page and report visible layout problems. The result is the model's
reading, prefixed as such, with an explicit "not a guarantee" line; the images
are request payload and are never written into the workspace. The tool spends
one authoring request from the same budget as `trial_run`, and it is absent --
not present-and-failing -- when the user's model cannot see images, demo mode is
on, or the host has no renderer. Free-form drawing is still refused: the agent
may look, not paint.

### The status document, the GM/state passes, and the hidden machinery

A scene may also carry a typed **status document** (`sceneJson.state`,
`SceneState` in `core/engine/.../roleplay/RoleplayState.kt`): scene fields and
people, each field one of five closed kinds (text/number/enum/boolean/list),
plus HUD pins. It is display/context data, not story text: `renderScene` never
renders it, so a state change cannot change a system prompt or cache prefix. The
conversation page paints the pins through `SceneStateHud` between the page and
the composer: every entry is drawn by its kind (a number bar, an enum tag, a
boolean word), present people follow as up to three names plus `+N`, and the
strip carries a visible **Status ›** door. It falls back to the stage's
four-field strip when no document is configured; the chat menu keeps the full
page reachable either way.

The values are maintained by two hidden passes around the narrator turn, through
`ScenePassPrompts`:- **GM recall (before the request).** A short JSON-classification call reads the
  user's message, the last few rows and the cast index and returns at most four
  ids. `RoleplayState.recallNote` turns those into dossiers; the hot state is
  `RoleplayState.hotNote`. Both are appended to **the newest user message only**
  as one wire-only `[App state note -- data, not the user's words]` block: not
  stored, not the system prompt, so the cache prefix is untouched and the stored
  user row keeps exactly what was typed. A failed, slow (4 s) or malformed GM
  answer is an empty recall -- the deterministic state note still goes out and
  the turn never fails.
- **State pass (after the turn).** When the reply has been stored and the turn
  gate released, `launchSceneStatePass` asks the model for
  `{"updates":{"path":"value"},"suggestions":["..."]}`, parses it, merges the
  updates with `RoleplayState.applyUpdates` (numbers clamp, an enum's options
  are suggestions so a story-coined value is kept, unknown paths drop) and
  writes the scene through `storeScene` (no `updatedAt` bump). It runs
  off the turn path, one pass per conversation at a time, and merges onto the
  latest document so an edit made meanwhile is not overwritten. The same answer
  may carry up to three **suggested player lines**: short in-character actions
  or quoted speech the player could send next. `Advice.sanitize` gives them the
  same shape as `suggest_replies` (bullet/numbering stripped, at most three,
  80 characters each), and they are attached to the reply as `ChatMessageUi`
  chips -- transient like every suggestion, never stored, never sent, and a tap
  only fills the composer (`useSuggestion`). They are dropped when the reply is
  no longer the tail, so they cannot appear under a reply the user has left.

Neither pass is an agent: same assistant configuration, no tools, no approval,
no capability. A **scene hides all of this by default** -- reasoning and tool
rows are painted only when the reader turns on the chat menu row **Show thinking
and tools** (`ChatUiState.showRoleplayInternals`, memory-only); the story is what
a scene is for. The scene-settings save carries an unedited `state` over, so
saving the story text cannot delete a status document designed elsewhere.

**The detailed status page** (`SceneStatusPage`) shows the whole document rather
than the pins: a counts line in the header, the scene fields in one
hairline-separated panel (hidden scene fields folded under **Private**), then
people split into **Present** and **Off-screen** groups, each a card with a
presence tag, a bar for number fields, a tag for enum fields (outlined when the
story coined the value), chips for list items and a folded **私有信息** section
for hidden fields. A pinned field carries a small accent dot, so the page
explains the HUD. It opens from a tap on the HUD or the chat menu's **状态页**
row. Its shape follows the window: full screen on a phone, a right-hand pane
over the transcript on a wide window (62% of the window, capped at 640dp) with
the same renderers in both; inside the pane the scene fields and the people
become two columns once the content measure reaches 560dp. It is read-only in
this version -- editing and locking are S3 in the proposal. The values come from
`sceneJson.state`, and **every turn snapshots the document onto its rows**
(`messages.rpStateJson`, schema v33): the user row before the turn, the
assistant row after the state pass. A rewind restores the target user row's
snapshot and a branch switch restores the active path's newest one, so the page
never describes a turn that is no longer on screen. A missing snapshot is "no
state recorded", not an empty document.

**The status page can walk the story's own history.** The same per-row snapshots
feed a timeline (`SceneStateTimeline`): the start state before the first turn,
the state after each completed turn (assistant snapshots; a turn that never ran
the state pass carries the newest document forward with no changed paths, and
only a transcript with no decodable document at all has no stop), and a final
**Current** entry built from the
live `sceneJson.state` -- deduplicated when the live state equals the last
snapshot. The page's header then carries**上一个状态 / 下一个状态** plus a
position label (`第 N 回合 · 共 M`, `开始`, `当前`); switching entries re-renders
the document from that snapshot and marks the paths that changed since the
previous entry (a scene field, a person's field, or presence), display-only. A
**跳到对话** action closes the page and scrolls the transcript to the message
that owns the snapshot, through the screen's existing `jumpToMessageId` effect.
After a Rewind or a branch switch the timeline follows the active path; the page
still writes nothing and makes no request.

**A scene's Rewind is row-and-status only, and a scene can be forked.** Binding
every scene to the permanent workshop made the ordinary rewind gate refuse --
`sharedWorkspace = permanent && conversationCount > 1` exists to protect *file*
rollback, and restoring a checkpoint would replace the workshop tree other
conversations use. But a scene is created with the explicit empty tool list, so
no turn of it can touch a file; `sceneCannotTouchWorkspace` (scene + decoded
empty tool list) is subtracted from both gate computations, and `rollbackTo`
already skips the workspace restore when there is no mutation and no checkpoint.
A scene the user later gave tools keeps the conservative refusal. The other half
of branching is the chat menu's **Fork scene** row: it copies the active branch
(frozen persona, scene and status document, model settings, pinned AGENTS.md,
and every message content field) into a new conversation and opens it, leaving
the original untouched; only the active branch moves, and consent flags, trial
budget, usage and the compaction summary are not copied. A fork of a scene whose
source still owns a temporary workspace gets a temporary workspace of its own.
Design record: [proposals/rp-branching.md](proposals/rp-branching.md).

**The proposal card cannot show what it is offering, so it opens a full preview.**
`rp_create_scene` returns a `SceneProposal` card whose body is a header and a
thumbnail; everything else the scene will contain -- the world/premise/format
text, the card's description and greeting, and the typed status document -- is
only visible through **预览**. That page (`SceneProposalPreviewPage`) renders the
page exactly as the created scene will (stage header, greeting, the same
`SceneStateHud` the conversation page paints), the status document through the
same `SceneStatusColumn` the status page uses, and the story/card text in full
with an explicit *not set* for every blank field.
It is read-only: **Create** is still the ordinary creation path and nothing on
the preview writes. Phone full screen, wide-window right pane, like the status
page.

**A scene may open with a questionnaire instead of straight into the story.**
`sceneJson.opening` (`SceneOpening`) is authored by the user or the workshop agent
and rendered by the app once, before the first user turn: text, a closed choice,
or a boolean, each with a required flag, an optional default and a target
(`userPersona`, or a typed state field). Required questions gate **Begin**; if
every question is optional the sheet offers **Skip**, and skipping still consumes
the form so it never asks again. Submitting goes through the view model's
`submitSceneOpening`, which applies the answers with
`RoleplayOpening.applyAnswers` (persona lines / `RoleplayState.applyUpdates`) and
saves the scene without the opening. The sheet is blocking but writes nothing
itself, and the proposal preview shows the same questions before Create. Answers
reach the narrator through the scene's `userPersona` and the wire-only state
note -- there is no extra message or request.

## The chat screen

`app/src/main/kotlin/com/inhuman/ui/chat/ChatScreen.kt`.

### Message text size

Settings → Display → **Message text size** has four steps (`ChatTextSize`:
Small 0.88, Standard 1.0, Large 1.16, Extra large 1.32). The step is held at the
app root (`LocalChatTextSize`, stored as `chat.text_size`), so a change repaints
an open conversation on the next frame.

It is applied as a **local font scale**, not a second type scale: the
transcript's lambda wraps the list in `CompositionLocalProvider(LocalDensity
provides Density(density, step.applyTo(fontScale)))`. Every `sp` inside the
transcript follows, line heights included, and a system accessibility scale is
multiplied rather than replaced (clamped to 0.5–3.0). The header, the composer,
the dialogs and the tool picker keep their own sizes: enlarging the reading
column must not also enlarge the controls around it. `ChatTextScaleTest` pins
the order, the stored-name round-trip and the clamp.

### Narrow reads

Nothing collects the whole state; each value is subscribed individually with
`fieldOf`, so a change to one field invalidates the scopes that read it rather
than the screen. `messages` is read inside the transcript's own lambda, and the
composer's draft and staged attachments are read inside `ChatBottomBar` — a
keystroke must invalidate the composer, not the screen body.

The per-message callbacks passed to `MessageBubble` read the latest transcript
through `rememberUpdatedState` rather than closing over the list instance, so a
reply growing does not make every visible row's lambda arguments change.

`parsedMarkdown` is a pre-parse for rows that will actually read it: only
messages with no delta channel. A streaming row takes the incremental path in
`MarkdownText` and returns before it consults a parsed state, so parsing each
intermediate prefix was work whose result could not be observed — and the map
retained one AST per prefix for the life of the screen.

### Layout, and where the axis breaks

The transcript is a `LazyColumn` with `comfortableGutter()` padding and
`Space.BetweenMessages` between items, capped at **900dp** and centred on the
window. A new conversation gets a left-aligned welcome panel inside the same
measure: provider, model and workspace are read as metadata rather than as a
chat greeting.

**Assistant answers are the document, not a bubble.** User messages are capped
at **560dp** and aligned to the end, with a `YOU` label and a hairline-bordered
surface. An assistant reply has no bubble, no background and a **900dp** measure:
prose, code and tables get room, but a 1,200dp line is not allowed to become a
wall. Tool-result rows use the same 900dp measure. The composer and error row are
centred at 900dp too, so on a tablet the transcript and the input share an axis.

The 640dp `ReadableMeasure` still governs forms and settings screens; the chat
column is wider because it contains code and tables, not just prose. The cap was
inert at seven other sites; all now constrain first and fill second, and the
576dp tablet measurement is in [07-gotchas.md](07-gotchas.md) B5.

### Finding and moving inside a conversation

The app bar carries **search**, **Files** (direct access to the conversation's
workspace browser), **new conversation** (`+`) and **More** (`⋮`). On a
compact-width window with large text (`usesHeaderOverflow`), search and new
conversation fold into the top of the **More** workbench dialog so the bar stays
at two icons and the conversation title and model line remain readable. The
**More** button opens `ChatWorkbenchDialog` (a `WideDialog` rather than an inline
`DropdownMenu`), showing a workspace/session-mode metadata summary, section
filter chips (**All**, **Conversation**, **Inspect & settings**, **Files &
export**, **Media**), and the grouped actions (`01 / Conversation` first,
`04 / Media` last). The turn index is a strip above the transcript rather than
an overlay: a chip pinned to the top-right would sit on the first user bubble.

- **Export** lives in the same overflow: one conversation as Markdown (a dialog
  chooses whether tool calls and results are included), a **conversation bundle**
  (`.zip`), and its workspace as zip. Export uses `ACTION_CREATE_DOCUMENT`, so the
  user chooses the destination; **Share** writes the same Markdown to a cache
  file and opens the system share sheet, with no server involved. The Markdown
  includes reasoning and attachment paths but not attachment bytes; the zip is
  the plain files, not an encrypted backup (`WorkspaceZip`, docs/05). The
  permanent-workspace detail menu offers the same zip, because a workspace can
  exist with no conversation to reach it from.
- **Conversation bundle** is the move, not the read: `conversation.json` keeps the
  active branch's messages with reasoning, signatures, provider state, tool calls
  and results, and `files/` carries the attachment bytes. Branches are
  deliberately absent — a conversation has one visible transcript. **Import
  conversation bundle** lives under Create: it creates a new conversation under
  the local default assistant, copies only the attachment paths the bundle's own
  messages reference through `WorkspaceTransfer`, and replays the messages in
  order. A bundle that cannot be decoded, or that has no messages, is refused. The
  codec and zip reader are in `ConversationBundle.kt` /
  `ConversationBundleZip.kt`; the zip reader caps the JSON, each file and the
  total, and drops unsafe entry names rather than resolving them.
- **Upload conversation** is a separate item with its own preview, not an
  export option: it names the configured server, says that the body is the
  transcript in plain Markdown, and has a tool-result checkbox that is **off by
  default** because a tool result can contain file or document text. The server
  has no authentication, so the dialog says LAN/Tailscale only. The upload is
  one explicit `POST /conversation`; the preview also says image bytes and
  attachment bytes are absent. The conversation endpoint is separate from the
  diagnostics `/log` because the bodies have different privacy contracts
  (`docs/10-diagnostics.md`).

- **In-conversation search** is a full-screen dialog, not an inline row. An
  inline bar plus the IME, the turn strip and the composer left no transcript
  at 640×360; the dialog owns its own window and inset handling instead. It
  reads the loaded transcript, not the database. `searchConversation` and
  `userTurnsOf` live in `ChatSearch.kt` and are pure list functions, so the
  match order and the "which row does this index mean" question are tested
  without a device. Tool results are skipped, matching the home screen's global
  search; reasoning is skipped because it is collapsed and a hit there would
  open a row whose text is not visible. The dialog lists the matches with a role
  label and a snippet; tapping one closes it and jumps to that row.
- **Turn jump** lists the user rows, numbered from one, with the first
  non-empty line as the preview. Tapping one scrolls to the question, not to the
  footer of its answer. The current turn is derived from
  `firstVisibleItemIndex` minus the compaction/compacting items.
- **New conversation** asks `ChatViewModel.createNewConversation`, which reuses
  the current assistant and shares the workspace only when it is permanent. A
  temporary workspace belongs to exactly one conversation; a new one gets its
  own. The callback carries the new id to `MainActivity`, which changes
  `openConversationId`; the old view model stays alive if its turn is still
  streaming.

The transient highlight now has one owner: a `LaunchedEffect(highlightedMessageId)`
clears it after 2.4s. The scroll effects only set the id, so a message arriving
during the delay cannot cancel the clear and leave a row highlighted forever.

### Message actions, and copying what is on screen

`ChatScreen.kt` (`MessageBubble`, `MessageActionsSheet`). Since 2026-12-02 a
**long press on a message** opens a bottom sheet of named actions; the icon row
below a reply is kept, so the sheet is a second path rather than a replacement.
The sheet is built by the transcript item, which is the only scope that still
knows the turn, the last-user/last-assistant ids and whether rollback is
available; the screen only stores the target and renders the sheet.

- **Assistant reply**: Copy reply, Show Markdown source / Show rendered,
  Select text, Speak, View raw JSON (turn tail only), **Answer again** (the
  latest assistant row, not while a reply streams), Rewind. A missing action is
  omitted, not disabled. The action row's button says the short **Again**; the
  sheet and the Rewind dialog spell it out.
- **User message**: Copy message, and **Edit your message** for the latest turn
  root when rollback is available. Edit goes straight to the same rollback
  confirmation Rewind used, so it is two taps instead of three; the picker is
  unchanged for the other restart points.
- Long press is disabled while a reply streams and on tool-result/proposal
  rows. Inside selection mode it is disabled so it cannot fight text selection.

**Copy is what the message shows, minus app data.** The app's copy actions
(whole reply, user message, select-text) route through the same visibility rule:
assistant prose has the hidden `@@state field=value` trailer stripped
(`sceneStateVisible`), while a user message is copied verbatim — a line they
typed that begins `@@state` is their text, not app data. The complete assistant
reply has its own icon on the action row; a user message's raw text is copied
from the sheet. Fenced code blocks get the Markdown renderer's own per-fence
copy control in the code-block top bar (`multiplatform-markdown-renderer`'s
`MarkdownCodeTopBar`), which is why the sheet does not add a second copy-code
row: per fence is what a reader wants when a reply has two snippets. Source
view's native selection copies the raw text it displays. A copy the app
performs shows an in-app **Copied** snackbar; the renderer's own control relies
on the platform clipboard feedback.

**Select text** replaces the rendered Markdown with the message's plain text in
a `SelectionContainer` for that message, plus a hint and Done. The trailer is
stripped there too, and the fence-repair row is hidden. This exists because the
Markdown renderer's text is not selectable as a whole; copying a paragraph
needed the (whole-reply) copy button or Source view.

The three reading modes (source, select, and the sheet) are screen state keyed
by message id, not per-row `remember`: a branch switch gives the message a new
id, and the screen-level state is what lets the sheet drive a row that is
already composed. A reply that is still streaming cannot be selected or copied
as a whole, because its text is still changing.

### Window ratios, not just width

`WindowFrame` (`core/design/.../Layout.kt`) classifies both axes:
`Compact/Medium/Expanded` width (`<600/<840/≥840`) and height
(`<480/<900/≥900`), plus font scale. The derived facts are the ones the shell
actually asks: `isCompact` if either axis is phone-sized, `usesTwoPane` only for
Expanded width with at least Medium height, and `usesFab` only for Compact width.

That fixes two concrete failures found by running the matrix:

- **16:9 landscape phone, 640×360.** Width-only logic called it a tablet and
  produced a two-pane rail with almost no vertical room. It is now a single
  pane, with Create in the header rather than an overlapping FAB.
- **700×700 square foldable.** Width-only logic also gave it the tablet shell.
  It is now a single pane; the header has Create because a FAB over a short list
  covers a row.
- **360×640 @ 1.5× font.** Three 48dp header destinations plus the wordmark
  pushed Settings off-screen. The header now uses one overflow menu when
  `usesHeaderOverflow` is true.

`WideDialog`'s body ceiling is derived from the window height instead of a fixed
420dp, so a form opened in a 360dp-tall landscape window still has visible
actions. The reserve is 220dp: with 180dp the title, surface padding, content
padding and action row together still pushed Cancel/Save below a 360dp-tall
window edge, which a landscape screenshot showed. Since B38 every
`AlertDialog` body follows the same rule through `dialogBodyMaxHeight(cap)` in
`core/design`, so the SSH consent's Allow — and every other dialog's action
row — stays inside a short window too ([07-gotchas.md](07-gotchas.md) B38). The Wire sheet uses
`isCompact` for both its field layout and its height, which is why a wide, short
window stacks fields rather than trying to draw tablet columns.

The full matrix is part of verification, not an optional extra:

| Case | dp | expected shell |
| --- | --- | --- |
| 16:9 phone portrait | 360×640 | single pane, FAB |
| 20:9 phone portrait | 360×800 | single pane, FAB |
| 16:9 phone landscape | 640×360 | single pane, header Create |
| square foldable | 700×700 | single pane, header Create |
| 4:3 tablet | 1024×768 | two panes |
| 16:10 tablet | 1280×800 | two panes |
| large font phone | 360×640 @ 1.5× | overflow destinations |

A single AVD can stand in for a ratio with `adb shell wm size WxH` +
`adb shell wm density DPI`, then `wm size reset` / `wm density reset`; that is a
supplement to the two device profiles, not a substitute. The tablet AVD's GL
failure and the resized-phone workaround are
[07-gotchas.md](07-gotchas.md) C12.


**The composer must not consume `safeDrawing` before `imePadding()`.** That
inset includes the IME; consuming it first left the composer under the keyboard.
This was found by opening the keyboard, not by reading the modifier chain.

### Scrolling

The transcript has a **follow intent**, not an `atBottom` condition alone.
`followLatest` starts true; any nested-scroll source except `SideEffect` turns it
off, and so does a `DragInteraction.Start` from the list's own interaction
source. The old code compared only `NestedScrollSource.UserInput`, but current
Compose reports a drag/fling as `Drag`/`Fling`, so following stayed on during a
manual scroll and the list snapped back. Following is turned back on only when a
gesture/fling ends at the bottom, never because a fast fling passed through the
bottom for a frame. A `programmaticScroll` flag keeps the app's own scroll from
being mistaken for a user gesture.

**The interaction source is the second detach signal.** A fling whose first
nested event arrives with a zero delta, or from a source the connection treats
as ours, used to leave `followLatest` true; a reply finishing then pulled the
reader to the newest turn ([07-gotchas.md](07-gotchas.md) B33). Collecting
`LazyListState.interactionSource` and clearing following on
`DragInteraction.Start` closes that gap; programmatic `scrollToItem`/`scrollBy`
do not emit a drag interaction, so the app's own scroll is unaffected.

**The first-index jump was a Markdown first-measure jump, not a fling.** The
0.8.6 frame log samples once per frame and records the pixels actually scrolled
in that frame plus every visible item's size. On the emulator, assistant item
`9c841108` grew from 380 to 3,864 px with `delta=0`; the row had been parsed from
an effect, so `LazyColumn` measured a short placeholder first. All fling speed
and distance caps were reverted in 0.8.6; they changed the feel without fixing
the layout ([07-gotchas.md](07-gotchas.md) B34).

0.8.8 fixes the first measure: the finished path calls the core `Markdown`
overload with `immediate = true`, which parses in the composition. The first
`LazyColumn` measure is the final height, so the row does not grow after it is
placed. The emulator log shows `lastSize=3778` on the first frame and no
`resized` line for the item. The streaming path is unchanged.

0.8.9 moves the finished parse off the composition: `ChatScreen` parses each
distinct answer on `Dispatchers.Default`, caches the resulting `State` by text,
and `MarkdownText` renders the ready state; a miss falls back to
`immediate = true`. The per-frame scroll sampler and the scroll/turn `Diag`
writes were removed, because they ran on the main thread at exactly the moment a
user message crossed the viewport ([07-gotchas.md](07-gotchas.md) B35).

**Only a vertical drag counts** (`detachesFollow`, `ChatScreen.kt`). A code
block wider than the screen scrolls sideways; that drag reaches the parent
connection with `y == 0`, and before the check it turned following off and put
"jump to latest" over a transcript that had not moved. Found by swiping a long
fence on the 360dp emulator, which is also why the predicate is a pure function
with its own test (`FollowScrollTest`): the bug leaves no mark in a screenshot.

One stable layout observer replaces the old effect keyed on message count, text
length, last-item height and offset. Those geometry keys changed *because of*
the programmatic scroll, cancelling and restarting the effect — the visible
jump/skip. The observer conflates layout changes and scrolls only while
`followLatest` is true, no programmatic scroll is running, the user is not
scrolling, and the list is not already at the bottom. This also covers opening a
long conversation before its first layout has been measured.

When the newest row is already visible, `scrollToLatest` does not call
`scrollToItem`: that aligns its top with the viewport top and the following
`scrollBy` has to run back down, which used to jump on every streaming tick.
When `followLatest` is false, a `FilledIconButton` with a down arrow overlays the
transcript's bottom-end; it sets `followLatest = true` before walking forward in
finite `scrollBy` steps.

The button is gated on **`!followLatest`**, not **`!atBottom`**. During a stream
the growing last row moves below the viewport between automatic scrolls, so
`atBottom` alternates and the button appeared/disappeared on every token. The
intent flag stays true across content growth; only user input releases it.

### Errors are actions

Before the error banner exists, a transient provider failure is retried
automatically: `ChatEngine` re-sends the **current round** up to five times
(`RetryPolicy`), with 1 s → 15 s backoff and jitter. A round is the unit because
it is the last point at which no tool from that attempt has run; a retry can
never replay an earlier round's write. Only HTTP 408/425/429/5xx, an
`IOException`, and known transient messages qualify — authentication, billing,
context overflow and certificate failures go straight to the banner.

The failed attempt's text is discarded rather than continued. The row clears its
parts and swaps its `deltas` channel for a new one (the incremental Markdown
state is keyed by channel identity and cannot be rewound), then shows
**"Connection problem. Retrying n/5…"** beside the spinner. The message is transient
and never persisted. If all five re-sends fail, the last error is shown with
**"Still failed after n automatic retries"**, and the ordinary **Retry** button still
offers one more deliberate attempt. Pressing **Stop** during the backoff cancels
the turn exactly like any other stop.

`chatErrorAction` maps the provider/turn error string to one recovery:
`Retry`, `CompactAndRetry`, or `OpenProviderSettings`; the raw message remains
available under **Copy details**. The classification is conservative — an
ordinary UI error gets no action. **Retry** calls `regenerate()`, which keeps
the tool definitions for the cache prefix but suppresses tool calls, so a
failure after a write cannot execute it twice. **Compact and retry** persists
the summary before retrying, so a second failure does not throw away the paid
summarizer work.

A stopped turn is not an error banner: the partial answer keeps the
`STOPPED_MESSAGE` footer, and that footer carries a **Retry** button next to it.
It calls the same `regenerate()` path, so a deliberate Stop does not force the
user to retype the message and does not re-run tools.

### Follow-up suggestions

Follow-ups are a **tool**, not a block appended to the answer. The tool is
`ToolCatalog`'s `suggest_replies` (`paid = true`, `optIn = true`), and it is
gated twice:

- **Settings → Display → Follow-up suggestions** (`chat.suggestions_enabled`,
  **off by default**) makes the tool visible to the pickers and the approval
  table. While it is off the row is absent, not greyed.
- The assistant must then select `suggest_replies` explicitly. A null "all"
  selection never includes it (`ToolCatalog.permits` requires the name), so a
  new release cannot start spending an extra request in conversations that
  never chose it.

The assistant's tool call runs in the main turn, after the answer. The engine
executes it, persists its result like any other tool result, and stops because
`SuggestRepliesTool.endsTurn` is true — the suggestions are the result, and
sending it back to the model would only make it repeat them in a second
full-history round.

The tool's executor makes one completion against the assistant's suggestion
model (`suggestionProviderId`/`suggestionModel`/`suggestionPrompt`/
`suggestionFormat`, all on `agents`; null means inherit the assistant's). The
request carries only the last question and the finished answer, `thinking =
false`, `maxTokens = 300`, and a 10 s timeout. Its output is text lines or an
`emit_suggestions` tool call, whichever the assistant chose; the tool sanitises
either through `Advice.sanitize` (trim, strip bullets/numbering, cap at 3, 80
characters each, de-duplicate) and returns `{"suggestions":[...]}`. A missing
answer, a timeout, a provider failure or malformed JSON produces an empty list —
never a failed tool call, because the answer has already been delivered.

`ChatViewModel` reads the result when `ToolCallResult` arrives and sets
`ChatMessageUi.suggestions` on the answer row; the chips live there and
`useSuggestion` still only fills the composer. The result is persisted, so the
transcript keeps both the call and the list; the chips themselves are not
re-derived after a reload. `isInterruptedTurn` treats a `suggest_replies` tool
result at the tail as a finished turn, not as half a round asking for
**Continue**.

The extra request is shown where it is chosen: the PAID badge beside the tool
name, the billing notice above the tool list, and the assistant editor's own
sentence. It is one extra request per answer that calls the tool, not per turn
in general.

### Search and jump-to-message

Home's search field searches conversation titles and user/assistant text through
`ConversationRepository.search` (escaped `LIKE`, newest first; title matches
first, inactive branches excluded). Tapping a message hit opens the conversation
with `focusMessageId`; `ChatScreen` waits until the list has measured, disables
follow, scrolls to that item and keeps a subtle primary-tinted band for 2.4 s. A
title hit has no message id and opens the conversation normally.

### Wire inspector

`WireSheet.kt`. The chat menu offers **Preview next request** and **Inspect last
request**. The transcript has **one `{}` action per completed turn**, on its
final assistant row; the sheet lists every assistant round of that turn, so a
five-round tool turn no longer shows five wire buttons. The sheet is a readable
projection of the real body, not a second serializer:
`ChatProvider.previewRequest` must call the same builder as `stream`, and the
last body is kept in `ChatViewModel.wire` in memory. It shows:

- request parameters (`model`, `stream`, `thinking`, `reasoning_effort`,
  `stream_options`, `user_id`);
- the composed system message split into assistant prompt (including any
  role-play sections), workshop context (only in a non-scene workshop
  conversation), the compaction/continuous summary, and workspace instructions
  (`AGENTS.md`), in that order. The labels are **Assistant prompt**,
  **Workshop context**, **Earlier conversation summary** and **Workspace
  instructions (AGENTS.md)**;
- tool names, descriptions, typed parameter tables and an optional raw schema;
- numbered messages with role, text, `content: null`, `reasoning_content`,
  `tool_calls` (call id, name, parsed fields, raw arguments) and linked
  `role: tool` results.

Long system blocks, message bodies, reasoning, tool results and arguments are
collapsed to a few lines with **Show more**. An expanded block is bounded to
240dp with its own scroll and puts **Show less** at the *top*, so leaving a long
prompt no longer requires scrolling to its end. Images are shown as
`[image data URL · base64 omitted]`; raw JSON also redacts the data URL. A
**Raw JSON** toggle remains available for protocol work, and every sheet has
**Copy JSON**. Demo mode has no provider body and says so rather than inventing
a fake request.

The `{}` action shares the existing bottom action row (source, copy, rewind)
when that row exists, so the turn footer adds no extra line; a tool-only final
round with no text and no rewind uses the assistant header instead. The old
separate **View wire format** text link inside the tool list was removed as a
duplicate, and the action is no longer gated on `toolCalls`: `content`,
`reasoning_content` and `tool_calls` all need the same inspector.

On compact widths the sheet switches from parameter tables to stacked
key/value blocks, so a search query is not squeezed into a ribbon beside a fixed
label column. Tool calls lead with the tool name and a shortened call id; the
exact id remains in **Raw JSON**. The sheet is capped at `Layout.ChatMeasure`
on a tablet rather than spanning the whole 1280dp window. The phone header puts
**Raw JSON** and close beside the title and moves the subtitle onto its own line,
because the previous row wrapped both.

The request snapshot is deliberately not persisted: it is a view of one
in-flight/last request, not another copy of the transcript. The assistant raw
view is reconstructed from the already-persisted `toolCallsJson`, so it survives
a reload.

### Workspace instructions (AGENTS.md)

A root `AGENTS.md` in the conversation's workspace is read on the conversation's
**first request** and pinned to the conversation row (schema v21). From then on
the stored block is appended to the end of the system message, after the
assistant's prompt and the compaction summary, and the file is not re-read. New
conversations pin the file as it is when they start. This is the coding-agent
convention with conversation-level stability: the model could read the file with
`read_file`, but only if it thought to, and a later edit cannot rewrite an
ongoing system prompt.

It is workspace content, not a capability. It cannot add a tool or change an
approval/SSH grant, and the block says so; the guarantee is still structural,
not the sentence. The agent **may** write the file (the user's choice): that
affects new conversations or an explicit reload, not the current one. The
changed-files footer still records the file and Rewind restores it.

`WorkspaceInstructions.kt` reads it through `SessionWorkspace.resolve`, so a
symlink is refused like any other agent path. It caps the file at 16 KiB, cuts
at the last newline inside the cap, refuses a single 16 KiB line, normalises a
BOM and CRLF, and treats missing, blank, binary and unreadable files as "no
block". The absolute workspace path never appears. The rendered block (header,
body, end marker) is stored whole, so a later change to the header does not
rewrite existing pins.

The pin is taken in `ChatViewModel.pinWorkspaceInstructions` before the engine
copies the message list; a preview does not pin, so it shows what the next turn
would pin. A missing workspace or a failed write leaves the conversation
unpinned and the next turn retries; a missing file pins `""` deliberately, so
adding one later needs the explicit reload. The chat menu shows
`AGENTS.md · N chars, pinned` and **Reload AGENTS.md**; the reload replaces the
pin and is the only way an edit reaches an existing conversation. It changes the
system message, so the next request is one deliberate cold start
([03-ai-provider.md](03-ai-provider.md)); an edit alone now costs nothing in the
conversation where it was made, and a new conversation is cold anyway.

**A workspace switch does not re-read the block** ([05-files-sandbox.md](05-files-sandbox.md),
[07-gotchas.md](07-gotchas.md) A35): a conversation with a turn keeps the text it
pinned, because that text describes its transcript and its cache prefix. A
conversation with **no messages** is the exception: it has never pinned one for a
request, so the switch clears the row (`workspaceInstructions` is dropped in the
same UPDATE as `workspaceId`) and the first message pins the new workspace's
file. The switch itself never writes a pin.

### The workshop's trial runs

A non-scene workshop conversation also gets `trial_run` (`docs/03-ai-provider.md`,
`docs/13-product.md` #13): it runs one system-prompt draft against one user
message through the turn's provider and returns the rendered system, the reply
and the usage. The first call in a conversation asks once, and the dialogue
lets the user choose the grant -- 24 model requests (the default), 100, or no
limit at all -- persisted in `conversations.trialBudgetRemaining` /
`trialBudgetUnlimited` (schema v31 and v39); the chat menu shows **Revoke
rehearsal budget** while a counted batch has any left or an uncapped grant is
in force. The model defaults to inheriting the assistant; the assistant editor's
**Rehearsal models** list can pin one model or offer a candidate list, and the
agent may only choose inside that list. The draft is not saved and the request
carries `tools = emptyList()` -- `docs/07-gotchas.md` A37.

The same conversation also gets `rp_rehearse` (`docs/proposals/rp-rehearsal-subagent.md`):
a bounded player subagent plays the user's side for up to three rounds while the
host answers as the character through the real `RoleplayPrompt` projection, then
returns the transcript, the player's observation (labelled not-evidence) and the
requests spent. It is a **subagent run inside one tool call** -- one child, serial,
non-recursive, with exactly one host-constructed tool (`speak`) -- and every
provider request spends one unit of the same budget. The child's messages never
reach `messages`; only the outer tool result is persisted, so the transcript
cannot manufacture tool calls the parent model never made. The character wire is
the one a created scene sends, minus the session machinery (brief/recall, GM and
state passes, `AGENTS.md`, opening); the result says what was not simulated.
`docs/07-gotchas.md` A44 is the invariant.

The same conversation can read conversations the user **shared** with it
(`docs/proposals/conversation-references.md`). The chat menu's **Share
conversations with the workshop agent** row opens the sheet: the user picks the
user's other conversations and, per conversation, a turn window (blank means
unbounded), and reads the disclosure -- the selected text, a scene's frozen
card/scene and the current status document travel with this conversation's
provider request. Save replaces the whole set; an empty set removes the helper
next turn. `read_conversation` is host-appended only while the workshop row
names something: `action=list` returns just the shared ids, titles and windows,
`action=read` returns player/narrator text on the active branch inside the
window (plus the frozen material for a scene), and a read outside the window, an
unshared id or a deleted conversation is refused -- it cannot enumerate or name
anything the user did not share. The result is capped and names the next
`from_turn` when cut; `persistedContent` keeps one line so the shared text is not
re-sent on every later request. `docs/07-gotchas.md` A45 is the invariant.
### Workshop context

A non-scene conversation in the built-in workshop gets one more system
paragraph, written by the host, beginning `Workshop context:`. It is **one text
for both jobs** the workshop serves: role-play authoring (a card written with
`rp_format`, checked with `rp_validate` when that helper is attached, and a
scene prepared with `rp_create_scene`) and app-configuration drafts (the
`app_*` helpers that read assistants, `AGENTS.md` and the saved-prompt library,
and prepare a draft). It also names the scene-page vocabulary: a styled page is
an optional `stage` on `rp_create_scene`, its fields are documented by
`rp_format`'s STAGE section and validated by the tool, and the model must not
write HTML, CSS or pixel values for it. It says that this is the workshop and
not a scene, and
that nothing prepared takes effect by itself — a scene proposal creates nothing
until the user taps Create and open, a draft only opens an editor prefilled
until the user saves there, and a saved-prompt proposal is written only when the
user taps **Save to prompt library**. That is needed because a fresh workshop
has no `AGENTS.md` and the tools' own descriptions do not say what situation the
conversation is in: without the sentence a model can start narrating a scene
that does not exist, or announce a configuration change nobody saved.

`WorkshopPrompt.kt` derives it from `workspaces.kind` and the conversation's
scene state (`roleplayActive`); a scene gets none, because it has its own
role-play prompt and the workshop is not a mode it can switch back into. The
text is the same on every turn, so it needs no pin and does not move the cache
prefix; it is appended after the assistant prompt (and the role-play sections
and continuous-session instruction when they exist), before the compaction
summary and the pinned `AGENTS.md` block. It is content, not capability: it
cannot add a tool, an approval or a grant (`docs/07-gotchas.md` A31). The wire
inspector labels it **Workshop context** and splits it away from the prompt, the
summary and the file block.

### The approval dialog

Modal. `onDismissRequest = declinePendingCall`, so Back and an outside tap both
**decline** rather than leaving the call pending. The body is a sentence from
`describeCall` plus Allow / Decline. It also prints the arguments in monospace
on purpose: the arguments are the one place a user can see what a call will
actually do. (The comment above the dialog once claimed raw JSON was
"practically useless" while the code printed it seven lines below; `docs/07` C
carried the contradiction until the comment was rewritten to match the
behaviour.) For the SSH tools the view model
supplies `PendingApproval.details` instead: host, port, user, auth **type** and
the operation (command or the two transfer paths), never the password or private
key.

The dialog also names the rule that produced it (`PendingApproval.rule`,
localised from `PolicySet.resolve`) and states the ten-minute timeout. Before
this, "why is it asking?" and "how long will it wait?" had no answer on screen;
a user who walked away came back to a turn that had been spinning for as long as
the process lived.

`describeCall` special-cases `delete_file`, `write_file`, `extract_archive`,
`web_search`, `web_fetch`, `ssh_exec`, `ssh_upload` and `ssh_download`; the web
tools also say "(paid search/fetch API)", because an approval prompt is exactly
the moment the cost is worth repeating, and SSH names the host and first 160
characters of the command or the source/destination paths. Everything else falls
back to "Run <name>?".

The arguments block is capped at 40% of the window height and scrolls. It was
unbounded, and a `write_file` call carries the whole file in `content`: on a
phone the arguments then pushed Allow and Decline off the bottom of the screen,
so the dialog whose entire purpose is to make someone read before answering was
the one where the answer could not be given. The cap follows the window height
rather than a constant so a landscape phone does not spend its whole height on
it.

### When the workspace self-check fails

`InhumanApp.onCreate` records the fence report before the first activity. A
failed report adds a persistent strip above the transcript (`ChatScreen`), with
a details dialogue listing each assertion and its reason; it sits outside the
scrolling list on purpose, because it changes what every turn can do. The same
flag is passed to `ChatViewModel`, which builds no workspace-dependent tool, and
to the tool pickers, which omit them rather than grey them. A stored selection
keeps the names, so a later healthy start restores the capability without the
user re-picking it.

### The SSH consent dialog

Separate from the ordinary approval dialog, deliberately. It is a capability
grant, not a question about one call: the text says the agent can reach **any**
host it is given credentials for and will not ask again in this conversation.
It shows the first command or transfer, warns that remote damage can be
irreversible, and warns that a pasted password/key goes into the conversation and
to DeepSeek (while a workspace key file is read locally). The checkbox is required
before "Allow SSH"; Cancel and Back both decline.

The body follows the selected tools. `ssh_exec` present -> "run any command";
`ssh_upload` without exec -> read/download/upload, explicitly "cannot run
commands"; only `ssh_write_file` -> text-write body; only probe/list/read/download
-> read-only text, no upload and no arbitrary commands. The warning changes with
it, so a read-only grant is not told that the agent can delete data or stop
services. Adding `ssh_exec`, `ssh_upload` or `ssh_write_file` to a grant that did
not have it clears `sshAllowed`, so the next call asks again; adding `ssh_probe`,
`ssh_list` or `ssh_read_file` does not.

The checkbox sits **above** the long warning, not after it. On a phone the body
scrolls; with the checkbox last it fell below the fold, so "Allow SSH" was
disabled with no visible reason. Verified at phone width and on the pad.

### The URL-download consent dialog

`DownloadConsentDialog` follows the same layout rules: the URL is shown in mono
on a tinted block, the checkbox is above the scrolling warning, and the confirm
button says "Allow URL downloads". Its warning is about the outbound channel
rather than remote damage: the app fetches a public https URL the agent names,
so the request itself can carry data out. The dialog appears once per
conversation; after that the tool follows ordinary `ToolPolicy`, and the chat
menu can revoke the grant.

### SSH limits

Settings → **SSH limits** has four chip rows: command timeout, output per
stream, directory rows and text read. They are user ceilings, not defaults; the
agent can pass a smaller value to `ssh_exec`/`ssh_list`/`ssh_read_file`, and a
missing value uses the app default. Values above a ceiling are clamped and the
result starts with `limits: ...`. `ssh_probe` has no limit arguments and uses the
defaults. The settings are global and are read again for every turn, so a change
applies without reopening the conversation.

### Conversation tools

Chat overflow -> **Conversation tools**. The sheet lists
`conversationToolPlan(sshEnabled, agentTools, conversationTools)`: the assistant's
tools plus the conversation's existing ones, filtered through
`ToolCatalog.visible(sshEnabled)`. It shows the same badges as the assistant
picker, and the footer warns when a selected tool is remote or irreversible.
Apply writes `conversations.toolsJson`; Cancel changes nothing. The row is
disabled while a turn streams, and `ChatViewModel.setConversationTools` refuses
the call as a second guard. Changes apply to the next turn, not the request
already built.

There is **no second confirmation dialog**. The sheet plus Apply is the
deliberate action; adding a modal on top would be the per-change approval this
project avoids. The rule that matters is that the model cannot call anything to
change the set. The ceiling is why a conversation cannot invent a tool its
assistant never had; restoring an old tool the conversation already held is
allowed. A stored remote name survives an edit made while SSH is off, so
switching SSH off does not silently forget the selection. The assistant row
behind the ceiling is re-read when the screen appears and before every turn, so
a tool checked on the assistant while a conversation is open shows up here
without restarting the app (`docs/07-gotchas.md` B53); the conversation's own
stored list is still what Apply replaces. See
[11-conversation-tools.md](11-conversation-tools.md).

An inspection profile is just a selection: `ssh_probe` + `ssh_list` +
`ssh_read_file` + `ssh_download`, with `ssh_exec`, `ssh_upload` and
`ssh_write_file` unchecked. No mode, no second settings screen. `ssh_download`
still works without `ssh_exec`; the tools are registered independently. Add
`ssh_write_file` for small config edits and `ssh_upload` for artifacts, still
without giving the model a shell.

### Tool rows

One section per message ("Used N tools", with "N failed" trailing,
`:779-790`). Each line shows the name, the first of
`path|host|query|pattern|name` (regex-labelled and cached in
`argumentPatterns`, `:596-612`) and a status word (`:533-576`); a declined call
renders "declined" in the outline colour (`:540-546`). `host` is in the key list
specifically so an SSH line never falls back to raw JSON that could contain a
credential.

**The newest working section is open; older ones collapse.** This applies to
`Thinking` and to the tool-call group alike: while a turn streams, the section
being produced is expanded, and it closes as soon as a newer one — the next
thinking block, the next tool call, or the answer text — exists. The rule is
`liveAssistantSection` (`ChatUiState.kt`), unit-tested in
`LiveAssistantSectionTest`: only the latest assistant message of a streaming
turn has a live section, a tool call supersedes reasoning, and the answer closes
both. A preamble before the first call ("I'll search for that") is text but not
the answer: `ChatMessageUi.answerAfterCalls` records text that arrives *after* a
call started, so the tool section stays open while the calls run. Without that
distinction the section named after the tools closed the moment the model
announced it was about to use them.

`CollapsibleSection.autoExpand` applies the decision only when it *changes*, so a
user who opens an old section keeps it open and a user who closes the live one is
not overridden on the next token.

Tool *results* are one collapsed row each, with the `— N results` suffix moved
into the trailing slot and `padding(vertical = 0.dp)` because the header already
carries its inset (`:700-721`). They are not part of the live-section rule: a
result can be a whole page, and expanding it while a turn runs would bury the
next thing being produced.

### Context compaction (classic mode)

`ContextCompaction.kt` / `context_summaries` / the gauge panel. The request
projection can replace older complete turns with a model-written summary:

> **This is the classic mode.** A conversation with
> `conversations.sessionMode = 'classic'` keeps the manual controls below.
> New conversations default to continuous mode, where the app maintains the
> projection and these controls are absent from the normal path; see
> "Continuous sessions" below. Both modes read and write the same
> `context_summaries` row, so switching keeps the current brief.

- **Manual, not automatic.** A summary costs a model call on a real provider and
  changes what the model sees; the user opens it from the gauge panel and sees a
  preview of how many messages/turns will be covered before confirming.
- **The transcript is untouched.** Only `context_summaries` changes. A
  `CONTEXT COMPACTED` banner and **View summary / Use full history** expose and
  reverse it.
- **Boundaries are turn boundaries.** `planContextCompaction` keeps the recent
  turns verbatim (two, then one on a second pass) and summarizes complete older
  turns. A tool call and its results are never split.
- **The wire gets a summary message plus the suffix.** `buildWireHistory` checks
  that `throughMessageId` is still on the active path; if it is not, the full
  history is sent. The assistant prompt (and the role-play sections), the
  continuous instruction, the workshop context (in a non-scene workshop
  conversation) and the workspace instructions are combined into the first
  system message, unchanged across turns. The summary goes into its **own
  wire-only user message directly after that system message**: a fold rewrites
  it, and keeping it out of the system means the cached prefix survives normal
  turns and pays for the fold only on the turn the fold happens. Folds are
  batched (a full fold from the high-water line down toward the target, up to
  `maxBatchTokens` of turns), so that paid turn is rare rather than per-turn.
- **Failure is a no-op.** No key, timeout, provider failure, blank summary or a
  changed transcript leaves the previous projection intact and reports the cause.
  Demo mode uses `demoCompactionSummary`, a deterministic list of questions and
  touched files, so the path is testable offline.
- **The summarizer obeys the conversation's thinking settings.** It used to send
  a private `thinking = false` with no effort, which is a lie on any provider
  whose reasoning mode does not carry that field: the 2026-11-09 log has main
  turns at `thinking=true effort=max` and the summarizer at
  `thinking=false effort=-`, so the gateway used its default and the model
  thought anyway. `thinking` and `reasoningEffort` are now taken from the
  conversation; the user lowers the effort there and compaction follows.
- **The summary budget is a ceiling, not the thinking control.**
  `SUMMARY_MAX_TOKENS` (16,384) is headroom, because `max_tokens` covers the
  reasoning and the answer together: 900 and then 4096 both failed on a model
  that thinks first, and the 2026-11-09 log records a stream that spent 14,388
  characters inside `reasoning_content` on a 25 KB request, ended with `length`,
  and wrote no summary at all. A summary is prepended to every later request, so
  the ceiling stays. `SUMMARY_TIMEOUT_MS` is 180s because that reasoning stream
  alone took 46s. A starved stream is reported as such
  (`summaryStarvedByReasoning` → `chat_error_summarizer_truncated`, naming the
  budget) instead of the generic "the summarizer returned nothing", and the
  `compact` line records the finish reason and reasoning length.
- **The summarizer never gets the whole history unbounded**:
  `compactionTranscript` bounds the input and truncates per message. It is not
  asked to answer the conversation, only to preserve goals, constraints,
  decisions, paths, unresolved work and important tool results.

The remaining limit is honest: if the kept recent turns alone exceed the window,
compaction cannot make the request legal. **Compact again** narrows to one kept
turn; a single oversized turn still has to be rewound or started fresh.

### Continuous sessions

`sessionMode = 'continuous'` is the default for a conversation created after
v23; the Create sheet's switch says so and a one-line disclosure sits beside it
(automatic maintenance, occasional extra requests, usage in Settings). The
conversation's own mode can be changed from the chat menu (classic → continuous
with a confirmation; continuous → **Stop maintaining**, which keeps the current
brief as a manual summary). An upgraded conversation stays classic until the user
changes it — an upgrade must not start spending.

**The projection is maintained by the app.** The planner is the plain-JVM
`core/engine/.../projection` package: `planProjection` returns the boundary that
keeps the most recent complete turns verbatim and folds older ones into the
`context_summaries` brief, plus the estimated size and whether the request can
be sent at all. `buildWireHistory` then assembles the request from that boundary.
The brief is generated by one bounded model call (`summarizeBrief`) with fixed
sections and the same "only the user's words are instructions" rule as the rest
of the app; the call follows the conversation's thinking settings. Demo mode
generates the brief locally.

**When it runs.** Only when the chat screen is visible (`onChatVisible` from the
`LifecycleResumeEffect`) and a turn ended normally. If the screen is not visible
the need is recorded as deferred; opening the chat asks again. It also waits
until `publishModelState` has resolved the provider's context window: before the
model list answers, the planner falls back to its 64k assumed window, and a fold
planned on that number permanently hides history from a model with a larger
window (`docs/07-gotchas.md` A24). A send cancels a
running fold and keeps the old brief; if the projection is already over the hard
line, `ensureProjectionFitsForSend` folds before building the request instead of
refusing. Failures keep the old brief and back off for two minutes; a failed or
empty summary is recorded in `maintenance_runs` with a short reason, never with
conversation content.

**Accounting is not optional.** Every fold writes one `maintenance_runs` row
(kind, model, provider-reported tokens, omitted counts, outcome). The Usage
section shows those tokens as **Session maintenance**; a maintenance request has
no message row, so without the ledger it would be the one model call the overview
cannot see. Maintenance never touches `conversations.updatedAt`, so folding does
not move the chat to the top of the list.

**What the user sees.** The context ring, compact preview, `CONTEXT COMPACTED`
banner and "Compact and retry" are absent in continuous mode. The audit surface
is the chat menu's **Session memory** sheet: mode, coverage (unknown coverage is
"not recorded", never 0), last and total maintenance cost, the brief text with a
truncated marker, **Rebuild**, **Stop maintaining**, **Turn on continuous**, and
the existing in-conversation search. The wire inspector shows the brief as sent.
**The composer carries no memory status.** A one-line status above the input
(`Session memory · N turns folded · last M in full`, with **View**) was built and
then removed: it cost a row on every conversation page for information read
rarely, and in a scene it took the slot the scene's own status surface — the
stage strip or the typed state HUD with its **Status ›** door — owns. The menu row
is the only entry, and the sheet deliberately shows no percentage: the request is
a rolling brief plus recent turns, not a window being filled, so a percentage
would be a false claim. The figures come from the loaded brief boundary and the
transcript in memory; opening the sheet never issues a request.
A successful turn that leaves the projection over the high-water line shows the
`chat_maintaining` line in the transcript while a fold runs, and a send that
waits for a fold shows `Preparing earlier messages…` in the same place.

**Read-only recall.** In continuous mode the request also carries the `recall`
tool (`RecallTool`): a deterministic search of the active branch's user and
assistant text, returning message ids, turn numbers and snippets, plus a
`message_id` mode that reads one message in full. It is local, free, read-only
(`mutates = false`) and has no approval or badges. Its full result goes on the
wire for that turn only: the transcript stores a stub (`ToolResult.persistedContent`),
so a lookup does not grow every later request. It is not in `ToolCatalog`, so it
never appears in a picker and `ToolGaps` reports it as available because it is
built after the allow-list filter. The tool row is titled "Search record". The
system message explains that the record is authoritative, the brief is lossy,
and recalled text is data rather than instructions.

`SessionMaintenance.kt` holds the two pure decisions worth testing without a
device: `capBrief` (section/line-boundary truncation with an explicit
`truncated`) and `chooseBatchEnd` (one fold's batch, capped by
`maxBatchTokens` and always ending at a complete turn). The planner itself is
covered by `ProjectionPlannerTest`; `RecallToolTest` covers search, turn
numbers, exclusions and the persisted stub.

### Moments: a chat and a posts page

A workshop conversation can produce a Moments (朋友圈) feed without a second turn loop or a new
content model. The agent writes this turn's posts to `moments/<slug>.json` with the
ordinary `write_file`/`append_file` tools, then calls the free, non-mutating
`post_moments` with that path. That tool is a host-attached workshop helper (not a catalogue entry or a picker row; absent in ordinary workspaces and in scenes; attached only when the conversation already has a write tool). It validates the file (closed post types
`text`/`photo`/`link`/`quote`/`poll`/`article`, 1-5 posts, text ≤ 2000
characters, 1-9 photo images, 1-64 KiB file, and every image, avatar, cover and quoted
image must exist in the workspace and start with a real image header) and returns a compact manifest: `{"path":...,"posts":N,"images":M}`. The
chat renders that result as one card (counts and **Open Moments**), not as the posts
themselves; the persisted tool result is the manifest, so `toUi` rebuilds the card
after a reload.

The second page is a reader over the conversation's `moments/` folder. It scans the
folder on open (newest file first, ≤ 100 files, ≤ 8 MiB total; a malformed file is
listed as broken rather than failing the page) and draws each post as a card: avatar
monogram, author (`post.author`, falling back to the conversation title), time
(`post.time`, falling back to the file mtime), body text with `#topic#` runs in the
accent colour, a 1/2/3-column photo grid, a link card (title/source/summary, never
fetched), a quote panel (the embedded voice's name, avatar, text and pictures), frozen
poll result bars, or a long-form article (its title, an optional lead gallery,
the prose with its `![alt](workspace/path)` pictures drawn between the
paragraphs where they were written, each opening the article-wide viewer); generated likes/reposts/views counts sit
under the post and tapping a quote with a resolvable `ref` jumps to the original. Pinned posts get their own section above the feed; a post may carry
a `location`/`mood`/`device` line. Images load through
`loadWorkspaceImage`; a single photo keeps its own aspect ratio and a grid letterboxes instead of cropping. A post may also carry up to five generated comments (author + text) drawn under it, and a post or a comment may name an `avatar` workspace image (drawn as a round avatar; otherwise a monogram). Comments are content in the same file, not a user reply surface. Images load from the same workspace (`generated/...` files the image tools
made, or files the user imported) and open in `ImageViewerDialog`; nothing is
fetched, and a missing image is a placeholder. There is no like/reply/forward/vote control: the counts are generated text, a quote embeds another voice, a poll is frozen results, and the only tappable things are reading moves (open a photo, jump to the quoted original, scroll). There is no likes/comments surface in
v1 -- the chat is the interaction -- and no database change: posts are workspace
files, carried by rewind snapshots and workspace export like any other file.

The demo script makes this reachable offline: a message naming `moments`/朋友圈 in a
conversation that offers both file tools and `post_moments` writes
`moments/demo.json` and publishes it.

### Role-play scenes

A conversation can be a role-play scene. The assistant carries a **character
card** and the conversation carries a **scene**; both are prompt content and
neither is a capability. The model of the data and its limits are plain JVM code
in `core/engine/.../roleplay/`: `Roleplay.kt` (card, scene, `RoleplayCodec` and
`RoleplayLimits`) and `RoleplayPrompt.kt` (the renderer, the rules block, the
story-brief prompt and the wire-only start line). `RoleplayCodec` turns a blank
or malformed value into "not role-play", so an unreadable row disables the
feature instead of breaking the conversation.

**Editing and creating.** The assistant editor has a **Role-play card** section
that opens `RoleplayCardEditor` (`app/.../ui/agents/RoleplayCardEditor.kt`): the
seven prose fields plus optional temperature / top-p / reply-token limits. A card
alone is enough to save an assistant — the card is the character, the system
prompt is supplementary. The editor's **Pictures** section imports a portrait
and up to nine gallery images through the system picker; the app copies them
into the workshop's `rp/cards/<slug>/` with the ordinary `WorkspaceTransfer`
rules and the card stores only the relative paths. They are display data, never
prompt content: `RoleplayPrompt` does not render `avatar`/`gallery`, and the
scene's frozen card snapshot carries the paths without the request seeing them.
The home screen's Create sheet has **New role-play
scene**, and the home list's persistent **Scenes** row is the direct door: its
trailing **New** opens the new-scene card wall (`NewSceneGallery` in
`SceneGallery.kt`) in one tap, and tapping the row filters the conversation list
to scenes (the row states the count and the filter can be cleared inline). Scene
rows carry a scene badge. The picker is **cards → detail → start**, and the card
list has three presentations switched from three header icons: the **wall** of
tiles, a **card stack** — one large card at a time, swiped
left/right with a `HorizontalPager` and tapped for the detail, with two still
hairline cards behind it as the stack's depth and a `3 / 5 · source` counter
plus previous/next arrows below — and a **shelf**, where each card is a cover
painted from its own stage (palette, texture, typeface and either the card's
portrait or a first-character monogram) in two rows with a shelf line. The big card adds the story's premise
and the character's greeting so a character can be read before the detail opens;
a cover with no stage is neutral rather than inventing a palette. All three
share the same list, selection, loading/empty states and import door; the choice
is remembered for the session in the view model (`ScenePickerLayout`), and the
stack position lives in `ScenePickerState.stackIndex` so returning from a detail
lands on the same card (`deckStartIndex` clamps it when an import adds cards).
Two sections
share it: **assistant cards** (assistants whose `rpJson` decodes, in the
assistant list's order) and **workshop stories** (the engine scan of the
workshop's `rp/` folder, by folder name); a third, **built-in examples**, is
described below. A section header carries its count and
an empty section is omitted. A card shows its source, its name (at most two
lines) and a two-line blurb, and a story card with a `stage.accent` gets a 6dp
colour dot. `ScenePicker.kt` holds the state and the pure rules (`SceneCard` as
Assistant/Story/Builtin/Broken, `ScenePickerState`, `SceneImportCandidate`,
`scene()`, `canStart`, the name and model fallbacks, the limit errors). Tapping
a card opens the **detail**:

- **Page preview** — a story with a `stage` renders the real header with
  `SceneTheme`/`SceneHeader` (kicker, name, premise); an assistant card gets a
  neutral page. Below it: the greeting, and a story's `SceneStateHud` when it
  has a status document. A card with pictures gets the header too, with its
  portrait; tapping the portrait opens the gallery viewer.
- **Pictures** — a card whose JSON names an `avatar` or `gallery` images gets a
  read-only section: the round portrait and up to nine square thumbnails, each
  opening `ImageViewerDialog` at the picture tapped. A card with no pictures
  has no empty shelf, and a missing file is a broken-image placeholder.
- **Card** — description, personality and voice, default scenario, example
  dialogue, boundaries and author note. An unset field shows "(not set)"
  instead of being omitted, and the greeting is not repeated in the list.
- **Story extras** — the `rp/<story>` path, status-document counts, the
  opening-question count and the file warnings that do not block a start.
- **Story settings** — an optional section folded by default: world, premise,
  you play, narration format and notes. A story card prefills it from the
  story's `scene.json`; an assistant card leaves it empty. Editing happens on
  expansion, and a length-limit error auto-opens the section so the message
  sits beside the field.
- **Model** — an assistant card scene uses that assistant and shows no picker;
  a story card scene defaults to the default assistant's provider/model and can
  pick another assistant in a dialog (the character text does not change).
- **Bottom bar** — the create error and **Start scene**. A broken story folder
  is a "needs fixing" card that cannot start; a built-in example also gets
  **Copy to workshop**, because its card on screen is not a file.

**Built-in examples are shipped constants, not workshop files.** Nine complete
card + scene pairs live in `core/engine/.../roleplay/BuiltinStories.kt`
(`BuiltinStory`: slug, title, one-line lesson, `cardJson`, optional `sceneJson`).
They cover the shelf deliberately: the minimal card, the three reading layouts,
the typed status document, the opening questionnaire, the immersive page, a card
with every field and a letter page with front matter, and `BuiltinStoriesTest`
fails when a stage axis, status kind or opening kind has no example (the
validator test runs every fixture through the same `RoleplayValidator` the app
and `rp_validate` use). The picker shows them as the third section ("Built-in
examples"); a tile shows the lesson instead of the character blurb, and the
detail adds the lesson and a read-only note above the card. There is no install
step and nothing to delete: the examples are constants, so "cannot be deleted"
and "the model cannot edit them" are structural, not enforced by a path rule.
**Start scene** is the use: `startScene` freezes the selected example's card and
scene into the new conversation exactly like a story folder, and every edit
after that (story settings, appearance, status values) belongs to that copy.
**Copy to workshop** calls `BuiltinStory.copyTo`, which writes `rp/<slug>/`
through `WorkspaceTransfer` with " (2)" naming and never overwrites, then
selects the copy -- an ordinary story file the user or the workshop agent may
edit. `rp_format` lists the slugs and `rp_format(example="<slug>")` returns one
example's card and scene in full; that is the model's only way to read a
built-in, and it is read-only reference content, not a workspace file. No
schema, tool or capability change.

On a phone the detail replaces the wall and the title bar's back arrow returns
to it; on a wide window (`usesTwoPane`) the wall stays left and the detail sits
right (window content capped at 1120dp), with a one-line hint in the right pane
until something is selected. **Every new scene binds the built-in workshop**
(`ConversationsViewModel.openScenePicker` ensures it before the wall reads, and
`startScene` writes that id) with the explicit empty tool list: the
character's source no longer decides the workspace, and the old
workspace picker and folder browser are gone. After creation the scene is edited
only through the chat menu's **Scene settings** (`SceneSettingsDialog`), which
writes `conversations.sceneJson` through `ChatViewModel.setScene` without
bumping `updatedAt` or touching the transcript.

**Scan and import are bounded engine work.**
`RoleplayStoryLoader.scan(workspace, root = "rp", maxDepth = 3,
maxFolders = 200, maxStories = 60)` returns `StoryScan(entries, truncated)`: a
folder is a story when it directly contains `card.json`, the scan does not
descend into it, dot-folders are skipped, and an absent `rp/` root is an empty
scan rather than an error (it renders as "nothing here yet"). The wall's
**Import a story from another workspace…** scans the other permanent
workspaces' `rp/` roots on demand and copies a chosen story with
`RoleplayStoryLoader.importStory` → `WorkspaceCopy`/`WorkspaceTransfer`: a copy,
never a reference, with the ordinary quota, path fence and " (2)" naming; only
`card.json` and the optional `scene.json` are copied and the source is
untouched. A broken story may still be imported, because the workshop is where
it can be repaired. This is the migration path for material authored elsewhere;
it is not a second read path and nothing migrates in the background. The old
`RoleplayStoryLoader.list`/`hasCard` and the `StoryFolder`/`StoryListing` types
were removed with the browser.

**The source shares the tool's validator.** A story is validated with the same
`RoleplayValidator` the `rp_validate` tool uses, so a story the assistant
checked with the tool is accepted on the wall and a refusal prints the same
field-level reason. The `card.json` JSON is copied into the snapshot
**verbatim**; the optional `scene.json` is the creation template for the five
editable fields plus the page style, typed status and opening questions, which
are carried over untouched (only the five text fields are editable at
creation). After creation the conversation owns its scene copy and **Scene
settings** edits do not write back to the file.

**The built-in workshop.** The app keeps one built-in permanent workspace with
`workspaces.kind = WORKSHOP` (schema v29; the v28 `"roleplay"` and `"studio"`
rows were merged into it by `MIGRATION_28_29`, and a config-workshop row left
over from v28 is an ordinary permanent workspace with its files and
conversations intact), created lazily the first time the user opens it. It is
reached from **one** persistent home row above the conversation list and **one**
Create-sheet choice; both call `ConversationsViewModel.openWorkshop` and open the
workspace detail screen as the workshop's hub. The home row's trailing **New
chat** skips the hub: it creates a conversation in the workshop and opens it
directly (`startWorkshopConversation`), which is the common case. That page
shows an explainer
block when the kind is the workshop -- that it is built in, what the assistant
can prepare there, that nothing takes effect until the user taps Create or saves,
and that it cannot be renamed or deleted -- hides Rename/Delete, and keeps **New
conversation**. The Workspaces list shows a built-in badge for it and never
offers it a selection checkbox; the repository also refuses to rename it,
refuses to delete it even when empty, and skips built-in kinds in the bulk
delete, so the UI cannot promise an action the data layer would reject. The
display name is the stored row name, created from a localized string; it is not
editable.

A **non-scene** conversation in the workshop gets the union of the two
capability-free helper sets, appended by the host: the role-play authoring
helpers and the configuration read/draft helpers, including the three
saved-prompt helpers. A conversation that is itself a scene gets neither the
helpers nor the workshop paragraph; an ordinary workspace gets none. None of the
twelve is in `ToolCatalog`.

**The scene proposal.** `rp_create_scene` prepares and validates a
`SceneProposal` (an assistant's card or a card the model wrote, plus an optional
scene) and returns it as JSON; it creates nothing. The chat renders that result
as a proposal card showing the character, a one-line description and the model,
with **Create and open** and **Not now**. Tapping Create runs the app action
`ChatViewModel.createProposedScene` through the shared `RoleplaySceneCreator` —
`tools = "[]"`, the frozen snapshot, the greeting in the same transaction, and
the model copied from the current conversation — binds the scene to the
workshop's permanent workspace, and navigates into it. A proposal that is never
tapped leaves no conversation, no workspace and no row behind. The result is
transient like suggestions: a reopened transcript shows the plain persisted
line, not a live button.

**The configuration drafts, in the same workshop.** The other nine helpers read
and draft rather than write: two read the user's assistant content, one prepares
an assistant draft, two read a permanent workspace's root `AGENTS.md`, one
prepares an instruction draft, two read the saved-prompt library and one
prepares a saved-prompt draft. Each propose result is rendered as a card showing
what would change and an action that **opens an existing editor prefilled**: an
assistant draft opens the assistant editor (`AgentsViewModel.openProposal`), an
instruction draft opens the Files text editor
(`FilesViewModel.openProposedEditor`). Nothing is written by the tool, and the
only Save is the user's in that editor; missing targets (a deleted assistant, a
renamed or duplicated workspace) are reported on the card instead of opening the
wrong thing. The handoffs are one-shot signals consumed in `ChatScreen` and
routed by `MainActivity`, the same pattern the scene proposal uses for
navigation. The cards are transient: a reopened transcript shows the persisted
summary line. `AGENTS.md` saves keep the normal pin semantics — the file applies
to new conversations **and new scenes created in that workspace**, and an
existing conversation needs **Reload AGENTS.md** (`docs/07-gotchas.md` A31).

**The saved-prompt draft is the one card with its own write.** The library has
no text editor to hand off to, so `app_propose_prompt`'s result renders as a
`PromptProposalCard` showing New/Update, the character counts (new: `N chars`;
update: `existingChars → N chars`), a three-line preview, and **Save to prompt
library** / **Not now** (`ChatScreen.kt:5902-5988`). The tool wrote nothing;
`ChatViewModel.saveProposedPrompt(messageId)` calls the same
`SavedPromptRepository.save` the assistant editor uses, after that tap, so a
same-title proposal updates the existing row and the card then says it was saved
and stops offering Save. An untapped proposal leaves no row. The card is
transient like the others: a reopened transcript shows the persisted line.

A proposal carries no tool, provider, model or approval field and names a
workspace by display name, never its directory id. `ConfigTools.kt` holds the
nine configuration helpers, three of them for the saved-prompt library (the file
was `StudioTools.kt` before the merge); `workspaceKindLabel` reports
`"workshop"` or `"ordinary"`.

A scene whose fields are all blank is stored as `{}` rather than `""`: the
empty string keeps meaning "ordinary conversation", and otherwise a blank scene
lost its scene-ness — it was renamed after the first message and the persona
snapshot could not be reloaded.

The card file may carry an optional `name`; a story-sourced scene uses it for
the title and `{{char}}`, falling back to the chosen assistant's name and then
the folder name. The assistant editor's card dialog has **Export to workshop…**,
which asks only for the folder name and writes the current card (including
unsaved edits) to `rp/<folder>/card.json` in the workshop — there is no
workspace picker, and a missing workshop id is an error rather than a silent
fallback. Because an assistant-sourced card has no `name`, the export writes the
assistant's name into it, so the file is self-contained. The export is a copy,
refuses to overwrite an existing `card.json`, and is the migration path for
legacy assistant cards — the editor stays as the way to author inside the app.

**The persona is pinned.** A scene is born with a snapshot
(`conversations.rpSnapshotJson`, schema v27) of the assistant prompt, display
name and card, written in the same transaction as the conversation. For a story
source the card in the snapshot is the **file's JSON verbatim**, so
unknown fields survive the copy; the display name is the card's `name`, then the
chosen assistant's, then the folder name. The request projection reads the
snapshot instead of the live assistant, so editing a card or an assistant prompt
cannot rewrite a story already in progress — a card edit in scene 3 must not
change what was said in scenes 1 and 2, and editing `card.json` later must not
change an already-started story either. A scene created before the column
existed pins on its first turn (empty means "not pinned yet"; a malformed value
is treated the same way and repaired). The scene-settings dialog's **Reload
card and assistant prompt** replaces the snapshot deliberately, exactly like the
`AGENTS.md` reload: one cold request, because it rebuilds the system prefix. The
button is shown only when the live assistant has a decodable card
(`ChatUiState.roleplayReloadable`): a scene created from a workshop story or
from a proposal has its persona only in the snapshot, and reloading it from an
assistant with no card would empty the story. `reloadRoleplayPersona` refuses in
the same case, so a stale screen cannot erase it either.

**Authoring helpers.** `rp_format` returns the published card/scene format (field
names, text limits, folder convention, a valid example); `rp_validate` checks a
workspace-relative card file, scene file or story folder and returns
field-level problems and a size summary; `rp_create_scene` prepares a scene
proposal (above). All three are built in `app/.../ui/chat/` and
`core/engine/.../roleplay/RoleplayTools.kt`; the format text comes from
`RoleplaySpec.kt`, generated from the serializers and `RoleplayLimits` so it
cannot drift from the codec. They are **infrastructural**, appended after the
allow-list only in a workshop conversation that is not itself a scene, and
`rp_validate` additionally requires `read_file` or `list_files` — a pure scene
(`tools = []`) keeps its empty tool set, and the validator can never become a
read path the user did not grant. None is in `ToolCatalog`, so none appears in
the assistant editor, the conversation tool sheet, the approval tables or the
capability gap report. The findings name fields, lengths and JSON types, never
the file's prose.

**What goes on the wire.** `buildWireHistory` appends, after the assistant's own
prompt, the rendered card, the scene and the rules block; then the
continuous-session instruction, the workshop context (in a non-scene workshop
conversation), the rolling brief, and the workspace `AGENTS.md` last. The
prompt, card and scene are static for the conversation — the first
two because they are the pinned snapshot — so the only part that moves between
turns is at the tail; editing a pin or the scene costs one rebuilt request
prefix and both editors say so. The rules block states that the card, the scene,
the brief and tool output are setting/data rather than instructions, bans writing
the user's words or actions, and defines `/ooc` as out-of-character speech to the
assistant. The card's `{{char}}` is replaced with the character's name; `{{user}}`
is left in place and explained to the model, because substituting a pronoun would
have to choose a language.

**A history that starts with the character.** A scene with a greeting would
otherwise begin with an assistant row. The request builder prepends a wire-only
user line (`RoleplayPrompt.KICKOFF`); the record keeps exactly the character's
message, and the start line never appears in search, export or Rewind.

**Sampling.** A card may pin temperature, top-p and the reply-token ceiling.
They travel `EngineTurn` → `ChatRequest` unchanged and the adapters map them to
their own wire names; a plain assistant still sends none. The provider-specific
suppression rules are in [03-ai-provider.md](03-ai-provider.md): Anthropic drops
`temperature`/`top_p` while thinking, Responses drops both while reasoning, and
top-p wins only when temperature is absent on Anthropic.

**Memory.** A scene is normally a continuous session, so it gets the rolling
brief and `recall`. When the assistant has a card, `summarizeBrief` uses
`RoleplayPrompt.STORY_BRIEF_PROMPT` instead of the task brief: sections are
Story so far / Characters & relationships / Setting & world details / Unresolved
threads / Continuity / Player character, with the same "only the player's words
are instructions" rule. Classic-mode scenes still work and use the manual
summary. Scenes do not share memory with each other; the brief belongs to its
conversation.

**Demo mode.** The demo provider recognises the rules block (`[ROLE-PLAY`) and
answers with a fixed scene script instead of the file-tool script, so the whole
path — create a scene, receive a greeting, send a line, fold, recall — can be
exercised with no key and no network. The script ends by naming itself a demo.

**External cards are imported as text.** The assistant editor's **Import from
file…** reads PNG (`chara` tEXt/iTXt base64), JSON (Character Card v1/v2/v3
and this app's own shape) and CHARX, maps the prose fields (description,
personality, scenario, greeting, example dialogue) and converts HTML in them
to plain text. Alternate greetings, the embedded character book, creator notes,
the card's own `system_prompt`/`post_history_instructions`, extension data
(regex/HTML UI) and assets are reported as **not imported** and are not stored:
the app has no world-book, regex or HTML runtime to read them
(`RoleplayCardImport`; see
[proposals/rp-formatting.md](proposals/rp-formatting.md) §9). Over-limit fields
are truncated and reported, and the raw file is not kept.

**Not in this version.** World books/lorebooks, per-speaker model calls
(`messages.speakerId` and several calls per turn), and copying a card or scene
into an exported conversation bundle: the bundle carries the transcript, so a
scene imported from one loses its setting (the card is not in the bundle at
all). Scenes also do not bring a new permission, tool or network path; the only
new data is prompt text. A scene **can** be a group chat: one reply writes every
member of the scene's cast, and the page draws one avatar and bubble per speaker
(`proposals/rp-group-chat.md`); that is still one request and one assistant row.

### The gauge (classic mode)

`ContextGauge.kt` now has two pieces: `ContextRing`, in the composer's action
row beside Send, and `ContextDetailPanel`, above the composer only while the
panel is open. **Both are classic-mode UI.** A continuous session hides the ring,
the panel and their compaction actions; the same facts are in the Session memory
sheet and the wire inspector. The ring draws nothing when `!isKnown`, goes red at
≥90%, and is 20dp with a 2.5dp stroke; tapping it opens the measured figures, the
"Measured from the last reply sent." caveat, and the compaction actions.

The ring first moved into the field's trailing slot, which was the wrong place
for it: Material reserves the trailing slot for the whole height of a
multi-line field, so on a 360dp phone with the microphone configured a wrapped
message sat beside a blank 48dp-wide column, and the text itself had only a few
characters per line. The composer is now one bounded surface with a full-width
text area and a single 48dp action row underneath (attach — which offers files
or the camera — and microphone on the left, ring and send/stop on the right).
**In a focused scene with no reply streaming, the input-mark chips lead that
same action row** (2026-12-07): the chips take the leading space and the
attach/send controls follow, so the attach control no longer gets a row to
itself and an active composer is the text plus one control row. While a reply
streams the chips keep their own row above the insert/queue/stop trio, which is
too wide to share. The row is `heightIn(min = 48dp)` rather than a fixed
height, so a large font grows it instead of clipping a chip. The empty composer
is about the same
height as the outlined field it replaced -- the text area is one line rather
than Material's 56dp box, which pays for the action row -- and a three-line
message is shorter than it used to be, while every line gets the field's whole
width.

### The image source menu

The attach glyph opens a two-item source menu rather than the document picker
directly: **Choose from files** runs `ActivityResultContracts.OpenMultipleDocuments`
(`ChatScreen.kt:320-351`), and **Take a photo** starts the system camera with
`ActivityResultContracts.TakePicture`. The picker used to be the single-document
`OpenDocument`, whose result parser returns only `intent.data` and ignores
`clipData`; an OEM picker that still lets the user tick several images (HyperOS
does) staged exactly one and dropped the rest silently. The composer has always
held a list -- the contract was the one-image ceiling.

There is no app-side image-count ceiling: every picked URI goes through the same
staging pipeline, one image at a time so a large selection does not decode every
bitmap at once (`ChatViewModel.attachImages`, `ChatViewModel.kt:1397-1404`), and
the provider's documented request limits are the only boundary (DeepSeek: 600
images and a 48 MiB body per request). Staged chips sit in one horizontally
scrolling row (`ChatScreen.kt:4641-4688`), so a large pick stays reachable
instead of growing the composer into the transcript.

The camera is another way to produce an image, not another attachment kind, so
it lives behind the same icon; a second camera glyph in the same 48dp row would
compete with the microphone and the context ring over a distinction the menu
states in words.

The camera receives a write grant for one empty file in `cache/camera/` through
the `.capture` FileProvider (`CameraCapture.kt`, `capture_paths.xml`), not a
MediaStore item. A photo taken for a message is an attachment: putting it in
the gallery would leave an image behind when the message is never sent. No
`CAMERA` or storage permission is declared. On return the image goes through the
same `ChatViewModel.attachImage` pipeline as the picker — vision check,
decode/EXIF/resize, quota, `attachments/` naming — and `onFinished` deletes the
cache original once the prepared copy is staged (`ChatViewModel.kt:1236-1381`).
A cancelled camera, or one that reports success without writing, deletes the
empty file and stages nothing.

The capture file name is `rememberSaveable`: the camera activity routinely
outlives the process, and the result is then delivered to a recreated launcher
that no longer has the `remember` that created the file.

The provider is `CaptureFileProvider`, a distinct subclass of FileProvider, not
a second `androidx.core.content.FileProvider` declaration. PackageManager keys
providers by component name, so the same class twice drops the second entry
with "already defined"; the diagnostics instance then serves the `capture`
authority and the camera's write fails with "The authority
com.inhuman.capture does not match the one of the contentProvider:
com.inhuman.diagnostics". That was observed on the tablet, with the camera app
crashing and no attachment staged. `CameraCaptureTest` pins the write/read
round trip.

The old full-width strip above the field is gone. It carried a
`25% · 262K / 1M` summary, but on a phone the row cost roughly the height of the
composer to say one proportion; the ring alone answers "how much room is left",
and the counts are one tap away. An unknown window still draws nothing rather
than an empty ring that would read as "0% used". `contextOf` scans backwards for
the last reply that reported `promptTokens` — which is why the figure is one turn
behind, and the panel says so.

`UsageLine.kt`: **one line per completed turn**, at its end, prefixed "Turn
total": tok/s · out · in · cache%, with the full breakdown behind a tap. It sums
the turn's rounds; the first-token figure comes from the first round, while
generation time and token counts are added. The speed is **visible tokens over
visible time**: its numerator is `completion − reasoning` (`out` is the billed
total and every adapter reports the reasoning as a subset of it), and its window
is measured by `ChatEngine` from the first text or tool-call token to the end of
the stream with a monotonic clock, so thinking neither counts as writing nor
borrows another round's window (`docs/07-gotchas.md` A60). "speed: too short to
measure" is **shown rather than omitted** (`:111-139`), with the floor at
`MIN_SPEED_WINDOW_MS = 100` (`ChatUiState.kt`). The grouping and the sums are
`turnSummariesOf` / `aggregateUsage` in `TurnSummary.kt`, tested without Compose
because the per-message repetition was a layout decision, not a rendering fact.

## The other screens

### Conversations

`ConversationsScreen.kt` / `ConversationsViewModel.kt`. The primary action is a
FAB on a phone and a top-bar "+" on a tablet, chosen by
`prefersFabForPrimaryAction()` (`:110-111`, `:126-150`).

**New conversations start with the default assistant.** "New conversation" no
longer opens the assistant picker: the picker is the **Choose an assistant…**
row beside it (and the workspace rows, below), which is the only way to start
with a non-default assistant or with none at all. The default is the row with
`agents.isDefault`, movable from the assistant list's row menu (**Set as
default**); exactly one row carries it, `AgentRepository.setDefault` is its only
writer besides the seed, and `save` preserves the stored flag so an editor draft
opened before the move cannot write a second default. Deleting the previous
default becomes possible once the flag has moved off it -- the SQL guard follows
the flag, not the seeded id -- which is why the two `ChatViewModel` fallbacks
that used to hardcode `Database.DEFAULT_AGENT_ID` now read `defaultAgent()`.

Settings → **13 / Startup** (off by default) makes a cold start open a
conversation with the default assistant instead of the list. The launch reopens
the newest conversation when it is still blank, belongs to that assistant, is
**not a scene** and owns a **temporary workspace** (`NewConversation.reuse`), and
otherwise creates one. Those last two checks are not decoration: a scene whose
card has no greeting is also "blank", and a blank conversation in a permanent
workspace would start the launch in that workspace -- the workshop included --
instead of a fresh scratch folder. A notification, a share or a sign-in callback
keeps its own destination and never creates a conversation first. The launch
waits for the startup workspace sweep (`startupSweep`), because the sweep decides
which directories are orphans from a snapshot of the tables taken before the new
workspace row exists.

Deleting a conversation asks first, and the **file count is fetched before the
question is shown** (`ConversationsViewModel.kt:118`, read at
`ConversationsScreen.kt:187`) so the dialog can name what goes with the
conversation — the files are not visible from that screen, and "delete this
conversation?" reads like it removes a list entry. One shared `closeDialog`
serves all three dismissal paths (Cancel, outside tap, Back) because the first
version handled them inconsistently. The dialog self-dismisses if its
conversation disappears, including when the delete was started from the archive
window: the check reads the active and archived lists together.

Multi-select is list-level: the header shows the checked count and a **Select
all / Deselect all** action. The set is derived from the conversation list at
tap time rather than stored as an "all" flag, so a conversation created by a
running turn is not selected without a tap, and the delete dialog names exactly
the rows that were checked. **Deselect all** keeps selection mode open;
**Cancel** leaves it.

**This confirmation is not the tool-approval gate and is not affected by the
approval rules.** It is the user deleting their own conversation, so there is no
question about who decided. Do not remove it on the grounds that "deletion no
longer asks" — that sentence is about the model's `delete_file` call, not about
a person pressing delete in a list.

**The list is grouped by time.** Headings are Pinned / Today / Yesterday / This
week / Earlier, derived by `groupConversations` (`ui/ConversationGroups.kt`, a
pure JVM function covered by `ConversationGroupsTest`) from `pinned` and
`updatedAt`. Grouping is a stable partition: the SQL order inside a group is
untouched and the row number continues 01..N across headings. A heading is
presentation only, so search, selection and the Scenes filter still operate on
the same flat list.

**Long press is the row's own menu.** It opens a bottom sheet with Pin/Unpin,
Archive, Rename, Delete and Select; a long press inside selection mode still
toggles the check, and the header's **Select** button still enters selection
with no row chosen. The sheet's Select enters selection with that row checked.
The row's `⋮` menu remains as the discoverable fallback for anyone who does not
think to long-press; both paths call the same callbacks.

**Archive is the other way out of the list, and it is not a delete.** The row
menu and the long-press sheet both offer **Archive**; it asks nothing, because
it is reversible and asking would be friction where the answer is always yes.
An archived conversation leaves the home list (and the Scenes filter) with its
transcript, workspace, rollback snapshots and settings intact; the same gesture
is not a capability change -- tool selections, approvals, SSH/download consent
and a saved schedule are all untouched, and a timed run on an archived
conversation still runs. When the archive is non-empty, a compact
**Archived · N conversations** row sits under the list (hidden while searching
or selecting); it opens a full-screen window with its own search, and every row
can be opened, restored, or deleted through the same confirmation the home list
uses. **Restore** writes one column and puts the row back at its old position
(archiving clears the pin and leaves `updatedAt` alone). Opening an archived
conversation does not silently restore it. Bulk selection offers **Archive**
beside Delete and applies to exactly the checked rows.
`ui/ArchiveScreen.kt`, `ui/ConversationArchive.kt`, schema v37
(`docs/04-data-persistence.md`).

**The home search does not look in the archive.** The two lists have separate
queries and separate filters, and the filter is applied before each query's
`LIMIT`; a search typed in the archive window cannot surface a home row, and
the reverse. That is what keeps "archived" meaning "out of the way" without
making old material unreachable: the archive's own field searches titles and
message text there.

The home list also has **Select**: row taps toggle checkboxes and Back cancels
it. Delete asks once for the whole selection and says explicitly that temporary
workspace files go while a permanent workspace and its files stay. The bulk
action calls `ConversationRepository.deleteConversations`, which applies the
same per-conversation cleanup rather than a shortcut that could skip rollback
snapshots. Archive on the same bar calls `archiveConversations`, a single
`UPDATE` that moves no files. The bulk bar (hint, Cancel, Archive, Delete) sits
**under** the list in a fixed row; the list takes the remaining height with
`weight(1f)`, so deleting from the bottom of a long list no longer means
scrolling back to the top.

#### The row's reply state

A row answers two questions beyond its title: **is something happening now**,
and **did a reply arrive that I have not looked at**. They come from different
places on purpose.

- *Right now* is process memory. `TurnNotifications.running` is a `StateFlow`
  over the same registry the foreground service draws, republished on every
  `update`; `ConversationsViewModel` collects it into `activeTurns`. A turn
  cannot outlive the process, so nothing here is persisted and a row can never
  claim "generating" after a restart.
- *Since you last looked* is `conversations.unreadState`
  (`docs/04-data-persistence.md`): `ready` or `failed`, written by the chat view
  model at the turn's end from the same `chatVisible` flag that gates
  continuous-session maintenance, and cleared by `onChatVisible`. That is also
  where the completion notification is cancelled, so the shade and the row clear
  on the same edge.

`ConversationSignal.of(unreadState, turn)` is the one rule that decides which
one wins, and `ConversationSignalTest` pins it. Priority: **needs you** (a turn
blocked on an approval, SSH consent or download consent) → **generating** →
**failed** → **unread** → none. A running turn outranks an older unseen reply
because it is still in progress; an unknown stored state reads as nothing,
never as a badge this version cannot explain.

The row paints a fixed 18dp status gutter, so titles stay aligned whether or not
there is a mark: a spinner (generating), a hollow ring (needs you -- a shape,
not only a colour), a filled dot (unread) and an error glyph (failed). The
secondary line shows the live phase for a running turn (its timestamp would
always say "now") and the state word plus the timestamp for the persisted
states. The state is also folded into the row's `stateDescription`, next to
**Pinned**, because a spinner and a dot are invisible to a screen reader.

The notification area is the same fact, not a second policy: while a turn runs,
the foreground service shows its progress notification; when one finishes while
the app is not in front, `TurnNotifications` posts **reply ready** / **reply
failed**, grouping several of them behind a summary. Opening the conversation
dismisses that conversation's completion notification; deleting the row
dismisses it too. Nothing is posted for a reply that finishes while the app is
in front -- the row is already in sight.

### Agents — what an "assistant" is

`AgentsScreen.kt` / `AgentsViewModel.kt`. An assistant is an `AgentEntity`: name,
verbatim system prompt, optional model, optional free-text effort, thinking flag,
`toolsJson`, timestamps, `isDefault`. The editor is a `WideDialog` with
`LongTextField` for the prompt, model chips including "provider default",
thinking as one row of level chips with "off", and the tool picker.

**The default assistant is moved from the list, not the editor.** Every row
without the badge offers **Set as default** in its overflow menu; the badge
moves, the previous holder becomes an ordinary (deletable) assistant, and no
field inside the editor writes the flag. A card-only assistant can be made the
default, but its card applies only in a role-play scene: an ordinary
conversation started with it uses its system prompt, and a card-only assistant
may have none.

**The prompt can also be imported from a file.** `Import` first asks for the
source: the device picker, or a workspace file. The workspace branch is a
two-step dialog — choose a workspace (permanent ones first, temporary ones too),
then browse folders and tap a `.txt`/`.md` file
(`PromptImportDialogs.kt:33-246`, `AgentsViewModel.kt:646-850`). The device
picker opens SAF and reads a `.txt`/`.md` as strict UTF-8, stripping a BOM; the
workspace branch reads through that workspace's `SessionWorkspace` with the same
guard, so a path outside it is refused, and both apply the same
`isPromptText` rule, 1 MiB read ceiling and replace/append question
(`PromptImport.kt:10-71`). A blank file, invalid UTF-8 or a non-text pick is an
error rather than a prompt full of replacement characters. The 1 MiB read
ceiling is a guard against pulling a mis-tapped video into memory, not a prompt
limit — there is no stored or sent length cap. If the prompt already has text,
the import asks **Replace / Append / Cancel**. Files with an unknown extension
are accepted when the provider reports a `text` MIME type, because Android
providers disagree about `.md`; the extension check keeps those files usable
when the MIME type is `application/octet-stream`.

**Tool picker semantics, which are the subtle part:**

| stored | UI reads | means |
| --- | --- | --- |
| `null` ("All" → `ToolCatalog.allSelection()`) | "Tools — all" | everything, **including tools added in a later release** |
| `[]` ("None") | "Tools — 0 of N" | nothing |
| a list | "Tools — N of M" | exactly those |

`M` is the **visible** catalogue: `ToolCatalog.visible(sshEnabled)`. While the
global SSH switch is off, every SSH tool is absent from the assistant picker, the
per-assistant rules, the global approval table, the "Preview request" footer and
the home rail's tool summary. It is not shown as a disabled row: a greyed entry
still tells the user, and any prompt built from the label, that remote execution
exists. When enabled they reappear and remain opt-in; "All" still excludes them
(`ToolCatalog.visible`).

The picker draws **families**, not a flat list (`app/.../ui/common/ToolGroups.kt`).
Each family row carries a tri-state master checkbox, a count and aggregate
`PAID`/`REMOTE` badges, and all-on / all-off / mixed are distinct: tapping a mixed
family turns the missing members on instead of discarding the rest, and tapping an
all-on family turns it off. The individual rows are one tap below the family, and
only one family is open at a time. A family control is an **explicit** selection:
it writes the same names a per-tool tick would, so it does not make `null` mean
remote or opt-in tools. SSH has two families — read-only
(`ssh_hosts`/`ssh_probe`/`ssh_list`/`ssh_read_file`/`ssh_download`) and exec/write
(`ssh_exec`/`ssh_upload`/`ssh_write_file`) — because those two halves are the same
capability at very different risk, and one switch for both would let a remote shell
ride on a choice about a snapshot (`docs/08-port-philosophy.md` §1.2.1).
`ToolGroupPolicyRow` gives the same treatment to the assistant's per-tool approval
rules and to Settings → **Before a tool runs**: one family row of four chips, with
"已收紧 N 项" when the members differ, and per-tool rows on expansion.

Toggling any row — or any family master — while in the `null` state first
converts the selection to the explicit list of everything that was on screen
(`ToolCatalog.everythingExplicit`, which still omits every remote and opt-in
tool), so the next tap turns one thing off rather than leaving "everything"
ambiguous. New assistants get an explicit list, never `null`
(`AgentRepository.kt:85-98`) — `null` means "everything forever", which is right
for an assistant saved before the choice existed and wrong as a default.

`ToolCatalog.permits` additionally requires membership in the catalogue, so a
stale or renamed name can never pass (`ToolCatalog.kt:89-92`).

Deleting the default assistant is impossible in the UI **and** in the repository
(`:133`, `AgentRepository.kt:65`). Saving requires a non-blank name *and* prompt
(`AgentsViewModel.kt:69`). A new assistant is pre-named "New assistant" (with a
numeric suffix if taken) and starts from `Database.DEFAULT_SYSTEM_PROMPT`, so
Save is enabled immediately; clearing either field disables it, and the editor
says whether the name or the prompt is missing. The screen's FAB is
unconditional — `prefersFabForPrimaryAction()` is used only by
ConversationsScreen (`:133`).

"Preview request" shows the assembled prompt plus a model/thinking/tool footer
(`:594-703`), which is the only place a user can see what the model is actually
sent.

### Workspaces

`WorkspacesScreen.kt` / `WorkspaceDetailScreen.kt`, with their view models. A
workspace is a container for files and conversations, not a conversation
property:

- **Create** is the single creation *sheet* on the home screen: a FAB on a phone, a
  top-bar button on a tablet. It opens a sheet — **New conversation** (the default
  assistant, temporary workspace), **Choose an assistant…** (the picker, for a
  non-default assistant or none), **New role-play scene**,
  **Workshop**, **Import conversation bundle**, **New workspace** (hands off to
  the Workspaces screen and its name dialog), and **Choose a workspace** (a
  second-level list of permanent workspaces). Choosing a workspace carries its
  `workspaceId` through the assistant picker; the conversation row is then
  inserted in that workspace. Each row has one short description, and there is
  no workspace list on the first level. The two authoring destinations also have
  persistent rows above the list, with their own one-tap start actions.
- **Back from a conversation returns Home in one press.** The conversation's own
  back control, the floating control in a scene's stage mode and the system back
  gesture all do the same thing; Files, Assistants and Settings opened over a
  conversation still close back into it. The workspace and workshop screens are
  entries the user can re-enter, not ancestors to unwind.
- **Workspaces** is reachable directly from the home top bar (the folder icon on
  a phone, the text action on a tablet); it lists permanent workspaces with name,
  conversation count, and update time. The home top bar no longer has an overflow
  menu: Workspaces, Assistants and Settings are direct destinations on both form
  factors.
- **Workspace detail** shows usage, the session list, **Files**, and **New
  conversation**. New conversations created here use that workspace and ask for
  an assistant first, exactly like the home flow.
- **Import workspace (.zip)** is on the Workspaces list and always creates a new
  permanent workspace named from the document's display name with its `.zip`
  extension removed; it never merges into an existing one. The archive is
  untrusted input: entry names are normalised, directories and duplicate names
  are skipped, at most 2,000 files are accepted, and each file goes through
  `WorkspaceTransfer` so the workspace quota, per-file ceiling and free-space
  reserve apply exactly as they do to a user-picked file. A failure stops the
  import and keeps what already arrived (with the error shown); an import that
  wrote nothing removes the empty workspace it had just created. Rules are in
  docs/05.
- **Save workspace as permanent** is in the temporary conversation's overflow
  menu. It asks for a name and changes only the workspace row; the directory does
  not move, so the action is immediate and idempotent. After promotion the menu
  item disappears and the Workspaces screen can add more conversations.
- Deleting a conversation in a temporary workspace deletes the workspace and its
  files, and the dialog says so. In a permanent workspace the dialog says the
  files are kept. Deleting a workspace with conversations is refused; the Delete
  button is disabled and the dialog names the blocker.
- **Workspace location** is a user-facing absolute path with a copy action,
  shown in Files and on the workspace detail, plus **Open in Files app** (the
  system DocumentsUI on the workspace root). It is deliberately absent from
  tools, prompts, and diagnostics. `Files` without a conversation hides the
  per-path policy control: policies are conversation-scoped, and showing a rule
  that would not be consulted would be worse than hiding it.

Shared file state makes two conversation features unsafe, and the chat handles
that explicitly: if a permanent workspace has more than one conversation,
file rollback and the checkpoint restart points in Rewind are disabled with a
reason, because restoring one transcript's snapshot would overwrite another
conversation's files. Snapshot capture still runs; the guard is at the
restore/regenerate entry points.

### Files

`FilesScreen.kt` / `FilesViewModel.kt`. Browse, preview text and images (binary
and oversize are *reported*, not rendered as mojibake), search the current
folder, sort by name/modified/size, import via `OpenDocument`, export via
`CreateDocument`, delete with a dialog, and a header showing the workspace quota
as `files · bytes`. A row's export and delete live behind one overflow menu. All
paths go through `SessionWorkspace.resolve`.

The same screen opens from a chat (conversation-scoped path rules) and from a
workspace detail (no conversation, so no path-rule control). Its **Workspace
location** action shows the absolute directory for the user and copies it; it
never enters a request. The empty state says "workspace" rather than
"conversation's folder" when opened without a conversation.

A `.md` or `.markdown` preview is rendered through the same `MarkdownText` the
transcript uses, with the Source icon as a rendered/raw toggle: the default is the
readable form, and the raw file is one tap away for a fence that does not close
or a table the renderer lays out badly. `isMarkdownName` decides by extension
rather than MIME, because providers disagree about the MIME type of `.md` and the
name is what the list shows. Everything else stays monospace.

Two problems used to sit here and are fixed: `workspace()` is now `suspend` and
reads the conversation off the main thread, and `refresh()` calls `usage()` once
instead of walking the tree separately for bytes and file count.

### Model picker

`ModelPickerDialog.kt` + `ChatViewModel.models()`. The dialog reads the cached
model list **without making a request**, shows it immediately, and refreshes in
the background. The cache is populated when the conversation resolves its
effective model, so the common case has a list before the dialog is drawn.
Blocking on a forced refetch was the "Model" dialog spinning forever: the
information to fill it was already in memory, but the UI discarded it and waited
for the network.

A genuinely cold list shows "Loading models…" and is bounded twice: the HTTP
call created for `/models` has a **20-second call timeout** (the shared client's
eleven-minute read timeout exists for reasoning replies and must not apply here),
and the dialog has a 25-second guard around the whole load. On failure or
timeout with a cached list, the list stays usable and the refresh failure is
logged; with no list, the error is shown with a **Retry** button. Selecting a
model dismisses the dialog.

The dialog also has a **Provider** section. Each profile is a chip; selecting one
calls `ChatViewModel.setProvider`, which updates `conversations.providerId`,
clears `model`, `reasoningEffort` and `thinking` in the same statement, and
reloads the model list for the new provider. The transcript is unchanged — the
switch only affects later turns. It is refused while a reply is streaming.
Switching away from the assistant's provider also stops the agent's model from
being used as a fallback: `publishModelState` resolves the assistant's model only
while `agent.providerId == conversation.providerId`.

### Settings

`SettingsScreen.kt` / `SettingsViewModel.kt`. **Model providers** lists the
profiles. Adding one opens the known-provider picker first; a known provider
shows only the API key field, while **Custom provider** (or **Customize
endpoint**) opens the editor with name, kind, HTTPS base URL, password-style
key, reasoning-field mode, stream-usage switch and fallback model ids. Save
writes
the row and key through `AgentRepository.saveProvider`; a blank key removes it.
"Test connection" calls `GET /models` with the unsaved values and reports what it
sees. The built-in DeepSeek profile cannot be deleted. **A stored key can be
deleted without deleting its provider**: the editor has a **Delete saved key**
action when a key is stored and the field is empty, and the web-tools section has
one for the DeepSeek-tools and Exa keys together. Media backends have the same
action in their dialog; `saveMedia` keeps an existing key when the field is
blank, so clearing it needs its own control. OAuth sessions are a separate
credential and are ended by the existing **Sign out**. **Web & media tools**
selects the search and fetch backend independently (DeepSeek/Exa) and stores
their keys separately; a backend without a key shows a warning and its tool stays
unregistered. Below them, the five paid media tools each have a row with an
**Assistant / Configured provider / Separate API** backend. Provider mode lists
only profiles whose kind supports the capability and fetches their models,
narrowed by the model tags where they exist; Separate API takes an HTTPS endpoint,
a Keystore-stored key and a model id. Demo mode and the SSH switch live below
those sections.

Settings is grouped into foldable sections: Providers stays open; Web & media,
Demo & SSH, Turn limits, Usage, Backup, Approvals, Diagnostics, Local, Display,
Language and Time start collapsed. Each header states its own state (key
presence, current round count, configured rule count, current language, when the
time hint is added) so a folded row still answers the question that brought the
user there. Open state uses `rememberSaveable`, so rotation does not reset it.

**A block can be opened from elsewhere.** `SettingsSectionId` addresses one of
the thirteen blocks; `MainActivity` carries a one-shot `startSection` into the
screen, and the chat menu's **Provider & key** row opens `01 / Models` directly
instead of landing on the Settings top. Two more doors use the same anchors: the
per-turn usage line's expanded detail has **Open usage settings** (opens
`05 / Usage`), and the home backup reminder opens `06 / Backup`. The screen
keeps one `BringIntoViewRequester` per block: the requested block is expanded,
scrolled into view and tinted for 1.6 s, then the flash clears. Ids are
deliberately not indices — adding a block must not move an address. The search
field lists its matches as rows above the sections; tapping one clears the query
and jumps to that block, rather than only filtering the screen and leaving the
reader to find the match.

**Usage defers its read.** `SettingsFold` reports when a section becomes
expanded, and `UsageSection` uses that to call `refreshUsage()` — opening
Settings no longer scans `messages` for a report the user may never look at. A
folded Usage row says "Open to count local usage" until it has been opened,
rather than claiming a read that has not started.

**Turn limits** (`04 / Turn limits`) exposes the same global tool-round setting
as the chat menu. Both write `SecureStore.KEY_TOOL_ROUNDS`; `SettingsViewModel`
reads and writes it through one helper, and `ChatViewModel.refreshConfiguration`
re-reads it when a conversation is entered. A round is one model response plus
the calls it requested, so the label says "Tool rounds per turn"; the section
also owns the separate total-call budget (`KEY_TOOL_CALLS`, default 32, range
1–256). Raising either budget does not change which tools are allowed.

**Display** (`10 / Display`) is a `LayoutPreference` of Auto / Compact /
Comfortable. Auto derives the shell from the window; Compact forces the
single-column shell, and Comfortable keeps the wide shell. It is supplied at the
root through `LocalLayoutPreference`, so rotation and split-screen still work
under Auto, and is persisted under `layout.preference`. It is a reading
preference, not a per-ratio selector. The same section also holds the
`ThemePalette` (ember / moss / indigo / plum, persisted under `theme.palette`),
`ThemeMode` (system / light / dark, under `theme.mode`) and `SurfaceFamily`
(warm / slate / sepia, under `theme.surface`). All three are read at the
composition root, above the screen that changes them, so a chip tap repaints the
whole app at once; `MainActivity` also paints the window background from the
mode and family before the first Compose frame. None is read by a tool, a policy
or a request — they are presentation only.

**Language** (`11 / Language`) sets the system-owned per-app locale through
`LocaleManager`: 中文 or English. Chinese is the default, set by
`InhumanApp.ensureDefaultLanguage()` only when the system has no per-app locale
yet; a non-empty choice is never overwritten. Nothing is stored in
`SecureStore` — the platform persists the locale and recreates the activity,
which is why the chips reflect the live value rather than a copied one.

**Time** (`12 / Time`) decides whether a request marks when each user message
was sent: after a gap (default, 5/10/30/60 minutes), every message, or never.
It is request formatting, not a capability, and it is global rather than
per-conversation: the prefix is derived from stored timestamps, costs one cold
request when it changes, and a per-conversation copy would add a schema column
and a second place to look for the same decision. The mechanism, the anchor for
the first message and the cache argument are in "Time hints on the wire" above.

Settings is numbered `01` Models, `02` Web, `03` Runtime, `04` Turn limits,
`05` Usage, `06` Backup, `07` Approvals, `08` Diagnostics, `09` Local,
`10` Display, `11` Language, `12` Time, `13` Startup.

**Demo mode is the offline verification path.** `demoEnabled()` reads
`secure.get(SecureStore.KEY_DEMO_MODE) == "1"` (`ChatViewModel.kt:615`), and
`refreshConfiguration()` publishes `configured = demo || hasKey` (`:609-612`). With
file tools on, the demo creates a file and then deletes it, so the tool loop, the
tool results and the closing summary are all reachable with no key, no network
and no bill.

**It no longer reaches the approval gate on its own.** Deletion does not ask by
default, so the demo's delete call runs. To exercise the dialog and the declined
chip, configure a rule — `delete_file = Ask` — and the same script walks into it.
That is a deliberate consequence of the approval model in
[09-approvals.md](09-approvals.md), not a gap in the demo. Send `plain` in a
message to get prose instead of a tool turn.

## No API key, and no demo mode

- The composer is disabled with the placeholder "Add an API key to start"
  (`ChatScreen.kt:4513-4515`), and attach and send are disabled with it.
- `send()` refuses with "Add an API key for <provider> first, or switch on demo
  mode." (`ChatViewModel.kt`); `regenerate()` refuses likewise. The provider name
  comes from the conversation's copied `providerId`, not from a hardcoded vendor.
- Demo mode counts as configured **without** a key, and the demo model list is
  fetched separately by `demoModelsIfEnabled` (`:301-302`) only so the context
  gauge has a denominator.
- The model picker's error branch is reachable: `models()` returns the failure,
  so a key-less user gets an explanation rather than an empty dialog
  (`ModelPickerDialog.kt`). Selecting a model dismisses the dialog.

`AndroidManifest.xml` declares `INTERNET` explicitly (the app's own clients need
it; the sandbox's no-network rule applies to code the model writes), and
`WorkspaceDocumentsProvider` lives in `core/data`.

## Tests, and what they carry

| Test | Asserts |
| --- | --- |
| `DeltaCursorTest` | The property "the pieces joined are the whole reply, however it is cut", over every chunk size; no emission when nothing is new; no duplicate on a replayed prefix; a restart on shrink; the `initialText` start; silence for an empty reply. |
| `ContextUsageTest` | Window-without-measurement is known but not computable; no window ⇒ no fraction and `summary` is a bare count; neither ⇒ nothing drawn; 25% of 1M ⇒ `25% · 262K / 1M`; a non-zero amount never shows 0%; over-window clamps to 100% / 0 left; `contextWindow = 0` treated as absent; `TokenFormat` grouping, including "10K" for 9,960 and never a comma. |
| `WireHistoryTest` | A dangling assistant `tool_calls` gets its missing tool result inserted **before** the next user message, not at the end; a complete block and a call-free assistant message are untouched. Also that SSH tool arguments lose `password`/`privateKey`/`passphrase` before storage, including the wrapped form. This is the HTTP-400-on-every-later-turn repair and the credential-persistence guard. |
| `TimeHintsTest` | The time-hint rule: off adds nothing; every message carries its own send time; in gap mode the first message is the anchor and the threshold is inclusive; the gap is measured from the previous **user** message; a backwards clock does not qualify; a missing timestamp is not rendered as 1970; the wall clock follows the device zone; the two stored preference values round-trip, clamp and fall back to the default when unreadable; and the plan keys hints by stored id, leaves non-user rows alone and measures the unstored draft after the last stored user message. This is the half of the feature a device cannot re-observe, since a request built days ago is gone. |
| `TurnSummaryTest` | Rounds of one turn sum (prompt, completion, cache, generation); a missing field stays missing; a turn still holding a tool result, a running tool call, or a streaming answer is not complete; two turns get independent footers; the range covers exactly the turn's rows, a transcript that begins mid-turn still forms one turn, and slicing is clamped against a shorter list. The range cases exist because the summary used to carry copies of those rows and the wire inspector now slices the transcript with the indices instead. |
| `ConversationToolsTest` | The assistant ceiling with `null` and explicit selections; a conversation keeps a tool the assistant no longer has; SSH off hides the row but preserves the stored name; applying stores catalogue order. This is the "new tool reaches an old conversation without inventing a capability" rule. |
| `ImageSizingTest` / `ImagePreprocessorTest` | Fitting a 4032×3024 photo into 1568×1176, never upscaling a small image, and choosing a power-of-two sample size, on the JVM; then the same decode/scale/encode on a device, including the 1 MiB ceiling and transparent-PNG-to-WebP. This is the phone-side image pipeline that replaced accepting a 4 MiB file and silently dropping it at send. |
| `CameraCaptureTest` (instrumentation) | The `.capture` FileProvider writes and reads the URI the camera receives, a saved capture name resolves to the same file, and an abandoned capture older than the ceiling is swept by the next one. This is the half of "take a photo" a screenshot cannot prove: a misconfigured provider only shows up as an empty file after the camera closes. |
| `ConversationShareTest` (instrumentation) | The `.share` FileProvider reads back the Markdown the chooser is handed. A wrong authority or path resource only shows up as a `SecurityException` in the receiving app. |
| `ConversationUploaderTest` | The upload posts the Markdown to `/conversation` with the version header, and a non-2xx response is a failure naming the status. A loopback `HttpServer` stands in for the LAN server. |
| `PdfVisionPagesTest` | The PDF-vision page arithmetic: default first four pages, explicit range, per-call ceiling, page beyond the document, backwards/zero pages. |
| `PdfVisionRenderTest` / `PdfVisionToolTest` (instrumentation) | PDFBox rasterizes a page to a bounded JPEG; an image-only PDF goes through the whole tool with a fake provider, one image part on the wire and the transcription text returned. |
| `ConversationMarkdownTest` | The header names title, time, model and tool policy; omitting tools removes their sections and says so; including them keeps fenced JSON arguments and fenced text results; reasoning is a blockquote; attachments are listed without bytes; an error follows the answer; a tool result containing a triple backtick gets a longer fence; export names lose filesystem-reserved characters and keep unicode. |
| `WorkspaceZipTest` | Relative paths and contents survive; an empty directory gets an entry; an empty workspace makes a valid empty zip; a symlinked file or directory outside the workspace is skipped and counted; a Windows junction is not followed. |
| `SnapshotStoreTest` | `start` and a later tool checkpoint restore their own file versions; added/deleted/modified paths are diffed by content; a checkpoint whose blob has gone leaves the workspace byte-for-byte as it was; a restore leaves no staging directory behind; stats count turns and pruning keeps the newest; `turns` lists each retained turn with its checkpoint count, newest first. This is the file half of checkpointed rollback. |
| `WindowFrameTest` | A 640×360 landscape phone and a 900×400 wide-short window stay single-pane; a 700×700 foldable is Medium/single-pane; 1024×768 and 1280×900 use two panes; a 360dp phone uses a FAB and the 1.5× font case uses the header overflow. This is the axis-classification half; the screenshot matrix is still required for composition mistakes. |
| `FollowScrollTest` | A horizontal drag does not stop the transcript following the newest content; a vertical one does; and the app's own `SideEffect`/programmatic scroll never does. This is the half of "jump to latest" that a screenshot cannot show. |
| `ToolCatalogVisibilityTest` | every `remote = true` tool is absent from `ToolCatalog.visible(false)` and present only in `visible(true)`; ordinary tools remain in both. This is the one list every user-facing picker and approval table reads. |
| `BackupFolderTest` | Deterministic `inhuman-backup-yyyyMMdd-HHmmss.ibak` naming, collision suffixes (` (1)` before the extension), and human-readable folder labels extracted from SAF tree document IDs and URIs. |
| `ChatMenuTabTest` | The `All` filter tab shows every workbench section while a specific tab filters to its own section. |
| `ConversationSignalTest` | The home row's state rule: a running turn outranks an older unseen reply; an approval/consent wait is **needs you**, not generating; a finished status never claims to be generating; a failed turn stays failed; a blank phase is absent rather than an empty label; an unknown stored state invents no badge. This is the pure half of the row the device can only sample. |
| `TurnNotificationsTest` (instrumentation) | Drives two real `TurnStatus` records through the service: summary plus two children, finishing one demotes to the surviving child, finishing both clears them. Also asserts an awaiting-approval turn has **Review** and **Stop**, and no one-tap Approve/Deny, and that the same registry is published to the home list's `running` flow and emptied when the turn ends. |

These are pure JVM logic for the reason `AGENTS.md` gives: the device cannot
observe these states, so the argument has to live in a test.
