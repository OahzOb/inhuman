package com.inhuman.ui.chat.audio

import com.inhuman.core.ai.speech.Wav
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Sample-exact WAV cutting.
 *
 * A WAV cut that is off by one sample frame desynchronises a stereo file from
 * the cut point to its end, and a rebuilt header with the old sizes makes a
 * player read garbage. Both are pinned here against synthetic files, because
 * on a device they present as "the audio sounds wrong", which is not a test.
 */
class WavSpliceTest {

	@get:Rule
	val tmp = TemporaryFolder()

	private fun putAscii(bytes: ByteArray, offset: Int, value: String) {
		for (i in value.indices) bytes[offset + i] = value[i].code.toByte()
	}

	private fun putInt(bytes: ByteArray, offset: Int, value: Int) {
		for (i in 0..3) bytes[offset + i] = ((value ushr (8 * i)) and 0xff).toByte()
	}

	private fun putShort(bytes: ByteArray, offset: Int, value: Int) {
		bytes[offset] = (value and 0xff).toByte()
		bytes[offset + 1] = ((value ushr 8) and 0xff).toByte()
	}

	private fun wavBytes(
		payload: ByteArray,
		sampleRate: Int = 16_000,
		channels: Int = 1,
		bitsPerSample: Int = 16,
		formatTag: Int = Wav.FORMAT_PCM,
	): ByteArray {
		val blockAlign = channels * bitsPerSample / 8
		val byteRate = sampleRate * blockAlign
		val header = ByteArray(44)
		putAscii(header, 0, "RIFF")
		putInt(header, 4, 36 + payload.size)
		putAscii(header, 8, "WAVE")
		putAscii(header, 12, "fmt ")
		putInt(header, 16, 16)
		putShort(header, 20, formatTag)
		putShort(header, 22, channels)
		putInt(header, 24, sampleRate)
		putInt(header, 28, byteRate)
		putShort(header, 32, blockAlign)
		putShort(header, 34, bitsPerSample)
		putAscii(header, 36, "data")
		putInt(header, 40, payload.size)
		return header + payload
	}

	private fun pcm(prefix: String, samples: Int): ByteArray =
		ByteArray(samples * 2) { i -> if (i % 2 == 0) prefix[0].code.toByte() else prefix[1].code.toByte() }

	@Test
	fun `cutting the middle keeps the two sides byte for byte`() {
		val payload = pcm("\u0001\u0002", 4_000) // 8000 bytes = 250 ms at 16 kHz mono 16-bit
		val bytes = wavBytes(payload)
		val facts = Wav.facts(bytes)!!
		val plan = WavSplice.plan(
			facts,
			bytes.size.toLong(),
			listOf(AudioSpan(0, 100), AudioSpan(150, 250)),
		)!!

		// 100 ms = 1600 samples = 3200 bytes per span.
		assertEquals(6_400L, plan.payloadBytes)
		assertEquals(44L + 6_400L, plan.outputBytes)
		assertEquals(0, plan.pad)
		assertEquals((44L until 3_244L), plan.ranges[0])
		assertEquals((44L + 4_800L until 44L + 8_000L), plan.ranges[1])

		val source = tmp.newFile("source.wav").apply { writeBytes(bytes) }
		val target = File(tmp.root, "out.wav")
		WavSplice.write(source, target, plan) {}

		val out = target.readBytes()
		assertEquals(6_444, out.size)
		assertEquals("data", String(out, 36, 4))
		assertEquals(6_400, readInt(out, 40))
		assertEquals(6_436, readInt(out, 4))
		val expected = bytes.copyOfRange(44, 3_244) + bytes.copyOfRange(44 + 4_800, 44 + 8_000)
		assertTrue(expected.contentEquals(out.copyOfRange(44, out.size)))
	}

	@Test
	fun `an odd payload gets its RIFF pad byte and the size fields agree`() {
		// 8-bit mono at 44.1 kHz: 10 ms is 441 samples = 441 bytes, an odd payload.
		val payload = ByteArray(1_000) { (it % 200).toByte() }
		val bytes = wavBytes(payload, sampleRate = 44_100, bitsPerSample = 8)
		val facts = Wav.facts(bytes)!!
		val plan = WavSplice.plan(facts, bytes.size.toLong(), listOf(AudioSpan(0, 10)))!!

		assertEquals(441L, plan.payloadBytes)
		assertEquals(1, plan.pad)
		assertEquals(44L + 441L + 1L, plan.outputBytes)

		val source = tmp.newFile("odd.wav").apply { writeBytes(bytes) }
		val target = File(tmp.root, "odd-out.wav")
		WavSplice.write(source, target, plan) {}
		val out = target.readBytes()
		assertEquals(486, out.size)
		assertEquals(441, readInt(out, 40))
		// RIFF size counts the pad byte: 36 + 441 + 1.
		assertEquals(478, readInt(out, 4))
		assertEquals(0, out.last().toInt())
	}

	@Test
	fun `a non PCM format is refused rather than mis-sliced`() {
		val bytes = wavBytes(pcm("\u0001\u0002", 1_000), formatTag = 2) // ADPCM
		val facts = Wav.facts(bytes)!!
		assertNull(WavSplice.plan(facts, bytes.size.toLong(), listOf(AudioSpan(0, 100))))
	}

	@Test
	fun `a span that ends before it starts is dropped, not written as a negative range`() {
		val bytes = wavBytes(pcm("\u0001\u0002", 1_000))
		val facts = Wav.facts(bytes)!!
		assertNull(WavSplice.plan(facts, bytes.size.toLong(), listOf(AudioSpan(120, 80))))
	}

	@Test
	fun `cutting a stereo file keeps whole frames`() {
		val payload = ByteArray(4 * 800) { it.toByte() } // 800 stereo frames = 50 ms
		val bytes = wavBytes(payload, channels = 2)
		val facts = Wav.facts(bytes)!!
		val plan = WavSplice.plan(facts, bytes.size.toLong(), listOf(AudioSpan(0, 20)))!!
		// 20 ms = 320 frames = 1280 bytes; every range starts on a frame boundary.
		assertEquals(1_280L, plan.payloadBytes)
		assertEquals(0L, (plan.ranges[0].first - 44) % 4)
	}

	private fun readInt(bytes: ByteArray, offset: Int): Int =
		(bytes[offset].toInt() and 0xff) or
			((bytes[offset + 1].toInt() and 0xff) shl 8) or
			((bytes[offset + 2].toInt() and 0xff) shl 16) or
			((bytes[offset + 3].toInt() and 0xff) shl 24)
}
