# 03 — The AI layer: provider, streaming, tools, and web search

Module: `:core:ai`. It has **no Compose and no Activity**, which is what lets all
of it be tested on the JVM. If you are adding provider behaviour, it belongs
here; if you are adding UI, it does not.

## The two interfaces

`ChatProvider` (`core/ai/src/main/kotlin/com/inhuman/core/ai/ChatProvider.kt:19`)
is deliberately thin: `id`, `listModels()`, and
`stream(request): Flow<StreamChunk>`. The file states what is *not* in it —
retries, key management, persistence, tool execution — because those are policy
and belong to the layer with the context to decide. **That is still true of the
provider: the retry policy lives in `ChatEngine`, not here** (see "Retrying a
failed round" below).

Its contract, worth quoting because callers rely on it: the flow **completes
normally on a clean finish** and emits `StreamChunk.Failure` for anything that
went wrong; cancelling the collector must cancel the underlying request
(`ChatProvider.kt:27-34`).

`Tool` (`core/ai/src/main/kotlin/com/inhuman/core/ai/Tool.kt:25`) is the other:
`name`, `description`, `parameters` (a raw `Map<String, Any?>` JSON Schema),
`mutates`, `needsApproval(arguments)`, `execute(arguments): ToolResult`. Two of
its rules are load-bearing and are argued at length in that file:

- **`needsApproval` takes the arguments.** Approval is per call, not per tool.
  "Writing a new file may be fine while overwriting an existing one is not." A
  boolean baked into the tool cannot express that, so every such tool ends up
  asking every time — which trains the user to approve without reading, and is
  worse than no gate at all (`Tool.kt:8-17`).
- **`mutates` is not `needsApproval`.** `mutates` asks "can this turn be
  replayed?" *afterwards*; `needsApproval` asks "may this happen?" *before*
  (`Tool.kt:58-66`). It has no default value on purpose: a default would be
  wrong in the dangerous direction, leaving regenerate enabled on a turn that
  writes (`Tool.kt:68-74`).

**Where approval is actually decided has since moved, and `needsApproval` is now
a hook rather than the gate.** The interface still declares it per call
(`Tool.kt:84`, defaulting to `false`), but **no tool overrides it to return
true** — `FileToolsTest` asserts the set of tools that ask is empty. The decision
belongs to the user's configured rules (`core/ai/…/policy/PolicySet.kt`), applied
by the turn loop; `ChatViewModel.kt:1187-1213` consults `Deny`/`Blind` as
refusals first, then `Ask`-or-`needsApproval` as the dialog. So read
`needsApproval` as "this call must always be asked about, whatever the rules
say" — a capability nothing currently needs, kept because a future tool might.
[09-approvals.md](09-approvals.md) is the model.

`execute` must not throw for an ordinary failure. A missing file, a quota
exceeded and a refused path are normal outcomes that belong in the returned text
where the model can read them; a thrown exception ends the turn and tells the
model nothing (`Tool.kt:86-94`). `ToolResult.error()` is still fed back to the
model — a tool result the model never sees is a turn that cannot recover
(`Tool.kt:111-118`).

## StreamChunk: why the stream is typed

`StreamChunk` (`core/ai/src/main/kotlin/com/inhuman/core/ai/StreamChunk.kt:33`)
is a sealed interface of `TextStart/TextDelta/TextEnd`,
`ReasoningStart/ReasoningDelta/ReasoningEnd`,
`ToolCallStart/ToolCallDelta/ToolCallEnd`, `Usage`, `Finish`, `Failure`, `Raw`.

Three facts drive the shape, and all three are places implementations go wrong:

- **Reasoning and text are separate channels.** A model that emits reasoning and
  then text one token at a time, interleaved, cannot be represented as a growing
  string without losing which part is which (`StreamChunk.kt:19-23`).
- **Tool-call arguments arrive as string fragments** and must be concatenated
  before they parse. `ToolCallDelta.inputDelta` is a `String`, deliberately not
  parsed (`StreamChunk.kt:69-79`).
- **`ToolCallStart.index` is the provider's ordering key, not arrival order.**
  OpenAI streams parallel tool calls interleaved and identifies each by `index`;
  keying on arrival order silently corrupts the arguments of every call after
  the first (`StreamChunk.kt:56-62`).

`Finish` is an explicit signal rather than an inference from the socket closing,
so a truncated connection can be told apart from a clean finish — one should be
retried and the other should not (`StreamChunk.kt:101-107`). The engine retries
the failure chunk; a `Finish` is trusted, including `Unknown`, because some
compatible servers simply stop without a finish frame.

## Retrying a failed round

The provider has no retry. `DeepSeekProvider` even sets
`retryOnConnectionFailure(false)`; OkHttp cannot know whether a retried POST
already produced billable tokens. The **engine** retries instead
(`core/engine/…/RetryPolicy.kt`, applied in `ChatEngine`), because it is the
first layer that knows what the failed attempt already did.

- **Five re-sends, six requests.** `RetryPolicy.DEFAULT_MAX_RETRIES = 5`. The
  delay starts at 1 s, doubles, and is capped at 15 s, with up to 250 ms of
  jitter; the fifth wait is 15 s, so exhaustion takes roughly half a minute
  before the manual Retry banner appears. The error says how many retries
  happened.
- **Only transient failures.** HTTP 408/425/429 and 5xx, an `IOException`
  (connection reset, DNS, TLS read, no response headers), or a message with a
  transient marker. Authentication, billing/quota exhaustion, context overflow,
  a malformed request and a certificate/hostname failure are not retried: they
  will not change, and five more sends only make the message arrive later.
  `StreamChunk.Failure.statusCode` is the HTTP status when one exists; the policy
  prefers it over matching the body, because a 400 whose JSON mentions a timeout
  is still a refused request.
- **Per round, never across a completed tool group.** A round is retried before
  its assistant message is committed and before any tool in it runs. A retry in
  round 2 therefore cannot re-execute round 1's `write_file` or `ssh_exec`;
  `ChatEngineTest` pins the tool execution count at one.
- **The failed attempt's output is discarded.** These APIs offer no resume, so a
  retry is a fresh completion. The engine clears its text/reasoning/tool builders
  and tells the host with `EngineEvent.Retrying`; the Android row drops its parts
  and replaces its delta channel so the incremental Markdown renderer starts from
  an empty document rather than appending the second answer to the first. Any
  tokens the provider billed for the abandoned attempt are not visible in the
  usage line, which reports the successful attempt.
- **`Finish` beats a closing socket.** An `IOException` that arrives *after* a
  `Finish` chunk is treated as closing noise, not as a reason to replay the
  answer. A decoder failure after `Finish` is not ignored this way; it can mean a
  lost tool call.

The manual **Retry** (`chatErrorAction`) remains for the case where five
re-sends did not help, and for non-transient failures where retrying would be
wrong.

## Request and message types

`core/ai/src/main/kotlin/com/inhuman/core/ai/ChatTypes.kt`. The non-obvious
parts, all of them measured against the live API rather than assumed:

### Reasoning must be sent back, and the rule is not the documented one

`ChatMessage.reasoning` (`ChatTypes.kt:91-117`) carries a table measured against
the live API:

| request | result |
| --- | --- |
| thinking on, tools present, reasoning omitted | **HTTP 400** |
| thinking on, tools present, reasoning echoed | 200 |
| thinking off, tools present, reasoning omitted | 200 |
| **thinking on, NO tools, reasoning omitted** | **HTTP 400** |
| thinking on, no tools, reasoning echoed | 200 |

DeepSeek's docs tie this to `tools`; the measurement says the deciding factor is
**thinking mode**, not tool use. The error text is explicit: *"The
`reasoning_content` in the thinking mode must be passed back to the API."* The
consequence is that a transcript which drops reasoning works right up until a
thinking turn is replayed, and then fails with a 400 that points at the wrong
thing. Sending reasoning when thinking is off is harmless.

**Storage consequence: reasoning has to be persisted with the message.** See
[04-data-persistence.md](04-data-persistence.md).

### Images: `image_url` must be an object, and the model must be checked first

Two shapes are plausible and only one works. `image_url` as an **object**
containing `url` returns 200; as a bare string it returns
`422 ... invalid type: string, expected struct OpenAIChatMessageContentPartImage`
(`ChatTypes.kt:49-53`, `DeepSeekRequest.kt:116-124`). The field is named after a
URL, which is exactly what invites the wrong guess.

`ChatImage` carries **bytes, not a path** (`ChatTypes.kt:38-45`). The request
builder is a pure function from a request to JSON; giving it a path would make
it do file IO, make it untestable without a filesystem, and put the read inside
the transport where the workspace sandbox has not been consulted. Bytes are read
at the moment history is assembled, through the sandbox.

The attach path prepares the image before staging it
(`ImagePreprocessor.kt`). It decodes with a power-of-two `inSampleSize`, applies
the EXIF orientation, fits the long edge to 1568 px, and re-encodes to JPEG
(quality 85) or WebP (quality 90 for alpha/PNG/WebP/GIF sources), lowering
quality and then dimensions until the result is at most `maxReadBytes`
(1 MiB). Only the prepared copy is stored in `attachments/`; the original is not
kept, because the transcript stores a path and the model would never see the
full-size bytes anyway.

This is **not** a provider requirement or a billing optimisation: every vision
provider resizes before inference, and they bill by the resulting tokens, not by
file size. The local limit exists because the bytes are base64-inlined into the
request and held in memory on a phone -- and because provider byte limits differ
(Claude 5 MB, DeepSeek 32 MB inline) while this app supports any
OpenAI-compatible one. The provider's own resize rule is documented in
[DeepSeek's Vision guide](https://api-docs.deepseek.com/guides/vision): images
are scaled to roughly a 1300×1300 pixel budget and capped at 1024 tokens each,
so a 2000×2000 and a 5000×5000 image cost the same after resizing.

**The app adds no image-count ceiling of its own.** The provider's documented
limits are the boundary: 600 images per request, a 48 MiB request body, 32 MiB
per inline image, 64 MiB of images per request without the Files API, and an
8192 px side that drops to 4096 px once a request carries 15 or more images. At
the app's 1 MiB prepared size the 48 MiB body binds long before the count does,
so a smaller client number would refuse requests the API accepts. The Android
composer stages a multi-pick one image at a time but does not cap the count.

**Capabilities are checked before the image is ever built**
(`ChatTypes.kt:56-61`). Sending an image to a text-only model returns **200** and
the model answers about `[Unsupported Image]` while sounding like it looked.
Nothing at the transport layer can detect that, so the guard lives where the
model is known — `RemoteModel.supportsVision`
(`core/ai/src/main/kotlin/com/inhuman/core/ai/RemoteModel.kt:24`).

### Tool calls are echoed byte-for-byte

`ToolCall.argumentsJson` is the **assembled string as the provider sent it**,
not re-serialised from a parsed object (`ChatTypes.kt:23-27`). Re-serialising
would change key order and whitespace, and the transcript is compared against
what the provider produced.

### Sampling parameters are per request, and most turns send none

`ChatRequest` carries optional `temperature`, `topP` and `maxTokens`; null means
"provider default", never a zero, so an assistant that has not chosen anything
sends none and the provider's own defaults apply. Three places set them:

- **Auxiliary requests.** Every app-side completion that is not the turn itself
  carries the **conversation's own** reasoning settings (`thinking` and effort,
  through `AuxiliaryReasoning`) and a ceiling that is headroom rather than a
  length: the session brief and compaction pass 16,384 for exactly that reason,
  and the helpers follow — `rp_preview` 16,384, `read_pdf_vision` 8,000,
  `suggest_replies` 1,200, the rehearsal player 1,500. A private
  `thinking = false` is not a setting this app can make on another provider's
  behalf: where the wire format has no such field the model thinks anyway and
  the ceiling becomes the whole answer (`docs/07-gotchas.md` A50). The page
  preview sat at 4,000 until a conversation at `effort = max` spent all of it on
  reasoning and returned no description; a ceiling has to be sized for the
  settings the request carries. The two scene passes are the exception, and they
  are latency-capped (4 s / 20 s) rather than reasoning-capped, so they fail safe
  into their fallbacks.
- **A role-play turn.** A character card may pin `temperature`, `topP` and the
  reply-token ceiling. They travel `EngineTurn` → `ChatRequest` unchanged, and
  the per-round retry re-sends the same request object, so a retried round cannot
  change sampling.
- **Nothing else.** A plain conversation turn still sends none, so its request
  shape is exactly the pre-role-play one.

Wire names differ per adapter: `temperature`/`top_p`/`max_tokens` in the
OpenAI-compatible and DeepSeek bodies; `top_p` in Responses, written only in the
same branch as `temperature` (both are omitted while reasoning is enabled);
`top_p` in Anthropic, written only while thinking is off **and** only when
`temperature` is null (Anthropic wants one of the two, and the temperature
suppression while thinking is documented at the adapter); and `topP` inside
Gemini's `generationConfig`. Each adapter owns its own mapping, so a new field
added to `ChatRequest` is silently absent from any adapter not edited; that is
why the builders are tested individually. There is no `stop` parameter: the APIs
disagree on its shape and the app does not send one.

`userId` **is** set per conversation: DeepSeek uses it for KV-cache isolation and
content-safety scoping, so one conversation's cache is not shared with another
(`ChatTypes.kt:152-159`).

### Cache is a prefix, and the request shape is part of it

DeepSeek's context cache is automatic and prefix-based; `prompt_cache_hit_tokens` (an OpenAI-shaped gateway in front of it reports the same fact as `prompt_tokens_details.cached_tokens`, and the parser falls back to that)
is the part reused, and there is no explicit "write cache" call. A different
prefix — even one that is a subset of an earlier prompt — is a different
request.

The cache is persisted in **prefix units**, at the end of the user input and at
the end of the model output (plus fixed intervals for long inputs). A pure-chat
turn `A+B` therefore leaves a unit at the user-input boundary `A+B`. Regenerating
its assistant answer sends `A+B` again: that exactly matches the user-input
unit, so the reused part is `A+B`; the old output unit `A+B+C` is ignored and the
new output gets a new unit. It is not "cache zero" and not a rewrite of the old
cache.

The tool case used to be different because the retry removed the `tools`
definitions: the same turn measured `prompt=2201 cache=2048` with tools and
`prompt=191 cache=0` without them. The fix is to keep the tool definitions and
append a **transient** system instruction after the cached prefix, telling the
model to answer in prose and not call one. The app refuses any call before
execution. The same turn then measured `prompt=2148 cache=1920` (89%): the old
prefix is reused, and the instruction plus new output are the only uncached
tokens. A Rewind checkpoint point does the same without the instruction, from a
checkpoint; the conversation measured `prompt=2204 cache=93%` there.

Tool calls are ordinary serialized messages once they are on the wire; there is
no separate "tool cache". They can hit the same prefix cache when the whole tool
definition + call/result prefix is byte-for-byte the request prefix — which is
what a checkpoint replay and the instruction-based final retry preserve. A retry
that removes the definitions cannot; a new tool call diverges at its new call id
anyway.

Neither path "rewrites the whole cache"; it either reuses a matching prefix unit
or creates a new one. Zero is shown as `cache 0%` in the usage summary, and the
expanded row spells out `from cache N of M`.

**Workspace instructions are pinned, so an edit does not touch this prefix.**
The root `AGENTS.md` block is rendered into the system message and stored on the
conversation on its first request (`docs/06`). The app sends that stored string,
not the file, so editing `AGENTS.md` does not change an existing conversation's
first message: its cache prefix stays hit. New conversations pin the file as it
is then -- they are cold anyway. The chat menu's **Reload AGENTS.md** is the only
way an edit reaches an existing conversation; it replaces the pinned block,
changes the system message, and costs **one deliberate cold request**. On
DeepSeek that request can report `cache 0`: its cache is unit-based at message
boundaries, and the changed first message invalidates the unit that covered the
old prefix. A token-level prefix cache may still reuse the tokens before the
block, and the app does not claim either as a guarantee. The old units are not
deleted: the requests after the reload rebuild against the new prompt. The turn's
usage line is where the reload's cost becomes visible.

**Workshop context is derived, so it does not move either.** A non-scene
conversation in the built-in workshop gets one host-written `Workshop context:`
paragraph in the system message. It is appended after the assistant prompt (and
any role-play sections the conversation has) and the continuous-session
instruction, and before the compaction summary and the pinned `AGENTS.md`
block. It is **one text for both jobs** the workshop serves: this is the
workshop rather than a scene, a scene proposal creates nothing until the user
taps, a configuration draft only opens an editor prefilled and is not a change,
and those capabilities cannot be changed here. It also covers the saved-prompt
library and its write rule: the workshop may read the user's saved-prompt library
(`app_list_prompts`, `app_read_prompt`) and prepare a new or updated entry with
`app_propose_prompt`, but a saved prompt is written **only** when the user taps
**Save to prompt library** on the proposal card. The text is computed from
`workspaces.kind` alone, so it is identical on every
turn and costs no extra cold request; it exists because a fresh workshop has no
`AGENTS.md`, and the attached helpers by themselves do not say what situation
the conversation is in. It is content, not capability: it cannot add a tool, an
approval or a grant, and `docs/07-gotchas.md` A31 says why. A scene gets none,
and the v29 merge left one block where the two workshops had one each; the wire
inspector still splits it on the same `Workshop context:` marker.

**Time hints are derived, so they do not move between turns.** When the settingis on, `buildWireHistory` prefixes qualifying user messages with the time they
were sent (`docs/06`, "Time hints on the wire"). The prefix comes from
`messages.createdAt`, not from the clock, so the same row renders the same bytes
on every later request and the cache prefix still hits; only the message being
sent now gets a new prefix, and it sits at the end of the prefix where a new
turn is written anyway. Changing the mode or threshold, or the device time zone,
re-renders the marked lines and costs **one cold request**. The hint is never
stored in the message row.

## Provider profiles

`provider_profiles` (Room v12) holds the chat backends. The built-in `deepseek`
row is seeded on create and by `MIGRATION_11_12`; every other row is a named
OpenAI-compatible endpoint. A profile stores the name, kind, base URL, reasoning
field mode, whether to request stream usage, and optional fallback model ids. The
API key is not in Room: it lives in `SecureStore` under a slot derived from the
profile id. The built-in DeepSeek profile reuses `deepseek.api_key`, so an
existing install keeps chatting without re-entering it. **Deleting the key and
deleting the profile are separate actions**: the provider editor's **Delete
saved key** removes only the `SecureStore` value (the built-in profile cannot be
deleted at all, which is why this is the only way to clear its key), and an
OAuth session is a different credential with its own Sign out. The web-tool keys
and the paid media backends follow the same split: clearing a key leaves the
backend selection in place, and a selected backend without a key keeps its tool
unregistered.

`agents.providerId` selects the provider; `conversations.providerId` copies it at
creation, beside the model and effort copy. Changing an assistant therefore does
not rewrite an existing transcript's provider. The model cache in
`AgentRepository` is keyed by provider id, because two services can offer the same
model id with different windows and capabilities.

Profiles are deliberately **OpenAI-compatible**, not a set of native SDKs. The
request shape, SSE decoder, tool calls and usage parsing are shared with the
DeepSeek adapter below; a native Anthropic or Gemini protocol would need its own
decoder and is not part of this version. Base URLs must be HTTPS: HTTP would send
the bearer key in clear text, and the app has no cleartext exception.

`reasoningMode` controls three otherwise incompatible fields:

| Mode | Sends | Use |
| --- | --- | --- |
| `none` | neither `thinking`, `reasoning_effort`, nor `reasoning_content` | safe default for an arbitrary compatible server |
| `effort` | `reasoning_effort` only | OpenAI-style reasoning endpoints |
| `opencode` | `reasoning_effort` and `reasoning_content`, but not `thinking` or `user_id` | OpenCode Zen/Go, whose DeepSeek models name the reasoning field `reasoning_content` without accepting DeepSeek's other fields |
| `deepseek` | all three, exactly as the DeepSeek adapter needs | built-in DeepSeek |

`includeStreamUsage` controls `stream_options`; a compatible server that rejects
the field can turn it off. `/models` is read generically, including OpenRouter's
`architecture.context_length` / `architecture.input_modalities`; a provider with
no usable endpoint can still be used through the profile's fallback model ids,
which have no context-window or vision metadata until the endpoint answers. A
compatible endpoint that reports neither field will look text-only in the app,
because inventing vision support would send images to a model that may reject
them.

Two things about `/models` are easy to get wrong and were:

- **Image input is not always spelled `"image"`.** OpenCode reports MIME types
  (`image/jpeg`, `image/png`, …). The parser collapses `image/*` to `image`
  (and likewise audio/video) and `RemoteModel.supportsVision` accepts either
  spelling. Without that, every OpenCode vision model looked text-only and the
  composer refused an attachment the model accepts.
- **Reasoning levels are not always `effort.supported_levels`.** OpenCode puts
  them under `capabilities.reasoning.effort` (`["low","high","max"]`), with
  `capabilities.reasoning.supported` beside them. The parser reads that shape as
  a fallback, which is what populates the effort chips for models that
  advertise levels.

## The OpenAI-compatible adapter

`core/ai/src/main/kotlin/com/inhuman/core/ai/provider/deepseek/`.

### Endpoints

| Purpose | URL | Auth |
| --- | --- | --- |
| Chat, streaming | `https://api.deepseek.com/chat/completions` (OpenAI-compatible) | `Authorization: Bearer <provider key>` |
| Model list | `https://api.deepseek.com/models` | `Authorization: Bearer <provider key>` |
| Web search, DeepSeek backend | `https://api.deepseek.com/v1/tools/search` (Search API) | `Authorization: Bearer <web DeepSeek key>` |
| Web fetch, DeepSeek backend | `https://api.deepseek.com/v1/tools/fetch` (Fetch API) | `Authorization: Bearer <web DeepSeek key>` |
| Web search, Exa backend | `https://api.exa.ai/search` | `x-api-key: <Exa key>` |
| Web fetch, Exa backend | `https://api.exa.ai/contents` | `x-api-key: <Exa key>` |

`DeepSeekProvider.DEFAULT_BASE_URL` is `https://api.deepseek.com`, and the chat
POST is `"$baseUrl/chat/completions"` with `Authorization: Bearer`. The same class
serves every OpenAI-compatible profile: `id`, base URL and reasoning mode come
from the profile. `DeepSeekSearchApi` and `DeepSeekFetchApi` still default to the
DeepSeek host, but their key is the **web** key, not the chat provider's key.

### One shared OkHttp client, and why

`DeepSeekProvider.shared` is a single lazily-created client
(`DeepSeekProvider.kt:197-211`). This used to be a factory called per
`DeepSeekProvider`, and a provider is constructed **per turn** — so every round
trip of every turn got a new connection pool, a new dispatcher and a new
executor. Nothing was warm: no keep-alive, no TLS session reuse, a fresh
handshake for a conversation that had been talking to the same host seconds
earlier, and abandoned clients' threads alive until finalisation
(`DeepSeekProvider.kt:181-188`).

Settings, all deliberate (`DeepSeekProvider.kt:204-209`):

- `readTimeout(11, MINUTES)`. DeepSeek documents that the server closes the
  connection if inference has not begun within 10 minutes, and reasoning models
  routinely take a long time before the first token. The conventional 30-second
  timeout kills legitimate slow responses while they are still thinking.
- **`HeaderTimeoutInterceptor` (90 seconds).** It bounds only the wait for
  response headers, not the body. The 2026-10-25 log had two chat requests with
  no `HTTP 200` line at all and a spinner until the app was restarted; headers
  normally arrive in hundreds of milliseconds, so this ends a dead connection
  long before the eleven-minute read timeout. It throws
  `HeaderTimeoutException`, pinned by `HeaderTimeoutInterceptorTest`; the
  message contains "no response", so the error banner offers **Retry** without
  resending the user's message.
- `connectTimeout(30, SECONDS)`.
- **`retryOnConnectionFailure(false)`.** A retried POST that already produced
  tokens duplicates the answer; OkHttp cannot know whether this attempt already
  showed text or ran a tool. The engine retries deliberately instead, per round
  and only for transient failures (see "Retrying a failed round").

### Cancellation actually closes the socket

`stream` is a `callbackFlow` whose `awaitClose { call.cancel() }` is the
important line (`DeepSeekProvider.kt:158-162`): cancelling the collector must
close the socket, not merely stop reading from it. Without it a cancelled
generation holds the connection until the read timeout while the server keeps
generating tokens nobody will read. A cancel also arrives in `onFailure` as an
`IOException` on a closed socket, and is reported as a clean close rather than a
failure so every user-initiated stop does not look like an error in the
transcript (`DeepSeekProvider.kt:79-86`).

### `okhttp-sse` is deliberately not used

Its automatic reconnection is actively harmful for LLM streaming: a silent
reconnect re-runs the completion and duplicates the answer, because these APIs
offer no `Last-Event-ID` resume. Reading the raw body line by line keeps the
socket lifecycle explicit, which is what makes cancellation immediate
(`DeepSeekProvider.kt:30-42`). `Retrofit` would be worse still — its converter
model fights incremental bodies.

### Failure delivery order — the bug that looked like a silent model

In `onFailure`, `trySend(Failure)` **must** come before `close()`:

```kotlin
trySend(StreamChunk.Failure(e.message ?: "network error", e))
close()
```

It previously read `close()` then `trySend(...)`, and **a chunk sent after the
channel is closed is dropped**. The collector then saw the flow end normally and
could not tell "the network died" from "the model finished without saying
anything". Every DNS failure, refused connection and TLS error arrived at the
view model as an empty successful stream: no error, no transcript entry, and a
reply bubble deleted for being empty. It looked like the model had nothing to
say (`DeepSeekProvider.kt:87-102`). Pinned by
`CallbackFlowFailureDeliveryTest`, because the behaviour is a fact about the
coroutines library rather than about that file. The same rule applies to any new
`callbackFlow` in this tree.

### The stream buffer is unlimited, because `trySend` cannot wait

Inside those callbacks there is no `send`: they run on OkHttp's dispatcher
thread, not in a coroutine, so nothing can suspend and there is no backpressure.
A `callbackFlow` channel is finite (64 slots by default), and a `trySend` that
finds it full **fails without a trace** — the token is gone, the reply has a hole
in it, and nothing in the diagnostics says a chunk was lost.

All three providers therefore fuse an unlimited buffer onto the flow
(`DeepSeekProvider.kt:248-262`, and the same tail in `AnthropicProvider` and
`GeminiProvider`). The memory ceiling is one reply's worth of text, which is
small next to the request that produced it. The two facts this rests on — the
default buffer drops, and `Channel.UNLIMITED` does not — are pinned by
`the default buffer drops what does not fit, and unlimited does not` in
`CallbackFlowFailureDeliveryTest`.

### SSE parsing

`core/ai/src/main/kotlin/com/inhuman/core/ai/stream/SseParser.kt` is
spec-compliant and fed one line at a time. `SseFrame` is **transport**;
`StreamChunk` is **provider semantics** — that split is the point, because SSE
has a spec and what goes inside `data` is where providers differ.

Four things it handles that a naive parser does not (`SseParser.kt:32-58`):

- **Comments.** Any line beginning with `:` is ignored. DeepSeek documents that
  a streaming request receives `: keep-alive` comments while inference has not
  begun, and warns that a client parsing the response itself must handle them. A
  parser that assumes every chunk is JSON dies on the first one.
- **Multi-line `data:`** lines must be joined with `\n`; taking only the last
  truncates the payload.
- **Named events** (`event:`) are preserved — Anthropic and the OpenAI Responses
  API put meaning there, and a parser that discards it cannot tell a
  `content_block_delta` from a `message_stop`.
- **A missing trailing blank line.** `endOfStream()` must flush, or the final
  frame — often the one carrying `finish_reason` — is lost.

`lastId` intentionally survives across frames, per the spec, because that is
what makes a reconnection resumable (`SseParser.kt:141-143`).

### The decoder

`DeepSeekStreamDecoder` is **stateful and single-use: one per response stream**
(`DeepSeekStreamDecoder.kt:41-43`). It remembers which regions are open so it can
emit matching `End` chunks, and flushes them at end of body — otherwise the UI
shows a streaming cursor forever (`DeepSeekStreamDecoder.kt:185-187`).

Three wire-format traps the file names explicitly:

1. **Reasoning and text are separate fields on the same delta.** Either, both,
   or neither may be present in one frame. Reading only `content` silently drops
   reasoning; assuming they arrive in separate frames mis-orders them. Reasoning
   is emitted first when a frame carries both, because emitting text first would
   render the answer above the thinking that produced it
   (`DeepSeekStreamDecoder.kt:94-103`).
2. **Tool-call arguments are indexed string fragments.** Parsing per fragment is
   the single most common way tool calling breaks. The **first** frame for a call
   carries the id, the name **and** the opening argument fragment together —
   emitting only the `Start` chunk there drops that fragment and the assembled
   JSON then fails with a missing opening brace, a failure that only appears once
   a tool is actually called with arguments (`DeepSeekStreamDecoder.kt:130-138`).
3. **`[DONE]` is a sentinel, not JSON.** It must be tested for before any
   parsing (`DeepSeekStreamDecoder.kt:55-62`).

A non-JSON frame becomes a `Failure` chunk carrying the head of the payload,
rather than being dropped — without it the message says only that something was
wrong with something (`DeepSeekStreamDecoder.kt:66-80`).

Two more decoder details that are easy to lose in a refactor:

- **`usage` is read before the choice**, so a usage-only frame with
  `"choices": []` is not dropped (`DeepSeekStreamDecoder.kt:85-89`).
- **A `[DONE]` that arrives *before* the `finish_reason` frame yields two
  `Finish` chunks** — `Finish(Unknown)` from the sentinel and then the real one.
  `sawFinish` guards only the sentinel path, there is no coalescing, and
  `DeepSeekStreamDecoderTest` pins the ordered case only. It has not been seen in
  practice, but a consumer that assumes exactly one `Finish` is assuming
  something the decoder does not guarantee (`DeepSeekStreamDecoder.kt:57-62`,
  `164-172`).

## Native Anthropic, Gemini and Responses adapters

`ProviderFactory` (`ProviderFactory.kt`) maps the stored profile kind to one of
four wire implementations:

| `provider_profiles.kind` | Adapter | Wire |
| --- | --- | --- |
| `deepseek`, `openai-compatible` | `DeepSeekProvider` | OpenAI Chat Completions |
| `anthropic-messages` | `AnthropicProvider` | Anthropic Messages |
| `google-generative-ai` | `GeminiProvider` | Gemini `generateContent` |
| `openai-responses` | `OpenAiResponsesProvider` | OpenAI Responses |

The database column stays a string so old profiles remain readable; no schema
migration was needed for the new kinds. The provider editor exposes the choices
as chips and sets the default base URL for each.

**Known providers** (`provider/ProviderCatalog.kt`) are the Pi-style shortcut:
Anthropic, Google Gemini, OpenAI (Chat Completions), OpenAI (Responses API),
OpenCode Zen (pay-as-you-go) and OpenCode Go (subscription), Z.AI Coding
(global/China), Qwen Token Plan
(global/China), Xiaomi MiMo and Token Plan, Kimi For Coding, MiniMax
(global/China), OpenRouter, Groq, Mistral, Cerebras and xAI. Picking one fills
the kind and base URL and asks only for the API key. "Customize endpoint" reveals
the base URL and manual-model fields for a proxy or an unlisted service. Account
/ web login is deliberately absent; every catalog entry is API-key
authenticated. Most entries fetch `/models`; if a plan endpoint does not expose
it, Customize accepts manual model IDs.

OpenCode Zen is `https://opencode.ai/zen/v1` and OpenCode Go is
`https://opencode.ai/zen/go/v1`; both use the OpenAI Chat Completions adapter and
both expose `/models`. Their `/models` shape describes context and output under
`limit`, input MIME types under `modalities.input`, and reasoning under
`capabilities.reasoning` (`supported` and `effort`). `DeepSeekModels` reads all
three, normalises `image/*` to `image`, and the catalogue gives both presets
`reasoningMode = "opencode"`; the migration to v20 moves existing OpenCode
profiles from `none` to that mode, because the old default silently dropped
`reasoning_effort`. Go requires a per-conversation `x-opencode-session`; the app
sends the existing `ChatRequest.userId` (the conversation id, also used by
DeepSeek for cache isolation), and a product `User-Agent` of `inhuman`.

**Anthropic** (`provider/anthropic/`): `POST /v1/messages`, `x-api-key`,
`anthropic-version: 2023-06-01`, system as a separate field, `tool_use` /
`tool_result` content blocks, images as base64 source blocks, and named SSE
events (`content_block_start`, `content_block_delta`, `message_delta`, …).
When the assistant's thinking toggle is on it requests `thinking` with a
`budget_tokens` that is always smaller than `max_tokens`; the decoder keeps the
`signature_delta` that follows a thinking block, the engine attaches it to the
assistant message, and the adapter re-emits `{"type":"thinking","thinking":…,
"signature":…}` before that message's text/tool blocks. Thinking is enabled only
when **every** assistant turn carrying reasoning or tool calls has both its
reasoning and its signature; a transcript written before this existed, or one
whose thinking was off, falls back to a thinking-off request instead of a 400.
Anthropic also rejects a non-default `temperature` while thinking is enabled, so
the adapter omits it in that case. Redacted thinking blocks are not replayed. Not
verified against a real Anthropic account, which needs a key.

**Gemini** (`provider/gemini/`): `POST /v1beta/models/{model}:streamGenerateContent?alt=sse`,
`x-goog-api-key`, `contents[].parts[]`, `functionCall` / `functionResponse`,
`inlineData` images, and `usageMetadata`. Tool calls arrive whole rather than as
argument fragments; the decoder still emits start/delta/end so the engine has
one path. A `thoughtSignature` on a `functionCall` part is captured per call,
stored in the call record and echoed on the same part when the call is replayed;
that is the signature Gemini requires to continue a tool turn. A signature on a
thought text part is stored on the message but not replayed. A conversation
recorded before this field existed has no signature to echo; continuing such a
Gemini tool turn may be rejected by the API, and the remedy is a new
conversation. Not verified against a real Gemini account, which needs a key.

**OpenAI Responses** (`provider/openai/`): `POST /v1/responses` with Bearer
authentication. `instructions` carries the system prompt; `input` is a list of
typed items (`message` with `input_text` / `input_image`, assistant `output_text`,
`function_call` with `call_id`, `function_call_output`). The adapter sends
`store = false` and never depends on `previous_response_id`: the app keeps the
transcript, as it does for every other provider. The stream is decoded from
`response.output_text.delta`, `response.function_call_arguments.delta` /
`response.output_item.*` and `response.completed`, with the same start/delta/end
neutral chunks. Function calls are mapped through their opaque `item_id` to a
stable call index. Reasoning is requested when the assistant's thinking toggle or
an effort level asks for it, with `include: ["reasoning.encrypted_content"]`;
completed reasoning items are persisted as opaque `providerState` and replayed
before the earlier call when reasoning is enabled, because `store = false`
otherwise leaves a tool turn with nothing to continue from. Reasoning text is
displayed as the summary; the encrypted content is never parsed or logged.
`temperature` is omitted while reasoning is enabled. Old rows have no state to
replay. Not verified against a real OpenAI account, which needs a key.

**Qwen Token Plan** is the first capability bundle rather than one chat
adapter. One `sk-sp-…` key serves several API families under
`https://token-plan.cn-beijing.maas.aliyuncs.com`:

| Capability | Endpoint |
| --- | --- |
| Chat | `/compatible-mode/v1/chat/completions` |
| Decision (Jev/System One) | `/compatible-mode/v1/systemone` |
| Image | `/api/v1/services/aigc/multimodal-generation/generation` |
| Video | `/api/v1/services/aigc/video-generation/video-synthesis` + `/api/v1/tasks/{id}` |
| TTS | `/api/v1/services/audio/tts/SpeechSynthesizer` |

`QwenTokenPlanClient` downloads the image/audio URL immediately because those
URLs expire; video is submitted as an async task. The live probe is
`QwenTokenPlanLiveTest` (skipped without `QWEN_TOKEN_PLAN_CN_API_KEY`), and the
verified models are `wan2.7-image`, `wan3.0-video`, `qwen-audio-3.0-tts-plus`
and `decision-model-preview`.

### Media backends: one choice per tool

The five media capabilities (`Image`, `Video`, `Speech`, `Transcription`,
`Decision`) no longer have to use the assistant's chat provider. Each is
configured independently under **Settings → 02 / Web & media**:

- **Assistant** (default): the conversation's provider, if its kind advertises
  the capability. This preserves the pre-setting behaviour.
- **Configured provider**: any profile under 01 / Models whose kind supports the
  capability (the two Qwen Token Plan kinds, and DeepSeek for speech and
  transcription), plus a model chosen from that profile's `/models`; the
  profile's own key and base URL are used.
- **Separate API**: a key, an HTTPS base URL and a model entered in the media
  section itself. The value is one `SecureStore` entry per capability, so the
  key is Keystore-wrapped and never enters the transcript. This mode is
  Qwen Token Plan-compatible; DeepSeek is selected through its profile kind, not
  through a URL.

**A server on the user's own network is a local endpoint: plain http, no key.**
The third mode accepts `http://` when the host is this device or its own network
-- loopback, a private or link-local address, Tailscale's `100.64.0.0/10`, or
`localhost` by name -- and such an endpoint needs no credential, because there is
no third-party account to authenticate to. `MediaEndpointScope` (`MediaTools.kt`)
is the one classification: `https` on any host is `Public` and needs a key,
`http` on a local host is `Local`, and everything else is `Invalid` -- so
`http` to a public host is refused even with a key, and adding a key is never a
way to make cleartext to somebody else's server acceptable. The settings save,
the availability predicate and the two resolvers (`mediaBackend`,
`speechBackend`) all call it, because a URL the dialog accepts and the resolver
refuses is a tool that is offered and then fails, and the reverse hides a working
one. The host is never resolved: a public name that resolves to `192.168.1.10`
is the shape `GuardedHttp` exists to refuse, and a settings dialog must not do
DNS to decide what is local. `localhost` is the only name that is local by
definition.

That is the path for a model the user runs themselves: a ComfyUI instance on the
same machine or the same LAN, addressed through a small adapter that speaks this
mode's Qwen shape (one POST carrying the prompt and a size, answered with an
image URL that the client downloads at once). The `PAID` badge is static and
still shows on a local backend; the media dialog swaps the per-call billing note
for a local one at the point of choice, and the badge is a known wart -- making
it follow the backend means threading the media config into every picker
(`docs/08-port-philosophy.md` §1.4).

