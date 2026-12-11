package com.inhuman.ui.common

import android.content.Context
import android.os.Build
import android.view.RoundedCorner
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * How far the display itself curves in at its corners.
 *
 * Chrome that hugs the window edge — the console's viewfinder brackets are the case that
 * found this — is cut by the hardware's rounded corners on a tablet, and no fixed inset can
 * be right for both a phone (barely any curve) and a large pad (a radius in the twenties of
 * dp). Android 12 exposes the real numbers through
 * `WindowInsets.getRoundedCorner(...)`, so the app can ask instead of guessing.
 *
 * Geometry worth keeping in mind when using this: the corner cut removes the region of the
 * `R x R` square that is *farther* than `R` from the corner's centre, so a mark is safe once
 * it sits at least `R` in from both edges. Anything shallower is clipped — which is why the
 * old 9dp inset disappeared into a large pad's curve.
 *
 * Below API 31 there is no API for this and the answer is 0: those devices predate the
 * curved displays this exists for.
 */
object DisplayCorners {

	/** The largest of the four corner radii, in pixels. */
	fun radiusPx(context: Context): Float {
		if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return 0f
		val manager = context.getSystemService(WindowManager::class.java) ?: return 0f
		val insets = runCatching {
			manager.currentWindowMetrics.windowInsets
		}.getOrNull() ?: return 0f
		val positions = intArrayOf(
			RoundedCorner.POSITION_TOP_LEFT,
			RoundedCorner.POSITION_TOP_RIGHT,
			RoundedCorner.POSITION_BOTTOM_LEFT,
			RoundedCorner.POSITION_BOTTOM_RIGHT,
		)
		return positions.maxOf { position ->
			runCatching { insets.getRoundedCorner(position)?.radius ?: 0 }.getOrDefault(0)
		}.toFloat()
	}

	/** The same, in dp, which is the unit the drawing code thinks in. */
	fun radiusDp(context: Context): Dp {
		val density = context.resources.displayMetrics.density.takeIf { it > 0f } ?: 1f
		return (radiusPx(context) / density).dp
	}
}

/**
 * The display's corner radius, remembered per configuration.
 *
 * Read once per composition tree rather than per draw: it changes on rotation or a display
 * change, not between frames.
 */
@Composable
fun rememberDisplayCornerRadius(): Dp {
	val context = LocalContext.current
	return remember(context) { DisplayCorners.radiusDp(context) }
}
/**
 * Where the console's viewfinder brackets go, given the display's own curve.
 *
 * Pure so the two rules can be tested without a screen: the inset has to be at least one
 * corner radius in from both edges (closer than that and the hardware clips the mark), and
 * the corner arc is the radius, capped at half the arm so the straight arms stay visible.
 */
object ConsoleBracket {

	/** [basePx] on a rectangular display, one radius plus [marginPx] on a curved one. */
	fun inset(basePx: Float, radiusPx: Float, marginPx: Float): Float =
		if (radiusPx <= 0f) basePx else maxOf(basePx, radiusPx + marginPx)

	/**
	 * Whether the top pair of brackets fits in the empty band under the status bar.
	 *
	 * A mark that clears the display's curve on a large pad is deeper than a phone's status bar;
	 * there it would lie across the title. The band is the only top strip that is text-free, so
	 * the top pair is drawn only while the inset stays inside it.
	 */
	fun topFits(insetPx: Float, statusBarPx: Float, marginPx: Float): Boolean =
		statusBarPx <= 0f || insetPx + marginPx <= statusBarPx

	/** Zero means "draw the sharp L", which is the mark on a display with no curve. */
	fun arc(radiusPx: Float, armPx: Float, minPx: Float): Float =
		if (radiusPx < minPx) 0f else minOf(radiusPx, armPx * 0.5f)
}