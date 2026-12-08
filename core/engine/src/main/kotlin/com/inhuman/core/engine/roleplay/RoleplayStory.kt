package com.inhuman.core.engine.roleplay

import com.inhuman.core.files.SessionWorkspace
import com.inhuman.core.files.WorkspaceCopy
import com.inhuman.core.files.WorkspaceTransfer
import java.io.File

/** The file names and folder a story uses. */
object RoleplayStoryFiles {
	const val CARD = "card.json"
	const val SCENE = "scene.json"

	/**
	 * The one workspace folder story material lives in.
	 *
	 * There is no second root and no per-call choice: the RP material home is
	 * the built-in workshop, and a story is `rp/<story>/card.json` there. A
	 * scene started from a story keeps that workspace, so the character and its
	 * files stay in the same place. Folders under the root may be nested; the
	 * scan is what finds them.
	 */
	const val ROOT = "rp"
}

/**
 * One story folder found by [RoleplayStoryLoader.scan].
 *
 * A folder that exists but cannot start a scene is still an entry: the card
 * list shows it as one that needs fixing, with the same findings `rp_validate`
 * would print, instead of silently leaving a folder the user wrote out of the
 * list.
 */
data class StoryEntry(
	/** Workspace-relative path of the folder, `/`-separated. */
	val folder: String,
	/** The decoded story, or null when the folder cannot start a scene. */
	val story: RoleplayStory?,
	/** Blocking findings when [story] is null; warnings live on the story. */
	val issues: List<RoleplayValidator.Issue> = emptyList(),
	/** A folder-level failure (the card could not even be read). */
	val error: String? = null,
) {
	val usable: Boolean get() = story != null

	/** The name a card shows: the card's own name, then the folder name. */
	val name: String
		get() = story?.card?.name?.trim().orEmpty().ifBlank { folder.substringAfterLast('/') }
}

/** What scanning a story root found. */
data class StoryScan(
	val entries: List<StoryEntry>,
	/**
	 * True when a bound cut the scan short.
	 *
	 * Read as "there may be more", never as "that is all": the card list shows
	 * a note rather than quietly presenting a partial list as complete.
	 */
	val truncated: Boolean,
)

/** What copying a story folder between workspaces produced. */
sealed interface StoryImport {
	/**
	 * @param folder workspace-relative path of the copy.
	 * @param files the file names copied, in order.
	 * @param sceneSkipped non-null when `scene.json` exists but could not be
	 *   copied; the folder still starts a scene without it.
	 * @param imagesCopied how many of the card's pictures were copied into the
	 *   copy's `assets/` folder and rewritten into its card JSON.
	 * @param imagesSkipped the card's picture paths that could not be copied; the
	 *   rewritten card drops them, because a path into the source workspace is
	 *   not a path this one has.
	 */
	data class Ok(
		val folder: String,
		val files: List<String>,
		val sceneSkipped: String? = null,
		val imagesCopied: Int = 0,
		val imagesSkipped: List<String> = emptyList(),
	) : StoryImport

	data class Failed(val reason: String) : StoryImport
}

/**
 * A story read from one workspace folder.
 *
 * [cardJson] is kept verbatim rather than re-encoded: the scene's persona
 * snapshot stores it as text so an unknown field from a newer release survives
 * the copy. [sceneJson] is the normalized scene to store on the conversation
 * (`"{}"` for a story with no scene), while [scene] is the decoded value for
 * callers that need the fields.
 */
data class RoleplayStory(
	val folder: String,
	val cardJson: String,
	val card: RoleplayCard,
	val scene: RoleplayScene?,
	val sceneJson: String,
	val warnings: List<RoleplayValidator.Issue>,
)

/** What reading a story folder produced. */
sealed interface StoryOutcome {
	data class Ok(val story: RoleplayStory) : StoryOutcome

	/**
	 * The folder exists but its files cannot be used: missing card, malformed
	 * JSON or an exceeded limit. [issues] is the same list the `rp_validate`
	 * tool would show, so the dialog and the model agree.
	 */
	data class Invalid(val issues: List<RoleplayValidator.Issue>) : StoryOutcome

	/** The folder itself could not be read (missing, outside the workspace, ...). */
	data class Failed(val reason: String) : StoryOutcome
}

