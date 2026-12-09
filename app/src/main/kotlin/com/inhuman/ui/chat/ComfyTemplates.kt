package com.inhuman.ui.chat

/**
 * The starting recipes the app ships, so the first useful image does not need a
 * JSON import or an agent turn.
 *
 * A template is not a recipe: it is a graph shape with **one blank the server
 * answers** -- the checkpoint for a render, the upscale model for a 2x pass --
 * because those names live on the user's machine and a hard-coded one would be
 * wrong on every install but the author's. Instantiating writes an ordinary
 * recipe file, so from that moment it is the user's: editable in the JSON
 * editor, copyable, deletable, usable by `comfy_image`.
 *
 * The set covers the passes a local pipeline actually uses:
 *
 * - `txt2img` -- the missing first step. Its `EmptyLatentImage` is **bound** to
 *   width/height, so `size` works here (it silently did nothing on the img2img
 *   template, whose resolution follows the input image).
 * - `hires-fix` -- base pass at 1024, latent upscale 1.5x, second pass at
 *   denoise 0.45. Measured on a 12 GB Arc B580 this costs about the same as the
 *   single pass (17.7 s vs 17.3 s), so there is no reason to stop at 1024.
 * - `refine-2stage` -- two checkpoints in one graph: compose with a clean model,
 *   then hand the same composition to a second model at denoise 0.5. Both
 *   checkpoint slots are filled with the same file, so the recipe is valid
 *   immediately; point the second one at the model that should do the detail
 *   pass. Two SDXL checkpoints resident at once exceed 12 GB, so ComfyUI swaps
 *   them between passes -- correct, but slower.
 * - `img2img-portrait` -- keeps a character's face while changing the scene.
 * - `upscale-2x` -- enlarges a finished image without re-drawing it.
 */
object ComfyTemplates {

	data class Template(
		val id: String,
		val label: String,
		val summary: String,
		/** Which server list the one blank is filled from. */
		val needs: Choice,
	)

	enum class Choice { Checkpoint, UpscaleModel }

	val all: List<Template> = listOf(
		Template(
			id = "txt2img",
			label = "文生图 · 标准",
			summary = "从提示词直接出图，尺寸跟随 size 参数（832×1216 为默认）。",
			needs = Choice.Checkpoint,
		),
		Template(
			id = "hires-fix",
			label = "文生图 · 高清二次采样",
			summary = "1024 出底稿，潜在空间放大 1.5 倍再以 denoise 0.45 重采样，细节更实。",
			needs = Choice.Checkpoint,
		),
		Template(
			id = "refine-2stage",
			label = "精修 · 两段不同模型",
			summary = "第一段用底模构图，第二段换模型以 denoise 0.5 精修。第二个 ckpt 记得改。",
			needs = Choice.Checkpoint,
		),
		Template(
			id = "duo-region",
			label = "双人物 · 分区条件",
			summary = "两个人要「长得不是同一个人」时用：左右各一段提示词。代价是姿势与手容易出问题，通常还要再修一次。",
			needs = Choice.Checkpoint,
		),
		Template(
			id = "face-fix",
			label = "修脸 · FaceDetailer",
			summary = "只重绘检测到的脸（denoise 0.45，构图与身体不动）。需要 Impact Pack 与检测模型 bbox/face_yolov8m.pt。",
			needs = Choice.Checkpoint,
		),
		Template(
			id = "upscale-tiled",
			label = "放大 · 分块重画",
			summary = "放大 2× 并让模型在每一块上重新采样（denoise 0.35）：大图真正锐利的做法，比任何放大器都干净。需要 Ultimate SD Upscale 节点和 RealESRGAN_x4plus_anime_6B。",
			needs = Choice.Checkpoint,
		),
		Template(
			id = "inpaint-rect",
			label = "局部重绘 · 遮罩",
			summary = "只重绘你给的那块矩形（mask=x,y,w,h 比例），脸和背景原样不动。需要输入图。",
			needs = Choice.Checkpoint,
		),
		Template(
			id = "img2img-portrait",
			label = "img2img · 保持人物",
			summary = "把已有的图重画成新的场景，构图跟随原图（denoise 0.55）。尺寸跟随输入图。",
			needs = Choice.Checkpoint,
		),
		Template(
			id = "upscale-2x",
			label = "放大 · 不重绘",
			summary = "用放大模型把一张图放大，不经过采样器，所以细节不漂。",
			needs = Choice.UpscaleModel,
		),
	)

