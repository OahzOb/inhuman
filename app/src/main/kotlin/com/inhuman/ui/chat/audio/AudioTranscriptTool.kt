package com.inhuman.ui.chat.audio

import android.content.Context
import com.inhuman.BuildConfig
import com.inhuman.core.ai.Tool
import com.inhuman.core.ai.ToolResult
import com.inhuman.core.common.diag.Diag
import com.inhuman.core.files.SessionWorkspace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/**
 * Transcribes a recording **on this device** and returns numbered lines with
 * their times, so the model can find the parts the user means.
 *
 * ## Why this is a local tool and not the paid one
 *
 * `transcribe` uploads the file to an ASR backend and returns text with no
 * times. This one has the opposite trade-off on purpose: the weights are a pack
 * the user downloaded by hand, the recognition runs on the phone, nothing
 * leaves it, and every line carries the times a cut needs. The transcript is
 * worse than a cloud model's -- that is stated in the description so the model
 * does not over-trust it -- but it is a map to the timeline, which is what
 * cutting needs.
 *
 * The tool is **absent**, not failing, when the build has no engine or no pack
 * is installed (`OfflineAsr` owns that state, `ToolCatalog` hides the row).
 * That is the same rule the media tools follow: a row that cannot do anything
 * is a claim the app does not honour.
 */
class AudioTranscriptTool(
	private val workspace: SessionWorkspace,
	private val context: Context,
) : Tool {

	override val name = "transcribe_segments"

	override val mutates = false

	override val description = """
		Transcribe a recording from the workspace on this device (no network, no
		cost) and return numbered lines with their times. Use it to find which
		parts to keep or cut, then pass millisecond ranges to edit_audio.

		The recognition runs locally and its text is approximate: domain terms
		and names are often wrong, so match on how a line sounds and where it
		sits, not on exact spelling. Line times are accurate enough for cutting;
		if you want a cut to land in a pause, run audio_silences first and move
		the edge into a silent span.

		A 30-minute recording takes about a minute here. The result is capped;
		raise max_lines to read further.
	""".trimIndent()

	override val parameters: Map<String, Any?> = mapOf(
		"type" to "object",
		"properties" to mapOf(
			"path" to mapOf("type" to "string", "description" to "Workspace audio path."),
			"max_lines" to mapOf(
				"type" to "integer",
				"description" to "How many transcript lines to return (default 300, at most 800).",
			),
		),
		"required" to listOf("path"),
	)

	override suspend fun execute(arguments: JsonObject): ToolResult {
		val path = arguments["path"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
			?: return ToolResult.error("path is required")
		val file = when (val resolution = workspace.resolve(path)) {
			is SessionWorkspace.Resolution.Ok -> resolution.file.takeIf { it.isFile }
			is SessionWorkspace.Resolution.Rejected -> null
		} ?: return ToolResult.error("not a file: $path")
		val maxLines = arguments["max_lines"]?.jsonPrimitive?.intOrNull?.coerceIn(1, 800) ?: 300

		if (!BuildConfig.HAS_SHERPA) {
			return ToolResult.error(
				"this build has no on-device recognition engine; the paid transcribe tool is the only " +
					"transcription available here",
			)
		}
		when (val status = OfflineAsr.status(context)) {
			OfflineAsrStatus.Ready -> Unit
			OfflineAsrStatus.RuntimeMissing -> return ToolResult.error(
				"on-device recognition is not available in this build",
			)
			OfflineAsrStatus.PackMissing -> return ToolResult.error(
				"the offline recognition pack is not installed; the user can add it under " +
					"Settings -> Voice -> Offline speech pack",
			)
			is OfflineAsrStatus.PackDamaged -> return ToolResult.error(
				"the installed offline pack failed its integrity check (${status.reason}); " +
					"the user should import it again",
			)
		}

		val transcriber = OfflineAsr.open(context)
			?: return ToolResult.error("the offline engine could not be opened; import the pack again")
		val started = System.currentTimeMillis()
		val tokens = ArrayList<AsrToken>(4096)
		var blockStartMs = 0L
		try {
			val decoded = withContext(Dispatchers.IO) {
				val scope = currentCoroutineContext()
				AsrPcm.decode(
					file = file,
					ensureActive = { scope.ensureActive() },
				) { samples ->
					val window = transcriber.transcribe(samples, AsrPcm.TARGET_RATE)
					for (token in window) {
						tokens.add(
							token.copy(
								startMs = token.startMs + blockStartMs,
								endMs = token.endMs + blockStartMs,
							),
						)
					}
					blockStartMs += samples.size * 1000L / AsrPcm.TARGET_RATE
				}
			}
			if (!decoded) {
				return ToolResult.error("$path has no audio track this app can decode")
			}
		} catch (failure: Throwable) {
			if (failure is CancellationException) throw failure
			Diag.w("audio", "on-device transcription failed", failure)
			return ToolResult.error(failure.message ?: "on-device transcription failed")
		} finally {
			transcriber.close()
		}

		val lines = TranscriptLines.fromTokens(tokens)
		val elapsedMs = System.currentTimeMillis() - started
		if (lines.isEmpty()) {
			return ToolResult.ok(
				"the on-device recognizer found no speech in $path (${AudioPlan.formatMs(elapsedMs)})",
			)
		}
		val shown = minOf(lines.size, maxLines)
		return ToolResult.ok(
			buildString {
				appendLine(TranscriptTable.format(lines, cap = maxLines))
				appendLine()
				appendLine(
					"transcribed on this device in ${AudioPlan.formatMs(elapsedMs)}; " +
						"names and domain terms are unreliable",
				)
				if (shown < lines.size) appendLine("($shown of ${lines.size} lines shown; raise max_lines to read the rest)")
				append(
					"next: pick a line range and call edit_audio with millisecond times; " +
						"run audio_silences first to move a cut edge into a pause",
				)
			}.trimEnd(),
		)
	}
}
