package com.inhuman.ui.chat

/**
 * The starting recipes the app ships, so the first useful image does not need a
 * JSON import or an agent turn.
 *
 * A template is not a recipe: it is a graph shape with **one blank the server
 * answers** -- the checkpoint for img2img, the upscale model for a 2x pass --
 * because those names live on the user's machine and a hard-coded one would be
 * wrong on every install but the author's. Instantiating writes an ordinary
 * recipe file, so from that moment it is the user's: editable in the JSON
 * editor, copyable, deletable, usable by `comfy_image`.
 *
 * The two shapes are the ones an image tool needs and cannot guess: an img2img
 * pass that keeps a character's face while changing the scene (denoise 0.55 is
 * the "same person, new photo" end of the range), and an upscale pass that
 * enlarges a finished image without re-drawing it.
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
			id = "img2img-portrait",
			label = "img2img · 保持人物",
			summary = "把已有的图重画成新的场景，构图跟随原图（denoise 0.55）。",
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

	/** The img2img graph, with [checkpoint] as its only server-specific value. */
	fun img2img(checkpoint: String): String = """
		{
		  "name": "img2img-portrait",
		  "notes": "LoadImage -> VAEEncode at denoise 0.55. Reuses the input image's composition; lower denoise keeps more of the face.",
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
			"img2img-portrait" -> img2img(trimmed)
			"upscale-2x" -> upscale(trimmed)
			else -> null
		}
	}

	private fun quote(value: String): String =
		"\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
}
