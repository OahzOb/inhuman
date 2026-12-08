package com.inhuman.ui.roleplay

import com.inhuman.core.engine.roleplay.RoleplayCard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The card picture helpers decide a workspace path and a file's real type before
 * anything is written, so they are pinned here rather than only exercised by the
 * editor: a renamed `.png` that is not a PNG must be refused, and a character
 * name must not be able to build a path separator.
 */
class CardImageFilesTest {

	@Test
	fun `a folder name cannot escape its parent`() {
		assertEquals("card", CardImageFiles.folderFor(""))
		assertEquals("card", CardImageFiles.folderFor("  ..  "))
		assertEquals("a-b", CardImageFiles.folderFor("../a/b"))
		assertEquals("Aster-Vane", CardImageFiles.folderFor("Aster/Vane"))
		assertEquals("小雨", CardImageFiles.folderFor("小雨"))
		assertTrue(CardImageFiles.folderFor("x".repeat(500)).length <= 60)
	}

	@Test
	fun `the type comes from the bytes, not the file name`() {
		assertEquals("png", CardImageFiles.extensionOf(png()))
		assertEquals("jpg", CardImageFiles.extensionOf(jpeg()))
		assertEquals("gif", CardImageFiles.extensionOf("GIF89a...".toByteArray()))
		assertEquals("webp", CardImageFiles.extensionOf(webp()))
		assertNull(CardImageFiles.extensionOf("not an image".toByteArray()))
		assertNull(CardImageFiles.extensionOf(ByteArray(0)))
	}

	@Test
	fun `the portrait path is one file per character`() {
		assertEquals(
			"rp/cards/Aster/avatar.png",
			CardImageFiles.avatarPath("Aster", "png"),
		)
	}

	@Test
	fun `a card's pictures are portrait first and deduplicated`() {
		val card = RoleplayCard(
			avatar = "rp/cards/a/avatar.png",
			gallery = listOf("rp/cards/a/one.png", "rp/cards/a/avatar.png"),
		)

		assertEquals(
			listOf("rp/cards/a/avatar.png", "rp/cards/a/one.png"),
			roleplayCardImages(card),
		)
		assertTrue(roleplayCardImages(null).isEmpty())
	}

	@Test
	fun `a monogram is one or two letters, never empty`() {
		assertEquals("AV", cardMonogram("Aster Vane"))
		assertEquals("小", cardMonogram("小雨"))
		assertEquals("?", cardMonogram("  "))
	}

	private fun png(): ByteArray = byteArrayOf(
		0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
	) + ByteArray(8)

	private fun jpeg(): ByteArray = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()) + ByteArray(8)

	private fun webp(): ByteArray =
		"RIFF".toByteArray() + ByteArray(4) + "WEBP".toByteArray() + ByteArray(4)
}
