package com.inhuman.ui.page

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
import androidx.compose.ui.Modifier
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
	Text(
		text = "[ $text ]",
		modifier = modifier,
		style = MaterialTheme.typography.labelSmall,
		color = if (accent) {
			MaterialTheme.colorScheme.primary
		} else {
			MaterialTheme.colorScheme.onSurfaceVariant
		},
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
		Text(
			text = "▌",
			style = MaterialTheme.typography.labelSmall,
			color = consolePalette().prompt.copy(alpha = if (running) 0.35f else cursor),
		)
	}
}

/** The bottom status row: mode, memory meter and the turn position, ASCII only. */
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

/** One terminal palette: the role colours a console screen is made of. */
data class ConsolePalette(
	val prompt: Color,
	val user: Color,
	val bot: Color,
	val exec: Color,
	val fail: Color,
	val dim: Color,
)

/**
 * The console's colour schemes, named after the screens people know.
 *
 * A scheme moves the ink role colours only, never the ground: the instrument
 * skin's surface stays the checked night panel, exactly as the page world keeps
 * its checked paper. Terminal, Phosphor, Amber and Solaris are four classic
 * families: the default, a green CRT, an amber CRT, and Solarized dark.
 */
enum class ConsoleScheme(val palette: ConsolePalette) {
	Terminal(
		ConsolePalette(
			prompt = Color(0xFF43D17C),
			user = Color(0xFF5FD7FF),
			bot = Color(0xFF9AE685),
			exec = Color(0xFFE5C07B),
			fail = Color(0xFFE06C75),
			dim = Color(0xFF7F8C8D),
		),
	),
	Phosphor(
		ConsolePalette(
			prompt = Color(0xFF4AFF7A),
			user = Color(0xFF6CFF9A),
			bot = Color(0xFF8CFFB0),
			exec = Color(0xFF3BFF63),
			fail = Color(0xFFFF6B6B),
			dim = Color(0xFF3F7A52),
		),
	),
	Amber(
		ConsolePalette(
			prompt = Color(0xFFFFB000),
			user = Color(0xFFFFC64D),
			bot = Color(0xFFFFD97A),
			exec = Color(0xFFFF9E2C),
			fail = Color(0xFFFF5C5C),
			dim = Color(0xFF8A6B33),
		),
	),
	Solaris(
		ConsolePalette(
			prompt = Color(0xFF268BD2),
			user = Color(0xFF2AA198),
			bot = Color(0xFF859900),
			exec = Color(0xFFB58900),
			fail = Color(0xFFDC322F),
			dim = Color(0xFF586E75),
		),
	),
	Gnome(
		// GNOME Terminal's default Tango palette: green prompt, blue channels,
		// ivory text, yellow machine output, red failures.
		ConsolePalette(
			prompt = Color(0xFF8AE234),
			user = Color(0xFF729FCF),
			bot = Color(0xFFEEEEEC),
			exec = Color(0xFFFCE94F),
			fail = Color(0xFFEF2929),
			dim = Color(0xFF888A85),
		),
	),
	Ubuntu(
		// Ubuntu's Yaru terminal defaults.
		ConsolePalette(
			prompt = Color(0xFF26A269),
			user = Color(0xFF62A0EA),
			bot = Color(0xFFDEDDDA),
			exec = Color(0xFFE5A50A),
			fail = Color(0xFFC01C28),
			dim = Color(0xFF77767B),
		),
	),
	Dracula(
		ConsolePalette(
			prompt = Color(0xFF50FA7B),
			user = Color(0xFF8BE9FD),
			bot = Color(0xFFF8F8F2),
			exec = Color(0xFFF1FA8C),
			fail = Color(0xFFFF5555),
			dim = Color(0xFF6272A4),
		),
	),
	Nord(
		ConsolePalette(
			prompt = Color(0xFFA3BE8C),
			user = Color(0xFF88C0D0),
			bot = Color(0xFFECEFF4),
			exec = Color(0xFFEBCB8B),
			fail = Color(0xFFBF616A),
			dim = Color(0xFF616E88),
		),
	),
	Gruvbox(
		ConsolePalette(
			prompt = Color(0xFFB8BB26),
			user = Color(0xFF83A598),
			bot = Color(0xFFEBDBB2),
			exec = Color(0xFFFABD2F),
			fail = Color(0xFFFB4934),
			dim = Color(0xFF928374),
		),
	);

	companion object {
		fun fromStored(value: String?): ConsoleScheme =
			entries.firstOrNull { it.name == value } ?: Terminal
	}
}

/** The scheme in force for this composition; MainActivity provides it. */
val LocalConsolePalette = staticCompositionLocalOf { ConsoleScheme.Terminal.palette }

@Composable
private fun consolePalette(): ConsolePalette = LocalConsolePalette.current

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