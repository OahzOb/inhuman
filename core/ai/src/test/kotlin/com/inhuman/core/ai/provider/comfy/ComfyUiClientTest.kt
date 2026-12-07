package com.inhuman.core.ai.provider.comfy

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress

/**
 * The ComfyUI client against a loopback server: no GPU, no uptime dependency.
 *
 * What is pinned here is the part that is easy to get wrong and invisible on a
 * device -- that `/prompt`'s `node_errors` becomes a sentence naming the node,
 * that a job which is not finished yet is `Pending` rather than a failure, and
 * that `/object_info` is asked per class (the whole document is megabytes on a
 * machine with custom nodes).
 */
class ComfyUiClientTest {

	private lateinit var server: HttpServer
	private lateinit var client: ComfyUiClient
	private val seen = mutableListOf<String>()

	@Before
	fun start() {
		server = HttpServer.create(InetSocketAddress("localhost", 0), 0)
		server.createContext("/") { exchange ->
			val path = exchange.requestURI.path
			val query = exchange.requestURI.query.orEmpty()
			seen += "$path?$query"
			val body = exchange.requestBody.readBytes().toString(Charsets.UTF_8)
			val (status, payload) = respond(path, query, body)
			val bytes = payload.toByteArray(Charsets.UTF_8)
			exchange.responseHeaders.add("Content-Type", "application/json")
			exchange.sendResponseHeaders(status, bytes.size.toLong())
			exchange.responseBody.use { it.write(bytes) }
		}
		server.start()
		client = ComfyUiClient("http://localhost:${server.address.port}")
	}

	@After
	fun stop() {
		server.stop(0)
	}

	private fun respond(path: String, query: String, body: String): Pair<Int, String> = when {
		path == "/prompt" && body.contains("BAD") -> 400 to """
			{"error":"Prompt outputs failed validation",
			 "node_errors":{"6":{"class_type":"CLIPTextEncode",
			 "errors":[{"message":"bad input"}]}}}
		""".trimIndent()
		path == "/prompt" -> 200 to """{"prompt_id":"p1","number":2,"node_errors":{}}"""
		path == "/history/p1" -> 200 to """
			{"p1":{"status":{"status_str":"success","completed":true,
			  "messages":[["execution_start",{"timestamp":1000}],
			              ["execution_success",{"timestamp":8750}]]},
			  "outputs":{"9":{"images":[{"filename":"img.png","subfolder":"comfy","type":"output"}]}}}}
		""".trimIndent()
		path == "/history/p2" -> 200 to """{}"""
		path == "/view" -> 200 to "PNGDATA"
		path == "/queue" -> 200 to """{"queue_running":[[0,"a"]],"queue_pending":[[1,"b"],[2,"c"]]}"""
		path == "/interrupt" -> 200 to "{}"
		path == "/upload/image" && body.contains("BOOM") -> 500 to """{}"""
		path == "/upload/image" -> 200 to """{"name":"in-1.png","subfolder":""}"""
		path == "/object_info/UpscaleModelLoader" -> 200 to """
			{"UpscaleModelLoader":{"input":{"required":{"model_name":[["4x-UltraSharp.pth"]]}}}}
		""".trimIndent()
		path == "/object_info/KSampler" -> 200 to """
			{"KSampler":{"input":{"required":{"seed":["INT",{}],
			  "steps":["INT",{}],"cfg":["FLOAT",{}],"sampler_name":[["euler"],{}],
			  "scheduler":[["normal"],{}],"denoise":["FLOAT",{}],
			  "model":["MODEL",{}],"positive":["CONDITIONING",{}],
			  "negative":["CONDITIONING",{}],"latent_image":["LATENT",{}]},
			  "optional":{"add_noise":["BOOL",{}]}}}}
		""".trimIndent()
		path == "/object_info/NotHere" -> 404 to """{}"""
		path == "/object_info/Boom" -> 500 to """{}"""
		else -> 404 to """{}"""
	}

	private fun workflow(prompt: String = "ok") = Json.parseToJsonElement(
		"""{"6":{"class_type":"CLIPTextEncode","inputs":{"text":"$prompt","clip":["4",1]}},
		   "3":{"class_type":"KSampler","inputs":{"seed":1}},
		   "9":{"class_type":"SaveImage","inputs":{"images":[]}}}""".trimIndent(),
	).jsonObject

	@Test
	fun `submit returns the prompt id and its queue number`() = runBlocking {
		val submitted = client.submit(workflow())
		assertEquals("p1", submitted.promptId)
		assertEquals(2.0, submitted.number!!, 0.001)
	}

	@Test
	fun `a refused graph reports the node and the input`() = runBlocking {
		val failure = runCatching { client.submit(workflow("BAD")) }.exceptionOrNull()
		assertNotNull(failure)
		val message = failure!!.message.orEmpty()
		assertTrue(message, "node 6" in message)
		assertTrue(message, "CLIPTextEncode" in message)
		assertTrue(message, "bad input" in message)
	}

