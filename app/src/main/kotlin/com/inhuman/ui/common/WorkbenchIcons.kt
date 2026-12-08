package com.inhuman.ui.common

import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.Chat
import com.inhuman.core.design.workbenchComposition
import com.inhuman.ui.common.WorkbenchIcon
import com.inhuman.ui.common.benchIcon
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DataObject
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.TheaterComedy
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.Chat
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp
import com.inhuman.core.design.LocalWorkbenchComposition
import com.inhuman.core.design.WorkbenchComposition
import com.inhuman.core.design.WorkbenchSkin

/**
 * The icons a world draws, by a name the app owns.
 *
 * A skin used to be colour, corners, rhythm and a reading face; the icons stayed
 * the stock Material set, so every world kept the same pictograms and half of
 * "this is a different app" was lost. A world now supplies its own icon set:
 * same names, same meanings, different drawing. Behaviour is unchanged -- an
 * icon is a picture of a callback, never the callback.
 *
 * The set is deliberately *incomplete by name*: a world only overrides what it
 * has drawn, and [withOverrides] keeps the stock Material vector for every
 * other slot. Migration is therefore safe to land screen by screen, and a test
 * pins which slots each world still borrows.
 */
enum class WorkbenchIcon {
	Back,
	Search,
	More,
	Add,
	Settings,
	Folder,
	FolderOpen,
	Person,
	Attach,
	Send,
	Stop,
	Mic,
	Copy,
	Retry,
	Photo,
	Volume,
	Close,
	Book,
	Workshop,
	Archive,
	Wire,
	Rewind,
	ChevronDown,
	ChevronUp,
	ChevronRight,
	ChevronLeft,
	Play,
	Pause,
	Delete,
	Check,
	Edit,
	Pin,
	Camera,
	Chat,
	Code,
	Description,
	Download,
	Upload,
	Lock,
	Unlock,
	Warning,
	Key,
	History,
	List,
	Label,
	;
}

/**
 * One world's vectors, keyed by [WorkbenchIcon].
 *
 * [Immutable] because the map is built once per world and the vectors are
 * stateless data; a composition-local read then costs nothing per frame.
 */
@Immutable
class WorkbenchIconSet(private val icons: Map<WorkbenchIcon, ImageVector>) {

	operator fun get(icon: WorkbenchIcon): ImageVector = icons.getValue(icon)

	/** True when this world draws the icon itself instead of borrowing stock. */
	fun own(icon: WorkbenchIcon): Boolean = icons.containsKey(icon)

	/** This set with [overrides] applied; every other slot keeps its vector. */
	fun withOverrides(overrides: Map<WorkbenchIcon, ImageVector>): WorkbenchIconSet =
		WorkbenchIconSet(icons + overrides)

	fun names(): Set<WorkbenchIcon> = icons.keys
}

/**
 * The untouched install's icons: the stock Material vectors the app has always
 * used. This set is the default value of [LocalWorkbenchIcons], so a forgotten
 * provider reproduces today's look instead of a half-drawn world.
 */
