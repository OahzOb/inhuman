package com.inhuman.ui.chat.audio

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.security.MessageDigest

/** One file a pack installs, and the hash that makes it *the* file. */
data class PackFile(
	/** A plain file name: no separators, no "..", so a manifest cannot escape the pack directory. */
	val name: String,
	val bytes: Long,
	val sha256: String,
)

/**
 * A downloadable ASR pack: model weights plus whatever small text files the
 * runtime needs. **Never executable code** -- the engine ships in the APK; see
 * `docs/proposals/audio-editing.md` §3.5.1 for why that line is load-bearing.
 */
data class OfflinePack(
	val id: String,
	val version: String,
	/** The runtime release the pack was built for; a mismatch is refused, not risked. */
	val runtime: String,
	/** Shown before the download and in Settings: the weights have their own licence. */
	val license: String,
	val files: List<PackFile>,
) {
	val totalBytes: Long get() = files.sumOf { it.bytes }

	/** The manifest's own JSON is what gets signed; this is the text to hash. */
	fun canonicalJson(): String = buildString {
		append("{\"id\":"); append(quote(id))
		append(",\"version\":"); append(quote(version))
		append(",\"runtime\":"); append(quote(runtime))
		append(",\"license\":"); append(quote(license))
		append(",\"files\":[")
		files.forEachIndexed { index, file ->
			if (index > 0) append(',')
			append("{\"name\":"); append(quote(file.name))
			append(",\"bytes\":"); append(file.bytes)
			append(",\"sha256\":"); append(quote(file.sha256))
			append('}')
		}
		append("]}")
	}

	private fun quote(value: String): String =
		"\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
}

/** The result of asking "is this pack installed and intact?". */
sealed interface PackCheck {
	data object Ok : PackCheck

	data class Refused(val reason: String) : PackCheck
}

sealed interface PackRead {
	data class Ok(val pack: OfflinePack) : PackRead

	data class Invalid(val reason: String) : PackRead
}

/**
 * The one place a pack manifest is parsed and verified.
 *
 * ## Why the hash is the whole point
 *
 * The download is model **data** from the network into a private directory,
 * where the runtime will load it and act on it. A truncated or swapped file is
 * not a cosmetic problem: ONNX will either refuse it or, worse, run a model
 * someone else chose. Every file is therefore checked by size *and* SHA-256
 * against a manifest that itself carries the runtime release it was built for.
 *
 * ## Why names are restricted here
 *
 * A manifest is remote input. A `name` of `../../databases/x` would be a path,
 * not a file name, and would let a pack write outside its directory. Parsing
 * refuses anything that is not a single plain segment, so no later code has to
 * remember the rule.
 */
object OfflinePacks {

	/** The installed engine this pack must match, by release string. */
	const val RUNTIME = "sherpa-onnx-2.0.3"

	/**
	 * The one pack this build knows, with its hashes pinned here.
	 *
	 * The import path is a zip the user downloads by hand, so the **manifest
	 * inside the zip is not trusted**: these hashes are the authority, and a zip
	 * carrying different bytes (or a different manifest) is refused. That is
	 * what makes "user imports a file" a verified path rather than an unverified
	 * one. Sizes and hashes are the upstream files of
	 * `csukuangfj/sherpa-onnx-streaming-zipformer-small-ctc-zh-int8-2025-04-01`
	 * (Apache-2.0, see `docs/proposals/audio-editing.md` §3.5.1).
	 */
	val ZIPFORMER_SMALL_CTC = OfflinePack(
		id = "zipformer-small-ctc-zh-int8",
		version = "1",
		runtime = RUNTIME,
		license = "Apache-2.0",
		files = listOf(
			PackFile(
				name = "model.int8.onnx",
				bytes = 26_342_340,
				sha256 = "68c9c943840f7d9cf3e8a4970ba50f404feb5277f611fa82b7e72267786fa84a",
			),
			PackFile(
				name = "tokens.txt",
				bytes = 13_366,
				sha256 = "6fed8c6c248516f38e7faa19404b57413e8ce259f1cbc1fa4aebc86eac32fdfd",
			),
			PackFile(
				name = "bbpe.model",
				bytes = 255_180,
				sha256 = "503204e0690eff065e30d0e01898c9ab06d0e6dc376a741eb6846198f95b2f82",
			),
		),
	)

	/** A pack larger than this is a decision, not a download. */
	const val MAX_TOTAL_BYTES = 256L shl 20

