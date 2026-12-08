package com.inhuman.ui.chat

import com.inhuman.core.common.diag.Diag
import com.inhuman.core.files.SessionWorkspace
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import java.io.File

/**
 * One turn's Moments (朋友圈) posts, written by the agent as a workspace file.
 *
 * ## Why a file rather than tool arguments
 *
 * A post is content: it can be a paragraph, and a turn can be several of them.
 * Passing that through a tool call's JSON arguments makes every post a field of
 * one giant argument, which is awkward for the model to write incrementally and
 * impossible to split across calls. The agent already has `write_file` and
 * `append_file`, so the natural shape is "write `moments/<name>.json`, then
 * publish it": `post_moments` receives one path, validates the file, and returns
 * a proposal the chat renders as a card. The file is also what the Moments page
 * reads, so the page can be rebuilt after a reload without a database row.
 *
 * ## What is not here
 *
 * This type is not prompt content and not capability: it is a display format.
 * Posts never reach the system message; the model sees only the tool result
 * (the compact manifest below). The page renders text and workspace images only
 * -- it never fetches anything, and an image path must resolve inside the
 * conversation's workspace.
 *
 * ## Lenient read, strict publish
 *
 * [parse] reports structural problems instead of throwing: `post_moments`
 * returns them to the model to fix, and the page shows a broken file as broken
 * rather than making the whole page fail. Unknown fields are ignored so a file
 * written by a newer release still renders.
 */
object Moments {

    /** The file format version; bump when a field's meaning changes. */
    const val VERSION = 1

    /** The workspace folder posts live in; the page scans exactly this root. */
    const val ROOT = "moments"

    /** One publish is one turn's set of posts, not a month of them. */
    const val MAX_POSTS = 5

    /** One post's body; a post is a card, not a chapter. */
    const val MAX_TEXT = 2000

    /** Optional author override; the conversation's character/assistant is the fallback. */
    const val MAX_AUTHOR = 40

    /** Optional display time, e.g. "昨天 23:40"; the file's mtime is the fallback. */
    const val MAX_TIME = 30

    /** A photo post's images, in display order. */
    const val MAX_IMAGES = 9

    const val MAX_TITLE = 80
    const val MAX_SOURCE = 60
    const val MAX_SUMMARY = 400

    /** Comments under one post: a few other voices, not a thread. */
    const val MAX_COMMENTS = 5

    /** One comment is a line or two, not a post. */
    const val MAX_COMMENT_TEXT = 300

    /** A comment's author, when it is not the post's author. */
    const val MAX_COMMENT_AUTHOR = 40

    const val MAX_COMMENT_TIME = 30

    /** A moments file is text; anything larger is not the format this app writes. */
    const val MAX_FILE_BYTES = 64L * 1024

    /** One image the page will draw; keeps a typo from attempting a huge read. */
    const val MAX_IMAGE_BYTES = 24L * 1024 * 1024

    /** Scan bounds: the page lists at most this many files. */
    const val MAX_SCAN_FILES = 100

    /** A page total, not a per-file one: a long feed is still a page. */
    const val MAX_SCAN_BYTES = 8L * 1024 * 1024

    private val SLUG = Regex("^[a-z0-9][a-z0-9_-]*$")
    private val FILE_SLUG = Regex("^[a-z0-9][a-z0-9_-]*\\.json$")

    private val IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg", "webp", "gif")

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Whether [path] is the one shape `post_moments` accepts: `moments/<slug>.json`.
     *
     * One level deep and lower-case only. A nested path would still be readable
     * but would put posts in a folder the page does not scan, so the tool refuses
     * it up front instead of publishing something the reader cannot find.
     */
    fun isMomentsPath(path: String?): Boolean {
        val clean = path?.trim().orEmpty()
        if (!clean.startsWith("$ROOT/")) return false
        val name = clean.removePrefix("$ROOT/")
        return FILE_SLUG.matches(name)
    }

    /** A filename the page will scan, without the root prefix. */
    fun isMomentsFileName(name: String): Boolean = FILE_SLUG.matches(name)

    /** Where the file's posts would be drawn, or null for a path outside the root. */
    fun pathOf(name: String): String? = if (isMomentsFileName(name)) "$ROOT/$name" else null

