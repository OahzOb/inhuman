package com.inhuman.core.ai.provider.comfy

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Inserting a LoRA between the checkpoint and its consumers.
 *
 * The rewrite is where this can go wrong silently: a link that still points at the
 * checkpoint means the LoRA is loaded and **not used**, which looks exactly like a
 * LoRA that does nothing. So these assert on the links, not on the node existing.
 */
class ComfyLoraInjectionTest {

	private fun workflow(json: String): JsonObject = Json.parseToJsonElement(json).jsonObject

	private val graph = """
		{"1":{"class_type":"CheckpointLoaderSimple","inputs":{"ckpt_name":"a.safetensors"}},
		 "2":{"class_type":"CLIPTextEncode","inputs":{"text":"p","clip":["1",1]}},
		 "3":{"class_type":"KSampler","inputs":{"model":["1",0],"positive":["2",0],"latent_image":["2",0]}},
		 "4":{"class_type":"SaveImage","inputs":{"filename_prefix":"x","images":["3",0]}}}
	""".trimIndent()

	private fun target(built: JsonObject, node: String, input: String): String {
		val array = built[node]!!.jsonObject["inputs"]!!.jsonObject[input]!!.jsonArray
		return array[0].jsonPrimitive.content + ":" + array[1].jsonPrimitive.content
	}

	private fun injected(outcome: ComfyLoraInjection.Outcome): String {
		assertTrue("expected an injected node, got $outcome", outcome is ComfyLoraInjection.Outcome.Injected)
		return (outcome as ComfyLoraInjection.Outcome.Injected).nodeId
	}

	@Test
	fun `consumers of the checkpoint are pointed at the new node`() {
		val (built, outcome) = ComfyLoraInjection.apply(workflow(graph), "style.safetensors", 0.8)
		val id = injected(outcome)
		assertEquals("$id:0", target(built, "3", "model"))
		assertEquals("$id:1", target(built, "2", "clip"))

		val lora = built[id]!!.jsonObject
		assertEquals("LoraLoader", lora["class_type"]!!.jsonPrimitive.content)
		val inputs = lora["inputs"]!!.jsonObject
		assertEquals("style.safetensors", inputs["lora_name"]!!.jsonPrimitive.content)
		assertEquals(0.8, inputs["strength_model"]!!.jsonPrimitive.content.toDouble(), 0.001)
		assertEquals(0.8, inputs["strength_clip"]!!.jsonPrimitive.content.toDouble(), 0.001)
	}

	@Test
	fun `the new node reads from the checkpoint itself`() {
		val (built, outcome) = ComfyLoraInjection.apply(workflow(graph), "x.safetensors")
		val id = injected(outcome)
		assertEquals("1:0", target(built, id, "model"))
		assertEquals("1:1", target(built, id, "clip"))
	}

	@Test
	fun `a graph with no checkpoint is left alone`() {
		val plain = """{"1":{"class_type":"SaveImage","inputs":{"images":["2",0]}}}"""
		val (built, outcome) = ComfyLoraInjection.apply(workflow(plain), "x.safetensors")
		assertEquals(ComfyLoraInjection.Outcome.NoCheckpoint, outcome)
		assertEquals(1, built.size)
	}

	@Test
	fun `an empty name injects nothing`() {
		val (_, outcome) = ComfyLoraInjection.apply(workflow(graph), "  ")
		assertTrue(outcome is ComfyLoraInjection.Outcome.Rejected)
	}

	@Test
	fun `an existing chain keeps working and the new lora sits nearest the checkpoint`() {
		val chained = """
			{"1":{"class_type":"CheckpointLoaderSimple","inputs":{"ckpt_name":"a.safetensors"}},
			 "2":{"class_type":"LoraLoader","inputs":{"model":["1",0],"clip":["1",1],
			   "lora_name":"old.safetensors","strength_model":1.0,"strength_clip":1.0}},
			 "3":{"class_type":"KSampler","inputs":{"model":["2",0],"latent_image":["2",0]}}}
		""".trimIndent()
		val (built, outcome) = ComfyLoraInjection.apply(workflow(chained), "new.safetensors")
		val id = injected(outcome)
		assertEquals("$id:0", target(built, "2", "model"))
		assertEquals("2:0", target(built, "3", "model"))
		assertNotNull(built["2"])
	}
}
