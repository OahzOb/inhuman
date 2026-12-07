package com.inhuman.core.ai.provider.comfy

import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The recipe is the unit a user or a model hands the app, so everything that can
 * go wrong with it is pinned here rather than discovered on a device: a graph
 * with a class the model may not use, a binding pointing at an input that does
 * not exist, a size outside what a phone should ask a GPU for.
 */
class ComfyRecipeTest {

	private val graph = """
		{
		  "4": {"class_type": "CheckpointLoaderSimple",
		        "inputs": {"ckpt_name": "wai.safetensors"}},
		  "6": {"class_type": "CLIPTextEncode", "inputs": {"text": "x", "clip": ["4", 1]}},
		  "7": {"class_type": "CLIPTextEncode", "inputs": {"text": "y", "clip": ["4", 1]}},
		  "5": {"class_type": "EmptyLatentImage", "inputs": {"width": 512, "height": 512, "batch_size": 1}},
		  "3": {"class_type": "KSampler", "inputs": {"seed": 1, "steps": 28, "cfg": 6.5,
		        "sampler_name": "dpmpp_2m", "scheduler": "karras", "denoise": 1.0,
		        "model": ["4", 0], "positive": ["6", 0], "negative": ["7", 0],
		        "latent_image": ["5", 0]}},
		  "8": {"class_type": "VAEDecode", "inputs": {"samples": ["3", 0], "vae": ["4", 2]}},
		  "9": {"class_type": "SaveImage", "inputs": {"filename_prefix": "x", "images": ["8", 0]}}
		}
	""".trimIndent()

	private fun recipeJson(bindings: String = "", extra: String = ""): String =
		"""{"name":"wai","workflow":$graph$bindings$extra}"""

	private fun parse(raw: String, source: ComfyRecipeSource = ComfyRecipeSource.Model) =
		ComfyRecipeCodec.parse(raw, source)

	private fun ok(raw: String, source: ComfyRecipeSource = ComfyRecipeSource.Model): ComfyRecipe {
		val result = parse(raw, source)
		assertTrue("expected Ok, got $result", result is ComfyRecipeResult.Ok)
		return (result as ComfyRecipeResult.Ok).recipe
	}

	private fun problems(raw: String, source: ComfyRecipeSource = ComfyRecipeSource.Model): List<String> {
		val result = parse(raw, source)
		assertTrue("expected Invalid, got $result", result is ComfyRecipeResult.Invalid)
		return (result as ComfyRecipeResult.Invalid).reasons
	}

	@Test
	fun `a conventional graph infers its slots`() {
		val recipe = ok(recipeJson())
		assertEquals("6", recipe.bindings.prompt?.node)
		assertEquals("text", recipe.bindings.prompt?.input)
		assertEquals("7", recipe.bindings.negative?.node)
		assertEquals("5", recipe.bindings.width?.node)
		assertEquals("5", recipe.bindings.height?.node)
		assertEquals("3", recipe.bindings.seed?.node)
		assertNull("no LoadImage in this graph", recipe.bindings.image)
		assertEquals(7, recipe.nodeIds.size)
	}

	@Test
	fun `explicit bindings win over inference`() {
		val recipe = ok(
			recipeJson(""","bindings":{"prompt":["6","text"],"seed":["3","seed"],"width":["5","width"],"height":["5","height"]}"""),
		)
		assertEquals("6", recipe.bindings.prompt?.node)
		assertNull("negative was not declared", recipe.bindings.negative)
	}

	@Test
	fun `a binding to an input the node does not have is refused`() {
		val reasons = problems(
			recipeJson(""","bindings":{"prompt":["3","text"]}"""),
		)
		assertTrue(reasons.toString(), reasons.any { "prompt points at 3.text" in it })
	}

	@Test
	fun `a binding to a node that does not exist is refused`() {
		val reasons = problems(recipeJson(""","bindings":{"prompt":["99","text"]}"""))
		assertTrue(reasons.toString(), reasons.any { "does not exist" in it })
	}

	@Test
	fun `a model recipe may only use allowlisted classes`() {
		val custom = graph.replaceFirst("SaveImage", "SaveImage") .replace(
			""""8": {"class_type": "VAEDecode"""",
			""""8": {"class_type": "SomeCustomNode"""",
		)
		val reasons = problems("""{"name":"x","workflow":$custom}""")
		assertTrue(reasons.toString(), reasons.any { "SomeCustomNode" in it && "allowed list" in it })
	}

	@Test
	fun `a user-imported recipe may use any class`() {
		val custom = graph.replace(
			""""8": {"class_type": "VAEDecode"""",
			""""8": {"class_type": "SomeCustomNode"""",
		)
		val recipe = ok("""{"name":"x","workflow":$custom}""", ComfyRecipeSource.User)
		assertTrue("SomeCustomNode" in recipe.classes())
	}

