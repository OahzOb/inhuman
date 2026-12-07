package com.inhuman.ui.chat

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * The recipe files, which are the only thing the editor and the agent share.
 *
 * The cases are the ones a user can reach by hand: two names that slugify the
 * same must not overwrite each other, a rename must not leave the old file
 * behind, a broken file must be reported rather than deleted, and "save" by the
 * same name must update in place instead of cloning.
 */
class ComfyRecipeStoreTest {

	private val root: File = Files.createTempDirectory("comfy-recipes").toFile()
	private val store = ComfyRecipeStore(root)

	@After
	fun clean() {
		root.deleteRecursively()
	}

	private val graph = """
		{
		  "4": {"class_type": "CheckpointLoaderSimple", "inputs": {"ckpt_name": "wai.safetensors"}},
		  "6": {"class_type": "CLIPTextEncode", "inputs": {"text": "", "clip": ["4", 1]}},
		  "9": {"class_type": "SaveImage", "inputs": {"filename_prefix": "x", "images": ["4", 0]}}
		}
	""".trimIndent()

	private fun recipe(name: String, prompt: String = ""): String =
		"""{"name":"$name","workflow":$graph,"bindings":{"prompt":["6","text"]}}"""

	private fun save(name: String, prompt: String = ""): com.inhuman.core.ai.provider.comfy.ComfyRecipe {
		val parsed = com.inhuman.core.ai.provider.comfy.ComfyRecipeCodec.parse(
			recipe(name, prompt),
			com.inhuman.core.ai.provider.comfy.ComfyRecipeSource.User,
		)
		val ok = parsed as com.inhuman.core.ai.provider.comfy.ComfyRecipeResult.Ok
		store.save(ok.recipe)
		return ok.recipe
	}

	@Test
	fun `a saved recipe is listed and found by name`() {
		save("wai-portrait")
		assertEquals(listOf("wai-portrait"), store.recipes().map { it.name })
		assertNotNull(store.find("wai-portrait"))
		assertNull(store.find("missing"))
	}

	@Test
	fun `saving the same name updates in place`() {
		save("wai-portrait", prompt = "")
		val updated = save("wai-portrait", prompt = "ignored-but-different-json")
		assertEquals(1, store.files().size)
		assertEquals(updated.name, store.recipes().single().name)
	}

	@Test
	fun `two names that slugify the same do not overwrite each other`() {
		// Both reduce to "ab" in the file name; the hash suffix keeps them apart.
		save("a/b")
		save("a b")
		assertEquals(setOf("a/b", "a b"), store.recipes().map { it.name }.toSet())
		assertEquals(2, store.files().size)
	}

	@Test
	fun `deleting by name removes the file, including after a rename`() {
		save("old-name")
		// The editor's rename: save the new document, then drop the old name.
		save("new-name")
		assertTrue(store.deleteByName("old-name"))
		assertEquals(listOf("new-name"), store.recipes().map { it.name })
		assertFalse(store.deleteByName("old-name"))
	}

	@Test
	fun `a broken file is reported, not deleted`() {
		File(root, "broken-0000.json").writeText("{not json")
		val summary = store.summaries().single()
		assertTrue(summary.problem != null)
		assertEquals("broken-0000", summary.name)
		assertTrue(store.files().single().exists())
		assertTrue(store.recipes().isEmpty())
	}

	@Test
	fun `the directory is created on demand`() {
		val nested = ComfyRecipeStore(File(root, "deep/deeper"))
		assertTrue(nested.summaries().isEmpty())
		assertFalse(File(root, "deep/deeper").exists())
	}
}