**An unresolvable capability takes its tool off every list.** The question
`mediaBackend`/`speechBackend` answer is asked once more, without building a
client, by `MediaToolConfig.isConfigured` (`app/.../ui/chat/MediaTools.kt`): a
mode with a key but no endpoint, a provider kind that cannot serve the
capability, a missing key, and a workspace-unavailable file tool all count as
"not configured". `mediaConfiguredToolNames` turns that answer into the
catalogue names a picker may offer (`decide`, `transcribe`, `generate_image`,
`generate_video`, `video_status`, `speak`), and
`ToolCatalog.visible(mediaConfigured = ...)` drops the rest -- absent, not
greyed, which is what `docs/13-product.md` promises. The set is resolved per
context: the conversation sheet uses the conversation's provider, model and
workspace; the assistant editor uses the assistant being edited; the global
approval table asks "could any assistant run this?". A **null** set keeps every
media row, and that is what `unavailable_tools` passes: a tool whose selection
includes it is reported as "needs configuration", because that is the one actor
the user can act on. `ToolCatalogMediaConfigTest` and `MediaAvailabilityTest`
pin both halves -- the mismatch hides a working tool or offers an inert one, and
neither shows up as a failure anywhere else.

**The local audio tools are deliberately not media tools.** `audio_info`,
`audio_silences` and `edit_audio` are ordinary workspace-bound tools: no key, no
endpoint, no network, no bill, so they carry neither `gatedByMediaConfig` nor the
`PAID` badge and they are registered whenever the workspace exists (a failed
fence check removes them with every other workspace tool). `audio_info` copies
its metadata out of `MediaExtractor` (or `Wav.facts` for PCM), `audio_silences`
decodes once and reduces it to one RMS value per 20 ms -- the levels, not the
samples, are what it keeps, so a one-hour file does not become 300 MB of PCM --
and `edit_audio` copies coded packets: PCM WAV is spliced sample-exactly, while
MP4/M4A and OGG/Opus cut on coded-frame boundaries and report the applied spans
plus the largest error. MP3 input is readable but not writable: `MediaMuxer` has
no MP3 output, so the tool refuses rather than silently re-encoding it.
`docs/proposals/audio-editing.md` is the design record, including the measured
costs and the parts that are still proposed (transcript-guided and off-device
transcription).

