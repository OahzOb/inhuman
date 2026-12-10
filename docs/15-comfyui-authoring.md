# 15 — ComfyUI authoring: how to write prompts, negatives and recipes

This file exists because **the agent writes the prompts**. The tools carry the
short version (`comfy_image` and `comfy_recipe` descriptions); this is the long
one, including the measurements taken on the author's machine. Paste the
"Control block" section below into a workshop workspace's `AGENTS.md` if you want
the agent to carry it into every conversation.

Everything here is about **content the user asked for**. The app adds no
capability, no network path and no approval: a recipe is a graph the user runs on
their own server, and an image is a file in their own workspace.

---

## 1. Measurements on this machine (2026-12, Arc B580 12 GB, torch 2.14+xpu)

| What | Time | Note |
| --- | --- | --- |
| SDXL 1024², 30 steps | 20.5 s cold / **17.3 s warm** | first render after a model switch is slower |
| SDXL 1536², 30 steps | 25.3 s | 2.25× the pixels, +45% time |
| 1280×1920, 25 steps | 24.7 s | portrait |
| **hires-fix 1024 → 1536 (20+12 steps)** | **17.7 s** | the same cost as a single 1024 pass |
| Wan 2.2 TI2V-5B, 640×352×49 f, 20 steps | **not finished in 600 s**, one CPU core busy | video is not usable on this stack yet |

Two conclusions the numbers force:

- **Resolution is nearly free; a second pass is nearly free.** Stopping at 1024
  single-pass is a choice, not a hardware limit. Anything that renders at 1024
  should render through `hires-fix` instead.
- **fp8 does not save VRAM here.** `torch.zeros(..., dtype=float8_e4m3fn, device="xpu")`
  allocates, but arithmetic fails (`normal_kernel_xpu not implemented`), so an
  fp8 checkpoint is dequantised to bf16 at load. For a 12 GB card, GGUF is the
  only quantisation that actually reduces residency.

---

## 2. The prompt follows the checkpoint, not the app

| Checkpoint family | How to write the positive | CFG | Negative |
| --- | --- | --- | --- |
| Illustrious / NoobAI / WAI (anime) | danbooru tags + `masterpiece, best quality, amazing quality` | 4–6 | danbooru quality list (below) |
| Pony-derived | the score prefix `score_9, score_8_up, score_7_up, source_anime` **first**, then tags | 5–7 | same list |
| Photoreal SDXL | natural sentences: `35mm photo, soft window light, natural skin texture, ...` | 5–7 | short English list |
| v-prediction (`-vpred` in the name) | like its family, **but** the graph must send it through `ModelSamplingDiscrete(sampling: "v_prediction")` | as family | as family |

Tag soup on a photoreal model is a direct cause of "the faces look wrong": those
checkpoints were not trained on danbooru tags.

**Negative lists**

- anime: `worst quality, low quality, bad anatomy, bad hands, extra digits, fewer digits, watermark, signature, text, jpeg artifacts`
- photoreal: `blurry, out of focus, plastic skin, deformed limbs, extra fingers, watermark, text`

The app fills the negative slot per call: `comfy_image` takes a `negative`
argument, and when it is omitted the generic quality list is used. An empty
negative is one of the cheapest quality losses available.

---

## 3. Denoise is the whole two-pass story

| Denoise | Effect |
| --- | --- |
| 0.20–0.30 | almost a no-op; only useful to add a whisper of texture |
| **0.35–0.45** | detail pass: keeps the composition and the face, adds skin/fabric/texture |
| **0.50–0.60** | "same picture, different hand": keeps the layout, redraws the style |
| 0.70–0.85 | re-invents the picture; face and pose change |
| 1.00 | a new image from the given latent |

For "compose with a clean model, then finish with the model that does the
detail": stage 1 at denoise 1.0, stage 2 at **0.45–0.55**.

Two architectures can hand off, because the second pass re-encodes the decoded
image with **its own VAE** (`VAEDecode` → `VAEEncode(vae: stage2)`) — that is what
`refine-2stage` does. Two SDXL checkpoints do not fit in 12 GB together, so the
server swaps them between passes: correct, but expect the second pass to start
slowly.

---

## 4. The shipped templates

