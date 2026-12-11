package com.inhuman.ui.page

import androidx.compose.foundation.layout.BoxWithConstraints
import com.inhuman.core.design.LocalWorkbenchCorners
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxSize
import android.view.WindowInsetsController
import androidx.compose.ui.platform.LocalView
import androidx.compose.runtime.remember
import androidx.compose.runtime.DisposableEffect
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.Modifier
import com.inhuman.core.common.diag.Diag
import com.inhuman.ui.common.ConsoleBracket
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import com.inhuman.R
import com.inhuman.core.design.LocalWorkbenchComposition
import com.inhuman.core.design.LocalWorkbenchSkin
import com.inhuman.core.design.WorkbenchComposition
import com.inhuman.core.design.workbenchHairline
import com.inhuman.ui.common.LocalWorkbenchIcons
import com.inhuman.ui.common.WorkbenchIcon

/**
 * The instrument bench's arrangement: a status bar, log rows and a prompt line.
 *
 * Where the page draws a masthead and rules a reading column, the console draws
 * the same content as machine output: a compact status line, uppercase channel
 * labels, bracketed actions and one hard rule per block. The transcript stays
 * the transcript -- same callbacks, same state -- only its furniture changes.
 */

/** The console's single rule: one hairline at the instrument's rule strength. */
@Composable
fun ConsoleRule(modifier: Modifier = Modifier) {
	Spacer(
		modifier
			.fillMaxWidth()
			.height(1.dp)
			.background(
				workbenchHairline(LocalWorkbenchSkin.current, MaterialTheme.colorScheme.outline),
			),
	)
}

/** A channel label: uppercase, tracked, bracketed, monospace. */
@Composable
fun ConsoleLabel(
	text: String,
	modifier: Modifier = Modifier,
	accent: Boolean = false,
) {
	val ink = if (accent) {
		MaterialTheme.colorScheme.primary
	} else {
		MaterialTheme.colorScheme.onSurfaceVariant
	}
	Text(
		text = "[ $text ]",
		modifier = modifier,
		// A channel tag carries a faint phosphor glow, the way a lit label on a
		// CRT bleeds a few pixels past its glyphs.
		style = MaterialTheme.typography.labelSmall.copy(
			shadow = androidx.compose.ui.graphics.Shadow(color = ink.copy(alpha = 0.6f), blurRadius = 8f),
		),
		color = ink,
		maxLines = 1,
	)
}

@Composable
private fun ConsoleTextAction(icon: WorkbenchIcon, label: String, onClick: () -> Unit) {
	TextButton(onClick = onClick) {
		Icon(
			imageVector = LocalWorkbenchIcons.current[icon],
			contentDescription = null,
			tint = MaterialTheme.colorScheme.onSurfaceVariant,
			modifier = Modifier.size(14.dp),
		)
		Spacer(Modifier.width(4.dp))
		Text(
			text = label,
			style = MaterialTheme.typography.labelSmall,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
		)
	}
}

/**
 * The home status bar: identity, channel count, actions, then the hard rule.
 *
 * The page puts its identity in a masthead; the console puts it in a header line
 * with everything else the bar can reach, because a bench is read top-down.
 */
