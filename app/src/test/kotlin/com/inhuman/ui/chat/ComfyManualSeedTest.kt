package com.inhuman.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Copying an agent's render call into the manual dialog.
 *
 * The parsing is the whole feature: if it drops the prompt or trims the recipe the
 * dialog opens on something the user then has to retype, which is worse than not
 * offering the button.
 */
class ComfyManualSeedTest {

	@Test
	fun `a text-to-image call carries prompt, recipe, size and seed`() {
		val seed = ComfyManualSeed.parse(
			"""{"recipe":"illustrious-hires","prompt":"1girl, silver hair",
			    "size":"832*1216","seed":12345,"path":"art/x.png"}""".trimIndent(),
		)
		assertEquals("1girl, silver hair", seed!!.prompt)
		assertEquals("illustrious-hires", seed.recipe)
		assertEquals("832*1216", seed.size)
		assertEquals(12345L, seed.seed)
	}

	@Test
	fun `an img2img call keeps its input image`() {
		val seed = ComfyManualSeed.parse(
			"""{"recipe":"img2img-portrait","prompt":"p","image":"art/in.png"}""",
		)
		assertEquals("art/in.png", seed!!.image)
	}

	@Test
	fun `fields the manual form cannot honour are named, not silently dropped`() {
		val seed = ComfyManualSeed.parse(
			"""{"recipe":"r","prompt":"p","negative":"bad hands","lora":"style.safetensors",
			    "steps":24,"cfg":4.5,"checkpoint":"noobai-xl-vpred.safetensors"}""",
		)
		val named = seed!!.unavailable
		assertTrue("negative", "negative" in named)
		assertTrue("lora", "lora" in named)
		assertTrue("steps", "steps" in named)
		assertTrue("cfg", "cfg" in named)
		assertTrue("checkpoint", "checkpoint" in named)
	}

	@Test
	fun `an empty or unparsable call is not a seed`() {
		assertNull(ComfyManualSeed.parse(""))
		assertNull(ComfyManualSeed.parse("not json"))
		assertNull(ComfyManualSeed.parse("""{"recipe":"r"}"""))
		assertNull(ComfyManualSeed.parse("""{"prompt":"p"}"""))
	}
}
