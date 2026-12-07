package com.inhuman.ui.chat

import com.inhuman.core.ai.provider.comfy.ComfyRecipeCodec
import com.inhuman.core.ai.provider.comfy.ComfyRecipeResult
import com.inhuman.core.ai.provider.comfy.ComfyRecipeSource
import com.inhuman.core.ai.provider.comfy.ComfyWorkflowBuilder
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The recipes the app ships as templates.
 *
 * They are JSON strings written by hand, which is exactly the kind of thing that
 * rots silently: a typo would surface as "this recipe cannot run on that server"
 * from a user who did nothing wrong. So each one is parsed by the real codec with
 * the real import rules, and its slots are checked.
 */
class ComfyTemplatesTest {

	private fun parse(id: String, value: String) =
		ComfyRecipeCodec.parse(
			ComfyTemplates.json(id, value) ?: error("template $id produced no json"),
			ComfyRecipeSource.User,
		)

	@Test
	fun `the img2img template is a valid recipe with four slots`() {
		val recipe = (parse("img2img-portrait", "wai.safetensors") as ComfyRecipeResult.Ok).recipe
		assertEquals("img2img-portrait", recipe.name)
		assertNotNull(recipe.bindings.prompt)
		assertNotNull(recipe.bindings.negative)
		assertNotNull(recipe.bindings.seed)
		assertNotNull(recipe.bindings.image)
		assertEquals(832, recipe.defaultWidth)
		assertEquals(1216, recipe.defaultHeight)
	}

	@Test
	fun `the img2img template keeps the denoise that makes it img2img`() {
		val recipe = (parse("img2img-portrait", "wai.safetensors") as ComfyRecipeResult.Ok).recipe
		val built = ComfyWorkflowBuilder.build(
			recipe = recipe,
			prompt = "rain",
			width = 832,
			height = 1216,
			seed = 1,
			uploadedImage = "in-1.png",
			filenamePrefix = "test",
		)
		val sampler = built["6"]!!.jsonObject["inputs"]!!.jsonObject
		assertEquals("0.55", sampler["denoise"]!!.jsonPrimitive.content)
		val load = built["2"]!!.jsonObject["inputs"]!!.jsonObject
		assertEquals("in-1.png", load["image"]!!.jsonPrimitive.content)
	}

	@Test
	fun `the upscale template has an image slot and no prompt`() {
		val recipe = (parse("upscale-2x", "4x-UltraSharp.pth") as ComfyRecipeResult.Ok).recipe
		assertEquals("upscale-2x", recipe.name)
		assertNotNull(recipe.bindings.image)
		// No sampler, so nothing to prompt: the tool must not demand a prompt for
		// a recipe that has nowhere to put one.
		assertNull(recipe.bindings.prompt)
	}

	@Test
	fun `an empty or unknown choice produces nothing rather than a broken recipe`() {
		assertNull(ComfyTemplates.json("img2img-portrait", " "))
		assertNull(ComfyTemplates.json("not-a-template", "x"))
		assertTrue(ComfyTemplates.all.isNotEmpty())
		for (template in ComfyTemplates.all) {
			assertNotNull(ComfyTemplates.byId(template.id))
			assertNotNull(ComfyTemplates.json(template.id, "value.safetensors"))
		}
	}
}
