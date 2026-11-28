package com.inhuman.ui.chat.audio

// P2 groundwork: **not wired to any tool today** (P2 was decided against on
// 2026-11-28; see `docs/proposals/audio-editing.md`). These helpers group speech
// into chunks a cloud ASR could be asked about and refuse before the first paid
// call when the count exceeds the budget. They are kept for a future
// "accurate text + local timeline" mode; the shipped transcript path is
// SegmentSlicer + TranscriptLines, not this file.

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/** One recognised sentence, with source-relative times in milliseconds. */
data class AsrSentence(
	val beginMs: Long,
	val endMs: Long,
	val text: String,
	/** The service's per-request speaker id, when it returns one. */
	val speakerId: Int? = null,
)

/**
 * What one recognition response contained.
 *
 * [hasTimestamps] is the capability answer `transcribe_segments` is gated on: a
 * backend that returns only [plainText] cannot support "select a line", and the
 * tool must then be **absent**, not present and always failing
 * (`docs/proposals/audio-editing.md` §3.1).
 */
data class AsrTranscript(
	val hasTimestamps: Boolean,
	val sentences: List<AsrSentence>,
	val plainText: String,
)

/**
 * Parses the recognition responses this app's backends produce.
 *
 * ## Why parsing is separated from the client
 *
 * The two backends answer in different shapes. Qwen's ASR can return
 * `output.sentences[]` with `begin_time`/`end_time` (and `speaker_id` when
 * diarization is on); DeepSeek returns `text` + `duration_ms` and no times at
 * all. The tool needs one answer -- what lines, with which times -- and the
 * capability question ("can this backend support selecting a line?") is decided
 * here, in a pure function a JVM test can pin without a key or a network.
 *
 * ## Why it is deliberately tolerant
 *
 * A service may put sentences under `output`, at the top level, or under
 * `output.transcripts[]` (the async/file shape); a field may be absent rather
 * than null. The parser accepts those layouts and reports
 * `hasTimestamps = false` rather than throwing, because "this response has no
 * times" is an answer, not a crash: the caller shows a readable refusal.
 */
object AsrTranscriptParser {

	fun parse(root: JsonObject): AsrTranscript? {
		val output = root["output"] as? JsonObject
		val plain = root.string("text") ?: output?.string("text")

		val candidates = listOfNotNull(
			root.array("sentences"),
			output?.array("sentences"),
			output?.array("transcripts")
				?.mapNotNull { (it as? JsonObject)?.array("sentences") }
				?.flatten(),
		)
		for (candidate in candidates) {
			val sentences = candidate.mapNotNull { parseSentence(it as? JsonObject) }
			if (sentences.isNotEmpty()) {
				return AsrTranscript(
					hasTimestamps = true,
					sentences = sentences,
					plainText = plain ?: sentences.joinToString("") { it.text },
				)
			}
		}
		if (plain.isNullOrBlank()) return null
		return AsrTranscript(hasTimestamps = false, sentences = emptyList(), plainText = plain)
	}

	private fun parseSentence(obj: JsonObject?): AsrSentence? {
		if (obj == null) return null
		val text = obj.string("text")?.trim()
		if (text.isNullOrBlank()) return null
		// `begin_time`/`end_time` are the documented names; the dash forms are
		// what some clients ask for when they write the request. A sentence
		// without a start cannot be selected, so it is dropped rather than
		// given the previous sentence's time.
		val begin = obj.number("begin_time") ?: obj.number("begin-time") ?: return null
		val end = obj.number("end_time") ?: obj.number("end-time") ?: (begin + 1)
		if (end < begin) return null
		return AsrSentence(
			beginMs = begin.coerceAtLeast(0),
			endMs = end.coerceAtLeast(begin),
			text = text,
			speakerId = obj.number("speaker_id")?.toInt() ?: obj.number("speaker-id")?.toInt(),
		)
	}
}

private fun JsonObject.string(name: String): String? =
	(this[name] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

private fun JsonObject.number(name: String): Long? =
	(this[name] as? JsonPrimitive)?.let { primitive ->
		primitive.longOrNull
			?: primitive.intOrNull?.toLong()
			// A service that quotes its numbers is still answering the question.
			?: primitive.contentOrNull?.trim()?.toDoubleOrNull()?.toLong()
	}

private fun JsonObject.array(name: String): JsonArray? =
	(this[name] as? JsonArray)?.takeIf { it.isNotEmpty() }