| id | Graph | Use |
| --- | --- | --- |
| `txt2img` | `EmptyLatentImage` → `KSampler` (28 steps, cfg 6) | the first step; **binds width/height**, so `size` works |
| `hires-fix` | same + `LatentUpscaleBy 1.5` + second `KSampler` denoise 0.45 | the default for anything worth keeping |
| `refine-2stage` | stage 1 ckpt → decode → `VAEEncode` with stage 2 ckpt → denoise 0.5 | compose clean, finish with another model |
| `inpaint-rect` | `LoadImage` + app-drawn mask → `InpaintModelConditioning` → denoise 1.0 | repaint one region; the face and background come out of the render untouched |
| `img2img-portrait` | `LoadImage` → `VAEEncode` → denoise 0.55 | keep the character, change the scene; size follows the input image |
| `upscale-2x` | `UpscaleModelLoader` → `ImageUpscaleWithModel` | enlarge without re-drawing |

A recipe needs a `SaveImage` node and a bound prompt; width/height and negative
bindings are what make the tool's arguments mean anything. A recipe with no
width/height binding makes `size` a no-op — the tool now says so in its result
instead of quietly returning another resolution.

### Per-call checkpoint

`comfy_image` takes `checkpoint` (and `checkpoint2` for a two-stage recipe), so
the model can switch base models per image without writing a recipe: the name is
checked against the server's list first, and an unknown one comes back with the
names that do exist. The loader node is rewritten in the built graph by node-id
order, which is the only ordering a recipe has.

### Masked inpaint, without a mask file

`inpaint-rect` binds a **mask** slot. The caller passes
`mask="x,y,w,h"` as fractions of the input image; the app draws a black PNG with
a white rectangle, uploads it, and `LoadImageMask` reads its red channel. The
model never authors an image of a mask, and the recipe is not a one-use file.
Measured on the author's machine: **69 s** for a 1080×1728 source at 24 steps,
repainting the lower half only.

---

## 5. Control block for a workshop `AGENTS.md`

Paste this into the workshop workspace's root `AGENTS.md` (it is workspace
content, so it reaches new conversations in that workspace):

```
## Image generation (comfy_image)

- Read the checkpoint family before writing the prompt: Illustrious/NoobAI take
  danbooru tags + "masterpiece, best quality" (cfg 4-6); Pony-derived need
  "score_9, score_8_up, score_7_up" first (cfg 5-7); photoreal SDXL takes
  natural sentences (cfg 5-7). Never mix them.
- Always pass `negative`: anime -> danbooru quality list; photoreal -> blurry,
  plastic skin, deformed limbs, watermark.
- A checkpoint whose name contains "-vpred" must run through
  ModelSamplingDiscrete(v_prediction); otherwise the output is noise.
- Prefer two passes to one: 1024 base, then a hires-fix or refine-2stage recipe
  (denoise 0.35-0.55). A single 1536 render invents detail; a second pass refines
  what is there.
- `size` only works on a recipe that binds width/height (txt2img, hires-fix,
  refine-2stage). img2img follows the input image and will say so.
- For a character to stay the same person: reuse the same `image` and keep
  denoise <= 0.5, or reuse the seed with the same recipe.
- When the user wants a sequence (same scene, new image), keep every parameter
  fixed and change one thing at a time; the result line reports recipe and seed
  so a good image can be reproduced.
```

---

## 6. What the agent must not claim

- It cannot choose a checkpoint per call: the checkpoint lives in the recipe. To
  switch models it writes a recipe (`comfy_recipe` action `save`) or the user
  edits one.
- It cannot change steps/cfg/sampler per call for the same reason. It **can**
  write a recipe that does.
- It cannot make a render faster, and a free render still waits behind someone
  else's job on the same server (the result says how many jobs it waited behind).
- It must not promise that a second pass keeps a face: below denoise ~0.4 it
  mostly does, above ~0.6 it does not.

---

## 7. Three things measured on this machine (2026-12-09, B580 12 GB)

### The Illustrious-family "oily skin" look

Same checkpoint (`wai-illustrious-v17`), same seed and prompt, two settings:

| | sampler / cfg | negative | result |
| --- | --- | --- | --- |
| A | `euler_ancestral`, `normal`, cfg 6 | `worst quality, low quality` | glossy, high-contrast, the "oily" look |
| B | `dpmpp_2m`, `karras`, cfg 4.5 | the list below | matte, flatter, crisper fabric |

The negative list that did it:

```
worst quality, low quality, shiny skin, oily skin, glossy,
specular highlights, plastic, 3d render, overexposed
```

So bf **cfg 6 -> 4.5** and **euler_ancestral/normal -> dpmpp_2m/karras** are the
two levers, and the negative is the third. A hires pass at denoise 0.4 then adds
texture instead of sheen.

### Two characters