**A third way to transcribe is local.** `transcribe_segments` is not a media tool either: it
runs the optional downloaded pack on the phone, so it is free and offline and returns numbered
lines with times (which is what a cut needs). It is gated by `gatedByOfflineAsr`: absent from
every picker until the build carries the runtime and the user has imported a verified pack,
with `visible(includeOfflineAsr = ...)` as the one switch, and the gap report keeps naming it
as "needs configuration" because the user can fix it in Settings. The engine's own endpoint
detection supplies the segment times; `tokens` from this byte-level BPE model is vocabulary
syntax rather than text, which is why the adapter uses `result.text` and a proportional slicer
instead of per-token times (`docs/07-gotchas.md` A34).

**Speech and transcription have two service families.** The DeepSeek profile
kind advertises `Speech` as well as `Chat`, so `Assistant` mode on a DeepSeek
profile and `Provider` mode on a DeepSeek profile resolve those two tools to
DeepSeek's standalone endpoints (`POST /v1/tools/asr`, `POST /v1/tools/tts`).
`ChatViewModel.speechBackend` is that resolver; `mediaBackend` remains for image,
video and decision, which are Qwen-only. DeepSeek's endpoints take no model id:
the dialog hides the model fields for that branch and the stored model is unused.

DeepSeek ASR accepts only 16-bit PCM WAV or Ogg Opus, at most 8 MiB and 120
seconds per file. TTS returns WAV — **there is no MP3** — caps one request at
10,000 billed characters (a Chinese character counts as 2) and offers two voices
(`stella`, `tide`). The client refuses a wrong format, an over-size or over-length
file, and an over-limit text **locally, before the paid call**; a workspace MP3
under a DeepSeek transcription backend is a readable refusal, not a silent
fallback to Qwen. It uses its own OkHttp client: the chat client's 90-second
`HeaderTimeoutInterceptor` measures time-to-headers and would cancel a long
upload (see `DeepSeekSpeechApi`). The output extension follows the backend
(`mp3` for Qwen, `wav` for DeepSeek), so a generated file is named for what it is.

The tools and disclosure do not change: `speak` and `transcribe` are still
`paid`, `speak` still `mutates`, and the PAID badge, the billing notice and the
result-row badge all stay. The notice names the selected service rather than a
price. For an assistant whose provider is DeepSeek this is the first backend
these two tools have had, and an assistant that selected "everything" gets them
once the DeepSeek key exists — the same rule the Qwen backend already follows,
with the PAID badge as the disclosure; it is not a second, weaker rule.

The transcript reuses this backend for the per-reply **Speak** action. The
first tap per install shows the paid notice and the voice picker; afterwards a
tap starts playback with no dialog. Audio is written through the same workspace
and quota path as the `speak` tool and cached at
`generated/speech/<message-id>-<voice>.<ext>`: replaying the same reply in the
same voice returns that file without a request, and changing the voice writes a
second file and re-reads the reply. `SpeechText` projects the Markdown reply to
speech text first (syntax removed, code blocks and tables announced once), so
billed characters are words rather than markup.

Synthesis is started by the view model, not by the composition. A tap calls
`ChatViewModel.prepareSpeech`, which runs in `viewModelScope` and outlives the
screen; switching conversations therefore no longer cancels a request the user
has already paid for. Completion is a `SharedFlow` event with no replay: a
screen that is still watching starts playback, and a screen that left misses
the event, so audio never starts in a conversation the user has moved away
from. The file is saved either way, and the reply is marked ready when the
conversation is reopened.

The marker is a filled speaker on a reply whose audio for the current voice
exists, and a small speaker beside a conversation on the home list when its
workspace holds any speech file. Both come from `SpeechCache` reading the
`generated/speech` names, not from a database flag: deleting the file stops the
marker, where a stored flag would keep claiming the audio is free.

Playback is in-process through a `WorkspaceAudioPlayer` over the
DocumentsProvider descriptor. Before a player sees a file, the player reads its
WAV header and compares it with the real file: a streamed response writes
`0xFFFFFFFF`, or a zero, into `RIFF` and `data`, and those sizes are recomputed
in `Wav` (`core/ai/…/speech/Wav.kt`) -- a zeroed `data` size with a payload
behind it means "read to the end", not "empty". When the header disagrees with
the payload, the audio is copied behind a canonical header into the app cache
and that copy is what plays; the workspace file is left byte-for-byte as it was
saved, because it is the cache of a paid request and re-tapping it must not bill
again. The same rewrite runs at synthesis time, so a new file is canonical
before it is written. A header whose format fields were never filled in is not
guessed at: it is reported as unplayable rather than repaired into a fabrication.
If playback still fails, `AudioDiagnostics` runs one probe and records what the
retriever, the extractor, the decoder list and a muted `AudioTrack` each saw
(`10-diagnostics.md`); the opaque `what=-38` from `MediaPlayer` alone does not
say which layer refused.

The chat screen owns one player and one
`MediaSession`, plus a `MediaStyle` notification, so Pause/Resume/Stop work from
the app's mini bar, the notification and the lock screen; both are released when
the screen leaves. The one-row mini bar above the composer shows the transport
controls as icons, the caption currently being read, and a seekable progress
row with `current / total`. One ticker publishes the position to the row, the
session and the notification:the metadata carries the duration, the playback state carries the position, and
the notification's second line is the **caption currently being read**. The
caption timeline is `SpeechCaptions`, which splits the projected reply into
sentence-sized pieces and gives each a share of the known duration proportional
to visible characters; the TTS endpoints provide no word timestamps, so this is
an estimate for reading along, not forced alignment. `GeneratedAudio.speechText`
carries the projection back to the UI for that purpose (empty for the manual
dialog). DeepSeek's TTS documents `stella` (female, default) and `tide` (male);
Qwen's backend exposes its previous default voice only, so it has no picker to
show. The chosen id is passed through `SpeechBackend.synthesize`; omitting it
keeps the backend default. The voice and the auto-read switch live in Settings
-> Network & media -> Reply read-aloud (`SecureStore.KEY_SPEECH_VOICE` and
`KEY_SPEECH_AUTO_READ`); auto-read fires after a turn finishes and skips failed or
stopped turns. The chat-menu "text to speech" dialog remains for arbitrary text
and uses the same stored voice.

`MediaToolConfig` (`app/…/ui/chat/MediaTools.kt`) is the stored shape; a blank
model means the capability's built-in default. `ChatViewModel.mediaBackend`
resolves the choice per turn and passes the model into the tool, so changing the
backend affects the next call rather than requiring a restart. A provider or key
that is missing leaves the tool absent; it is not registered and then failed.

### ComfyUI: the user's own workflow server

`comfy_image` and `comfy_recipe` (2026-12-07) talk to a **ComfyUI** server the
user names in Settings — the same machine or another on their network. This is
not a third media backend: `generate_image` keeps its vendor and its `paid`
badge, and this pair is free, so the badge keeps telling the truth
(`docs/proposals/comfyui-backend.md` §0.2). The distinction that matters is
**fixed-schema vendor API vs workflow runner**, which is why the tool is named
after the engine and its address may be local or hosted.

**The protocol** (`core/ai/.../provider/comfy/ComfyUiClient.kt`) is ComfyUI's own:
`POST /prompt` with a workflow graph, `GET /history/{id}` for completion,
`GET /view` for the bytes, `GET /object_info/{class}` for one node's schema,
`GET /queue` for depth, `POST /interrupt` to stop the running prompt. It has its
own OkHttp client: the chat client's 90-second `HeaderTimeoutInterceptor` would
cancel a job that is merely waiting in someone else's queue, so the timeouts here
are the job's (5 minutes read, 300 s tool budget).

**A recipe is a workflow plus bindings** (`ComfyRecipe.kt`): the API-format JSON
ComfyUI exports ("Save (API Format)"), with `bindings` naming the node and input
for `prompt`, `negative`, `width`, `height`, `seed` and `image`. When a recipe has
no bindings they are inferred from the conventional graph (a `KSampler` fed by
two `CLIPTextEncode` nodes, an `EmptyLatentImage`, a `SaveImage`); a graph that
does not match leaves a slot empty rather than guessing, because a wrong guess
writes the prompt into an unrelated input and the user gets a strange image
instead of an error. `ComfyWorkflowBuilder` applies the slots to a copy and
forces `filename_prefix`, so a recipe cannot collide with another's output.

