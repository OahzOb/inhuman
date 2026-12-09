package com.inhuman.core.ai.provider.comfy

import com.inhuman.core.common.diag.Diag
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.channelFlow
import okhttp3.MultipartBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/** One submitted prompt. [number] is ComfyUI's queue priority number. */
data class ComfySubmit(val promptId: String, val number: Double?)

/** One image a completed prompt wrote. */
data class ComfyImage(val filename: String, val subfolder: String, val type: String)

/** The state of a submitted prompt. */
sealed interface ComfyRun {
	data object Pending : ComfyRun
	data class Completed(val images: List<ComfyImage>, val seconds: Double?) : ComfyRun
	data class Failed(val message: String) : ComfyRun
}

/** A node schema as `/object_info` describes it, reduced to what is validated. */
data class ComfyNodeSchema(
	val className: String,
	/** Every input the server lists, required or optional (used by `inspect`). */
	val inputNames: Set<String>,
	/**
	 * The inputs the server refuses to run without.
	 *
	 * Kept apart from [inputNames] because they answer different questions: a
	 * recipe may legally omit an optional input, and refusing it for that would be
	 * a worse bug than the one the check exists for.
	 */
	val requiredNames: Set<String> = inputNames,
)

/**
 * The ComfyUI HTTP API, as much of it as this app uses.
 *
 * This is deliberately a *workflow runner* client, not an image API: it submits
 * a whole graph, waits for the queue, and fetches what the graph wrote. The
 * app's paid media tools talk to a fixed-schema vendor instead; the two are
 * different enough that sharing one client would have meant pretending.
 *
 * **It carries its own OkHttp client.** The chat client's
 * `HeaderTimeoutInterceptor` cancels a call that has not produced response
 * headers within 90 seconds -- fine for a token stream, fatal for a job that
 * sits in a queue behind someone else's image. Timeouts here are the job's, not
 * the transport's.
 */
