package com.inhuman.ui.chat.audio

import com.inhuman.core.common.diag.Diag
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineZipformer2CtcModelConfig
import java.io.File

/**
 * The on-device engine: sherpa-onnx streaming Zipformer CTC over a downloaded
 * pack. Compiled only into builds that carry the runtime AAR.
 *
 * ## Why this file reaches into the native layer by reflection
 *
 * sherpa-onnx 2.0.3's Android AAR exposes **only** `AssetManager` constructors,
 * so its public Kotlin API can load a model bundled in the APK and nothing
 * else. The JNI underneath already has `newFromFile(config)` -- the file-based
 * model path is what the non-Android bindings use -- but no Kotlin constructor
 * calls it, and this project's decision is that the model must be a pack the
 * user imports, not an asset in the APK.
 *
 * So the instance is allocated without its constructor and handed the pointer
 * `newFromFile` returns. Measured on the tablet before this was written: init
 * 1,225 ms, RTF 0.0238, token timestamps present. It is *the* fragile point of
 * the feature, which is why `app/build.gradle` keeps the AAR's classes from
 * being shrunk and why `OfflineAsr.open` turns any failure into "engine
 * unavailable" instead of a crash.
 */
class SherpaTranscriber(packDir: File) : OfflineTranscriber {

	private val recognizer: OnlineRecognizer

	init {
		val model = File(packDir, "model.int8.onnx")
		val tokens = File(packDir, "tokens.txt")
		val config = OnlineRecognizerConfig(
			featConfig = FeatureConfig(sampleRate = AsrPcm.TARGET_RATE, featureDim = 80),
			modelConfig = OnlineModelConfig(
				zipformer2Ctc = OnlineZipformer2CtcModelConfig(model = model.absolutePath),
				tokens = tokens.absolutePath,
				numThreads = 4,
				modelType = "zipformer2_ctc",
			),
		)
		recognizer = createFromFiles(config)
	}

	/**
	 * Transcribes 1 second at a time and cuts the result at the engine's own
	 * endpoints.
	 *
	 * ## Why not the per-token times
	 *
	 * `result.tokens` for this pack is **byte-level BPE vocabulary syntax**, not
	 * text (`ǥƤƧ` is 大), and its symbols do not invert to bytes with a fixed
	 * mapping. Printing them gave the first on-device transcript as a page of
	 * `ƌŊōƌĶŋ`; aligning them to text needs the vocabulary's own decoder, which
	 * this artifact does not expose. `result.text` is correct, so the split
	 * point is the engine's endpoint detection instead: it ends a stream where
	 * speech pauses, which is both a natural row boundary and a known time.
	 *
	 * The endpoint is checked after each second of audio, so a row's end is
	 * within a second of the pause -- then `SegmentSlicer` spreads the row's own
	 * characters inside it, and a cut snaps out of the remainder with the
	 * silence map.
	 */
	override fun transcribe(samples: FloatArray, sampleRate: Int): List<AsrToken> {
		val rate = if (sampleRate > 0) sampleRate else AsrPcm.TARGET_RATE
		val step = maxOf(1, rate)
		val rows = ArrayList<AsrToken>()
		val stream = recognizer.createStream()
		var segmentStartMs = 0L
		var fedMs = 0L
		try {
			var offset = 0
			while (offset < samples.size) {
				val count = minOf(step, samples.size - offset)
				stream.acceptWaveform(samples.copyOfRange(offset, offset + count), rate)
				offset += count
				fedMs += count * 1000L / rate
				while (recognizer.isReady(stream)) recognizer.decode(stream)
				if (recognizer.isEndpoint(stream)) {
					rows.addAll(
						SegmentSlicer.slice(
							recognizer.getResult(stream).text,
							segmentStartMs,
							fedMs,
						),
					)
					segmentStartMs = fedMs
					recognizer.reset(stream)
				}
			}
			stream.inputFinished()
			while (recognizer.isReady(stream)) recognizer.decode(stream)
			rows.addAll(
				SegmentSlicer.slice(recognizer.getResult(stream).text, segmentStartMs, fedMs),
			)
		} finally {
			stream.release()
		}
		return rows
	}

	override fun close() {
		runCatching { recognizer.release() }
			.onFailure { Diag.w("audio", "offline engine release failed", it) }
	}
	private companion object {

		@Suppress("UNCHECKED_CAST")
		fun createFromFiles(config: OnlineRecognizerConfig): OnlineRecognizer {
			val cls = OnlineRecognizer::class.java
			val unsafeClass = Class.forName("sun.misc.Unsafe")
			val unsafe = unsafeClass.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
			val allocate = unsafeClass.getMethod("allocateInstance", Class::class.java)
			val instance = allocate.invoke(unsafe, cls) as OnlineRecognizer
			val newFromFile = cls.getDeclaredMethod("newFromFile", OnlineRecognizerConfig::class.java)
				.apply { isAccessible = true }
			val pointer = newFromFile.invoke(instance, config) as Long
			check(pointer != 0L) { "sherpa-onnx refused the pack files" }
			cls.getDeclaredField("ptr").apply { isAccessible = true }.setLong(instance, pointer)
			runCatching {
				cls.getDeclaredField("config").apply { isAccessible = true }.set(instance, config)
			}
			return instance
		}
	}
}
