package com.inhuman.ui.chat.audio

import com.inhuman.core.ai.Tool
import com.inhuman.core.ai.ToolResult
import com.inhuman.core.files.SessionWorkspace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.File

/**
 * The three audio tools, kept together because they share one vocabulary:
 * `audio_info` describes the timeline, `audio_silences` finds the pauses a cut
 * can land in, and `edit_audio` cuts with the numbers those two produced.
 *
 * None of them touches the network. The agent can already see and change this
 * workspace; trimming a recording in it is the same class of operation as
 * writing a document, which is why the three are ordinary workspace tools and
 * not a switch, a mode or an exception.
 */

/** Output ceiling for one edit call. See `docs/proposals/audio-editing.md` §3.4. */
internal const val MAX_AUDIO_OUTPUT_BYTES = 64L shl 20

private fun formatSize(bytes: Long): String = when {
	bytes < 1024 -> "$bytes B"
	bytes < 1024 * 1024 -> "${bytes / 1024} KB"
	else -> "%.1f MB".format(bytes / 1024.0 / 1024.0)
}

private fun formatDuration(ms: Long): String = AudioPlan.formatMs(ms)

/** Resolve a workspace path to an existing regular file, or a readable error. */
private fun resolveFile(
	workspace: SessionWorkspace,
	path: String,
): File? = when (val resolution = workspace.resolve(path)) {
	is SessionWorkspace.Resolution.Ok ->
		resolution.file.takeIf { it.isFile }

	is SessionWorkspace.Resolution.Rejected -> null
}

class AudioInfoTool(private val workspace: SessionWorkspace) : Tool {

	override val name = "audio_info"

	override val mutates = false

	override val description = """
		Look at an audio file in the workspace and report its duration, container,
		codec, sample rate, channels and the precision a cut can snap to.

		Call this before editing a recording you have not looked at: the duration
		is what edit_audio's ranges are clamped to, and the precision tells you
		how far a container copy may move a cut (PCM WAV is exact; AAC moves by
		about one 23 ms frame).
	""".trimIndent()

	override val parameters: Map<String, Any?> = mapOf(
		"type" to "object",
		"properties" to mapOf(
			"path" to mapOf("type" to "string", "description" to "Workspace audio path."),
		),
		"required" to listOf("path"),
	)

	override suspend fun execute(arguments: JsonObject): ToolResult {
		val path = arguments["path"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
			?: return ToolResult.error("path is required")
		val file = resolveFile(workspace, path) ?: return ToolResult.error("not a file: $path")
		val info = withContext(Dispatchers.IO) { AudioProbe.probe(file) }
			?: return ToolResult.error("$path is not an audio file this app can read")
		val precision = info.cutPrecisionMs?.let {
			if (it <= 0.0) {
				"exact (PCM samples)"
			} else {
				"about %.1f ms (one ${info.codec} frame); cut times snap to it".format(it)
			}
		} ?: "unknown"
		return ToolResult.ok(
			buildString {
				appendLine("path: $path")
				appendLine(
					"container: ${info.container}, codec: ${info.codec}, " +
						"${info.channelsLabel}, ${info.sampleRate} Hz, ${info.bitRateLabel}",
				)
				appendLine("duration: ${formatDuration(info.durationMs)} (${info.durationMs} ms)")
				appendLine("size: ${formatSize(info.sizeBytes)}")
				appendLine("cut precision: $precision")
				if (info.hasVideo) appendLine("note: the file also has a video track; it will not be edited here")
			}.trimEnd(),
		)
	}
}

class AudioSilencesTool(private val workspace: SessionWorkspace) : Tool {

	override val name = "audio_silences"

	override val mutates = false

	override val description = """
		Find the pauses in a workspace audio file: silent spans with their start and
		end in source time.

		Use this to choose cut boundaries that fall inside a pause instead of in
		the middle of a word. It decodes the file once (no network, no cost) and
		returns spans in the same time base edit_audio cuts in.
	""".trimIndent()

	override val parameters: Map<String, Any?> = mapOf(
		"type" to "object",
		"properties" to mapOf(
			"path" to mapOf("type" to "string", "description" to "Workspace audio path."),
			"min_silence_ms" to mapOf(
				"type" to "integer",
				"description" to "Shortest pause to report. Default 800.",
			),
			"threshold_db" to mapOf(
				"type" to "number",
				"description" to "20 ms frames quieter than this are silent. Default -40.",
			),
			"max_results" to mapOf(
				"type" to "integer",
				"description" to "Maximum spans to list. Default 200.",
			),
		),
		"required" to listOf("path"),
	)