	fun byId(id: String): Template? = all.firstOrNull { it.id == id }

	/** Text-to-image: the first step, with the size slot actually bound. */
	fun txt2img(checkpoint: String): String = """
		{
		  "name": "txt2img",
		  "notes": "EmptyLatentImage -> KSampler. width/height are bound, so the size argument works. 28 steps at cfg 6 is a safe SDXL default; Illustrious-family models prefer cfg 4-6, photoreal checkpoints 5-7.",
		  "width": 832,
		  "height": 1216,
		  "workflow": {
		    "1": {"class_type": "CheckpointLoaderSimple", "inputs": {"ckpt_name": ${quote(checkpoint)}}},
		    "2": {"class_type": "CLIPTextEncode", "inputs": {"text": "", "clip": ["1", 1]}},
		    "3": {"class_type": "CLIPTextEncode", "inputs": {"text": "", "clip": ["1", 1]}},
		    "4": {"class_type": "EmptyLatentImage", "inputs": {"width": 832, "height": 1216, "batch_size": 1}},
		    "5": {"class_type": "KSampler", "inputs": {
		      "seed": 1, "steps": 28, "cfg": 6.0, "sampler_name": "euler_ancestral",
		      "scheduler": "normal", "denoise": 1.0, "model": ["1", 0],
		      "positive": ["2", 0], "negative": ["3", 0], "latent_image": ["4", 0]}},
		    "6": {"class_type": "VAEDecode", "inputs": {"samples": ["5", 0], "vae": ["1", 2]}},
		    "7": {"class_type": "SaveImage", "inputs": {"filename_prefix": "comfy", "images": ["6", 0]}}
		  },
		  "bindings": {
		    "prompt": ["2", "text"],
		    "negative": ["3", "text"],
		    "width": ["4", "width"],
		    "height": ["4", "height"],
		    "seed": ["5", "seed"],
		    "steps": ["5", "steps"],
		    "cfg": ["5", "cfg"]
		  }
		}
	""".trimIndent()

	/**
	 * Two passes, one model: the second is where faces and fabric gain real
	 * texture. Denoise stays well under 0.6 or the composition changes.
	 */
	fun hires(checkpoint: String): String = """
		{
		  "name": "hires-fix",
		  "notes": "Base pass at 1024-ish, LatentUpscaleBy 1.5, second pass at denoise 0.45 with 12 steps. Raise scale_by to 2.0 for a 2048 output; raise denoise to 0.55 when the base pass is too soft, lower it to 0.35 to keep the composition exactly.",
		  "width": 1024,
		  "height": 1024,
		  "workflow": {
		    "1": {"class_type": "CheckpointLoaderSimple", "inputs": {"ckpt_name": ${quote(checkpoint)}}},
		    "2": {"class_type": "CLIPTextEncode", "inputs": {"text": "", "clip": ["1", 1]}},
		    "3": {"class_type": "CLIPTextEncode", "inputs": {"text": "", "clip": ["1", 1]}},
		    "4": {"class_type": "EmptyLatentImage", "inputs": {"width": 1024, "height": 1024, "batch_size": 1}},
		    "5": {"class_type": "KSampler", "inputs": {
		      "seed": 1, "steps": 20, "cfg": 6.0, "sampler_name": "euler_ancestral",
		      "scheduler": "normal", "denoise": 1.0, "model": ["1", 0],
		      "positive": ["2", 0], "negative": ["3", 0], "latent_image": ["4", 0]}},
		    "6": {"class_type": "LatentUpscaleBy", "inputs": {
		      "samples": ["5", 0], "upscale_method": "nearest-exact", "scale_by": 1.5}},
		    "7": {"class_type": "KSampler", "inputs": {
		      "seed": 1, "steps": 12, "cfg": 6.0, "sampler_name": "euler_ancestral",
		      "scheduler": "normal", "denoise": 0.45, "model": ["1", 0],
		      "positive": ["2", 0], "negative": ["3", 0], "latent_image": ["6", 0]}},
		    "8": {"class_type": "VAEDecode", "inputs": {"samples": ["7", 0], "vae": ["1", 2]}},
		    "9": {"class_type": "SaveImage", "inputs": {"filename_prefix": "comfy-hires", "images": ["8", 0]}}
		  },
		  "bindings": {
		    "prompt": ["2", "text"],
		    "negative": ["3", "text"],
		    "width": ["4", "width"],
		    "height": ["4", "height"],
		    "seed": ["5", "seed"],
		    "steps": ["5", "steps"],
		    "cfg": ["5", "cfg"]
		  }
		}
	""".trimIndent()