- A plain prompt (`2girls, standing side by side, one with red hair, one with
  blue hair`) **does** draw two figures on this checkpoint, but they come out as
  near-twins: same face, same build, same pose.
- `duo-region` conditions each half of the frame with its own prompt
  (`ConditioningSetAreaPercentage` twice, then `ConditioningCombine`; both nodes
  are on the allowed list) and the two people become genuinely different --
  different age, hair, clothing, expression.
- **The seam is real**: splitting at 0.5 leaves a visible vertical line. The
  template uses width `0.62` at `x = 0` and `x = 0.38`, overlapping by 24%, and
  the line disappears.
- What it still cannot do: characters that **interact** (hugging, holding hands,
  overlapping bodies). The regions are compositionally independent, so depth and
  contact are stitched rather than reasoned about. For that, compose one
  character, then `inpaint-rect` the area where the second one goes.

### Blank frames on a cold server

The first render after a model load can come back **all black** (a 4 KB PNG);
the identical graph on a warm model returns a normal image. `ComfyRender` samples
the decoded picture and retries once when every sample is dark, so a blank frame
is never saved as the user's picture.

### Which tool for a two-person picture (measured trade-off)

Three renders, same seed and checkpoint, answering "why did the hands get cut":

| prompt style | result |
| --- | --- |
| plain `2girls`, side by side | coherent bodies and hands; the two look like the same person with different hair |
| plain `2girls`, full-body tags | full body, feet visible, hands present, believable contact -- still twin faces |
| `duo-region`, full-body tags, strength 0.85 | genuinely different people, **but each half plans its own pose**: hands ended on their heads and hair covered both faces |

So regions are a **distinctness** tool, not a composition tool. The order that
works:

1. `txt2img` with a plain two-person prompt for the scene and the pose
   (`2girls, standing, full body, hands visible, from head to toe`);
2. if the two must not look alike: a character LoRA (see the section below) or
   `inpaint-rect` on each character's region with its own description;
3. `duo-region` only when the two must be visibly different people and the pose
   is secondary -- then expect to fix hands.

## 8. LoRAs: two different things, and only one of them is training

The word covers both, which is why "I would have to train one per character" is
half true:

| kind | what it does | training needed? |
| --- | --- | --- |
| **style LoRA** | paints in a look: lineart, thick paint, watercolour, cel shading, 3D, photorealism | **none** -- download, drop in `models/loras/`, name it in a recipe |
| **character LoRA** | makes one specific person recognisable across images | yes, once per character |
| concept LoRA | a pose, an outfit, a camera angle | none |

For "more styles", nothing is trained: five to ten style LoRAs give more variety
than ten checkpoints, and 2-3 can stack (strength 0.6-0.8 each) in one recipe.
For "this exact character every time", the cheap alternatives to training are the
same seed plus the same prompt with `refine-2stage`/`inpaint-rect` on top, or a
reference-conditioning model (FLUX.2 klein / Qwen-Image), which is also
downloaded rather than trained.

A recipe adds one with a `LoraLoader` between the checkpoint and the sampler:

```json
"12": {"class_type": "LoraLoader", "inputs": {
  "model": ["1", 0], "clip": ["1", 1],
  "lora_name": "style-lineart-v1.safetensors",
  "strength_model": 0.75, "strength_clip": 0.75}},
```

then every node that used `["1", 0]` as its model uses `["12", 0]`, and
`["1", 1]` as its text encoder becomes `["12", 1]`. `LoraLoader` is on the
allowed list, so `comfy_recipe` can write it.

### Which LoRAs actually work here (measured 2026-12-09)

Five SDXL LoRAs were installed and validated (they load, the server lists them):
`watercolor-sdxl`, `pixel-art-xl`, `lineart-manga-sdxl`, `offset-detail-sdxl`,
`lcm-lora-sdxl`. On `wai-illustrious-v17`:

- `watercolor-sdxl` at 1.0 -- **no visible change** from the base render.
- `pixel-art-xl` at 1.2 and again at 2.0 -- still an ordinary anime illustration,
  not pixel art.

Cause: they are trained on **SDXL base 1.0**, and Illustrious/WAI is an anime
finetune with a different aesthetic. A LoRA has to belong to the same family as
the checkpoint: SDXL-base LoRA with SDXL-base checkpoint, Illustrious LoRA with
Illustrious, Pony with Pony. Nothing is wrong with the files -- they are simply
addressing a different model.

**What works without any LoRA**: style *tags*, because the danbooru-derived
checkpoints were trained on them. One render with

