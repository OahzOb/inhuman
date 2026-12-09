package com.inhuman.core.ai.provider.comfy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.serialization.json.Json

/**
 * Which files a recipe names, and which list each one is checked against.
 *
 * This is the pre-flight check's eyes: a recipe can be a legal graph that names a
 * checkpoint the server has never seen, and the server's own complaint arrives
 * only after the job was queued. If this reads the wrong input, the check either
 * misses a missing file or warns about a file that is there.
 */
class ComfyRecipeModelsTest {

	private fun workflow(json: String) = Json.parseToJsonElement(json).let {
		check(it is kotlinx.serialization.json.JsonObject)
		it as kotlinx.serialization.json.JsonObject
	}

	@Test
	fun `a checkpoint is read from ckpt_name`() {
		val refs = ComfyRecipeModels.references(
			workflow("""{"1":{"class_type":"CheckpointLoaderSimple","inputs":{"ckpt_name":"a.safetensors"}}}"""),
		)
		assertEquals(
			listOf(ComfyRecipeModels.Reference("CheckpointLoaderSimple", "a.safetensors", ComfyRecipeModels.Kind.Checkpoint)),
			refs,
		)
	}

	@Test
	fun `upscale models and loras come from their own inputs`() {
		val refs = ComfyRecipeModels.references(
			workflow(
				"""
				{"1":{"class_type":"UpscaleModelLoader","inputs":{"model_name":"4x.pth"}},
				 "2":{"class_type":"LoraLoader","inputs":{"lora_name":"style.safetensors",
				   "model":["3",0],"clip":["3",1],"strength_model":0.7,"strength_clip":0.7}}}
				""".trimIndent(),
			),
		)
		assertEquals(
			listOf(
				ComfyRecipeModels.Reference("UpscaleModelLoader", "4x.pth", ComfyRecipeModels.Kind.UpscaleModel),
				ComfyRecipeModels.Reference("LoraLoader", "style.safetensors", ComfyRecipeModels.Kind.Lora),
			),
			refs,
		)
	}

	@Test
	fun `nodes that load nothing are ignored`() {
		val refs = ComfyRecipeModels.references(
			workflow(
				"""
				{"1":{"class_type":"LoadImage","inputs":{"image":"x.png"}},
				 "2":{"class_type":"KSampler","inputs":{"seed":1}},
				 "3":{"class_type":"CheckpointLoaderSimple","inputs":{}}}
				""".trimIndent(),
			),
		)
		assertTrue("nothing to check: $refs", refs.isEmpty())
	}

	@Test
	fun `the same file twice is checked once`() {
		val refs = ComfyRecipeModels.references(
			workflow(
				"""
				{"1":{"class_type":"LoraLoader","inputs":{"lora_name":"same.safetensors"}},
				 "2":{"class_type":"LoraLoader","inputs":{"lora_name":"same.safetensors"}}}
				""".trimIndent(),
			),
		)
		assertEquals(1, refs.size)
	}
}