/**
 * Read role-play material from a workspace folder.
 *
 * This is the user-facing counterpart of `rp_validate`: the same
 * [RoleplayValidator] and [RoleplayCodec] decide whether a folder can start a
 * scene, so a story the assistant built and checked with `rp_validate` is
 * accepted by the dialog, and a folder the dialog refuses is refused for the
 * same printed reason. It runs next to the engine rather than in the Android
 * layer because it is plain JVM file access through the one path gate,
 * [SessionWorkspace.resolve], and is tested there.
 *
 * Reading is bounded by `WorkspaceLimits.maxReadBytes`; a card is prompt
 * content and is additionally bounded by [RoleplayLimits.MAX_CARD_CHARS], which
 * the validator reports as an ordinary issue.
 */
object RoleplayStoryLoader {

	/** How deep below `rp/` a story folder may sit. */
	const val SCAN_DEPTH = 3

	/** How many folders one scan may open before it reports a truncated list. */
	const val SCAN_FOLDERS = 200

	/** How many stories one scan may read before it reports a truncated list. */
	const val SCAN_STORIES = 60

	/**
	 * Scan [root] for story folders.
	 *
	 * A folder is a story when it directly contains `card.json`; the scan then
	 * does not descend into it (a story folder may hold other material, and a
	 * `card.json` below it would be a second, unrelated story). Folders without
	 * a card are walked up to [maxDepth] levels below the root, so a user who
	 * groups stories in sub-folders is still found.
	 *
	 * An absent root is an empty scan, not a failure: that is the state before
	 * anything has been authored, and it must render as "nothing here yet"
	 * rather than as an error row. Every path goes through
	 * [SessionWorkspace.resolve], so a link out of the workspace is skipped by
	 * the same gate as every other read.
	 */
	fun scan(
		workspace: SessionWorkspace,
		root: String = RoleplayStoryFiles.ROOT,
		maxDepth: Int = SCAN_DEPTH,
		maxFolders: Int = SCAN_FOLDERS,
		maxStories: Int = SCAN_STORIES,
	): StoryScan {
		val cleanRoot = root.trim().trim('/')
		val rootDir = when (val resolved = workspace.resolve(cleanRoot)) {
			is SessionWorkspace.Resolution.Ok -> resolved.file
			is SessionWorkspace.Resolution.Rejected -> return StoryScan(emptyList(), false)
		}
		if (!rootDir.isDirectory) return StoryScan(emptyList(), false)

		val entries = mutableListOf<StoryEntry>()
		var foldersOpened = 0
		var truncated = false
		// Breadth-first, so a truncated scan keeps the shallow stories -- the
		// by-convention `rp/<story>/` ones -- rather than an arbitrary deep set.
		val queue = ArrayDeque<Pair<String, Int>>()
		queue += cleanRoot to 0
		while (queue.isNotEmpty()) {
			val (path, depth) = queue.removeFirst()
			if (foldersOpened >= maxFolders) {
				truncated = true
				break
			}
			val dir = when (val resolved = workspace.resolve(path)) {
				is SessionWorkspace.Resolution.Ok -> resolved.file
				is SessionWorkspace.Resolution.Rejected -> continue
			}
			if (!dir.isDirectory) continue
			foldersOpened++
			val children = runCatching { dir.listFiles().orEmpty() }
				.getOrDefault(emptyArray())
				.asSequence()
				.filter { it.isDirectory && !it.name.startsWith(".") }
				.sortedBy { it.name.lowercase() }
				.toList()
			for (child in children) {
				val childPath = if (path.isEmpty()) child.name else "$path/${child.name}"
				val resolvedChild = when (val resolved = workspace.resolve(childPath)) {
					is SessionWorkspace.Resolution.Ok -> resolved.file
					is SessionWorkspace.Resolution.Rejected -> continue
				}
				if (File(resolvedChild, RoleplayStoryFiles.CARD).isFile) {
					if (entries.size >= maxStories) {
						truncated = true
						continue
					}
					entries += when (val loaded = load(workspace, childPath)) {
						is StoryOutcome.Ok -> StoryEntry(childPath, loaded.story)

						is StoryOutcome.Invalid -> StoryEntry(
							folder = childPath,
							story = null,
							issues = loaded.issues,
						)

						is StoryOutcome.Failed -> StoryEntry(
							folder = childPath,
							story = null,
							error = loaded.reason,
						)
					}
				} else if (depth + 1 < maxDepth) {
					queue += childPath to (depth + 1)
				}
			}
		}
		return StoryScan(entries, truncated)
	}