    /**
     * Parse and validate one file.
     *
     * [problems] is written for the model: it names the post index and the field
     * so the agent can fix the file and call `post_moments` again. It never
     * includes prose from the file.
     */
    fun parse(raw: String): MomentsCheck {
        val problems = mutableListOf<String>()
        val root = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
            ?: return MomentsCheck(null, listOf("the file is not a JSON object"))
        val version = root["version"]?.jsonInt() ?: VERSION
        if (version != VERSION) {
            problems += "version $version is not supported; write version $VERSION"
        }
        val array = root["posts"] as? JsonArray
            ?: return MomentsCheck(null, problems + "posts must be an array")
        if (array.isEmpty()) problems += "a moments file needs at least one post"
        if (array.size > MAX_POSTS) {
            problems += "${array.size} posts, over the $MAX_POSTS-post limit; split the turn into another call"
        }
        val posts = array.take(MAX_POSTS).mapIndexedNotNull { index, element ->
            parsePost(element, index, problems)
        }
        return MomentsCheck(
            file = if (problems.isEmpty()) MomentsFile(posts) else null,
            problems = problems,
        )
    }

    private fun parsePost(element: kotlinx.serialization.json.JsonElement, index: Int, problems: MutableList<String>): MomentsPost? {
        val subject = "posts[$index]"
        val obj = element as? JsonObject ?: run {
            problems += "$subject must be an object"
            return null
        }
        val type = obj.text("type").lowercase()
        val kind = MomentsKind.fromOrNull(type) ?: run {
            problems += "$subject.type must be one of " +
                MomentsKind.entries.joinToString(", ") { it.id } + " (got \"${type.take(20)}\")"
            return null
        }
        val text = obj.text("text")
        val author = obj.text("author")
        val avatar = obj.text("avatar")
        val time = obj.text("time")
        val images = (obj["images"] as? JsonArray)?.mapNotNull { element ->
            (element as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        }.orEmpty()
        val title = obj.text("title")
        val source = obj.text("source")
        val summary = obj.text("summary")
        val commentArray = obj["comments"] as? JsonArray
        if (commentArray != null && commentArray.size > MAX_COMMENTS) {
            problems += "$subject has ${commentArray.size} comments, over the $MAX_COMMENTS limit"
        }
        val comments = commentArray.orEmpty().mapIndexedNotNull { commentIndex, commentElement ->
            parseComment(commentElement, "$subject.comments[$commentIndex]", problems)
        }

        if (text.length > MAX_TEXT) problems += "$subject.text is ${text.length} characters, over the $MAX_TEXT limit"
        if (author.length > MAX_AUTHOR) problems += "$subject.author is over the $MAX_AUTHOR-character limit"
        if (avatar.isNotBlank() && !isWorkspaceImagePath(avatar)) {
            problems += "$subject.avatar is not a workspace image path " +
                "(relative to the workspace, one of ${IMAGE_EXTENSIONS.joinToString("/")})"
        }
        if (time.length > MAX_TIME) problems += "$subject.time is over the $MAX_TIME-character limit"
        when (kind) {
            MomentsKind.Text -> {
                if (text.isBlank()) problems += "$subject.text is required for a text post"
                if (images.isNotEmpty()) problems += "$subject is a text post but sets images; use type \"photo\""
            }
            MomentsKind.Photo -> {
                if (images.isEmpty()) problems += "$subject is a photo post but sets no images"
                if (images.size > MAX_IMAGES) problems += "$subject has ${images.size} images, over the $MAX_IMAGES limit"
                images.forEachIndexed { imageIndex, path ->
                    if (!isWorkspaceImagePath(path)) {
                        problems += "$subject.images[$imageIndex] is not a workspace image path " +
                            "(relative to the workspace, one of ${IMAGE_EXTENSIONS.joinToString("/")})"
                    }
                }
                if (title.isNotBlank() || source.isNotBlank() || summary.isNotBlank()) {
                    problems += "$subject is a photo post but sets link fields; use type \"link\""
                }
            }
            MomentsKind.Link -> {
                if (title.isBlank()) problems += "$subject.title is required for a link post"
                if (title.length > MAX_TITLE) problems += "$subject.title is over the $MAX_TITLE-character limit"
                if (source.length > MAX_SOURCE) problems += "$subject.source is over the $MAX_SOURCE-character limit"
                if (summary.length > MAX_SUMMARY) problems += "$subject.summary is over the $MAX_SUMMARY-character limit"
                if (images.isNotEmpty()) problems += "$subject is a link post but sets images; use type \"photo\""
            }
        }
        return MomentsPost(
            kind = kind,
            type = type,
            text = text,
            author = author,
            avatar = avatar,
            time = time,
            images = images,
            title = title,
            source = source,
            summary = summary,
            comments = comments,
        )
    }

    /**
     * One comment under a post.
     *
     * Comments are content like the posts: the agent writes them in the same
     * file, with the speaker's name. There is no user reply or like in this
     * format; the reader can still talk to the agent in the chat.
     */
    private fun parseComment(
        element: kotlinx.serialization.json.JsonElement,
        subject: String,
        problems: MutableList<String>,
    ): MomentsComment? {
        val obj = element as? JsonObject ?: run {
            problems += "$subject must be an object"
            return null
        }
        val text = obj.text("text")
        val author = obj.text("author")
        val avatar = obj.text("avatar")
        val time = obj.text("time")
        if (text.isBlank()) problems += "$subject.text is required"
        if (text.length > MAX_COMMENT_TEXT) {
            problems += "$subject.text is over the $MAX_COMMENT_TEXT-character limit"
        }
        if (author.length > MAX_COMMENT_AUTHOR) {
            problems += "$subject.author is over the $MAX_COMMENT_AUTHOR-character limit"
        }
        if (avatar.isNotBlank() && !isWorkspaceImagePath(avatar)) {
            problems += "$subject.avatar is not a workspace image path " +
                "(relative to the workspace, one of ${IMAGE_EXTENSIONS.joinToString("/")})"
        }
        if (time.length > MAX_COMMENT_TIME) {
            problems += "$subject.time is over the $MAX_COMMENT_TIME-character limit"
        }
        return MomentsComment(author = author, text = text, time = time, avatar = avatar)
    }

    /**
     * Whether [path] is an image this app will draw from the workspace.
     *
     * The page and the tool share this predicate; the tool additionally proves
     * the file exists, is small enough and starts with a real image header.
     */
    fun isWorkspaceImagePath(path: String): Boolean {
        if (path.isEmpty() || path.length > 240) return false
        if (path.startsWith("/") || path.startsWith("..")) return false
        if (path.contains("://") || path.contains('\\') || path.startsWith("data:")) return false
        if (path.split('/').any { it == ".." || it.isEmpty() }) return false
        val name = path.substringBefore('?').substringAfterLast('/')
        return name.substringAfterLast('.', "").lowercase() in IMAGE_EXTENSIONS
    }

    /**
     * The tool result's persisted form: where the posts are and how many.
     *
     * The chat card needs only this; the page reads the file itself. Keeping the
     * manifest small is also why the manifest (not the posts) is what later
     * requests replay.
     */
    fun manifest(path: String, file: MomentsFile): String = buildJsonObject {
        put("path", path)
        put("posts", file.posts.size)
        put("images", file.posts.sumOf { it.images.size })
    }.toString()

    fun parseManifest(raw: String?): MomentsManifest? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        // The file may have been parsed from a stored tool result that carried
        // the model-facing text instead; only a manifest-shaped object matches.
        val obj = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return null
        val path = obj.text("path")
        if (!isMomentsPath(path)) return null
        val posts = obj["posts"]?.jsonInt() ?: return null
        val images = obj["images"]?.jsonInt() ?: return null
        if (posts < 0 || images < 0) return null
        return MomentsManifest(path, posts, images)
    }