	override suspend fun execute(arguments: JsonObject): ToolResult {
		val path = arguments["path"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
			?: return ToolResult.error("path is required")
		val minSilenceMs = (arguments["min_silence_ms"]?.jsonPrimitive?.longOrNull ?: 800L)
			.coerceIn(100L, 60_000L)
		val thresholdDb = (arguments["threshold_db"]?.jsonPrimitive?.contentOrNull?.toFloatOrNull() ?: -40f)
			.coerceIn(-80f, -10f)
		val maxResults = (arguments["max_results"]?.jsonPrimitive?.intOrNull ?: 200).coerceIn(1, 1000)
		val file = resolveFile(workspace, path) ?: return ToolResult.error("not a file: $path")

		val decoded = withContext(Dispatchers.IO) {
			AudioLevels.decode(file) { ensureActive() }
		} ?: return ToolResult.error("could not decode $path (an unsupported codec, or an unreadable file)")
		val spans = SilenceMap.detect(
			levels = decoded.levels,
			totalMs = decoded.durationMs,
			thresholdDb = thresholdDb,
			minSilenceMs = minSilenceMs,
		)
		val shown = spans.take(maxResults)
		val silentMs = spans.sumOf { it.durationMs }
		return ToolResult.ok(
			buildString {
				appendLine(
					"decoded ${formatDuration(decoded.durationMs)} at ${decoded.sampleRate} Hz " +
						"(${decoded.levels.size} frames of ${SilenceMap.FRAME_MS} ms)",
				)
				appendLine("threshold ${thresholdDb} dBFS, minimum pause $minSilenceMs ms")
				appendLine(
					"silent spans: ${spans.size} (${formatDuration(silentMs)}, " +
						"${SilenceMap.coveragePercent(spans, decoded.durationMs)}% of the file)",
				)
				for ((index, span) in shown.withIndex()) {
					val mark = when {
						span.head -> "  head"
						span.tail -> "  tail"
						else -> ""
					}
					appendLine(
						"%2d. %s–%s  (%.1f s)%s".format(
							index + 1,
							formatDuration(span.startMs),
							formatDuration(span.endMs),
							span.durationMs / 1000.0,
							mark,
						),
					)
				}
				if (spans.size > shown.size) {
					appendLine(
						"(only the first ${shown.size} of ${spans.size} are listed; " +
							"raise max_results for the rest)",
					)
				}
				if (spans.isEmpty()) {
					appendLine("no pause longer than $minSilenceMs ms at $thresholdDb dBFS")
				}
				appendLine("times are source time, the same ones edit_audio cuts in")
			}.trimEnd(),
		)
	}
}

class AudioEditTool(private val workspace: SessionWorkspace) : Tool {

	override val name = "edit_audio"

	override val mutates = true

	override val description = """
		Cut spans out of a workspace audio file and write the result as a new
		file. The source is never modified.

		`cuts` are spans to REMOVE, in source time, from the same timeline
		audio_info reports. The kept parts are joined, so the output is shorter by
		the removed duration. PCM WAV is cut sample-exactly; MP4/M4A and OGG/Opus
		are copied without re-encoding and cut on coded-frame boundaries (the
		result says how far a cut really landed). Use audio_silences first if you
		want the cuts to fall inside pauses. Never overwrites: the default output
		name carries a suffix, and an explicit `output` that exists is refused.
	""".trimIndent()

	override val parameters: Map<String, Any?> = mapOf(
		"type" to "object",
		"properties" to mapOf(
			"path" to mapOf("type" to "string", "description" to "Source audio path."),
			"cuts" to mapOf(
				"type" to "array",
				"description" to "Spans to remove, in source time.",
				"items" to mapOf(
					"type" to "object",
					"properties" to mapOf(
						"start_ms" to mapOf("type" to "integer", "description" to "Start, ms."),
						"end_ms" to mapOf("type" to "integer", "description" to "End, ms (exclusive)."),
					),
					"required" to listOf("start_ms", "end_ms"),
				),
			),
			"output" to mapOf(
				"type" to "string",
				"description" to "Optional output path; defaults to <name>-edit.<ext>.",
			),
		),
		"required" to listOf("path", "cuts"),
	)

