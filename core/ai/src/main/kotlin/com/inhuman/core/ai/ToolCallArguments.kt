package com.inhuman.core.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * One reading of the JSON a model sent as a tool call's arguments.
 *
 * ## What this exists for
 *
 * A call's arguments are a JSON object the model wrote. Three shapes arrive
 * that are not that object, and all three were measured in one real session:
 *
 * 1. The whole argument document as a quoted string
 *    (`"{\"path\":\"a.txt\"}"`), so the top level is a `JsonPrimitive`.
 * 2. The object nested one level inside a string field named `arguments`
 *    (`{"arguments":"{\"path\":\"a.txt\"}"}`) -- fourteen calls in that
 *    session, every one refused by the tool with "missing required string
 *    argument 'path'" because the field it wanted was one layer away.
 * 3. A truncated document (`{"title": "x", "card"`), which no reader can
 *    repair; it is reported with the provider's own parse failure.
 *
 * Shape 2 has a second form, measured in one 956 KB workshop export on
 * 2026-12-02: the same envelope, but its string content is escaped one level too
 * many (`{"arguments":"{\\\"path\\\":\\\"rp/x\\\"}"}`, whose value is
 * `{\"path\":\"rp/x\"}` -- not JSON at all). The model lost count while writing
 * a large JSON document inside a string, and every later call in that
 * conversation reused the shape: 19 of them, 18 decodable after exactly one more
 * unescape, 1 internally inconsistent. That is why [objectIn] tries the second
 * reading instead of reporting shape 2 as unreadable.
 *
 * Shape 2 had a second home already: `SshArguments.normalize` unwrapped it for
 * the SSH tools because the consent dialogue must not be refused for a call the
 * tool could have run. That is the same rule for one family, and a second copy
 * for every future family is a second answer to "did the model mean this?" --
 * so the rule lives here, as the **default** [Tool.normalize], and every tool
 * inherits it unless it overrides the hook for its own reason.
 *
 * ## What is deliberately narrow
 *
 * Only a **single-key** object named `arguments` holding a **string** is
 * unwrapped, and only while that string is an object at one escape level or,
 * for the double-encoded form above, after one more unescape of the string
 * literal. A tool with a genuine `arguments` parameter would otherwise have its
 * call rewritten by name; no tool has one, and the narrow test keeps that from
 * becoming a bug. The envelope may nest (models occasionally wrap twice), capped
 * at [MAX_ENVELOPES] so a hostile or looping document cannot be decoded forever.
 *
 * An envelope that does **not** decode at either level is left untouched.
 * Refusing it here and saying why is [envelopeProblem]'s job: the model can fix
 * "you wrapped the fields in a string" on the next call, while "missing required
 * argument 'path'" -- the message it used to get -- names a field it did send.
 */
object ToolCallArguments {

	/** The one string field some models wrap the whole argument object in. */
	private const val ENVELOPE = "arguments"

	/** How many envelopes a single call may carry. Two is the most ever seen. */
	private const val MAX_ENVELOPES = 3

	/**
	 * The arguments text, as the object it was meant to be.
	 *
	 * Throws for text that is not JSON at all or not an object. The provider's
	 * own decode failure is kept as-is for a truncated document -- it carries
	 * the offset and input, which is what a reader needs to see that the call
	 * stopped mid-object.
	 */
	fun parse(raw: String): JsonObject {
		val element = Json.parseToJsonElement(raw.ifBlank { "{}" })
		if (element is JsonObject) return element
		if (element is JsonPrimitive && element.isString) {
			// The whole document quoted. Decoded once, because that is the only
			// reading under which it is the object the schema describes.
			val inner = runCatching { Json.parseToJsonElement(element.content) }.getOrNull()
			if (inner is JsonObject) return inner
			throw IllegalArgumentException(
				"the arguments arrived as a JSON string, not an object; " +
					"send the fields themselves at the top level",
			)
		}
		throw IllegalArgumentException("the arguments must be a JSON object, not ${element::class.simpleName}")
	}

	/**
	 * [arguments] with a whole-object `arguments` envelope removed.
	 *
	 * Idempotent, and the identity on every object a tool would have accepted
	 * before: it only rewrites a document that is exactly one string field.
	 */
	fun normalize(arguments: JsonObject): JsonObject {
		var current = arguments
		var depth = 0
		while (depth++ < MAX_ENVELOPES) {
			current = unwrapOnce(current) ?: break
		}
		return current
	}

	/**
	 * Why [arguments] still looks like a wrapped call, or null.
	 *
	 * Read **after** [normalize]: a null result means the shape either was not
	 * an envelope or was unwrapped, and both are runnable.
	 */
	fun envelopeProblem(arguments: JsonObject): String? {
		val inner = (arguments[ENVELOPE] as? JsonPrimitive)?.takeIf { it.isString } ?: return null
		val decodable = objectIn(inner.content) != null
		return if (decodable) {
			"the arguments came wrapped in a string field named `arguments`; " +
				"send the fields themselves at the top level"
		} else {
			"the arguments came wrapped in a string field named `arguments` whose " +
				"content is not a JSON object. Send the fields themselves at the top " +
				"level, e.g. {\"action\":\"inspect\"} -- not " +
				"{\"arguments\":\"{\\\"action\\\":\\\"inspect\\\"}\"}"
		}
	}

	private fun unwrapOnce(arguments: JsonObject): JsonObject? {
		if (arguments.size != 1) return null
		val primitive = arguments[ENVELOPE] as? JsonPrimitive ?: return null
		if (!primitive.isString) return null
		return objectIn(primitive.content)
	}

	/**
	 * The object [content] holds, reading it as written or one escape deeper.
	 *
	 * The second reading is the double-encoded form, and it is not a guess: a
	 * string that does not parse as JSON but *does* parse once it is quoted back
	 * and decoded is the body of a JSON string literal, which is what a model
	 * that stringifies its arguments twice leaves behind. The value is the same
	 * document either way -- one encode deeper is not a different value -- so the
	 * call runs instead of being refused for a defect the tool cannot see.
	 *
	 * This is the app's one reader for "a string that holds an object", the
	 * envelope here and a nested `card`/`stage`/`front` field through
	 * `JsonObject.objectArgument`: a second copy would be two answers to the same
	 * question.
	 *
	 * A document whose escaping is inconsistent in the middle decodes at neither
	 * level, and stays refused: repairing that would mean choosing what the model
	 * meant, which is what [envelopeProblem] exists to avoid.
	 */
	fun objectIn(content: String): JsonObject? {
		(runCatching { Json.parseToJsonElement(content) }.getOrNull() as? JsonObject)
			?.let { return it }
		val literal = runCatching { Json.parseToJsonElement("\"$content\"") }
			.getOrNull() as? JsonPrimitive
			?: return null
		if (!literal.isString) return null
		return runCatching { Json.parseToJsonElement(literal.content) }.getOrNull() as? JsonObject
	}
}
