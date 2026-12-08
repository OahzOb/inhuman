package com.inhuman.core.engine.roleplay

/**
 * The card's display images: one portrait and a gallery.
 *
 * ## What these are, and what they are not
 *
 * An image is **display data**, like the stage's palette: [RoleplayPrompt]
 * never renders it, so no path reaches the system message, the wire or the
 * cache prefix, and nothing here can add a tool or change an approval. A card
 * with only images is still a card (an image-only card is legal but unusual);
 * a scene freezes the paths with the rest of the card in
 * `conversations.rpSnapshotJson`.
 *
 * The bytes are **workspace files**, not a second store: the card editor copies
 * a picture the user picked into the workshop (`rp/cards/<slug>/...`) and the
 * card keeps the workspace-relative path, so the image travels with the
 * workspace's backup and export. The model cannot see it unless it lists the
 * files; the app resolves it through the one workspace fence at paint time and
 * draws a placeholder when it is missing.
 *
 * ## Paths are validated here, because a path is not prose
 *
 * A plain text limit cannot say "this is a URL", "this escapes the workspace" or
 * "this is not an image". [findings] is what `rp_validate` reports and what the
 * editor refuses to save, so a hand-written card file cannot smuggle a remote
 * URL or a traversal path into the page. The file's *existence* is checked by
 * the app at paint time (an engine has no workspace); a missing file is drawn
 * as a placeholder, never as a broken page.
 */
object RoleplayCardImages {

	/** The extensions the app can decode on Android. */
	val EXTENSIONS: Set<String> = linkedSetOf("png", "jpg", "jpeg", "webp", "gif")

	/** One reason an image reference cannot be used. */
	enum class Problem {
		Empty,
		TooLong,
		NotRelative,
		UnsupportedType,
		TooMany,
		;

		/** The validator's one-line English wording; the UI localises its own. */
		fun describe(): String = when (this) {
			Empty -> "the path is empty"
			TooLong -> "the path is longer than ${RoleplayLimits.IMAGE_PATH_MAX} characters"
			NotRelative -> "the path is not a plain workspace-relative path"
			UnsupportedType -> "the file type is not one of ${EXTENSIONS.joinToString(", ")}"
			TooMany -> "more than ${RoleplayLimits.MAX_GALLERY} gallery images"
		}
	}

	/** One bad reference, named by the JSON field it came from. */
	data class Finding(val field: String, val problem: Problem)

	/** The card's portrait, then its gallery, with blanks and repeats removed. */
	fun all(card: RoleplayCard): List<String> = buildList {
		if (card.avatar.isNotBlank()) add(card.avatar)
		card.gallery.forEach { if (it.isNotBlank() && it != card.avatar) add(it) }
	}

	/** The canonical form: trimmed paths, no blanks, no repeats, order kept. */
	fun normalize(card: RoleplayCard): RoleplayCard {
		val gallery = card.gallery.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
		return card.copy(avatar = card.avatar.trim(), gallery = gallery)
	}

	/** Why one path cannot be a workspace image, or null when it is usable. */
	fun problem(path: String): Problem? {
		val value = path.trim()
		if (value.isEmpty()) return Problem.Empty
		if (value.length > RoleplayLimits.IMAGE_PATH_MAX) return Problem.TooLong
		// The workspace fence takes '/'-separated relative paths only. A
		// backslash is not a separator on Android, and letting it through would
		// make one path mean two things depending on who resolves it.
		if (value.contains('\\')) return Problem.NotRelative
		if (value.startsWith("/")) return Problem.NotRelative
		if (value.any { it.isISOControl() || it == ':' }) return Problem.NotRelative
		val segments = value.split('/')
		if (segments.any { it.isEmpty() || it == "." || it == ".." }) return Problem.NotRelative
		val name = segments.last()
		val ext = name.substringAfterLast('.', "").lowercase()
		if (name.indexOf('.') <= 0 || ext !in EXTENSIONS) return Problem.UnsupportedType
		return null
	}

	/**
	 * Every image reference the validator should refuse.
	 *
	 * The gallery's own size is a finding too: the field has no character limit
	 * that could express "at most nine pictures".
	 */
	fun findings(card: RoleplayCard): List<Finding> {
		val findings = mutableListOf<Finding>()
		if (card.avatar.isNotBlank()) {
			problem(card.avatar)?.let { findings += Finding("avatar", it) }
		}
		if (card.gallery.size > RoleplayLimits.MAX_GALLERY) {
			findings += Finding("gallery", Problem.TooMany)
		}
		card.gallery.forEachIndexed { index, path ->
			problem(path)?.let { findings += Finding("gallery[$index]", it) }
		}
		return findings
	}
}