	/**
	 * Compose with one model, finish with another.
	 *
	 * The second checkpoint starts as a copy of the first so the recipe validates
	 * and runs the moment it is created; pointing it elsewhere is one edit in the
	 * JSON editor (or `comfy_recipe` save). Denoise 0.5 is the "same picture,
	 * different hand" setting -- 0.3 keeps the first model's face, 0.7 redraws it.
	 */
	fun refine(checkpoint: String): String = """
		{
		  "name": "refine-2stage",
		  "notes": "Stage 1 composes at denoise 1.0, stage 2 re-encodes the decoded image with its own VAE and samples at denoise 0.5. Change node \"7\" ckpt_name to the detail-pass model. Two SDXL checkpoints do not fit in 12 GB together, so expect a swap between passes.",
		  "width": 832,
		  "height": 1216,
		  "workflow": {
		    "1": {"class_type": "CheckpointLoaderSimple", "inputs": {"ckpt_name": ${quote(checkpoint)}}},
		    "2": {"class_type": "CLIPTextEncode", "inputs": {"text": "", "clip": ["1", 1]}},
		    "3": {"class_type": "CLIPTextEncode", "inputs": {"text": "", "clip": ["1", 1]}},
		    "4": {"class_type": "EmptyLatentImage", "inputs": {"width": 832, "height": 1216, "batch_size": 1}},
		    "5": {"class_type": "KSampler", "inputs": {
		      "seed": 1, "steps": 28, "cfg": 6.0, "sampler_name": "euler_ancestral",
		      "scheduler": "normal", "denoise": 1.0, "model": ["1", 0],
		      "positive": ["2", 0], "negative": ["3", 0], "latent_image": ["4", 0]}},
		    "6": {"class_type": "VAEDecode", "inputs": {"samples": ["5", 0], "vae": ["1", 2]}},
		    "7": {"class_type": "CheckpointLoaderSimple", "inputs": {"ckpt_name": ${quote(checkpoint)}}},
		    "8": {"class_type": "VAEEncode", "inputs": {"pixels": ["6", 0], "vae": ["7", 2]}},
		    "9": {"class_type": "KSampler", "inputs": {
		      "seed": 1, "steps": 20, "cfg": 6.0, "sampler_name": "euler_ancestral",
		      "scheduler": "normal", "denoise": 0.5, "model": ["7", 0],
		      "positive": ["2", 0], "negative": ["3", 0], "latent_image": ["8", 0]}},
		    "10": {"class_type": "VAEDecode", "inputs": {"samples": ["9", 0], "vae": ["7", 2]}},
		    "11": {"class_type": "SaveImage", "inputs": {"filename_prefix": "comfy-refine", "images": ["10", 0]}}
		  },
		  "bindings": {
		    "prompt": ["2", "text"],
		    "negative": ["3", "text"],
		    "width": ["4", "width"],
		    "height": ["4", "height"],
		    "seed": ["5", "seed"],
		    "steps": ["5", "steps"],
		    "cfg": ["5", "cfg"]
		  }
		}
	""".trimIndent()

