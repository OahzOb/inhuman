package com.inhuman.ui.chat.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The pack manifest is remote input, so this is where "what may a pack name,
 * and how do we know the file is the one that was signed for" is pinned.
 */
class OfflinePackTest {

	@get:Rule
	val tmp = TemporaryFolder()

	private fun manifest(vararg files: Pair<String, String>): String {
		val entries = files.mapIndexed { index, (name, content) ->
			"""{"name":"$name","bytes":${content.toByteArray().size},"sha256":"${shaOf(content)}"}"""
		}
		return """{"id":"paraformer-zh-small","version":"1","runtime":"sherpa-onnx-2.0.3",""" +
			""""license":"Apache-2.0","files":[${entries.joinToString(",")}]}"""
	}

	/** The real SHA-256, unlike the toy [sha] above; used for on-disk fixtures. */
	private fun shaOf(content: String): String =
		java.security.MessageDigest.getInstance("SHA-256")
			.digest(content.toByteArray())
			.joinToString("") { "%02x".format(it) }

	private fun pack(files: List<PackFile>) =
		OfflinePack("test", "1", OfflinePacks.RUNTIME, "Apache-2.0", files)

	@Test
	fun `a valid manifest parses with sizes and hashes`() {
		val read = OfflinePacks.parse(manifest("model.int8.onnx" to "abc", "tokens.txt" to "def"))
		val pack = (read as PackRead.Ok).pack
		assertEquals("paraformer-zh-small", pack.id)
		assertEquals(2, pack.files.size)
		assertEquals(6L, pack.totalBytes)
		assertEquals(64, pack.files[0].sha256.length)
	}

	@Test
	fun `a name is one plain segment, never a path`() {
		for (bad in listOf("../evil.onnx", "a/b.onnx", "..", ".", "/abs.onnx", "C:evil")) {
			val text = """{"id":"x","version":"1","runtime":"r","license":"L","files":[
				{"name":"$bad","bytes":1,"sha256":"${"0".repeat(64)}"}
			]}"""
			assertTrue(
				"$bad should be refused",
				OfflinePacks.parse(text) is PackRead.Invalid,
			)
		}
	}

	@Test
	fun `missing fields, duplicate names and bad sizes are refused`() {
		assertTrue(OfflinePacks.parse("""{"version":"1"}""") is PackRead.Invalid)
		assertTrue(OfflinePacks.parse("""{"id":"x","version":"1","runtime":"r","license":"L","files":[]}""") is PackRead.Invalid)
		val duplicate = """{"id":"x","version":"1","runtime":"r","license":"L","files":[
			{"name":"a.onnx","bytes":1,"sha256":"${"0".repeat(64)}"},
			{"name":"a.onnx","bytes":2,"sha256":"${"0".repeat(64)}"}
		]}"""
		assertTrue(OfflinePacks.parse(duplicate) is PackRead.Invalid)
		val zero = """{"id":"x","version":"1","runtime":"r","license":"L","files":[
			{"name":"a.onnx","bytes":0,"sha256":"${"0".repeat(64)}"}
		]}"""
		assertTrue(OfflinePacks.parse(zero) is PackRead.Invalid)
	}

	@Test
	fun `a pack over the ceiling is refused as a decision, not downloaded`() {
		val huge = """{"id":"x","version":"1","runtime":"r","license":"L","files":[
			{"name":"a.onnx","bytes":${OfflinePacks.MAX_TOTAL_BYTES + 1},"sha256":"${"0".repeat(64)}"}
		]}"""
		val invalid = OfflinePacks.parse(huge) as PackRead.Invalid
		assertTrue(invalid.reason.contains("ceiling"))
	}

	@Test
	fun `the canonical form parses back to the same pack`() {
		val original = (OfflinePacks.parse(manifest("m.onnx" to "abc")) as PackRead.Ok).pack
		val reparsed = OfflinePacks.parse(original.canonicalJson())
		assertEquals(PackRead.Ok(original), reparsed)
	}

	@Test
	fun `a runtime mismatch is refused with both versions named`() {
		val ok = OfflinePacks.runtimeMatches(pack(emptyList()))
		assertEquals(PackCheck.Ok, ok)
		val refused = OfflinePacks.runtimeMatches(
			pack(emptyList()).copy(runtime = "sherpa-onnx-9.9.9"),
		) as PackCheck.Refused
		assertTrue(refused.reason.contains("9.9.9"))
		assertTrue(refused.reason.contains("2.0.3"))
	}

	@Test
	fun `an intact pack verifies`() {
		val dir = tmp.newFolder("pack")
		File(dir, "model.int8.onnx").writeText("model-bytes")
		File(dir, "tokens.txt").writeText("tokens")
		val pack = pack(
			listOf(
				PackFile("model.int8.onnx", 11, OfflinePacks.sha256(File(dir, "model.int8.onnx"))),
				PackFile("tokens.txt", 6, OfflinePacks.sha256(File(dir, "tokens.txt"))),
			),
		)
		assertEquals(PackCheck.Ok, OfflinePacks.verify(pack, dir))
	}

	@Test
	fun `a missing, truncated or tampered file is a separate refusal`() {
		val dir = tmp.newFolder("pack2")
		File(dir, "model.int8.onnx").writeText("model-bytes")
		val hash = OfflinePacks.sha256(File(dir, "model.int8.onnx"))
		val good = pack(listOf(PackFile("model.int8.onnx", 11, hash)))

		assertTrue(
			(OfflinePacks.verify(pack(listOf(PackFile("other.onnx", 1, "0".repeat(64)))), dir)
				as PackCheck.Refused).reason.contains("missing"),
		)
		val truncated = pack(listOf(PackFile("model.int8.onnx", 99, hash)))
		assertTrue((OfflinePacks.verify(truncated, dir) as PackCheck.Refused).reason.contains("expected"))
		val tampered = pack(listOf(PackFile("model.int8.onnx", 11, "0".repeat(64))))
		assertTrue((OfflinePacks.verify(tampered, dir) as PackCheck.Refused).reason.contains("hash"))
	}

	@Test
	fun `the pinned pack is internally consistent`() {
		val pack = OfflinePacks.ZIPFORMER_SMALL_CTC
		assertEquals(OfflinePacks.RUNTIME, pack.runtime)
		assertEquals("Apache-2.0", pack.license)
		assertEquals(3, pack.files.size)
		assertEquals(26_610_886L, pack.totalBytes)
		// The canonical form the import path trusts must parse back to the same
		// pack: otherwise the pinned hashes describe a manifest the verifier
		// would reject.
		assertEquals(PackRead.Ok(pack), OfflinePacks.parse(pack.canonicalJson()))
	}

	@Test
	fun `the pinned pack's canonical json carries the file hashes`() {
		val json = OfflinePacks.ZIPFORMER_SMALL_CTC.canonicalJson()
		assertTrue(json.contains("model.int8.onnx"))
		assertTrue(json.contains("68c9c943840f7d9cf3e8a4970ba50f404feb5277f611fa82b7e72267786fa84a"))
	}
	@Test
	fun `the hash is the documented SHA-256 of the bytes`() {
		val file = tmp.newFile("x.bin").apply { writeText("abc") }
		assertEquals(
			"ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
			OfflinePacks.sha256(file),
		)
	}
}
