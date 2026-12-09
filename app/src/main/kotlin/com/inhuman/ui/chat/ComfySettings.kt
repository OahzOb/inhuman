package com.inhuman.ui.chat

import com.inhuman.core.ai.provider.comfy.ComfyRecipe
import com.inhuman.core.ai.provider.comfy.ComfyRecipeCodec
import com.inhuman.core.ai.provider.comfy.ComfyRecipeResult
import com.inhuman.core.ai.provider.comfy.ComfyRecipeSource
import com.inhuman.core.data.secret.SecureStore
import java.io.File
import java.security.MessageDigest

/**
 * Where the ComfyUI server lives, and where its recipes are kept.
 *
 * The address is one `SecureStore` entry, the same store every other endpoint
 * uses: a loopback or LAN address is not a secret, but keeping configuration in
 * one place is what makes "the app is configured" a question with a single
 * answer. The recipes themselves are files, not preferences: one JSON document
 * each, so a user can copy one off the phone, and the model's recipe and the
 * user's are stored by the same code.
 */
object ComfySettings {

	/** `comfy.base_url`. Blank means the capability is not configured. */
	const val KEY_URL = "comfy.base_url"

	/**
	 * Whether a finished background job may start a turn.
	 *
	 * Off by default: a fired turn spends a request the user did not type.
	 */
	const val KEY_REPORT = "comfy.background_report"

	/**
	 * The configured base URL, or null when it is missing or not an address this
	 * app will call.
	 *
	 * The classification is [MediaEndpointScope], shared with the paid media
	 * backends: https anywhere, http on the user's own network. A ComfyUI
	 * server is not a special case of transport.
	 */
	fun baseUrl(secure: SecureStore): String? = secure.get(KEY_URL)
		?.trim()
		?.takeIf { it.isNotEmpty() && mediaEndpointScope(it).usable }

	fun isConfigured(secure: SecureStore): Boolean = baseUrl(secure) != null

	/** Off unless the user turned it on; a completion then spends one request. */
	fun backgroundReport(secure: SecureStore): Boolean =
		secure.get(KEY_REPORT)?.toBooleanStrictOrNull() == true

	fun setBackgroundReport(secure: SecureStore, on: Boolean) {
		secure.put(KEY_REPORT, on.toString())
	}

	/** One `comfy/recipes` directory per install, inside app-private storage. */
	fun recipeDirectory(filesDir: File): File = File(filesDir, "comfy/recipes")
}

/** A recipe as the settings screen lists it. */
data class ComfyRecipeSummary(
	val name: String,
	val nodes: Int,
	val classes: List<String>,
	val file: File,
	/** Non-null when the file did not parse: shown instead of the counts. */
	val problem: String? = null,
)

/**
 * The on-disk recipe collection.
 *
 * Every file is `slug-<hash>.json`; the name inside the document is the one the
 * tool takes, so renaming a file by hand does not rename the recipe and two
 * names that slugify the same cannot overwrite each other. A file that does not
 * parse is kept and reported rather than deleted: it is the user's text, and
 * silently dropping it is how a recipe disappears with its reason.
 */
class ComfyRecipeStore(private val directory: File) {

	private fun ensureDirectory() {
		if (!directory.isDirectory) directory.mkdirs()
	}

	fun files(): List<File> = directory.listFiles()
		?.filter { it.isFile && it.name.endsWith(".json") }
		?.sortedBy { it.name }
		.orEmpty()

	/** Every parseable recipe, in file order. */
	fun recipes(): List<ComfyRecipe> = files().mapNotNull { file ->
		val raw = runCatching { file.readText() }.getOrNull() ?: return@mapNotNull null
		when (val parsed = ComfyRecipeCodec.parse(raw, ComfyRecipeSource.User)) {
			is ComfyRecipeResult.Ok -> parsed.recipe
			is ComfyRecipeResult.Invalid -> null
		}
	}

	fun find(name: String): ComfyRecipe? = recipes().firstOrNull { it.name == name }

	fun summaries(): List<ComfyRecipeSummary> = files().map { file ->
		val raw = runCatching { file.readText() }.getOrNull()
			?: return@map ComfyRecipeSummary(file.nameWithoutExtension, 0, emptyList(), file, "unreadable")
		when (val parsed = ComfyRecipeCodec.parse(raw, ComfyRecipeSource.User)) {
			is ComfyRecipeResult.Ok -> ComfyRecipeSummary(
				name = parsed.recipe.name,
				nodes = parsed.recipe.nodeIds.size,
				classes = parsed.recipe.classes().distinct(),
				file = file,
			)
			is ComfyRecipeResult.Invalid -> ComfyRecipeSummary(
				name = file.nameWithoutExtension,
				nodes = 0,
				classes = emptyList(),
				file = file,
				problem = parsed.reasons.joinToString("; "),
			)
		}
	}