@Composable
fun ConsoleHomeHeader(
	wide: Boolean,
	showCreate: Boolean,
	compactActions: Boolean,
	onOpenWorkspaces: () -> Unit,
	onOpenAgents: () -> Unit,
	onOpenSettings: () -> Unit,
	onCreate: () -> Unit,
) {
	val gutter = if (wide) 24.dp else 16.dp
	Column(modifier = Modifier.statusBarsPadding()) {
		Row(
			modifier = Modifier
				.fillMaxWidth()
				.padding(horizontal = gutter, vertical = 10.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			Text(
				text = "INHUMAN",
				style = MaterialTheme.typography.titleMedium,
				color = MaterialTheme.colorScheme.onBackground,
			)
			Text(
				text = " // SESSION LOG",
				style = MaterialTheme.typography.labelSmall,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
			)
			Spacer(Modifier.weight(1f))
			if (showCreate) {
				TextButton(onClick = onCreate) {
					Text(
						text = "+ NEW",
						style = MaterialTheme.typography.labelSmall,
						color = MaterialTheme.colorScheme.primary,
					)
				}
			}
		}
		ConsoleRule()
		Row(
			modifier = Modifier
				.fillMaxWidth()
				.padding(horizontal = gutter - 8.dp, vertical = 2.dp),
			verticalAlignment = Alignment.CenterVertically,
			horizontalArrangement = Arrangement.spacedBy(2.dp),
		) {
			// Same destinations as the page's service line, as bracketed bench
			// actions. A compact header folds them into the same short row; the
			// labels are small enough that nothing overflows a phone width.
			ConsoleTextAction(WorkbenchIcon.Folder, stringResource(R.string.workspaces_title), onOpenWorkspaces)
			ConsoleTextAction(WorkbenchIcon.Person, stringResource(R.string.common_assistants), onOpenAgents)
			ConsoleTextAction(WorkbenchIcon.Settings, stringResource(R.string.common_settings), onOpenSettings)

		}
		ConsoleRule()
	}
}

@Composable
private fun ConsoleIconAction(
	icon: WorkbenchIcon,
	description: String,
	enabled: Boolean = true,
	onClick: () -> Unit,
) {
	IconButton(onClick = onClick, enabled = enabled) {
		Icon(
			imageVector = LocalWorkbenchIcons.current[icon],
			contentDescription = description,
			tint = MaterialTheme.colorScheme.onSurfaceVariant,
			modifier = Modifier.size(18.dp),
		)
	}
}

/**
 * The channel header: `CH / <title>`, the model line, then the hard rule.
 *
 * The title stays tappable for the model controls, the same gesture as the page
 * and the workbench; the console just names the row like a channel readout.
 */
@Composable
fun ConsoleChatHeader(
	title: String,
	byline: String,
	changeModelLabel: String,
	onTitleClick: () -> Unit,
	searchOpen: Boolean,
	onBack: () -> Unit,
	onToggleSearch: () -> Unit,
	onOpenFiles: () -> Unit,
	onNewConversation: () -> Unit,
	newConversationEnabled: Boolean,
	onOpenMenu: () -> Unit,
	compactActions: Boolean,
	/** `6/7`, drawn as a channel readout in the header instead of a strip. */
	turnLabel: String? = null,
	onTurnClick: (() -> Unit)? = null,
) {
	Column(
		modifier = Modifier
			.statusBarsPadding()
			.background(MaterialTheme.colorScheme.background),
	) {
		// The screen's top edge: a terminal names itself before it says anything.
		Row(
			modifier = Modifier
				.fillMaxWidth()
				.padding(horizontal = 12.dp, vertical = 2.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			Text(
				text = "TTY0",
				style = MaterialTheme.typography.labelSmall,
				color = consolePalette().prompt,
			)
			Spacer(Modifier.weight(1f))
			Text(
				text = "[ CONNECTED ]",
				style = MaterialTheme.typography.labelSmall,
				color = consolePalette().dim,
			)
		}
		ConsoleRule()
		Row(
			modifier = Modifier
				.fillMaxWidth()
				.padding(horizontal = 4.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			IconButton(onClick = onBack) {
				Icon(
					imageVector = LocalWorkbenchIcons.current[WorkbenchIcon.Back],
					contentDescription = stringResource(R.string.common_back),
					tint = MaterialTheme.colorScheme.onBackground,
					modifier = Modifier.size(18.dp),
				)
			}
			Text(
				text = "CH",
				style = MaterialTheme.typography.labelSmall,
				color = MaterialTheme.colorScheme.primary,
				modifier = Modifier.padding(end = 6.dp),
			)
			Text(
				text = title,
				style = MaterialTheme.typography.titleMedium,
				color = MaterialTheme.colorScheme.onBackground,
				maxLines = 1,
				overflow = TextOverflow.Ellipsis,
				modifier = Modifier
					.weight(1f)
					.clickable(onClickLabel = changeModelLabel, onClick = onTitleClick),
			)
			if (turnLabel != null && onTurnClick != null) {
				TextButton(onClick = onTurnClick) {
					Text(
						text = "[ $turnLabel ]",
						style = MaterialTheme.typography.labelSmall,
						color = MaterialTheme.colorScheme.onSurfaceVariant,
						maxLines = 1,
					)
				}
			}
			if (!compactActions) {
				ConsoleIconAction(
					icon = WorkbenchIcon.Search,
					description = stringResource(
						if (searchOpen) R.string.chat_search_close else R.string.chat_search,
					),
					onClick = onToggleSearch,
				)
			}
			ConsoleIconAction(
				icon = WorkbenchIcon.Folder,
				description = stringResource(R.string.files_title),
				onClick = onOpenFiles,
			)
			if (!compactActions) {
				ConsoleIconAction(
					icon = WorkbenchIcon.Add,
					description = stringResource(R.string.chat_new_conversation),
					enabled = newConversationEnabled,
					onClick = onNewConversation,
				)
			}
			ConsoleIconAction(
				icon = WorkbenchIcon.More,
				description = stringResource(R.string.chat_more),
				onClick = onOpenMenu,
			)
		}
		Row(
			modifier = Modifier
				.fillMaxWidth()
				.padding(start = 56.dp, end = 12.dp, bottom = 6.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			Text(
				text = byline,
				style = MaterialTheme.typography.labelSmall,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
				maxLines = 1,
				overflow = TextOverflow.Ellipsis,
			)
		}
		ConsoleRule()
	}
}

@Composable
fun ConsoleSettingsHeader(
	query: String,
	onQueryChange: (String) -> Unit,
	onBack: () -> Unit,
) {
	Column(modifier = Modifier.statusBarsPadding()) {
		Row(
			modifier = Modifier
				.fillMaxWidth()
				.padding(horizontal = 4.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			IconButton(onClick = onBack) {
				Icon(
					imageVector = LocalWorkbenchIcons.current[WorkbenchIcon.Back],
					contentDescription = stringResource(R.string.common_back),
					tint = MaterialTheme.colorScheme.onBackground,
					modifier = Modifier.size(18.dp),
				)
			}
			Text(
				text = "SETTINGS",
				style = MaterialTheme.typography.titleMedium,
				color = MaterialTheme.colorScheme.onBackground,
			)
			Spacer(Modifier.weight(1f))
			ConsoleLabel(text = "CONFIG")
		}
		ConsoleRule()
		ConsoleSearchLine(
			query = query,
			onQueryChange = onQueryChange,
			onClear = { onQueryChange("") },
			clearDescription = stringResource(R.string.settings_search_clear),
			placeholder = stringResource(R.string.settings_search_placeholder),
			modifier = Modifier.padding(horizontal = 16.dp),
		)
		ConsoleRule()
	}
}

/** The console's search line: a prompt caret, a monospace field, one rule. */
@Composable
fun ConsoleSearchLine(
	query: String,
	onQueryChange: (String) -> Unit,
	onClear: () -> Unit,
	clearDescription: String,
	placeholder: String,
	modifier: Modifier = Modifier,
) {
	Column(modifier) {
		Row(
			modifier = Modifier
				.fillMaxWidth()
				.padding(vertical = 8.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			Text(
				text = ">",
				style = MaterialTheme.typography.labelLarge,
				color = MaterialTheme.colorScheme.primary,
				modifier = Modifier.padding(end = 8.dp),
			)
			Box(modifier = Modifier.weight(1f)) {
				if (query.isEmpty()) {
					Text(
						text = placeholder,
						style = MaterialTheme.typography.bodyMedium,
						color = MaterialTheme.colorScheme.onSurfaceVariant,
					)
				}
				BasicTextField(
					value = query,
					onValueChange = onQueryChange,
					textStyle = MaterialTheme.typography.bodyMedium.copy(
						color = MaterialTheme.colorScheme.onSurface,
					),
					singleLine = true,
					modifier = Modifier.fillMaxWidth(),
				)
			}
			if (query.isNotEmpty()) {
				IconButton(onClick = onClear, modifier = Modifier.size(32.dp)) {
					Icon(
						imageVector = LocalWorkbenchIcons.current[WorkbenchIcon.Close],
						contentDescription = clearDescription,
						tint = MaterialTheme.colorScheme.onSurfaceVariant,
						modifier = Modifier.size(14.dp),
					)
				}
			}
		}
	}
}

/** `USR >` / `AI >`: the console names the channel instead of styling a bubble. */
@Composable
fun ConsoleSpeakerLabel(text: String, accent: Boolean, modifier: Modifier = Modifier) {
	Text(
		text = "$text >",
		modifier = modifier,
		style = MaterialTheme.typography.labelSmall,
		color = if (accent) {
			MaterialTheme.colorScheme.primary
		} else {
			MaterialTheme.colorScheme.onSurfaceVariant
		},
		maxLines = 1,
		overflow = TextOverflow.Ellipsis,
	)
}

/** True when the active world is the console rather than the printed page. */
val consoleWorld: Boolean
	@Composable get() = LocalWorkbenchComposition.current == WorkbenchComposition.Console
/** `HH:mm` for a stored row, or blank when the row has no timestamp. */
fun consoleTime(createdAt: Long): String {
	if (createdAt <= 0L) return ""
	return java.time.Instant.ofEpochMilli(createdAt)
		.atZone(java.time.ZoneId.systemDefault())
		.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
}

/**
 * The transcript's left gutter: `#001`, the time, and the channel tag.
 *
 * A log line starts with what produced it and when; the message body then reads
 * as output rather than as a bubble. The rule to the right is drawn by the row,
 * so the gutter and the body share one continuous edge.
 */
@Composable
fun ConsoleMessageGutter(
	index: Int,
	createdAt: Long,
	fromUser: Boolean,
	/** Narrow windows drop the time so the column does not eat the transcript. */
	compact: Boolean = false,
) {
	Column(
		modifier = Modifier
			.width(if (compact) 38.dp else 52.dp)
			.padding(top = 2.dp, end = if (compact) 6.dp else 8.dp),
		horizontalAlignment = Alignment.End,
	) {
		Text(
			text = "#%03d".format(index),
			style = MaterialTheme.typography.labelSmall,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
			maxLines = 1,
		)
		val time = consoleTime(createdAt)
		if (!compact && time.isNotEmpty()) {
			Text(
				text = time,
				style = MaterialTheme.typography.labelSmall,
				color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
				maxLines = 1,
			)
		}
		Text(
			text = if (fromUser) "USR" else "AI",
			style = MaterialTheme.typography.labelSmall,
			color = if (fromUser) {
				MaterialTheme.colorScheme.primary
			} else {
				MaterialTheme.colorScheme.onSurfaceVariant
			},
			maxLines = 1,
		)
	}
}

/**
 * An ASCII meter: the console's only way to show a proportion.
 *
 * Eight cells keep it narrow enough for the composer row, and an unknown value
 * is dots rather than zero -- "not measured" and "empty" must not look alike.
 */
fun consoleMeter(fraction: Float?, cells: Int = 8): String {
	if (fraction == null) return "[" + "·".repeat(cells) + "] --"
	val clamped = fraction.coerceIn(0f, 1f)
	val filled = (clamped * cells).toInt().coerceIn(0, cells)
	val percent = (clamped * 100).toInt()
	return "[" + "█".repeat(filled) + "░".repeat(cells - filled) + "] $percent%"
}

/** The composer's trailing readout in the console world; taps open the detail. */
@Composable
fun ConsoleMeter(
	fraction: Float?,
	onToggle: (() -> Unit)? = null,
	modifier: Modifier = Modifier,
) {
	Text(
		text = consoleMeter(fraction),
		style = MaterialTheme.typography.labelSmall,
		color = consolePalette().exec,
		modifier = modifier
			.then(if (onToggle != null) Modifier.clickable { onToggle() } else Modifier)
			.padding(vertical = 2.dp),
	)
}

/** The prompt line above the field: a real console line, not a caption. */
@Composable
fun ConsolePromptLine(
	running: Boolean,
	/**
	 * Whether the decorative block cursor should blink here.
	 *
	 * False while the text field has focus: the field draws its own caret, and
	 * two blinking cursors on two lines is not a terminal, it is a bug.
	 */
	showCursor: Boolean = true,
	modifier: Modifier = Modifier,
) {
	val transition = rememberInfiniteTransition(label = "prompt")
	val cursor by transition.animateFloat(
		initialValue = 1f,
		targetValue = 0f,
		animationSpec = infiniteRepeatable(
			animation = keyframes {
				durationMillis = 1100
				1f at 0
				1f at 520
				0f at 560
				0f at 1040
			},
		),
		label = "cursor",
	)
	Row(
		modifier = modifier.fillMaxWidth(),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Text(
			text = ">",
			style = MaterialTheme.typography.labelLarge,
			color = consolePalette().prompt,
		)
		Spacer(Modifier.width(6.dp))
		Text(
			text = if (running) "INPUT // RUNNING" else "INPUT // READY",
			style = MaterialTheme.typography.labelSmall,
			color = consolePalette().dim,
		)
		Spacer(Modifier.width(4.dp))
		if (showCursor) {
			Text(
				text = "▌",
				style = MaterialTheme.typography.labelSmall,
				color = consolePalette().prompt.copy(alpha = if (running) 0.35f else cursor),
			)
		}
	}
}

/** The bottom status row: mode, memory meter and the turn position, ASCII only. */
/** A list row's index column: `[01]`, or `>` on the row the user picked. */
@Composable
fun ConsoleRowIndex(
	index: Int,
	selected: Boolean = false,
	modifier: Modifier = Modifier,
) {
	Text(
		text = if (selected) ">" else "[" + (index + 1).toString().padStart(2, '0') + "]",
		modifier = modifier.width(34.dp),
		style = MaterialTheme.typography.labelSmall,
		color = if (selected) consolePalette().prompt else consolePalette().dim,
		fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
	)
}

/** A file-tree connector: `├─` for a row with siblings below it, `└─` for the last. */
@Composable
fun ConsoleTreePrefix(
	index: Int,
	total: Int,
	modifier: Modifier = Modifier,
) {
	Text(
		text = if (index == total - 1) "└─" else "├─",
		modifier = modifier.width(22.dp),
		style = MaterialTheme.typography.labelSmall,
		color = consolePalette().dim,
		fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
	)
}

/**
 * The screen layer: scanlines, a vignette and four corner brackets.
 *
 * Drawn over the content and never measured into it, so it takes no width from
 * the text. It is the difference between "an app with terminal colours" and
 * "a screen": without it the console composition is furniture, and with it the
 * panel reads as a monitor even on a still settings page.
 */
@Composable
fun ConsoleCrtOverlay(modifier: Modifier = Modifier) {
	val ground = MaterialTheme.colorScheme.background
	val signal = MaterialTheme.colorScheme.primary
	val cornerRadius = com.inhuman.ui.common.rememberDisplayCornerRadius()
	// The height of the system status bar, which is the one band at the top of the window that
	// never holds app text. Read from the framework rather than from Compose insets: `status_bars`
	// is not exposed the same way on every API level, and this number only decides where a
	// decorative arm goes.
	val statusBarBandPx = with(androidx.compose.ui.platform.LocalContext.current) {
		val id = resources.getIdentifier("status_bar_height", "dimen", "android")
		if (id > 0) resources.getDimensionPixelSize(id).toFloat() else 0f
	}
	// One line per radius, so a device's real number is in the log rather than inferred from
	// a screenshot: the brackets are the only chrome that has to know it.
	androidx.compose.runtime.LaunchedEffect(cornerRadius) {
		Diag.i("console", "display corner radius=${cornerRadius.value}dp")
	}
	androidx.compose.foundation.Canvas(modifier = modifier.fillMaxSize()) {
		// The display's own corner radius, which the brackets below have to clear. Read here
		// rather than guessed: a phone's corner is a few dp and a large pad's is in the
		// twenties, so one fixed inset cannot serve both.
		val displayRadius = cornerRadius.toPx()
		// No scanlines: a three-pixel grid over text read as a moire pattern on
		// the device, not as a CRT. The tube is suggested by the vignette and
		// the viewfinder brackets only, both of which sit at the edges and never
		// touch a glyph.
		drawRect(
			brush = androidx.compose.ui.graphics.Brush.radialGradient(
				colorStops = arrayOf(
					0.0f to androidx.compose.ui.graphics.Color.Transparent,
					0.66f to androidx.compose.ui.graphics.Color.Transparent,
					1.0f to ground.copy(alpha = 0.32f),
				),
				center = center,
				radius = size.maxDimension * 0.72f,
			),
		)
		// Corner brackets, the way a framing guide marks a viewfinder.
		//
		// Both numbers follow the hardware. A mark inside the display's corner radius is cut
		// by it -- the old fixed 9dp looked right on a phone and disappeared into the corner
		// of a large pad -- so the inset sits at least one radius in from both edges, which is
		// the distance at which the curve can no longer reach it. The corner itself is drawn
		// as an arc of that radius, so the bracket follows the glass instead of meeting it at
		// a right angle; with no curve reported (API < 31, or a rectangular screen) the sharp
		// L is exactly what it was.
		val radiusPx = cornerRadius.toPx()
		val inset = ConsoleBracket.inset(
			basePx = 9.dp.toPx(),
			radiusPx = radiusPx,
			marginPx = 4.dp.toPx(),
		)
		val arm = 20.dp.toPx()
		val stroke = 1.5.dp.toPx()
		val arc = ConsoleBracket.arc(radiusPx = radiusPx, armPx = arm, minPx = 3.dp.toPx())
		val mark = signal.copy(alpha = 0.55f)

		fun bracket(sx: Float, sy: Float) {
			val cx = if (sx > 0f) size.width - inset else inset
			val cy = if (sy > 0f) size.height - inset else inset
			val dx = -sx
			val dy = -sy
			if (arc <= 0f) {
				drawLine(mark, Offset(cx, cy + dy * arm), Offset(cx, cy), stroke)
				drawLine(mark, Offset(cx, cy), Offset(cx + dx * arm, cy), stroke)
			} else {
				// Straight arms first, then the quarter arc between them: the arm lengths stay
				// the same, so a curved bracket reads as the same mark, not a shorter one.
				drawLine(mark, Offset(cx, cy + dy * arm), Offset(cx, cy + dy * arc), stroke)
				drawLine(mark, Offset(cx + dx * arm, cy), Offset(cx + dx * arc, cy), stroke)
				val path = Path().apply {
					moveTo(cx, cy + dy * arc)
					quadraticBezierTo(cx + dx * arc, cy + dy * arc, cx + dx * arc, cy)
				}
				drawPath(path, mark, style = Stroke(width = stroke))
			}
		}

		bracket(-1f, -1f)
		bracket(1f, -1f)
		bracket(-1f, 1f)
		bracket(1f, 1f)
	}
}

/**
 * The app's loading indicator, drawn two ways: Material's spinner in the
 * workbench and page worlds, the ASCII frames on a console screen.
 */
@Composable
fun BenchProgress(
	modifier: Modifier = Modifier,
	strokeWidth: androidx.compose.ui.unit.Dp = 2.dp,
	color: Color = MaterialTheme.colorScheme.primary,
) {
	if (LocalWorkbenchComposition.current == WorkbenchComposition.Console) {
		ConsoleSpinner(modifier = modifier)
		return
	}
	androidx.compose.material3.CircularProgressIndicator(
		modifier = modifier,
		strokeWidth = strokeWidth,
		color = color,
	)
}

/** A channel tag for banners and one-off rows outside the transcript header. */
@Composable
fun ConsoleTag(
	text: String,
	modifier: Modifier = Modifier,
	accent: Boolean = false,
) {
	Text(
		text = "[ $text ]",
		modifier = modifier,
		style = MaterialTheme.typography.labelSmall,
		color = if (accent) consolePalette().prompt else consolePalette().dim,
		fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
	)
}

/**
 * The console's loading state: four ASCII frames, not a Material spinner.
 *
 * Static pages are allowed to be a little alive; a rotating `| / - \` is the
 * one animation a terminal actually has.
 */
@Composable
fun ConsoleSpinner(
	label: String? = null,
	modifier: Modifier = Modifier,
) {
	val frames = listOf("|", "/", "-", "\\")
	val transition = rememberInfiniteTransition(label = "console-spinner")
	val frame by transition.animateFloat(
		initialValue = 0f,
		targetValue = 4f,
		animationSpec = infiniteRepeatable(
			animation = keyframes {
				durationMillis = 800
				0f at 0
				4f at 800
			},
		),
		label = "console-spinner-frame",
	)
	Row(
		modifier = modifier,
		verticalAlignment = Alignment.CenterVertically,
		horizontalArrangement = Arrangement.spacedBy(8.dp),
	) {
		Text(
			text = "[" + frames[frame.toInt().coerceIn(0, frames.lastIndex)] + "]",
			style = MaterialTheme.typography.labelSmall,
			color = consolePalette().prompt,
			fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
		)
		label?.let {
			Text(
				text = it,
				style = MaterialTheme.typography.labelSmall,
				color = consolePalette().dim,
				fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
			)
		}
	}
}

/** The console's floating action: a square `[ + ]`, not a Material pill. */
@Composable
fun ConsoleFab(
	onClick: () -> Unit,
	modifier: Modifier = Modifier,
	contentDescription: String? = null,
) {
	Box(
		modifier = modifier
			.size(56.dp)
			.background(consolePalette().background ?: MaterialTheme.colorScheme.background)
			.border(1.dp, consolePalette().prompt, RoundedCornerShape(LocalWorkbenchCorners.current.control))
			.clickable(onClick = onClick)
			.semantics { this.contentDescription = contentDescription ?: "[+]" },
		contentAlignment = Alignment.Center,
	) {
		Text(
			text = "[+]",
			style = MaterialTheme.typography.titleLarge,
			color = consolePalette().prompt,
			fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
		)
	}
}

/**
 * A read-only side readout for wide windows: `┌─ TITLE ─` over `│ key :: value`.
 *
 * Drawn only when the window has width to spare, so it never takes a column
 * from the content it sits beside.
 */
@Composable
fun ConsoleSidePanel(
	title: String,
	lines: List<String>,
	modifier: Modifier = Modifier,
) {
	Column(
		modifier = modifier.padding(horizontal = 12.dp, vertical = 8.dp),
		verticalArrangement = Arrangement.spacedBy(3.dp),
	) {
		Row(
			modifier = Modifier.fillMaxWidth(),
			verticalAlignment = Alignment.CenterVertically,
		) {
			Text(
				text = "┌─ $title ",
				style = MaterialTheme.typography.labelSmall,
				color = consolePalette().prompt,
				fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
			)
			Box(
				modifier = Modifier
					.weight(1f)
					.height(1.dp)
					.background(MaterialTheme.colorScheme.outlineVariant),
			)
		}
		lines.forEach { line ->
			Text(
				text = "│ $line",
				style = MaterialTheme.typography.labelSmall,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
				fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
			)
		}
		Text(
			text = "└─",
			style = MaterialTheme.typography.labelSmall,
			color = MaterialTheme.colorScheme.outline,
			fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
		)
	}
}

/**
 * A status readout in the window's spare margin, when there is one.
 *
 * The content columns are capped (`ReadableMeasure`, 760dp) and centred, so on
 * a tablet the right margin is real estate nothing else uses. This rail is
 * drawn there and only there: a narrowing window removes it instead of letting
 * it take a column from the content.
 */
@Composable
fun ConsoleSideRail(
	title: String,
	lines: List<String>,
	minWindowWidth: androidx.compose.ui.unit.Dp = 1_000.dp,
	asideWidth: androidx.compose.ui.unit.Dp = 260.dp,
) {
	if (LocalWorkbenchComposition.current != WorkbenchComposition.Console) return
	androidx.compose.foundation.layout.BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
		val spare = this.maxWidth - 900.dp
		if (spare < asideWidth) return@BoxWithConstraints
		Column(
			modifier = Modifier
				.align(Alignment.CenterEnd)
				.width(asideWidth)
				.padding(end = 8.dp),
		) {
			ConsoleSidePanel(title = title, lines = lines)
		}
	}
}

/** The home list ends with a status line, not with a floating last row. */
@Composable
fun ConsoleHomeStatus(count: Int, modifier: Modifier = Modifier) {
	Row(
		modifier = modifier
			.fillMaxWidth()
			.padding(horizontal = 12.dp, vertical = 8.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Text(
			text = "-- SESSIONS " + count.toString().padStart(2, '0') + " --",
			style = MaterialTheme.typography.labelSmall,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
		)
		Spacer(Modifier.width(8.dp))
		Box(
			modifier = Modifier
				.weight(1f)
				.height(1.dp)
				.background(MaterialTheme.colorScheme.outlineVariant),
		)
		Spacer(Modifier.width(8.dp))
		Text(
			text = "[ END ]",
			style = MaterialTheme.typography.labelSmall,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
		)
	}
}

@Composable
fun ConsoleStatusLine(
	turnPosition: Pair<Int, Int>?,
	running: Boolean,
	fraction: Float?,
	modifier: Modifier = Modifier,
) {
	Row(
		modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Text(
			text = if (running) "-- RUNNING --" else "-- INSERT --",
			style = MaterialTheme.typography.labelSmall,
			color = if (running) consolePalette().exec else consolePalette().prompt,
		)
		Spacer(Modifier.weight(1f))
		ConsoleMeter(fraction = fraction)
		if (turnPosition != null) {
			Spacer(Modifier.width(10.dp))
			Text(
				text = "${turnPosition.first}/${turnPosition.second}",
				style = MaterialTheme.typography.labelSmall,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
			)
		}
	}
}

/**
 * One terminal palette: a whole screen, not only its inks.
 *
 * A terminal theme is its ground and its text as much as its prompt: switching
 * Solaris must turn the panel teal, not recolour one word. The role inks stay
 * here because they are what the console world draws with; the ground fields
 * are null for Terminal, which inherits the checked skin colours, so the
 * instrument look and its verify-skins ground sample never move by default.
 */
data class ConsolePalette(
	val prompt: Color,
	val user: Color,
	val bot: Color,
	val exec: Color,
	val fail: Color,
	val dim: Color,
	val background: Color? = null,
	val surface: Color? = null,
	val raised: Color? = null,
	val text: Color? = null,
	val muted: Color? = null,
	val outline: Color? = null,
) {
	/** Light grounds also want dark system bar icons; see [ConsoleSchemeTheme]. */
	val isLight: Boolean get() = background?.let { relativeLuminance(it) > 0.45 } ?: false
}

/** WCAG relative luminance, shared by the light/dark split and the contrast test. */
fun relativeLuminance(color: Color): Double {
	fun channel(value: Float): Double {
		val v = value.toDouble()
		return if (v <= 0.03928) v / 12.92 else Math.pow((v + 0.055) / 1.055, 2.4)
	}
	return 0.2126 * channel(color.red) + 0.7152 * channel(color.green) + 0.0722 * channel(color.blue)
}

/** WCAG contrast ratio, between 1 and 21. */
fun contrastRatio(a: Color, b: Color): Double {
	val la = relativeLuminance(a)
	val lb = relativeLuminance(b)
	return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
}

/**
 * The console themes, named after the terminals people know.
 *
 * Terminal is the instrument skin itself: the role inks brighten the chrome and
 * the ground stays whatever the skin and light/dark rows provide. Every other
 * entry carries a full ground, surface, text and rule set, so choosing it turns
 * the whole screen -- not only the prompt -- into that terminal. The light
 * entries exist because a dark ground is not the only terminal anybody used.
 */
enum class ConsoleScheme(val palette: ConsolePalette) {
	Terminal(
		ConsolePalette(
			prompt = Color(0xFF43D17C),
			user = Color(0xFF5FD7FF),
			bot = Color(0xFF9AE685),
			exec = Color(0xFFE5C07B),
			fail = Color(0xFFE06C75),
			dim = Color(0xFF9FB2BF),
		),
	),
	Phosphor(
		ConsolePalette(
			prompt = Color(0xFF4AFF7A),
			user = Color(0xFF6CFF9A),
			bot = Color(0xFF8CFFB0),
			exec = Color(0xFF6CFF8A),
			fail = Color(0xFFFF6B6B),
			dim = Color(0xFF5C9E6E),
			background = Color(0xFF041008),
			surface = Color(0xFF08160C),
			raised = Color(0xFF0C1F12),
			text = Color(0xFFCBFFD6),
			muted = Color(0xFF7FC491),
			outline = Color(0xFF1E4A2C),
		),
	),
	Amber(
		ConsolePalette(
			prompt = Color(0xFFFFB000),
			user = Color(0xFFFFC64D),
			bot = Color(0xFFFFD97A),
			exec = Color(0xFFFF9E2C),
			fail = Color(0xFFFF5C5C),
			dim = Color(0xFFA88440),
			background = Color(0xFF140D02),
			surface = Color(0xFF1B1204),
			raised = Color(0xFF241908),
			text = Color(0xFFFFE6B8),
			muted = Color(0xFFC9A45C),
			outline = Color(0xFF4A3614),
		),
	),
	Solaris(
		ConsolePalette(
			prompt = Color(0xFF7FB6E8),
			user = Color(0xFF58C9BF),
			bot = Color(0xFFA6C75A),
			exec = Color(0xFFD9B24C),
			fail = Color(0xFFF07167),
			dim = Color(0xFF7E949A),
			background = Color(0xFF002B36),
			surface = Color(0xFF073642),
			raised = Color(0xFF0B3E4C),
			text = Color(0xFFE0E8E6),
			muted = Color(0xFF93A1A1),
			outline = Color(0xFF1C4A57),
		),
	),
	Gnome(
		ConsolePalette(
			prompt = Color(0xFF8AE234),
			user = Color(0xFF729FCF),
			bot = Color(0xFFEEEEEC),
			exec = Color(0xFFFCE94F),
			fail = Color(0xFFFF8A80),
			dim = Color(0xFFA0A4A0),
			background = Color(0xFF2E3436),
			surface = Color(0xFF363C3E),
			raised = Color(0xFF3F4547),
			text = Color(0xFFD3D7CF),
			muted = Color(0xFF9EA3A0),
			outline = Color(0xFF4C5254),
		),
	),
	Ubuntu(
		ConsolePalette(
			prompt = Color(0xFF33D17A),
			user = Color(0xFF6FA8FF),
			bot = Color(0xFFF2EDF5),
			exec = Color(0xFFF5C211),
			fail = Color(0xFFFF6B6B),
			dim = Color(0xFFB49BBA),
			background = Color(0xFF300A24),
			surface = Color(0xFF3A1030),
			raised = Color(0xFF45183A),
			text = Color(0xFFF0E6F2),
			muted = Color(0xFFC4ADC9),
			outline = Color(0xFF5A2C4E),
		),
	),
	Dracula(
		ConsolePalette(
			prompt = Color(0xFF50FA7B),
			user = Color(0xFF8BE9FD),
			bot = Color(0xFFF8F8F2),
			exec = Color(0xFFF1FA8C),
			fail = Color(0xFFFF6E6E),
			dim = Color(0xFF8A93B8),
			background = Color(0xFF282A36),
			surface = Color(0xFF30323F),
			raised = Color(0xFF3A3C4D),
			text = Color(0xFFF8F8F2),
			muted = Color(0xFFA8B0CF),
			outline = Color(0xFF44475A),
		),
	),
	Nord(
		ConsolePalette(
			prompt = Color(0xFFA3BE8C),
			user = Color(0xFF88C0D0),
			bot = Color(0xFFECEFF4),
			exec = Color(0xFFEBCB8B),
			fail = Color(0xFFF0A08A),
			dim = Color(0xFF9AA5B8),
			background = Color(0xFF2E3440),
			surface = Color(0xFF353B48),
			raised = Color(0xFF3D4452),
			text = Color(0xFFECEFF4),
			muted = Color(0xFFB4BECD),
			outline = Color(0xFF434C5E),
		),
	),
	Gruvbox(
		ConsolePalette(
			prompt = Color(0xFFB8BB26),
			user = Color(0xFF83A598),
			bot = Color(0xFFEBDBB2),
			exec = Color(0xFFFABD2F),
			fail = Color(0xFFFF7B68),
			dim = Color(0xFFA89984),
			background = Color(0xFF282828),
			surface = Color(0xFF32302F),
			raised = Color(0xFF3C3836),
			text = Color(0xFFEBDBB2),
			muted = Color(0xFFC4B59F),
			outline = Color(0xFF504945),
		),
	),
	SolarisLight(
		ConsolePalette(
			prompt = Color(0xFF145E90),
			user = Color(0xFF17776F),
			bot = Color(0xFF4E6B00),
			exec = Color(0xFF8A6100),
			fail = Color(0xFFB7301F),
			dim = Color(0xFF6B7A7A),
			background = Color(0xFFFDF6E3),
			surface = Color(0xFFEEE8D5),
			raised = Color(0xFFE4DDC8),
			text = Color(0xFF4A5C61),
			muted = Color(0xFF697B7B),
			outline = Color(0xFFD5CDB6),
		),
	),
	GnomeLight(
		ConsolePalette(
			prompt = Color(0xFF2E7D32),
			user = Color(0xFF1C5FA8),
			bot = Color(0xFF2E6B2E),
			exec = Color(0xFF8A5A00),
			fail = Color(0xFFB3261E),
			dim = Color(0xFF6B6F70),
			background = Color(0xFFFFFFFF),
			surface = Color(0xFFF2F2F2),
			raised = Color(0xFFE8E8E8),
			text = Color(0xFF2E3436),
			muted = Color(0xFF5F6466),
			outline = Color(0xFFC8C8C8),
		),
	),
	UbuntuLight(
		ConsolePalette(
			prompt = Color(0xFF1E7A3C),
			user = Color(0xFF1C5FA8),
			bot = Color(0xFF3A6B2A),
			exec = Color(0xFF8A5A00),
			fail = Color(0xFFB3261E),
			dim = Color(0xFF6B6F70),
			background = Color(0xFFF6F5F4),
			surface = Color(0xFFECEBE9),
			raised = Color(0xFFE1E0DC),
			text = Color(0xFF2E3436),
			muted = Color(0xFF5F6466),
			outline = Color(0xFFC9C7C3),
		),
	),
	GruvboxLight(
		ConsolePalette(
			prompt = Color(0xFF6B6606),
			user = Color(0xFF076678),
			bot = Color(0xFF4A5A1E),
			exec = Color(0xFF855200),
			fail = Color(0xFF9D0006),
			dim = Color(0xFF7C6F64),
			background = Color(0xFFFBF1C7),
			surface = Color(0xFFF2E8BE),
			raised = Color(0xFFE9DCA8),
			text = Color(0xFF3C3836),
			muted = Color(0xFF6B6154),
			outline = Color(0xFFD5C4A1),
		),
	);

	companion object {
		fun fromStored(value: String?): ConsoleScheme =
			entries.firstOrNull { it.name == value } ?: Terminal
	}
}

/** The scheme in force for this composition; MainActivity provides it. */
/** The console's current world/ink choices, for read-only displays like STATE. */
data class ConsoleWorldState(
	val skin: com.inhuman.core.design.WorkbenchSkin = com.inhuman.core.design.WorkbenchSkin.Instrument,
	val palette: com.inhuman.core.design.ThemePalette = com.inhuman.core.design.ThemePalette.Ember,
	val mode: com.inhuman.core.design.ThemeMode = com.inhuman.core.design.ThemeMode.System,
	val surface: com.inhuman.core.design.SurfaceFamily = com.inhuman.core.design.SurfaceFamily.Night,
	val scheme: ConsoleScheme = ConsoleScheme.Terminal,
)

val LocalConsoleWorldState = androidx.compose.runtime.compositionLocalOf { ConsoleWorldState() }

val LocalConsolePalette = staticCompositionLocalOf { ConsoleScheme.Terminal.palette }

@Composable
private fun consolePalette(): ConsolePalette = LocalConsolePalette.current

/** The prompt ink, for callers that draw a shell prompt outside this file. */
@Composable
fun consolePromptInk(): Color = consolePalette().prompt

/**
 * Material colours for a scheme that brings its own ground.
 *
 * Terminal returns the skin scheme unchanged: the instrument world keeps its
 * checked colours, and so does the verify-skins ground sample. Any other scheme
 * recolours background, surfaces, text, rules and the accent roles, which is
 * what makes the choice read as a terminal theme instead of a recoloured word.
 */
fun ConsolePalette.materialScheme(base: ColorScheme): ColorScheme {
	val ground = background ?: return base
	val surfaceColor = surface ?: ground
	val raisedColor = raised ?: surfaceColor
	val ink = text ?: base.onBackground
	val mutedColor = muted ?: base.onSurfaceVariant
	val line = outline ?: base.outline
	return base.copy(
		primary = prompt,
		onPrimary = ground,
		primaryContainer = raisedColor,
		onPrimaryContainer = ink,
		secondary = user,
		onSecondary = ground,
		secondaryContainer = raisedColor,
		onSecondaryContainer = ink,
		tertiary = exec,
		onTertiary = ground,
		tertiaryContainer = raisedColor,
		onTertiaryContainer = ink,
		background = ground,
		onBackground = ink,
		surface = surfaceColor,
		onSurface = ink,
		surfaceVariant = raisedColor,
		onSurfaceVariant = mutedColor,
		surfaceTint = prompt,
		inverseSurface = ink,
		inverseOnSurface = ground,
		inversePrimary = prompt,
		outline = line,
		outlineVariant = line.copy(alpha = 0.55f),
		error = fail,
		onError = ground,
		errorContainer = raisedColor,
		onErrorContainer = fail,
		surfaceBright = raisedColor,
		surfaceDim = surfaceColor,
		surfaceContainerLowest = surfaceColor,
		surfaceContainerLow = surfaceColor,
		surfaceContainer = raisedColor,
		surfaceContainerHigh = raisedColor,
		surfaceContainerHighest = raisedColor,
	)
}

/**
 * Wraps the app in the chosen console theme, when that theme has its own ground.
 *
 * Terminal is a no-op wrapper, so the default instrument screen is byte-for-byte
 * what it was. A light scheme also flips the system bar icon appearance while it
 * is active, and restores the previous appearance on dispose: a white terminal
 * under light status icons is unreadable.
 */
@Composable
fun ConsoleSchemeTheme(content: @Composable () -> Unit) {
	// Always wraps, even for Terminal and outside the console world: a wrapper
	// that appears and disappears with the palette changes the composition
	// structure under it, and the whole navigation tree inside would be disposed
	// and recreated when the user switched between Terminal (no ground of its
	// own) and a themed scheme. That recreated a conversation instead of recolouring
	// the screen. Stability here is worth one always-present MaterialTheme.
	val palette = LocalConsolePalette.current
	val console = LocalWorkbenchComposition.current == WorkbenchComposition.Console
	val themed = console && palette.background != null
	val base = MaterialTheme.colorScheme
	val scheme = remember(themed, palette, base) {
		if (themed) palette.materialScheme(base) else base
	}
	val view = LocalView.current
	val light = themed && palette.isLight
	DisposableEffect(themed, palette, view) {
		val window = view.context.findActivity()?.window
		val controller = window?.insetsController
		val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
			WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
		val previous = controller?.systemBarsAppearance ?: 0
		if (themed) controller?.setSystemBarsAppearance(if (light) mask else 0, mask)
		onDispose { if (themed) controller?.setSystemBarsAppearance(previous, mask) }
	}
	MaterialTheme(colorScheme = scheme, content = content)
}

private tailrec fun android.content.Context.findActivity(): android.app.Activity? = when (this) {
	is android.app.Activity -> this
	is android.content.ContextWrapper -> baseContext.findActivity()
	else -> null
}
/** The block cursor a terminal leaves at the writing position. */
@Composable
fun ConsoleTypingCursor(
	modifier: Modifier = Modifier,
	color: Color = consolePalette().prompt,
) {
	val transition = rememberInfiniteTransition(label = "typing-cursor")
	val alpha by transition.animateFloat(
		initialValue = 1f,
		targetValue = 0f,
		animationSpec = infiniteRepeatable(
			animation = keyframes {
				durationMillis = 900
				1f at 0
				1f at 430
				0f at 470
				0f at 860
			},
		),
		label = "typing-cursor-alpha",
	)
	Text(
		text = "▌",
		style = MaterialTheme.typography.labelLarge,
		color = color.copy(alpha = alpha),
		modifier = modifier,
	)
}

/** A log channel tag, coloured the way a terminal colours its channels. */
@Composable
fun ConsoleChannelTag(user: Boolean, modifier: Modifier = Modifier) {
	Text(
		text = if (user) "[USR]" else "[BOT]",
		style = MaterialTheme.typography.labelSmall,
		color = if (user) consolePalette().user else consolePalette().bot,
		modifier = modifier,
	)
}