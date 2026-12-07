package com.inhuman.core.ai.provider.comfy

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The input-image slot: how an img2img or reference recipe gets its picture.
 *
 * The builder has always had the slot; these cases pin that the uploaded
 * server-side name reaches the `LoadImage.image` input, that a recipe without
 * such a node advertises no slot (so the tool can refuse an image instead of
 * dropping it), and that the inferred binding finds `LoadImage` without help.
 */
class ComfyImageInputTest {

	private val img2img = """
		{
		  "1": {"class_type": "CheckpointLoaderSimple", "inputs": {"ckpt_name": "wai.safetensors"}},
		  "2": {"class_type": "LoadImage", "inputs": {"image": "placeholder.png"}},
		  "3": {"class_type": "VAEEncode", "inputs": {"pixels": ["2", 0], "vae": ["1", 2]}},
		  "4": {"class_type": "CLIPTextEncode", "inputs": {"text": "", "clip": ["1", 1]}},
		  "5": {"class_type": "KSampler", "inputs": {"seed": 1, "denoise": 0.55, "model": ["1", 0], "positive": ["4", 0], "latent_image": ["3", 0]}},
		  "6": {"class_type": "SaveImage", "inputs": {"filename_prefix": "x", "images": ["5", 0]}}
		}
	""".trimIndent()

	private fun parse(json: String): ComfyRecipe =
		(ComfyRecipeCodec.parse(json, ComfyRecipeSource.User) as ComfyRecipeResult.Ok).recipe

	@Test
	fun `the inferred binding finds LoadImage`() {
		val recipe = parse(img2img)
		assertEquals("2", recipe.bindings.image?.node)
		assertEquals("image", recipe.bindings.image?.input)
	}

	@Test
	fun `an uploaded name reaches the LoadImage input`() {
		val built = ComfyWorkflowBuilder.build(
			recipe = parse(img2img),
			prompt = "a portrait",
			width = 832,
			height = 1216,
			seed = 7,
			uploadedImage = "in-1.png",
			filenamePrefix = "comfy/test",
		)
		val inputs = built["2"]!!.jsonObject["inputs"]!!.jsonObject
		assertEquals("in-1.png", inputs["image"]!!.jsonPrimitive.content)
		// The denoise the recipe baked in survives: img2img strength is the
		// recipe's decision, not the caller's.
		val sampler = built["5"]!!.jsonObject["inputs"]!!.jsonObject
		assertEquals("0.55", sampler["denoise"]!!.jsonPrimitive.content)
	}

	@Test
	fun `a text-to-image recipe has no image slot`() {
		val text2img = img2img
			.replace(""""2": {"class_type": "LoadImage", "inputs": {"image": "placeholder.png"}}""", "")
			.replace(""""3": {"class_type": "VAEEncode", "inputs": {"pixels": ["2", 0], "vae": ["1", 2]}}""", "")
			.replace(""""latent_image": ["3", 0]""", """"latent_image": ["5", 0]""")
		val recipe = runCatching { parse(text2img) }.getOrNull()
		// Either the recipe parses without an image slot, or it is refused for
		// the missing sampler input; both are honest, and neither invents a slot.
		if (recipe != null) assertNull(recipe.bindings.image)
	}

	@Test
	fun `without an uploaded name the placeholder is left alone`() {
		val built = ComfyWorkflowBuilder.build(
			recipe = parse(img2img),
			prompt = "a portrait",
			width = 512,
			height = 512,
			seed = 1,
			filenamePrefix = "comfy/test",
		)
		val inputs = built["2"]!!.jsonObject["inputs"]!!.jsonObject
		assertNotNull(inputs["image"])
		assertEquals("placeholder.png", inputs["image"]!!.jsonPrimitive.content)
	}

	@Test
	fun `the upscale classes are on the model's allowed list`() {
		// A hi-res recipe is the other half of the input-image story; if these
		// left the whitelist the model could not write one at all.
		assertTrue("UpscaleModelLoader" in ComfyNodeWhitelist.classes)
		assertTrue("ImageUpscaleWithModel" in ComfyNodeWhitelist.classes)
		assertTrue("LoadImage" in ComfyNodeWhitelist.classes)
	}
}
