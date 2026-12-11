package com.inhuman.core.design

import androidx.compose.runtime.compositionLocalOf

/**
 * How large the conversation's text is drawn.
 *
 * Four steps rather than a free slider: the transcript is read, not designed,
 * and every step is a round size the reader can name. The scale multiplies the
 * platform font scale (`sp`), so a system accessibility size still applies on
 * top of it instead of being replaced.
 *
 * Only the transcript is scaled. The header, the composer and the dialogs keep
 * their own sizes: enlarging the reading column must not also enlarge the
 * controls that surround it, or the screen loses the very room the change was
 * asked for.
 */
enum class ChatTextSize(val scale: Float) {
	Small(0.88f),
	Standard(1f),
	Large(1.16f),
	ExtraLarge(1.32f),
	;

	/**
	 * The platform font scale this step produces.
	 *
	 * Clamped because the platform value is itself an accessibility setting:
	 * an extreme system scale times an extreme app step would push text past
	 * any measure and turn a paragraph into one word per line.
	 */
	fun applyTo(baseFontScale: Float): Float = (baseFontScale * scale).coerceIn(0.5f, 3f)

	companion object {
		fun fromStored(value: String?): ChatTextSize =
			entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: Standard
	}
}

/** The conversation's text size, provided at the app root and read by the transcript. */
val LocalChatTextSize = compositionLocalOf { ChatTextSize.Standard }