**Two entrances, one execution path.** The user pastes a recipe into Settings (any
node class — that file is their own trust decision), or the model saves one with
`comfy_recipe` (only [ComfyNodeWhitelist] classes: model loaders, text encoders,
samplers, scalers, `LoraLoader`, `LoadImage`, `VAEDecode`/`VAEEncode`,
`SaveImage`). A graph runs on the user's machine with that machine's privileges,
so an unrestricted model-written graph would be remote code execution; the
whitelist is what makes "the agent may write recipes" safe enough to ship
(`docs/07-gotchas.md` A55, `docs/08-port-philosophy.md` §1.8). Structural
validation runs before anything is submitted: node count (40), exactly one
`SaveImage`, every binding pointing at a node and input that exists, default size
within 256..2048. Then `validate` asks the server per class whether the node
exists and whether a bound input is one of its inputs — the cheap half of
`/object_info`, since the whole document is megabytes on a machine with custom
nodes.

**Queueing is the server's.** ComfyUI runs one prompt at a time per machine:
three simultaneous 832×1216 submits finished at 20.7 / 28.2 / 35.6 s, strictly
serial, one queue. The app never queues anything itself; the tool waits on its
own `prompt_id`, reports how many jobs it was behind, and does not use
`/prompt`'s `front`/`number` priority, which would push the user's own ComfyUI
work to the back. Cancelling a turn calls `/interrupt` **only** when this job is
the only one in the queue: the endpoint is global.

**Configuration** is the address (`comfy.base_url` in `SecureStore`) plus the
recipes (`filesDir/comfy/recipes/*.json`, one document each). The address is
classified by `MediaEndpointScope`, the same rule the paid backends use: https
anywhere, http on the user's own network. `AppCapabilities.comfyConfigured`
carries the answer to the pickers, so while no address resolves both rows are
**absent** — the configuration gate `gatedByComfy` — and the gap report names
them as something the user can fix. Settings' dialog also has a **test** (asks
for the checkpoints) and a per-recipe **试渲染** that runs the real path once:
validate, submit, wait, fetch, report size and seconds, saving nothing.

**A reply can show an image it made.** The transcript renders ordinary Markdown
image syntax, and the app resolves it against the conversation's workspace: a
reply that writes `![](generated/comfy/1720000000000.png)` shows the picture
inline. Only a **workspace-relative image path** is drawn -- no scheme, no `..`,
a known suffix -- so `![](https://…)` stays a link and the transcript never
becomes a network client (`ReplyImages`, `docs/07-gotchas.md` A57). At most four
images per reply, decoded through the same `DocumentsProvider` URI as Files and
downsampled to 1200 px. A tool result row that names such a path shows the image
too, because that row is where someone checks what a call produced. `comfy_image`
ends its result with the syntax to use, which is how the model learns it without
a static prompt block. Tapping an inline image opens `ImageViewerDialog`: full
screen, the reply's images in reading order, pinch or double-tap to zoom, and
while a page is zoomed the pager stops taking the horizontal drag. A message's **attachment thumbnails** open the same viewer, paging over that message's images: a thumbnail is a picture, and a picture on a phone wants to be tappable. The Files screen's image preview is that viewer too, paging over the folder's images in list order -- the dialog it replaced showed a static picture with no zoom and no next, which is not what opening a picture means.
**The agent names the output, and may ask for a batch.** `comfy_image` takes
`path` (workspace-relative; the image suffix follows the file, a typed suffix is
renamed rather than doubled, and an existing file is refused -- a render is the
user's only copy) and `count` (1..4, same prompt, consecutive seeds, one server
job each, so a batch takes that many times as long and queues). The result lists
every saved path with its seed and the `![](...)` line to show it. Defaults
unchanged: `generated/comfy/image-<stamp>-<n>.<ext>`. `ComfyOutput` owns the
naming and `ComfyOutputTest` pins it. The paid `generate_image` still takes only
prompt and size: its vendor call returns one image, and a batch there is a
separate decision, not a missing parameter.
**An input image, which is how a character stays the same character.** A recipe
whose graph has a `LoadImage` node advertises an `image` slot
(`bindings.image`, inferred at import), and `comfy_image` takes `image=<workspace
path>`: the file is read through `SessionWorkspace` (24 MB cap), uploaded once
per call through `POST /upload/image`, and the **name the server returns** is
bound into the slot -- ComfyUI renames a collision, so binding a name the app
guessed would point at a different file. The tool refuses the two mismatches
instead of guessing: an image given to a recipe with no slot, and a slot with no
image. That is img2img (`LoadImage` -> `VAEEncode`, `denoise` under 1 baked into
the recipe), and it is the same lever for reference-based consistency (an
adapter node in the chain) and for **upscaling** a finished image
(`LoadImage` -> `UpscaleModelLoader` + `ImageUpscaleWithModel` -> `SaveImage`).
`comfy_recipe inspect` now lists the server's upscale models beside its
checkpoints and LoRAs, because a hi-res recipe cannot be written without knowing
which one exists. Strength (`denoise`), adapter weights and the upscale factor
are the recipe's decisions, not per-call parameters: they are part of the look,
and the editor is where the look is changed.
**The agent can look at a picture it made.** `view_image` takes a workspace image
path; the tool result says only that the file was attached, because a tool result
is text and the picture cannot travel in it. The host reads the file after a
successful call and stages a wire-only user message carrying the bytes
(`ChatMessage` with `images`), which `EngineBeforeRound` adds to the **next**
round's request -- one round of latency, and nothing persisted, so a conversation
that looked at twenty images does not carry them forever. Gated four ways: the
tool is absent while the Settings switch is off (`KEY_VISION_TOOL_ENABLED`), it is
`optIn` so a null "all tools" never grants it, the model must accept images, and
the workspace fence must be up. The first three are the honest ones: looking
sends the bytes to the provider, so it is the user's switch and not a default;
the copy in Settings says exactly that. `ViewImageToolTest` pins the refusals
(non-image, missing, outside the fence) and `VisionToolGateTest` the visibility.
**Built-in templates, because a recipe needs a name only the server knows.** Two
shapes ship in `ComfyTemplates`: an img2img pass (`LoadImage` -> `VAEEncode` at
denoise 0.55, the "same person, new scene" end of the range) and a pure upscale
pass (`LoadImage` -> `UpscaleModelLoader` + `ImageUpscaleWithModel`, no sampler,
so nothing is re-drawn). Neither can be a finished recipe: it needs the user's
checkpoint or upscale model name. So choosing one asks the server for that list,
the user picks an entry, and the result is written as an **ordinary recipe** --
editable in the JSON editor, deletable, visible to `comfy_image`. There is no
special template kind at run time; `ComfyTemplatesTest` parses both through the
real codec so a typo fails a test rather than a user's render.