val StockWorkbenchIcons: WorkbenchIconSet = WorkbenchIconSet(
	mapOf(
		WorkbenchIcon.Back to Icons.AutoMirrored.Filled.ArrowBack,
		WorkbenchIcon.Search to Icons.Outlined.Search,
		WorkbenchIcon.More to Icons.Filled.MoreVert,
		WorkbenchIcon.Add to Icons.Filled.Add,
		WorkbenchIcon.Settings to Icons.Outlined.Settings,
		WorkbenchIcon.Folder to Icons.Outlined.Folder,
		WorkbenchIcon.Person to Icons.Outlined.Person,
		WorkbenchIcon.Attach to Icons.Outlined.Image,
		WorkbenchIcon.Send to Icons.Filled.ArrowUpward,
		WorkbenchIcon.Stop to Icons.Filled.Stop,
		WorkbenchIcon.Mic to Icons.Filled.Mic,
		WorkbenchIcon.Copy to Icons.Outlined.ContentCopy,
		WorkbenchIcon.Retry to Icons.AutoMirrored.Outlined.Undo,
		WorkbenchIcon.Photo to Icons.Outlined.Image,
		WorkbenchIcon.Volume to Icons.AutoMirrored.Outlined.VolumeUp,
		WorkbenchIcon.Close to Icons.Filled.Close,
		WorkbenchIcon.Book to Icons.Outlined.AutoStories,
		WorkbenchIcon.Workshop to Icons.Outlined.TheaterComedy,
		WorkbenchIcon.Archive to Icons.Outlined.Archive,
		WorkbenchIcon.Wire to Icons.Outlined.DataObject,
		WorkbenchIcon.Rewind to Icons.AutoMirrored.Outlined.Undo,
		WorkbenchIcon.ChevronDown to Icons.Filled.KeyboardArrowDown,
		WorkbenchIcon.ChevronUp to Icons.Filled.KeyboardArrowUp,
		WorkbenchIcon.FolderOpen to Icons.Outlined.FolderOpen,
		WorkbenchIcon.ChevronRight to Icons.AutoMirrored.Filled.KeyboardArrowRight,
		WorkbenchIcon.ChevronLeft to Icons.AutoMirrored.Filled.KeyboardArrowLeft,
		WorkbenchIcon.Play to Icons.Filled.PlayArrow,
		WorkbenchIcon.Pause to Icons.Filled.Pause,
		WorkbenchIcon.Delete to Icons.Outlined.Delete,
		WorkbenchIcon.Check to Icons.Filled.Check,
		WorkbenchIcon.Edit to Icons.Outlined.Edit,
		WorkbenchIcon.Pin to Icons.Outlined.PushPin,
		WorkbenchIcon.Camera to Icons.Outlined.PhotoCamera,
		WorkbenchIcon.Chat to Icons.AutoMirrored.Outlined.Chat,
		WorkbenchIcon.Code to Icons.Outlined.Code,
		WorkbenchIcon.Description to Icons.Outlined.Description,
		WorkbenchIcon.Download to Icons.Filled.Download,
		WorkbenchIcon.Upload to Icons.Filled.Upload,
		WorkbenchIcon.Lock to Icons.Filled.Lock,
		WorkbenchIcon.Unlock to Icons.Outlined.LockOpen,
		WorkbenchIcon.Warning to Icons.Filled.Warning,
		WorkbenchIcon.Key to Icons.Outlined.Key,
		WorkbenchIcon.History to Icons.Outlined.History,
		WorkbenchIcon.List to Icons.AutoMirrored.Outlined.List,
		WorkbenchIcon.Label to Icons.AutoMirrored.Outlined.Label,
	),
)

// ---------------------------------------------------------------------------
// Page world: engraved line icons.
//
// Hairline strokes, butt caps, miter joins, no fills except the deliberate
// solid marks (the "more" dots, the slider knobs). The grid is 24dp like the
// rest, but the drawing stays on quarters so the rules and the pictograms share
// one optical weight: on a page, an icon is a small rule.
// ---------------------------------------------------------------------------

/** The page world's icon grid, published so the drawing and its test agree. */
const val PageIconWidthDp = 24f

/** The page world's single engraved stroke weight. */
const val PageIconStrokeWidth = 1.15f

/** The console world's grid and weight: smaller and harder than a page mark. */
const val ConsoleIconWidthDp = 22f
const val ConsoleIconStrokeWidth = 1.35f

private fun engravedVector(name: String, prefix: String, grid: Float): ImageVector.Builder = ImageVector.Builder(
	name = "$prefix.$name",
	defaultWidth = grid.dp,
	defaultHeight = grid.dp,
	viewportWidth = grid,
	viewportHeight = grid,
)

private fun ImageVector.Builder.stroked(
	pathData: String,
	width: Float,
	cap: StrokeCap,
): ImageVector.Builder = apply {
	addPath(
		pathData = PathParser().parsePathString(pathData).toNodes(),
		stroke = SolidColor(Color.Black),
		strokeLineWidth = width,
		strokeLineCap = cap,
		strokeLineJoin = StrokeJoin.Miter,
	)
}

private fun ImageVector.Builder.filled(pathData: String): ImageVector.Builder = apply {
	addPath(
		pathData = PathParser().parsePathString(pathData).toNodes(),
		fill = SolidColor(Color.Black),
	)
}

/**
 * One engraved icon family, parameterised by grid, weight and cap.
 *
 * Page and Console draw the same pictograms at different weights: a page mark is
 * a rule (thin, butt-capped), a console mark is a tick (smaller grid, square
 * caps). One path table means an icon added for one world is drawn by the other
 * without a second set of coordinates.
 */