	@Test
	fun `exactly one SaveImage is required`() {
		assertTrue(problems("""{"name":"x","workflow":{"4":{"class_type":"CheckpointLoaderSimple","inputs":{}}}}""")
			.any { "no SaveImage" in it })
		val twoOutputs = """
			{"9":{"class_type":"SaveImage","inputs":{"images":[]}},
			 "10":{"class_type":"SaveImage","inputs":{"images":[]}}}
		""".trimIndent()
		val reasons = problems("""{"name":"x","workflow":$twoOutputs}""")
		assertTrue(reasons.toString(), reasons.any { "SaveImage nodes" in it })
	}

	@Test
	fun `the node cap is enforced`() {
		val big = (1..45).joinToString(",") { id ->
			""""$id":{"class_type":"CLIPTextEncode","inputs":{"text":"x","clip":["1",1]}}"""
		}
		val reasons = problems("""{"name":"x","workflow":{"1":{"class_type":"SaveImage","inputs":{}},$big}}""")
		assertTrue(reasons.toString(), reasons.any { "limit" in it })
	}

	@Test
	fun `the default size is clamped to something a phone should ask for`() {
		val reasons = problems("""{"name":"x","width":4096,"height":512,"workflow":$graph}""")
		assertTrue(reasons.toString(), reasons.any { "outside" in it })
	}

	@Test
	fun `a bare API workflow is accepted as a recipe`() {
		// What a user pastes without the wrapper: the graph alone.
		val recipe = ok(graph)
		assertEquals("recipe", recipe.name)
		assertNotNull(recipe.bindings.prompt)
	}

	@Test
	fun `nonsense is refused with a reason`() {
		assertTrue(problems("not json").any { "JSON" in it })
		assertTrue(problems("""{"name":"x"}""").any { "workflow" in it })
	}

	@Test
	fun `building a workflow writes the slots and forces the output name`() {
		val recipe = ok(
			recipeJson(""","bindings":{"prompt":["6","text"],"negative":["7","text"],"width":["5","width"],"height":["5","height"],"seed":["3","seed"]}"""),
		)
		val built = ComfyWorkflowBuilder.build(
			recipe = recipe,
			prompt = "a red fox",
			width = 832,
			height = 1216,
			seed = 42,
			negative = "blurry",
			filenamePrefix = "comfy/run1",
		)
		val prompt = built["6"]!!.jsonObject["inputs"]!!.jsonObject
		assertEquals("a red fox", prompt["text"]!!.jsonPrimitive.content)
		assertEquals("blurry", built["7"]!!.jsonObject["inputs"]!!.jsonObject["text"]!!.jsonPrimitive.content)
		assertEquals(832, built["5"]!!.jsonObject["inputs"]!!.jsonObject["width"]!!.jsonPrimitive.content.toInt())
		assertEquals(42, built["3"]!!.jsonObject["inputs"]!!.jsonObject["seed"]!!.jsonPrimitive.content.toInt())
		assertEquals(
			"comfy/run1",
			built["9"]!!.jsonObject["inputs"]!!.jsonObject["filename_prefix"]!!.jsonPrimitive.content,
		)
		// The stored recipe is untouched: a call cannot leave a half-written recipe.
		assertEquals("x", recipe.workflow["6"]!!.jsonObject["inputs"]!!.jsonObject["text"]!!.jsonPrimitive.content)
	}

	@Test
	fun `size strings parse and are bounded`() {
		assertEquals(832 to 1216, ComfyWorkflowBuilder.parseSize("832*1216"))
		assertEquals(832 to 1216, ComfyWorkflowBuilder.parseSize("832x1216"))
		assertNull(ComfyWorkflowBuilder.parseSize("wide"))
		assertNull(ComfyWorkflowBuilder.parseSize("100*100"))
		assertNull(ComfyWorkflowBuilder.parseSize("4096*4096"))
	}

	@Test
	fun `the encoded recipe round-trips`() {
		val recipe = ok(recipeJson(""","bindings":{"prompt":["6","text"]}"""))
		val again = ok(ComfyRecipeCodec.encode(recipe))
		assertEquals(recipe.name, again.name)
		assertEquals(recipe.bindings.prompt, again.bindings.prompt)
		assertEquals(recipe.workflow.toString(), again.workflow.toString())
	}

	@Test
	fun `the description names the nodes and the slots`() {
		val recipe = ok(recipeJson(""","bindings":{"prompt":["6","text"]}"""))
		val text = ComfyRecipeCodec.describe(recipe)
		assertTrue(text, "KSampler" in text)
		assertTrue(text, "prompt→6.text" in text)
	}
}