**Live progress, and the queue.** The manual dialog shows what ComfyUI reports:
a percentage and step counter from `/ws` (the server only publishes progress on
the websocket, so `ComfyUiClient` opens one, tagged with a per-client id that is
also sent as `client_id` on `/prompt` -- a fixed id would make two phones watch
each other's images), and "N images ahead" from `/queue` at submit time. Progress
is **decoration**: it is collected in a child coroutine whose failure is
swallowed, because the job's result is read over HTTP and a dead socket must not
fail a render that is going to finish. `parseComfyProgress` is pure and tested;
frames for another client's prompt are dropped. The **agent's** `comfy_image`
call has no live progress: a tool call is one atomic result, and the turn cannot
paint a progress bar -- its result line reports the wait it saw instead.

**The manual dialog takes an input image.** `loadImages` gives it the workspace's
images (newest first, 60 at most) and the chosen path goes through the same
`image=` rule as the tool: uploaded once, bound into the recipe's `image` slot,
and the two mismatches (an image with no slot, a slot with no image) are refused
with a sentence rather than guessed. A prompt is required only where the graph
has a prompt slot, so an upscale recipe needs no words typed into it.
**The user can use it without the agent, and edit what the agent made.** Three
surfaces share one store and one pipeline:

- **The chat menu's "ComfyUI 出图"** (`ComfyRenderDialog`) picks a recipe, takes a
  prompt, an optional size and an optional seed, and writes the image into the
  open conversation's workspace under `generated/comfy/` -- the same place the
  tool writes, so the file is in Files, attachable, and inside the ordinary
  quota. The row appears only while an address resolves. It calls
  `ComfyRender.run`, the *same* function `comfy_image` calls: one pipeline, so
  "works from the agent but not by hand" cannot happen.
- **The settings dialog's per-recipe test** runs that pipeline once with a fixed
  prompt and saves nothing: the cheap check that the graph and the server agree.
- **The recipe editor** (`ComfyRecipeEditorDialog`) opens on a recipe's name and
  shows the whole JSON. It offers no per-field form on purpose -- a recipe is a
  ComfyUI graph plus bindings, and inventing inputs for it would stop the graph
  matching what ComfyUI exports, which is what makes "export on the PC, edit on
  the phone" work. Saving validates with the **import's** rules
  (`ComfyRecipeSource.User`, so any node class the server has is allowed), keeps
  the text when it is refused, and treats a changed `name` as a rename: the old
  file is deleted by name, not by path, because a rename changes the file name.
  The agent may write a recipe; the user may edit or delete any recipe,
  including the agent's.


The version notes below describe the original capability gate (the assistant's
provider chose the backend); the per-tool backend above is the current rule.

0.3.0 exposes the first user-facing slice: **Chat menu → Generate image**.
`ChatViewModel.generateImage` checks the profile's capability, downloads the
bytes, writes them through `SessionWorkspace.resolve`, applies
`quotaRefusal`, and stages the result as a pending attachment when the active
model can see images.

0.3.1 adds the decision slice: **Chat menu → Decision** runs the fixed
department/urgent/severity questions, and the agent gets a `decide` tool only
when the active provider advertises `Decision` and has a key. The tool returns
the typed JSON unchanged.

0.3.2 adds the `generate_image` tool (capability-gated, returns a workspace
path) and **Chat menu → Text to speech**, which saves an MP3 under
`generated/audio-*.mp3`.

0.3.3 adds **Chat menu → Generate video**: `wan3.0-video` is submitted as an
async task, the view model polls once every 15 seconds, progress survives
closing the dialog, and a completed MP4 is saved under `generated/video-*.mp4`.
The task id is not yet in Room, so a process kill loses the poll loop; speech-
to-text and a `generate_video` tool are later slices.

0.3.4 adds `generate_video` and `video_status` tools. `generate_video` submits
the task and returns its id; `video_status` polls it and downloads the MP4 into
the workspace on success. This keeps a two-minute render out of one blocking
tool call.

0.3.5 adds the `speak` tool, which saves TTS output as
`generated/audio-*.mp3`.

0.3.6 adds `transcribe`: Qwen ASR is **not** an OpenAI-style
`/audio/transcriptions` endpoint (that returned 404). It accepts a base64 data
URI in the same `input.messages` shape as image generation at
`/api/v1/services/aigc/multimodal-generation/generation`, model
`qwen-audio-3.0-asr-flash`, and returns the transcript at the top level. The tool
reads workspace audio, limits formats to mp3/wav/opus, and returns text.

0.3.7 adds media opening: the image, audio and video dialogs expose an
**Open/Play** action that builds the DocumentsProvider URI for the generated
file and launches the system viewer. The files were already ordinary workspace
files; this makes the result reachable without navigating to Files first.

0.3.8 persists an in-flight video task as `conversationId|taskId` in
`SecureStore` before polling. On process restart, `ChatViewModel.init` resumes
that task only for the same conversation, updates `videoStatus`, and clears the
checkpoint when the file is saved or the task fails. This is a checkpoint, not a
Room job table; a future migration can move it.

0.3.9 adds a **Transcribe** button to the TTS result. It reads the generated MP3
back through the workspace and calls the same ASR endpoint, so ASR now has a
direct path (for generated audio) as well as the `transcribe` tool.

0.4.0 adds custom decision questions: the Decision panel can switch from the
preset department/urgent/severity set to a JSON `questions` object, parsed and
validated locally before the same `systemone` call.

0.4.1 adds **Transcribe audio file** to the chat menu. It imports the chosen
mp3/wav/opus through `WorkspaceTransfer`, then runs the same ASR call and shows
the transcript; the file is left in `attachments/` and can be deleted normally.

0.13.0 adds the DeepSeek speech backend: `DeepSeekSpeechApi` and the
`SpeechBackend` interface in `:core:ai`, with `QwenSpeechBackend` and
`DeepSeekSpeechBackend` behind the existing `speak`/`transcribe` tools and the
composer's transcription backend. DeepSeek's profile kind advertises `Speech`;
the ASR/TTS limits, refusals, WAV output and no-model rule are above. The live
test (`DeepSeekSpeechLiveTest`) synthesizes one short sentence, checks the WAV
container and transcribes it back.

0.13.0 also adds `read_scanned`, the DeepSeek OCR path for scanned pages and
images, described above.

0.14.0 adds the per-reply **Speak** action described above: it prefills the
speech dialog with the assistant's reply instead of requiring the text to be
typed or copied, and otherwise uses the same backend, paid notice and workspace
write path.

0.15.0 adds the voice picker and in-app playback to that dialog. The picker is
driven by `SpeechBackend.voices()` (DeepSeek: `stella`, `tide`; Qwen: its
existing default), and playback uses a `MediaPlayer` over the workspace file's
DocumentsProvider descriptor, released when the dialog closes.

0.16.0 is the convenience pass on the reply action: a one-time paid notice
followed by one-tap playback, a mini player with in-place voice switching, a
per-message/per-voice speech cache, the `SpeechText` Markdown projection, and
stopping playback when a new turn starts. The chat-menu dialog stays for
arbitrary text.

0.17.0 adds Pause/Resume plus a `MediaSession`/media notification so the same
playback is controllable from the lock screen, and moves the voice and the new
auto-read switch into Settings. Auto-read is itself the paid opt-in and records
the one-time consent.

0.18.0 adds position reporting: a seekable `current / total` progress row in the
mini bar, duration in the media metadata, and a notification whose second line
(`正在朗读 · 1:23 / 4:56`) follows the audio. A single one-second ticker updates
all of them, and the lock-screen scrubber seeks the same player.

0.19.0 replaces that time line on the notification with the **caption being
read** (`SpeechCaptions`), keeping voice and time in the subtext. The caption is
estimated from character-proportional sentence boundaries, not from TTS
timestamps, which the API does not provide.

0.22.0 shows that same caption in the in-app mini bar. The notification-only
caption left the user looking at the transcript without knowing which sentence
was playing; the timeline was already computed for the notification, so this is
the same estimate rendered on the screen, not a second alignment.

0.22.1 compacts that bar. It had become three stacked rows -- state, caption,
progress -- about 107dp above the composer on a 360dp phone. Now the caption is
the label in the same row as the transport, Pause/Resume and Stop are icon
buttons, and the slider sits under the caption in that row's column; the voice
picker moved to Settings (and the first-use dialog), because a picker costs a
row and a voice is not changed mid-sentence. The pause icon becomes a play icon
while paused; the seek row and `current / total` are unchanged.

0.23.0 moves synthesis out of the chat composition (a conversation switch used
to cancel the HTTP request after it had been billed), and adds the cache marks:
a filled speaker on a reply whose audio exists for the current voice, and a
speaker beside a conversation on the home list when its workspace has any
speech file. The home marker is any voice, because the list does not know which
voice the transcript will use; the transcript's marker is the honest one --
tapping it is free.

**OAuth subscription login is a generic PKCE flow, not bundled provider clients.**
The provider row's OAuth button opens a dialog for a user-registered public
client: authorization endpoint, token endpoint, client ID, optional scopes and
client secret. The redirect is `inhuman://oauth`; the state and verifier live in
the encrypted store between the browser launch and the callback, and the
authorization code is exchanged with PKCE. Access and refresh tokens are stored
per provider in `SecureStore`, refreshed sixty seconds before expiry, and
removed by **Sign out** while the registration stays for a later sign-in.
Deleting the provider forgets both. A callback whose state does not match does
not cancel the pending flow; otherwise any app could abort a sign-in with a
forged intent. No Claude/ChatGPT/Copilot/Kimi client IDs are shipped: those are
registrations tied to a particular app and redirect URI, so a provider that only
offers its first-party client is not turnkey here. The flow is unverified
against a real account or registration.

**Not implemented yet:** custom per-provider headers and managed
Azure/Bedrock/Vertex credentials. `ProviderKinds.OPENAI_COMPATIBLE` still covers
most API-key plans (ZAI, Qwen, Xiaomi, Kimi, OpenCode) when the base URL and key
are entered manually.

Tests: `AnthropicMessagesTest` and `GeminiMessagesTest` pin request mapping,
text/tool SSE decoding, usage, the tool block index, the signed-thinking block
and the Gemini thought-signature round trip. `OpenAiResponsesMessagesTest` pins
the typed input items, the Responses event set, the reasoning parameter and the
opaque provider-state replay. `OAuthProtocolTest` pins PKCE challenges, URL
building, callback/state parsing and token/error parsing; `OAuthSessionTest`
pins the exchange, storage, forged-state behavior, refresh and sign-out with a
fake token endpoint. `ChatEngineTest` checks that a signature and provider
state streamed by a provider reach the assistant message and the next
request. `QwenTokenPlanLiveTest` verifies the real Qwen image and decision
endpoints when its key is present. They are offline by default; no key is
needed.

## Not every listed model is a chat model

A provider's `/models` is what the account can call, not what can answer a
message. Qwen's list includes `wan2.7-image`; picking it as a conversation's
model produced, in the transcript:

```
HTTP 400 Bad Request: {"code":"InvalidParameter","message":"Input should be
'user': input.messages.0.role & Input should be a valid list:
input.messages.0.content ..."}
```

Three things now exist because of that, and they are separate on purpose:

1. **A guess** (`core/ai/.../model/ModelCapability.kt`). `ModelCapabilities.infer`
   matches a short list of words in the id — image/video/speech — and calls
   everything else text. The list is deliberately short: a false positive hides
   a working model, a false negative only leaves a label off.
2. **An override.** The guess is stored as nothing; a user's tag is stored in
   `provider_profiles.modelTags` (`docs/04-data-persistence.md`) and **replaces**
   the guess rather than adding to it, so an image model can be declared usable
   as chat and an innocuous id can be declared not.
3. **A sentence.** `ModelRejection.looksLikeModelRejection` recognises the family
   of 400s that talk about messages, roles or content being invalid, and
   `ChatViewModel.rejectionNote` appends one line saying the model may not be for
   chatting. Every rule needs both a validation word and a message-shaped word,
   because telling someone "this model is wrong" on an over-long prompt would be
   worse than the raw error. A false negative leaves exactly what the app showed
   before.

The picker folds non-chat models behind a count (`Show N models not offered for
chat`) instead of dropping them: the guess may be wrong, and the fold is where
the tag editor is found. Both facts — that a model is folded, and that it can be
retagged — come from `ModelCapabilities.isChatModel`.
## The model list is fetched, never hardcoded

`DeepSeekModels` reads `GET /models` (`DeepSeekModels.kt:31-34`). The provider
reports per-model capabilities the app genuinely needs: `input_modalities`
decides whether an image attachment is offered at all, `context_window` bounds
the transcript, and `effort.supported_levels` populates the reasoning-effort
control. Hardcoding would work until DeepSeek ships a model, at which point the
app either omits it or offers it wrongly.

**The live ids and display names differ, and conflating them sends a display
name as a model** (`DeepSeekModelsTest.kt:25-28`):

| id (on the wire) | name (shown to a person) | vision | context | max output |
| --- | --- | --- | --- | --- |
| `deepseek-flash` | DeepSeek-V4.1-Flash | **yes** | 1,048,576 | 393,216 |
| `deepseek-v4-pro` | DeepSeek-V4-Pro | **no** | 1,048,576 | 393,216 |

Both advertise effort levels `low`, `high`, `max` with default `high`
(`DeepSeekModelsTest.kt:46-49`). `ChatViewModel.DEFAULT_MODEL` is
`"deepseek-flash"` (`app/src/main/kotlin/com/inhuman/ui/chat/ChatViewModel.kt:1484`).

Parsing is defensive on purpose: every field is read so that a missing or
wrongly-typed value becomes `null` rather than throwing, because a provider
adding a field must not make the model list disappear
(`DeepSeekModels.kt:50-62`). Two subtleties:

- `asStringOrNull` is **not** `jsonPrimitive.contentOrNull`, which is not a type
  check — it strips quotes off a string and stringifies everything else, so
  `"name": 42` became the display name `"42"` instead of being rejected. A test
  asserting that a wrongly typed field becomes null caught this
  (`DeepSeekModels.kt:112-115`).
- An integer field arriving as a string (`"1048576"`) is treated as **absent**.
  Being lenient would mean a value that displays correctly but might not be what
  the provider meant (`DeepSeekModels.kt:117-123`).

`api_capabilities.anthropic_messages.system_prompt_update` (`in-history` for
flash, `leading-only` for pro) appears in the live response fixture but **is not
read by any code** — verified: the string occurs only in
`DeepSeekModelsTest.kt` (lines 51 and 68). If the app ever moves chat onto the
Anthropic endpoint that field becomes relevant. The app does not read it today.

## Rehearsals: prompt trials and scene rehearsals

The workshop has two authoring helpers that spend the conversation's rehearsal
budget: `trial_run` (one draft against one message) and `rp_rehearse` (a bounded
player subagent against a real card/scene projection). Both are app-side
helpers, not catalogue tools: appended after the allow-list only in the
workshop, and absent when the turn has no provider or model to run them
against.

### `trial_run`: one draft, one message, one request

`trial_run` (`docs/08-port-philosophy.md` §1.8, `docs/13-product.md` #13)
executes one completion with the draft as the system message and the case as
the user message.

- `tools = emptyList()`, no workspace, no files and no network beyond the
  completion; the subject is the assistant's own provider and model. The
  conversation's own `thinking`/effort travel with the request -- a helper that
  quietly sets its own "off" is a second knob, and on a provider whose wire
  format has no such field it is a knob that does nothing (`docs/07-gotchas.md`
  A50).
- The request spends one unit of the conversation's rehearsal budget
  (`conversations.trialBudgetRemaining` plus `trialBudgetUnlimited`, schema v31
  and v39): the first rehearsal in a conversation asks once, and the dialogue
  offers the grant itself -- **24 requests** (the default), **100**, or **no
  limit at all**. Each call spends one *before* the request is made, a failed
  request still counts, an uncapped grant never runs out, and the chat menu can
  revoke either kind. A malformed call spends nothing. The counted sizes are
  constants (`TRIAL_GRANT_CHOICES`), not a Settings row: the number the dialogue
  names must be the number the accounting stores, and two places to edit would
  let them drift.
- **The model is the user's choice, not the agent's.** The assistant editor's
  **Rehearsal models** list defaults to empty, which means inherit the
  assistant's own model. One entry pins the trial to that model; several are a
  candidate list, and the tool's optional `model` argument may name one of
  them (the first is the default). A model outside the list is refused before
  anything is spent. The agent can only choose inside the user's list.
- **Demo mode resolves its own model.** Its provider row has no model id to
  inherit, so the tool and the consent dialogue both take the demo provider's
  model (`DemoProvider.listModels`). Without that shared fallback the offline
  verification path had no trial at all with the default assistant, even though
  the demo script exists precisely to exercise it.
- The draft is never persisted. The result is a normal tool result: the
  rendered system (truncated echo), the user message, the reply and the usage,
  labelled as a simulation.
- Implementation: `app/.../ui/chat/TrialRunTool.kt`; the gate and the budget are
  `ChatViewModel.gateEngineCall` / `spendTrialBudget`; the dialog and the revoke
  row live in `ChatScreen.kt`.

### `rp_rehearse`: a simulated player, the real character projection

`rp_rehearse` (`docs/proposals/rp-rehearsal-subagent.md`) is the first
subagent-shaped runtime in the app, and it is scoped to this job:

- A **child player** with exactly one host-constructed tool, `speak`. Each
  `speak(line)` makes the host append the line to the character's history and
  run one real completion whose system is the same `RoleplayPrompt` projection
  a created scene sends (assistant prompt + card + scene + rules + the status
  line protocol); a stored greeting is preceded by the wire-only `KICKOFF`, as
  the chat does. The reply is returned to the player as a tool result, so the
  next line reacts to what actually happened.
- One child per tool call, serial, non-recursive; the child's tool set is
  constructed in the tool and is never a subset parameter of the parent's
  tools. Caps are constants: three rounds, 400-character player line, 1,200
  -character goal, 512 child output tokens, five-minute total timeout.
- The child's assistant/tool messages are **never persisted**; only the outer
  tool result is, so the parent's history has no tool calls it did not make.
  The result lists what was not simulated (brief/recall, GM and state passes,
  `AGENTS.md`, the opening, the stage which never reaches the prompt anyway)
  and labels the player's closing observation as an observation, not evidence.
- Every provider request (player and character) spends one budget unit before
  it is made, from the same grant `trial_run` uses -- whichever the user chose
  there, counted or uncapped. The player always uses the conversation's model;
  the character uses the rehearsal list/inherit rule above.
- Demo mode does not register it: `DemoProvider` has no player script, so the
  tool is absent rather than present-and-failing.
- Implementation: `app/.../ui/chat/RoleplayRehearsalTool.kt`;
  `docs/07-gotchas.md` A44 is the invariant.
## Demo mode: a provider that answers from a script

`core/ai/src/main/kotlin/com/inhuman/core/ai/provider/demo/DemoProvider.kt`.
It ships rather than living in a test because the streaming path — provider
chunks → view-model state → Compose → rendered bubble — is the part most likely
to break and the part an API-key gate keeps out of reach (`DemoProvider.kt:15-28`).

What it does, precisely:

- Model: one entry, `demo-model`, "Demo model (no network)", context 64,000,
  max output 4,096, modalities `text` + `image`, effort `low`/`high`
  (`DemoProvider.kt:56-66`).
- Always emits a reasoning region first, then a 180 ms pause, then text
  (`DemoProvider.kt:72-85`).
- **Emits tool calls only if the request already offers them**
  (`DemoProvider.kt:175-176`, `fileCall`; `scriptedCalls` at `:147`). An assistant
  with file tools off gets prose and no calls. The script is: `write_file` a
  `demo/notes.txt`, then `delete_file` it. Arguments go out in 12-character
  fragments so the accumulation path is genuinely exercised, not skipped
  (`DemoProvider.kt:192-198`).
- With tools offered, the turn ends with `FinishReason.ToolCalls` rather than
  `Stop`, because a turn that asked for tools did not finish answering
  (`DemoProvider.kt:119-128`).
- The closing answers are **Markdown on purpose**: an unclosed fence, a bold span
  arriving in pieces, a list whose markers precede their text. A plain sentence
  exercises none of the incremental parser's awkward states
  (`DemoProvider.kt:261-293`).

Two special cases that exist for real reasons:

- **Type `plain` in a message to get prose instead of a tool turn.** Without it
  the long answer can only be read *after* answering a dialog, which makes the
  one thing the long answer exists to show — text parsed while it arrives — the
  one thing that cannot be watched (`DemoProvider.kt:151-160`).
- **The turn is inferred from the transcript, not counted.** A provider is
  stateless; a counter would desynchronise the moment a reply was regenerated or
  a branch switched, then start calling delete on a file that is already gone.
  Anything after the last user message is this turn's own work in progress
  (`DemoProvider.kt:131-146`).
- **In a workshop conversation the demo proposes, and writes nothing.** A
  message containing `scene` makes it call `rp_create_scene` -- the card is a
  small scripted character and the scene carries a `stage` with a status strip
  and the immersive window on **and a `state` document** (scene fields of every
  kind, two people -- one present, one off-screen -- each with normal and hidden
  fields, and five pins, one of them a story-coined enum value), so the proposal
  card's preview, the tap-to-create path, the stage strip/typed HUD and stage
  mode are all reachable offline. The
  proposal also carries an `opening` questionnaire (a name, an identity and a
  route), so the demo shows the preview's Opening section, the blocking opening
  sheet after Create, and the route/name landing in the scene's persona and
  status fields. Its scene reply also carries the `@@state` protocol line, so one
  message in the new scene updates the legacy strip without a key; the scene's
  typed status HUD is painted from the proposed document (the pre-turn GM pass is
  skipped in demo mode, because the scripted provider is not a narrator; the
  post-turn state pass does run and is scripted -- it returns no field changes
  and three suggested player lines, so the recommended-reply chips and the
  state-pass snapshot path are reachable offline too). A
  message containing `config` (or
  `配置`) makes it
  call `app_propose_assistant`, `app_propose_instruction` and
  `app_propose_prompt` in one turn, so the three draft cards and their editor /
  card handoffs are reachable too (`DemoProvider.kt:320-344`; the prompt draft is
  titled "Demo prompt" and its card's Save is the only write,
  `DemoProvider.kt:538-554`). All four are host-appended there (`docs/06`), so
  the demo keys on a proposal tool being offered plus the word, not on a
  settings switch; `scene` wins when a message names both, which is the
  documented order. The instruction draft names no workspace, so it targets the
  conversation's own (the workshop). The next round answers prose instead of
  proposing again, and no tool call writes app state.
- **A message naming `moments` (or 朋友圈) writes and publishes a Posts file.** Only a
  workshop conversation gets the host-attached helper, and only when it already has a
  write tool; the script keys on `post_moments` being offered. It writes
  `moments/demo.json` (a text post, a link card and another text post) and then
  calls `post_moments`, so the chat card and the separate Moments page are
  reachable offline. The text post carries two comments and the link post one, so
  the generated-comment rows are visible offline too. It publishes no photo post:
  the demo cannot generate an image, and `post_moments` refuses one that names a
  missing file. The image grid is exercised by a real image-tool turn instead
  (`DemoProvider.kt`, the `MOMENTS_*` constants).

## `web_search` and `web_fetch`: independently configured paid backends

The tools are unchanged in shape: `web_search` returns titles, links and excerpts;
`web_fetch` returns one page as Markdown. What changed is where they get it.

- **DeepSeek** and **Exa** are both supported for search and for fetch.
- Search and fetch are selected separately, so Exa search + DeepSeek fetch is a
  valid combination.
- The DeepSeek web key is **not** the DeepSeek chat key. A user can chat through
  an OpenAI-compatible profile and still use DeepSeek web tools, or chat on
  DeepSeek and use Exa. The four slots live in `SecureStore`:
  `web.deepseek.api_key`, `web.exa.api_key`, `web.search_backend`,
  `web.fetch_backend`. The same DeepSeek key is also the OCR key used by
  `read_scanned`; the Settings row is labelled "DeepSeek tools key" for that
  reason.
- The old single-key behaviour is deliberately not copied on upgrade: it would
  make "independent" true in name only. Settings reports which backend has no key,
  and the tool is not registered until that backend's key exists.
- `WebToolProviders` resolves the selected provider per turn in `MainActivity`;
  `ChatViewModel` receives closures, not a captured instance, so changing a
  backend or key takes effect without reopening the conversation.

| Tool | Backend | Endpoint | Returns |
| --- | --- | --- | --- |
| `web_search` | DeepSeek | `POST https://api.deepseek.com/v1/tools/search` | structured result list |
| `web_fetch` | DeepSeek | `POST https://api.deepseek.com/v1/tools/fetch` | one page as Markdown |
| `web_search` | Exa | `POST https://api.exa.ai/search` with `contents.text` | result text per hit |
| `web_fetch` | Exa | `POST https://api.exa.ai/contents` with `text` | one page as text |

DeepSeek uses `Authorization: Bearer`; Exa uses `x-api-key`.

### Cost

- **DeepSeek Search/Fetch** were ¥5 per 1,000 successful requests when these
  direct APIs were adopted (2026-10-17); failures, empty results and timeouts are
  not charged. This price is provider-specific and can change.
- **Exa** bills per search/contents request under its own plan. The app does not
  hardcode a price that would be wrong for a user's plan.
- Both tools are marked `paid` in `ToolCatalog`. The assistant editor puts a
  filled **PAID** badge beside the name and a notice above the tool list; the
  notice says the configured search/fetch service bills per call, rather than
  naming a fixed DeepSeek price. The settings approval row carries the badge too,
  the approval dialog repeats the paid-API sentence when a rule makes a call ask,
  and a tool result in the transcript carries the badge on its collapsed header.
- Mutating tools also carry **REWIND** or **NO REWIND**, driven by
  `ToolCatalog.Entry.reversible`, in the same badge row. This is separate from
  paid: `ssh_exec` and `ssh_upload` are both `REMOTE` and `NO REWIND`; a local
  write is `REWIND`, and `ssh_download` is `REMOTE` but `REWIND` because it writes
  a workspace copy.
  The name is not expected to carry the consequence by itself.
- Why the badge is beside the name rather than left in a description is a
  design rule, not a styling choice:
  [08-port-philosophy.md](08-port-philosophy.md) §1.4.

### Search

`DeepSeekSearchApi` sends `{"query": "...", "count": 5, "need_content": false}`.
`count` is 1–50 in the API; the tool clamps `max_results` to 10 and defaults to 5.
`need_content` is **false**: results carry a 600–800 character summary, and
fetching every result would spend the context before the model knows which page
matters. The parser prefers `summary` over `snippet`, maps `date` to
`publishedAt`, and de-duplicates by URL.

`cleanUrl` drops tracking parameters (`utm_*`, `gclid`, `via`, …), keeps unknown
ones such as `page` or `ref`, and decodes HTML-escaped `&amp;` separators first.
Without the decode every parameter is named `amp;utm_...`, matches no rule, and
tracking survives into what the model cites. Non-2xx becomes an `IOException`
carrying the status and the first 300 characters of the body; 402 is balance and
429 is QPS.

`ExaSearchApi` sends:

```json
{"query": "...", "numResults": 5, "type": "auto",
 "contents": {"text": {"maxCharacters": 1200}}}
```

Exa returns each hit's readable text, which satisfies the "snippet, not just a
link" contract. The parser accepts `text`, then `summary`, then `author` as the
excerpt; a missing excerpt is null rather than an empty string, and a result
without a URL is dropped.

### Fetch

`DeepSeekFetchApi` sends `{"url": "..."}` and receives `{"title": ..., "content":
...}` where `content` is Markdown. `ExaFetchApi` sends `{"urls": ["..."], "text":
{"maxCharacters": 20000}}` and reads the first result's `text` and `title`.

- Only absolute `http`/`https` URLs, no credentials, at most 8192 characters.
  Validation happens before the request, so an invalid URL is a free local error
  rather than a paid round trip.
- `WebFetchTool` caps the Markdown at **20,000 characters** and appends
  `[truncated at 20000 characters]`. A clean ending would make a truncated page
  look complete.
- Blank content is an error, not a successful fetch of an empty page.
- **These tools never open the page.** The selected backend performs the request;
  the sandbox still has no network path of its own, and a URL cannot make the
  agent fetch anything. The user-initiated download in Files is a separate,
  user-owned path; the agent cannot invoke it.

### The tool wrappers

`WebSearchTool` (`core/ai/src/main/kotlin/com/inhuman/core/ai/tools/WebSearchTool.kt`)
formats results with title, URL, optional date and excerpt, says out loud when
fewer results came back than were requested, and treats an empty list as a real
answer ("No results for …") rather than an error. `WebFetchTool`
(`tools/WebFetchTool.kt`) puts the title, the URL and the body in that order and
uses the same error contract.

**Both tools are registered only when their selected backend has a key**
(`ChatViewModel.buildTools` → `WebToolProviders`). A tool that is present and
always fails teaches the model that it is broken and it keeps retrying; an absent
tool teaches it that it cannot do that, and it says so.

### What is not here

- No HTML parsing or readability pass in the app: DeepSeek returns Markdown.
- No page cache: every fetch is a new paid call, including fetching the same URL
  twice.
- No streaming fetch: it is one response, capped and returned whole.

### The live test

`DeepSeekWebLiveTest` is skipped unless `DEEPSEEK_LIVE_KEY` is set, because it
spends money on one search and one fetch. Run deliberately:

```powershell
$env:DEEPSEEK_LIVE_KEY = 'sk-...'
.\gradlew.bat :core:ai:test --tests '*DeepSeekWebLiveTest'
```

It checks the request shape that fixtures cannot, and it is what caught the
`&amp;` URL-encoding issue above.

## Local web tools: free, app-proxied search and fetch

Two tools that make the request **from the device** instead of from a provider.
They are the free, keyless alternative to the paid backends: the app sends the
query or the URL itself, so a user with no search key still has `web_search`
and `web_fetch`-shaped tools. The capability analysis is `docs/08-port-philosophy.md`
§1.7; the design record is `docs/proposals/local-web-tools.md`.

### Shape and gates

| Tool | Parameters | Source | Gate |
| --- | --- | --- | --- |
| `web_search_local` | `query`, `max_results` (1–10, default 5) | DuckDuckGo's HTML page (default) or Bing's RSS feed, with the other engine as the fallback | Settings switch + assistant `optIn` (Bilibili shape) |
| `web_fetch_local` | `url`, `render` (boolean, default false) | `GuardedHttp` GET + jsoup extraction; optional WebView render | Settings switch + assistant `optIn` + per-conversation acknowledgement (download shape) |

Both are `paid = false`, `mutates = false` and `optIn = true` in the catalogue;
each has its own Settings switch, default off, and is **absent** from every
picker, request and `unavailable_tools` while that switch is off — not greyed.
`render` appears in the schema only when the host supplied a `PageRenderer`, so
the paid `web_fetch` can never be asked for something its backend ignores. Demo
mode does not register either tool (the offline promise).

The fetch acknowledgement lives in `conversations.localFetchAllowed`
(schema v30, `MIGRATION_29_30`); the first call shows the URL and host, allowing
covers the rest of the conversation, the chat menu can revoke it, and turning the
Settings switch off clears every conversation's grant. There is one guard, not
two: the URL rules and the connect-time DNS/redirect guard are the same
`DownloadUrl` / `GuardedHttp` pair the `download_url` path uses.

### The per-turn budget

Both tools share one request budget for the turn (`LocalWebBudget`, 0.35.0):
ten requests in total, at least one second apart, of which at most three may be
rendered. It is created once per `buildTools`, so a new user message starts a
fresh budget. A call past the cap is refused before any request is made, with a
result that tells the model to answer from what it already has; a refused call
spends nothing, and spacing is a wait inside the tool rather than a failure.
Both tool descriptions state the budget, so the model plans one search and a few
fetches instead of walking a result list.

The values are constants, not Settings. The cap exists because a burst from one
address is what the engines' bot checks answer with, and there is no value a
user could pick that is better than the measured one; a knob would also be a
second place to explain. If real use shows otherwise, that is a
`docs/08-port-philosophy.md` §3.1 performance-budget decision, not an option to
slip in.

### Search

- **DuckDuckGo html** (default) — `GET https://html.duckduckgo.com/html/?q=…`,
  one MiB cap, 15 s. Result links are DuckDuckGo redirects
  (`/l/?uddg=<percent-encoded target>`); they are decoded to the destination
  before the model sees them. A bot-check page (`anomaly`/`bots use DuckDuckGo`)
  is an `IOException`, never an empty list; a page with no result blocks and no
  challenge marker is an empty result set.
- **Bing RSS** (alternative) — `GET https://www.bing.com/search?q=…&format=rss`,
  a 5–7 KiB XML document with ten items and **direct links** (no `ck/a` redirect
  to unwrap). A `<!DOCTYPE` is refused rather than parsed (XXE), and a response
  without an `<rss>` root — a consent page, for example — is an error.
- Both send a phone-browser User-Agent and the device `Accept-Language`, no
  cookie, no credential; `publishedAt` is left null because Bing's `pubDate` is
  a crawl/update time, not a publication date.
- **The engine choice is a preference, not a hard binding.** If the selected
  engine throws — a bot check, an HTTP error or a transport failure — the tool
  makes one more request to the other engine inside the same call, and the
  result names the engine that failed and the one that answered. The retry
  takes its own permit from the shared per-turn budget, so it is an ordinary
  request and not a way around the cap; a stopped turn is never retried
  (cancellation propagates). This is what keeps a flagged VPN exit or a
  DuckDuckGo bot check from turning a free search into a tool that is present
  and always failing. The paid `web_search` has no fallback: a retry there
  would be a second billed call.

### Fetch

**Static path (default).** `DownloadUrl.validate(url, requireHttps = true)` then
`GuardedHttp.getBytes`: https only, public addresses only, manual redirects with
every hop re-validated, no cookie jar, no credentials, no custom headers, 2 MiB
and 30 s caps. `Content-Type` must be HTML/XHTML, `text/*`, JSON or XML; a binary
page is refused with a message pointing at `download_url` + `read_document`.
Charset comes from the header or the page's `<meta>` (jsoup sniffing), then
`HtmlText` removes script/style/nav/footer/header/aside and returns block text
with paragraph breaks; the tool caps the result at 20,000 characters and says so
when it truncates. A truncated 2 MiB body is marked in the content as well.

**Render path (`render = true`).** The host's `PageRenderer` loads the page in a
fresh WebView: JavaScript on (that is why it exists), no `addJavascriptInterface`,
no injected cookies, no file/content access, no popups, no persisted storage;
`onPageFinished` plus a 1.5 s settle, then `document.title` and
`document.body.innerText` (visible text only), 20 s load / 30 s total, and the
WebView is destroyed and cookies/storage cleared afterwards. Main-frame
navigation is re-validated with the same URL rules, so a redirect to a private
address never reaches the engine. `render = false` or a provider without a
renderer stays on the static path; a render failure is reported, never silently
retried as a static fetch. Page scripts run and may make their own requests —
Settings copy, tool description and consent dialog all say so.

### Failure contract and diagnostics

An HTTP error, a non-RSS page, a binary page, a parse failure or blank extracted
text makes that engine fail; the tool then tries the other engine, and only when
both fail is the call a tool error the model can read. An empty result list is a
real answer ("No results for …"), not a prompt to try the other engine. Only the
host, status, byte count and elapsed time are logged — never the URL, the query
or the page text. The per-turn budget above is the client-side gate; the engines'
own risk control remains the limit the app cannot control, which is why the
search engine choice has a fallback. When neither engine answers, the error
names both failures, never a silent "no results".

### Where it lives, and tests

- `core/ai/…/provider/local/{DuckDuckGoSearchApi,BingRssSearchApi,LocalFetchApi}.kt`
- `core/ai/…/tools/{GuardedHttp,HtmlText}.kt`; `PageRenderer` / `RenderingFetchProvider`
  in `WebFetchTool.kt`; `WebFetchTool`/`WebSearchTool` take name/description.
- `app/…/web/{LocalWebProviders,WebViewPageRenderer}.kt`, `MainActivity` wiring,
  `SettingsScreen`/`SettingsViewModel`, `ChatViewModel.buildTools` and
  `gateEngineCall`.
- JVM: `GuardedHttpTest`, `HtmlTextTest`, `DuckDuckGoSearchApiTest`,
  `BingRssSearchApiTest`, `LocalFetchApiTest`, `LocalWebToolsTest` (fixtures and a
  loopback `LocalHttpServer`, no external network). `LocalFetchConsentMigrationTest`
  covers 29→30. The real WebView path is device-only and has no automated test;
  it must be checked on a phone (a JS-rendered page, a private URL, a timeout and
  the post-call cookie/storage clear).

## `download_url`: app-proxied downloads into the workspace

`web_fetch` returns one page's text; `download_url` saves **bytes** to the
conversation workspace. It exists because users ask the agent to fetch a link and
then want the file locally -- a PDF to read with `read_document`, an archive, an
image to attach -- and "save it to Downloads, then import it in Files" turns one
request into three.

- **The app makes the request.** `DownloadTool` (`core/ai/.../tools/DownloadTool.kt`)
  is given a `DownloadFetcher`; the Android host implements it with
  `HttpDownloadFetcher`, which reuses the Files downloader's OkHttp client
  (`UrlDownloader`): no cookies, redirects followed by hand and re-validated,
  private/loopback/link-local/CGNAT addresses refused at DNS time.
  `DownloadUrl` (`tools/DownloadUrl.kt`) is the shared validation and naming rule
  for both callers; the tool passes `requireHttps = true`, the user-facing Files
  downloader keeps accepting `http`.
- **The sink is the workspace import path.** `WorkspaceDownloadSink`
  (`app/.../download/`) writes `downloads/<sanitised name>` through
  `WorkspaceTransfer.import`, so the per-file ceiling, total quota, file-count
  ceiling and free-space reserve are the ordinary ones, checked while streaming.
  A name collision becomes " (2)"; nothing is ever overwritten. The file is a
  workspace copy, so Rewind can remove it.
- **Limits** are hard-coded, not model choices: `https` only, 64 MiB per file
  (`DownloadTool.MAX_BYTES`), public addresses only, GET only, no credentials or
  custom headers, no execution and no parsing. The tool result names the path,
  byte count and MIME and says the content is untrusted; it never pastes the
  bytes into context.
- **Registration is gated three ways.** The Settings switch
  (`SecureStore.KEY_DOWNLOAD_TOOL_ENABLED`, default off) makes the row exist at
  all; the catalogue entry is `optIn` (`gatedByDownload`), so `null` ("all") does
  not inherit it; the first call per conversation shows a dedicated capability
  consent (`ChatViewModel.gateEngineCall`) and persists
  `conversations.downloadAllowed` (schema v25). Revoke from the chat menu; turning
  the global switch off clears every conversation's grant. `unavailable_tools`
  uses `ToolCatalog.visible(includeDownload = ...)`, so a switched-off download
  tool is absent from the gap report rather than named.
- **Why consent and not just opt-in.** A URL is not inert: anything encoded into
  its path or query leaves the device when the request is made. That is the same
  property `web_fetch` has, but downloads are free and uncounted. The consent
  dialogue shows the first URL and host and says so; diagnostics log only host
  and byte count, never the URL. The design decision is
  `docs/08-port-philosophy.md` §1.6.

`DownloadToolTest` (fake fetcher/sink: success, plaintext refusal, private
literal refusal, declared-size refusal, transport and sink failures) and
`DownloadUrlTest` (scheme, length, SSRF ranges, file-name sanitising) run on the
JVM; `WorkspaceDownloadSinkTest` covers the `downloads/` naming and the quota
path.

## `read_scanned`: DeepSeek OCR for pages a local reader cannot read

The local document tools read a PDF's text layer. A scanned page has none, and
`read_pdf_vision` is the four-page fallback through the turn's vision model. `read_image` is the same path for one ordinary image file: it decodes with a bounds pass (a 35 MB render never becomes a 500 MB bitmap), crops the optional `region`, scales the long side to 1568, sends JPEG q88, and returns the answer with the model and dimensions. Nothing is saved: the image is request payload. It is `paid` and `optIn` for the same reason as its sibling.
`read_scanned` is the other fallback: one paid call to DeepSeek's OCR API
(`POST /v1/tools/ocr`) that returns page text and needs no vision-capable model.

**The file leaves the device.** The bytes are the request payload; the OCR
service does not store them in the Files API and the result is not downloadable.
The tool is therefore `paid = true`, `optIn = true` and `workspaceBound = true`,
the catalogue blurb says it uploads the file, the assistant editor's billing
notice names it, and the Web & media section explains it next to the key. It is
not a fallback inside `read_document`: a failed local read keeps its own error,
and the model must choose this tool by name.

**The key is the DeepSeek tools key** (`web.deepseek.api_key`), not the chat
key — the same separation search and fetch have. There is no separate backend
selector: OCR is a DeepSeek-only endpoint. The tool is registered only when that
key exists and the assistant selected it; a null "all tools" selection does not
include it, because the catalogue entry is `optIn`.

**Page ranges are enforced locally because the API has none.** The OCR endpoint
processes the whole file and bills every page, so the tool copies the selected
pages (at most 10 per call, default the first 10) into a small in-memory PDF with
PDFBox and uploads that. `scannedPages`
(`app/…/ui/chat/ReadScannedTool.kt`) is the pure range check and
`ScannedPagesTest` covers it. Images (png/jpg/jpeg/webp) are one page and are
uploaded as they are; any other extension is refused.

Limits: 20 MiB per upload (workspace writes are capped at 4 MiB, but an older
workspace or a user download can hold more), at most 10 pages, 40,000 characters
of returned text, and a page whose OCR `finish_reason` is `length` is marked
truncated. The result says the file was sent to DeepSeek and that the call bills
per page. A scan can take up to 180 seconds, so the client has its own OkHttp
instance: the chat client's 90-second header timeout would cancel a valid scan.

**Locator tokens are not content.** `text_recognition` wraps located text in
`<｜ref｜>…</｜ref｜>` and `<｜box｜>[[x1, y1, x2, y2]]</｜box｜>`.
`DeepSeekOcrApi.cleanPageText` removes both the tags and the coordinate arrays;
the app has no layout model, so they are noise in the model's context.

Tests: `DeepSeekOcrApiTest` pins the multipart order (`purpose` before `file`),
the page parser, the locator cleaner and the refusal bodies; `DeepSeekOcrLiveTest`
renders a PNG with Java2D and checks the recognized text, skipped unless
`DEEPSEEK_LIVE_KEY` is set. `ScannedPagesTest` and `CropPdfPagesTest` are the
app-side JVM tests for the page-range arithmetic and the in-memory PDF copy.

## Bilibili reads: anonymous, read-only, app-proxied

The ten `bili_*` tools are the second "app reads something external for the
assistant" path, after the paid web tools, and the first one that is **free and
has no key**. `BilibiliClient`
(`core/ai/src/main/kotlin/com/inhuman/core/ai/bilibili/BilibiliClient.kt`)
implements the interface in `BilibiliTypes.kt`; parsers are in the sibling
`Bilibili*Parsers.kt` files plus `BilibiliDanmakuParser.kt` for the protobuf
surface; the tools are in
`core/ai/src/main/kotlin/com/inhuman/core/ai/tools/Bilibili*Tool.kt`.

**What it reads.** Public web endpoints only, all anonymous:

| Read | Endpoint |
| --- | --- |
| search | `x/web-interface/wbi/search/type` — video, article, `bili_user`, `media_bangumi`; optional `order`, `duration`, `pubtime_begin_s`/`pubtime_end_s`, `tids` |
| video | `x/web-interface/view` (metadata, parts, subtitle-track count) and `x/web-interface/archive/related` |
| comments | `x/v2/reply/main` (`type=1` video, `type=12` article) and `x/v2/reply/reply` for one comment's thread |
| article | `x/article/view` |
| uploader | `x/space/wbi/acc/info`, `x/relation/stat`, `x/space/wbi/arc/search`, `x/polymer/web-space/seasons_series_list`, `x/polymer/web-dynamic/v1/feed/space` |
| discovery | `x/web-interface/ranking/v2`, `x/web-interface/popular`, `x/web-interface/search/square` |
| show | `pgc/view/web/season` (by `season_id` or `ep_id`) |
| live room | `api.live.bilibili.com/room/v1/Room/get_info` (by room id or uid) |
| danmaku | `x/v2/dm/web/view` (segment config) and `x/v2/dm/web/seg.so` (protobuf per six-minute window) |

The request is anonymous — `x/frontend/finger/spi` supplies the public
`buvid3`/`buvid4` browsing ids, `x/web-interface/nav` supplies the WBI key
images, and both live in memory for the process. **No Bilibili account, no
cookie jar and no stored credential** are involved, which is what makes "no
account required" true rather than a promise.

The space endpoints need one more thing than the signature: a few `dm_*`
"browser fingerprint" fields. Without them they answer `-352`, which reads like a
permission problem but is a request-shape one. That is why `signedGet(...,
dm = true)` exists and why the uploader read is the only five-request tool in the
set — it is four calls plus an optional dynamic feed.

**Signature.** The search endpoint needs the WBI signature. `WbiSigner`
reorders the two key filenames into a 32-character mixin key, adds `wts` and
`web_location`, sorts and percent-encodes the parameters and appends `w_rid`.
The percent-encoding is hand-written because `URLEncoder` encodes `~`
differently from the server; `WbiSignerTest` pins the mixin key and the digest
against a fixed vector, because a wrong signature comes back as `-403`, which
otherwise looks like a server outage.

**Pacing and refusals.** Requests are 700 ms apart. `-509` (rate limited) gets
two pauses, 1.5 s and 3 s; `-403` (stale key) refetches the mixin key once.
`-352`/`-412` (risk control) are surfaced, not retried — retrying is what caused
them. `BilibiliErrors` turns those codes, and `-101`, into one sentence the
model can use, so "blocked" never looks like "there are no comments".

**The tools and their caps.** `bili_search` returns at most 10 hits from at most
page 5 (and takes the filters above); `bili_video` caps the description at 2,000
characters, lists up to 10 parts and five related videos (related costs one more
request and is opt-in); `bili_comments` returns at most 30 comments (400
characters each, 2 replies) and says it read one page; `bili_article` caps the
body at 20,000 characters with the same truncation marker `web_fetch` uses;
`bili_up` reads one page of 10 videos, five collections/series and three dynamic
posts; `bili_trending` returns at most 20 entries; `bili_bangumi` lists up to 24
episodes; and `bili_live` is one room. Every argument is a keyword, a BV/cv id, a
mid, a season/episode id, a room id or a filter — **no URL argument**, so a
prompt injection cannot turn a read into a general fetch. The only exception is
the subtitle download inside the login path, which is host-allowlisted.

**The second read surface is still public content.** The uploader page, the
discovery lists, a show's season, a live room's state and a video's danmaku are
all readable anonymously, which is why none of them is hidden behind the login.
Two honesty rules are load-bearing:

- **`bili_danmaku` is a sample, and says so.** Bilibili returns a bounded subset
  per six-minute window (the endpoint's protobuf is decoded by
  `BilibiliDanmakuParser`, a hand-written varint reader — no protobuf dependency).
  The result names the video's window count, which windows were read (first,
  middle and last by default, at most three) and that it is a sample. Presenting
  it as the comment section would misstate what viewers think.
- **The ranking's `rid` and the search's `tids` are different namespaces.** `188`
  means "tech and digital" to the ranking and something adjacent to "digital" to
  search, and `36` means "knowledge" to search but "social science/law" to the
  ranking. `bili_trending` therefore maps friendly category names only against
  the ranking buckets that answered `code 0`; `bili_search` takes the raw `tids`
  number with a few verified examples in the description instead of inventing a
  shared name table. A wrong filter is worse than a missing one.

One small cache sits in the client: a video's metadata is kept in memory for ten
minutes (bounded, newest eight), because `bili_comments`, `bili_transcript` and
`bili_danmaku` all need the same `aid`/`cid` and a conversation routinely reads
the details first. It caches metadata, never page content, and never touches
disk.

**Registration is two gates.** The entries are `gatedByBilibili` and `optIn`.
While the global Settings switch is off, `ToolCatalog.visible(...)` and
`ChatViewModel.buildTools` do not build them at all: absent from the assistants
picker, the conversation sheet, the approval table and `unavailable_tools`, not
a greyed row. While on, `ToolCatalog.permits` still requires the assistant's
explicit selection — `null` ("all tools") predates the names and never includes
them. They are neither `paid` nor `remote`: the app makes the request, and the
assistant cannot reach anything that leaves a workspace copy or another machine.

**The content is untrusted.** Titles, descriptions, comments and article bodies
are third-party text that becomes prompt context. Tool descriptions say so, and
`BilibiliHtml` reduces both HTML shapes to plain text; a markdown renderer must
never see it as markup.

### The optional read-only login

Anonymous Bilibili cannot read a video's speech: `player/wbi/v2` answers with an
empty subtitle list, and the AI-summary endpoint answers `-101`. The optional
login therefore exists for **content that only a signed-in caller can see** —
never for account data.

`BilibiliAuth` (`core/ai/.../bilibili/BilibiliAuth.kt`) runs Bilibili's QR flow
against `passport.bilibili.com`: generate, poll every two seconds, and on
success take `SESSDATA` and `DedeUserID` from the poll's own `Set-Cookie`
headers. There is no webview and no password field — the account is
authenticated in Bilibili's own app, and the app only ever sees the cookies.
`bili_jct`, the write/CSRF token, is **not stored**: this app has no write path,
so keeping it would be capability with no use.

The host stores the two cookies as one JSON document under
`SecureStore.KEY_BILIBILI_SESSION` (settings → 02 / Web & media → B 站登录). The
client reads that document per request, so unlinking takes effect on the next
tool call. Backups exclude the secret store; diagnostics never see it. The
settings dialog renders the QR with ZXing, rotates it automatically when
Bilibili expires it (about three minutes), and closes on cancel without
touching an existing link.

What the login unlocks:

- `bili_transcript` — subtitles of the selected part, else Bilibili's own AI
  summary. Subtitles are returned as cues with their start time, printed as
  `[12:34]` lines, so the model can say where something was said. A long
  transcript is truncated at 20,000 characters and the footer names the
  timestamp to pass as `from` to continue — without start times the result was
  either complete or silently worthless past the cap. `language` narrows which
  track is read (Chinese first by default); `to` ends the window. The result
  names the source; an AI summary is Bilibili's digest, not a transcript, and
  the tool description says not to present it as the speaker's words. It is
  hidden while no account is linked (`optIn` plus `bilibiliLoginRequired`),
  because a row that would always fail is worse than an absent one.
- Comment pages after the first: the endpoint documents page 2+ as requiring a
  signed-in caller. `bili_comments` takes a `page` argument and says so when no
  login is linked.

Comment threads, article comments, related videos, the uploader page, discovery
lists, shows, live rooms and danmaku do **not** need the login: they were
verified anonymous before their tools were written.

The login does **not** add tools for the user's history, favourites, followings
or messages: reading those would turn a public-content reader into an
account-data reader, which is a separate product decision. While linked, all
Bilibili reads carry the account identity — the settings copy says so.

**Coverage is not universal.** In a 16-video sample across tech/course, lecture,
review, music, gaming and documentary searches, 12 had subtitle tracks and 10
had an AI summary; the three pure-music videos had neither. A video with neither
returns an explicit "no subtitles and no AI summary" answer, not an empty
success — the tool description tells the model to report that rather than guess.

**Tests.** `BilibiliParsersTest` and `BilibiliMoreParsersTest` run against
fixtures captured from the live endpoints (2026-11-20) so the parsing is offline
and the shapes are real — including two binary protobuf fixtures for danmaku.
`BilibiliToolsTest` and `BilibiliMoreToolsTest` cover caps, argument rejection,
result wording and error text against a shared fake service; `BilibiliAuthTest`
pins the QR state mapping and cookie parsing. `BilibiliLiveTest` (anonymous)
and `BilibiliLoginLiveTest` (a linked session read from
`INHUMAN_BILI_SESSION`, a gitignored scratch file) are skipped unless enabled.
Run:

```powershell
$env:INHUMAN_BILI_LIVE = '1'
.\gradlew.bat :core:ai:test --tests '*BilibiliLiveTest'

$env:INHUMAN_BILI_SESSION = 'C:\path\to\session.json'
.\gradlew.bat :core:ai:test --tests '*BilibiliLoginLiveTest'
```

The anonymous live test is deliberately paced: an anonymous caller that fires
seven requests in two seconds is the shape of a scraper, which is what the
endpoint set's risk control blocks. It opens with an eight-second grace pause
for the same reason. A `-509` during a deliberate run means the probe was
throttled; run it again later rather than adding a retry loop — the retry loop is
the behaviour the live test exists to measure.

## Baidu Tieba reads: anonymous, read-only, app-proxied

The two `tieba_*` tools are the third "app reads something external for the
assistant" path, after the paid web tools and the anonymous Bilibili set. They
have no key and no account by default, and the code is `TiebaClient`
(`core/ai/src/main/kotlin/com/inhuman/core/ai/tieba/TiebaClient.kt`) behind the
`TiebaReadService` interface, with the pure parsing in `TiebaParsers.kt` and the
QR login in `TiebaAuth.kt`.

**Two different endpoint shapes, on purpose.**

| Read | Endpoint | Shape |
| --- | --- | --- |
| forum list | `POST https://c.tieba.baidu.com/c/f/frs/page` | signed JSON; anonymous and paginated |
| thread | `GET https://tieba.baidu.com/mo/q/m/threadPage?kz=<tid>&pn=<page>&rn=30` | mobile web page, parsed with jsoup |

The signed call uses the classic client signature
`md5(sorted("k1=v1k2=v2…") + "tiebaclient!!!")`; `TiebaSigner` also sends the
mobile client identity (`_client_id`, `_client_version`, `_phone_imei`) the
endpoint expects. The values are hashed **before** URL-encoding, and a known
vector is pinned in `TiebaSignerTest`.

The JSON thread endpoint (`c/f/pb/page`) was retired by the server: it answers
`error_code 350004` ("thread may have been deleted") for ordinary live threads,
so the client does not call it at all. The mobile page is the endpoint that
works; it carries the floors as `<li class="j_post_list_item">` nodes with author
metadata in `data-info`, the content in `div.content`, the server's own time
string in `span.list_item_time`, and the page config (`current_page`,
`total_page`, `total_num`, `is_login`) in an inline script. `TiebaParsers` reads
all of that, turns `<br>` into newlines and images into `[图片]`, and drops
scripts/styles so the model receives plain text.

**The anonymous limit is stated.** Anonymous callers are served page 1 only:
`pn` is ignored server-side, and the page says `total_page: 2` while rendering
page one again. `TiebaClient.thread` therefore refuses `page > 1` without the
linked Baidu session, and when a signed-in server still renders a different page
than requested, `TiebaThread.returnedPage` lets the tool state both numbers
instead of presenting page one as page two. The forum list has no such limit:
page 2 is a different page of threads, and the tool takes `page` 1-5.

**The tools and their caps.** `tieba_forum` returns at most 30 threads with
title, author, reply/view counts and the opening post's first 160 characters, and
names each `tid`. `tieba_thread` returns at most 30 floors with floor number,
author, the server's time string and the text (1,200 characters per floor, a
24,000-character result cap with a stated truncation marker). Neither accepts a
URL — the arguments are a forum display name, a numeric `tid` and a page.

