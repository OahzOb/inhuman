package com.inhuman.core.ai.provider.comfy

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/**
 * What the server is doing right now: one job running and a queue behind it.
 *
 * ComfyUI answers `/queue` with two arrays of *items*, each item being
 * `[number, prompt_id, prompt, extra_data, outputs]`. Only the prompt id matters
 * here: it is the handle the app hands to the model when it submits without
 * waiting, and the handle a later cancel or collect call names.
 */
data class ComfyQueue(
	val running: List<String> = emptyList(),
	val pending: List<String> = emptyList(),
) {
	val isEmpty: Boolean get() = running.isEmpty() && pending.isEmpty()

	/** 0 while it runs, 1..n for its place in the queue, null when it is not there. */
	fun position(promptId: String): Int? = when {
		running.contains(promptId) -> 0
		else -> pending.indexOf(promptId).takeIf { it >= 0 }?.plus(1)
	}
}

/**
 * What a cancel of one id would do, decided before touching the server.
 *
 * `/interrupt` is **global** -- it stops whatever is running, not "the job this
 * call made" -- so it is only ever reached when the id is the running one. A
 * queued job is deleted by id, which is precise. Anything else is not ours to
 * cancel.
 */
sealed interface ComfyCancelPlan {
	data object DeleteQueued : ComfyCancelPlan
	data object InterruptRunning : ComfyCancelPlan
	data object NotFound : ComfyCancelPlan
}

object ComfyQueueCodec {

	/** The ids in a `/queue` payload, in server order. Null when it is not one. */
	fun parse(raw: String): ComfyQueue? {
		val root = runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return null
		fun ids(key: String): List<String> = root[key]?.let { element ->
			runCatching { element.jsonArray }.getOrNull()?.mapNotNull { item ->
				runCatching { item.jsonArray.getOrNull(1)?.toString()?.trim('"') }.getOrNull()
			} ?: emptyList()
		} ?: emptyList()
		if (root["queue_running"] == null && root["queue_pending"] == null) return null
		return ComfyQueue(running = ids("queue_running"), pending = ids("queue_pending"))
	}

	fun cancelPlan(queue: ComfyQueue, promptId: String): ComfyCancelPlan = when {
		queue.pending.contains(promptId) -> ComfyCancelPlan.DeleteQueued
		queue.running.contains(promptId) -> ComfyCancelPlan.InterruptRunning
		else -> ComfyCancelPlan.NotFound
	}
}
