package com.inhuman.ui.chat.audio

import android.media.MediaExtractor
import android.media.MediaFormat
import com.inhuman.core.ai.speech.Wav
import java.io.File

/**
 * What one audio file is, for `audio_info` and for deciding how to cut it.
 *
 * [wav] is non-null only for PCM RIFF: the splicer needs the parsed header, and
 * re-parsing it after probing would be a second read of the same bytes with a
 * chance to disagree.
 */
data class AudioFileInfo(
	val durationMs: Long,
	val container: String,
	val codec: String,
	val sampleRate: Int,
	val channels: Int,
	val bitRate: Int?,
	val sizeBytes: Long,
	/** One coded frame in ms: the granularity a stream copy can cut at. */
	val cutPrecisionMs: Double?,
	/** A container with a video track is refused by `edit_audio`, not silently stripped. */
	val hasVideo: Boolean,
	val wav: Wav.Facts? = null,
) {
	val channelsLabel: String get() = if (channels == 1) "mono" else if (channels == 2) "stereo" else "$channels ch"
	val bitRateLabel: String
		get() = bitRate?.takeIf { it > 0 }?.let { "${it / 1000} kbit/s" } ?: "unknown bitrate"
}

/**
 * Reading an audio file's facts with the two platform paths that actually fit.
 *
 * PCM RIFF is parsed by `Wav` because the header is the only thing there and
 * the platform extractor adds an entire decoder pipeline for a byte offset.
 * Everything else goes through `MediaExtractor`, which is also what the cutter
 * uses, so "is this file audio I can cut" has one answer.
 */
object AudioProbe {

	/** Containers whose stream copy the cutter can write back out. */
	val WRITABLE_CONTAINERS = setOf("mp4", "ogg", "wav")

	private const val HEADER_READ = 64 * 1024

	fun isWavName(name: String): Boolean =
		name.substringAfterLast('.', "").equals("wav", ignoreCase = true)

	fun probe(file: File): AudioFileInfo? {
		val size = file.length()
		if (size <= 0) return null
		if (isWavName(file.name)) return probeWav(file, size)
		return probeContainer(file, size)
	}

	private fun probeWav(file: File, size: Long): AudioFileInfo? {
		val header = file.inputStream().use { input ->
			val buffer = ByteArray(HEADER_READ)
			val read = input.read(buffer)
			if (read <= 0) null else buffer.copyOf(read)
		} ?: return null
		val facts = Wav.facts(header) ?: return null
		val duration = facts.durationMillis(size) ?: return null
		return AudioFileInfo(
			durationMs = duration,
			container = "wav",
			codec = when (facts.formatTag) {
				Wav.FORMAT_FLOAT -> "pcm_f32"
				Wav.FORMAT_EXTENSIBLE -> "pcm_ext"
				else -> "pcm_s16"
			},
			sampleRate = facts.sampleRate,
			channels = facts.channels,
			bitRate = (facts.sampleRate.toLong() * facts.blockAlign * 8)
				.takeIf { it in 1..Int.MAX_VALUE }?.toInt(),
			sizeBytes = size,
			cutPrecisionMs = 0.0,
			hasVideo = false,
			wav = facts,
		)
	}

	private fun probeContainer(file: File, size: Long): AudioFileInfo? {
		val extractor = MediaExtractor()
		return try {
			extractor.setDataSource(file.absolutePath)
			var audioIndex = -1
			var audioFormat: MediaFormat? = null
			var hasVideo = false
			for (track in 0 until extractor.trackCount) {
				val format = extractor.getTrackFormat(track)
				val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
				if (mime.startsWith("video/")) hasVideo = true
				if (audioIndex < 0 && mime.startsWith("audio/")) {
					audioIndex = track
					audioFormat = format
				}
			}
			if (audioIndex < 0 || audioFormat == null) return null

			val mime = audioFormat.getString(MediaFormat.KEY_MIME).orEmpty()
			val codec = codecName(mime)
			val sampleRate = audioFormat.intOr(MediaFormat.KEY_SAMPLE_RATE, 0)
			val channels = audioFormat.intOr(MediaFormat.KEY_CHANNEL_COUNT, 0)
			val durationUs = audioFormat.longOr(MediaFormat.KEY_DURATION, -1L)
			val extension = file.extension.lowercase()
			AudioFileInfo(
				durationMs = if (durationUs > 0) durationUs / 1000 else 0,
				container = containerFor(extension),
				codec = codec,
				sampleRate = sampleRate,
				channels = channels,
				bitRate = audioFormat.intOr(MediaFormat.KEY_BIT_RATE, 0).takeIf { it > 0 },
				sizeBytes = size,
				cutPrecisionMs = frameMs(codec, sampleRate),
				hasVideo = hasVideo,
			)
		} catch (failure: Throwable) {
			null
		} finally {
			runCatching { extractor.release() }
		}
	}

	/** Extension to the container family the writer would produce. */
	fun containerFor(extension: String): String = when (extension.lowercase()) {
		"ogg", "opus" -> "ogg"
		"mp3" -> "mp3"
		"wav", "wave" -> "wav"
		else -> "mp4"
	}

	private fun codecName(mime: String): String = when (mime) {
		"audio/mp4a-latm" -> "aac"
		"audio/opus" -> "opus"
		"audio/vorbis" -> "vorbis"
		"audio/mpeg" -> "mp3"
		"audio/flac" -> "flac"
		"audio/raw" -> "pcm"
		else -> mime.substringAfter('/')
	}

	/** How far a stream copy can move a cut: one coded frame. */
	private fun frameMs(codec: String, sampleRate: Int): Double? {
		if (sampleRate <= 0) return null
		return when (codec) {
			"aac" -> 1024.0 * 1000.0 / sampleRate
			"mp3" -> 1152.0 * 1000.0 / sampleRate
			"opus" -> 20.0
			"vorbis" -> 20.0
			"flac" -> 4096.0 * 1000.0 / sampleRate
			"pcm" -> 0.0
			else -> null
		}
	}

	private fun MediaFormat.intOr(key: String, fallback: Int): Int =
		if (containsKey(key)) runCatching { getInteger(key) }.getOrDefault(fallback) else fallback

	private fun MediaFormat.longOr(key: String, fallback: Long): Long =
		if (containsKey(key)) runCatching { getLong(key) }.getOrDefault(fallback) else fallback
}
