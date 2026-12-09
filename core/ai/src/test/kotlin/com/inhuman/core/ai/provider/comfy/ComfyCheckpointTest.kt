package com.inhuman.core.ai.provider.comfy

import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/**
 * A checkpoint chosen per call, and the mask slot that makes a region repaint.
 *
 * Both are rewrites of a stored graph, which is the kind of code that fails
 * silently: a parameter that never reaches the workflow looks exactly like a
 * feature that works, until every image comes out of the same model. So each
 * test asserts on the **built JSON**, not on the call succeeding.
 */
class ComfyCheckpointTest {

	private fun recipe(json: String): ComfyRecipe {
		val result = ComfyRecipeCodec.parse(json, ComfyRecipeSource.User)
		assertNotNull("recipe did not parse", result)
		return (result as ComfyRecipeResult.Ok).recipe
	}

	private val single = """
		{
		  "1": {"class_type": "CheckpointLoaderSimple", "inputs": {"ckpt_name": "base.safetensors"}},
		  "2": {"class_type": "CLIPTextEncode", "inputs": {"text": "", "clip": ["1", 1]}},
		  "3": {"class_type": "KSampler", "inputs": {
		    "seed": 1, "steps": 4, "cfg": 1.0, "sampler_name": "euler",
		    "scheduler": "normal", "denoise": 1.0, "model": ["1", 0],
		    "positive": ["2", 0], "negative": ["2", 0], "latent_image": ["2", 0]}},
		  "4": {"class_type": "SaveImage", "inputs": {"filename_prefix": "x", "images": ["3", 0]}}
		}
	""".trimIndent()

	private val two = """
		{
		  "1": {"class_type": "CheckpointLoaderSimple", "inputs": {"ckpt_name": "base.safetensors"}},
		  "2": {"class_type": "CheckpointLoaderSimple", "inputs": {"ckpt_name": "base.safetensors"}},
		  "3": {"class_type": "CLIPTextEncode", "inputs": {"text": "", "clip": ["1", 1]}},
		  "4": {"class_type": "KSampler", "inputs": {
		    "seed": 1, "steps": 4, "cfg": 1.0, "sampler_name": "euler",
		    "scheduler": "normal", "denoise": 1.0, "model": ["1", 0],
		    "positive": ["3", 0], "negative": ["3", 0], "latent_image": ["3", 0]}},
		  "5": {"class_type": "VAEEncode", "inputs": {"pixels": ["3", 0], "vae": ["2", 2]}},
		  "6": {"class_type": "KSampler", "inputs": {
		    "seed": 1, "steps": 4, "cfg": 1.0, "sampler_name": "euler",
		    "scheduler": "normal", "denoise": 0.5, "model": ["2", 0],
		    "positive": ["3", 0], "negative": ["3", 0], "latent_image": ["5", 0]}},
		  "7": {"class_type": "SaveImage", "inputs": {"filename_prefix": "x", "images": ["6", 0]}}
		}
	""".trimIndent()

	private fun ckpt(built: kotlinx.serialization.json.JsonObject, id: String): String =
		built[id]!!.jsonObject["inputs"]!!.jsonObject["ckpt_name"]!!.jsonPrimitive.content

	private fun build(
		source: String,
		checkpoint: String? = null,
		second: String? = null,
		mask: String? = null,
	) = ComfyWorkflowBuilder.build(
		recipe = recipe(source),
		prompt = "p",
		width = 512,
		height = 512,
		seed = 1,
		checkpoint = checkpoint,
		secondCheckpoint = second,
		uploadedMask = mask,
		filenamePrefix = "t",
	)

	@Test
	fun `a per-call checkpoint replaces the loader's name`() {
		val built = build(single, checkpoint = "other.safetensors")
		assertEquals("other.safetensors", ckpt(built, "1"))
	}

	@Test
	fun `the second checkpoint goes to the second loader, not the first`() {
		val built = build(two, checkpoint = "stage1.safetensors", second = "stage2.safetensors")
		assertEquals("stage1.safetensors", ckpt(built, "1"))
		assertEquals("stage2.safetensors", ckpt(built, "2"))
	}

	@Test
	fun `asking for a second checkpoint on a one-stage graph changes nothing`() {
		val built = build(single, second = "stage2.safetensors")
		assertEquals("base.safetensors", ckpt(built, "1"))
	}

	@Test
	fun `no checkpoint argument leaves the recipe's own name alone`() {
		val built = build(single)
		assertEquals("base.safetensors", ckpt(built, "1"))
	}

	@Test
	fun `steps and cfg are written into the sampler`() {
		val parsed = recipe(single)
		val built = ComfyWorkflowBuilder.build(
			recipe = parsed,
			prompt = "p",
			width = 512,
			height = 512,
			seed = 1,
			steps = 12,
			cfg = 3.5,
			filenamePrefix = "t",
		)
		val inputs = built["3"]!!.jsonObject["inputs"]!!.jsonObject
		assertEquals("12", inputs["steps"]!!.jsonPrimitive.content)
		assertEquals("3.5", inputs["cfg"]!!.jsonPrimitive.content)
	}

	@Test
	fun `an uploaded mask is written into the mask slot`() {
		val withMask = """
			{
			  "1": {"class_type": "CheckpointLoaderSimple", "inputs": {"ckpt_name": "base.safetensors"}},
			  "2": {"class_type": "LoadImageMask", "inputs": {"image": "placeholder.png", "channel": "red"}},
			  "3": {"class_type": "CLIPTextEncode", "inputs": {"text": "", "clip": ["1", 1]}},
			  "4": {"class_type": "KSampler", "inputs": {
			    "seed": 1, "steps": 4, "cfg": 1.0, "sampler_name": "euler",
			    "scheduler": "normal", "denoise": 1.0, "model": ["1", 0],
			    "positive": ["3", 0], "negative": ["3", 0], "latent_image": ["3", 0]}},
			  "5": {"class_type": "SaveImage", "inputs": {"filename_prefix": "x", "images": ["4", 0]}}
			}
		""".trimIndent()
		val parsed = recipe(withMask)
		val bound = ComfyWorkflowBuilder.build(
			recipe = parsed,
			prompt = "p",
			width = 512,
			height = 512,
			seed = 1,
			uploadedMask = "drawn-mask.png",
			filenamePrefix = "t",
		)
		val image = bound["2"]!!.jsonObject["inputs"]!!.jsonObject["image"]!!.jsonPrimitive.content
		assertEquals("drawn-mask.png", image)
	}
}
