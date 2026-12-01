package com.inhuman.ui.chat

import com.inhuman.core.ai.ToolCallArguments
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The two argument readers the proposal tools share.
 *
 * Extracted when the workshop started using the same shape as
 * `rp_create_scene`: a second copy of "read a string, refuse a number" would be
 * two answers to the same question, and the refusal is the interesting part --
 * the schema declares the type, so a number or object where a name belongs is a
 * misread call, not a value to stringify.
 */
internal fun JsonObject.stringArgument(name: String): String? {
	val element = this[name] ?: return null
	if (element is JsonNull) return null
	val primitive = element as? JsonPrimitive
	if (primitive == null || !primitive.isString) {
		throw IllegalArgumentException("`$name` must be a string")
	}
	return primitive.content
}

/**
 * An object argument, or null when it is absent or JSON null.
 *
 * ## Why a string holding the object is accepted
 *
 * The schema says `object`, and a **number, boolean or array** in its place is
 * still a misread call. A string is the one exception, because it is not a
 * different value -- it is the same object one encode deeper, and models
 * produce it exactly when the payload is large (`{"card":"{\"name\":…}"}`).
 * Refusing it ends the turn on a call whose content was complete: a real
 * session sent seven scene proposals' cards this way, each answered with
 * "`card` must be a JSON object", and the model could not tell from that
 * message that its JSON was fine and only its encoding was not.
 *
 * So the object is decoded from the string once. What the caller receives is
 * the object either way; the type check that remains is the one that matters --
 * the value must be able to become an object at all.
 *
 * The decode is `ToolCallArguments.objectIn`, not a copy: it also reads the
 * **double-encoded** level, which is the same defect one stringification
 * further (`docs/07-gotchas.md` A48). A second reader here would drift from the
 * rule the envelope follows.
 */
internal fun JsonObject.objectArgument(name: String): JsonObject? {
	val element = this[name] ?: return null
	if (element is JsonNull) return null
	if (element is JsonObject) return element
	if (element is JsonPrimitive && element.isString) {
		val decoded = ToolCallArguments.objectIn(element.content)
		if (decoded != null) return decoded
	}
	throw IllegalArgumentException("`$name` must be a JSON object")
}