**Pacing and refusals.** Requests are at least 1.5 seconds apart (Baidu's risk
control is stickier than Bilibili's: a captcha page here can last). A
verification page is recognised by its markers only when the page also lacks the
thread page's own scaffolding, so a normal page that merely contains login/captcha
strings in its scripts is not misreported. `TiebaErrors` turns the server's
`error_code`, a risk-control page, a transport failure and the app's own
"needs login" refusal into one sentence each. The content is untrusted
third-party text; the tool descriptions say so.

**Registration is two gates, the same shape as Bilibili.** The entries are
`gatedByTieba` and `optIn`: while the Settings switch is off they are absent from
every picker, request, approval table and gap report; while on, the assistant
must still select one, and `null` ("all tools") never includes them. They are
neither `paid` nor `remote`.

### The optional read-only Baidu login

Only thread pages after the first need it. `TiebaAuth` runs Baidu's QR handshake
with no webview and no password field:

1. `GET passport.baidu.com/v2/api/getqrcode?lp=pc` hands out a `sign` and the PNG
   of the QR; the settings dialog draws those bytes directly.
2. `GET passport.baidu.com/channel/unicast?channel_id=<sign>&callback=` is a long
   poll (about 30 seconds; a read timeout is the normal waiting case). Its body
   may be JSONP-wrapped, and `channel_v` is itself a JSON string: `status != 0`
   means scanned, `status == 0` carries the one-time `v` token.
3. `GET passport.baidu.com/v3/login/main/qrbdusslogin?bduss=<v>` (the parameter
   is named `bduss`, the value is `v`) returns `code 110000` plus
   `data.session.bduss`, `data.session.stokenList` (an HTML-escaped JSON array;
   the `tb#` entry is Tieba's) and `data.userName`.

The protocol parsing is a pure object (`TiebaQrProtocol`) so tests pin the JSONP
trim, the state mapping, the escaped token list and the refusal shapes without a
network. What is stored is `BDUSS` and the Tieba `STOKEN` as one JSON document
under `SecureStore.KEY_TIEBA_SESSION`; the write/CSRF material is **not** stored,
because the app has no Tieba write path. Backups exclude the secret store,
diagnostics never see it, and the client reads the document per request so
unlinking takes effect on the next call.

**Tests.** `TiebaParsersTest` runs against two fixtures captured from the live
endpoints on 2026-12-11 (the forum JSON and a 30-floor mobile page);
`TiebaQrProtocolTest` and `TiebaSignerTest` are offline; `TiebaToolsTest` covers
argument rejection, caps, the truncation marker, the page-2 refusal and the
result wording against a fake service; `TiebaLiveTest` is the networked
anonymous test and skips unless `INHUMAN_TIEBA_LIVE=1`
(`INHUMAN_TIEBA_SESSION` points at a gitignored JSON file with `bduss`/`stoken`
to prove the linked path).

```powershell
$env:INHUMAN_TIEBA_LIVE = '1'
.\gradlew.bat :core:ai:test --tests '*TiebaLiveTest'
```

## The SSH tools: read-only, transfer and exec, an address book and an information tool

`SshClient` (`core/ai/src/main/kotlin/com/inhuman/core/ai/ssh/SshClient.kt`) wraps
**sshj 0.41.2**. JSch was tried first and rejected: its EdDSA implementation
throws `UnsupportedOperationException` on an `ssh-keygen -t ed25519` key, and
Ed25519 is the default key type today. sshj accepts the same key and brings
BouncyCastle transitively; that is the dependency-size cost of modern keys.

The client is deliberately narrow:

- one **exec** channel and one **SFTP** channel, no PTY, no port forwarding;
- 15 s connect timeout, a 120 s default command timeout and a 20,000-byte default
  output cap per stream; the user ceilings and model tightening are below;
- password auth, OpenSSH v1 private-key auth, optional passphrase;
- TOFU known hosts in `filesDir/ssh/known_hosts`, written as standard
  `host:port SHA256:…`; a changed key fails closed; an optional
  `hostKeyFingerprint` argument overrides first use and is stored. Settings →
  Pinned host keys lists them and can forget them, which is the only in-app
  recovery when a server legitimately changes its key;
- **Settings holds an address book, not a credential store.** Any number of
  entries, each an alias, host, port, username and an optional pinned host-key
  fingerprint -- and **no password or private key**, so no call can ever use a
  credential the app stored. The list is one JSON document in `SecretStore`
  (`SshHostStore`, key `ssh.hosts`), absent from the database, a backup and the
  diagnostics log, because the addresses are private too. The single host an
  earlier release saved (`ssh.saved_connection`) is converted once -- address
  and user kept, secrets dropped -- and the old key removed.
- **`ssh_hosts` shows a conversation the entries it was given.** The tool is
  read-only, opens no socket, returns no credential, and is hidden while the
  global SSH switch is off. `conversations.sshHostsJson` (schema v22) lists the
  ids it may return; only the chat menu's host sheet writes that, a change
  applies to the next turn, and **it does not reset the conversation's SSH
  grant** -- it grants nothing, so there is nothing to revoke. An entry deleted
  in Settings simply stops appearing.
- **The connection is in the call.** `host`, `port`, `username`, plus
  `identityFile` (a workspace path, read through `SessionWorkspace`) or
  `password`; an inline `privateKey` is accepted for the same reason. A password
  or key text sent this way becomes part of the conversation and is visible to
  the model provider -- the tool description says so -- and a key file in the
  workspace is readable by `read_file`, which is what "the workspace is the
  boundary" means. Nothing resolves an alias from the address book into a
  connection.
`SshExecTool` (`tools/SshExecTool.kt`) takes the connection in the call --
`host`, `port`, `username` and one of `identityFile`, `password` or `privateKey`
-- plus `command`, `timeoutSeconds` and `maxOutputBytes`. There is no alias
lookup and no `useSavedHost`. `SshArguments.parse` reads the workspace key
through the same callback every file tool uses, and refuses a call without any
authentication. A password or key supplied in the call is sent with the request
and removed from the stored tool-call row (`SshArguments.redact`), but the text
the user typed into a message is still stored verbatim -- that is the
conversation, and the consent dialog says so. The tool is `mutates = true` (a
replay would run the remote command again) and `needsApproval = false`; the
separate per-conversation consent gate is `ChatViewModel.gateEngineCall`, behind
the shared engine's approval hook, and the ordinary `ToolPolicy` applies after
it. Every remote tool uses the same shape: one argument set, one parser.

`SshHostsTool` (`tools/SshHostsTool.kt`) is the only place the address book
reaches the model: a no-argument, read-only tool that returns the aliases the
user shared with this conversation. It is in the catalogue as
`optIn = true, gatedBySsh = true` -- chosen explicitly like the other SSH tools,
hidden while the switch is off, and **not** `remote`, so listing names never
triggers the connection consent.
`SshProbeTool` (`tools/SshProbeTool.kt`) is the read-only snapshot: one fixed
script, no model-supplied command, no sudo. It reports OS, kernel, uptime, load,
CPU count, memory, disk, inodes, failed systemd units, listening ports and Docker
containers when those commands exist. It is `mutates = false` and can be selected
without `ssh_exec`; a missing command becomes `unavailable`, not a failed probe.

`SshListTool` (`tools/SshListTool.kt`) and `SshReadFileTool`
(`tools/SshReadFileTool.kt`) are the SFTP-only read side. Neither runs a command,
so an assistant can be configured with probe/list/read/download and no
`ssh_exec`:

- `ssh_list` calls `SFTPClient.ls` once, non-recursively; directories sort first,
  then names; at most 500 rows; each row is type, size, mtime and name.
- `ssh_read_file` reads the head with a 64 KiB default ceiling, or the last
  `tailLines` from an SFTP tail window capped by the user's read ceiling (at most
  256 KiB). It refuses a NUL-containing file as binary and
  points at `ssh_download`; it does not truncate a larger head, because a
  silently partial config is worse than an error that says so.
- Both are `mutates = false`, `reversible = true`, and `remote = true`; they still
  need the once-per-conversation SSH grant, but not `ssh_exec`.

`SshWriteFileTool` (`tools/SshWriteFileTool.kt`) writes one small UTF-8 text file
directly, without a local copy or a heredoc: 64 KiB, optional `createParents`,
`overwrite` default false. It uses the same SFTP upload path and is `mutates =
true`, `reversible = false`; a remote file replacement cannot be undone by
deleting the conversation. The content is a tool argument and remains in the
transcript, unlike a password; do not use this tool for secrets.

### SSH limits: the user sets ceilings, the model may only tighten

`SshLimits` (`core/ai/.../ssh/SshLimits.kt`) is the single authority for the
resource ceilings. The effective value is:

```
clamp(requested ?: default, floor, min(userCeiling, hardMax))
```

The four ceilings are stored globally in `SecureStore` and edited in Settings:

| Setting | Default | Stored key | Model argument |
| --- | --- | --- | --- |
| command timeout | 120 s | `ssh.command_timeout_seconds` | `ssh_exec.timeoutSeconds` |
| output per stream | 20,000 bytes | `ssh.output_max_bytes` | `ssh_exec.maxOutputBytes` |
| directory rows | 500 | `ssh.list_max_entries` | `ssh_list.maxEntries` |
| text read | 64 KiB | `ssh.read_max_bytes` | `ssh_read_file.maxBytes` |

The model never sees or sets the ceiling. A missing request uses the app default,
not the ceiling; a request above the ceiling is clamped and the tool result starts
with `limits: ...`; a request below the floor is raised. The Settings UI offers
discrete values, so the stored ceiling is always in range. `ssh_probe` uses the
default command/output values with no model argument, and `ssh_read_file`'s tail
window is itself capped by the user's read ceiling.

### File transfer

`SshFileTransport`
(`core/ai/src/main/kotlin/com/inhuman/core/ai/ssh/SshFileTransport.kt`) is the
SFTP seam; `SshClient` implements it alongside `SshTransport`, so one instance
and one
`known_hosts` file serve both. `SshUploadTool` reads one workspace file through
the same `readWorkspaceFile` callback the exec tool uses for keys and writes it
with chunked `RemoteFile.write`; `SshDownloadTool` reads chunked
`RemoteFile.read` into memory and hands the bytes to `ChatViewModel`, which
resolves the destination through `SessionWorkspace` and imports it with
`WorkspaceTransfer`.

- Upload is capped by the workspace read limit (1 MiB), download by the write
  limit (4 MiB); the remote size is checked before a download starts.
- Both refuse to overwrite unless `overwrite=true`. Upload is `reversible =
  false` (`NO REWIND`) because replacing a remote file cannot be undone by
  deleting the conversation; download is reversible, because the bytes land in a
  workspace copy the rollback checkpoints can restore.
- The parent folder of an upload must already exist on the remote unless
  `createParents=true`; a download creates its workspace parent folders after
  `resolve` confines them. `ssh_upload` and `ssh_write_file` share this option.
- Binary-safe: no base64, no heredoc, no shell quoting. This is the reason the
  tools exist next to `ssh_exec`; a real session had 54 heredocs and commands up
  to 8.9 KB writing scripts to `/tmp`.

### Consent text follows the selection

`SshConsent` carries `canExec`, `canUpload` and `canWriteFile`, read from the
assistant/conversation selection at the moment the first SSH call is made, plus
`hosts`: the labels of every machine the conversation may reach. The dialog has
four bodies: commands + files when `ssh_exec` is selected, files with upload when
it is not, text-write when only `ssh_write_file` is present, and read/download
otherwise. The warning is chosen the same way, so a read-only profile is never
told that the agent can run commands or stop services. The host list is shown
because the grant is per conversation, not per call: allowing the first call
allows every listed machine for every later turn, and naming only the first host
would understate what was granted.

`sshAllowed` is still one boolean for the conversation. To keep that from
silently covering a later expansion, `ChatViewModel.setConversationTools` calls
`widensDangerousSsh`: adding `ssh_exec`, `ssh_upload` or `ssh_write_file` to a
grant that did not have it clears `sshAllowed`, so the next call asks again with
the new text. Adding `ssh_probe`, `ssh_list` or `ssh_read_file` does not reset;
removing tools never does. `ChatViewModel.setSshHosts` applies the same rule to
the host list: changing which machines are selected is a different grant, so it
clears `sshAllowed` too. The two rules compose — a conversation can widen its
tools and its hosts in one turn and still be asked once, for the combination.

### The Android BouncyCastle trap

Android ships a **stripped** BouncyCastle under the provider name `BC`. sshj sees
that name, assumes a full installation, negotiates X25519 and fails with
`no such algorithm: X25519 for provider BC`. JVM tests do not catch it because
the full provider is present there. `SshClient.ensureBouncyCastle()` replaces the
stripped provider with the full `org.bouncycastle.jce.provider.BouncyCastleProvider`
before the first connection; the app still builds and the device test completed
a real password-auth handshake and exec against an embedded server.

The same device run then used a workspace file (`id_ed25519`, the repo's test
key) with `identityFile` and no password. The server needed BouncyCastle on its
own classpath to verify Ed25519 signatures; once it had one, the app logged
`auth=key`, the same fingerprint, and exit 0. Password auth and key auth are
therefore both device-tested, not just JVM-tested.

### Registration, not configuration

Each SSH tool is registered only when **all** of these are true: the global
Settings switch is on, the assistant/conversation tool selection explicitly names
that tool, the matching transport exists (`SshTransport` for exec,
`SshFileTransport` for list/read/upload/download), and **the conversation has at
least one host selected**. No SSH tool depends on another: `ssh_list`,
`ssh_read_file` and `ssh_download` work with `ssh_exec` absent.
`ToolCatalog.permits` treats every entry with `remote = true` as explicit-only:
`null` means "everything" for historical assistants, but it does **not** mean
consent to SSH, and special-casing one name would silently grant the other four.
The app saves any number of hosts; a conversation may use only the ones the user
checked, and the model learns them by name from a block in the system message.

## The tool catalogue

`core/ai/src/main/kotlin/com/inhuman/core/ai/tools/ToolCatalog.kt` is the
**possible** set, declared statically; the registry in `ChatViewModel.buildTools`
is the **available** set. They are different on purpose: the registry depends on
state that is not known when someone edits an assistant (is a search provider
configured? did the workspace open?), and a picker built from it would show
different options depending on unrelated state.

### `unavailable_tools`: the gaps the user can close

`ToolGaps.compute` (`tools/ToolGaps.kt`) subtracts the registry from
`ToolCatalog.visible(...)` and labels each remaining name as either **not
selected** for this conversation or **needs configuration** (the selection
includes it but the host could not build it -- a missing key or backend). The
`unavailable_tools` tool returns that list, so a model that cannot read a file
can say "read_file is not enabled in this conversation" instead of "I cannot
read files".

The universe is `visible`, not `all`, and that is the load-bearing part: a
capability the app has switched off (SSH while the global switch is off, the
sandbox after a failed probe, the follow-up tool when off) is absent from the
universe and therefore **never named**. Otherwise this tool would be the
"greyed row" that `docs/08-port-philosophy.md` §1.2.1 refuses, in text form, and
a prompt injection could learn the name of a capability the user turned off.
`ToolGapsTest` pins both halves: a selection gap is reported, and no `ssh_*`
name can appear when SSH is off.

`permits(selected, toolName)` returns true when the selection allows the tool
**and the catalogue contains it** (`ToolCatalog.kt:89-92`). The second half
matters: a selection is a stored record and storage outlives releases, so an
assistant saved before a rename holds a name nothing answers to. Without the
membership check the function would answer a question about a string rather than
about a capability.

`selected == null` means every tool; `[]` means none. Both are reachable and
collapsing them would make one impossible to express (`ToolCatalog.kt:66-74`).
`allSelection()` returns `null` for "select all" so that a later release adding
a tool gives it to assistants that had chosen everything.

The per-entry flags (`mutates`, `reversible`, `paid`, `remote`, `workspaceBound`,
`optIn`, `gatedBySsh`, `gatedByBilibili`, `gatedByDownload`) are what every
picker, approval table and request is built from; the file-tool subset is
tabulated in [05-files-sandbox.md](05-files-sandbox.md).

## Tests in this module

All JVM, no device. The live tests in this module are skipped by default:
`DeepSeekWebLiveTest` (one search and one fetch, both paid),
`DeepSeekSpeechLiveTest` (one TTS synthesis plus one ASR pass, both paid),
`DeepSeekOcrLiveTest` (one rendered image, paid per page),
`QwenTokenPlanLiveTest` (the Qwen image and decision endpoints), and
`SshLiveProbeTest` (read-only SFTP against a host whose credentials are in the
environment).

| Test | Locks in |
| --- | --- |
| `SseParserTest` | Comments, multi-line data, named events, CRLF, flush-at-EOF |
| `DeepSeekStreamDecoderTest` | Reasoning/text separation, fragment accumulation, `[DONE]`, finish-reason mapping |
| `CallbackFlowFailureDeliveryTest` | **The failure-before-close ordering**, because the rule is a fact about the coroutines library |
| `DeepSeekModelsTest` | A fixture copied from a live `/models`: ids vs names, vision flags, wrongly-typed fields becoming null |
| `DeepSeekImageRequestTest` | The `image_url`-as-object shape |
| `DeepSeekSearchApiTest` | Result parsing, summary-over-snippet, date handling, URL de-duplication, tracking-parameter removal including `&amp;` |
| `DeepSeekFetchApiTest` | URL validation (scheme, host, credentials, length) and page parsing |
| `DeepSeekSpeechApiTest` | Billed-character counting, WAV duration/completeness, the multipart ASR and JSON TTS request shapes, and the local refusals before a paid call |
| `DeepSeekOcrApiTest` | Multipart order (`purpose` before `file`), page parsing, locator-token cleaning, and the error/refusal bodies |
| `WebSearchToolTest` | The tool against a fake provider: count, empty result, failure text |
| `WebFetchToolTest` | Title/URL/body format, truncation marker, missing URL, provider failure |
| `DownloadToolTest` | Fake fetcher and sink: success text, plaintext/private-address refusals before the fetcher, declared-size refusal, transport and sink failures |
| `DownloadUrlTest` | Shared validation: https-only for the tool, length bound, SSRF ranges, `Content-Disposition` names, hostile names |
| `TimeToolTest` | Zone handling and date arithmetic |
| `ToolCatalogTest` | null vs empty, renamed tools, ordering (reads before writes), SSH is never covered by `null` |
| `SshClientTest` | Password and Ed25519 auth against embedded MINA SSHD; TOFU reuse, changed-key refusal, explicit fingerprint, timeout, output cap, exit code |
| `SshFileClientTest` | SFTP against embedded MINA: binary round trip, directory listing with a cap, tail reads, upload parent creation, existing-file refusal and overwrite, download size limit, missing file |
| `SshReadToolsTest` | List formatting and directory-first ordering, head/binary refusal, tail last-lines and partial-first-line handling, missing auth, read-only flags |
| `SshProbeToolTest` | The fixed command, its read-only sections, missing auth, transport failure |
| `SshWriteFileToolTest` | Exact bytes including the final newline, size/null-byte refusals, overwrite/createParents travel |
| `SshLimitsTest` | Defaults below the ceiling, tighter requests, clamped widening, zero handling, stored-value clamping |
| `SshExecToolTest` | Password/identityFile/raw-key arguments, missing auth, host validation, wrapped `arguments` strings, transport errors |
| `SshFileToolsTest` | Upload/download argument travel, local and remote limits, overwrite, workspace-save refusal, irreversibility flags |
| `SshLiveProbeTest` | Skipped unless env credentials are set; lists `/tmp`, downloads `/etc/hostname` and runs the fixed probe, read-only |
| `DemoProviderTest` | The scripted turn, including that it only calls tools it was offered |