class ComfyUiClient(
	private val baseUrl: String,
	private val client: OkHttpClient = defaultClient(),
) {

	private val root: String = baseUrl.trimEnd('/')

	/**
	 * This client's websocket identity.
	 *
	 * ComfyUI routes progress to the client that submitted the job, so the id
	 * sent with `/prompt` has to be the one the socket registers. A fixed
	 * "inhuman" would make two phones watch each other's images.
	 */
	private val clientId: String = "inhuman-" + java.util.UUID.randomUUID().toString().take(8)

	suspend fun systemStats(): Boolean = withContext(Dispatchers.IO) {
		runCatching {
			val request = Request.Builder().url("$root/system_stats").get().build()
			client.newCall(request).execute().use { it.isSuccessful }
		}.getOrDefault(false)
	}

	/**
	 * Submit one prompt.
	 *
	 * A 400 here is ComfyUI refusing the graph itself and it carries
	 * `node_errors`, which name the node and the input: that text is the useful
	 * half of the failure, so it is lifted into the exception rather than
	 * summarised as a status code.
	 */
	suspend fun submit(workflow: JsonObject): ComfySubmit = withContext(Dispatchers.IO) {
		val body = JsonObject(
			mapOf(
				"prompt" to workflow,
				"client_id" to kotlinx.serialization.json.JsonPrimitive(clientId),
			),
		)
		val request = Request.Builder()
			.url("$root/prompt")
			.header("Content-Type", "application/json")
			.post(body.toString().toRequestBody(JSON))
			.build()
		client.newCall(request).execute().use { response ->
			val text = response.body.string()
			val json = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()
			if (!response.isSuccessful) {
				val message = json?.let { nodeErrors(it) }
					?: text.take(300)
				throw ComfyUiException("ComfyUI refused the workflow: $message")
			}
			val parsed = json ?: throw ComfyUiException("ComfyUI returned no JSON")
			val id = parsed["prompt_id"]?.jsonPrimitive?.contentOrNull
				?: throw ComfyUiException("ComfyUI returned no prompt id")
			val number = parsed["number"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()
			ComfySubmit(id, number)
		}
	}

	/** One poll of a submitted prompt. */
	suspend fun run(promptId: String): ComfyRun = withContext(Dispatchers.IO) {
		val request = Request.Builder().url("$root/history/$promptId").get().build()
		client.newCall(request).execute().use { response ->
			if (!response.isSuccessful) return@withContext ComfyRun.Pending
			val json = runCatching {
				Json.parseToJsonElement(response.body.string()).jsonObject
			}.getOrNull() ?: return@withContext ComfyRun.Pending
			val record = json[promptId]?.jsonObject ?: return@withContext ComfyRun.Pending
			val status = record["status"]?.jsonObject
			if (status?.get("status_str")?.jsonPrimitive?.contentOrNull == "error") {
				return@withContext ComfyRun.Failed("ComfyUI reported an execution error")
			}
			if (status?.get("completed")?.jsonPrimitive?.contentOrNull != "true") {
				return@withContext ComfyRun.Pending
			}
			val images = record["outputs"]?.jsonObject?.values.orEmpty()
				.flatMap { node ->
					node.jsonObject["images"]?.jsonArray.orEmpty().mapNotNull { image ->
						val obj = runCatching { image.jsonObject }.getOrNull() ?: return@mapNotNull null
						val filename = obj["filename"]?.jsonPrimitive?.contentOrNull
							?: return@mapNotNull null
						ComfyImage(
							filename = filename,
							subfolder = obj["subfolder"]?.jsonPrimitive?.contentOrNull.orEmpty(),
							type = obj["type"]?.jsonPrimitive?.contentOrNull ?: "output",
						)
					}
				}
			if (images.isEmpty()) {
				return@withContext ComfyRun.Failed("the workflow finished without saving an image")
			}
			val seconds = status["messages"]?.jsonArray?.let { secondsFromMessages(it) }
			ComfyRun.Completed(images, seconds)
		}
	}

	/** The bytes of one output image. */
	suspend fun image(image: ComfyImage): ByteArray = withContext(Dispatchers.IO) {
		val url = buildString {
			append(root).append("/view?filename=")
			append(java.net.URLEncoder.encode(image.filename, "UTF-8"))
			append("&subfolder=").append(java.net.URLEncoder.encode(image.subfolder, "UTF-8"))
			append("&type=").append(java.net.URLEncoder.encode(image.type, "UTF-8"))
		}
		val request = Request.Builder().url(url).get().build()
		client.newCall(request).execute().use { response ->
			if (!response.isSuccessful) {
				throw ComfyUiException("ComfyUI could not serve ${image.filename} (HTTP ${response.code})")
			}
			response.body.bytes()
		}
	}

	/**
	 * Upload one image into ComfyUI's input folder and return the name to bind.
	 *
	 * `/upload/image` is the only way to put a file where a `LoadImage` node can
	 * name it, which is what img2img and every reference-based character recipe
	 * needs. The returned name is the server's, not ours: ComfyUI renames a
	 * collision, and binding a name we guessed would point the graph at a file
	 * that is not the one just written.
	 */
	suspend fun uploadImage(bytes: ByteArray, filename: String): String = withContext(Dispatchers.IO) {
		val body = MultipartBody.Builder()
			.setType(MultipartBody.FORM)
			.addFormDataPart("overwrite", "true")
			.addFormDataPart(
				"image",
				filename,
				bytes.toRequestBody("application/octet-stream".toMediaType()),
			)
			.build()
		val request = Request.Builder().url("$root/upload/image").post(body).build()
		client.newCall(request).execute().use { response ->
			if (!response.isSuccessful) {
				throw ComfyUiException("ComfyUI refused the input image (HTTP ${response.code})")
			}
			val json = runCatching {
				Json.parseToJsonElement(response.body.string()).jsonObject
			}.getOrNull()
			val name = json?.get("name")?.jsonPrimitive?.contentOrNull ?: filename
			val subfolder = json?.get("subfolder")?.jsonPrimitive?.contentOrNull.orEmpty()
			if (subfolder.isBlank()) name else "$subfolder/$name"
		}
	}

	/**
	 * One node's schema, or null when the server does not have that class.
	 *
	 * Per class rather than the whole `/object_info`, which is megabytes on a
	 * machine with custom nodes. This is the request that turns "it broke" into
	 * "this recipe needs a node your ComfyUI does not have".
	 */
	suspend fun nodeSchema(className: String): ComfyNodeSchema? = withContext(Dispatchers.IO) {
		val request = Request.Builder()
			.url("$root/object_info/${java.net.URLEncoder.encode(className, "UTF-8")}")
			.get()
			.build()
		client.newCall(request).execute().use { response ->
			// Only a 404 means "this server does not have that class". A
			// timeout, a refused connection or a 5xx is the server being
			// unreachable, and reporting those as "no such node" is how a
			// configuration mistake reads as a broken recipe -- which is exactly
			// what happened once, seven times over, in 147 seconds.
			if (response.code == 404) return@use null
			if (!response.isSuccessful) {
				throw ComfyUiException("ComfyUI answered HTTP ${response.code} for $className")
			}
			val json = Json.parseToJsonElement(response.body.string()).jsonObject
			val node = json[className]?.jsonObject ?: return@use null
			val input = node["input"]?.jsonObject
			val names = linkedSetOf<String>()
			for (section in listOf("required", "optional")) {
				input?.get(section)?.jsonObject?.keys?.let { names += it }
			}
			val required = linkedSetOf<String>()
			input?.get("required")?.jsonObject?.keys?.let { required += it }
			ComfyNodeSchema(className, names, required)
		}
	}

	/** The checkpoints this server can load, in its own order. */
	suspend fun checkpoints(): List<String> = modelList("CheckpointLoaderSimple")

	/** The upscale models installed on the server, for a hi-res recipe. */
	suspend fun upscaleModels(): List<String> = modelList("UpscaleModelLoader")

	/** The LoRAs this server can load. */
	suspend fun loras(): List<String> = modelList("LoraLoader")

	/**
	 * How many prompts are waiting plus running.
	 *
	 * The app does not queue anything itself: ComfyUI runs one prompt at a time
	 * per machine, and a second conversation's request is already behind this
	 * one. This number is for telling the user where their image is, not for
	 * scheduling.
	 */
	suspend fun queueDepth(): Int? = withContext(Dispatchers.IO) {
		runCatching {
			val request = Request.Builder().url("$root/queue").get().build()
			client.newCall(request).execute().use { response ->
				if (!response.isSuccessful) return@use null
				val json = Json.parseToJsonElement(response.body.string()).jsonObject
				val running = json["queue_running"]?.let { runCatching { it.jsonArray }.getOrNull() }
					?.size ?: 0
				val pending = json["queue_pending"]?.let { runCatching { it.jsonArray }.getOrNull() }
					?.size ?: 0
				running + pending
			}
		}.getOrNull()
	}

	/**
	 * The server's queue, with the ids a caller needs to poll or cancel.
	 *
	 * `/queue` is the only place a *queued* job can be addressed by id; `/history`
	 * only knows jobs that already finished. Null when the server does not answer.
	 */
	suspend fun queue(): ComfyQueue? = withContext(Dispatchers.IO) {
		runCatching {
			val request = Request.Builder().url("$root/queue").get().build()
			client.newCall(request).execute().use { response ->
				if (!response.isSuccessful) return@use null
				ComfyQueueCodec.parse(response.body.string())
			}
		}.getOrNull()
	}

	/**
	 * Cancel one job, and only that job.
	 *
	 * A queued job is removed by id (`POST /queue {"delete":[id]}`), which cannot
	 * touch anyone else's work. A *running* job can only be stopped by
	 * `/interrupt`, which stops whatever is running -- so it is used only when the
	 * id is the one the server reports as running.
	 */
	suspend fun cancel(promptId: String): ComfyCancelPlan = withContext(Dispatchers.IO) {
		val queue = queue()
		when (ComfyQueueCodec.cancelPlan(queue ?: ComfyQueue(), promptId)) {
			ComfyCancelPlan.DeleteQueued -> {
				val removed = runCatching {
					val body = """{"delete":["$promptId"]}"""
					val request = Request.Builder()
						.url("$root/queue")
						.post(body.toRequestBody(JSON))
						.build()
					client.newCall(request).execute().use { it.isSuccessful }
				}.getOrDefault(false)
				if (removed) ComfyCancelPlan.DeleteQueued else ComfyCancelPlan.NotFound
			}
			ComfyCancelPlan.InterruptRunning ->
				if (interrupt()) ComfyCancelPlan.InterruptRunning else ComfyCancelPlan.NotFound
			ComfyCancelPlan.NotFound -> ComfyCancelPlan.NotFound
		}
	}

	/**
	 * Ask the server to stop whatever is running.
	 *
	 * ComfyUI's `/interrupt` is global: it cancels the current prompt, not "the
	 * one this call made". The caller must decide whether that is its own job
	 * (see `docs/proposals/comfyui-backend.md` §9) rather than fire it blindly;
	 * `cancel(id)` is the version that checks first.
	 */
	suspend fun interrupt(): Boolean = withContext(Dispatchers.IO) {
		runCatching {
			val request = Request.Builder()
				.url("$root/interrupt")
				.post("{}".toRequestBody(JSON))
				.build()
			client.newCall(request).execute().use { it.isSuccessful }
		}.getOrDefault(false)
	}

	/**
	 * Live progress for one submitted job, until the socket closes.
	 *
	 * ComfyUI only reports a percentage over `/ws`; the queue position comes
	 * from `/queue`. A failure here is not a render failure: progress is
	 * decoration, the job's result is still read over HTTP, so a socket that
	 * dies simply stops the updates.
	 */
	fun progress(promptId: String): Flow<ComfyProgress> = callbackFlow {
		val wsBase = when {
			root.startsWith("https://") -> "wss://" + root.removePrefix("https://")
			root.startsWith("http://") -> "ws://" + root.removePrefix("http://")
			else -> return@callbackFlow
		}
		val request = Request.Builder().url("$wsBase/ws?clientId=$clientId").build()
		val listener = object : WebSocketListener() {
			override fun onMessage(webSocket: WebSocket, text: String) {
				parseComfyProgress(text, promptId)?.let { trySend(it) }
			}

			override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
				close()
			}

			override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
				close()
			}
		}
		val socket = client.newWebSocket(request, listener)
		awaitClose { socket.close(1000, null) }
	}

	/**
	 * Check a recipe against the server before submitting it.
	 *
	 * Two questions only: does every class in the graph exist here, and does
	 * every node input this recipe *binds* exist on that class. Anything else is
	 * `/prompt`'s job, and it has the final word.
	 *
	 * **A transport failure aborts on the first class.** Seven classes used to
	 * mean seven 20-second connect timeouts and then a message claiming the
	 * server had none of them; one unreachable server now produces one sentence
	 * naming the address.
	 */
	suspend fun validate(recipe: ComfyRecipe): List<String> {
		val problems = mutableListOf<String>()
		val schemas = linkedMapOf<String, ComfyNodeSchema?>()
		for (id in recipe.nodeIds) {
			val node = recipe.workflow[id]?.jsonObject ?: continue
			val type = node["class_type"]?.jsonPrimitive?.contentOrNull ?: continue
			val schema = if (schemas.containsKey(type)) {
				schemas[type]
			} else {
				val fetched = try {
					nodeSchema(type)
				} catch (failure: Exception) {
					throw ComfyUiException("cannot reach the ComfyUI server at $root: ${failure.message}")
				}
				schemas[type] = fetched
				fetched
			}
			if (schema == null) {
				problems += "node $id uses `$type`, which this ComfyUI does not have"
			}
		}
		for ((slot, bound) in recipe.bindings.all()) {
			val node = recipe.workflow[bound.node]?.jsonObject ?: continue
			val type = node["class_type"]?.jsonPrimitive?.contentOrNull ?: continue
			val schema = schemas[type] ?: continue
			if (bound.input !in schema.inputNames) {
				problems += "$slot is bound to ${bound.node}.${bound.input}, but `$type` has no such input"
			}
		}
		if (problems.isNotEmpty()) Diag.w("comfy", problems.joinToString("; "))
		return problems
	}

	private suspend fun modelList(className: String): List<String> = withContext(Dispatchers.IO) {
		val request = Request.Builder()
			.url("$root/object_info/${java.net.URLEncoder.encode(className, "UTF-8")}")
			.get()
			.build()
		client.newCall(request).execute().use { response ->
			if (!response.isSuccessful) {
				throw ComfyUiException("ComfyUI answered HTTP ${response.code} for $className")
			}
			val json = Json.parseToJsonElement(response.body.string()).jsonObject
			val required = json[className]?.jsonObject?.get("input")?.jsonObject
				?.get("required")?.jsonObject
			val entry = required?.values?.firstOrNull()?.jsonArray ?: JsonArray(emptyList())
			entry.firstOrNull()?.let { runCatching { it.jsonArray }.getOrNull() }
				?.mapNotNull { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }
				.orEmpty()
		}
	}

	/** `node_errors` flattened into one line a person can act on. */
	private fun nodeErrors(json: JsonObject): String? {
		val errors = json["node_errors"]?.let { runCatching { it.jsonObject }.getOrNull() }
		if (errors.isNullOrEmpty()) {
			return json["error"]?.jsonPrimitive?.contentOrNull
		}
		val parts = errors.mapNotNull { (id, value) ->
			val node = runCatching { value.jsonObject }.getOrNull() ?: return@mapNotNull null
			val type = node["class_type"]?.jsonPrimitive?.contentOrNull.orEmpty()
			val message = node["errors"]?.jsonArray?.firstOrNull()
				?.jsonObject?.get("message")?.jsonPrimitive?.contentOrNull
			"node $id ($type): ${message ?: "invalid"}"
		}
		return parts.joinToString("; ").ifEmpty { null }
	}

	/** `messages` carries [["execution_start", {"timestamp": …}], …]; take the span. */
	private fun secondsFromMessages(messages: JsonArray): Double? {
		var start: Long? = null
		var end: Long? = null
		for (entry in messages) {
			val pair = runCatching { entry.jsonArray }.getOrNull() ?: continue
			val name = pair.firstOrNull()?.jsonPrimitive?.contentOrNull ?: continue
			val payload = pair.getOrNull(1)?.let { runCatching { it.jsonObject }.getOrNull() }
			val stamp = payload?.get("timestamp")?.jsonPrimitive?.contentOrNull?.toLongOrNull()
			when (name) {
				"execution_start" -> start = stamp
				"execution_success" -> end = stamp
			}
		}
		val from = start ?: return null
		val to = end ?: return null
		return (to - from) / 1000.0
	}

	companion object {
		private val JSON = "application/json; charset=utf-8".toMediaType()

		/**
		 * A client whose read timeout is the job's timeout, not a stream's.
		 *
		 * No `HeaderTimeoutInterceptor`: a queued prompt legitimately sends no
		 * headers until the GPU reaches it.
		 */
		fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
			.connectTimeout(20, TimeUnit.SECONDS)
			.readTimeout(5, TimeUnit.MINUTES)
			.writeTimeout(60, TimeUnit.SECONDS)
			.build()
	}
}

