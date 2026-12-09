package com.inhuman.core.ai.provider.comfy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Both combo shapes ComfyUI has shipped.
 *
 * The bug this pins: the parser knew only the old shape, so `loras:` and
 * `upscale models:` read as "none installed" while the files were on disk, and the
 * model never reached for a LoRA it was told did not exist.
 */
class ComfyModelListTest {

	private fun payload(entry: String) = """
		{"CheckpointLoaderSimple": {"input": {"required": {"ckpt_name": $entry}}}}
	""".trimIndent()

	@Test
	fun `the old shape is a plain array of names`() {
		val raw = payload("""[["a.safetensors", "b.safetensors"], {"tooltip": "x"}]""")
		assertEquals(
			listOf("a.safetensors", "b.safetensors"),
			ComfyModelList.parse(raw, "CheckpointLoaderSimple", "ckpt_name"),
		)
	}

	@Test
	fun `the new shape keeps the names under options`() {
		val raw = payload("""["COMBO", {"multiselect": false, "options": ["RealESRGAN_x4plus.pth"]}]""")
		assertEquals(
			listOf("RealESRGAN_x4plus.pth"),
			ComfyModelList.parse(raw, "CheckpointLoaderSimple", "ckpt_name"),
		)
	}

	@Test
	fun `the list is found by name, not by position`() {
		// The real shape of LoraLoader: two link inputs come first, and lora_name (the
		// only one holding files) is third. Reading positionally reported five installed
		// LoRAs as "none installed".
		val raw = """
			{"LoraLoader": {"input": {"required": {
				"model": ["MODEL", {"tooltip": "m"}],
				"clip": ["CLIP", {"tooltip": "c"}],
				"lora_name": [["a.safetensors", "b.safetensors"], {"tooltip": "l"}],
				"strength_model": ["FLOAT", {"default": 1.0}]
			}}}}
		""".trimIndent()
		assertEquals(
			listOf("a.safetensors", "b.safetensors"),
			ComfyModelList.parse(raw, "LoraLoader", "lora_name"),
		)
	}

	@Test
	fun `a class the server does not describe is null, not empty`() {
		assertNull(ComfyModelList.parse("""{}""", "LoraLoader", "lora_name"))
		assertNull(ComfyModelList.parse("not json", "LoraLoader", "lora_name"))
	}

	@Test
	fun `a combo with no files is empty, not null`() {
		val raw = payload("""["COMBO", {"options": []}]""")
		assertEquals(emptyList<String>(), ComfyModelList.parse(raw, "CheckpointLoaderSimple", "ckpt_name"))
	}

	@Test
	fun `a type with no options object reads as empty rather than failing`() {
		// An input that is a link type ("MODEL", …) cannot hold file names; the caller
		// only asks about loaders, so empty is the honest answer.
		val raw = payload("""["MODEL", {"tooltip": "x"}]""")
		assertEquals(emptyList<String>(), ComfyModelList.parse(raw, "CheckpointLoaderSimple", "ckpt_name"))
	}
}
