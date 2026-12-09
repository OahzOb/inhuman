package com.inhuman.core.ai.provider.comfy

/**
 * How long a waiting call may block, and what it says when the job outlasts it.
 *
 * The reason this exists: a tool with no blocking wait leaves the model no way to
 * pass time. The uploaded conversation shows what it does instead -- "I can't
 * sleep... I can call status repeatedly" -- and 101 polls later it hit the turn's
 * tool-call cap on a job that was simply still rendering. Polling from inside a
 * tool costs one call; polling from inside the model costs a cap.
 */
object ComfyJobWait {

	/** Default block, long enough for a two-pass render at 1024-1536. */
	const val DEFAULT_SECONDS = 180

	/** Never block a turn longer than this in one call. */
	const val MAX_SECONDS = 300

	/** Below this, the wait is not worth the round trip. */
	const val MIN_SECONDS = 5

	/** [requested] clamped into range; a missing or nonsense value becomes the default. */
	fun seconds(requested: Int?): Int = (requested ?: DEFAULT_SECONDS).coerceIn(MIN_SECONDS, MAX_SECONDS)

	fun millis(requested: Int?): Long = seconds(requested) * 1000L

	/**
	 * What a wait that ran out says.
	 *
	 * Not an error: the job is fine, it is just slow, and the caller should be able
	 * to wait again. Saying "failed" here would make the model report a broken
	 * render that is still working.
	 */
	fun timeoutMessage(promptId: String, waitedSeconds: Int, position: Int?): String = buildString {
		append("$promptId is still running after ${waitedSeconds}s")
		when (position) {
			null -> append(".")
			0 -> append(" -- it is the job on the GPU now, so this render is simply long.")
			else -> append(" -- it is still queued at position $position.")
		}
		append(" Call wait again with a larger timeout, or collect later; the job keeps going either way.")
	}
}
