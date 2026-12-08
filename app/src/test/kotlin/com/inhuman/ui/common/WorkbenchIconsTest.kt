package com.inhuman.ui.common

import com.inhuman.core.design.WorkbenchSkin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The icon language is data, so its contract is checkable on a plain JVM.
 *
 * Three things are pinned here:
 *
 * 1. Every world can draw every named icon: no call site can hit a missing
 *    entry at runtime.
 * 2. The default set is the untouched install's: the other three worlds keep
 *    exactly the stock Material vectors, so an install that never chose the
 *    Page world does not move by a pixel.
 * 3. The Page world really draws its own set: every core slot is overridden
 *    with a 24dp vector, so "a fourth skin that only recolours" cannot pass
 *    this file. A slot that still borrows stock must be listed explicitly in
 *    [stillBorrowed], which is the migration ledger the doc asks for.
 */
class WorkbenchIconsTest {

	/**
	 * Slots the Page world has not drawn yet and therefore borrows from the
	 * stock set. Empty today; a future icon added to the enum without a Page
	 * drawing must be listed here, which makes the debt visible in review.
	 */
	private val stillBorrowed: Set<WorkbenchIcon> = emptySet()

	@Test
	fun `the stock set draws every named icon`() {
		WorkbenchIcon.entries.forEach { icon ->
			assertNotNull("stock $icon", StockWorkbenchIcons[icon])
		}
		assertEquals(WorkbenchIcon.entries.toSet(), StockWorkbenchIcons.names())
	}

	@Test
	fun `the token-only worlds keep the untouched install's icons`() {
		listOf(WorkbenchSkin.Workbench, WorkbenchSkin.Manuscript).forEach { skin ->
			val set = workbenchIconSet(skin)
			WorkbenchIcon.entries.forEach { icon ->
				assertSame("$skin $icon", StockWorkbenchIcons[icon], set[icon])
			}
		}
	}

	@Test
	fun `the console world draws its own icon language`() {
		val console = workbenchIconSet(WorkbenchSkin.Instrument)
		val page = workbenchIconSet(WorkbenchSkin.Page)

		// Every slot is drawn: no console screen falls back to a stock glyph.
		WorkbenchIcon.entries.forEach { icon ->
			assertNotSame("console $icon", StockWorkbenchIcons[icon], console[icon])
			// A console mark is a tick, not a page rule: same pictogram,
			// different grid and weight, so the two worlds cannot be mistaken.
			assertNotSame("console $icon vs page", page[icon], console[icon])
		}

		assertEquals(22f, ConsoleIconWidthDp)
		assertEquals(1.35f, ConsoleIconStrokeWidth)
	}

	@Test
	fun `the page world draws its own icon language`() {
		val page = workbenchIconSet(WorkbenchSkin.Page)
		val missing = WorkbenchIcon.entries.filterNot { page.own(it) }
		assertEquals("slots still borrowing stock", stillBorrowed, missing.toSet())

		// The drawing is a different picture for every core slot, not a tint.
		WorkbenchIcon.entries.forEach { icon ->
			assertNotSame("page $icon", StockWorkbenchIcons[icon], page[icon])
		}

		// An engraved icon is drawn on the app's 24dp grid with one hairline
		// weight; the weight is a published constant so the drawing code and
		// this contract cannot drift apart.
		assertEquals(24f, PageIconWidthDp)
		assertEquals(1.15f, PageIconStrokeWidth, 0.0001f)
		val back = page[WorkbenchIcon.Back]
		assertEquals(24f, back.defaultWidth.value)
		assertEquals(24f, back.defaultHeight.value)
		assertEquals(24f, back.viewportWidth)
		assertEquals(24f, back.viewportHeight)
	}
}