	@Test
	fun `a finished job carries its image and duration`() = runBlocking {
		val run = client.run("p1")
		assertTrue(run is ComfyRun.Completed)
		val completed = run as ComfyRun.Completed
		assertEquals("img.png", completed.images.single().filename)
		assertEquals("comfy", completed.images.single().subfolder)
		assertEquals(7.75, completed.seconds!!, 0.01)
	}

	@Test
	fun `a job still in the queue is pending, not a failure`() = runBlocking {
		assertEquals(ComfyRun.Pending, client.run("p2"))
	}

	@Test
	fun `image bytes come from view`() = runBlocking {
		val bytes = client.image(ComfyImage("img.png", "comfy", "output"))
		assertEquals("PNGDATA", bytes.toString(Charsets.UTF_8))
		assertTrue(seen.any { it.startsWith("/view?filename=img.png") })
	}

	@Test
	fun `a node schema lists the inputs a recipe may bind`() = runBlocking {
		val schema = client.nodeSchema("KSampler")
		assertNotNull(schema)
		assertTrue("seed" in schema!!.inputNames)
		assertTrue("add_noise" in schema.inputNames)
		assertEquals(null, client.nodeSchema("NotHere"))
	}

	@Test
	fun `queue depth counts running and pending`() = runBlocking {
		assertEquals(3, client.queueDepth())
	}

	@Test
	fun `interrupt posts and reports success`() = runBlocking {
		assertTrue(client.interrupt())
	}

	@Test
	fun `validation names a class the server does not have`() = runBlocking {
		val graph = Json.parseToJsonElement(
			"""{"5":{"class_type":"NotHere","inputs":{}},
			   "9":{"class_type":"SaveImage","inputs":{"images":[]}}}""",
		).jsonObject
		val recipe = (ComfyRecipeCodec.parse(
			"""{"workflow":$graph}""",
			ComfyRecipeSource.User,
		) as ComfyRecipeResult.Ok).recipe
		val problems = client.validate(recipe)
		assertTrue(problems.toString(), problems.any { "NotHere" in it })
	}

	@Test
	fun `an unreachable server is not reported as a missing node`() = runBlocking {
		// A 5xx (or a timeout) means "cannot reach", not "this ComfyUI has no
		// such class": the second sentence sends the user to edit a recipe that
		// was never the problem.
		val graph = Json.parseToJsonElement(
			"""{"5":{"class_type":"Boom","inputs":{}},
			   "9":{"class_type":"SaveImage","inputs":{"images":[]}}}""",
		).jsonObject
		val recipe = (ComfyRecipeCodec.parse(
			"""{"workflow":$graph}""",
			ComfyRecipeSource.User,
		) as ComfyRecipeResult.Ok).recipe
		val failure = runCatching { client.validate(recipe) }.exceptionOrNull()
		assertNotNull(failure)
		val message = failure!!.message.orEmpty()
		assertTrue(message, "cannot reach" in message)
		assertTrue(message, "Boom" in message || "HTTP 500" in message)
	}

	@Test
	fun `an uploaded input image binds the name the server returns`() = runBlocking {
		// img2img and reference recipes need a file in the server's input folder,
		// and the name must be the server's: ComfyUI renames a collision.
		assertEquals("in-1.png", client.uploadImage(ByteArray(8), "portrait.png"))
	}

	@Test
	fun `an upload the server refuses is an error, not a silent name`() = runBlocking {
		val failure = runCatching { client.uploadImage("BOOM".toByteArray(), "x.png") }
			.exceptionOrNull()
		assertNotNull(failure)
		assertTrue(failure!!.message.orEmpty().contains("refused the input image"))
	}

	@Test
	fun `upscale models are listed like checkpoints`() = runBlocking {
		assertEquals(listOf("4x-UltraSharp.pth"), client.upscaleModels())
	}

	@Test
	fun `validation names a bound input the class does not have`() = runBlocking {
		// The graph declares `text` on the node, so structural validation passes;
		// only the server's schema can say that a KSampler has no such input.
		val graph = Json.parseToJsonElement(
			"""{"3":{"class_type":"KSampler","inputs":{"seed":1,"text":"x"}},
			   "9":{"class_type":"SaveImage","inputs":{"images":[]}}}""",
		).jsonObject
		val recipe = (ComfyRecipeCodec.parse(
			"""{"workflow":$graph,"bindings":{"prompt":["3","text"]}}""",
			ComfyRecipeSource.User,
		) as ComfyRecipeResult.Ok).recipe
		val problems = client.validate(recipe)
		assertTrue(problems.toString(), problems.any { "3.text" in it })
	}
}