	private val NAME = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$")
	private val SHA256 = Regex("^[0-9a-f]{64}$")

	fun parse(text: String): PackRead {
		val root = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull()
			?: return PackRead.Invalid("the pack manifest is not a JSON object")
		val id = root.text("id") ?: return PackRead.Invalid("the pack manifest has no id")
		val version = root.text("version") ?: return PackRead.Invalid("the pack manifest has no version")
		val runtime = root.text("runtime") ?: return PackRead.Invalid("the pack manifest has no runtime")
		val license = root.text("license") ?: return PackRead.Invalid("the pack manifest has no license")
		val files = (root["files"] as? JsonArray)
			?: return PackRead.Invalid("the pack manifest has no files array")
		if (files.isEmpty()) return PackRead.Invalid("the pack manifest lists no files")

		val parsed = ArrayList<PackFile>(files.size)
		for ((index, element) in files.withIndex()) {
			val file = element as? JsonObject
				?: return PackRead.Invalid("files[$index] is not an object")
			val name = file.text("name") ?: return PackRead.Invalid("files[$index] has no name")
			if (!NAME.matches(name) || name == "." || name == "..") {
				return PackRead.Invalid(
					"files[$index].name \"$name\" is not a plain file name",
				)
			}
			val bytes = file.number("bytes") ?: return PackRead.Invalid("files[$index] has no size")
			if (bytes <= 0) return PackRead.Invalid("files[$index].bytes must be positive")
			val hash = file.text("sha256")?.lowercase()
				?: return PackRead.Invalid("files[$index] has no sha256")
			if (!SHA256.matches(hash)) {
				return PackRead.Invalid("files[$index].sha256 is not a lowercase SHA-256")
			}
			if (parsed.any { it.name == name }) {
				return PackRead.Invalid("files[$index].name \"$name\" is listed twice")
			}
			parsed.add(PackFile(name, bytes, hash))
		}
		val pack = OfflinePack(id, version, runtime, license, parsed)
		if (pack.totalBytes > MAX_TOTAL_BYTES) {
			return PackRead.Invalid(
				"the pack is ${pack.totalBytes / 1024 / 1024} MiB, over the " +
					"${MAX_TOTAL_BYTES / 1024 / 1024} MiB ceiling",
			)
		}
		return PackRead.Ok(pack)
	}

	/** Whether the installed engine release is the one the pack was built for. */
	fun runtimeMatches(pack: OfflinePack, installedRuntime: String = RUNTIME): PackCheck =
		if (pack.runtime == installedRuntime) {
			PackCheck.Ok
		} else {
			PackCheck.Refused(
				"pack ${pack.id} ${pack.version} targets ${pack.runtime}, " +
					"but this app ships $installedRuntime",
			)
		}

	/**
	 * Check every file in [directory] against the manifest.
	 *
	 * A missing file, a different size and a different hash are three separate
	 * refusals because they lead to three different actions: re-download, a
	 * partial download, and a tampered or wrong file.
	 */
	fun verify(pack: OfflinePack, directory: File): PackCheck {
		for (file in pack.files) {
			val target = File(directory, file.name)
			if (!target.isFile) {
				return PackCheck.Refused("pack ${pack.id}: ${file.name} is missing")
			}
			if (target.length() != file.bytes) {
				return PackCheck.Refused(
					"pack ${pack.id}: ${file.name} is ${target.length()} bytes, " +
						"expected ${file.bytes}",
				)
			}
			val actual = sha256(target)
			if (actual != file.sha256) {
				return PackCheck.Refused(
					"pack ${pack.id}: ${file.name} does not match its manifest hash",
				)
			}
		}
		return PackCheck.Ok
	}

	/** Streaming SHA-256 as lowercase hex; never reads a 78 MB model into memory. */
	fun sha256(file: File): String {
		val digest = MessageDigest.getInstance("SHA-256")
		file.inputStream().use { input ->
			val buffer = ByteArray(64 * 1024)
			while (true) {
				val read = input.read(buffer)
				if (read <= 0) break
				digest.update(buffer, 0, read)
			}
		}
		return digest.digest().joinToString("") { "%02x".format(it) }
	}
}

private fun JsonObject.text(name: String): String? =
	(this[name] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

private fun JsonObject.number(name: String): Long? =
	(this[name] as? JsonPrimitive)?.let { it.longOrNull ?: it.intOrNull?.toLong() }
