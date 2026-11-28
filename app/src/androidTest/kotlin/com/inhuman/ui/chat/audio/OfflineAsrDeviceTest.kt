package com.inhuman.ui.chat.audio

import android.content.Context
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.inhuman.AppCapabilities
import com.inhuman.core.files.SessionWorkspace
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * The device half of the offline pack: import, verify, open the engine, and run
 * the real tool over a real recording.
 *
 * The two assets are local (`-PofflineAsrAssets=<dir>` adds them to the test
 * APK): the 19 MB pack zip and 31 MB of actual speech. They are not committed,
 * so the test skips when the property is absent -- the same shape as the live
 * provider tests. What it proves cannot be proven on a JVM: the native engine
 * loads from a downloaded pack, the MediaCodec decode feeds it, and the table
 * comes back with times.
 */
class OfflineAsrDeviceTest {

	private val tag = "ASRDEV"
	private lateinit var context: Context
	private lateinit var root: File
	private lateinit var workspace: SessionWorkspace

	@Before
	fun setUp() {
		context = InstrumentationRegistry.getInstrumentation().targetContext
		root = File(context.cacheDir, "asrdev-${System.nanoTime()}").apply { mkdirs() }
		workspace = SessionWorkspace.open(File(root, "ws"))
	}

	@After
	fun tearDown() {
		root.deleteRecursively()
		AppCapabilities.recordOfflineAsr(OfflineAsr.installed(context))
	}

	private fun testAssets(): android.content.res.AssetManager =
		InstrumentationRegistry.getInstrumentation().context.assets

	private fun hasAsset(name: String): Boolean =
		runCatching { testAssets().open(name).close() }.isSuccess

	private fun copyAsset(name: String, target: File) {
		testAssets().open(name).use { input ->
			target.parentFile?.mkdirs()
			target.outputStream().use { output -> input.copyTo(output) }
		}
	}

	private fun installPack(): PackInstallResult {
		val zip = File(root, "pack.zip")
		if (!zip.isFile) copyAsset("pack.zip", zip)
		return zip.inputStream().use { OfflineAsr.install(context, it) }
	}

	@Test
	fun thePackImportsAndTheEngineOpens() {
		assumeTrue("pack.zip asset missing", hasAsset("pack.zip"))
		val result = installPack()
		Log.i(tag, "install=${result::class.simpleName} $result")
		assertTrue("$result", result is PackInstallResult.Installed)
		AppCapabilities.recordOfflineAsr(OfflineAsr.installed(context))
		assertEquals(OfflineAsrStatus.Ready, OfflineAsr.status(context))

		val started = System.currentTimeMillis()
		val engine = OfflineAsr.open(context)
		assertNotNull("the engine did not open", engine)
		Log.i(tag, "engine opened in ${System.currentTimeMillis() - started} ms")
		engine!!.use { transcriber ->
			// Three seconds of silence: no words expected, but the whole native
			// path (feature extraction, encoder, CTC decode) has to run.
			val tokens = transcriber.transcribe(FloatArray(16_000 * 3), 16_000)
			Log.i(tag, "silence gave ${tokens.size} tokens")
			assertTrue("silence should not produce a long transcript", tokens.size < 20)
		}
	}

	@Test
	fun theToolTranscribesTheRealRecording() = runBlocking {
		assumeTrue("real-cut.m4a asset missing", hasAsset("real-cut.m4a"))
		if (OfflineAsr.status(context) != OfflineAsrStatus.Ready) {
			assertTrue("pack install failed", installPack() is PackInstallResult.Installed)
		}
		AppCapabilities.recordOfflineAsr(true)
		val recording = File(workspace.rootPath(), "talk.m4a")
		copyAsset("real-cut.m4a", recording)
		val started = System.currentTimeMillis()
		val result = AudioTranscriptTool(workspace, context).execute(
			Json.parseToJsonElement("""{"path":"talk.m4a","max_lines":400}""").jsonObject,
		)
		val elapsed = System.currentTimeMillis() - started
		Log.i(tag, "tool ok=${!result.isError} elapsedMs=$elapsed")
		Log.i(tag, result.content.lineSequence().take(8).joinToString("\n"))
		assertFalse(result.content, result.isError)
		assertTrue("no table: ${result.content.take(200)}", result.content.contains("line(s)"))
		val lines = Regex("(?m)^\\s*\\d+  \\[").findAll(result.content).count()
		Log.i(tag, "lines=$lines elapsedMs=$elapsed")
		assertTrue("too few transcript lines: $lines", lines >= 50)
	}
}
