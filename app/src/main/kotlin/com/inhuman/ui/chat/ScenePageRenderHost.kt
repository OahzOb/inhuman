package com.inhuman.ui.chat

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import com.inhuman.core.common.diag.Diag
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Renders a scene page offscreen by composing it in a real window.
 *
 * ## How it works, and why it is this shape
 *
 * Compose does not paint a composition that was never attached to a window, so
 * the host adds a one-pixel `FrameLayout` to the activity's decor, puts a
 * `ComposeView` inside it at the requested pixel size, waits for the first
 * layout, and draws that view into a bitmap itself. The parent stays 1x1 (so it
 * takes no visible space and does not intercept touches); the child is measured
 * at its fixed size because its layout params are exact.
 *
 * The waits are deliberate and cheap: the first layout means composition ran,
 * and one short delay afterwards lets the bundled serif font and text layout
 * settle. A frame-count is not used because the view is not on the draw path
 * the frame callbacks observe.
 *
 * ## Failure is null
 *
 * A missing decor view, a detached activity or an encoding failure returns null;
 * the tool turns that into a readable refusal. It must never throw into a turn
 * (the same rule diagnostics follow).
 */
internal class ScenePageRenderHost(
    private val activity: ComponentActivity,
) : ScenePageRenderer {

    override suspend fun render(request: ScenePageRenderRequest): ByteArray? =
        withContext(Dispatchers.Main) {
            val deviceDensity = activity.resources.displayMetrics.density
            val longestDp = maxOf(request.widthDp, request.heightDp)
            // Cap the pixel size: a 1280dp tablet page at 2.75x would be a
            // 31 MP bitmap that only makes the JPEG bigger, not clearer.
            val scale = minOf(deviceDensity, MAX_LONGEST_PX / longestDp)
            val width = (request.widthDp * scale).roundToInt()
            val height = (request.heightDp * scale).roundToInt()
            if (width <= 0 || height <= 0) return@withContext null
            val decor = activity.window?.decorView as? ViewGroup ?: return@withContext null
            if (!decor.isAttachedToWindow) return@withContext null

            val host = FrameLayout(activity).apply { alpha = 0f }
            val view = ComposeView(activity).apply {
                setContent {
                    CompositionLocalProvider(
                        LocalDensity provides Density(density = scale, fontScale = 1f),
                    ) {
                        ScenePageSurface(
                            stage = request.stage,
                            front = request.front,
                            name = request.name,
                            premise = request.premise,
                            body = request.body,
                            panelEntries = request.panelEntries,
                            darkOverride = request.dark,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
            host.addView(view, FrameLayout.LayoutParams(width, height))
            decor.addView(host, ViewGroup.LayoutParams(1, 1))
            try {
                var waited = 0
                while (view.width == 0 && waited < LAYOUT_TIMEOUT_MS) {
                    delay(FRAME_MS.toLong())
                    waited += FRAME_MS
                }
                view.measure(
                    View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
                )
                view.layout(0, 0, width, height)
                delay(SETTLE_MS)
                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                try {
                    view.draw(Canvas(bitmap))
                    val out = ByteArrayOutputStream()
                    check(bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)) {
                        "could not encode the page image"
                    }
                    out.toByteArray()
                } finally {
                    bitmap.recycle()
                }
            } catch (failure: Exception) {
                Diag.w("scene-preview", "render failed: ${failure.javaClass.simpleName}")
                null
            } finally {
                decor.removeView(host)
                view.disposeComposition()
            }
        }

    private companion object {
        const val FRAME_MS = 16
        const val LAYOUT_TIMEOUT_MS = 600

        /** Bundled-font loading and one text-layout pass after the first layout. */
        const val SETTLE_MS = 150L

        const val JPEG_QUALITY = 88

        /** Longest image side, in pixels; a vision model downsizes beyond this. */
        const val MAX_LONGEST_PX = 1_600f
    }
}