	/**
	 * Two characters, each conditioned on its own half of the frame.
	 *
	 * Measured on the author's machine with `wai-illustrious-v17`: a plain
	 * "2girls" prompt already draws two figures, but they come out as near-twins --
	 * same face, same build. Conditioning each half separately gives genuinely
	 * different people; the cost is a seam where the two regions meet, so the
	 * regions **overlap** (0.62 + 0.62 of the width) instead of splitting at 0.5.
	 * Nothing here needs a custom node: both conditioning nodes are on the model's
	 * allowed list.
	 */
	fun duo(checkpoint: String): String = """
		{
		  "name": "duo-region",
		  "notes": "prompt conditions the left region and prompt2 the right; both overlap by 24% of the width to hide the seam, and strength 0.85 leaves the model room to keep the scene coherent. Landscape by default (1216x832). TRADE-OFF (measured): regions make the two people genuinely different, but each half plans its own pose, so hands and faces need a fixup pass. For a coherent two-person scene, use txt2img with a 2girls prompt instead and repair identity afterwards.",
		  "width": 1216,
		  "height": 832,
		  "workflow": {
		    "1": {"class_type": "CheckpointLoaderSimple", "inputs": {"ckpt_name": ${quote(checkpoint)}}},
		    "2": {"class_type": "CLIPTextEncode", "inputs": {"text": "", "clip": ["1", 1]}},
		    "3": {"class_type": "CLIPTextEncode", "inputs": {"text": "", "clip": ["1", 1]}},
		    "4": {"class_type": "CLIPTextEncode", "inputs": {"text": "", "clip": ["1", 1]}},
		    "5": {"class_type": "ConditioningSetAreaPercentage", "inputs": {
		      "conditioning": ["2", 0], "width": 0.62, "height": 1.0, "x": 0.0, "y": 0.0, "strength": 0.85}},
		    "6": {"class_type": "ConditioningSetAreaPercentage", "inputs": {
		      "conditioning": ["3", 0], "width": 0.62, "height": 1.0, "x": 0.38, "y": 0.0, "strength": 0.85}},
		    "7": {"class_type": "ConditioningCombine", "inputs": {
		      "conditioning_1": ["5", 0], "conditioning_2": ["6", 0]}},
		    "8": {"class_type": "EmptyLatentImage", "inputs": {"width": 1216, "height": 832, "batch_size": 1}},
		    "9": {"class_type": "KSampler", "inputs": {
		      "seed": 1, "steps": 28, "cfg": 4.5, "sampler_name": "dpmpp_2m",
		      "scheduler": "karras", "denoise": 1.0, "model": ["1", 0],
		      "positive": ["7", 0], "negative": ["4", 0], "latent_image": ["8", 0]}},
		    "10": {"class_type": "VAEDecode", "inputs": {"samples": ["9", 0], "vae": ["1", 2]}},
		    "11": {"class_type": "SaveImage", "inputs": {"filename_prefix": "comfy-duo", "images": ["10", 0]}}
		  },
		  "bindings": {
		    "prompt": ["2", "text"],
		    "prompt2": ["3", "text"],
		    "negative": ["4", "text"],
		    "width": ["8", "width"],
		    "height": ["8", "height"],
		    "seed": ["9", "seed"],
		    "steps": ["9", "steps"],
		    "cfg": ["9", "cfg"]
		  }
		}
	""".trimIndent()

