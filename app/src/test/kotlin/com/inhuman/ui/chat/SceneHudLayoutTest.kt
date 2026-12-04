package com.inhuman.ui.chat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The status strip's one-row/stacked boundary.
 *
 * At 1.5x the fixed cast and door slots left the pins so little width that the
 * last value was clipped mid-number. The threshold is pinned here so a later
 * font tweak cannot silently reintroduce that clipping.
 */
class SceneHudLayoutTest {
    @Test
    fun stacksOnlyPastTheComfortableFontScale() {
        assertFalse(sceneHudStacks(0.85f))
        assertFalse(sceneHudStacks(1.0f))
        assertFalse(sceneHudStacks(1.2f))
        assertTrue(sceneHudStacks(1.25f))
        assertTrue(sceneHudStacks(1.5f))
        assertTrue(sceneHudStacks(2.0f))
    }
}
