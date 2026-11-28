package com.inhuman.ui.chat.audio

import androidx.test.platform.app.InstrumentationRegistry
import com.inhuman.core.files.SessionWorkspace
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import kotlin.math.abs

/**
 * The audio tools against the real platform codecs, on a device.
 *
 * The JVM tests cover the arithmetic; these cover the parts only an Android
 * runtime can answer: whether `MediaCodec` decodes the fixture, whether
 * `MediaMuxer` writes an MP4 and an OGG that `MediaExtractor` can read back,
 * and whether the tool layer produces the file it says it did.
 *
 * Fixtures live in `androidTest/assets/audio` and are three seconds of silence /
 * 440 Hz tone / silence. The middle second is the span the cuts remove, so a
 * correct stream copy leaves two seconds of silence around it.
 */
class AudioRewriteAndroidTest {

	private lateinit var root: File
	private lateinit var workspace: SessionWorkspace

	@Before
	fun setUp() {
		val instrumentation = InstrumentationRegistry.getInstrumentation()
		val target = instrumentation.targetContext
		root = File(target.cacheDir, "audio-test-${System.nanoTime()}").apply { mkdirs() }
		workspace = SessionWorkspace.open(File(root, "ws"))
		val assets = instrumentation.context.assets
		for (name in listOf("tone.wav", "tone.m4a", "tone.ogg")) {
			File(workspace.rootPath(), name)
				.writeBytes(assets.open("audio/$name").use { it.readBytes() })
		}
	}

	@After
	fun tearDown() {
		root.deleteRecursively()
	}

	private fun source(name: String) = File(workspace.rootPath(), name)

	private fun output(name: String) = File(workspace.rootPath(), name)

	private fun rewrite(name: String, target: String, cuts: List<AudioSpan>): AudioWriteOutcome {
		val info = AudioProbe.probe(source(name))!!
		return AudioRewriter(workspace).rewrite(
			source = source(name),
			info = info,
			kept = (AudioPlan.plan(cuts, info.durationMs) as AudioEditPlan.Ok).kept,
			target = output(target),
			maxOutputBytes = MAX_AUDIO_OUTPUT_BYTES,
			ensureActive = {},
		)
	}

	private fun assertNear(expected: Long, actual: Long, tolerance: Long) {
		assertTrue("expected $expected ± $tolerance, was $actual", abs(expected - actual) <= tolerance)
	}

	@Test
	fun `the probe reads all three fixtures`() {
		assertEquals("wav", AudioProbe.probe(source("tone.wav"))!!.container)
		assertEquals("mp4", AudioProbe.probe(source("tone.m4a"))!!.container)
		assertEquals("ogg", AudioProbe.probe(source("tone.ogg"))!!.container)
		// AAC carries encoder delay/padding, so the container duration is tens
		// of milliseconds longer than the waveform; this is the number a cut is
		// clamped against, not a claim about the audio itself.
		assertNear(3000, AudioProbe.probe(source("tone.m4a"))!!.durationMs, 120)
	}

	@Test
	fun `a wav cut is sample exact`() {
		val outcome = rewrite("tone.wav", "out.wav", listOf(AudioSpan(1000, 2000)))
		val ok = outcome as AudioWriteOutcome.Ok
		assertEquals(0.0, ok.result.maxBoundaryErrorMs, 0.001)
		val out = AudioProbe.probe(output("out.wav"))!!
		assertEquals("wav", out.container)
		assertNear(2000, out.durationMs, 20)
	}

	@Test
	fun `an m4a cut copies the container without re-encoding`() {
		val outcome = rewrite("tone.m4a", "out.m4a", listOf(AudioSpan(1000, 2000)))
		val ok = outcome as AudioWriteOutcome.Ok
		assertTrue("one AAC frame is ~23 ms", ok.result.maxBoundaryErrorMs <= 30.0)
		val out = AudioProbe.probe(output("out.m4a"))!!
		assertEquals("mp4", out.container)
		assertEquals("aac", out.codec)
		assertNear(2000, out.durationMs, 60)
	}

	@Test
	fun `an ogg cut copies the container without re-encoding`() {
		val outcome = rewrite("tone.ogg", "out.ogg", listOf(AudioSpan(1000, 2000)))
		val ok = outcome as AudioWriteOutcome.Ok
		assertTrue("one Opus frame is 20 ms", ok.result.maxBoundaryErrorMs <= 30.0)
		val out = AudioProbe.probe(output("out.ogg"))!!
		assertEquals("ogg", out.container)
		assertEquals("opus", out.codec)
		assertNear(2000, out.durationMs, 80)
	}

	@Test
	fun `the source is byte-for-byte untouched`() {
		val before = source("tone.m4a").readBytes()
		rewrite("tone.m4a", "out.m4a", listOf(AudioSpan(500, 1500)))
		assertTrue(before.contentEquals(source("tone.m4a").readBytes()))
	}

	@Test
	fun `an existing output is refused rather than overwritten`() {
		output("out.m4a").writeBytes(byteArrayOf(1, 2, 3))
		val outcome = rewrite("tone.m4a", "out.m4a", listOf(AudioSpan(1000, 2000)))
		assertTrue(outcome is AudioWriteOutcome.Refused)
		assertTrue((outcome as AudioWriteOutcome.Refused).reason.contains("already exists"))
		assertTrue(output("out.m4a").readBytes().contentEquals(byteArrayOf(1, 2, 3)))
	}

	@Test
	fun `the silence map finds the two pauses in the fixture`() {
		val decoded = AudioLevels.decode(source("tone.wav")) { }!!
		assertNear(3000, decoded.durationMs, 20)
		val spans = SilenceMap.detect(decoded.levels, decoded.durationMs, thresholdDb = -40f, minSilenceMs = 500)
		assertEquals(2, spans.size)
		assertTrue(spans.first().head)
		assertTrue(spans.last().tail)
		assertNear(1000, spans.first().durationMs, 80)
	}

	@Test
	fun `the edit tool writes a new file and reports the applied spans`() = runBlocking {
		val arguments = Json.parseToJsonElement(
			"""{"path":"tone.m4a","cuts":[{"start_ms":1000,"end_ms":2000}]}""",
		).jsonObject
		val result = AudioEditTool(workspace).execute(arguments)
		assertFalse(result.content, result.isError)
		assertTrue(result.content.contains("tone-edit.m4a"))

		val created = output("tone-edit.m4a")
		assertTrue(created.isFile)
		assertNear(2000, AudioProbe.probe(created)!!.durationMs, 120)
		// The source is the one thing the tool promises never to change.
		assertNear(3000, AudioProbe.probe(source("tone.m4a"))!!.durationMs, 120)
	}

	@Test
	fun `the edit tool refuses a cut list it cannot satisfy`() = runBlocking {
		val arguments = Json.parseToJsonElement(
			"""{"path":"tone.m4a","cuts":[{"start_ms":0,"end_ms":3000}]}""",
		).jsonObject
		val result = AudioEditTool(workspace).execute(arguments)
		assertTrue(result.isError)
		assertTrue(result.content.contains("refusing to remove everything"))
	}
}