	/**
	 * Region-only repaint.
	 *
	 * The mask is an image the app draws from `mask=x,y,w,h`, never a file the
	 * user has to make: `LoadImageMask` reads its red channel, white meaning
	 * "repaint here". `InpaintModelConditioning` puts that mask into the latent,
	 * so the sampler only works inside it -- the face and the background come out
	 * of the render byte-identical, which is the whole point of a refine pass.
	 */
	fun inpaint(checkpoint: String): String = """
		{
		  "name": "inpaint-rect",
		  "notes": "LoadImage + app-drawn mask -> InpaintModelConditioning -> KSampler at denoise 1.0 (the mask bounds the work, not the denoise). Everything outside the mask is untouched. Needs both an input image and a mask.",
		  "width": 832,
		  "height": 1216,
		  "workflow": {
		    "1": {"class_type": "CheckpointLoaderSimple", "inputs": {"ckpt_name": ${quote(checkpoint)}}},
		    "2": {"class_type": "LoadImage", "inputs": {"image": "placeholder.png"}},
		    "3": {"class_type": "LoadImageMask", "inputs": {"image": "placeholder-mask.png", "channel": "red"}},
		    "4": {"class_type": "CLIPTextEncode", "inputs": {"text": "", "clip": ["1", 1]}},
		    "5": {"class_type": "CLIPTextEncode", "inputs": {"text": "", "clip": ["1", 1]}},
		    "6": {"class_type": "InpaintModelConditioning", "inputs": {
		      "positive": ["4", 0], "negative": ["5", 0], "vae": ["1", 2],
		      "pixels": ["2", 0], "mask": ["3", 0], "noise_mask": true}},
		    "7": {"class_type": "KSampler", "inputs": {
		      "seed": 1, "steps": 28, "cfg": 6.0, "sampler_name": "euler_ancestral",
		      "scheduler": "normal", "denoise": 1.0, "model": ["1", 0],
		      "positive": ["6", 0], "negative": ["6", 1], "latent_image": ["6", 2]}},
		    "8": {"class_type": "VAEDecode", "inputs": {"samples": ["7", 0], "vae": ["1", 2]}},
		    "9": {"class_type": "SaveImage", "inputs": {"filename_prefix": "comfy-inpaint", "images": ["8", 0]}}
		  },
		  "bindings": {
		    "prompt": ["4", "text"],
		    "negative": ["5", "text"],
		    "seed": ["7", "seed"],
		    "steps": ["7", "steps"],
		    "cfg": ["7", "cfg"],
		    "image": ["2", "image"],
		    "mask": ["3", "image"]
		  }
		}
	""".trimIndent()

	/**
	 * Face repair: detect the face, repaint only that crop, paste it back.
	 *
	 * `denoise 0.45` is deliberately below the Impact Pack default of 0.5: the
	 * point of this pass is to keep the person, so the model adds skin texture and
	 * fixes the eyes rather than inventing a new face. `bbox_dilation` widens the
	 * crop past the jaw and `feather` blends the edge, which is what stops a visible
	 * seam around the pasted region.
	 *
	 * The detector model is named from the server's own `models/ultralytics/bbox`
	 * folder, so a machine without it fails the pre-flight check instead of half
	 * rendering.
	 */
	fun faceFix(checkpoint: String, detector: String = DEFAULT_FACE_DETECTOR): String = """
		{
		  "name": "face-fix",
		  "notes": "LoadImage -> FaceDetailer (Ultralytics bbox detector) -> SaveImage. Only the detected faces are sampled; denoise 0.45 keeps the identity, raise it to 0.6 when the face is badly broken. Needs Impact Pack + Subpack + models/ultralytics/bbox/face_yolov8m.pt. VERIFIED 2026-12-09: 20 s on a 832x1216 photoreal portrait, one detected face repainted at denoise 0.4. The detector file matters more than the settings: a truncated download (28 MB instead of 50) fails to load, and the pass then outputs nothing. Check it loads with ultralytics before blaming the graph. YOLO face models are trained on photographs; an anime face often is not detected -- use inpaint-rect for 2D.",
		  "width": 832,
		  "height": 1216,
		  "workflow": {
		    "1": {"class_type": "CheckpointLoaderSimple", "inputs": {"ckpt_name": ${quote(checkpoint)}}},
		    "2": {"class_type": "LoadImage", "inputs": {"image": "placeholder.png"}},
		    "3": {"class_type": "CLIPTextEncode", "inputs": {"text": "", "clip": ["1", 1]}},
		    "4": {"class_type": "CLIPTextEncode", "inputs": {"text": "", "clip": ["1", 1]}},
		    "5": {"class_type": "UltralyticsDetectorProvider", "inputs": {"model_name": ${quote(detector)}}},
		    "6": {"class_type": "FaceDetailer", "inputs": {
		      "image": ["2", 0], "model": ["1", 0], "clip": ["1", 1], "vae": ["1", 2],
		      "positive": ["3", 0], "negative": ["4", 0], "bbox_detector": ["5", 0],
		      "seed": 1, "steps": 20, "cfg": 6.0, "sampler_name": "dpmpp_2m",
		      "scheduler": "karras", "denoise": 0.45,
		      "guide_size": 512, "guide_size_for": true, "max_size": 1024,
		      "feather": 5, "noise_mask": true, "force_inpaint": true,
		      "bbox_threshold": 0.5, "bbox_dilation": 10, "bbox_crop_factor": 3.0,
		      "sam_detection_hint": "center-1", "sam_dilation": 0,
		      "sam_threshold": 0.93, "sam_bbox_expansion": 0,
		      "sam_mask_hint_threshold": 0.7, "sam_mask_hint_use_negative": "False",
		      "drop_size": 10, "wildcard": "", "cycle": 1}},
		    "7": {"class_type": "SaveImage", "inputs": {"filename_prefix": "comfy-face", "images": ["6", 0]}}
		  },
		  "bindings": {
		    "prompt": ["3", "text"],
		    "negative": ["4", "text"],
		    "seed": ["6", "seed"],
		    "image": ["2", "image"]
		  }
		}
	""".trimIndent()

