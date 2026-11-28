package com.inhuman.ui.chat.audio

import android.content.Context
import com.inhuman.BuildConfig
import com.inhuman.core.common.diag.Diag
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.zip.ZipInputStream

/** One recognised token, in milliseconds relative to its block's start. */
data class AsrToken(
	val text: String,
	val startMs: Long,
	val endMs: Long,
)

/**
 * The on-device engine, as the app uses it.
 *
 * `OfflineAsr.open` is the only constructor callers see; the implementation
 * lives in `app/src/sherpa/kotlin` and is compiled only when the runtime AAR is
 * present. That is what keeps a build without the binary possible.
 */
interface OfflineTranscriber : AutoCloseable {
	/** Transcribes 16 kHz mono [samples]; times are relative to their start. */
	fun transcribe(samples: FloatArray, sampleRate: Int): List<AsrToken>
}

/** What the settings row and the tool list need to know. */
sealed interface OfflineAsrStatus {
	/** Engine present and a verified pack installed. */
	data object Ready : OfflineAsrStatus

	/** This APK was built without the runtime AAR. */
	data object RuntimeMissing : OfflineAsrStatus

	/** The engine is there but no pack has been imported. */
	data object PackMissing : OfflineAsrStatus

	/** A pack is in place but does not match the pinned manifest. */
	data class PackDamaged(val reason: String) : OfflineAsrStatus
}

sealed interface PackInstallResult {
	data class Installed(val pack: OfflinePack, val bytes: Long) : PackInstallResult

	data class Refused(val reason: String) : PackInstallResult
}

/**
 * The on-device recognition pack: where it lives, how it is imported, and how
 * the engine is opened.
 *
 * ## Why the pack is verified against a manifest in the APK
 *
 * The user downloads a zip by hand and hands it to the app. A zip's own
 * `manifest.json` proves nothing -- anyone can write one. The hashes compiled
 * into `OfflinePacks.ZIPFORMER_SMALL_CTC` are the authority: the import writes
 * only the files that manifest lists, checks every one of them by size and
 * SHA-256, and swaps the directory in only after the check passes. A tampered
 * or truncated download is a readable refusal, not a model the runtime loads.
 *
 * ## Why the engine is opened by class name
 *
 * `SherpaTranscriber` is compiled only in builds that carry the AAR (see
 * `app/build.gradle`). Referencing it directly would make every build require
 * the binary; loading it by name keeps that dependency one-way and lets
 * `BuildConfig.HAS_SHERPA` be the single switch.
 */
object OfflineAsr {

	/** Balanced for a table the model can read, not the engine's own maximum. */
	const val TOKEN_LINE_MAX_CHARS = 60

	val pack: OfflinePack get() = OfflinePacks.ZIPFORMER_SMALL_CTC

	private const val ROOT = "asr"

	fun root(context: Context): File = File(context.filesDir, ROOT)

	fun packDir(context: Context): File = File(root(context), "${pack.id}-v${pack.version}")

	fun status(context: Context): OfflineAsrStatus {
		if (!BuildConfig.HAS_SHERPA) return OfflineAsrStatus.RuntimeMissing
		val dir = packDir(context)
		if (!dir.isDirectory) return OfflineAsrStatus.PackMissing
		return when (val check = OfflinePacks.verify(pack, dir)) {
			PackCheck.Ok -> OfflineAsrStatus.Ready
			is PackCheck.Refused -> OfflineAsrStatus.PackDamaged(check.reason)
		}
	}

	fun ready(context: Context): Boolean = status(context) == OfflineAsrStatus.Ready

	/**
	 * Cheap "is a pack there" check for start-up: existence and sizes only.
	 *
	 * The import path has already verified the hashes, and the files live in
	 * app-private storage, so re-hashing 26 MB on every launch buys nothing;
	 * [status] still verifies, and that is what the tool calls before it spends
	 * a minute decoding.
	 */
	fun installed(context: Context): Boolean {
		if (!BuildConfig.HAS_SHERPA) return false
		val dir = packDir(context)
		if (!dir.isDirectory) return false
		return pack.files.all { file ->
			val candidate = File(dir, file.name)
			candidate.isFile && candidate.length() == file.bytes
		}
	}

