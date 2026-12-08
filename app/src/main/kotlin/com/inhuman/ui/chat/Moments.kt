package com.inhuman.ui.chat

import com.inhuman.core.common.diag.Diag
import com.inhuman.core.files.SessionWorkspace
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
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

    /** A long-form post (Qzone's 日志): title plus a body that is not a status line. */
    const val MAX_ARTICLE_TITLE = 80
    const val MAX_ARTICLE_BODY = 4000

    /** A repost/excerpt embeds another voice's short post: text and up to four images. */
    const val MAX_QUOTE_IMAGES = 4

    /** A poll is frozen content: question, two to four options, a result and a vote count. */
    const val MIN_POLL_OPTIONS = 2
    const val MAX_POLL_OPTIONS = 4
    const val MAX_POLL_QUESTION = 120
    const val MAX_POLL_LABEL = 60
    const val MAX_POLL_VOTES = 9_999_999

    /** A music/video share: one track or clip, its cover and a running time. */
    const val MAX_TRACK_TITLE = 80

    /** The generated counts under a post: likes, reposts and views. */
    const val MAX_COUNT = 9_999_999

    /** The line under the name: where, in what mood, from which device. */
    const val MAX_LOCATION = 40
    const val MAX_MOOD = 20
    const val MAX_DEVICE = 40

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

    /**
     * An inline picture in a long-form body: ordinary Markdown image syntax.
     *
     * Only the path is captured; alt text is display-only and the page never
     * renders it. A URL or an absolute path fails `isWorkspaceImagePath` and is
     * reported by the parser, so the page can only ever load workspace files.
     */
    private val INLINE_IMAGE = Regex("""!\[[^\]]*]\(([^)\s]+)\)""")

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
     * Split a quote's `ref`: `moments/<slug>.json#<index>` to (path, index).
     *
     * A ref is optional content, but when it is present it must name a post the
     * authority (the page) can actually find; `post_moments` refuses a malformed
     * one so the model learns the shape instead of writing a dead link.
     */
    fun parseQuoteRef(ref: String): Pair<String, Int>? {
        if (ref.isBlank()) return null
        val hash = ref.lastIndexOf('#')
        if (hash <= 0) return null
        val path = ref.substring(0, hash)
        val index = ref.substring(hash + 1).toIntOrNull() ?: return null
        if (!isMomentsPath(path) || index < 0) return null
        return path to index
    }

    /** The post a quote points at, when that post is on the same Moments page. */
    fun resolveQuote(scan: MomentsScan, quote: MomentsQuote): MomentsPost? {
        val (path, index) = parseQuoteRef(quote.ref) ?: return null
        val group = scan.groups.firstOrNull { it.path == path } ?: return null
        return group.posts.getOrNull(index)
    }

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
        val location = obj.text("location")
        val mood = obj.text("mood")
        val device = obj.text("device")
        val pinned = (obj["pinned"] as? JsonPrimitive)?.booleanOrNull ?: false
        val images = imageList(obj["images"], "$subject.images", MAX_IMAGES, problems)
        val likes = count(obj["likes"], "$subject.likes", problems)
        val reposts = count(obj["reposts"], "$subject.reposts", problems)
        val views = count(obj["views"], "$subject.views", problems)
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
        if (location.length > MAX_LOCATION) problems += "$subject.location is over the $MAX_LOCATION-character limit"
        if (mood.length > MAX_MOOD) problems += "$subject.mood is over the $MAX_MOOD-character limit"
        if (device.length > MAX_DEVICE) problems += "$subject.device is over the $MAX_DEVICE-character limit"

        var quote: MomentsQuote? = null
        var poll: MomentsPoll? = null
        var article: MomentsArticle? = null

        when (kind) {
            MomentsKind.Text -> {
                if (text.isBlank()) problems += "$subject.text is required for a text post"
                if (images.isNotEmpty()) problems += "$subject is a text post but sets images; use type \"photo\""
            }
            MomentsKind.Photo -> {
                if (images.isEmpty()) problems += "$subject is a photo post but sets no images"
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
            MomentsKind.Quote -> {
                quote = parseQuote(obj["quoted"], "$subject.quoted", problems)
                if (quote == null && obj["quoted"] == null) {
                    problems += "$subject.quoted is required for a quote post"
                }
                if (images.isNotEmpty()) problems += "$subject is a quote post; put images inside \"quoted\""
            }
            MomentsKind.Poll -> {
                poll = parsePoll(obj["poll"], "$subject.poll", problems)
                if (poll == null && obj["poll"] == null) {
                    problems += "$subject.poll is required for a poll post"
                }
                if (images.isNotEmpty()) problems += "$subject is a poll post but sets images"
            }
            MomentsKind.Article -> {
                article = parseArticle(obj["article"], "$subject.article", problems)
                if (article == null && obj["article"] == null) {
                    problems += "$subject.article is required for an article post"
                }
                if (images.isNotEmpty()) problems += "$subject is an article post; put images inside \"article\""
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
            location = location,
            mood = mood,
            device = device,
            pinned = pinned,
            quote = quote,
            poll = poll,
            article = article,
            likes = likes,
            reposts = reposts,
            views = views,
        )
    }

    /** A workspace-image list; every entry is checked here and again at publish. */
    private fun imageList(
        value: kotlinx.serialization.json.JsonElement?,
        subject: String,
        limit: Int,
        problems: MutableList<String>,
    ): List<String> {
        if (value == null) return emptyList()
        val array = value as? JsonArray ?: run {
            problems += "$subject must be an array of workspace image paths"
            return emptyList()
        }
        val paths = array.mapNotNull { element ->
            (element as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        }
        if (paths.size > limit) problems += "$subject has ${paths.size} entries, over the $limit limit"
        paths.forEachIndexed { imageIndex, path ->
            if (!isWorkspaceImagePath(path)) {
                problems += "$subject[$imageIndex] is not a workspace image path " +
                    "(relative to the workspace, one of ${IMAGE_EXTENSIONS.joinToString("/")})"
            }
        }
        return paths
    }

    /** A generated count (likes/reposts/views): zero or more, bounded like the file. */
    private fun count(
        value: kotlinx.serialization.json.JsonElement?,
        subject: String,
        problems: MutableList<String>,
    ): Int {
        if (value == null) return 0
        val number = (value as? JsonPrimitive)?.intOrNull ?: run {
            problems += "$subject must be a whole number"
            return 0
        }
        if (number < 0) problems += "$subject must be zero or more"
        if (number > MAX_COUNT) problems += "$subject is over the $MAX_COUNT limit"
        return number.coerceIn(0, MAX_COUNT)
    }

    /** The embedded voice of a quote post. */
    private fun parseQuote(value: kotlinx.serialization.json.JsonElement?, subject: String, problems: MutableList<String>): MomentsQuote? {
        if (value == null) return null
        val obj = value as? JsonObject ?: run {
            problems += "$subject must be an object"
            return null
        }
        val author = obj.text("author")
        val avatar = obj.text("avatar")
        val text = obj.text("text")
        val images = imageList(obj["images"], "$subject.images", MAX_QUOTE_IMAGES, problems)
        val ref = obj.text("ref")
        if (author.isBlank()) problems += "$subject.author is required"
        if (author.length > MAX_AUTHOR) problems += "$subject.author is over the $MAX_AUTHOR-character limit"
        if (text.length > MAX_TEXT) problems += "$subject.text is over the $MAX_TEXT-character limit"
        if (text.isBlank() && images.isEmpty()) problems += "$subject needs text or images"
        if (avatar.isNotBlank() && !isWorkspaceImagePath(avatar)) {
            problems += "$subject.avatar is not a workspace image path"
        }
        if (ref.isNotBlank() && parseQuoteRef(ref) == null) {
            problems += "$subject.ref must be moments/<lower-case-name>.json#<post-index>"
        }
        return MomentsQuote(author = author, avatar = avatar, text = text, images = images, ref = ref)
    }

    /** A frozen poll result; percentages are content, not live votes. */
    private fun parsePoll(value: kotlinx.serialization.json.JsonElement?, subject: String, problems: MutableList<String>): MomentsPoll? {
        if (value == null) return null
        val obj = value as? JsonObject ?: run {
            problems += "$subject must be an object"
            return null
        }
        val question = obj.text("question")
        if (question.isBlank()) problems += "$subject.question is required"
        if (question.length > MAX_POLL_QUESTION) {
            problems += "$subject.question is over the $MAX_POLL_QUESTION-character limit"
        }
        val votes = (obj["votes"] as? JsonPrimitive)?.intOrNull ?: 0
        if (votes < 0) problems += "$subject.votes must be zero or more"
        if (votes > MAX_POLL_VOTES) problems += "$subject.votes is over the $MAX_POLL_VOTES limit"
        val array = obj["options"] as? JsonArray
        val options = array.orEmpty().mapIndexedNotNull { optionIndex, element ->
            val option = element as? JsonObject ?: run {
                problems += "$subject.options[$optionIndex] must be an object"
                return@mapIndexedNotNull null
            }
            val label = option.text("label")
            val percent = (option["percent"] as? JsonPrimitive)?.intOrNull ?: 0
            if (label.isBlank()) problems += "$subject.options[$optionIndex].label is required"
            if (label.length > MAX_POLL_LABEL) {
                problems += "$subject.options[$optionIndex].label is over the $MAX_POLL_LABEL-character limit"
            }
            if (percent !in 0..100) {
                problems += "$subject.options[$optionIndex].percent must be between 0 and 100"
            }
            MomentsPollOption(label = label, percent = percent.coerceIn(0, 100))
        }
        if (options.size < MIN_POLL_OPTIONS) {
            problems += "$subject.options needs at least $MIN_POLL_OPTIONS entries"
        }
        if (options.size > MAX_POLL_OPTIONS) {
            problems += "$subject.options has ${options.size} entries, over the $MAX_POLL_OPTIONS limit"
        }
        return MomentsPoll(question = question, options = options, votes = votes)
    }

    /** A long-form post: a title, prose, and pictures placed by the prose. */
    private fun parseArticle(value: kotlinx.serialization.json.JsonElement?, subject: String, problems: MutableList<String>): MomentsArticle? {
        if (value == null) return null
        val obj = value as? JsonObject ?: run {
            problems += "$subject must be an object"
            return null
        }
        val title = obj.text("title")
        val body = obj.text("body")
        // No picture-count cap: a long-form post is bounded by its body text and
        // by the file ceiling, not by an arbitrary number of illustrations.
        val images = imageList(obj["images"], "$subject.images", Int.MAX_VALUE, problems)
        inlineImageRefs(body).forEachIndexed { imageIndex, path ->
            if (!isWorkspaceImagePath(path)) {
                problems += "$subject.body image[$imageIndex] is not a workspace image path " +
                    "(relative to the workspace, one of ${IMAGE_EXTENSIONS.joinToString("/")})"
            }
        }
        if (title.isBlank()) problems += "$subject.title is required"
        if (title.length > MAX_ARTICLE_TITLE) {
            problems += "$subject.title is over the $MAX_ARTICLE_TITLE-character limit"
        }
        if (body.isBlank()) problems += "$subject.body is required"
        if (body.length > MAX_ARTICLE_BODY) {
            problems += "$subject.body is ${body.length} characters, over the $MAX_ARTICLE_BODY limit"
        }
        return MomentsArticle(title = title, body = body, images = images)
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
     * Pictures written inline in a long-form body, in reading order.
     *
     * The syntax is ordinary Markdown, `![alt](path)`, because that is what the
     * model already writes and what the transcript accepts for reply images. A
     * long-form post places its pictures where the paragraphs need them instead
     * of in one block under the title, and there is no count cap: the body text
     * ceiling and the file ceiling bound it.
     */
    fun inlineImageRefs(body: String): List<String> =
        INLINE_IMAGE.findAll(body)
            .mapNotNull { match -> match.groupValues[1].trim().takeIf { it.isNotEmpty() } }
            .toList()

    /** Every picture one article shows, title gallery first then inline, in reading order. */
    fun articleImages(article: MomentsArticle): List<String> = buildList {
        addAll(article.images)
        addAll(inlineImageRefs(article.body))
    }

    /**
     * A long-form body split at its inline pictures.
     *
     * Consecutive image refs become one picture block so a pasted gallery keeps
     * the grid the rest of the page uses; the text blocks are what the readers
     * see between them. Markdown syntax is removed only from the display copy --
     * the stored body is never rewritten.
     */
    fun articleBlocks(body: String): List<MomentsArticleBlock> {
        val blocks = mutableListOf<MomentsArticleBlock>()
        val pictures = mutableListOf<String>()
        fun flushPictures() {
            if (pictures.isEmpty()) return
            blocks += MomentsArticleBlock.Pictures(pictures.toList())
            pictures.clear()
        }
        var cursor = 0
        for (match in INLINE_IMAGE.findAll(body)) {
            val text = body.substring(cursor, match.range.first).trim()
            if (text.isNotEmpty()) {
                flushPictures()
                blocks += MomentsArticleBlock.Text(text)
            }
            pictures += match.groupValues[1].trim()
            cursor = match.range.last + 1
        }
        val tail = body.substring(cursor).trim()
        if (tail.isNotEmpty()) {
            flushPictures()
            blocks += MomentsArticleBlock.Text(tail)
        } else {
            flushPictures()
        }
        return blocks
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
        put(
            "images",
            file.posts.sumOf { post ->
                post.images.size + (post.quote?.images?.size ?: 0) +
                    (post.article?.let { articleImages(it).size } ?: 0)
            },
        )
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
    Quote("quote"),
    Poll("poll"),
    Article("article"),
    ;

    companion object {
        fun fromOrNull(raw: String?): MomentsKind? =
            entries.firstOrNull { it.id == raw?.trim()?.lowercase() }
    }
}

/** The voice a quote post embeds: its name, avatar, text and pictures. */
data class MomentsQuote(
    val author: String,
    val avatar: String,
    val text: String,
    val images: List<String>,
    /**
     * Optional `moments/<file>.json#<index>` pointing at the original post when
     * it is also on this Moments page; the page makes the quote tap jump there.
     */
    val ref: String = "",
)

/** One option of a frozen poll result. */
data class MomentsPollOption(val label: String, val percent: Int)

/** A poll as generated content: rendered results, never a voting control. */
data class MomentsPoll(
    val question: String,
    val options: List<MomentsPollOption>,
    val votes: Int,
)

/** A long-form post: title, prose, and up to [Moments.MAX_IMAGES] illustrations. */
data class MomentsArticle(
    val title: String,
    val body: String,
    /**
     * Optional gallery drawn between the title and the prose.
     *
     * A long-form post is one piece of writing, and its pictures are part of that
     * piece: most of them live inline in [body] as `![alt](path)` and are drawn
     * where the paragraphs need them. This list is the lead gallery for a post
     * that wants pictures before the first paragraph; there is no count cap on
     * either place (the body text and file ceilings are the bounds). One picture
     * keeps its own ratio, several form the usual grid, and a tap opens the
     * full-screen viewer over the whole article.
     */
    val images: List<String> = emptyList(),
)

/** One block of a long-form body: a run of prose or a run of pictures. */
sealed interface MomentsArticleBlock {
    data class Text(val text: String) : MomentsArticleBlock

    data class Pictures(val paths: List<String>) : MomentsArticleBlock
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
    /** Optional context line drawn under the name. */
    val location: String = "",
    val mood: String = "",
    val device: String = "",
    /** Pinned posts are floated above the rest of the feed. */
    val pinned: Boolean = false,
    /** Generated interaction counts: content, not buttons. */
    val likes: Int = 0,
    val reposts: Int = 0,
    val views: Int = 0,
    val quote: MomentsQuote? = null,
    val poll: MomentsPoll? = null,
    val article: MomentsArticle? = null,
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
    val imageCount: Int
        get() = groups.sumOf { group ->
            group.posts.sumOf { post ->
                post.images.size + (post.quote?.images?.size ?: 0) +
                    (post.article?.let { Moments.articleImages(it).size } ?: 0)
            }
        }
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
