package com.inhuman.core.ai

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The three shapes a model's arguments arrive in, and the one that is repaired.
 *
 * The wrapped shape is not hypothetical: a 260k-token session produced fourteen
 * calls carrying `{"arguments":"{…}"}` across three different tools, and every
 * one of them was answered "missing required string argument 'path'" -- a field
 * the call did contain, one layer down. These cases pin the repair, the narrow
 * rule that keeps it from rewriting a legitimate `arguments` parameter, and the
 * failure that is reported instead of silently ignored.
 */
class ToolCallArgumentsTest {

	private fun wrapped(inner: String): JsonObject = buildJsonObject {
		put("arguments", inner)
	}

	private fun failureOf(block: () -> Unit): Throwable? = runCatching(block).exceptionOrNull()

	// ------------------------------------------------------------------ parsing

	@Test
	fun `an object is itself`() {
		val parsed = ToolCallArguments.parse("""{"path":"a.txt","content":"ok"}""")
		assertEquals("a.txt", parsed["path"]?.toString()?.trim('"'))
	}

	@Test
	fun `blank text is an empty object, as it always was`() {
		assertEquals(JsonObject(emptyMap()), ToolCallArguments.parse(""))
	}

	@Test
	fun `a whole document quoted once is decoded`() {
		// The provider sent the arguments as a JSON string, so the top level was
		// not an object at all.
		val parsed = ToolCallArguments.parse(""" "{\"path\":\"a.txt\"}" """)
		assertEquals("a.txt", parsed["path"]?.toString()?.trim('"'))
	}

	@Test
	fun `a quoted document that is not JSON is refused with the reason`() {
		val failure = failureOf { ToolCallArguments.parse(""" "not json at all" """) }
		assertTrue(failure is IllegalArgumentException)
		assertTrue(failure?.message.orEmpty().contains("arrived as a JSON string"))
	}

	@Test
	fun `an array is refused, because no tool takes one`() {
		val failure = failureOf { ToolCallArguments.parse("""[{"path":"a.txt"}]""") }
		assertTrue(failure is IllegalArgumentException)
		assertTrue(failure?.message.orEmpty().contains("must be a JSON object"))
	}

	@Test
	fun `a truncated document keeps the parser's own failure`() {
		// This is the shape a call that stopped mid-object arrives in. The offset
		// and the input are the useful part, so they are not replaced by a
		// general "invalid arguments" of our own.
		val failure = failureOf { ToolCallArguments.parse("{\"title\": \"x\", \"card\"") }
		assertNotNull(failure)
		assertTrue(failure?.message.orEmpty().isNotBlank())
	}

	// -------------------------------------------------------------- normalising

	@Test
	fun `the object wrapped in an arguments string is unwrapped`() {
		val unwrapped = ToolCallArguments.normalize(wrapped("""{"path":"a.txt","content":"ok"}"""))
		assertEquals("a.txt", unwrapped["path"]?.toString()?.trim('"'))
		assertNull(unwrapped["arguments"])
	}

	@Test
	fun `two envelopes are unwrapped, because models wrap twice`() {
		val twice = wrapped("""{"arguments":"{\"path\":\"a.txt\"}"}""")
		assertEquals("a.txt", ToolCallArguments.normalize(twice)["path"]?.toString()?.trim('"'))
	}

	@Test
	fun `the object the schema describes is returned unchanged`() {
		val plain = buildJsonObject {
			put("path", "a.txt")
			put("content", "ok")
		}
		assertSame(plain, ToolCallArguments.normalize(plain))
	}

	@Test
	fun `a real arguments parameter is not rewritten`() {
		// No tool has one, and this is the rule that keeps it that way: a
		// single-key envelope is a wrapper, anything with a sibling is a call.
		val call = buildJsonObject {
			put("arguments", """{"path":"a.txt"}""")
			put("title", "x")
		}
		assertSame(call, ToolCallArguments.normalize(call))
		assertNotNull(ToolCallArguments.envelopeProblem(call))
	}

	@Test
	fun `an envelope that is not JSON is left for the refusal, not dropped`() {
		val call = wrapped("path=a.txt")
		assertSame(call, ToolCallArguments.normalize(call))
		val problem = ToolCallArguments.envelopeProblem(call)
		assertNotNull(problem)
		assertTrue(problem.orEmpty().contains("not a JSON object"))
	}

	// ------------------------------------------------- double-encoded envelopes

	@Test
	fun `an envelope escaped twice is unwrapped`() {
		// Measured 2026-12-02: the model stringified the arguments twice while
		// writing a large document inside a string, so the envelope's value was
		// `{\"path\":...}` -- not JSON -- and every later call in that
		// conversation reused the shape. 18 of the 19 decoded exactly one
		// unescape deeper, which is what this pins.
		val call = wrapped("""{\"path\":\"rp/shen-yu\",\"kind\":\"story\"}""")
		val unwrapped = ToolCallArguments.normalize(call)
		assertEquals("rp/shen-yu", unwrapped["path"]?.toString()?.trim('"'))
		assertEquals("story", unwrapped["kind"]?.toString()?.trim('"'))
		assertNull(unwrapped["arguments"])
		assertNull(ToolCallArguments.envelopeProblem(unwrapped))
	}

	@Test
	fun `a document that itself holds a document survives the one unescape`() {
		// The real failure started here, not with the small calls: a card (already
		// a JSON document) written as a string field and encoded one time too
		// many. The body is built by encoding the document once -- a hand-written
		// replace would not escape the card's own backslashes and would pin a
		// shape no encoder produces.
		val document = """{"path":"rp/x/card.json","card":"{\"name\":\"She\"}"}"""
		val call = wrapped(JsonPrimitive(document).toString().removeSurrounding("\""))

		val unwrapped = ToolCallArguments.normalize(call)
		assertEquals("rp/x/card.json", unwrapped["path"]?.toString()?.trim('"'))
		assertEquals("""{"name":"She"}""", unwrapped["card"]?.jsonPrimitive?.content)
	}

	@Test
	fun `a twice-escaped envelope still holding a document is not a value`() {
		// The same reading must not turn an ordinary string into a call: content
		// that is a bare number decodes at no level, and stays refused.
		val call = wrapped("42")
		assertSame(call, ToolCallArguments.normalize(call))
		assertNotNull(ToolCallArguments.envelopeProblem(call))
	}

	@Test
	fun `inconsistent escaping is refused rather than guessed`() {
		// One call in that export had lost an escape level in the middle of its
		// content. There is nothing to decode, and choosing what it meant would
		// run a call the model did not write.
		val call = wrapped("""{\"path\":\"a.txt\", \"kind\":\"car""")
		assertSame(call, ToolCallArguments.normalize(call))
		assertTrue(
			ToolCallArguments.envelopeProblem(call).orEmpty().contains("not a JSON object"),
		)
	}

	@Test
	fun `an unwrapped call has no problem to report`() {
		assertNull(ToolCallArguments.envelopeProblem(wrapped("""{"path":"a.txt"}""").let {
			ToolCallArguments.normalize(it)
		}))
		assertNull(ToolCallArguments.envelopeProblem(buildJsonObject { put("path", "a.txt") }))
	}
}