```
masterpiece, best quality, monochrome, greyscale, lineart, sketch,
traditional media, 1girl, solo, upper body, cafe interior, window light
```

produced a clean monochrome ink drawing from the same seed that otherwise gives
a full-colour illustration. A working vocabulary for these checkpoints:

| look | tags |
| --- | --- |
| lineart / ink | `monochrome, greyscale, lineart, sketch, traditional media, ink` |
| watercolour | `watercolor (medium), traditional media, painterly` |
| pixel | `pixel art, dithering, 8-bit` |
| cel / flat | `cel shading, flat color` |
| retro anime | `retro artstyle, 1990s (style), film grain` |
| painted | `impasto, painterly, oil painting (medium)` |

So: for a new *look*, start with tags and the matte settings; reach for a LoRA
only when the tag vocabulary runs out -- and then download one trained on the
checkpoint family actually in use, not on SDXL base.

## 9. Non-blocking renders, and where progress actually lives

**A tool call is atomic.** The engine has no per-tool progress channel: a tool
returns one result when it is done. So `comfy_image` waits for the image and
reports the queue it waited behind *afterwards*; the live progress bar exists only
in the manual render dialog (`ComfyRenderDialog` passes `onProgress`). Showing live
progress inside a tool call would need a new hook on the `Tool` contract plus a
state slot in the chat UI -- it is an engine change, not a ComfyUI one.

**Long renders can run in the background.** `comfy_image` takes `wait`:

```
comfy_image(recipe="hires-fix", prompt="…", wait=false)
→ Submitted job 0f3c… (queued at position 1, recipe hires-fix, seed 812)
```

Nothing is saved at that point. The prompt id is the handle for
`comfy_job`:

| action | what it does |
| --- | --- |
| `list` | the server's queue right now (running + pending ids) |
| `status id=…` | running / queued at position N / finished (file name) / failed (server error) |
| `collect id=…` | if finished, download and save into the workspace, returning the path and the `![]()` line; an existing file is refused |
| `cancel id=…` | a **queued** job is deleted by id; a **running** one is stopped with the server's global `/interrupt` -- the call checks the queue first, so it never interrupts a job that is not that id |

Verified against the real server: two submissions put one job in `queue_running`
and the other in `queue_pending` with their ids; deleting the second by id left
`queue_pending` empty and it never ran; the first finished in 11.3 s and its
output was in `/history`.

Caveats worth knowing:

- ComfyUI keeps no durable job record: a job leaves `/queue` when it finishes and
  appears in `/history` only until the server restarts. Collect before then.
- `/interrupt` is global by design. Cancelling a job that the *user* started in the
  ComfyUI web UI would kill it too, which is why `cancel` only acts on an id that
  the server reports as running or queued.
- `wait=false` costs nothing extra: the graph, the sampler and the server work are
  identical; only the app stops waiting.

## 10. LoRAs: one argument, injected into the graph

A recipe with a `LoraLoader` node can only carry the LoRA it was written for, and
stacking two would mean a second graph. So the tool **injects** the node instead:

```
comfy_image(recipe="hires-fix", prompt="…", lora="watercolor-sdxl.safetensors")
comfy_image(..., lora="offset-detail-sdxl.safetensors", lora_strength=0.6)
```

`ComfyLoraInjection` copies the built workflow and inserts a `LoraLoader` between
the checkpoint and everything that consumed it: every link to `[checkpoint, 0]`
(model) and `[checkpoint, 1]` (clip) is re-pointed at the new node, except inside
the new node itself. Consequences worth knowing:

- it works on **any** recipe, including the templates, and on an imported graph;
- a recipe that already chains a LoRA keeps working -- the new one is inserted
  closest to the checkpoint, so the older ones apply on top;
- `strength_clip` mirrors `strength_model`, because a style LoRA that only moves
  the UNet keeps interpreting text for the old style;
- the name is checked against the server's own list before submitting, so a typo
  is an instant error naming the installed LoRAs rather than a server failure.

Matching the base model still matters more than the strength: an SDXL-base LoRA
does almost nothing on an Illustrious finetune (§8). Verified on this server with
`offset-detail-sdxl.safetensors` injected into a plain txt2img graph: 16.1 s,
832×1216, image produced.

### Waiting is a tool's job, not the model's

A model has no way to sleep. Given a job it cannot finish waiting for, it does the
only thing it can: it calls again. The uploaded conversation shows the shape of
that failure verbatim -- *"I can't sleep... I can call status repeatedly"* -- and
**101 `comfy_job` calls** later the turn died on its tool-call budget, with the
render still going.