/** A ComfyUI call that could not produce a result, with the server's own words. */
class ComfyUiException(message: String) : Exception(message)

/**
 * What ComfyUI says about one job while it runs.
 *
 * The server reports a percentage over its websocket and a queue position over
 * HTTP; there is no single endpoint for both. The phases are named for what a
 * person sees rather than for the event: [Queued] is "N images are ahead of
 * yours", [Running] carries the sampler's step counter, and [Finishing] is the
 * gap between the last step and the file being written.
 */
data class ComfyProgress(
	val phase: Phase,
	/** Queue depth ahead of this job while [Phase.Queued], else the step counter. */
	val value: Int = 0,
	/** Total steps, when the server reported them. */
	val max: Int = 0,
) {
	enum class Phase { Queued, Running, Finishing }

	/** 0-100 while the sampler runs; null when no total is known. */
	val percent: Int? get() = if (max > 0) (value * 100 / max).coerceIn(0, 100) else null
}

/**
 * Translate one websocket frame into progress for [promptId], or null.
 *
 * Pure, and separate, because the frames are the only part of this that can be
 * tested without a socket: ComfyUI mixes several event types on one stream and
 * attributes them to whatever is running, so a frame for another client's job
 * has to be ignored rather than shown as ours.
 */
internal fun parseComfyProgress(frame: String, promptId: String): ComfyProgress? {
	val root = runCatching {
		Json.parseToJsonElement(frame).jsonObject
	}.getOrNull() ?: return null
	val type = root["type"]?.jsonPrimitive?.contentOrNull ?: return null
	val data = runCatching { root["data"]?.jsonObject }.getOrNull()
	val id = data?.get("prompt_id")?.jsonPrimitive?.contentOrNull
	return when (type) {
		"executing" -> {
			if (id != null && id != promptId) return null
			val node = data?.get("node")
			val nodeName = runCatching { node?.jsonPrimitive?.contentOrNull }.getOrNull()
			if (id == promptId && nodeName == null) ComfyProgress(ComfyProgress.Phase.Finishing)
			else if (id == promptId) ComfyProgress(ComfyProgress.Phase.Running)
			else null
		}
		"progress" -> {
			val value = data?.get("value")?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: return null
			val max = data?.get("max")?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: return null
			ComfyProgress(ComfyProgress.Phase.Running, value, max)
		}
		else -> null
	}
}