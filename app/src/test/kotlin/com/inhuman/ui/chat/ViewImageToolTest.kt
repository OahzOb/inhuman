package com.inhuman.ui.chat

import com.inhuman.core.files.SessionWorkspace
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * `view_image`'s own refusals.
 *
 * The picture is sent to the model provider with the next request, so the cheap
 * checks that keep that honest live here: a file that is not an image, a path
 * the workspace will not resolve, and a file too large to attach. The happy path
 * only has to confirm the wording ("attached ... next round"), because the
 * staging itself is the host's job.
 */
class ViewImageToolTest {

	private val root: File = Files.createTempDirectory("view-image").toFile()
	private val workspace = SessionWorkspace.open(root)
	private val tool = ViewImageTool(workspace)

	@After
	fun clean() {
		root.deleteRecursively()
	}

	private fun call(path: String) = runBlocking {
		tool.execute(Json.parseToJsonElement("""{"path":"$path"}""").jsonObject)
	}

	@Test
	fun `a workspace image is attached for the next round`() {
		File(root, "shot.png").writeBytes(ByteArray(2048))
		val result = call("shot.png")
		assertTrue(result.content, "Attached" in result.content)
		assertTrue(result.content, "next round" in result.content)
		assertTrue(!result.isError)
	}

	@Test
	fun `a text file is refused before it reaches the provider`() {
		File(root, "notes.txt").writeText("hello")
		val result = call("notes.txt")
		assertTrue(result.isError)
		assertTrue(result.content, "not an image" in result.content)
	}

	@Test
	fun `a missing file is a refusal, not an empty success`() {
		val result = call("nope.png")
		assertTrue(result.isError)
		assertTrue(result.content, "no file" in result.content)
	}

	@Test
	fun `a path outside the workspace is refused by the fence`() {
		val result = call("../escape.png")
		assertTrue(result.isError)
		assertTrue(result.content.contains("refused") || result.content.contains("no file"))
	}

	@Test
	fun `an empty path is refused`() {
		val result = runBlocking {
			tool.execute(Json.parseToJsonElement("""{"path":"  "}""").jsonObject)
		}
		assertTrue(result.isError)
		assertTrue(result.content, "path is required" in result.content)
	}
}
