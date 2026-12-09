# Background jobs: a completion that starts a turn

Status: **implemented** (0.56.45) except the notification-only default, which is
deliberate. Written 2026-12-09 after the ComfyUI
wait work in 0.56.39/0.56.41.

## The problem, measured

A long job has no good home in this app today.

| shape | what it costs |
| --- | --- |
| `comfy_image(wait=true)` / `comfy_job(wait)` | one turn blocked for the whole render — 17 s warm, 35 s two-pass, minutes for a 65 MP upscale |
| `comfy_image(wait=false)` + polling | what the uploaded conversation actually did: **101 `comfy_job` calls**, then the turn's tool-call budget ended it while the render was still going |
| a `sleep` tool | observes nothing, so the model polls afterwards anyway |

The third row is why `ToolWait` exists (`core/ai/.../tools/ToolWait.kt`): the
waiting belongs to the tool, where it is one small GET instead of a conversation
round trip. But it does not solve the real case — a render that outlives a turn.
The user cannot do anything while the turn blocks, and the turn's budget is finite.

DSH's answer is a **background job**: the model registers work, the reply finishes
normally, and when the work completes it **triggers a new request** in the same
conversation.

## What already exists here, and must be reused

This is not a new turn loop. Three pieces already do the hard part:

- **`scheduled_tasks` + `ScheduledTaskWorker` + `runScheduledTurn`** — "a timed run
  is the ordinary turn loop with nobody present". It builds the same
  `ChatViewModel` through `ChatWiring.chatViewModel` with `unattended = true`,
  refuses every Ask/consent instead of publishing a dialog
  (`UNATTENDED_MARKER`), records `unattendedRefusal`, and never retries.
- **`messages.injected`** (schema v26, A29) — a real user row that is *not* a turn
  root. A completion notice is exactly that: the model must read it, and the turn
  grouping must not treat it as a new user turn.
- **`CONTINUE_INSTRUCTION`** — a wire-only instruction, never stored.

A background completion is therefore: **an event-triggered unattended turn**. The
trigger source is new; nothing else is.

## Design (S1: one job kind, opt-in, foreground only)

### Storage

```
background_jobs(
  id            TEXT PRIMARY KEY,      -- the server's job id
  conversationId TEXT NOT NULL,
  kind          TEXT NOT NULL,         -- "comfy" for now
  recipe        TEXT,                  -- what was asked, for the notice
  requestedAt   INTEGER NOT NULL,
  firedAt       INTEGER,               -- set exactly once; the idempotency guard
  status        TEXT NOT NULL          -- pending | collected | failed | lost
)
```
Schema v37, one migration. `firedAt` plus a unique index on `id` is the
idempotency guarantee: a watcher that restarts must not fire twice.

### The watcher

`BackgroundJobWatcher` — application-scoped, **one** coroutine, running only while
`status = 'pending'` rows exist. Every 10 s it asks the server for each pending id
(`/history/{id}` then `/queue`); on terminal state it writes the outcome and fires.

### Firing

