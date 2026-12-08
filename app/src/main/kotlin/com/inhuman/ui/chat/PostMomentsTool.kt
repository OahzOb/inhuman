package com.inhuman.ui.chat

import com.inhuman.core.ai.Tool
import com.inhuman.core.ai.ToolResult
import com.inhuman.core.files.SessionWorkspace
import com.inhuman.core.files.WorkspaceTool
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * Publish one file written under `moments/` so the chat shows a Moments card.
 *
 * ## Why the model writes a file instead of passing posts as arguments
 *
 * A post is prose, and a turn can contain several of them. Passing all of that
 * through one tool's JSON arguments makes the model spell a whole page inside a
 * single call, with no way to add to it afterwards. The agent already has
 * `write_file`/`append_file`; the file is the draftsman's page, and this tool is
 * the "publish" gesture. It receives a workspace-relative path only, validates
 * the file and returns a compact manifest -- the chat renders that as a card,
 * and the Moments page reads the file itself.
 *
 * ## What it does and does not touch
 *
 * It reads one file under `moments/` and validates it: JSON shape, the closed
 * post types, the length/count limits, and that every image the posts name
 * exists in the workspace and starts with a real image header. It writes
 * nothing (`mutates = false`) and spends nothing. Publishing twice is legal and
 * produces two cards; the page shows the newest file first.
 *
 * ## A refusal is the model's feedback
 *
 * `execute` returns an error with the field at fault instead of throwing, so the
 * agent can fix the file and call again. The failure text names the post index
 * and the field, never the authored prose, for the same reason `rp_validate`
 * does not echo files: a tool result must not become a second read path.
 */
class PostMomentsTool(workspace: SessionWorkspace) : WorkspaceTool(workspace), Tool {

    override val name = NAME

    override val description =
        "Publish the Moments (朋友圈) posts the user reads on the separate Moments page. " +
            "Write the posts to a workspace file with write_file (or append_file) first, then call " +
            "this with that path. The chat only shows a small card; do not paste the posts " +
            "into the reply, and do not write them into the message arguments. " +
            "Path: moments/<lower-case-name>.json. File format: " +
            "{\"version\":1,\"posts\":[...]}, 1-${Moments.MAX_POSTS} posts. A post is " +
            "{\"type\":\"text\"|\"photo\"|\"link\",\"text\":...,\"author\":optional display name," +
            "\"avatar\":optional workspace image path for the round avatar," +
            "\"time\":optional display time,\"images\":[workspace paths] for photo, " +
            "\"title\"/\"source\"/\"summary\" for link, and optional \"comments\":" +
            "[{\"author\":...,\"text\":...,\"avatar\":optional workspace image path}] " +
            "(1-${Moments.MAX_COMMENTS} generated comments " +
            "from other voices under the post; comments are content, the user has no reply " +
            "button). Body at most ${Moments.MAX_TEXT} " +
            "characters; photo has 1-${Moments.MAX_IMAGES} images; images and avatars must be " +
            "workspace files (for example the path a generate_image/comfy_image call returned), " +
            "never URLs. Generate images with the image tools only when the user asked for " +
            "pictures; each generation spends the selected backend's budget."

    override val parameters: Map<String, Any?> = mapOf(
        "type" to "object",
        "properties" to mapOf(
            "path" to mapOf(
                "type" to "string",
                "description" to "Workspace-relative path of the posts file, " +
                    "moments/<lower-case-name>.json.",
            ),
        ),
        "required" to listOf("path"),
    )

    /** Reads a file and returns a manifest; replaying it changes nothing. */
    override val mutates = false

    override suspend fun execute(arguments: JsonObject): ToolResult {
        val path = arguments["path"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (!Moments.isMomentsPath(path)) {
            return ToolResult.error(
                "path must be moments/<lower-case-name>.json (one level, " +
                    "letters/digits/-/_), got \"${path.take(80)}\". Write the file first.",
            )
        }
        val file = try {
            resolve(path).getOrThrow()
        } catch (e: Refused) {
            return ToolResult.error(e.message ?: "refused")
        }
        if (!file.isFile) {
            return ToolResult.error("$path does not exist; write it with write_file first")
        }
        if (file.length() > Moments.MAX_FILE_BYTES) {
            return ToolResult.error(
                "$path is ${file.length()} bytes, over the ${Moments.MAX_FILE_BYTES}-byte limit",
            )
        }
        val raw = try {
            readText(file)
        } catch (e: Refused) {
            return ToolResult.error(e.message ?: "refused")
        }
        val check = Moments.parse(raw)
        val parsed = check.file
        if (parsed == null || check.problems.isNotEmpty()) {
            return ToolResult.error(
                "$path cannot be published:\n" +
                    check.problems.joinToString("\n") { "- $it" },
            )
        }
        val imageProblems = buildList {
            parsed.posts.forEachIndexed { postIndex, post ->
                post.images.forEachIndexed { imageIndex, image ->
                    Moments.imageProblem(workspace, image)?.let { problem ->
                        add("posts[$postIndex].images[$imageIndex]: $problem")
                    }
                }
                if (post.avatar.isNotBlank()) {
                    Moments.imageProblem(workspace, post.avatar)?.let { problem ->
                        add("posts[$postIndex].avatar: $problem")
                    }
                }
                post.comments.forEachIndexed { commentIndex, comment ->
                    if (comment.avatar.isNotBlank()) {
                        Moments.imageProblem(workspace, comment.avatar)?.let { problem ->
                            add("posts[$postIndex].comments[$commentIndex].avatar: $problem")
                        }
                    }
                }
            }
        }
        if (imageProblems.isNotEmpty()) {
            return ToolResult.error(
                "$path names images that cannot be shown:\n" +
                    imageProblems.distinct().joinToString("\n") { "- $it" },
            )
        }
        val images = parsed.posts.sumOf { it.images.size }
        return ToolResult.ok(
            content = "Published $path: ${parsed.posts.size} post(s), $images image(s). " +
                "The user reads them on the Moments page, which the chat links to; " +
                "the posts are not shown in the transcript and do not need to be repeated.",
            persistedContent = Moments.manifest(path, parsed),
        )
    }

    companion object {
        const val NAME = "post_moments"
    }
}