	/** Open the engine when it is usable; null otherwise (caller shows why). */
	fun open(context: Context): OfflineTranscriber? {
		if (status(context) != OfflineAsrStatus.Ready) return null
		return runCatching {
			Class.forName("com.inhuman.ui.chat.audio.SherpaTranscriber")
				.getConstructor(File::class.java)
				.newInstance(packDir(context)) as OfflineTranscriber
		}.onFailure { Diag.w("audio", "offline engine could not be opened", it) }.getOrNull()
	}

	/**
	 * Install a pack zip, or refuse with a reason.
	 *
	 * Runs on the caller's IO dispatcher: the model is ~26 MB and hashing it is
	 * not a main-thread task.
	 */
	fun install(context: Context, input: InputStream): PackInstallResult {
		val expected = pack.files.associateBy { it.name }
		val root = root(context)
		if (!root.isDirectory && !root.mkdirs()) {
			return PackInstallResult.Refused("could not create the pack directory")
		}
		val staging = File(root, "staging-${System.nanoTime()}")
		if (!staging.mkdirs()) {
			return PackInstallResult.Refused("could not create a staging directory")
		}
		val written = HashSet<String>()
		try {
			ZipInputStream(input).use { zip ->
				var entries = 0
				while (true) {
					val entry = zip.nextEntry ?: break
					entries++
					if (entries > 64) {
						return PackInstallResult.Refused("the zip has too many entries to be a pack")
					}
					if (entry.isDirectory) continue
					// zips in the wild sometimes wrap the files in a folder, so
					// match on the plain file name; anything else is ignored.
					val name = entry.name.substringAfterLast('/')
					val file = expected[name] ?: continue
					if (!written.add(name)) {
						return PackInstallResult.Refused("the zip lists $name twice")
					}
					val target = File(staging, name)
					val copied = copyCapped(zip, target, file.bytes)
					if (copied != file.bytes) {
						return PackInstallResult.Refused(
							"$name is $copied bytes, the pack needs ${file.bytes}",
						)
					}
				}
			}
			val missing = expected.keys - written
			if (missing.isNotEmpty()) {
				return PackInstallResult.Refused("the zip is missing ${missing.joinToString(", ")}")
			}
			when (val check = OfflinePacks.verify(pack, staging)) {
				PackCheck.Ok -> Unit
				is PackCheck.Refused -> return PackInstallResult.Refused(check.reason)
			}
			val target = packDir(context)
			if (target.exists() && !target.deleteRecursively()) {
				return PackInstallResult.Refused("could not replace the installed pack")
			}
			if (!staging.renameTo(target)) {
				return PackInstallResult.Refused("could not move the pack into place")
			}
			return PackInstallResult.Installed(pack, pack.totalBytes)
		} catch (failure: Throwable) {
			if (failure is kotlinx.coroutines.CancellationException) throw failure
			Diag.w("audio", "pack import failed", failure)
			return PackInstallResult.Refused(failure.message ?: "could not read the zip")
		} finally {
			if (staging.exists()) staging.deleteRecursively()
		}
	}

	fun remove(context: Context): Boolean {
		val dir = packDir(context)
		val removed = !dir.exists() || dir.deleteRecursively()
		val root = root(context)
		if (removed && root.isDirectory && root.listFiles()?.isEmpty() == true) root.delete()
		return removed
	}

	/** Copy exactly up to [limit] bytes; a zip that claims more fails the check. */
	private fun copyCapped(input: InputStream, target: File, limit: Long): Long {
		var total = 0L
		FileOutputStream(target).use { output ->
			val buffer = ByteArray(64 * 1024)
			while (true) {
				val read = input.read(buffer)
				if (read <= 0) break
				total += read
				if (total > limit) return total
				output.write(buffer, 0, read)
			}
		}
		return total
	}
}