	/**
	 * Copy one story folder from [source] into [target]'s story root.
	 *
	 * A copy, never a reference -- the same rule as every other workspace
	 * transfer, because a shared file would let one conversation's rollback
	 * write into the other's material. The destination folder is named after
	 * the source folder and gets " (2)" rather than replacing an existing
	 * story. Only the two files the loader reads are copied: a story is exactly
	 * `card.json` plus an optional `scene.json`, and anything else in the source
	 * folder is the user's own file, not part of the character.
	 *
	 * The copy does not validate first. A folder that cannot start a scene
	 * today is still worth importing, because the workshop is where it can be
	 * repaired -- refusing the copy would leave the broken story stranded in a
	 * workspace the editor no longer offers.
	 */
	fun importStory(
		source: SessionWorkspace,
		folder: String,
		target: SessionWorkspace,
		targetRoot: String = RoleplayStoryFiles.ROOT,
	): StoryImport {
		val cleanFolder = folder.trim().trim('/')
		val cleanRoot = targetRoot.trim().trim('/')
		val cardPath = join(cleanFolder, RoleplayStoryFiles.CARD)
		when (val resolved = source.resolve(cardPath)) {
			is SessionWorkspace.Resolution.Rejected -> return StoryImport.Failed(resolved.reason)
			is SessionWorkspace.Resolution.Ok ->
				if (!resolved.file.isFile) return StoryImport.Failed("${displayPath(cleanFolder)} has no ${RoleplayStoryFiles.CARD}")
		}
		val desired = cleanFolder.substringAfterLast('/').ifBlank { "story" }
		val targetFolder = uniqueFolder(target, cleanRoot, desired)
			?: return StoryImport.Failed("could not find a free story folder name in ${displayPath(cleanRoot)}")

		val copied = mutableListOf<String>()
		when (val outcome = WorkspaceCopy.file(source, cardPath, target, targetFolder)) {
			is WorkspaceTransfer.Outcome.Failed -> return StoryImport.Failed(outcome.reason)
			is WorkspaceTransfer.Outcome.Ok -> copied += RoleplayStoryFiles.CARD
		}

		val scenePath = join(cleanFolder, RoleplayStoryFiles.SCENE)
		val sceneExists = when (val resolved = source.resolve(scenePath)) {
			is SessionWorkspace.Resolution.Rejected -> false
			is SessionWorkspace.Resolution.Ok -> resolved.file.isFile
		}
		var sceneSkipped: String? = null
		if (sceneExists) {
			when (val outcome = WorkspaceCopy.file(source, scenePath, target, targetFolder)) {
				is WorkspaceTransfer.Outcome.Ok -> copied += RoleplayStoryFiles.SCENE
				is WorkspaceTransfer.Outcome.Failed -> sceneSkipped = outcome.reason
			}
		}
		// The card's pictures are workspace files too, but they live wherever
		// the source card put them (usually `rp/cards/<slug>/`), and a path from
		// one workspace means nothing in another. Copy them beside the story and
		// rewrite the card, so the copy does not arrive with a gallery of broken
		// references. A picture that cannot be copied is dropped from the
		// rewritten card and reported, never kept as a path that cannot resolve.
		val images = copyCardImages(source, target, targetFolder, cardPath)
		if (images is ImageCopy.Failed) return StoryImport.Failed(images.reason)
		val imageCopy = images as ImageCopy.Done
		return StoryImport.Ok(
			targetFolder,
			copied,
			sceneSkipped,
			imagesCopied = imageCopy.copied,
			imagesSkipped = imageCopy.skipped,
		)
	}

	/** What carrying a card's pictures into the copied story produced. */
	private sealed interface ImageCopy {
		data class Done(
			val copied: Int = 0,
			val skipped: List<String> = emptyList(),
		) : ImageCopy

		data class Failed(val reason: String) : ImageCopy
	}