    /**
     * Every valid file under `moments/`, newest first, plus what could not be read.
     *
     * The page is a reader, so a broken file is reported as broken rather than
     * making the page fail; a missing root is an empty page, not an error.
     */
    fun scan(workspace: SessionWorkspace): MomentsScan {
        val root = when (val resolved = workspace.resolve(ROOT)) {
            is SessionWorkspace.Resolution.Ok -> resolved.file
            is SessionWorkspace.Resolution.Rejected -> return MomentsScan()
        }
        if (!root.isDirectory) return MomentsScan()
        val files = runCatching { root.listFiles().orEmpty() }
            .getOrDefault(emptyArray())
            .filter { it.isFile && !it.name.startsWith(".") && isMomentsFileName(it.name) }
            .sortedByDescending { it.lastModified() }
        var truncated = files.size > MAX_SCAN_FILES
        var total = 0L
        val groups = mutableListOf<MomentsGroup>()
        val broken = mutableListOf<MomentsBroken>()
        files.take(MAX_SCAN_FILES).forEach { file ->
            val path = "$ROOT/${file.name}"
            if (total + file.length() > MAX_SCAN_BYTES) {
                truncated = true
                return@forEach
            }
            if (file.length() > MAX_FILE_BYTES) {
                broken += MomentsBroken(path, "larger than ${MAX_FILE_BYTES / 1024} KiB")
                return@forEach
            }
            val raw = runCatching { file.readText() }.getOrElse { failure ->
                Diag.w("moments", "post file could not be read", failure)
                broken += MomentsBroken(path, "could not be read")
                return@forEach
            }
            val check = parse(raw)
            val parsed = check.file
            if (parsed == null) {
                broken += MomentsBroken(path, check.problems.firstOrNull() ?: "invalid file")
                return@forEach
            }
            total += file.length()
            groups += MomentsGroup(path, file.lastModified(), parsed)
        }
        return MomentsScan(groups = groups, broken = broken, truncated = truncated)
    }

