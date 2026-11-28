package com.inhuman.ui.chat.audio

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The capability question P2 is gated on, decided from a response alone.
 *
 * Fixtures are the documented shapes, not invented ones: if a backend stops
 * returning `sentences`, this test fails and the refusal path is what remains,
 * rather than a tool that silently produces a transcript nobody can select.
 */
class AsrTranscriptParserTest {

	private fun parse(json: String) = AsrTranscriptParser.parse(
		Json.parseToJsonElement(json).jsonObject,
	)

	@Test
	fun `qwen sentences under output are read with their times`() {
		val parsed = parse(
			"""
			{"output":{"sentences":[
			  {"begin_time":160,"end_time":6080,"text":"请把报告发给罗科","sentence_id":1,
			   "words":[{"begin_time":160,"end_time":600,"text":"请"}]}
			]},"usage":{"duration":6}}
			""",
		)!!
		assertTrue(parsed.hasTimestamps)
		assertEquals(1, parsed.sentences.size)
		assertEquals(160, parsed.sentences[0].beginMs)
		assertEquals(6080, parsed.sentences[0].endMs)
		assertEquals("请把报告发给罗科", parsed.sentences[0].text)
		assertEquals("请把报告发给罗科", parsed.plainText)
	}

	@Test
	fun `a per-sentence speaker id survives, and is null when absent`() {
		val parsed = parse(
			"""
			{"sentences":[
			  {"begin_time":0,"end_time":1000,"text":"甲","speaker_id":2},
			  {"begin_time":1200,"end_time":2000,"text":"乙"}
			]}
			""",
		)!!
		assertEquals(2, parsed.sentences[0].speakerId)
		assertNull(parsed.sentences[1].speakerId)
	}

	@Test
	fun `the async transcript wrapper is read as well`() {
		val parsed = parse(
			"""
			{"output":{"transcripts":[{"sentences":[
			  {"begin_time":10,"end_time":20,"text":"一句"}
			]}],"text":"一句"}}
			""",
		)!!
		assertTrue(parsed.hasTimestamps)
		assertEquals(10, parsed.sentences[0].beginMs)
	}

	@Test
	fun `deepseek text-only is a capability answer, not a failure`() {
		val parsed = parse("""{"text":"hello world","duration_ms":5000}""")!!
		assertEquals(false, parsed.hasTimestamps)
		assertTrue(parsed.sentences.isEmpty())
		assertEquals("hello world", parsed.plainText)
	}

	@Test
	fun `text wrapped under output is found too`() {
		val parsed = parse("""{"output":{"text":"wrapped"}}""")!!
		assertEquals(false, parsed.hasTimestamps)
		assertEquals("wrapped", parsed.plainText)
	}

	@Test
	fun `an empty or textless response is null`() {
		assertNull(parse("{}"))
		assertNull(parse("""{"output":{}}"""))
		assertNull(parse("""{"text":"   "}"""))
	}

	@Test
	fun `a sentence without a start is dropped rather than guessed`() {
		val parsed = parse(
			"""
			{"sentences":[
			  {"end_time":1000,"text":"无起点"},
			  {"begin_time":2000,"end_time":3000,"text":"有起点"}
			]}
			""",
		)!!
		assertEquals(1, parsed.sentences.size)
		assertEquals("有起点", parsed.sentences[0].text)
	}

	@Test
	fun `a reversed range is dropped and an unusable response is null`() {
		assertNull(parse("""{"sentences":[{"begin_time":3000,"end_time":1000,"text":"反了"}]}"""))
	}

	@Test
	fun `quoted numbers are accepted`() {
		val parsed = parse(
			"""{"sentences":[{"begin_time":"100","end_time":"200","text":"引号"}]}""",
		)!!
		assertEquals(100, parsed.sentences[0].beginMs)
		assertEquals(200, parsed.sentences[0].endMs)
	}
}
