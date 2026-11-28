package com.inhuman.ui.files

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Which files get a player in Files.
 *
 * The MIME type wins when there is one, because `.m4a` can be an audio track or
 * a container with video, and only the type tells them apart. The extension is
 * the fallback for entries whose type was never set.
 */
class AudioFilesTest {

	@Test
	fun `audio mime types are playable`() {
		assertTrue(isAudioFile("recording", "audio/mp4"))
		assertTrue(isAudioFile("recording.bin", "audio/mpeg"))
		assertTrue(isAudioFile("x", "audio/opus; charset=binary"))
	}

	@Test
	fun `audio extensions are playable without a MIME type`() {
		assertTrue(isAudioFile("memo.m4a"))
		assertTrue(isAudioFile("Memo.M4A"))
		assertTrue(isAudioFile("talk.mp3"))
		assertTrue(isAudioFile("class.wav"))
		assertTrue(isAudioFile("note.opus"))
	}

	@Test
	fun `documents and video are not`() {
		assertFalse(isAudioFile("notes.md", "text/markdown"))
		assertFalse(isAudioFile("contract.pdf", "application/pdf"))
		assertFalse(isAudioFile("clip.mp4", "video/mp4"))
		assertFalse(isAudioFile("noextension"))
		assertFalse(isAudioFile("empty.", ""))
	}
}
