package com.inhuman.core.ai.tools

/**
 * A crop given as fractions of the image: `x,y,w,h` in 0..1.
 *
 * Separate from the tool that uses it because this is the only part of "look at the
 * face" that can be wrong in a way nobody sees: a region that silently clamps to the
 * whole image answers the question about the wrong crop and looks like a model error.
 * So it is parsed here, strictly, and refused rather than repaired.
 */
data class ImageRegion(val x: Float, val y: Float, val width: Float, val height: Float) {

	companion object {
		/**
		 * Parse `"0.3,0.1,0.4,0.4"`, or null when it is not four fractions that fit.
		 *
		 * Accepts a full-width comma, which is what a Chinese keyboard produces, and
		 * tolerates spaces. Everything else is null: a region that needs guessing is a
		 * region the caller did not mean.
		 */
		fun parse(raw: String?): ImageRegion? {
			if (raw.isNullOrBlank()) return null
			val parts = raw.split(',', '，').map { it.trim() }
			if (parts.size != 4) return null
			val values = parts.map { it.toFloatOrNull() ?: return null }
			val x = values[0]
			val y = values[1]
			val w = values[2]
			val h = values[3]
			if (x < 0f || y < 0f || w <= 0f || h <= 0f) return null
			// A hair of tolerance: 0.5 + 0.5 is 1.0 in decimal but 1.0000001 in float.
			if (x + w > 1.001f || y + h > 1.001f) return null
			return ImageRegion(x, y, w, h)
		}
	}
}
