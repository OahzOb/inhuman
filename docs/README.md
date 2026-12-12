# inhuman — the docs set

These files exist so that a later session — human or agent — can work on this
project **without reading the source first**. Most state what the code does and,
where useful, cite the file that decides the behaviour; `13-product.md` is the
deliberate exception, written at the product level with no code references.

The project is **Android-only**: the Android app (`:app`) is the product. The
Windows x64 desktop host (`:desktopApp`) that shared the JVM core was removed on
2026-11-20 and survives only in git history — it went unused, and the second
host's compile, test and UI work had begun to tax the Android build. The old
feasibility studies are in [`archive/`](archive/README.md) and are historical,
not current documentation.

`01`–`11` describe Android/shared behaviour. `13` is the technology-neutral
product document: principles, current features and future plans, with no stack or
implementation detail. `14` is the documents/voice decision.

They are not a replacement for the root `README.md`, and they are not a
tutorial. The root README explains *what the app is* and what it deliberately is
not; `AGENTS.md` states the non-negotiable working rules. These files explain
*how it is built*.

## Read in this order

| File | Answers |
| --- | --- |
| [01-overview.md](01-overview.md) | What this is, which module holds what, what the app does today, what is deliberately missing |
| [02-architecture.md](02-architecture.md) | Module graph, dependency rule, start-up wiring, navigation, build toolchain, build/verify commands |
| [03-ai-provider.md](03-ai-provider.md) | Provider interface and stream types, provider profiles, OpenAI-compatible / Anthropic / Gemini / Responses adapters, SSE, demo mode, paid web tools, SSH tools and limits |
| [04-data-persistence.md](04-data-persistence.md) | Room schema v37 and exported versions, repositories, ordering, key storage, `DocumentsProvider`, orphan sweeps |
| [05-files-sandbox.md](05-files-sandbox.md) | `SessionWorkspace`, path confinement, quotas, the file tools, import/export |
| [06-agent-loop-ui.md](06-agent-loop-ui.md) | Turn lifecycle, tool execution, approval gate, cancellation, context gauge, Compose layout |
| [07-gotchas.md](07-gotchas.md) | Load-bearing invariants, and mistakes that already cost someone a day |
| [08-port-philosophy.md](08-port-philosophy.md) | Why the port exists, the constraints that rule out a “full access” mode, design questions, paid-disclosure and SSH exceptions, and the authoring principle (§1.8: content may be authored, behaviour may not) |
| [09-approvals.md](09-approvals.md) | Approval model: no prompt by default, how per-tool/per-assistant/per-path rules compose, built status |
| [10-diagnostics.md](10-diagnostics.md) | Flight recorder: what is logged, what is left out, where it lives, how to share it |
| [11-conversation-tools.md](11-conversation-tools.md) | Conversation-level tool sheet: assistant ceiling, next-turn timing, why it is not a new SSH exception |
| [13-product.md](13-product.md) | **Product document, deliberately technology-neutral**: design principles, current features and future plans |
| [14-documents-voice.md](14-documents-voice.md) | Documents/voice decision: format matrix, libraries, loss reporting, limits, tools, Android-only voice, rejected alternatives |
| [15-comfyui-authoring.md](15-comfyui-authoring.md) | ComfyUI authoring: which prompt dialect each checkpoint family needs, negatives, the denoise table, two-pass recipes, the shipped templates, and a control block to paste into a workshop `AGENTS.md` |

`07-gotchas.md` is the one to read when you are about to change something and do
not have time to read the rest. Everything in it was a real bug.

`08-port-philosophy.md` is the one to read before proposing anything that adds a
setting, a mode, or a permission — it is where the project says which options it
refuses to have.

`13-product.md` is the one to read before a product, platform or stack decision —
it states what the product promises without naming a technology.

## Historical archive

These were written before the port was implemented and are kept for their
measurements, rejected options and phase estimates:

| File | What it is |
| --- | --- |
| [archive/port-assessment.md](archive/port-assessment.md) | Feasibility study with device measurements |
| [archive/port-design.md](archive/port-design.md) | Original layering/event/phasing design |
| [archive/README.md](archive/README.md) | Why they are archived, and where to go instead |

Do not use them to answer “what does the code do today”. The numbered documents
above are that answer.

## Proposals

Design proposals, mostly for features that are **not implemented**; an entry
marked implemented is kept as the design and decision record. They say what
should be built and why; they are not a description of current behaviour.

