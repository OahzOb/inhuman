package com.inhuman.ui.chat

import com.inhuman.core.ai.ChatImage
import com.inhuman.core.ai.ChatMessage
import com.inhuman.core.ai.ChatProvider
import com.inhuman.core.ai.ChatRequest
import com.inhuman.core.ai.Role
import com.inhuman.core.ai.Tool
import com.inhuman.core.ai.ToolResult
import com.inhuman.core.common.diag.Diag
import com.inhuman.core.data.db.TrialBudget
import com.inhuman.core.engine.roleplay.RoleplayFront
import com.inhuman.core.engine.roleplay.RoleplayLimits
import com.inhuman.core.engine.roleplay.RoleplayStage
import com.inhuman.core.engine.roleplay.SceneFront
import com.inhuman.core.engine.roleplay.SceneStage
import com.inhuman.core.engine.roleplay.StagePanelField
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement

/** The workshop helper's name; also what the host's budget gate keys on. */
internal const val RP_PREVIEW_TOOL_NAME = "rp_preview"

/**
 * Look at the page a scene would render, before proposing it.
 *
 * ## Why this is the honest version of "give the agent eyes"
 *
 * The agent cannot see; the app can. So the app paints the real page with the
 * conversation's own painter, sends that one image to the current vision model,
 * and returns the model's **text** reading. The agent gets a feedback channel it
 * can act on inside its own turn, and never gets a canvas.
 *
 * ## What this is not
 *
 * - Not a capability: the tool paints display configuration, writes no file,
 *   creates no scene, and adds no tool, approval or network path. The image is
 *   request payload and is not saved (the same rule `pdf_vision` follows).
 * - Not proof: a model describing a screenshot can miss or invent detail. The
 *   result says so, and the user's eye remains the judge.
 * - Not free: every call is one extra provider request, so it spends the
 *   conversation's authoring budget -- the same grant `trial_run` and
 *   `rp_rehearse` use, asked once by the host and revocable from the chat menu.
 * - Not a second reasoning switch: the request carries the conversation's own
 *   settings through [AuxiliaryReasoning]. It used to ask the vision model for
 *   no thinking at all, which the OpenCode gateways do not carry: the model
 *   thought anyway, spent this tool's entire 700-token ceiling on it, and
 *   answered with nothing.
 *
 * ## Absent rather than failing
 *
 * The host builds this tool only where the page can be rendered, the turn's
 * model can see images, and the conversation is the workshop. A tool that is
 * present and always fails teaches the model to retry; absent teaches it to say
 * so.
 */