	override suspend fun execute(arguments: JsonObject): ToolResult {
		val path = arguments["path"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
			?: return ToolResult.error("path is required")
		val cuts = try {
			parseCuts(arguments)
		} catch (failure: IllegalArgumentException) {
			return ToolResult.error(failure.message ?: "cuts is invalid")
		}
		val source = resolveFile(workspace, path) ?: return ToolResult.error("not a file: $path")
		val info = withContext(Dispatchers.IO) { AudioProbe.probe(source) }
			?: return ToolResult.error("$path is not an audio file this app can read")

		val plan = when (val result = AudioPlan.plan(cuts, info.durationMs)) {
			is AudioEditPlan.Refused -> return ToolResult.error(result.reason)
			is AudioEditPlan.Ok -> result
		}

		val extension = source.extension.lowercase()
		val requested = arguments["output"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
		val target = if (requested != null) {
			val resolved = when (val resolution = workspace.resolve(requested)) {
				is SessionWorkspace.Resolution.Ok -> resolution.file
				is SessionWorkspace.Resolution.Rejected -> return ToolResult.error(resolution.reason)
			}
			val targetExtension = resolved.extension.lowercase()
			if (targetExtension != extension) {
				return ToolResult.error(
					"the output extension .$targetExtension does not match the source .$extension; " +
						"this tool copies the source container and does not convert formats",
				)
			}
			resolved
		} else {
			workspace.resolve(uniqueOutputName(source)) .let { resolution ->
				when (resolution) {
					is SessionWorkspace.Resolution.Ok -> resolution.file
					is SessionWorkspace.Resolution.Rejected -> return ToolResult.error(resolution.reason)
				}
			}
		}
		if (target == source) return ToolResult.error("the output path is the source file")

		val outcome = withContext(Dispatchers.IO) {
			AudioRewriter(workspace).rewrite(
				source = source,
				info = info,
				kept = plan.kept,
				target = target,
				maxOutputBytes = MAX_AUDIO_OUTPUT_BYTES,
				ensureActive = { ensureActive() },
			)
		}
		return when (outcome) {
			is AudioWriteOutcome.Refused -> ToolResult.error(outcome.reason)
			is AudioWriteOutcome.Ok -> {
				val result = outcome.result
				val removedMs = info.durationMs - plan.kept.sumOf { it.durationMs }
				ToolResult.ok(
					buildString {
						appendLine(
							"wrote ${workspace.relativize(target)} " +
								"(${formatSize(result.outputBytes)}, " +
								"${formatDuration(info.durationMs - removedMs)})",
						)
						appendLine(
							"removed ${plan.removed.size} span(s), $removedMs ms: " +
								AudioPlan.describeSpans(plan.removed),
						)
						appendLine(
							"kept ${plan.kept.size} span(s): " +
								AudioPlan.describeSpans(plan.kept),
						)
						appendLine(
							if (result.maxBoundaryErrorMs <= 0.0) {
								"boundary error: none (sample-exact)"
							} else {
								"boundary error: up to %.1f ms (coded-frame aligned)".format(
									result.maxBoundaryErrorMs,
								)
							},
						)
						appendLine("source untouched: $path")
					}.trimEnd(),
				)
			}
		}
	}

	private fun parseCuts(arguments: JsonObject): List<AudioSpan> {
		val array = arguments["cuts"]?.jsonArray
			?: throw IllegalArgumentException("cuts is required")
		if (array.isEmpty()) throw IllegalArgumentException("cuts is empty")
		return array.mapIndexed { index, element ->
			val obj = element.jsonObject
			val start = obj["start_ms"]?.jsonPrimitive?.longOrNull
				?: throw IllegalArgumentException("cuts[$index].start_ms is required")
			val end = obj["end_ms"]?.jsonPrimitive?.longOrNull
				?: throw IllegalArgumentException("cuts[$index].end_ms is required")
			AudioSpan(start, end)
		}
	}

	private fun uniqueOutputName(source: File): String {
		val name = source.name
		val dot = name.lastIndexOf('.')
		val base = if (dot > 0) name.substring(0, dot) else name
		val extension = if (dot > 0) name.substring(dot) else ""
		var candidate = "$base-edit$extension"
		var n = 2
		while (workspace.resolve(candidate).let {
				it is SessionWorkspace.Resolution.Ok && it.file.exists()
			}
		) {
			candidate = "$base-edit ($n)$extension"
			n++
			if (n > 200) return "$base-edit-$n$extension"
		}
		return candidate
	}
}