	/** The detector this install has; a recipe may name another. */
	const val DEFAULT_FACE_DETECTOR = "bbox/face_yolov8m.pt"

	/**
	 * Tiled redraw: a big image whose pixels were drawn, not invented.
	 *
	 * The upscaler model only gets the canvas large enough to work on; the sampler
	 * then repaints every tile at `denoise 0.35`, so each tile is new detail the model
	 * actually drew. Measured on this machine (832x1216 source, 2x): 69 s for the six
	 * tiles, and at 1:1 the eyelashes are clean lines rather than the smoothed edges a
	 * photo-trained upscaler leaves.
	 *
	 * The upscaler is required input, not optional: without it the node has nothing to
	 * enlarge before tiling. `RealESRGAN_x4plus_anime_6B` is the right default for
	 * line art -- `RealESRGAN_x4plus` measurably smears it (see `docs/15` §7).
	 */
	fun tiledUpscale(
		checkpoint: String,
		upscaler: String = DEFAULT_TILE_UPSCALER,
	): String = """
		{
		  "name": "upscale-tiled",
		  "notes": "LoadImage -> UltimateSDUpscale (2x, denoise 0.35, 1024 tiles) -> SaveImage. This is the answer to soft 4x upscales: every tile is sampled again, so the extra pixels are drawn. Raise denoise to 0.5 to let the model put more in; lower it to 0.25 to stay closer to the original. The output is twice the INPUT image, so width/height here only describe the input; comfy_image ignores size for an image recipe.",
		  "width": 832,
		  "height": 1216,
		  "workflow": {
		    "1": {"class_type": "CheckpointLoaderSimple", "inputs": {"ckpt_name": ${quote(checkpoint)}}},
		    "2": {"class_type": "LoadImage", "inputs": {"image": "placeholder.png"}},
		    "3": {"class_type": "CLIPTextEncode", "inputs": {"text": "", "clip": ["1", 1]}},
		    "4": {"class_type": "CLIPTextEncode", "inputs": {"text": "", "clip": ["1", 1]}},
		    "7": {"class_type": "UpscaleModelLoader", "inputs": {"model_name": ${quote(upscaler)}}},
		    "5": {"class_type": "UltimateSDUpscale", "inputs": {
		      "image": ["2", 0], "model": ["1", 0], "positive": ["3", 0], "negative": ["4", 0],
		      "vae": ["1", 2], "upscale_model": ["7", 0], "upscale_by": 2.0,
		      "seed": 1, "steps": 18, "cfg": 5.0, "sampler_name": "dpmpp_2m",
		      "scheduler": "karras", "denoise": 0.35, "mode_type": "Linear",
		      "tile_width": 1024, "tile_height": 1024, "mask_blur": 8, "tile_padding": 32,
		      "seam_fix_mode": "None", "seam_fix_denoise": 1.0, "seam_fix_width": 64,
		      "seam_fix_mask_blur": 8, "seam_fix_padding": 16,
		      "force_uniform_tiles": true, "tiled_decode": true, "batch_size": 1}},
		    "6": {"class_type": "SaveImage", "inputs": {"filename_prefix": "comfy-tiled", "images": ["5", 0]}}
		  },
		  "bindings": {
		    "prompt": ["3", "text"],
		    "negative": ["4", "text"],
		    "seed": ["5", "seed"],
		    "image": ["2", "image"]
		  }
		}
	""".trimIndent()

