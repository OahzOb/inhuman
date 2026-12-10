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
	fun `every knob the tool takes is carried, not approximated`() {
		// The first version carried four fields and told the user the rest were
		// "not available". The dialog grew the fields instead: a copy that renders a
		// different image is worse than no copy.
		val seed = ComfyManualSeed.parse(
			"""{"recipe":"r","prompt":"p","negative":"bad hands","lora":"style.safetensors",
			    "lora_strength":0.7,"steps":24,"cfg":4.5,
			    "checkpoint":"noobai-xl-vpred.safetensors","checkpoint2":"wai.safetensors",
			    "path":"art/final.png"}""",
		)!!
		assertEquals("bad hands", seed.negative)
		assertEquals("style.safetensors", seed.lora)
		assertEquals(0.7, seed.loraStrength!!, 0.001)
		assertEquals(24, seed.steps)
		assertEquals(4.5, seed.cfg!!, 0.001)
		assertEquals("noobai-xl-vpred.safetensors", seed.checkpoint)
		assertEquals("wai.safetensors", seed.secondCheckpoint)
		assertEquals("art/final.png", seed.path)
		assertTrue("nothing is left behind: ${seed.unavailable}", seed.unavailable.isEmpty())
	}

	@Test
	fun `the mask is the one thing a copy still cannot carry`() {
		// It needs an uploaded mask image and the form has no picker for one, so it is
		// named rather than dropped.
		val seed = ComfyManualSeed.parse(
			"""{"recipe":"inpaint-rect","prompt":"p","mask":"0.3,0.1,0.4,0.4"}""",
		)
		assertEquals(listOf("mask"), seed!!.unavailable)
	}

	@Test
	fun `a call whose arguments arrived wrapped is still readable`() {
		// What the device actually stores, from the uploaded conversation:
		// {"arguments":"{\"count\":3,\"prompt\":\"…\",\"recipe\":\"…\"}"}
		// The engine unwraps this before executing, but the stored call keeps what the
		// model wrote, so reading the top level found no prompt and the edit action
		// never appeared.
		val inner = """{"recipe":"illustrious-hires","prompt":"1girl","count":3}"""
		val wrapped = """{"arguments":${kotlinx.serialization.json.JsonPrimitive(inner)}}"""
		val seed = ComfyManualSeed.parse(wrapped)
		assertEquals("illustrious-hires", seed!!.recipe)
		assertEquals("1girl", seed.prompt)
	}

	@Test
	fun `an empty or unparsable call is not a seed`() {
		assertNull(ComfyManualSeed.parse(""))
		assertNull(ComfyManualSeed.parse("not json"))
		assertNull(ComfyManualSeed.parse("""{"recipe":"r"}"""))
		assertNull(ComfyManualSeed.parse("""{"prompt":"p"}"""))
	}
}