1. append a **tool-result-shaped** message for the finished job (the model sees its
   own call's outcome in history, as it would after any tool);
2. if the conversation is idle, start `runScheduledTurn`-style with a wire-only
   instruction: *"the background render finished; report it and show the image"*;
3. if a turn is streaming or queued, **wait** — queue the firing behind it, never
   interleave. Two loops writing one transcript is the bug this rule prevents.

### Several jobs, one loop

"Several background jobs" and "one turn loop" are not in tension, and the first
draft of this proposal wrongly fused them:

- **Pending jobs: as many as you like.** Starting three renders and collecting them
  as they land is the point. The watcher walks every `pending` row; there is no
  cap on rows, only on what the *server* can run at once (`comfy_job action="list"`
  already reports the queue).
- **Turn loops: one at a time.** Two `runScheduledTurn` coroutines writing one
  transcript produce interleaved assistant rows with no defined order, and break
  the turn-root rules `messages.injected` exists for (A29). So a completion
  **never starts a second loop**.
- **A completion that arrives mid-turn does not wait for the turn to end either.**
  It goes in through the path already built for exactly this: the injected-user-row
  channel, appended after a complete tool group, before the next request. The model
  sees it in the same turn; no second loop is involved.
- **Simultaneous completions coalesce.** Three jobs finishing inside two seconds
  must not become three turns (three requests, three times the cost): the watcher
  collects everything terminal in one pass and fires **once**, naming all of them.

### Who consents, and to what

A completion spends a request the user did not type, so the consent has to sit at
the moment of the decision, not in a settings page nobody opens. (The first draft
put it in a per-conversation switch and added a global default-off; that is the
SSH-shaped pattern, and it is too heavy for "render this image and tell me when it
is done".)

- **The tool call is the ask.** `background=true` returns a card: *"Render in the
  background? It will spend one request when it finishes."* One tap in the chat,
  where the user is already looking. Nothing fires without that tap.
- **Settings carries the relay, not the gate**: *Always allow background jobs* (off
  by default). With it on, no per-job card; the completion notice still says a
  request was spent.
- **The conversation records the grant** so the audit trail exists, and so the
  notice can be honest about which jobs were auto-allowed.
- **Off means off**: with no card answered and the setting off, `background=true`
  behaves like `wait=false` -- submit, return, no trigger.

### Capability: the job carries intent, never authority

The rule is not "a background job gets no tools". A fired turn runs the ordinary
loop and therefore has whatever the conversation has **now**. What a job must never
carry is a **captured tool set**: registered while `write_file` was on, firing after
the user turned it off, is exactly the escalation the capability model forbids --
a stored snapshot becoming authority.

- the job stores parameters (recipe, prompt, path, seed) -- data;
- it stores what it **needs** (`requires = ["comfy_image"]`) and the firing turn
  checks that against the current selection: a removed capability becomes a
  reported refusal, never a silently weaker turn;
- it can never carry an approval, an SSH grant, a download grant, or a widening of
  the conversation's tool set.
- **Unattended rules apply.** No approvals, no retries, one attempt, refusals
  reported. A job that would need an Ask is not a background job.
- **Role-play scenes** hide tool rows by default (A46) — the completion notice must
  respect that and appear as story-level status, not a tool card.
- **Process death is a real state.** ComfyUI keeps no durable job record: after a
  restart, a pending id is `lost`, and the notice says so instead of pretending.
  The same rule `comfy_job` already documents.
- **No notification service.** S1 does not run when the app is dead. A killed app
  leaves `pending` rows that resolve to `lost` on next launch. Adding a foreground
  service or WorkManager is a separate decision with its own battery and
  notification-permission questions.

## Alternatives considered

| option | why not |
| --- | --- |
| keep blocking (`ToolWait`) | correct for ≤300 s, wrong for a 5-minute render: the turn is unusable |
| a `sleep` tool | observes nothing; the model polls afterwards, having spent the time twice |
| WorkManager periodic poll | no event, wakes the device, and a 15-minute minimum is wrong for a 25 s render |
| server webhook | ComfyUI has none; the vendor video API may, and that would be a *better* S1 for video than polling |

## What S1 needs, in order (done in bold)

**1. schema v38 `background_jobs` + `BackgroundJobDao` (fire-once in SQL)** -- done,
`core/db/.../BackgroundJobEntity.kt`, migration `MIGRATION_37_38`.

**2. `comfy_image(background=true)`, registered with approval as the consent** --
done: `needsApproval` asks, the row records `consented = 1`, and the call already
submitted, so the render starts either way.

**3. `BackgroundJobWatcher.sweep()` -- settle, claim exactly once, coalesce** --
done, with `BackgroundJobWatcherTest` (6 cases: fire-once, no consent, failure,
vanished, still running, three at once).

**4. `BackgroundJobRunner` + the app-scoped 15 s loop + a completion notification**
-- done (`app/.../BackgroundJobRunner.kt`, started from `InhumanApp`). The report is a
notification that opens the conversation; it spends no request.

**5. firing a turn + the Settings relay -- done** (`BackgroundJobRunner.maybeFire`,
`ComfySettings.backgroundReport`, the switch in the ComfyUI dialog). Off by default;
with it on, one turn per conversation, coalesced, skipped while that conversation is
already mid-turn (`TurnNotifications.snapshot()` is the busy check).

Known rough edge, recorded rather than hidden: `startSend` always persists a user
row, so a fired turn appears in the transcript as a user message prefixed
`[background job]`. Making it invisible needs a `persistUser = false` path through
the request builder, which is a change to the turn loop -- not worth it yet, and the
prefix keeps it honest about who spoke.

The original list, for reference:

1. schema v37: `background_jobs` (id, conversationId, kind, parameters, requires,
   requestedAt, firedAt, status) + `BackgroundJobRepository` (insert / pending /
   fire-once);
2. `comfy_image(background=true)` and `comfy_job(action="background")` — register
   instead of wait, and return the consent card;
3. `BackgroundJobWatcher`: one coroutine, walks every pending row, **coalesces**
   everything terminal in one pass into a single firing;
4. the firing path: injected row (mid-turn) or `runScheduledTurn` (idle), with the
   `requires` check against the current tool selection;
5. Settings **Always allow background jobs** + the completion notice;
6. tests: fire-once (the unique index, not a flag), three jobs finishing together
   produce one turn, mid-turn delivery, a job whose `requires` was removed reports
   instead of running, `lost` after restart, nothing fires with the setting off and
   no card answered.

Not in S1: video jobs (better served by a webhook), multiple job kinds, reminders.

## The question this proposal answers "yes" to

Is a completion-triggered turn worth the machinery? **Yes, for one reason:** the
alternative costs the user either the turn (blocking) or their budget (polling),
and both were measured in the same conversation. Everything else — the switch, the
notice, the lost state — exists to keep it from becoming a second, unaudited way
to spend the user's money.