| File | What it proposes |
| --- | --- |
| [proposals/background-jobs.md](proposals/background-jobs.md) | A finished job starts a turn: an event-triggered unattended turn reusing `runScheduledTurn`, opt-in per conversation, fire-once, and why `sleep` and polling are refused |
| [proposals/continuous-session.md](proposals/continuous-session.md) | A continuous-session mode, on by default for new conversations: the record is never deleted, the request projection becomes a rolling session brief plus recent turns, and the model can read the full record through a read-only recall tool |
| [proposals/deepseek-app-apis.md](proposals/deepseek-app-apis.md) | A triage of DeepSeek's 2026-11-13 application-API suite: the standalone ASR/TTS and OCR APIs were adopted in 0.13.0 as paid app-proxied backends (see `03-ai-provider.md`); the server-side web tools, the Files API and the safety check are refused because they change the capability boundary |
| [proposals/in-turn-user-message.md](proposals/in-turn-user-message.md) | **Implemented 2026-11-25**: a message written while a turn runs is queued for the next turn, or inserted before the current turn's next model call (schema v26, `messages.injected`); kept as the design and decision record |
| [proposals/user-cloud-sync.md](proposals/user-cloud-sync.md) | Let the user bring their own cloud storage: **Phase 1 implemented 2026-11-26** (mirrors the encrypted backup into a remembered SAF sync folder in one tap); Phase 2 is conversation-level two-way sync with stable ids, tombstones and explicit conflict copies |
| [proposals/rp-authoring-assistant.md](proposals/rp-authoring-assistant.md) | RP materials as workspace files plus two authoring tools: `rp_format` / `rp_validate` (Phase 0) and the folder-based scene-creation flow with the legacy-card export (Phase 1) — both implemented, but the manual folder flow was replaced on 2026-12-01 by the card wall in `rp-scene-gallery.md`; the remaining multi-character/worldbook work is not part of this proposal |
| [proposals/rp-formatting.md](proposals/rp-formatting.md) | How the mature RP ecosystem renders replies (text conventions + a front-end Markdown/HTML layer, with display-only transforms) and why inhuman's default scene read as one flat block. Decision: do not depend on the model obeying a format — **B (a display-only RP typography layer) implemented 2026-11-26**; a formatting prompt contract / scene presets (A) and a status side-channel (C) remain optional. §9 also surveys external cards with HTML UIs (Chub sample: 2.75% raw HTML in card text; front-end cards live in `regex_scripts`) and records **P0a, external card import, implemented 2026-11-26** (PNG/JSON/CHARX, text mapping, HTML-to-text, explicit "not imported" reports); HTML rendering (P1), the WebView runtime (P2), URL import and extension execution were deliberately not taken |
| [proposals/rp-stage-authoring.md](proposals/rp-stage-authoring.md) | **Implemented 2026-11-29/30: the engine vocabulary/validation, the scoped scene rendering (novel, chat and screenplay layouts), the status strip that follows the story, the immersive stage mode, the bundled Noto Serif SC subset, the full appearance editor and the workshop proposal field with its card preview. Free-form skin editing is refused; a background image and richer motion are not done**: a scene "stage" — the RP transcript and composer may use a visual language independent of the app's graphite workbench, and the workshop agent prepares it with the card and scene. Records the freedom/feedback principle (agent freedom is limited to decisions it can verify in text; perceptual choices stay in app presets that are correct by construction), the closed vocabulary (moods, presentation modes, ornaments, accents, typefaces, page copy), the `SceneStage` model stored in `sceneJson` (display-only, never in the request), and the `rp_create_scene` stage field, whose proposal card renders a real preview before the user taps Create and whose created scene keeps the stage; the header uses the frozen character name, not the scene title. The palette vocabulary grew from four to eleven materials and from six to eleven accents on 2026-12-01 (`rp-visual-range.md` §3.7); the appearance vocabulary then gained `texture`, `sheet`, `title`, `footer` and four ornaments, plus a scene-picker shelf and home spines (§3.8). HTML/WebView stays refused |
| [proposals/rp-visual-range.md](proposals/rp-visual-range.md) | **Implemented 2026-12-01 (v1); v1.1 palette range landed the same day**: why "build more presets or let the agent draw" is the wrong axis — `mood` was only a palette pair, so the lever is dimensions, not parameters. Adds `ground` (`plain`/`canopy`/`room`, a gradient between the two contrast-checked page colours, so it cannot lower the floor), `density` (`compact`/`balanced`/`airy`, block and message gaps only, never the type scale), `header` (`editorial`/`plate`/`bare`) and `panelPlacement` (`footer`/`header`, moving the HUD or strip, never both), page furniture (`scene.front`: place, time, epigraph, attribution, with no static cast list because `state.people` owns people), a live `ScenePreviewCard` in the scene-settings dialog, the same painters in the proposal preview, and the new fields in `rp_format`, `rp_create_scene` and `describe`. The workshop agent also gets **eyes**: `rp_preview` paints `ScenePageSurface` offscreen for three views (phone light, phone dark, tablet 1280x800, longest side capped at 1600px), sends them in one request to the vision model and returns its text reading (one authoring request, images never saved, absent without a vision model or renderer). **v1.1** widened the materials from four to eleven (`graphic`, `synth`, `terminal`, `ember`, `tide`, `candy`, `moss`) and the accents from six to eleven (`violet`, `magenta`, `tangerine`, `lime`, `azure`), all still contrast-checked, and the palette row is labelled with a three-band swatch on every chip. **v1.2** added the material/texture axis (`none`/`grain`/`halftone`/`scanline`/`ruled`/`grid`, drawn only from the two contrast-checked page colours), `sheet` (`edge`/`page`/`panel`), `title` (`quiet`/`display`/`stamp`), `footer` (`none`/`running`) and four new scene-break ornaments, all in the appearance editor; the scene picker gained a shelf presentation whose covers are painted from each card's own stage, and the home Scenes row shows the first four scenes' palettes as spines from the already-loaded conversation rows. Free-form drawing, scrims/alpha grounds and a reply-level block syntax are still refused; page number and multi-language line-length checks are still deferred |
| [proposals/rp-agent-studio.md](proposals/rp-agent-studio.md) | The original RP workshop proposal: one built-in permanent workspace (`workspaces.kind = roleplay`, schema v28) as the only place the role-play authoring helpers exist, with the persistent home row and Create-sheet entry, host-appended `rp_format`/`rp_validate`/`rp_create_scene`, the scene-proposal card and the tap-to-create-and-open path through `RoleplaySceneCreator`. **P0 was implemented 2026-11-27 and merged the same day**: `workshop-merge.md` turned that row into the single built-in workshop (schema v29). Kept as the design and decision record; v1's per-assistant opt-in design is the appendix's rejected alternative, and later phases (community-card file sources, assistant creation, entry decisions) are not implemented |
| [proposals/config-workshop.md](proposals/config-workshop.md) | The original configuration-workshop proposal: a second built-in permanent workspace (`workspaces.kind = studio`, same v28 column) whose six host-appended helpers list/read the user's assistants and each permanent workspace's root `AGENTS.md`, and prepare assistant or instruction drafts; the cards open the existing assistant or Files editor prefilled and write nothing, and proposals carry no tool/model/provider/approval fields. **P0 was implemented 2026-11-27 and merged the same day** into the single built-in workshop (`workshop-merge.md`, schema v29); on upgrade a leftover configuration-workshop row is demoted to an ordinary permanent workspace with its conversations and files kept. Kept as the design and decision record |
| [proposals/workshop-merge.md](proposals/workshop-merge.md) | **Implemented 2026-11-27**: merged the RP workshop and the configuration workshop into one built-in workshop (`workspaces.kind = "workshop"`, schema v29) — one home/Create entry, the union of the host-appended helpers (nine at the time; the saved-prompt set landed later in `prompt-library.md`), one `Workshop context:` block, and management that knows the workshop (badge, no rename/delete, excluded from bulk delete). On upgrade the old configuration workshop becomes an ordinary permanent workspace; its files and conversations are kept. Also reviews the wider workspace/management design and why the temporary/permanent model itself stays |
| [proposals/prompt-library.md](proposals/prompt-library.md) | **Implemented 2026-11-27**: the assistant editor's prompt import now offers two sources — the device file picker or a two-step browse of any workspace (permanent and temporary), read through that workspace's `SessionWorkspace` with the same 1 MiB guard, UTF-8 check and replace/append question as the device picker. The built-in workshop may now read the saved-prompt library (`app_list_prompts` / `app_read_prompt`) and prepare a new or updated entry (`app_propose_prompt`), but no tool writes: the proposal card's **Save to prompt library** tap calls `SavedPromptRepository.save`, the same title-unique upsert the assistant editor uses. Twelve host-appended helpers, no schema change (v30), no `ToolCatalog` change (46), no new capability. **Amends `config-workshop.md` §9's "the prompt library stays model-invisible"** |
| [proposals/conversation-references.md](proposals/conversation-references.md) | Let an agent read another conversation at the user's explicit gesture: **P1 implemented 2026-12-01** (P0b copy was the other option and is not taken). The workshop's share sheet stores a workshop-level list (`workspaces.readableConversationsJson`, schema v34: conversation ids plus turn windows) and `read_conversation` lists/reads only that set: player/narrator text on the active branch inside the window, plus a scene's frozen card/scene and current status document. Read-only, information not capability, absent while nothing is shared; tool calls, tool results, reasoning, attachments and error rows are excluded; results are capped with a next-turn continuation and `persistedContent` keeps one line. Disclosure at the sheet; no auto-index and no transitive read |
| [proposals/local-web-tools.md](proposals/local-web-tools.md) | **Implemented 2026-11-27** (phone): provider-free local web tools — `web_search_local` (DuckDuckGo/Bing public result pages requested by the app) and `web_fetch_local` (https-only, jsoup extraction, optional WebView `render`). Split switches, per-conversation consent for fetch (schema v30 `localFetchAllowed`), system-VPN egress only; the paid DeepSeek/Exa tools and their static `paid` metadata are untouched. Since 0.35.0 both tools share a fixed per-turn budget — 10 requests, at least 1 s apart, at most 3 rendered — and a call past it is refused without a request. Since 2026-12-01 the selected search engine is a preference: when it fails (DuckDuckGo's bot-check page on a flagged exit address), the tool retries the other engine in the same call, spends a second permit, and the result names both |
| [proposals/javascript-workspace-data.md](proposals/javascript-workspace-data.md) | **Proposed, deferred 2026-12-11 after a usage audit (§9):** a read-only `input_files` argument for `run_javascript` — the host reads named workspace text files and injects them as data. The sandbox keeps no filesystem, network or host callback; every path goes through `read_file`'s permission and policy rules, and `output_path` (write-back) is explicitly deferred. The audit found 1 call in 695 tool calls over two weeks (smoke-test-shaped), the model repeatedly considering and rejecting the tool because it cannot read files, and new assistants not offering it by default; it is to be reconsidered only when a real workspace-data task appears, and then implemented together with the default-tool-list change rather than half at a time |
| [proposals/cast-run.md](proposals/cast-run.md) | **Proposed, requirement + feasibility only; the requirement is now a project principle (`docs/08-port-philosophy.md` §1.8)**: the multi-actor trial base for `authoring-rehearsal.md` — the main agent prepares a bounded plan of persona actors (character cards plus world-book hits, **no general tools**) and runs a multi-speaker simulation inside one parent turn, for role-play self-tests, simulated users, adversarial reviews or expert panels. Records why actors are not DSH subagents (no general capability, no persistent session, no waking turn), why the cost gate and the per-actor projection are the real work, and the **recorded direction (2026-11-27)** for world-book access: deterministic keyword injection first, plus one host-provided read-only lookup tool for the actor (no filesystem/network/exec), reusing the same entry data and visibility filter, deduplicated, budgeted and with a stable tool schema; the query default and per-run caps remain open. Also records that `roleplay.md`'s "auto-chat is not done" becomes "no unbounded auto-chat; bounded cast runs are allowed" |
| [proposals/authoring-rehearsal.md](proposals/authoring-rehearsal.md) | **Proposed; the main requirement is a project principle (`docs/08-port-philosophy.md` §1.8, `docs/13-product.md` #13), step 1 (`trial_run`) was implemented 2026-11-29, and step 2 has a first form (`rp_rehearse`, 2026-12-01):** the app-wide need behind the cast-run work — users cannot write system prompts or configure cards, scenes or world books, so the agent should author user-configurable **content**, rehearse it in an isolated draft trial to get first-hand feedback, iterate within one authorized budget, and hand the user a proposal that already passed its cases. Records the three-tier boundary (content may be authored; tool/model/sampling choices may only be suggested; tool runtime, permissions, grants, keys and global settings are off-limits), a current-configurable-surface table, the `trial_run` shape (ephemeral draft, zero capability, stub tools, one authorization many iterations) and why this is neither a GM nor a subagent |
| [proposals/rp-rehearsal-subagent.md](proposals/rp-rehearsal-subagent.md) | **Implemented 2026-12-01 (P0):** the RP scene rehearsal — `rp_rehearse` runs a bounded player subagent whose only tool is `speak`; the host answers as the character with the same `RoleplayPrompt` projection a created scene sends, so the player sees each reply before deciding the next line. Records the Q4 first landing (one, serial, non-recursive), the budget (the grant the user picks in the consent dialogue -- 24 requests, 100, or no limit since 2026-12-12; about two per round, three rounds max), what the child may not do (no files/network/other tools, child messages never persisted), what the result must say was not simulated, and the evidence boundary (the player's note is a model observation, not proof). The general read-only research subagent in `subagent.md` is still not implemented |
| [proposals/audio-editing.md](proposals/audio-editing.md) | **P0 + P1 + P3 implemented 2026-11-28; P2 proposed but superseded**: editing a recording in the workspace — `audio_info`, `audio_silences` and `edit_audio` (free, network-free, workspace-bound; stream copy, frame-aligned, source untouched, REWIND-safe, deliberately not behind the paid-media config gate), the prerequisites a real recording needed (import ceiling 4 MiB → 64 MiB on the user's own import paths, `audio/*` on the share target, audio playback in Files), and the optional offline pack: `transcribe_segments` runs a downloaded Zipformer model on the device and returns numbered rows with times, so "cut from this line to that line" needs no paid backend. The runtime AAR is fetched and slimmed to arm64 by `tools/fetch-sherpa-aar.ps1` (~31 MB APK growth); the 26 MB Apache-2.0 pack is imported by the user and verified against hashes compiled into the app. Measured on a Xiaomi tablet: 33 min cut in ~40 s with 17.3 ms applied-boundary error; the same recording transcribed on-device in 131 rows / ~4 min (debug). P2's cloud timestamps lost their product reason to the offline path, and its pure logic is kept for a future "accurate text + local timeline" mode; ffmpeg, a bundled Whisper engine and "make it sound better" remain refused |
| [proposals/workspace-switch.md](proposals/workspace-switch.md) | **Implemented 2026-11-29**: re-point an open conversation at another workspace (the workshop included) instead of starting a new one — unlimited and next-turn, leaving a temporary workspace by either promoting it or deleting it, tagging that conversation's rollback snapshots with the workspace they belong to and cancelling staged attachments. Records why this is not a capability change and the four anchors a switch has to move (rollback, attachments, the pinned instruction block, workspace lifetime). **Same-day amendment**: a conversation with no messages drops its pinned `AGENTS.md` on the switch (its first request re-reads the new workspace's file), and a conversation that was never written into is deleted when it is left, with its empty temporary workspace — a role-play scene, or a workspace holding files, is kept |
| [proposals/content-sources.md](proposals/content-sources.md) | **Feasibility v3 (2026-11-29); 贴吧 v1 implemented 2026-12-11 (`content-sources-probe.md` §8), the rest not scheduled**: can 知乎 / 贴吧 / 小红书 / X / YouTube be added after Bilibili, given the owner's constraints — no paid APIs, user login allowed, **and an in-app browser allowed as long as safety is a programmatic guarantee**. Answer: all five are implementable on two paths. YouTube (anonymous InnerTube + `timedtext` transcripts) and 贴吧 (server-rendered HTML) need no browser; 知乎 / X / 小红书 go through a **controlled browser**: the user logs in once in a dedicated WebView, later calls load app-built page URLs with the stored session while the page's own JS solves signatures/challenges, and a **deny-by-default `(method, host, path)` allowlist in `shouldInterceptRequest`**, no interaction API, text-only extraction and per-call cookie clearing make "read-only" checkable rather than promised. §2.3 records the known WebView gaps that must be measured (no POST body, WebSocket not intercepted, Service Worker needs `ServiceWorkerClientCompat`, `CookieManager` is process-wide) and the per-source invariant that read and write must not share a `(method, path)`. §3.2 now records what 贴吧 v1 actually is: a signed anonymous JSON forum list plus the mobile thread page (page 1 anonymous; page 2+ needs a QR-linked Baidu session) |
| [proposals/content-sources-probe.md](proposals/content-sources-probe.md) | **Probe log (2026-11-29, in progress; 贴吧 revalidated and shipped 2026-12-11, see §8)**: what real requests answered, on the host and through a CDP-driven Edge. YouTube works anonymously end to end (ANDROID InnerTube client 20.10.38, search ~4 s, captions 7/9, 6.8 MB worst case); 贴吧 desktop HTML is 403 but its mobile JSON list (`c/f/frs/page`, fixed-salt MD5 sign) and mobile thread page (`mo/q/m/threadPage?kz=<tid>`) are readable anonymously — 30 threads/page, 30 floors/page — while `pn` does not paginate without login (`is_login:false`, `total_page:2`); 知乎 anonymous is a `zh-zse-ck` challenge + `/signin` redirect; X public status/user pages render anonymously and even appear in the SSR HTML, but `/home` and `/search` are login walls; 小红书 `/explore` is a login modal and a note URL without `xsec_token` answers "页面不见了". The logged-in round (知乎 / 小红书 / X search / 贴吧 pagination) and the Android WebView interception test are pending; §8 re-ran 贴吧 on 2026-12-11 and found the JSON thread endpoint dead (`350004`), the mobile page still working and page 1 still the anonymous limit |
| [proposals/subagent.md](proposals/subagent.md) | **Evaluation (2026-11-29), not implemented as a general tool; the first special-purpose instance landed 2026-12-01 as `rp_rehearse` (`rp-rehearsal-subagent.md`):** whether and how to add DSH-style subagents on Android, given Q4 ("one, serial, non-recursive") had deferred them with a ceiling of 0. Concludes it is feasible without touching `:core:engine`'s turn loop: a bounded child loop *inside one parent tool call*, with a fresh context, a restricted child tool set (the rehearsal tool builds exactly one staging tool; the proposed research v1 would take a read-only subset of the parent's already-built tools), synchronous result delivery (DSH's async activation + completion notice needs background turns and a spend-authorization model of its own, so it is out of scope for v1), deterministic refusal of approvals inside the child, and own round/call/request/timeout/output caps. The research v1 remains unimplemented; worker subagents (writes/exec/remote) stay the separate line `cast-run.md` §2.4 records. Records the honest gaps (token spend does not reach the usage report; the child transcript is not persisted) and the open decisions |
| [proposals/rp-group-chat.md](proposals/rp-group-chat.md) | **v1 implemented 2026-12-04, closed 2026-12-07 (`RoleplayFeatures.groupChat = false`; code and stored data kept, a stored group scene opens on the ordinary page): one request, a cast roster, one bubble per speaker; per-speaker model calls and avatar images not implemented**: a scene may be a group chat without a second turn loop. `scene.cast` stores a roster (name + persona, at most 8, 4 KiB total, unique names); the scene's own character is an implicit first member (`RoleplayCast.roster`), so a character plus one authored member is already a group. `RoleplayPrompt` adds a static `[GROUP CHAT ...]` block only when the roster reaches two: it lists the members, asks for one paragraph per message prefixed `名字：`, lets the **model decide who speaks** and forbids writing the player; the rules block switches to "you write every character". A fourth presentation, `group`, renders a paragraph whose prefix is a roster name as that member's bubble (avatar = deterministic tint + first letter, nothing stored) and anything else as narration; `GroupChatTest` pin attribution, unknown names staying narration, both colon forms and the implicit-member roster. The split is display-only (raw reply, copy, export and Source keep the cues), the message row is still one assistant reply, cost is still 1×, and the recorded "self-directed multi-speaker was not recommended" note in `roleplay.md` §7 is answered honestly: this is the cheap shape the user chose first, per-speaker calls remain Phase 3 |
| [proposals/rp-state-page.md](proposals/rp-state-page.md) | **S0 + S1 + S2 (partial) implemented 2026-11-30, display refined 2026-12-01; editing/locking and the cast library not implemented**: research plus design for richer RP state than the four-field strip — a typed state document (`sceneJson.state`: scene fields, people with stable id/aliases/presence/private fields, HUD pins) with closed field kinds and app-owned rendering. `RoleplayState` normalizes/validates/describes it, emits the hot/recall notes and applies path updates; `rp_format`/`rp_validate` publish STATE. A hidden **GM recall pass** appends hot state + recalled dossiers as one wire-only app-data block to the newest user message; a hidden **state pass** after the turn merges a JSON diff back into the scene and also returns up to three suggested player lines (chips on the reply; a tap only fills the composer, so the scene's recommendation channel costs no extra request); `SceneStateHud` paints the pins by kind plus a present-people summary, and the read-only **status page** (full screen on a phone, a right pane on a wide window, two columns when wide) renders the whole document with bars/tags/chips/private sections and present-first people. The 2026-12-01 amendment raised the caps (scene fields 24, people 16, fields per person 24, pins 6, list items 16, enum suggestions 24, one value 40 chars), made an enum's options **suggestions** that any short story-coined value may replace (drawn as an outlined tag), and rebuilt the HUD/status page display. **Scenes hide reasoning and tool rows by default** (chat menu toggle). Every turn snapshots the document onto its rows (`messages.rpStateJson`, schema v33) so Rewind and branch switching restore the matching state. Not yet: editing/lock, separate current-state column, cast library. A scene may also open with an agent-authored **opening questionnaire** (`scene.opening`, rendered once, required answers gate Begin; answers go to `userPersona`/typed state fields). Explicitly **not cast-run**; group chat is a separate single-call shape (`rp-group-chat.md`). Surveys Marinara HUD/Tracker Panel, NovelAI's value panel, Doom's Enhancement Suite, BetterSimTracker and SillyTavern regex/database frontends; §8–§10 record the decisions |
| [proposals/rp-scene-gallery.md](proposals/rp-scene-gallery.md) | **Implemented 2026-12-01**: the new-scene entry is a card picker → detail → start, with assistant cards and the workshop's `rp/` stories in one list and three presentations (a wall of tiles, a swipeable card stack, and a shelf whose covers are painted from each card's own stage, added 2026-12-01); one material home (the workshop's `rp/`), every new scene bound to the workshop, a bounded engine-side story scan (`RoleplayStoryLoader.scan`) and a copy-import for stories found in other permanent workspaces (`importStory`, a copy and never a reference), and the card editor's export writing into the workshop only; the home Scenes row shows the first four scenes' palettes as spines from the already-loaded rows. Supersedes `NewSceneDialog`'s source switch and folder browser; amends `rp-authoring-assistant.md` and `rp-agent-studio.md`; no schema change |
| [proposals/rp-branching.md](proposals/rp-branching.md) | **Implemented 2026-12-01**: role-play scene rewind is no longer blocked by the shared workshop (a scene with the explicit empty tool list cannot touch files); scenes can be forked into a new independent conversation (active branch, frozen persona, scene/state, model and pinned instructions copied; consent/budget/summary not); the status page gains a per-turn snapshot timeline with prev/next, changed-field highlight and jump-to-turn. No schema change |
| [proposals/rp-input-marks.md](proposals/rp-input-marks.md) | **Implemented 2026-12-01**: in a role-play scene the composer stays plain text by default; selecting a span reveals 台词/动作/剧情/清除 chips that wrap it in `「」`/`（）`/`【导演：…】` (a format toggle: undoable, editable, deletable), and a fixed `PLAYER_INPUT_CONVENTIONS` block in the scene projection tells the narrator how to read marked and unmarked player input -- so "the user did not distinguish" is stated, not guessed. No schema, no request, no capability; the marks are ordinary text in the stored row |
| [proposals/ux-gap-vs-mature-products.md](proposals/ux-gap-vs-mature-products.md) | **Analysis 2026-12-02; its six P0 items were implemented the same day (unreleased), P1/P2 remain proposals except P2-3 (archive, 2026-12-06)**: a UX benchmark for the user's three pain areas — navigation/history, in-chat operations, and settings comprehensibility — against mature chatbot products (ChatGPT, Claude, Gemini, DeepSeek, Kimi, 豆包) and RP products (SillyTavern, Character.AI, JanitorAI, Chub.ai, SpicyChat, 星野, 猫箱), grounded in a code audit of 0.51.2. The P0 items that landed are: a long-press message action sheet; copy completeness (user messages, select-text mode, in-app feedback; fenced code blocks already carried the renderer's own copy control); a visible "Answer again" button and one-tap edit of the latest question; time headings plus a row long-press sheet and a bottom bulk bar on home; settings deep links and search hits that jump to a block; and a continuous-session memory line above the composer. Six P1 items remain (delete undo, branch list, search results, per-conversation usage, settings grouping, terms/onboarding), nine P2 items, a "do not copy" list, and the four product decisions that block them (delete undo model, price display, assistant-reply editing, model-picker placement). No capability, permission or schema change |
| [proposals/conversation-archive.md](proposals/conversation-archive.md) | **Implemented 2026-12-06 (schema v37)**: archive as a recoverable list state rather than a softer delete. `conversations.archivedAt` (nullable timestamp) moves a conversation out of the home list without touching its messages, workspace, rollback snapshots, grants or schedule; `pinned` is cleared and `updatedAt` is left alone, so Restore returns the row to its old place. The home list splits its one observed flow (workspace hubs, the sweep and backups still see every row); each list searches in SQL before its limit; a footer door appears once the archive is non-empty, opening a window with its own search and open/restore/delete per row; bulk selection offers Archive beside Delete. Not a `deletedAt`, no retention sweep, no auto-restore on open, and delete stays confirmed and irreversible |
| [proposals/scheduled-runs.md](proposals/scheduled-runs.md) | **P0 implemented 2026-12-03**: a conversation can run itself at a chosen local time (daily or on selected weekdays). The schedule is the pre-authorization Q3 asks for: no approval can be answered, so an Ask call is refused and the run is reported failed; SSH, `download_url` and `web_fetch_local` cannot be in a task at all; the conversation's own assistant/model/tools are the capability (no copy, no widening); one WorkManager occurrence, one foreground worker, no automatic retry, no catch-up beyond once; a run whose process died is reported once, not replayed. Data: `scheduled_tasks` (schema v36, FK cascade). UI: chat menu「定时运行…」and Settings → 14 / 定时任务 |
| [proposals/rp-pages.md](proposals/rp-pages.md) | **Discussion notes 2026-12-07; NOT a proposal, code unchanged, the direction was judged wrong and the requirement is being re-examined**: records the chain that started from "more surfaces after the one-request group chat" and grew into a general page system (two page families — rendering vs content; a typed `PageDocument` overlay on the canonical reply; a multi-stage turn with a page plan; a per-page max-idle floor), plus the objections that stopped it (mechanism looking for a requirement, "should this page update" is an unverifiable decision, a second content model's cost), the previously evaluated and rejected alternatives (structured submit tool, JSON mode, per-character agents, async pages), and the questions to answer before any design (experience target, primary medium, who triggers an update, empty/stopped-page behaviour, failure boundary) |
| [proposals/comfyui-backend.md](proposals/comfyui-backend.md) | **Implemented 2026-12-07 (images; video not taken)**: a real ComfyUI adapter instead of dressing it as a DashScope endpoint (that shim exists and works — `local-diffusion/scripts/comfy_bridge.py`). The distinction that matters is *fixed-schema vendor API vs workflow runner*, not cloud vs local, so the tool is **`comfy_image`** (address may be a local ComfyUI or a hosted one), a **sibling** of `generate_image` with `paid = false`, absent until configured (the `web_search`/`web_search_local` precedent), **no first-call consent**, **no video**. **Recipes** are ComfyUI API-format workflows plus a thin binding layer (prompt/negative/size/seed/reference image), validated per class against `/object_info` before submit; a recipe has two entrances and one execution path — the user imports one (any node), or **the model drafts one** that must be built only from the allowlisted core nodes and is enabled by the user's tap (§4.1), because a graph is code running on the host with the host's privileges. §4.2 records the missing feedback loop: `ToolResult` is text-only, so the agent cannot see the image it made; giving it eyes (a wire-only user message carrying an image part) is the prerequisite for "iterate on what it sees" and is called out as its own decision. §9 measures the server queue (three concurrent submits serialized at 20.7/28.2/35.6 s, `number`/`front` priority exists and must not be used), §6 phases S1 (recipes in the bridge, no app change) → S2 (native client) → S2.5 (model-drafted recipes) → S3 (img2img/progress) |
| [proposals/rp-builtin-examples.md](proposals/rp-builtin-examples.md) | **Implemented 2026-12-07 (unreleased)**: nine shipped role-play example stories (card + scene pairs) as engine constants, shown as the scene picker's third section. They are not files: not deletable, no write path for the model, no install step. **Start scene** freezes a copy into the conversation (editable), **Copy to workshop** writes an ordinary `rp/<slug>/` story through `WorkspaceTransfer`, and `rp_format(example=<slug>)` is the model's only read. `BuiltinStoriesTest` validates every fixture and fails when a stage axis, status kind or opening kind has no example. No schema, tool or capability change |
| [proposals/rp-card-images.md](proposals/rp-card-images.md) | **Implemented 2026-12-08 (unreleased)**: a role-play card gains an optional portrait (`avatar`) and a gallery (`gallery`, up to 9) as workspace-relative image paths. The card editor imports pictures through the system picker into the workshop's `rp/cards/<slug>/` with the ordinary `WorkspaceTransfer` rules (header-sniffed type, 16 MiB, quota, atomic replace); the picker, the scene-picker covers/detail and the scene-page header draw them, and the portrait + gallery open in the existing full-screen viewer. Display-only: `RoleplayPrompt` never renders the fields, the scene snapshot freezes the paths with the card, no schema or capability change; a story copied between workspaces carries its pictures into the copy's `assets/` and rewrites the card paths |
| [proposals/moments.md](proposals/moments.md) | **Implemented 2026-12-07 (unreleased)**: the two-page Moments (朋友圈) shape — the agent writes this turn's posts to `moments/<slug>.json` with the file tools, the host-attached, non-mutating workshop helper `post_moments` validates it (workshop only, and only with a write tool) and returns a compact manifest, the chat shows one card, and a separate page scans the folder and draws text / photo grid / link cards from workspace images only (photos keep their own aspect ratio; a post and each comment can name their own avatar image). No schema, no second turn loop; the richer kinds (quote/poll/article; an article places pictures inline between its paragraphs, plus an optional lead gallery, with no count cap) and generated likes/reposts/views counts are content only, with no vote/like/reply controls; the demo script has a `moments` case |
| [proposals/git-tools.md](proposals/git-tools.md) | **Deferred 2026-12-08, not implemented**: what git tools would cost, and why the requirement is covered for now by `download_url` plus `extract_archive` (zip unpacking). clone/pull belongs to the `download_url` class — a model-named URL, an app-proxied fetch, a workspace write — while push is a class above SSH: a long-lived credential (the SSH design deliberately holds none), an irreversible publication that can trigger CI in the target repository, and the app's only authenticated persistent exfiltration channel. Records the `.git` conflict with per-turn checkpoints, zip export and the workspace quota, the JGit-on-Android questions, the single-SSRF requirement (JGit has its own HTTP stack), the subdirectory-and-not-the-root rule, ff-only/dirty-refusal semantics, why the remote must be app-recorded rather than read from the agent-writable `.git/config`, and the staged v1→v3 plan (no git; real git; user-gesture push) |
| [proposals/app-skins.md](proposals/app-skins.md) | **Implemented 2026-12-08 (unreleased)**: three built-in app skins that are whole worlds — Workbench (default, equals the pre-skin literals and the original Warm × Ember pairing), Manuscript (deep parchment page, serif reading face, round corners, airy rhythm, paper grain) and Instrument (a blue-black night panel in both schemes, indigo signal, flat 0–4dp corners, tight rhythm, hard hairlines, scanlines; home brightness 240/228/15.8 — three rooms, not one room re-lit). A skin's colour is chosen, never invented: `WorkbenchIdentity` pairs only existing `SurfaceFamily` × `ThemePalette` combinations already covered by `PaletteContrastTest`, and applying it writes the palette and surface keys alongside the skin key, the two rows staying live as the within-world fine-tune (the earlier "colour never enters a skin" call was overridden by the owner's theme-store requirement, recorded in §0.1). Deep-ground families exist because two new ink slots made them machine-checkable: the light scheme's old "label buttons with the page" assumption failed at 3.9:1 on parchment, so families now carry `lightButtonInk`/`lightContainerInk`, with the paper families keeping the page value (zero movement). `Layout.Space` became a composable read; chrome corner literals were tokenized; scene pages keep their own stage shapes. Refused: HTML/WebView skins, agent-authored skins, per-conversation skins, inventing colours. Verified by `WorkbenchSkinTest`, `PaletteContrastTest` (now 5 families × 4 palettes × 2 schemes) and the proof-driven `tools/verify-skins.ps1` — fingerprint-verified taps, per-skin ground pixels, window override asserted by pixel size, dark mode and its restore by shot brightness. **Re-reviewed the same day: the owner judged the three skins "just recolouring"**; the skin axes are kept as within-world fine-tune and the next step is the composition + icon-language axis in `app-composition.md` |
| [proposals/app-composition.md](proposals/app-composition.md) | **Direction decided 2026-12-08; the Page world's P0 prototype landed the same day (unreleased)**: why the three skins necessarily read as recolouring — `LocalWorkbenchSkin` is read by no app composable for composition, the type scale is frozen (face-only), the icons are ~60 stock Material glyphs, so only hue/radius/rhythm/face move — and what a "world" must be instead: composition + type scale + icon language + surface grammar + colour (colour still chosen, never invented). The Page world is now a fourth skin: `WorkbenchComposition` + `LocalWorkbenchComposition`, a paper rhythm/corner/hairline set, a full serif type scale, a 21-slot `WorkbenchIconSet` with an engraved 24dp/1.15 Page drawing and Material fallback, and arrangement swaps in the home (masthead + double rule + service line + ruled search, no FAB) and the chat (document header, blockquote user turn, footnoted actions, writing-line composer, text send). Behaviour, state, callbacks, requests, capability and schema are untouched; scene stages still win. Verified on the Xiaomi pad at its native window, at 1080×2400, 1800×1800 and 2560×1800, in dark mode and at 1.3 font scale — screenshots under `build/page-proto/` (not committed). The polish batches then reached every shared surface through world-aware wrappers whose signatures mirror Material's (`BenchScreenHeader`, `BenchAlertDialog`, `BenchOutlinedTextField`, `BenchFilterChip`, `BenchSwitch`, `WideDialog`): secondary screens get a masthead header, dialogs become square hairline sheets, fields become ruled writing lines, chips and switches become printed tags and slots — each screen switching by one import alias, 78+61+95+4 call sites unchanged, and the workbench branch still delegating to the Material component unchanged. `verify-skins.ps1` now covers four skins (Page's chip fingerprint 133px, Page ground asserted as the Warm paper, with a tap-proof fix for the 133-vs-135 near-collision) and passes native/phone/square/dark. Remaining: the scene-composer mark-chip coexistence check, and the per-screen sweep of stock Material icons inside tool rows and menus. B Console prototype has landed on the Instrument skin (a status bar, CH header, mono scale and hard rules); C Feed is refused as a product-personality change, C Codex is the next candidate with a non-duplication spec in §10 |
| [proposals/developer-log-channel.md](proposals/developer-log-channel.md) | **设计草案 2026-12-09，未实现**：给开发者（不是普通用户、不是助手工具）一条默认关闭、只在前台运行的出站诊断通道——打开 App 时把 `app.log` 的增量补传到用户自己配置的上传服务器；App 开着时服务器可排队请求 `flush`/`full`，手机在下一次前台 check-in 时领取并上传；App 一进后台或被杀就完全停止（无 WorkManager、无服务、无监听端口、无通知）。记录两个开关、token 鉴权、增量游标与轮转缺口、`/diag/*` 端点与 `tools/dev-server.py` 扩展、失败语义，以及实现时必须同步改写的 "no automatic upload" 承诺 |
| [proposals/desktop-host.md](proposals/desktop-host.md) | **提案 2026-12-12，未实现；产品决策已做出（owner：桌面端与 Android 同构）**：Windows/Linux 的桌面宿主用共享 Compose Multiplatform UI，数据独立、从手机加密备份导入，macOS 只做构建目标。记录前置代价（须先把 Android 的 Compose/M3 栈升到 CMP 1.13 基线：Compose 1.13.0 / Material3 1.5.0 stable / compileSdk 37.1）、终态模块图与 `:core:host` 接口、桌面 v1 与 Android 的能力差异（WebView 渲染、JS 沙箱、语音、定时等 v1 缺席且 fail-closed 披露）、M0a→M6 阶段与 26–34 人周估算、风险与待决问题；桌面不获得全盘访问、不新增授权例外 |

The role-play proposal (`proposals/roleplay.md`) was implemented on 2026-11-25
(single character, single scene; no multi-character turns or world books);
external card import followed on 2026-11-26 (PNG/JSON/CHARX, mapped text fields
only — see `proposals/rp-formatting.md` §9). Current behaviour is described in
[06-agent-loop-ui.md](06-agent-loop-ui.md) and
[04-data-persistence.md](04-data-persistence.md). The in-turn message proposal
was implemented the same day (queue and insert-before-next-call, schema v26);
its current behaviour is in [06-agent-loop-ui.md](06-agent-loop-ui.md) and
[07-gotchas.md](07-gotchas.md) A29. The RP authoring proposal has been decided:
Phase 0 — the frozen scene persona (`conversations.rpSnapshotJson`) and the
`rp_format` / `rp_validate` authoring helpers — is implemented (schema v27),
and Phase 1, creating scenes from a workspace folder, is implemented as well.
That manual source switch and folder browser were replaced on 2026-12-01 by the
card wall in `proposals/rp-scene-gallery.md`: new scenes always bind the
workshop's `rp/` and old stories are imported as copies.
The RP scene rehearsal (`rp-rehearsal-subagent.md`) landed on 2026-12-01: the
workshop's `rp_rehearse` runs a bounded player subagent against the real scene
projection, and it is the first landing of the Q4 subagent shape (one, serial,
non-recursive). The general read-only research subagent in `subagent.md` and
the multi-actor cast run are still not implemented. The conversation-reference
proposal's **P1** (the workshop sheet plus `read_conversation`, schema v34) also
landed on 2026-12-01; its P0b copy route and P2 cross-conversation entry remain
unimplemented.
The user-configured sync proposal still waits on a product decision; it records
its own open questions and suggested order. The RP workshop proposal's P0
(the built-in workshop workspace, the scene-proposal card and the tap-to-create
path) landed on 2026-11-27; its later phases are not implemented. The
configuration-workshop proposal's P0 (the
second built-in workspace, its six read/draft helpers and the editor handoffs)
landed the same day. Both were superseded the same day: the workshop-merge
proposal replaced the two with one built-in workshop (schema v29), and is kept
as the decision record in `docs/proposals/workshop-merge.md`; assistant
deletion and proposal-card persistence remain unimplemented. The saved-prompt
read/draft access landed on 2026-11-27
(`prompt-library.md`), amending the configuration-workshop proposal's §9 rule
that the library stays model-invisible.

## Conventions used here

- **Citations** are `relative/path.kt:LINE` from the repository root, and point
  at the code that decides the behaviour — not at a doc comment that describes
  it. Where a comment and the code disagree, the doc says so explicitly, because
  in this tree the comment is treated as the bug.
- **“Verified”** means the claim was checked against the source file at the
  cited line. Nothing here is inferred from a name, a test title, or an earlier
  doc.
- **Line numbers are the weakest part of every citation.** When a citation
  points at a file it is reliable; when it points at a line, read it as “near
  here, as of the last pass”. Where a number would be fragile, the docs name a
  searchable marker instead (`MIGRATION_n_m`, `REFUSED_MARKER`,
  `DECLINED_MARKER`, `ToolPolicy.Ask`, `demoEnabled()`).
- Wording follows the repository's house style: say *why*, and name the failure
  that the code prevents when there is one.

## The state of the test suite

Measured by running it, not by counting files:

```powershell
$env:JAVA_HOME = 'C:\android-toolchain\jdk17'
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest `
  :core:data:testDebugUnitTest :core:db:test :core:engine:test `
  :core:ai:test :core:files:test :core:documents:test :core:common:test `
  --console=plain --rerun-tasks
```

Latest full run (2026-11-03, before the desktop host was removed; the full
`--rerun-tasks` list from `AGENTS.md`):

```
BUILD SUCCESSFUL, 793 tests in 118 suites, 0 failures, 4 skipped
warnings 0, errors 0
```

`tools/ci.ps1` runs this list (plus `setup-machine.ps1`) and fails on any
compiler warning, so a CI host has one command to call instead of a copied
argument list.

The skips are external-credential live tests: `DeepSeekWebLiveTest`,
`EngineLiveTest`, `SshLiveProbeTest` and `QwenTokenPlanLiveTest`. Suite by suite:

| Module | Suites | Tests |
| --- | --- | --- |
| `:core:ai` | 41 | 327 (3 skipped) |
| `:core:files` | 9 | 84 |
| `:core:documents` | 2 | 18 |
| `:app` | 36 | 243 |
| `:core:common` | 2 | 16 |
| `:core:db` | 9 | 34 |
| `:core:engine` | 2 | 13 (1 skipped) |
| `:core:data` | 3 | 19 |

The totals above are the historical run and include the removed `:desktopApp`
module's 14 suites and 39 tests; the surviving modules are 754 tests in 104
suites. The total grows with every fix that lands with a test; treat it as a
baseline to re-measure rather than a fact to quote. The command above is the
authority.

### Device-only suites

These are not in the JVM total because they need an emulator or a phone:

| Suite | Why it needs a device |
| --- | --- |
| `app/src/androidTest/…/TurnNotificationsTest` | Notification channels and service behaviour |
| `app/src/androidTest/…/bench/SessionLogReadBenchmark` | Session-log read time on ARM64 |
| `app/src/androidTest/…/bench/JavaScriptSandboxProbe` | Whether the platform JavaScript sandbox exists and what it withholds |
| `app/src/androidTest/…/web/WebToolProvidersTest` | Web keys are independent of the chat provider |
| `app/src/androidTest/…/web/RealProviderProbeTest` | One real `GET /models` when a key is stored; no-op otherwise |
| `app/src/androidTest/…/EngineAndroidLiveTest` | One real engine completion; skips without a key |
| `app/src/androidTest/…/ui/chat/ImagePreprocessorTest` | Android `Bitmap` decode/downscale/WebP pipeline |
| `app/src/androidTest/…/ui/chat/CameraCaptureTest` | The camera's FileProvider write/read round trip and stale-capture sweep |
| `app/src/androidTest/…/ui/chat/ConversationShareTest` | The share provider reads back the Markdown handed to the chooser |
| `app/src/androidTest/…/ui/chat/PdfVisionRenderTest` | PDFBox rasterizes a page to a bounded JPEG |
| `app/src/androidTest/…/ui/chat/PdfVisionToolTest` | An image-only PDF is rendered, sent as one image part to a fake provider, and its text is returned |
| `core/data/src/androidTest/…/DocumentCodecAndroidTest` | DOCX/XLSX zip and DOM path on Android's parser |
| `app/src/androidTest/…/ui/documents/AndroidPdfBackendTest` | PDFBox-Android text extraction and platform PDF creation |
| `app/src/androidTest/…/ui/documents/LegacyPoiProbeTest` | POI BIFF8 round trip, legacy adapter, DOC-write refusal |
| `app/src/androidTest/…/ui/chat/VoiceRecorderTest` | Microphone permission and the in-memory WAV container |
| `app/src/androidTest/…/ui/chat/audio/AudioRewriteAndroidTest` | The audio tools against the real platform codecs: probe, silence map, and MP4/M4A and OGG/Opus stream copies, with the applied-boundary error |
| `app/src/androidTest/…/ui/chat/audio/OfflineAsrDeviceTest` | The offline pack end to end: import + hash verification, the engine opening from a downloaded pack, and a real recording transcribed by the tool. Skips unless built with `-PofflineAsrAssets=<dir>` (the pack zip and a recording are not committed) |
| `app/src/androidTest/…/sandbox/SandboxRuntimeTest` | JS arithmetic, absent network APIs and runaway timeout |
| `core/data/src/androidTest/…/db/MigrationTest` | Room migrations against real SQLite |
| `core/data/src/androidTest/…/WorkspaceLifecycleTest` | Temporary/permanent workspace lifetime and promotion |
| `core/data/src/androidTest/…/db/ConversationLookupTest` | `id` / `workspaceId` lookup distinction |
| `core/data/src/androidTest/…/provider/WorkspaceDocumentsProviderTest` | DocumentsProvider folder ids and refusal rules |
| `core/data/src/androidTest/…/ProviderProfileTest` | Conversation provider copy and key-slot rules |
| `core/data/src/androidTest/…/ConversationSearchTest` | Message/title search, ordering, literal `%` |

Run them with `:app:connectedDebugAndroidTest` /
`:core:data:connectedDebugAndroidTest`, or `adb shell am instrument`. Counts
depend on which opt-in live tests are enabled.

## Which files own which behaviour

The shortest path from a symptom to the code that decides it. Paths are from the
repository root; `…/` stands for `src/main/kotlin/com/inhuman/`.

| Symptom, or thing you want to change | Go to |
| --- | --- |
| Work out a rough plan at all | [`01-overview.md`](01-overview.md), then [`07-gotchas.md`](07-gotchas.md) |
| Startup, dependency wiring, navigation, Back, ViewModel keys | `app/src/main/kotlin/com/inhuman/MainActivity.kt` |
| Streaming, tool loop, approval, cancellation, regenerate, context gauge, compaction | `app/…/ui/chat/ChatViewModel.kt` |
| Visible chat layout, bubbles, composer, tool rows, dialogs | `app/…/ui/chat/ChatScreen.kt` |
| Incremental Markdown, delta channel, unclosed fences | `app/…/ui/chat/MarkdownText.kt`, `DeltaCursor.kt`, `MarkdownFence.kt` |
| Context ring, three cases, compaction projection | `app/…/ui/chat/ContextUsage.kt`, `ContextGauge.kt`, `ContextCompaction.kt` |
| Workspace `AGENTS.md` pinned per conversation; reload and its cache cost | `app/…/ui/chat/WorkspaceInstructions.kt`, [`03-ai-provider.md`](03-ai-provider.md), [`06-agent-loop-ui.md`](06-agent-loop-ui.md) |
| The wire-only time hint on user messages; mode and gap threshold | `app/…/ui/chat/TimeHints.kt`, `ChatViewModel.buildWireHistory`, [`06-agent-loop-ui.md`](06-agent-loop-ui.md) |
| Assistants, tool picker, prompt import (device file or workspace file) | `app/…/ui/agents/AgentsScreen.kt`, `AgentsViewModel.kt`, `PromptImport.kt`, `PromptImportDialogs.kt` |
| Which assistant a new conversation starts with; the startup landing | `app/…/ui/NewConversation.kt`, `ConversationsViewModel.startNewConversation`, `MainActivity.startupConversation`, `SettingsScreen.kt` (13 / Startup), `AgentRepository.setDefault` |
| Workspaces, lifetime, promotion, absolute path | `app/…/ui/workspaces/`, `core/db/…/ConversationRepository.kt` |
| Conversation list, pinning, archive/restore, delete confirmation, live reply state | `app/…/ui/ConversationsScreen.kt`, `ConversationsViewModel.kt`, `ConversationArchive.kt`, `ArchiveScreen.kt`, `ConversationSignal.kt` |
| Browsing, import, export, preview | `app/…/ui/files/FilesScreen.kt`, `FilesViewModel.kt` |
| URL download (user-initiated); SSRF, redirect and file-name rules | `app/…/ui/files/UrlDownloader.kt`, shared rules in `core/ai/…/tools/DownloadUrl.kt` |
| Agent URL download (`download_url`): tool, limits, consent | `core/ai/…/tools/DownloadTool.kt`, `ToolCatalog.kt`, `ChatViewModel.gateEngineCall` |
| Agent URL download: the Android fetch and the workspace sink | `app/…/download/HttpDownloadFetcher.kt`, `WorkspaceDownloadSink.kt` |
| Provider list/editor, web backends and keys | `app/…/ui/settings/SettingsScreen.kt`, `app/…/ui/chat/SettingsViewModel.kt`, `app/…/web/WebToolProviders.kt` |
| Media tool backends, per-tool provider/model or separate API | `app/…/ui/chat/MediaTools.kt`, `app/…/ui/settings/MediaToolDialog.kt` |
| Usage totals, paid-call counting, day buckets | `app/…/ui/settings/UsageReport.kt`, `UsageSection.kt`, `:core:db` `MessageDao.usageRows()` |
| Conversation Markdown; workspace zip; honest failed-export reporting | `app/…/ui/chat/ConversationMarkdown.kt`, `core/files/…/WorkspaceZip.kt` |
| Agent archive unpacking (`extract_archive`): destination/root rules, zip-only, all-or-nothing, and the unzip loop shared with the user's workspace import | `core/files/…/tools/ArchiveTools.kt`, `core/files/…/WorkspaceArchive.kt` |
| `web_search` / `web_fetch` backends | `core/ai/…/provider/deepseek/DeepSeekSearchApi.kt`, `provider/exa/ExaSearchApi.kt`, `tools/WebFetchTool.kt` |
| Local (free, keyless) web tools: DDG/Bing result pages, https fetch + jsoup extraction, WebView render, shared SSRF guard, per-conversation consent | `core/ai/…/provider/local/`, `core/ai/…/tools/GuardedHttp.kt`, `HtmlText.kt`, `app/…/web/LocalWebProviders.kt`, `WebViewPageRenderer.kt`, `ChatViewModel.gateEngineCall`, `conversations.localFetchAllowed` (schema v30) |
| Anything a model can call; `mutates`; approval policy | `core/ai/…/Tool.kt` |
| The local audio tools: duration/format, silence map, cutting a recording without re-encoding, and the optional on-device transcript | `app/…/ui/chat/audio/` (`AudioPlan`, `SilenceMap`, `WavSplice`, `AudioProbe`, `AudioDecode`, `AudioLevels`, `AsrPcm`, `AudioRewriter`, `AudioTools`, `OfflineAsr`, `OfflinePack`, `TranscriptLines`, `SegmentSlicer`, `AudioTranscriptTool`; engine adapter in `app/src/sherpa/`), [`docs/proposals/audio-editing.md`](proposals/audio-editing.md) |
| Which tools exist; the static catalogue | `core/ai/…/tools/ToolCatalog.kt` |
| Role-play card, scene, codec and limits | `core/engine/…/roleplay/Roleplay.kt` |
| Role-play system prompt, rules, story-brief prompt, start line | `core/engine/…/roleplay/RoleplayPrompt.kt` |
| Role-play card editor; new-scene card wall and detail (assistant cards plus the workshop's `rp/` stories; bounded scan, copy-import, model picker); scene settings; card export into the workshop | `app/…/ui/agents/RoleplayCardEditor.kt`, `app/…/ui/SceneGallery.kt`, `app/…/ui/ScenePicker.kt`, `core/engine/…/roleplay/RoleplayStory.kt`, `app/…/ui/chat/ChatScreen.kt`, `app/…/ui/chat/ChatViewModel.kt`, `app/…/ui/ConversationsViewModel.kt`, `app/…/ui/agents/AgentsViewModel.kt` |
| Role-play persona snapshot; authoring format, story-folder loader and validator tools | `core/engine/…/roleplay/Roleplay.kt` (`RoleplaySnapshot`, card `name`), `RoleplaySpec.kt`, `RoleplayValidation.kt`, `RoleplayStory.kt`, `RoleplayTools.kt`; `conversations.rpSnapshotJson`; `app/…/ui/chat/WorkshopToolsPlan.kt`, `ChatViewModel.pinRoleplaySnapshot` |
| The built-in workshop: entry/hub, kind, helper union, context block, app-owned guards | `app/…/ui/ConversationsScreen.kt`, `ConversationsViewModel.kt`, `app/…/ui/workspaces/`, `app/…/ui/chat/WorkshopToolsPlan.kt`, `WorkshopPrompt.kt`, `ConfigTools.kt`, `ConfigProposals.kt`, `ChatViewModel.buildTools`, `core/db/…/ConversationRepository.kt`, `core/db/…/db/Entities.kt` (`WorkspaceKinds`), `InhumanDatabase.kt` (`MIGRATION_28_29`) |
| The workshop's rehearsals: budget, the player subagent's caps, the character projection | `app/…/ui/chat/TrialRunTool.kt`, `RoleplayRehearsalTool.kt`, `ChatViewModel.gateEngineCall` / `spendTrialBudget`, `core/engine/…/roleplay/RoleplayPrompt.kt`, `docs/07-gotchas.md` A37/A44 |
| The workshop's shared-conversation read: share list, sheet, turn windows, exclusions | `core/db/…/db/SharedConversations.kt`, `workspaces.readableConversationsJson` (schema v34), `ConversationRepository.sharedConversations` / `setSharedConversations`, `app/…/ui/chat/ReadConversationTool.kt`, `SharedConversationText.kt`, `SharedConversationsUi.kt`, `ChatViewModel.openSharedConversationPicker` / `saveSharedConversations`, `ChatScreen.kt` (sheet), `docs/07-gotchas.md` A45 |
| A conversation's timed run: schedule math, queue, worker, unattended refusal, dialog, settings list | `app/…/schedule/` (`TaskSchedule`, `ScheduledTasks`, `ScheduledTaskWorker`, `ScheduledNotifications`, `ScheduledTaskUi`), `app/…/ui/chat/ChatWiring.kt` (`chatViewModel`), `ChatViewModel.runScheduledTurn` / `saveScheduledTask`, `ChatScreen.kt` (`ScheduledTaskDialog`), `app/…/ui/settings/ScheduledRunsSection.kt`, `scheduled_tasks` (schema v36), `docs/proposals/scheduled-runs.md` |
| Messages written while a turn runs: queue, insertion, turn roots | `app/…/ui/chat/TurnQueue.kt`, `app/…/ui/chat/ChatViewModel.kt`, `app/…/ui/chat/ChatScreen.kt`; `core/engine/…/ChatEngine.kt` (`EngineTurn.beforeRound`) |
| File tools' behaviour | `core/files/…/tools/FileTools.kt` |
| Quotas and guarded reads/writes/lists | `core/files/…/WorkspaceTool.kt`, `WorkspaceLimits.kt` |
| A path becoming a `File`; confinement | `core/files/…/SessionWorkspace.kt` |
| Copying a file between workspaces | `core/files/…/WorkspaceCopy.kt` |
| The share sheet target (one item, copied now) | `app/…/ui/files/SharedContent.kt`, `app/…/MainActivity.kt` |
| Saved system prompts (the library), including the workshop's read/draft helpers and the proposal card's tap-gated save | `core/db/…/SavedPromptEntity.kt`, `SavedPromptRepository.kt`, `app/…/ui/agents/AgentsScreen.kt`, `app/…/ui/chat/ConfigTools.kt` (`app_list_prompts` / `app_read_prompt` / `app_propose_prompt`), `ConfigProposals.kt` (`PromptProposal`), `ChatViewModel.saveProposedPrompt`, `ChatScreen.kt` (`PromptProposalCard`) |
| Follow-up suggestions (`suggest_replies`) | `app/…/ui/chat/Advice.kt`, `SuggestRepliesTool.kt`, `ChatViewModel.kt`, `ChatScreen.kt` |
| The backup reminder | `app/…/ui/backup/BackupReminder.kt`, `MainActivity.kt`, `ui/settings/SettingsScreen.kt` |
| LaTeX rendering (rewrite + transformer) | `app/…/ui/chat/LatexMarkdown.kt`, `MathImageTransformer.kt` |
| OpenAI Responses (typed items, reasoning state) | `core/ai/…/provider/openai/`, `messages.providerState` |
| Thinking / thought signature replay | `core/db/…/MessageEntity.kt`, `ToolCallsColumn.kt`; `core/ai/provider/anthropic/AnthropicMessages.kt`, `gemini/GeminiMessages.kt` |
| Third-party licences and font notices | `app/src/main/assets/THIRD-PARTY-NOTICES.md` |
| The startup fence check; what a failure removes | `core/files/…/WorkspaceSelfCheck.kt`, `app/…/AppCapabilities.kt` |
| Resuming a turn a process death interrupted | `app/…/ui/chat/InterruptedTurn.kt`, `ChatViewModel.continueInterruptedTurn` |
| Import/export and name collisions | `core/files/…/WorkspaceTransfer.kt` |
| HTTP, SSE, decoder, model list, request shape | `core/ai/…/provider/deepseek/` |
| Provider profiles, model cache, key slots | `core/db/…/AgentRepository.kt`, `app/…/ui/chat/SettingsViewModel.kt` |
| Demo mode's script and magic words | `core/ai/…/provider/demo/DemoProvider.kt` |
| Diagnostics and the log file | `core/common/…/diag/`, `app/…/diagnostics/AppDiagnostics.kt` |
| Tables, queries, ordering, migrations | `core/db/…/db/InhumanDatabase.kt`, `Entities.kt` |
| Creating/deleting conversations, orphan sweep | `core/db/…/ConversationRepository.kt` |
| Assistants' persistence and model cache | `core/db/…/AgentRepository.kt` |
| Workspace/rollback directories | `core/db/…/DataPaths.kt` |
| API key at rest | `core/data/…/secret/SecureStore.kt` |
| What the system Files app can do | `core/data/…/provider/WorkspaceDocumentsProvider.kt` |
| Theme, type, hairlines, measure, wordmark | `core/design/…/` |

Three files carry more weight than their size suggests: `SessionWorkspace.kt`
(the confinement gate), `Tool.kt` (the `mutates` / `needsApproval` distinction)
and `ChatViewModel.kt` (where the Android agent loop lives).

## Keeping these current

These docs are part of the change, not an afterthought: a commit that alters a
behaviour described here should alter the description in the same commit. Doc
comments in this repository have been found making claims the implementation did
not honour, and [07-gotchas.md](07-gotchas.md) section C lists the ones that still
stand — which is the argument for the rule rather than an exception to it.

When a documented behaviour changes, update the document in the same commit.
When a historical decision is superseded, leave the archive alone and change the
current document instead.