private fun engravedOverrides(
	prefix: String,
	grid: Float,
	strokeWidth: Float,
	cap: StrokeCap,
): Map<WorkbenchIcon, ImageVector> {
	// Local shadows over the generic builders, so the path table below reads the
	// same as it did for the page-only set.
	fun pageVector(name: String): ImageVector.Builder = engravedVector(name, prefix, grid)
	fun pageIcon(name: String, stroke: String, fill: String? = null): ImageVector =
		pageVector(name)
			.stroked(stroke, strokeWidth, cap)
			.let { if (fill != null) it.filled(fill) else it }
			.build()

	return mapOf(
	// A long rule with a thin head, not a chevron: the world's arrows are drawn
	// like the arrows a printed index would use.
	WorkbenchIcon.Back to pageIcon(
		"back",
		"M20 12H4M10.5 5.5L4 12l6.5 6.5",
	),
	WorkbenchIcon.Search to pageIcon(
		"search",
		"M4 10a6 6 0 1 1 12 0a6 6 0 1 1-12 0M14.6 14.6L20 20",
	),
	WorkbenchIcon.More to pageVector("more")
		.filled("M5 11h2v2H5zM11 11h2v2h-2zM17 11h2v2h-2z")
		.build(),
	WorkbenchIcon.Add to pageIcon("add", "M12 4.5v15M4.5 12h15"),
	WorkbenchIcon.Settings to pageIcon(
		"settings",
		"M4 7h16M4 12h16M4 17h16",
		"M7.8 5.8h2.4v2.4H7.8zM13.8 10.8h2.4v2.4h-2.4zM9.8 15.8h2.4v2.4H9.8z",
	),
	WorkbenchIcon.Folder to pageIcon("folder", "M4 8h6l2 2h8v10H4z"),
	WorkbenchIcon.Person to pageIcon(
		"person",
		"M12 11.2a3.2 3.2 0 1 0 0-6.4a3.2 3.2 0 1 0 0 6.4M6 20c0-3.3 2.7-6 6-6s6 2.7 6 6",
	),
	WorkbenchIcon.Attach to pageIcon(
		"attach",
		"M16.5 10.5l-6 6a3.2 3.2 0 0 1-4.5-4.5l7.5-7.5a2.2 2.2 0 0 1 3.1 3.1l-7.4 7.4a1.2 1.2 0 0 1-1.7-1.7l6.4-6.4",
	),
	WorkbenchIcon.Send to pageIcon("send", "M4 12h15M13 5l7 7-7 7"),
	WorkbenchIcon.Stop to pageIcon("stop", "M6.5 6.5h11v11h-11z"),
	WorkbenchIcon.Mic to pageIcon("mic", "M9.5 4h5v11h-5zM6.5 11.5a5.5 5.5 0 0 0 11 0M12 17v3"),
	WorkbenchIcon.Copy to pageIcon("copy", "M9 9h10v10H9zM6 15.5V6h9.5"),
	WorkbenchIcon.Retry to pageIcon("retry", "M19 12a7 7 0 1 0-2.4 5.3M19 5.5V11h-5.5"),
	WorkbenchIcon.Photo to pageIcon(
		"photo",
		"M4.5 4.5h15v15h-15zM9.5 9.5a1.4 1.4 0 1 0 0-2.8a1.4 1.4 0 1 0 0 2.8M4.5 17l5.5-5 3 3 2.5-2.5 4 4",
	),
	WorkbenchIcon.Volume to pageIcon("volume", "M4 10h4l5-4v12l-5-4H4zM16 9a4 4 0 0 1 0 6M18.5 6.5a7.5 7.5 0 0 1 0 11"),
	WorkbenchIcon.Close to pageIcon("close", "M6.5 6.5l11 11M17.5 6.5l-11 11"),
	WorkbenchIcon.Book to pageIcon(
		"book",
		"M12 6.5c-2-1.6-5-1.8-8-1v12c3-.8 6-.6 8 1c2-1.6 5-1.8 8-1v-12c-3-.8-6-.6-8 1zM12 6.5v12",
	),
	WorkbenchIcon.Workshop to pageIcon(
		"workshop",
		"M4 4h7v7H4zM13 4h7v7h-7zM4 13h7v7H4zM13 13h7v7h-7z",
	),
	WorkbenchIcon.Archive to pageIcon(
		"archive",
		"M4 6h16v4H4zM5 10h14v10H5zM9.5 13.5h5",
	),
	WorkbenchIcon.Wire to pageIcon("wire", "M9 6l-5 6 5 6M15 6l5 6-5 6"),
	WorkbenchIcon.Rewind to pageIcon("rewind", "M5 12a7 7 0 1 0 2.4-5.3M5 5.5V11h5.5"),
	WorkbenchIcon.ChevronDown to pageIcon("chevron-down", "M6 9l6 6 6-6"),
	WorkbenchIcon.ChevronUp to pageIcon("chevron-up", "M6 15l6-6 6 6"),
	WorkbenchIcon.FolderOpen to pageIcon("folder-open", "M4 8h6l2 2h8v10H4zM4 8V6h6l2 2"),
	WorkbenchIcon.ChevronRight to pageIcon("chevron-right", "M9 6l6 6-6 6"),
	WorkbenchIcon.ChevronLeft to pageIcon("chevron-left", "M15 6l-6 6 6 6"),
	WorkbenchIcon.Play to pageIcon("play", "M8 5l11 7-11 7z"),
	WorkbenchIcon.Pause to pageIcon("pause", "M9 5v14M15 5v14"),
	WorkbenchIcon.Delete to pageIcon("delete", "M5 7h14M9 7V4.5h6V7M7 7l1 12.5h8L17 7"),
	WorkbenchIcon.Check to pageIcon("check", "M4.5 12.5l5 5 10-11"),
	WorkbenchIcon.Edit to pageIcon("edit", "M4 20h4L19.5 8.5l-4-4L4 16z"),
	WorkbenchIcon.Pin to pageIcon("pin", "M12 3v6M8.5 9h7l-1.5 5h-4zM12 14v7"),
	WorkbenchIcon.Camera to pageIcon("camera", "M4 7h4l2-2h4l2 2h4v12H4zM15 13a3 3 0 1 1-6 0a3 3 0 1 1 6 0"),
	WorkbenchIcon.Chat to pageIcon("chat", "M4 5h16v11H9l-5 4z"),
	WorkbenchIcon.Code to pageIcon("code", "M9 6l-5 6 5 6M15 6l5 6-5 6"),
	WorkbenchIcon.Description to pageIcon("description", "M6 3h8l4 4v14H6zM14 3v4h4M9 12h6M9 15h6M9 18h4"),
	WorkbenchIcon.Download to pageIcon("download", "M12 4v11M7 10l5 5 5-5M5 20h14"),
	WorkbenchIcon.Upload to pageIcon("upload", "M12 16V5M7 10l5-5 5 5M5 20h14"),
	WorkbenchIcon.Lock to pageIcon("lock", "M6 10h12v10H6zM9 10V7a3 3 0 0 1 6 0v3"),
	WorkbenchIcon.Unlock to pageIcon("unlock", "M6 10h12v10H6zM9 10V7a3 3 0 0 1 6 0"),
	WorkbenchIcon.Warning to pageIcon("warning", "M12 4.5l8.5 15h-17zM12 10v4.5M12 17.5v.3"),
	WorkbenchIcon.Key to pageIcon("key", "M15.5 8.5a3.5 3.5 0 1 1-7 0a3.5 3.5 0 1 1 7 0M12.5 11l-7 7M7.5 16l2 2M5.5 18l1.5 1.5"),
	WorkbenchIcon.History to pageIcon("history", "M4 12a8 8 0 1 0 2.5-5.8M4 4v4.5h4.5M12 8v5l3 2"),
	WorkbenchIcon.List to pageIcon("list", "M8 6h12M8 12h12M8 18h12", "M4 5h2v2H4zM4 11h2v2H4zM4 17h2v2H4z"),
	WorkbenchIcon.Label to pageIcon("label", "M4 5h10l6 7-6 7H4z", "M7.5 11h2v2h-2z"),
	)
}