	/**
	 * Copy a card's pictures into `<targetFolder>/assets/` and rewrite its paths.
	 *
	 * The card was already copied verbatim by [importStory]; this overwrites it
	 * with the same card whose `avatar`/`gallery` now point at the copies. The
	 * source card is read through the same ceiling as [load]. A card that cannot
	 * be decoded or has no pictures is left exactly as copied -- importing a
	 * broken story is still allowed, and a story without pictures needs no
	 * rewrite.
	 */
	private fun copyCardImages(
		source: SessionWorkspace,
		target: SessionWorkspace,
		targetFolder: String,
		cardPath: String,
	): ImageCopy {
		val cardFile = when (val resolved = source.resolve(cardPath)) {
			is SessionWorkspace.Resolution.Ok -> resolved.file
			is SessionWorkspace.Resolution.Rejected -> return ImageCopy.Done()
		}
		val raw = when (val read = read(source, cardFile)) {
			is ReadResult.Ok -> read.text
			is ReadResult.Failed -> return ImageCopy.Done()
		}
		val card = RoleplayCodec.decodeCard(raw) ?: return ImageCopy.Done()
		val images = RoleplayCardImages.all(card)
		if (images.isEmpty()) return ImageCopy.Done()

		val assets = join(targetFolder, ASSETS)
		val rewritten = mutableMapOf<String, String>()
		val skipped = mutableListOf<String>()
		for (path in images) {
			when (val outcome = WorkspaceCopy.file(source, path, target, assets)) {
				is WorkspaceTransfer.Outcome.Ok -> rewritten[path] = outcome.relativePath
				is WorkspaceTransfer.Outcome.Failed -> skipped += path
			}
		}
		// Rewritten even when nothing could be copied: a path into the source
		// workspace is not usable here, so the copy must not keep it. The skipped
		// list is what tells the user a picture was lost.
		val updated = card.copy(
			avatar = rewritten[card.avatar].orEmpty(),
			gallery = card.gallery.mapNotNull { rewritten[it] },
		)
		val json = RoleplayCodec.encodeCard(updated)
		if (json.isEmpty()) return ImageCopy.Done(copied = rewritten.size, skipped = skipped)
		val destination = join(targetFolder, RoleplayStoryFiles.CARD)
		return when (
			val outcome = WorkspaceTransfer(target).import(
				destinationPath = destination,
				maxBytes = null,
			) { java.io.ByteArrayInputStream(json.toByteArray(Charsets.UTF_8)) }
		) {
			is WorkspaceTransfer.Outcome.Ok ->
				ImageCopy.Done(copied = rewritten.size, skipped = skipped)

			is WorkspaceTransfer.Outcome.Failed -> ImageCopy.Failed(
				"the story was copied but its card could not be rewritten for the " +
					"pictures: ${outcome.reason}",
			)
		}
	}

	/** The folder inside a copied story that holds its pictures. */
	private const val ASSETS = "assets"

	/**
	 * Load [folder] as a story.
	 *
	 * `card.json` is required; `scene.json` is optional. A file that exists but
	 * is empty/invalid is an invalid story, not "no card": silently starting
	 * with a different character than the folder describes would be worse than
	 * telling the user which file to fix.
	 */
	fun load(workspace: SessionWorkspace, folder: String): StoryOutcome {
		val cleanFolder = folder.trim().trim('/')
		val cardFile = when (val resolved = resolveFile(workspace, cleanFolder, RoleplayStoryFiles.CARD)) {
			is FileResult.Ok -> resolved.file
			is FileResult.Failed -> return StoryOutcome.Failed(resolved.reason)
		}
		val cardRaw = when (val read = read(workspace, cardFile)) {
			is ReadResult.Ok -> read.text
			is ReadResult.Failed -> return StoryOutcome.Failed(read.reason)
		}
		val cardResult = RoleplayValidator.validateCard(cardRaw)
		if (!cardResult.ok) return StoryOutcome.Invalid(cardResult.issues)
		val card = RoleplayCodec.decodeCard(cardRaw)
			?: return StoryOutcome.Invalid(
				cardResult.issues + RoleplayValidator.Issue(
					"",
					"no field is set; this file would be read as 'not a roleplay card'",
				),
			)

		val warnings = cardResult.issues.filter { it.warning }.toMutableList()
		var scene: RoleplayScene? = null
		when (val resolved = resolveOptionalFile(workspace, cleanFolder, RoleplayStoryFiles.SCENE)) {
			is OptionalFile.Failed -> return StoryOutcome.Failed(resolved.reason)
			OptionalFile.Absent -> Unit
			is OptionalFile.Present -> {
				val sceneRaw = when (val read = read(workspace, resolved.file)) {
					is ReadResult.Ok -> read.text
					is ReadResult.Failed -> return StoryOutcome.Failed(read.reason)
				}
				val sceneResult = RoleplayValidator.validateScene(sceneRaw)
				if (!sceneResult.ok) return StoryOutcome.Invalid(sceneResult.issues)
				warnings += sceneResult.issues.filter { it.warning }
				scene = RoleplayCodec.decodeScene(sceneRaw)
			}
		}
		return StoryOutcome.Ok(
			RoleplayStory(
				folder = cleanFolder,
				cardJson = cardRaw,
				card = card,
				scene = scene,
				sceneJson = RoleplayCodec.encodeScene(scene ?: RoleplayScene()).ifEmpty { "{}" },
				warnings = warnings,
			),
		)
	}

