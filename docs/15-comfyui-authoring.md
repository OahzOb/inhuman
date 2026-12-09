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