	/** Purpose-built for line art; the photo model is measurably softer on it. */
	const val DEFAULT_TILE_UPSCALER = "RealESRGAN_x4plus_anime_6B.pth"

	/** The img2img graph, with [checkpoint] as its only server-specific value. */
	fun img2img(checkpoint: String): String = """
		{
		  "name": "img2img-portrait",
		  "notes": "LoadImage -> VAEEncode at denoise 0.55. Reuses the input image's composition; lower denoise keeps more of the face. The output size follows the input image, so a size argument does nothing here.",
		  "width": 832,
		  "height": 1216,
		  "workflow": {
		    "1": {"class_type": "CheckpointLoaderSimple", "inputs": {"ckpt_name": ${quote(checkpoint)}}},
		    "2": {"class_type": "LoadImage", "inputs": {"image": "placeholder.png"}},
		    "3": {"class_type": "VAEEncode", "inputs": {"pixels": ["2", 0], "vae": ["1", 2]}},
		    "4": {"class_type": "CLIPTextEncode", "inputs": {"text": "", "clip": ["1", 1]}},
		    "5": {"class_type": "CLIPTextEncode", "inputs": {"text": "", "clip": ["1", 1]}},
		    "6": {"class_type": "KSampler", "inputs": {
		      "seed": 1, "steps": 28, "cfg": 6.0, "sampler_name": "euler_ancestral",
		      "scheduler": "normal", "denoise": 0.55, "model": ["1", 0],
		      "positive": ["4", 0], "negative": ["5", 0], "latent_image": ["3", 0]}},
		    "7": {"class_type": "VAEDecode", "inputs": {"samples": ["6", 0], "vae": ["1", 2]}},
		    "8": {"class_type": "SaveImage", "inputs": {"filename_prefix": "comfy", "images": ["7", 0]}}
		  },
		  "bindings": {
		    "prompt": ["4", "text"],
		    "negative": ["5", "text"],
		    "seed": ["6", "seed"],
		    "steps": ["6", "steps"],
		    "cfg": ["6", "cfg"],
		    "image": ["2", "image"]
		  }
		}
	""".trimIndent()

	/** The upscale graph: no sampler, so nothing is re-drawn. */
	fun upscale(model: String): String = """
		{
		  "name": "upscale-2x",
		  "notes": "LoadImage -> UpscaleModelLoader -> ImageUpscaleWithModel. No sampler, so the picture is enlarged rather than re-drawn.",
		  "workflow": {
		    "1": {"class_type": "LoadImage", "inputs": {"image": "placeholder.png"}},
		    "2": {"class_type": "UpscaleModelLoader", "inputs": {"model_name": ${quote(model)}}},
		    "3": {"class_type": "ImageUpscaleWithModel", "inputs": {"upscale_model": ["2", 0], "image": ["1", 0]}},
		    "4": {"class_type": "SaveImage", "inputs": {"filename_prefix": "comfy-up", "images": ["3", 0]}}
		  },
		  "bindings": {"image": ["1", "image"]}
		}
	""".trimIndent()

	/** The recipe JSON for [id], or null when the id is unknown or the blank is empty. */
	fun json(id: String, value: String): String? {
		val trimmed = value.trim()
		if (trimmed.isEmpty()) return null
		return when (id) {
			"txt2img" -> txt2img(trimmed)
			"hires-fix" -> hires(trimmed)
			"refine-2stage" -> refine(trimmed)
			"duo-region" -> duo(trimmed)
			"face-fix" -> faceFix(trimmed)
			"upscale-tiled" -> tiledUpscale(trimmed)
			"inpaint-rect" -> inpaint(trimmed)
			"img2img-portrait" -> img2img(trimmed)
			"upscale-2x" -> upscale(trimmed)
			else -> null
		}
	}

	private fun quote(value: String): String =
		"\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
}