    /**
     * Why an image a post names cannot be drawn, or null when it can.
     *
     * The bytes are not decoded here; only the header is checked, so a text file
     * renamed `.png` is refused at publish time instead of becoming a broken
     * card later. The actual decode happens when the page draws it.
     */
    fun imageProblem(workspace: SessionWorkspace, path: String): String? {
        if (!isWorkspaceImagePath(path)) return "not a workspace image path"
        val file = when (val resolved = workspace.resolve(path)) {
            is SessionWorkspace.Resolution.Ok -> resolved.file
            is SessionWorkspace.Resolution.Rejected -> return resolved.reason
        }
        if (!file.exists()) return "no such file"
        if (!file.isFile) return "not a file"
        if (file.length() > MAX_IMAGE_BYTES) return "larger than ${MAX_IMAGE_BYTES / (1024 * 1024)} MiB"
        return if (looksLikeImage(file)) null else "not a readable image"
    }

    private fun looksLikeImage(file: File): Boolean = runCatching {
        file.inputStream().use { input ->
            val head = ByteArray(12)
            val read = input.read(head)
            if (read < 4) return@use false
            fun byte(index: Int) = head[index].toInt() and 0xFF
            when {
                read >= 8 && byte(0) == 0x89 && byte(1) == 0x50 && byte(2) == 0x4E && byte(3) == 0x47 -> true
                byte(0) == 0xFF && byte(1) == 0xD8 && byte(2) == 0xFF -> true
                read >= 4 && byte(0) == 0x47 && byte(1) == 0x49 && byte(2) == 0x46 && byte(3) == 0x38 -> true
                read >= 12 && byte(0) == 0x52 && byte(1) == 0x49 && byte(2) == 0x46 && byte(3) == 0x46 &&
                    byte(8) == 0x57 && byte(9) == 0x45 && byte(10) == 0x42 && byte(11) == 0x50 -> true
                else -> false
            }
        }
    }.getOrDefault(false)
}

/** The closed set of post layouts the page can draw. */
enum class MomentsKind(val id: String) {
    Text("text"),
    Photo("photo"),
    Link("link"),
    ;

    companion object {
        fun fromOrNull(raw: String?): MomentsKind? =
            entries.firstOrNull { it.id == raw?.trim()?.lowercase() }
    }
}

/** One parsed post. Only the fields its [kind] uses are meaningful. */
data class MomentsPost(
    val kind: MomentsKind?,
    val type: String,
    val text: String,
    val author: String,
    val time: String,
    val images: List<String>,
    val title: String,
    val source: String,
    val summary: String,
    /** Other voices under this post, in display order. */
    val comments: List<MomentsComment> = emptyList(),
    /** The round avatar beside the name; a workspace image path, blank for a monogram. */
    val avatar: String = "",
)

/** One name-and-text line under a post. */
data class MomentsComment(
    val author: String,
    val text: String,
    val time: String,
    /** A workspace image path for this commenter's avatar, blank for a monogram. */
    val avatar: String = "",
)

/** One valid file's posts, in the order they were written. */
data class MomentsGroup(
    val path: String,
    /** File mtime, used for the feed order and as the fallback time label. */
    val modifiedAt: Long,
    val file: MomentsFile,
) {
    val posts: List<MomentsPost> get() = file.posts
}

/** A file under `moments/` that cannot be drawn, and why (one line). */
data class MomentsBroken(val path: String, val reason: String)

/** What one scan of the conversation's posts found. */
data class MomentsScan(
    val groups: List<MomentsGroup> = emptyList(),
    val broken: List<MomentsBroken> = emptyList(),
    val truncated: Boolean = false,
) {
    val postCount: Int get() = groups.sumOf { it.posts.size }
    val imageCount: Int get() = groups.sumOf { group -> group.posts.sumOf { it.images.size } }
}

data class MomentsFile(val posts: List<MomentsPost>)

/** A parse result: the file when valid, and what to fix when not. */
data class MomentsCheck(
    val file: MomentsFile?,
    val problems: List<String>,
) {
    val ok: Boolean get() = file != null && problems.isEmpty()
}

/** The tool result's stored shape; see [Moments.manifest]. */
data class MomentsManifest(
    val path: String,
    val posts: Int,
    val images: Int,
)

private fun JsonObject.text(name: String): String =
    (this[name] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()

private fun kotlinx.serialization.json.JsonElement?.jsonInt(): Int? =
    (this as? JsonPrimitive)?.intOrNull