	/**
	 * Write one recipe, replacing a recipe of the same name.
	 *
	 * Saving by name is deliberate: a model that iterates on its own recipe
	 * updates it instead of filling the list with near-duplicates, and the user
	 * reading the list sees one entry per name.
	 */
	fun save(recipe: ComfyRecipe): File {
		ensureDirectory()
		val target = fileFor(recipe.name)
		val text = ComfyRecipeCodec.encode(recipe)
		val staging = File(directory, target.name + ".tmp")
		staging.writeText(text)
		if (target.exists()) target.delete()
		// A rename is atomic on both filesystems this app ships on, so a crash
		// mid-save cannot leave a half-written recipe that parses as broken.
		if (!staging.renameTo(target)) {
			staging.copyTo(target, overwrite = true)
			staging.delete()
		}
		// A rename changes the slug, so an older file with the same document
		// name but a different spelling of it must not survive as a duplicate.
		files().filter { it != target }.forEach { other ->
			val raw = runCatching { other.readText() }.getOrNull() ?: return@forEach
			val parsed = ComfyRecipeCodec.parse(raw, ComfyRecipeSource.User)
			if (parsed is ComfyRecipeResult.Ok && parsed.recipe.name == recipe.name) other.delete()
		}
		return target
	}

	fun delete(recipe: ComfyRecipe): Boolean = fileFor(recipe.name).let {
		it.exists() && it.delete()
	}

	fun delete(file: File): Boolean = file.exists() && file.delete()

	/**
	 * Delete every file whose recipe is called [name].
	 *
	 * By name rather than by path because a rename changes the file name: after
	 * the user edits `name` inside the JSON, the old slug is no longer derivable
	 * from the new one, and the old file must not survive as a ghost entry.
	 */
	fun deleteByName(name: String): Boolean {
		var removed = false
		for (file in files()) {
			val raw = runCatching { file.readText() }.getOrNull() ?: continue
			val parsed = ComfyRecipeCodec.parse(raw, ComfyRecipeSource.User)
			if (parsed is ComfyRecipeResult.Ok && parsed.recipe.name == name) {
				removed = file.delete() || removed
			}
		}
		val canonical = fileFor(name)
		if (canonical.exists()) removed = canonical.delete() || removed
		return removed
	}

	private fun fileFor(name: String): File {
		val slug = name.lowercase()
			.filter { it.isLetterOrDigit() || it == '-' || it == '_' }
			.take(32)
			.ifEmpty { "recipe" }
		return File(directory, "$slug-${shortHash(name)}.json")
	}

	private fun shortHash(text: String): String {
		val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
		return digest.take(4).joinToString("") { "%02x".format(it) }
	}
}

/**
 * The settings screen's view of the ComfyUI server.
 *
 * `url` is the draft the user is typing, not the stored value: saving is an
 * explicit act, because a half-typed address must not become the one the tools
 * call. `paste` is the import box -- one recipe at a time, pasted from
 * ComfyUI's "Save (API Format)" output.
 */
/**
 * One recipe open in the editor.
 *
 * [originalName] is the recipe the edit started from, or null for a copy/new
 * one; a rename is therefore just a different `name` in the JSON, and the save
 * path removes the old file. The JSON is the whole contract -- the editor does
 * not try to offer fields for it, because a recipe's shape is ComfyUI's, not
 * this app's (`docs/proposals/comfyui-backend.md` §3.2).
 */
/** A template plus the server entries its one blank can take. */
data class ComfyTemplateUi(
	val id: String,
	val label: String,
	val entries: List<String>,
)

data class ComfyRecipeEdit(
	val originalName: String?,
	val json: String,
	val error: String? = null,
)

data class ComfyUiState(
	val url: String = "",
	val paste: String = "",
	val recipes: List<ComfyRecipeSummary> = emptyList(),
	val status: String? = null,
	val statusIsError: Boolean = false,
	val busy: Boolean = false,
	val dialogOpen: Boolean = false,
	/** Non-null while a recipe is open in the editor. */
	val editing: ComfyRecipeEdit? = null,
	/** Whether a finished background job may start a turn (off by default). */
	val reportBackground: Boolean = false,
	/** A built-in template waiting for the server value that fills its blank. */
	val template: ComfyTemplateUi? = null,
)