private val PageOverrides: Map<WorkbenchIcon, ImageVector> =
	engravedOverrides("page", PageIconWidthDp, PageIconStrokeWidth, StrokeCap.Butt)

private val ConsoleOverrides: Map<WorkbenchIcon, ImageVector> =
	engravedOverrides("console", ConsoleIconWidthDp, ConsoleIconStrokeWidth, StrokeCap.Square)

/** Every world's full set, keyed by the arrangement it draws in. */
private val PageWorkbenchIcons: WorkbenchIconSet = StockWorkbenchIcons.withOverrides(PageOverrides)
private val ConsoleWorkbenchIcons: WorkbenchIconSet = StockWorkbenchIcons.withOverrides(ConsoleOverrides)

/**
 * The icon set a world draws. A world with icons borrows stock vectors for the
 * slots it has not drawn yet: a half-migrated world looks consistent in weight
 * (the stock set is the app's own established voice) rather than broken.
 */
fun workbenchIconSet(skin: WorkbenchSkin): WorkbenchIconSet =
	when (workbenchComposition(skin)) {
		WorkbenchComposition.Page -> PageWorkbenchIcons
		WorkbenchComposition.Console -> ConsoleWorkbenchIcons
		WorkbenchComposition.Workbench -> StockWorkbenchIcons
	}

/** Supplied once at the root next to the skin; every icon reads this. */
val LocalWorkbenchIcons = staticCompositionLocalOf { StockWorkbenchIcons }
/**
 * The icon a world draws where a call site already has a Material vector.
 *
 * The workbench returns [fallback] itself, so the default world keeps the exact
 * glyph it always used; the page world returns its engraved drawing. This lets
 * a screen swap every stock icon without losing the original look.
 */
@Composable
fun benchIcon(icon: WorkbenchIcon, fallback: ImageVector): ImageVector =
	if (LocalWorkbenchComposition.current != WorkbenchComposition.Workbench) {
		LocalWorkbenchIcons.current[icon]
	} else {
		fallback
	}