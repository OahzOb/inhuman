package com.inhuman.ui.chat

import kotlinx.coroutines.flow.MutableSharedFlow

/**
 * "Open the manual render dialog with these values."
 *
 * A one-event channel rather than a callback threaded through every message row: the
 * tool line that raises it is a leaf deep inside the transcript, and the dialog is owned
 * by the screen. Passing a lambda down five composables for one button would touch more
 * code than the feature is worth, and a `CompositionLocal` would hide the dependency.
 *
 * `tryEmit` with no collector is a no-op, which is the right degradation: a screen that
 * is not on the conversation simply drops the request.
 */
internal object ComfyManualRequests {
	val seeds = MutableSharedFlow<ComfyManualSeed>(extraBufferCapacity = 4)

	fun open(seed: ComfyManualSeed) {
		seeds.tryEmit(seed)
	}
}
