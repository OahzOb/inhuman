# Background jobs: a completion that starts a turn

Status: **proposal** (not implemented). Written 2026-12-09 after the ComfyUI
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

### Limits, all of them load-bearing

- **Off by default.** `conversations.backgroundTriggers` (schema v37), a row in the
  chat menu. A completion spends the user's money on a request they did not type,
  so it is disclosed where it is turned on and in the completion notice, the same
  way `paid` tools are.
- **No capability.** The job carries an id and a conversation id. It cannot carry a
  tool selection, an approval, an SSH grant or a download grant; the triggered turn
  uses whatever the conversation has *now*, which the user controls.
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

## What S1 would need, in order

1. schema v37 + `BackgroundJobRepository` (insert / pending / fire-once);
2. `comfy_image(background=true)` and `comfy_job(action="background")` — register
   instead of wait;
3. `BackgroundJobWatcher` + the firing path through `runScheduledTurn`;
4. chat-menu switch + the completion notice card;
5. tests: fire-once, wait-behind-a-running-turn, `lost` after restart, no firing
   when the switch is off.

Not in S1: video jobs (better served by a webhook), multiple job kinds, reminders.

## The question this proposal answers "yes" to

Is a completion-triggered turn worth the machinery? **Yes, for one reason:** the
alternative costs the user either the turn (blocking) or their budget (polling),
and both were measured in the same conversation. Everything else — the switch, the
notice, the lost state — exists to keep it from becoming a second, unaudited way
to spend the user's money.
