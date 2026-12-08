package com.inhuman.ui.chat

import com.inhuman.core.files.SessionWorkspace
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The Moments file format and its one publish path.
 *
 * The page reads files, so this is the release gate for both sides: the parser
 * has to report what the agent must fix, the scan has to be newest-first and
 * tolerant of a broken file, and `post_moments` must refuse anything the page
 * could not draw. The tool's manifest is what the chat card renders, so it is
 * pinned too.
 */
class MomentsTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun workspace(name: String = "workspace"): Pair<SessionWorkspace, File> {
        val root = tmp.newFolder(name)
        return SessionWorkspace.open(root) to root
    }

    private fun write(root: File, path: String, text: String) {
        val file = File(root, path)
        file.parentFile?.mkdirs()
        file.writeText(text)
    }

    private fun arguments(json: String) = Json.parseToJsonElement(json).jsonObject

    private fun post(type: String, extra: String = ""): String =
        """{"type":"$type"$extra}"""

    @Test
    fun `a valid file with every post kind parses`() {
        val raw = """
            {"version":1,"posts":[
              {"type":"text","author":"雨夜电台","time":"23:40","text":"只听见电流声。"},
              {"type":"photo","text":"灯还亮着","images":["generated/a.png","generated/b.jpg"]},
              {"type":"link","title":"停播记录","source":"旧档案","summary":"1998 年到 2003 年。"}
            ]}
        """.trimIndent()

        val check = Moments.parse(raw)

        assertTrue(check.issues(), check.ok)
        val posts = check.file!!.posts
        assertEquals(3, posts.size)
        assertEquals(MomentsKind.Photo, posts[1].kind)
        assertEquals(2, posts[1].images.size)
        assertEquals("停播记录", posts[2].title)
    }

    @Test
    fun `comments are generated content under a post`() {
        val check = Moments.parse(
            """{"posts":[{"type":"text","text":"hello","comments":[
              {"author":"白露","text":"算我一个。","time":"00:01"},
              {"author":"","text":"匿名也可以"}
            ]}]}""",
        )

        assertTrue(check.issues(), check.ok)
        val comments = check.file!!.posts.first().comments
        assertEquals(2, comments.size)
        assertEquals("白露", comments[0].author)
        assertEquals("", comments[1].author)
        assertEquals("00:01", comments[0].time)
    }

    @Test
    fun `comment caps and an empty comment are reported`() {
        val many = (1..(Moments.MAX_COMMENTS + 1)).joinToString(",") {
            """{"author":"a","text":"c$it"}"""
        }
        val over = Moments.parse(
            """{"posts":[{"type":"text","text":"x","comments":[$many]}]}""",
        )
        assertFalse(over.ok)
        assertTrue(over.problems.any { it.contains("over the ${Moments.MAX_COMMENTS} limit") })

        val empty = Moments.parse(
            """{"posts":[{"type":"text","text":"x","comments":[{"author":"a","text":""}]}]}""",
        )
        assertFalse(empty.ok)
        assertTrue(empty.problems.any { it.contains("comments[0].text is required") })
    }

    @Test
    fun `a photo post needs images and a text post does not take them`() {
        val photo = Moments.parse("""{"posts":[${post("photo")}]}""")
        assertFalse(photo.ok)
        assertTrue(photo.problems.any { it.contains("no images") })

        val text = Moments.parse(
            """{"posts":[${post("text", ""","text":"hi","images":["generated/a.png"]""")}]}""",
        )
        assertFalse(text.ok)
        assertTrue(text.problems.any { it.contains("text post") })
    }

    @Test
    fun `a link post needs a title`() {
        val check = Moments.parse(
            """{"posts":[{"type":"link","summary":"only a summary"}]}""",
        )
        assertFalse(check.ok)
        assertTrue(check.problems.any { it.contains("title is required") })
    }

    @Test
    fun `an unknown type, too many posts and long text are reported by index`() {
        val many = (1..(Moments.MAX_POSTS + 1)).joinToString(",") {
            """{"type":"text","text":"p$it"}"""
        }
        val over = Moments.parse("""{"posts":[$many]}""")
        assertFalse(over.ok)
        assertTrue(over.problems.any { it.contains("over the ${Moments.MAX_POSTS}-post limit") })

        val unknown = Moments.parse("""{"posts":[{"type":"story","text":"x"}]}""")
        assertFalse(unknown.ok)
        assertTrue(unknown.problems.any { it.contains("posts[0].type") })

        val long = Moments.parse(
            """{"posts":[{"type":"text","text":"${"x".repeat(Moments.MAX_TEXT + 1)}"}]}""",
        )
        assertFalse(long.ok)
        assertTrue(long.problems.any { it.contains("posts[0].text") })
    }

    @Test
    fun `only moments slash a lower-case slug json is publishable`() {
        assertTrue(Moments.isMomentsPath("moments/rain.json"))
        assertTrue(Moments.isMomentsPath("moments/demo-1_x.json"))
        assertFalse(Moments.isMomentsPath("moments/Rain.json"))
        assertFalse(Moments.isMomentsPath("moments/nested/rain.json"))
        assertFalse(Moments.isMomentsPath("other/rain.json"))
        assertFalse(Moments.isMomentsPath("moments/rain.txt"))
        assertFalse(Moments.isMomentsPath(null))
    }

    @Test
    fun `image paths refuse urls absolute paths and traversal`() {
        assertTrue(Moments.isWorkspaceImagePath("generated/a.png"))
        assertTrue(Moments.isWorkspaceImagePath("imports/photo-1.webp"))
        assertFalse(Moments.isWorkspaceImagePath("https://example.com/a.png"))
        assertFalse(Moments.isWorkspaceImagePath("/etc/passwd.png"))
        assertFalse(Moments.isWorkspaceImagePath("../outside.png"))
        assertFalse(Moments.isWorkspaceImagePath("generated/a.txt"))
        assertFalse(Moments.isWorkspaceImagePath("generated//a.png"))
    }

    @Test
    fun `a manifest round trips through the tool result`() {
        val file = Moments.parse(
            """{"posts":[
              {"type":"text","text":"one"},
              {"type":"photo","images":["generated/a.png","generated/b.png"]}
            ]}""",
        ).file!!

        val manifest = Moments.parseManifest(Moments.manifest("moments/demo.json", file))

        assertNotNull(manifest)
        assertEquals("moments/demo.json", manifest!!.path)
        assertEquals(2, manifest.posts)
        assertEquals(2, manifest.images)
        assertNull(Moments.parseManifest("{}"))
        assertNull(Moments.parseManifest("""{"path":"other/x.json","posts":1,"images":0}"""))
    }

    @Test
    fun `scan lists the newest file first and reports a broken file`() {
        val (workspace, root) = workspace()
        write(root, "moments/old.json", """{"posts":[{"type":"text","text":"old"}]}""")
        write(root, "moments/new.json", """{"posts":[{"type":"text","text":"new"}]}""")
        write(root, "moments/bad.json", """{"posts":"not an array"}""")
        val old = File(root, "moments/old.json")
        val new = File(root, "moments/new.json")
        old.setLastModified(1_000L)
        new.setLastModified(2_000L)

        val scan = Moments.scan(workspace)

        assertEquals(listOf("moments/new.json", "moments/old.json"), scan.groups.map { it.path })
        assertEquals(1, scan.broken.size)
        assertEquals("moments/bad.json", scan.broken.first().path)
        assertEquals(2, scan.postCount)
    }

    @Test
    fun `a missing moments folder is an empty page`() {
        val (workspace) = workspace()

        val scan = Moments.scan(workspace)

        assertTrue(scan.groups.isEmpty())
        assertTrue(scan.broken.isEmpty())
    }

    @Test
    fun `the tool publishes a valid file and returns the compact manifest`() {
        val (workspace, root) = workspace()
        write(
            root,
            "moments/demo.json",
            """{"posts":[{"type":"text","text":"hello"},{"type":"link","title":"a link"}]}""",
        )

        val result = runBlocking {
            PostMomentsTool(workspace).execute(arguments("""{"path":"moments/demo.json"}"""))
        }

        assertFalse(result.isError)
        val manifest = Moments.parseManifest(result.persistedContent)
        assertNotNull(manifest)
        assertEquals(2, manifest!!.posts)
        assertEquals(0, manifest.images)
    }

    @Test
    fun `the tool refuses a file that was not written, a bad path and a missing image`() {
        val (workspace, root) = workspace()

        val missing = runBlocking {
            PostMomentsTool(workspace).execute(arguments("""{"path":"moments/none.json"}"""))
        }
        assertTrue(missing.isError)
        assertTrue(missing.content.contains("does not exist"))

        val outside = runBlocking {
            PostMomentsTool(workspace).execute(arguments("""{"path":"notes.json"}"""))
        }
        assertTrue(outside.isError)
        assertTrue(outside.content.contains("moments/<lower-case-name>.json"))

        write(
            root,
            "moments/photo.json",
            """{"posts":[{"type":"photo","images":["generated/missing.png"]}]}""",
        )
        val noImage = runBlocking {
            PostMomentsTool(workspace).execute(arguments("""{"path":"moments/photo.json"}"""))
        }
        assertTrue(noImage.isError)
        assertTrue(noImage.content.contains("cannot be shown"))
        assertTrue(noImage.content.contains("posts[0].images[0]: no such file"))
    }

    @Test
    fun `the tool publishes a photo post whose images exist`() {
        val (workspace, root) = workspace()
        // A real PNG header is what the publish gate sniffs; the bytes after it
        // are not decoded until the page draws the image.
        val png = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
        )
        File(root, "generated").mkdirs()
        File(root, "generated/photo.png").writeBytes(png)
        write(
            root,
            "moments/photo.json",
            """{"posts":[{"type":"photo","text":"灯还亮着","images":["generated/photo.png"]}]}""",
        )

        val result = runBlocking {
            PostMomentsTool(workspace).execute(arguments("""{"path":"moments/photo.json"}"""))
        }

        assertFalse("a valid image must not be refused: ${result.content}", result.isError)
        val manifest = Moments.parseManifest(result.persistedContent)
        assertNotNull(manifest)
        assertEquals(1, manifest!!.posts)
        assertEquals(1, manifest.images)
    }

    @Test
    fun `an article can carry pictures and the tool counts them`() {
        val (workspace, root) = workspace()
        val png = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
        )
        File(root, "generated").mkdirs()
        File(root, "generated/story.png").writeBytes(png)
        write(
            root,
            "moments/article.json",
            """{"posts":[{"type":"article","article":{"title":"那一晚",
              "body":"凌晨的电台只剩电流声。","images":["generated/story.png"]}}]}""",
        )

        val result = runBlocking {
            PostMomentsTool(workspace).execute(arguments("""{"path":"moments/article.json"}"""))
        }

        assertFalse("an article picture must publish: ${result.content}", result.isError)
        val manifest = Moments.parseManifest(result.persistedContent)
        assertNotNull(manifest)
        assertEquals(1, manifest!!.images)
    }

    @Test
    fun `an article picture must exist and images belong inside the article`() {
        val (workspace, root) = workspace()
        write(
            root,
            "moments/article.json",
            """{"posts":[{"type":"article","article":{"title":"t","body":"b",
              "images":["generated/missing.png"]}}]}""",
        )

        val missing = runBlocking {
            PostMomentsTool(workspace).execute(arguments("""{"path":"moments/article.json"}"""))
        }
        assertTrue(missing.isError)
        assertTrue(missing.content.contains("posts[0].article.images[0]: no such file"))

        val check = Moments.parse(
            """{"posts":[{"type":"article","article":{"title":"t","body":"b"},
              "images":["generated/cover.png"]}]}""",
        )
        assertFalse(check.ok)
        assertTrue(check.problems.any { it.contains("put images inside \"article\"") })
    }

    @Test
    fun `an article places pictures between paragraphs and has no picture-count cap`() {
        val gallery = (1..12).joinToString(",") { "\"generated/g$it.png\"" }
        val check = Moments.parse(
            """{"posts":[{"type":"article","article":{"title":"t",
              "body":"第一段\n\n![图](generated/a.png)\n![图](generated/b.png)\n\n第二段\n\n![](generated/c.png)",
              "images":[$gallery]}}]}""",
        )

        assertTrue(check.issues(), check.ok)
        val article = check.file!!.posts.single().article!!
        assertEquals(12, article.images.size)
        assertEquals(
            listOf("generated/a.png", "generated/b.png", "generated/c.png"),
            Moments.inlineImageRefs(article.body),
        )
        assertEquals(15, Moments.articleImages(article).size)

        val blocks = Moments.articleBlocks(article.body)
        assertEquals(4, blocks.size)
        assertEquals("第一段", (blocks[0] as MomentsArticleBlock.Text).text)
        assertEquals(
            listOf("generated/a.png", "generated/b.png"),
            (blocks[1] as MomentsArticleBlock.Pictures).paths,
        )
        assertEquals("第二段", (blocks[2] as MomentsArticleBlock.Text).text)
        assertEquals(
            listOf("generated/c.png"),
            (blocks[3] as MomentsArticleBlock.Pictures).paths,
        )

        val bad = Moments.parse(
            """{"posts":[{"type":"article","article":{"title":"t",
              "body":"x\n\n![](https://example.com/a.png)"}}]}""",
        )
        assertFalse(bad.ok)
        assertTrue(bad.problems.any { it.contains("body image[0] is not a workspace image path") })
    }

    @Test
    fun `the tool publishes inline article pictures and refuses a missing one`() {
        val (workspace, root) = workspace()
        val png = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
        )
        File(root, "generated").mkdirs()
        File(root, "generated/inline.png").writeBytes(png)
        write(
            root,
            "moments/inline.json",
            """{"posts":[{"type":"article","article":{"title":"t",
              "body":"第一段\n\n![](generated/inline.png)\n\n第二段"}}]}""",
        )

        val result = runBlocking {
            PostMomentsTool(workspace).execute(arguments("""{"path":"moments/inline.json"}"""))
        }
        assertFalse("an inline picture must publish: ${result.content}", result.isError)
        val manifest = Moments.parseManifest(result.persistedContent)
        assertNotNull(manifest)
        assertEquals(1, manifest!!.images)

        write(
            root,
            "moments/inline-missing.json",
            """{"posts":[{"type":"article","article":{"title":"t",
              "body":"x\n\n![](generated/missing.png)"}}]}""",
        )
        val missing = runBlocking {
            PostMomentsTool(workspace).execute(
                arguments("""{"path":"moments/inline-missing.json"}"""),
            )
        }
        assertTrue(missing.isError)
        assertTrue(missing.content.contains("posts[0].article.body image[0]: no such file"))
    }

    @Test
    fun `an invalid file comes back as a list of fields to fix`() {
        val (workspace, root) = workspace()
        write(root, "moments/bad.json", """{"posts":[{"type":"link","summary":"no title"}]}""")

        val result = runBlocking {
            PostMomentsTool(workspace).execute(arguments("""{"path":"moments/bad.json"}"""))
        }

        assertTrue(result.isError)
        assertTrue(result.content.contains("cannot be published"))
        assertTrue(result.content.contains("title is required"))
    }

    @Test
    fun `a post and a comment can name their own avatar`() {
        val check = Moments.parse(
            """{"posts":[{"type":"text","text":"hi","author":"白露",
              "avatar":"generated/me.png",
              "comments":[{"author":"旧档案","text":"嗯","avatar":"generated/friend.jpg"}]}]}""",
        )

        assertTrue(check.issues(), check.ok)
        val post = check.file!!.posts.first()
        assertEquals("generated/me.png", post.avatar)
        assertEquals("generated/friend.jpg", post.comments.first().avatar)
    }

    @Test
    fun `an avatar must be a workspace image path`() {
        val check = Moments.parse(
            """{"posts":[{"type":"text","text":"hi","avatar":"https://example.com/a.png"}]}""",
        )

        assertFalse(check.ok)
        assertTrue(check.problems.any { it.contains("avatar is not a workspace image path") })
    }

    @Test
    fun `the tool refuses a missing avatar and publishes a real one`() {
        val (workspace, root) = workspace()
        write(
            root,
            "moments/avatar.json",
            """{"posts":[{"type":"text","text":"hi","author":"白露",
              "avatar":"generated/me.png",
              "comments":[{"author":"旧档案","text":"嗯","avatar":"generated/friend.png"}]}]}""",
        )

        val missing = runBlocking {
            PostMomentsTool(workspace).execute(arguments("""{"path":"moments/avatar.json"}"""))
        }
        assertTrue(missing.isError)
        assertTrue(missing.content.contains("posts[0].avatar: no such file"))
        assertTrue(missing.content.contains("posts[0].comments[0].avatar: no such file"))

        val png = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
        )
        File(root, "generated").mkdirs()
        File(root, "generated/me.png").writeBytes(png)
        File(root, "generated/friend.png").writeBytes(png)
        val published = runBlocking {
            PostMomentsTool(workspace).execute(arguments("""{"path":"moments/avatar.json"}"""))
        }
        assertFalse("a real avatar must publish: ${published.content}", published.isError)
    }

    @Test
    fun `the richer content kinds parse with their fields and counts`() {
        val check = Moments.parse(
            """
            {"posts":[
              {"type":"quote","text":"把这句话留下。","pinned":true,"location":"旧城区","mood":"失眠",
                "device":"调音台","likes":64,"reposts":9,"views":1200,
                "quoted":{"author":"旧档案","text":"灯留着，人总会回来。","ref":"moments/demo.json#0"}},
              {"type":"poll","poll":{"question":"听哪一段？","options":[
                {"label":"电流声","percent":52},{"label":"那首歌","percent":31},{"label":"只留灯","percent":17}
              ],"votes":1284}},
              {"type":"article","article":{"title":"那一晚","body":"凌晨的电台只剩电流声。",
                "images":["generated/cover.png"]},"comments":[
                {"author":"白露","text":"嗯"}
              ]}
            ]}
            """.trimIndent(),
        )

        assertTrue(check.issues(), check.ok)
        val posts = check.file!!.posts
        assertEquals(MomentsKind.Quote, posts[0].kind)
        assertEquals("旧档案", posts[0].quote?.author)
        assertEquals("moments/demo.json#0", posts[0].quote?.ref)
        assertTrue(posts[0].pinned)
        assertEquals("旧城区", posts[0].location)
        assertEquals("调音台", posts[0].device)
        assertEquals(64, posts[0].likes)
        assertEquals(9, posts[0].reposts)
        assertEquals(1200, posts[0].views)
        assertEquals(3, posts[1].poll?.options?.size)
        assertEquals(52, posts[1].poll?.options?.first()?.percent)
        assertEquals(1284, posts[1].poll?.votes)
        assertEquals("那一晚", posts[2].article?.title)
        assertEquals(listOf("generated/cover.png"), posts[2].article?.images)
        // Comments count is derived, not a second field the model has to write.
        assertEquals(1, posts[2].comments.size)
    }

    @Test
    fun `a malformed richer post names the block and field to fix`() {
        val check = Moments.parse(
            """
            {"posts":[
              {"type":"quote","quoted":{"author":"旧档案","ref":"not-a-ref"}},
              {"type":"poll","poll":{"question":"q","options":[{"label":"only one","percent":100}]}},
              {"type":"article","article":{"body":"no title"}},
              {"type":"text","text":"x","likes":-1,"reposts":"many"}
            ]}
            """.trimIndent(),
        )

        assertFalse(check.ok)
        assertTrue(check.problems.any { it.contains("ref must be") })
        assertTrue(check.problems.any { it.contains("options needs at least 2") })
        assertTrue(check.problems.any { it.contains("article.title is required") })
        assertTrue(check.problems.any { it.contains("likes must be zero or more") })
        assertTrue(check.problems.any { it.contains("reposts must be a whole number") })

        val badPercent = Moments.parse(
            """{"posts":[{"type":"poll","poll":{"question":"q","options":[
              {"label":"a","percent":120},{"label":"b","percent":-1}]}}]}""",
        )
        assertFalse(badPercent.ok)
        assertTrue(badPercent.problems.any { it.contains("percent must be between 0 and 100") })

        // The media cards were withdrawn; their types are no longer accepted.
        for (removed in listOf("music", "video")) {
            val gone = Moments.parse("""{"posts":[{"type":"$removed"}]}""")
            assertFalse(gone.ok)
            assertTrue(gone.problems.any { it.contains("posts[0].type") })
        }
    }

    @Test
    fun `a quote ref resolves the original post or is refused`() {
        val check = Moments.parse(
            """
            {"posts":[
              {"type":"text","text":"original"},
              {"type":"quote","quoted":{"author":"a","text":"b","ref":"moments/a.json#0"}}
            ]}
            """.trimIndent(),
        )
        assertTrue(check.issues(), check.ok)
        val file = check.file!!
        val scan = MomentsScan(groups = listOf(MomentsGroup("moments/a.json", 0L, file)))
        val quote = file.posts[1].quote!!

        assertEquals("original", Moments.resolveQuote(scan, quote)?.text)
        assertNull(Moments.resolveQuote(scan, quote.copy(ref = "moments/a.json#9")))
        assertNull(Moments.resolveQuote(scan, quote.copy(ref = "moments/missing.json#0")))
        assertNull(Moments.resolveQuote(scan, quote.copy(ref = "https://example.com/a.json#0")))
        assertNull(Moments.parseQuoteRef("moments/a.json"))
        assertNull(Moments.parseQuoteRef("moments/a.json#not-a-number"))
    }

    @Test
    fun `the tool checks quoted images and counts the quoted ones`() {
        val (workspace, root) = workspace()
        write(
            root,
            "moments/nested.json",
            """
            {"posts":[
              {"type":"quote","text":"转发","quoted":{"author":"旧档案","text":"灯留着，",
                "images":["generated/quoted.png"],"ref":"moments/nested.json#0"}}
            ]}
            """.trimIndent(),
        )

        val missing = runBlocking {
            PostMomentsTool(workspace).execute(arguments("""{"path":"moments/nested.json"}"""))
        }
        assertTrue(missing.isError)
        assertTrue(missing.content.contains("posts[0].quoted.images[0]: no such file"))

        val png = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
        )
        File(root, "generated").mkdirs()
        File(root, "generated/quoted.png").writeBytes(png)
        val published = runBlocking {
            PostMomentsTool(workspace).execute(arguments("""{"path":"moments/nested.json"}"""))
        }
        assertFalse("a quoted image must publish: ${published.content}", published.isError)
        val manifest = Moments.parseManifest(published.persistedContent)
        assertNotNull(manifest)
        // Quoted pictures are drawn, so they count.
        assertEquals(1, manifest!!.images)
    }

    private fun MomentsCheck.issues(): String = problems.joinToString("; ")
}