	private sealed interface FileResult {
		data class Ok(val file: File) : FileResult
		data class Failed(val reason: String) : FileResult
	}

	/** The optional file's three states: present, absent, or a path failure. */
	private sealed interface OptionalFile {
		data class Present(val file: File) : OptionalFile
		data object Absent : OptionalFile
		data class Failed(val reason: String) : OptionalFile
	}

	private fun resolveFile(
		workspace: SessionWorkspace,
		folder: String,
		name: String,
	): FileResult {
		val path = join(folder, name)
		return when (val resolved = workspace.resolve(path)) {
			is SessionWorkspace.Resolution.Rejected -> FileResult.Failed(resolved.reason)
			is SessionWorkspace.Resolution.Ok -> {
				val file = resolved.file
				if (!file.exists() || !file.isFile) {
					return FileResult.Failed("${displayPath(folder)} has no $name")
				}
				FileResult.Ok(file)
			}
		}
	}

	/**
	 * Resolve `folder/name`, where the file is optional.
	 *
	 * A malformed path is still a failure: the folder itself is checked first by
	 * [load], and a rejection here means the scene path escaped the workspace,
	 * which must not be treated as "no scene".
	 */
	private fun resolveOptionalFile(
		workspace: SessionWorkspace,
		folder: String,
		name: String,
	): OptionalFile {
		val path = join(folder, name)
		return when (val resolved = workspace.resolve(path)) {
			is SessionWorkspace.Resolution.Rejected -> OptionalFile.Failed(resolved.reason)
			is SessionWorkspace.Resolution.Ok -> {
				val file = resolved.file
				when {
					!file.exists() -> OptionalFile.Absent
					!file.isFile -> OptionalFile.Failed("${displayPath(path)} is not a file")
					else -> OptionalFile.Present(file)
				}
			}
		}
	}

	/**
	 * Read a text file under the workspace read ceiling.
	 *
	 * A fake absent marker is never read: [load] checks `exists()` before
	 * [read]; this is only here to keep the optional-file branch explicit.
	 */
	private sealed interface ReadResult {
		data class Ok(val text: String) : ReadResult
		data class Failed(val reason: String) : ReadResult
	}

	private fun read(workspace: SessionWorkspace, file: File): ReadResult {
		val limit = workspace.limits.maxReadBytes
		val size = file.length()
		if (size > limit) {
			return ReadResult.Failed(
				"${workspace.relativize(file)} is $size bytes, over the $limit-byte read limit",
			)
		}
		return runCatching { ReadResult.Ok(file.readText()) }
			.getOrElse { failure -> ReadResult.Failed("could not read ${workspace.relativize(file)}: ${failure.message}") }
	}

	/**
	 * A folder name under [cleanRoot] that does not exist yet.
	 *
	 * " (2)" rather than overwriting, the same rule every other workspace
	 * import follows: a second import of one story is usually a second copy.
	 */
	private fun uniqueFolder(target: SessionWorkspace, cleanRoot: String, desired: String): String? {
		val safe = desired.replace('/', '-').replace('\\', '-').trim().trim('.').ifBlank { "story" }
		var n = 1
		while (n <= 200) {
			val candidate = if (n == 1) safe else "$safe ($n)"
			val folder = if (cleanRoot.isEmpty()) candidate else "$cleanRoot/$candidate"
			when (val resolved = target.resolve(folder)) {
				is SessionWorkspace.Resolution.Rejected -> return null
				is SessionWorkspace.Resolution.Ok -> if (!resolved.file.exists()) return folder
			}
			n++
		}
		return null
	}

	private fun join(folder: String, name: String): String =
		if (folder.isEmpty()) name else "$folder/$name"

	private fun displayPath(path: String): String =
		if (path.isEmpty()) "the workspace root" else path
}
