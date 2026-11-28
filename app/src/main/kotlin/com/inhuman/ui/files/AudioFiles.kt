package com.inhuman.ui.files

/**
 * What counts as a playable audio file in the Files browser.
 *
 * The MIME type wins when the entry has one: a `.m4a` recording opened by the
 * same name could be an audio track or a container with video, and only the
 * type distinguishes them. The extension list is the fallback for entries whose
 * provider (or whose creation path) left the type blank.
 *
 * Deliberately excludes `.mp4`/`.3gp`: those are containers that *may* hold
 * audio, and offering a player for a video file that the player silently fails
 * on is worse than "Open with…". The transcription and editing tools keep
 * their own, narrower list.
 */
private val AUDIO_EXTENSIONS = setOf(
	"m4a", "mp3", "wav", "ogg", "opus", "aac", "flac", "amr", "wma", "aiff", "aif",
)

internal fun isAudioFile(name: String, mimeType: String? = null): Boolean {
	if (mimeType?.substringBefore(';')?.trim()?.startsWith("audio/") == true) return true
	return name.substringAfterLast('.', "").lowercase() in AUDIO_EXTENSIONS
}
