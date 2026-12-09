package com.inhuman.core.ai.tools

import kotlinx.coroutines.delay

/**
 * Wait for a long job from **inside a tool call**, where waiting is free.
 *
 * A model has no way to pass time. Given a job it cannot wait for, the only thing
 * it can do is call again -- and the uploaded conversation is that failure in its
 * own words: *"I can't sleep... I can call status repeatedly."* One hundred and one
 * `comfy_job` calls later the turn ended on its tool-call budget, while the render
 * was still going (and finished afterwards, undelivered).
 *
 * So waiting belongs to the tool. The cost model is the whole argument: polling
 * here is one small HTTP request on the device's connection; polling from the model
 * is a full conversation round trip per poll, against a per-turn budget.
 *
 * [until] returns as soon as [done] says so -- the timeout is an upper bound, not a
 * duration. This is deliberately **not** a sleep: a sleep observes nothing, so the
 * model would have to poll afterwards anyway, having spent the time twice.
 */
object ToolWait {

	/** Long enough for a two-pass image; short enough to stay inside one turn. */
	const val DEFAULT_SECONDS = 180

	/** One call never blocks a turn longer than this. */
	const val MAX_SECONDS = 300

	/** Below this the wait is not worth its round trip. */
	const val MIN_SECONDS = 5

	/** How often the probe runs. Small enough to feel immediate, cheap enough to ignore. */
	const val POLL_MILLIS = 1500L

	/** [requested] clamped into range; a missing or nonsense value becomes the default. */
	fun seconds(requested: Int?): Int = (requested ?: DEFAULT_SECONDS).coerceIn(MIN_SECONDS, MAX_SECONDS)

	fun millis(requested: Int?): Long = seconds(requested) * 1000L

	/**
	 * Poll [probe] until [done] accepts its answer or the budget runs out.
	 *
	 * Returns the **last** probe result either way, so a timeout still carries a real
	 * observation ("running, step 12") rather than a bare failure. A probe that
	 * throws is treated as "not done yet": a transient network error must not lose a
	 * job that is still going.
	 */
	suspend fun <T> until(
		timeoutSeconds: Int,
		intervalMillis: Long = POLL_MILLIS,
		probe: suspend () -> T,
		done: (T) -> Boolean,
		// Injected so the timeout branch is testable without waiting for real time.
		now: () -> Long = System::currentTimeMillis,
	): T {
		val deadline = now() + seconds(timeoutSeconds) * 1000L
		var last: T? = null
		var failure: Throwable? = null
		while (true) {
			val attempt = runCatching { probe() }
			attempt.getOrNull()?.let { last = it }
			attempt.exceptionOrNull()?.let { failure = it }
			val value = last
			if (value != null && done(value)) return value
			// A probe that never answers is a real failure, but only after the budget:
			// the first error is usually a hiccup on the way to a healthy job.
			if (now() >= deadline) break
			delay(intervalMillis)
		}
		last?.let { return it }
		throw IllegalStateException("the job could not be checked: ${failure?.message}", failure)
	}

	/**
	 * What a wait that ran out says.
	 *
	 * Not an error, and phrased so: the job is fine, it is simply longer than the
	 * wait. Reporting "failed" here turns a slow render into a broken one, which is
	 * exactly the misreading this whole mechanism exists to prevent.
	 */
	fun timeoutMessage(what: String, waitedSeconds: Int, detail: String? = null): String = buildString {
		append("$what is still running after ${seconds(waitedSeconds)}s")
		if (!detail.isNullOrBlank()) append(" -- $detail")
		append(". Call again with a larger timeout, or collect it later; the job keeps going either way.")
	}
}