internal class RoleplayPreviewTool(
    private val renderer: ScenePageRenderer,
    private val provider: ChatProvider,
    private val model: String,
    /** What the conversation's own turns send (`thinking` / effort). */
    private val reasoning: AuxiliaryReasoning,
    private val userId: String,
    /** Spend one authorized request; null means nothing is authorized. */
    private val takeBudget: suspend () -> TrialBudget?,
) : Tool {

    override val name: String = RP_PREVIEW_TOOL_NAME

    override val description: String =
        "Look at the page this scene's display settings would render. The app paints " +
            "three views -- the phone page in the light scheme, the same page in the dark " +
            "scheme, and a tablet-width page -- and the current vision model reviews them " +
            "together. Use it before rp_create_scene when the user cares about how the " +
            "page looks; fix what it reports and call it again. It costs one extra " +
            "provider request per call (the same authoring budget as trial_run), saves no " +
            "image and creates no scene. The answer is a model's reading of screenshots, " +
            "not a guarantee -- the user's eye is the judge."

    override val parameters: Map<String, Any?> = mapOf(
        "type" to "object",
        "properties" to mapOf(
            "name" to mapOf(
                "type" to "string",
                "description" to "The name the page header shows, usually the character's.",
            ),
            "premise" to mapOf(
                "type" to "string",
                "description" to "The premise line under the name, at most $PREMISE_MAX characters.",
            ),
            "body" to mapOf(
                "type" to "string",
                "description" to "A sample reply to paint on the page (narration, dialogue, " +
                    "an action), at most $BODY_MAX characters. Write it in the scene's voice.",
            ),
            "stage" to mapOf(
                "type" to "object",
                "description" to "The page's appearance, the vocabulary rp_format's STAGE section " +
                    "documents and rp_create_scene accepts. Omit it for the neutral page.",
                "properties" to RoleplayToolSchema.stageProperties(),
                "additionalProperties" to false,
            ),
            "front" to mapOf(
                "type" to "object",
                "description" to "Optional front matter (place, time, epigraph), the FRONT " +
                    "section of rp_format.",
                "properties" to RoleplayToolSchema.frontProperties(),
                "additionalProperties" to false,
            ),
        ),
        "required" to listOf("body"),
    )

    override val mutates: Boolean = false

    override suspend fun execute(arguments: JsonObject): ToolResult = try {
        val body = arguments.string("body").orEmpty().trim()
        if (body.isEmpty()) {
            return ToolResult.error("body is required: it is the sample reply the page will show")
        }
        if (body.length > BODY_MAX) {
            return ToolResult.error("body is ${body.length} characters, over the $BODY_MAX-character limit")
        }
        val name = arguments.string("name").orEmpty().trim()
        if (name.length > RoleplayLimits.NAME_MAX) {
            return ToolResult.error(
                "name is ${name.length} characters, over the ${RoleplayLimits.NAME_MAX}-character limit",
            )
        }
        val premise = arguments.string("premise").orEmpty().trim()
        if (premise.length > PREMISE_MAX) {
            return ToolResult.error(
                "premise is ${premise.length} characters, over the $PREMISE_MAX-character limit",
            )
        }
        val stage = stageFrom(arguments).getOrElse { failure ->
            return ToolResult.error(failure.message ?: "invalid stage")
        }
        val front = frontFrom(arguments).getOrElse { failure ->
            return ToolResult.error(failure.message ?: "invalid front matter")
        }
        val panels = stage?.let { normalized ->
            normalized.panel.mapNotNull { id ->
                val field = StagePanelField.fromOrNull(id) ?: return@mapNotNull null
                val value = normalized.panelValues[field.id]?.takeIf { it.isNotBlank() }
                    ?: return@mapNotNull null
                field to value
            }
        }.orEmpty()

        val views = listOf(
            "phone, light" to ScenePageRenderRequest(
                stage = stage,
                front = front,
                name = name,
                premise = premise,
                body = body,
                panelEntries = panels,
                dark = false,
            ),
            "phone, dark" to ScenePageRenderRequest(
                stage = stage,
                front = front,
                name = name,
                premise = premise,
                body = body,
                panelEntries = panels,
                dark = true,
            ),
            "tablet, current theme" to ScenePageRenderRequest(
                stage = stage,
                front = front,
                name = name,
                premise = premise,
                body = body,
                panelEntries = panels,
                widthDp = TABLET_WIDTH_DP,
                heightDp = TABLET_HEIGHT_DP,
            ),
        )
        val images = views.map { (label, request) ->
            renderer.render(request) ?: return ToolResult.error(
                "The $label view could not be rendered on this device, so there is " +
                    "nothing to look at. Ask the user to check the page in the scene " +
                    "settings preview instead.",
            )
        }

        // Spend only after every render exists: a failed render costs nothing.
        takeBudget() ?: return ToolResult.error(
            "No page-preview budget is left in this conversation. Ask the user to " +
                "authorize another authoring budget, then call rp_preview again.",
        )

        Diag.i(
            "scene-preview",
            "render views=${images.size} bytes=${images.sumOf { it.size }} " +
                "model=${model.take(80)} mood=${stage?.mood ?: "default"} " +
                "texture=${stage?.texture ?: "none"} sheet=${stage?.sheet ?: "edge"} " +
                "title=${stage?.title ?: "quiet"} footer=${stage?.footer ?: "none"} " +
                "front=${front != null}",
        )
        val answer = withTimeoutOrNull(VISION_TIMEOUT_MS) { describe(images) }
            ?: return ToolResult.error(
                "The page was rendered, but the vision request timed out. Try once more, " +
                    "or check the page in the scene settings preview.",
            )
        answer.failure?.let { failure ->
            Diag.w("scene-preview", "vision request failed")
            return ToolResult.error(
                "The page was rendered, but the vision request failed: $failure\n\n" +
                    "The request was made, so it was spent. This is the provider, not the " +
                    "page: do not call rp_preview again with the same page. Tell the user " +
                    "the page could not be reviewed.",
            )
        }
        if (answer.isEmpty) {
            // Rendered, paid for, and nothing came back. Naming the reason is the
            // point of this branch: the model reading the result can change the
            // stage or tell the user, and neither happens on a shrug. The old text
            // here was "[the model returned no description]", which is exactly what
            // a model that thought until its ceiling looks like from the outside.
            Diag.w("scene-preview", "vision answered with no text")
            return ToolResult.error(
                "The page was rendered but the vision model returned no description: " +
                    "${answer.whyEmpty(PREVIEW_MAX_TOKENS)}.\n\n" +
                    "The request was made, so it was spent. This is a request or budget " +
                    "problem, not a page problem: do not call rp_preview again with the " +
                    "same page. Tell the user the page could not be reviewed and let them " +
                    "check it in the scene settings preview.",
            )
        }
        val text = buildString {
            append("Rendered three views (phone light, phone dark, tablet ")
            append("${TABLET_WIDTH_DP}x$TABLET_HEIGHT_DP dp in the device's current scheme) ")
            append("with the conversation's model (${model.take(80)}); the images were not ")
            append("saved and no scene was created.\n\n")
            append("What the vision model sees:\n")
            append(answer.text)
            append("\n\nA model's description of screenshots can miss or invent detail; ")
            append("it is a second pair of eyes, not a guarantee. The user's eye is the judge.")
        }
        ToolResult.ok(text)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        Diag.w("scene-preview", "failed: ${failure.javaClass.simpleName}")
        ToolResult.error("could not preview the page: ${failure.message ?: "unknown error"}")
    }

    private suspend fun describe(jpegs: List<ByteArray>): AuxiliaryAnswer {
        val request = ChatRequest(
            model = model,
            messages = listOf(
                ChatMessage(Role.System, SYSTEM_PROMPT),
                ChatMessage(
                    role = Role.User,
                    content = "Image 1: the phone page in the light scheme. Image 2: the same " +
                        "page in the dark scheme. Image 3: the same page at tablet width, in " +
                        "the device's current scheme. Review all three.",
                    images = jpegs.map { ChatImage("image/jpeg", it) },
                ),
            ),
            tools = emptyList(),
            // Headroom, not a target. Reading three pages is a few hundred tokens
            // of answer; the ceiling exists so a model that reasons first can
            // still write after it, which is the budget this tool used to starve.
            maxTokens = PREVIEW_MAX_TOKENS,
            userId = userId,
        )
        return collectAuxiliary(provider, reasoning.applyTo(request), "scene-preview")
    }

    /** The authored stage, strict: an unknown enum value is an error, not a fallback. */
    private fun stageFrom(arguments: JsonObject): Result<SceneStage?> {
        val element = runCatching { arguments.objectArgument("stage") }.getOrElse { failure ->
            return Result.failure(failure)
        } ?: return Result.success(null)
        val stage = runCatching { json.decodeFromJsonElement(SceneStage.serializer(), element) }
            .getOrElse {
                return Result.failure(
                    IllegalArgumentException(
                        "stage does not match the vocabulary; see rp_format's STAGE section",
                    ),
                )
            }
        val issues = RoleplayStage.validate(stage).filter { !it.warning }
        if (issues.isNotEmpty()) {
            return Result.failure(
                IllegalArgumentException(issues.joinToString("; ") { "${it.field}: ${it.message}" }),
            )
        }
        return Result.success(RoleplayStage.normalize(stage))
    }

    /** The authored front matter, strict for the same reason as [stageFrom]. */
    private fun frontFrom(arguments: JsonObject): Result<SceneFront?> {
        val element = runCatching { arguments.objectArgument("front") }.getOrElse { failure ->
            return Result.failure(failure)
        } ?: return Result.success(null)
        val front = runCatching { json.decodeFromJsonElement(SceneFront.serializer(), element) }
            .getOrElse {
                return Result.failure(
                    IllegalArgumentException(
                        "front does not match the format; see rp_format's FRONT section",
                    ),
                )
            }
        val issues = RoleplayFront.validate(front).filter { !it.warning }
        if (issues.isNotEmpty()) {
            return Result.failure(
                IllegalArgumentException(issues.joinToString("; ") { "${it.field}: ${it.message}" }),
            )
        }
        return Result.success(RoleplayFront.normalize(front))
    }

    companion object {
        /** A sample reply, not a chapter. */
        const val BODY_MAX = 900

        const val PREMISE_MAX = 300

        /** The wide view; the page caps its reading column at `Layout.ChatMeasure`. */
        const val TABLET_WIDTH_DP = 1_280
        const val TABLET_HEIGHT_DP = 800

        /**
         * The answer's ceiling, with room for the model the conversation chose.
         *
         * 700 was chosen when the request also claimed `thinking = false`; on a
         * provider that does not carry that field the model thinks anyway and the
         * entire ceiling went to reasoning -- three images, 700 reasoning tokens,
         * zero characters of description. 4,000 replaced it and was still not
         * enough for a conversation running at `effort = max`: the 2026-12-02 log
         * records `text=0chars reasoning=16415 finish=Length tokens=2643/4000` at
         * that setting, which is the shape the summary pass had already fixed by
         * going to 16,384 (`SUMMARY_MAX_TOKENS`, same reasoning).
         *
         * The ceiling is headroom, not a spend: a model that answers in 300
         * tokens costs 300, and one that thinks for twelve thousand still has
         * room to say what it saw.
         */
        const val PREVIEW_MAX_TOKENS = 16_384

        private const val VISION_TIMEOUT_MS = 60_000L

        private val json = Json { ignoreUnknownKeys = true }

        private const val SYSTEM_PROMPT =
            "You are reviewing screenshots of one page rendered by a reading app, at " +
                "different sizes and colour schemes. Describe only what is visible: do " +
                "not continue the story, do not rewrite the text, and do not invent " +
                "anything that is not on the page. Then report visible layout problems -- " +
                "clipped or overlapping text, unreadable contrast, crowding, broken " +
                "alignment, a heading that wraps badly, or conspicuous empty space -- and " +
                "say which view shows each. Never suggest HTML, CSS or pixel values; the " +
                "app owns those. If the page looks sound in every view, say so plainly."
    }
}

private fun JsonObject.string(name: String): String? =
    (this[name] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