So the waiting happens inside the tool:

| call | behaviour |
| --- | --- |
| `status` | one peek, never blocks |
| `wait` | blocks up to `timeout` (default 180 s, max 300 s) and reports the result |
| `collect` | blocks the same way, **then saves the image** -- the default for "give me the picture" |
| `collect now=true` | the old non-blocking behaviour, for a poll you actually want |

A wait that runs out is **not an error**: the job is fine, and the message says how
long it has been going and where it is, so the next call is another `wait` rather
than a "failed" report about a healthy render.

The mechanism is `ToolWait` (`core/ai/.../tools/ToolWait.kt`), shared with `video_status` so that any long-running tool can adopt the same "return as soon as it is done, up to a limit" behaviour instead of leaving the model to poll.
The cost model is the reason: polling from inside a tool is one HTTP GET on the
device's own connection; polling from inside the model is a whole conversation
round trip per poll, and the turn has a budget for those.

Two things worth knowing about heavy graphs, from the same conversation: a
1672×2444 two-pass render followed by a 4× upscale is 65 megapixels (the server
wrote 74 MB), and it takes minutes, not seconds. Ask for `upscale-2x` unless the
target really needs 4×, and remember that a long render outliving the turn is a
delivery problem, not a rendering one -- the file is still on the server and a
later `collect` fetches it.

## 11. Sharpness: what is drawn, what is invented

Measured 2026-12-09 on this machine (Arc B580), one source render at 832×1216
(`wai-illustrious-v17`, 28 steps, cfg 4.5), upscaled three ways, then compared at a
common size with the Laplacian variance of the same face crop (higher = more
high-frequency content; it measures *texture energy*, not fidelity):

| variant | file | 1:1 Laplacian | at common size | time |
| --- | --- | --- | --- | --- |
| source (832×1216) | 1.2 MB | — | 541 | 17 s |
| lanczos 4× (pure interpolation) | 21.6 MB | — | 308 | — |
| `RealESRGAN_x4plus` (photos) | 16.4 MB | **113** | 989 | 8 s |
| `4x-UltraSharp` | 18.1 MB | 205 | 966 | 8 s |
| `RealESRGAN_x4plus_anime_6B` | 10.8 MB | **231** | 1438 | 4 s |
| **`UltimateSDUpscale` 2× (tiled redraw)** | 4.2 MB | **626** | 626 | **69 s** |

Two conclusions, and they are the reason the tool recommends what it does:

- **The photo-trained upscaler is the softest at 1:1** (113 against 231). That is
  exactly the "post-enhancement blur" a user reports; it is the model, not the
  sampler, and swapping it is a one-line fix.
- **Only a tiled redraw draws pixels.** Everything else redistributes what the
  sampler already drew. `UltimateSDUpscale` runs the sampler over overlapping 1024px
  tiles at `denoise 0.35`, so the eyelashes come back as clean lines instead of
  smoothed edges; the price is 69 s instead of 8 s, and it needs the node pack.

### Which to use

| the user wants | recipe | why |
| --- | --- | --- |
| a bigger file, fast | `upscale-2x` with `RealESRGAN_x4plus_anime_6B` | 4 s; good line preservation |
| a genuinely sharp large image | **`upscale-tiled`** (UltimateSDUpscale, ×2, denoise 0.35) | pixels are drawn; 69 s |
| photos, not line art | `RealESRGAN_x4plus` | it is trained for photographs |
| more invented detail | raise `denoise`; less → lower it | 0.25 stays close, 0.5 lets the model add |

The ceiling is the render: SDXL-family models start repeating anatomy past roughly
1.5–2 MP, so a 4 MP "native" single pass is already beyond the safe line. Tiled
redraw sidesteps that by keeping every tile inside the safe size.

### The node pack this needs

`ComfyUI_UltimateSDUpscale` (no Python dependencies). The node requires
`upscale_model` and `batch_size` as inputs -- the template passes both, and
`mode_type` is `Linear` (the only tiling order worth using; `None`/`Chess` exist).
`seam_fix_mode` stays `None` at denoise 0.35 with 32px padding and 8px mask blur:
the blends were clean at those settings, and seam fix doubles the render time.
**手动出图先预览、后保存。** 对话框里的「渲染」只把图放在内存里，结果显示预览图和它的尺寸/耗时/种子；只有按**保存**才写进工作区（走同一个 esolve + 配额 + 空格检查），按**不保存**则什么都不留下。原因很直接：这个对话框是用来反复改提示词的，一轮调试会在工作区里堆一串没人要的文件。
