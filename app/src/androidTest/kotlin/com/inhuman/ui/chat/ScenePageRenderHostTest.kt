package com.inhuman.ui.chat

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.ComponentActivity
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.inhuman.MainActivity
import com.inhuman.core.engine.roleplay.SceneFront
import com.inhuman.core.engine.roleplay.SceneStage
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
 * window, so this renders a real page through the real activity and checks that
 * the bytes decode to the requested size and contain more than a blank field.
 *
 * It writes the JPEG to the cache directory so the image can be pulled and
 * looked at; that is the manual half of "the agent's eyes work".
 */
@RunWith(AndroidJUnit4::class)
class ScenePageRenderHostTest {

	private val context
		get() = InstrumentationRegistry.getInstrumentation().targetContext

	@Test
	fun aScenePageRendersToAJpeg() {
		ActivityScenario.launch(MainActivity::class.java).use { scenario ->
			var activity: ComponentActivity? = null
			scenario.onActivity { activity = it }
			val host = ScenePageRenderHost(requireNotNull(activity))
			val jpeg = runBlocking {
				host.render(
					ScenePageRenderRequest(
						stage = SceneStage(
							mood = "night",
							presentation = "novel",
							ornament = "dots",
							ground = "room",
							density = "balanced",
							typeface = "serif",
							kicker = "第三场 · 内景 · 旧宅门廊",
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
					),
				)
			}

			assertNotNull("the renderer returned no image", jpeg)
			val bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg!!.size)
			assertNotNull("the JPEG did not decode", bitmap)
			val density = context.resources.displayMetrics.density
			assertEquals((393 * density).roundToInt(), bitmap!!.width)
			assertEquals((851 * density).roundToInt(), bitmap.height)

			// A blank page would be one flat colour; a page with the serif header,
			// front matter and a reply has several. Sample a grid rather than one
			// pixel so a single anti-aliased dot cannot pass this alone.
			val colours = buildSet {
				for (x in 0 until 10) {
					for (y in 0 until 10) {
						add(bitmap.getPixel(bitmap.width * x / 10, bitmap.height * y / 10))
					}
				}
			}
			assertTrue("the page looks blank (${colours.size} colours)", colours.size > 3)

			val out = File(context.cacheDir, "scene-page-preview.jpg")
			out.writeBytes(jpeg)
			assertTrue("the sample image is empty", out.length() > 1_000)
		}
	}
}
