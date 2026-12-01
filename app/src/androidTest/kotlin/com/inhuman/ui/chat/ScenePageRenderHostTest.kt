package com.inhuman.ui.chat

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.inhuman.MainActivity
import com.inhuman.core.engine.roleplay.SceneFront
import com.inhuman.core.engine.roleplay.SceneStage
import com.inhuman.core.engine.roleplay.StagePanelField
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The one part of `rp_preview` a JVM test cannot cover: Compose only paints in a
 * window, so this renders real pages through the real activity and checks that
 * the bytes decode to the capped size, contain more than a blank field, and that
 * the forced light/dark schemes actually differ.
 *
 * It writes one JPEG to the cache directory so the image can be pulled and
 * looked at; that is the manual half of "the agent's eyes work".
 */
@RunWith(AndroidJUnit4::class)
class ScenePageRenderHostTest {

	private val context
		get() = InstrumentationRegistry.getInstrumentation().targetContext

	private fun request(dark: Boolean?) = ScenePageRenderRequest(
		stage = SceneStage(
			mood = "night",
			presentation = "novel",
			ornament = "dots",
			ground = "room",
			texture = "scanline",
			sheet = "panel",
			density = "balanced",
			typeface = "serif",
			header = "plate",
			title = "display",
			panelPlacement = "header",
			footer = "running",
			kicker = "第三场 · 内景 · 旧宅门廊",
			panel = listOf("time", "place"),
			panelValues = mapOf("time" to "黄昏", "place" to "旧宅门廊"),
		),
		front = SceneFront(
			place = "旧宅门廊",
			time = "黄昏",
			epigraph = "雨落在檐上。",
			attribution = "佚名",
		),
		name = "The Lamp Keeper",
		premise = "You step in out of the rain.",
		body = "雨落在檐上，没有风。\n\n「你终于来了。」\n\n*她把灯放到桌上。*",
		panelEntries = listOf(
			StagePanelField.Time to "黄昏",
			StagePanelField.Place to "旧宅门廊",
		),
		dark = dark,
	)

	@Test
	fun aScenePageRendersToAJpeg() {
		ActivityScenario.launch(MainActivity::class.java).use { scenario ->
			var activity: ComponentActivity? = null
			scenario.onActivity { activity = it }
			val host = ScenePageRenderHost(requireNotNull(activity))

			val light = runBlocking { host.render(request(dark = false)) }
			val dark = runBlocking { host.render(request(dark = true)) }
			assertNotNull("the renderer returned no light image", light)
			assertNotNull("the renderer returned no dark image", dark)

			val lightBitmap = BitmapFactory.decodeByteArray(light, 0, light!!.size)
			val darkBitmap = BitmapFactory.decodeByteArray(dark, 0, dark!!.size)
			assertNotNull("the light JPEG did not decode", lightBitmap)
			assertNotNull("the dark JPEG did not decode", darkBitmap)

			// The host caps the longest side, so a 393x851dp page is not rendered
			// at the device's full density.
			val deviceDensity = context.resources.displayMetrics.density
			val scale = minOf(deviceDensity, 1600f / 851f)
			assertEquals((393 * scale).roundToInt(), lightBitmap!!.width)
			assertEquals((851 * scale).roundToInt(), lightBitmap.height)

			// A blank page would be one flat colour; a page with the serif header,
			// front matter and a reply has several.
			val colours = buildSet {
				for (x in 0 until 10) {
					for (y in 0 until 10) {
						add(lightBitmap.getPixel(lightBitmap.width * x / 10, lightBitmap.height * y / 10))
					}
				}
			}
			assertTrue("the page looks blank (${colours.size} colours)", colours.size > 3)

			// The forced schemes are actually different: the light page's ground
			// is lighter than the dark page's at the same point.
			val lightLuminance = Color.luminance(lightBitmap.getPixel(2, 2))
			val darkLuminance = Color.luminance(darkBitmap!!.getPixel(2, 2))
			assertTrue("light=$lightLuminance dark=$darkLuminance", lightLuminance > darkLuminance)

			val out = File(context.cacheDir, "scene-page-preview.jpg")
			out.writeBytes(light)
			assertTrue("the sample image is empty", out.length() > 1_000)
		}
	}
}
