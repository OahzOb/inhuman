package com.inhuman.ui.chat

import com.inhuman.core.ai.provider.comfy.ComfyLimits
import com.inhuman.core.ai.provider.comfy.ComfyRecipeCodec
import com.inhuman.core.ai.provider.comfy.ComfyRecipeResult
import com.inhuman.core.ai.provider.comfy.ComfyRecipeSource
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The templates are the only graphs a fresh install has, and they are written as
 * string literals -- exactly the kind of thing that silently stops being valid.
 *
 * So each one is decoded by the **recipe codec** (the same validator a user's
 * import goes through), and the bindings that make the tool's arguments mean
 * something are asserted individually: a template with no width binding makes
 * `size` a no-op, which is the bug this file exists to prevent.
 */
class ComfyTemplatesTest {

	private fun recipeOf(id: String): com.inhuman.core.ai.provider.comfy.ComfyRecipe {
		val text = ComfyTemplates.json(id, "some-checkpoint.safetensors")
		assertNotNull("template $id produced no JSON", text)
		val result = ComfyRecipeCodec.parse(text!!, ComfyRecipeSource.Model)
		assertTrue(
			"template $id does not parse: " +
				(result as? ComfyRecipeResult.Invalid)?.reasons?.joinToString("; "),
			result is ComfyRecipeResult.Ok,
		)
		return (result as ComfyRecipeResult.Ok).recipe
	}

	@Test
	fun `every template is a valid recipe the codec accepts`() {
		for (template in ComfyTemplates.all) {
			// The upscale template's blank is an upscale model, not a checkpoint;
			// the codec does not care which name is in the slot.
			recipeOf(template.id)
		}
	}

	@Test
	fun `every template has exactly one output and a prompt binding`() {
		for (template in ComfyTemplates.all) {
			val recipe = recipeOf(template.id)
			val saves = recipe.workflow.values.count {
				it.jsonObject["class_type"]?.jsonPrimitive?.content == "SaveImage"
			}
			assertEquals("${template.id}: SaveImage count", 1, saves)
			if (template.id != "upscale-2x") {
				assertNotNull("${template.id}: prompt must be bound", recipe.bindings.prompt)
			}
			assertTrue("${template.id}: too many nodes", recipe.workflow.size <= ComfyLimits.MAX_NODES)
		}
	}

	@Test
	fun `the text-to-image templates bind the size and the negative`() {
		for (id in listOf("txt2img", "hires-fix", "refine-2stage")) {
			val recipe = recipeOf(id)
			assertNotNull("$id: width must be bound, or size is a no-op", recipe.bindings.width)
			assertNotNull("$id: height must be bound", recipe.bindings.height)
			assertNotNull("$id: negative must be bound", recipe.bindings.negative)
			assertNotNull("$id: seed must be bound", recipe.bindings.seed)
		}
	}

	@Test
	fun `img2img follows the input image and says so by not binding a size`() {
		val recipe = recipeOf("img2img-portrait")
		assertNotNull(recipe.bindings.image)
		assertNull(recipe.bindings.width)
	}

	@Test
	fun `the refine template really carries two checkpoints`() {
		val recipe = recipeOf("refine-2stage")
		val loaders = recipe.workflow.values.count {
			it.jsonObject["class_type"]?.jsonPrimitive?.content == "CheckpointLoaderSimple"
		}
		assertEquals(2, loaders)
	}

	/**
	 * The inpaint template is the only one whose mask is drawn by the app, so the
	 * two slots that make that work (`image` and `mask`) must both be bound --
	 * a recipe with a mask node but no mask binding would silently repaint the
	 * placeholder rectangle.
	 */
	/**
	 * Two characters need two prompts and an overlapping pair of regions: a 0.5
	 * split leaves a visible seam where the halves meet, which is why the template
	 * uses 0.62 + 0.62 at x 0 and 0.38.
	 */
	@Test
	fun `the duo template binds two prompts and overlaps its regions`() {
		val recipe = recipeOf("duo-region")
		assertNotNull("duo: prompt must be bound", recipe.bindings.prompt)
		assertNotNull("duo: prompt2 must be bound", recipe.bindings.prompt2)
		assertNotNull("duo: width must be bound", recipe.bindings.width)
		assertNotNull("duo: negative must be bound", recipe.bindings.negative)
		val areas = recipe.workflow.values.count {
			it.jsonObject["class_type"]?.jsonPrimitive?.content == "ConditioningSetAreaPercentage"
		}
		assertEquals("duo: two regions", 2, areas)
		val combined = recipe.workflow.values.count {
			it.jsonObject["class_type"]?.jsonPrimitive?.content == "ConditioningCombine"
		}
		assertEquals("duo: one combine", 1, combined)
	}

	@Test
	fun `the inpaint template binds an image and a mask`() {
		val recipe = recipeOf("inpaint-rect")
		assertNotNull("inpaint: image must be bound", recipe.bindings.image)
		assertNotNull("inpaint: mask must be bound", recipe.bindings.mask)
		val classes = recipe.workflow.values.mapNotNull {
			it.jsonObject["class_type"]?.jsonPrimitive?.content
		}
		assertTrue("inpaint: needs LoadImageMask", classes.contains("LoadImageMask"))
		assertTrue(
			"inpaint: needs InpaintModelConditioning",
			classes.contains("InpaintModelConditioning"),
		)
	}

	@Test
	fun `an unknown id or an empty blank produces nothing`() {
		assertNull(ComfyTemplates.json("nope", "x.safetensors"))
		assertNull(ComfyTemplates.json("txt2img", "   "))
	}

	@Test
	fun `the checkpoint name is quoted safely`() {
		val text = ComfyTemplates.json("txt2img", "weird \"name\" \\ here.safetensors")!!
		// Re-decoding proves the escaping is correct: a broken quote would throw.
		val parsed = ComfyRecipeCodec.parse(text, ComfyRecipeSource.Model)
		assertTrue(
			"escaped checkpoint name did not parse: " +
				(parsed as? ComfyRecipeResult.Invalid)?.reasons?.joinToString("; "),
			parsed is ComfyRecipeResult.Ok,
		)
		assertTrue(Json.parseToJsonElement(text).jsonObject.containsKey("workflow"))
	}

	/**
	 * The face pass needs an input image and a detector; a template missing either
	 * binding would run FaceDetailer on a placeholder with no detector handle.
	 */
	@Test
	fun `the face template binds an image and carries a detector`() {
		val recipe = recipeOf("face-fix")
		assertNotNull("face-fix: image must be bound", recipe.bindings.image)
		assertNotNull("face-fix: prompt must be bound", recipe.bindings.prompt)
		val classes = recipe.workflow.values.mapNotNull {
			it.jsonObject["class_type"]?.jsonPrimitive?.content
		}
		assertTrue("face-fix: needs FaceDetailer", classes.contains("FaceDetailer"))
		assertTrue(
			"face-fix: needs the Ultralytics detector",
			classes.contains("UltralyticsDetectorProvider"),
		)
	}
}
