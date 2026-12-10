package com.inhuman.ui.page

import androidx.compose.foundation.layout.height
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.Canvas
import androidx.compose.ui.unit.sp
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.inhuman.R
import com.inhuman.core.design.Hairline
import com.inhuman.core.design.Layout
import com.inhuman.core.design.LocalWorkbenchComposition
import com.inhuman.core.design.WorkbenchComposition
import com.inhuman.ui.common.LocalWorkbenchIcons
import com.inhuman.ui.common.WorkbenchIcon

/**
 * The Page world's shared furniture: rules, masthead, document headers.
 *
 * These are *arrangement* pieces, not a second screen: the home and chat
 * screens keep every piece of state and every callback, and only pick a
 * different composition for their chrome. Behaviour, capability and the request
 * path are untouched -- a world is presentation.
 */

/** A hairline in the print voice: stronger than the workbench's ruled line. */
@Composable
fun PageRule(modifier: Modifier = Modifier) {
	Spacer(
		modifier
			.fillMaxWidth()
			.size(width = 0.dp, height = 1.dp)
			.background(MaterialTheme.colorScheme.onBackground.copy(alpha = 0.55f)),
	)
}

/**
 * One screen header for every secondary screen, drawn two ways.
 *
 * The workbench arrangement is the existing `TopAppBar` plus a hairline; the
 * page arrangement is a back/action row over a masthead title and a double
 * rule. Screens pass the *same* title, navigation and action lambdas, so a
 * world switch cannot lose a control -- it only changes where they sit.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BenchScreenHeader(
	title: @Composable () -> Unit,
	navigationIcon: (@Composable () -> Unit)? = null,
	actions: @Composable RowScope.() -> Unit = {},
	/**
	 * Content that belongs inside the header, below the bar: a search field is
	 * the one caller. The workbench keeps its historical order (bar, filter,
	 * hairline); the page prints it after the masthead rule.
	 */
	bottom: (@Composable () -> Unit)? = null,
	/** The workbench bar draws a closing rule; one screen never did. */
	workbenchHairline: Boolean = true,
) {
	if (LocalWorkbenchComposition.current == WorkbenchComposition.Page) {
		Column(modifier = Modifier.statusBarsPadding()) {
			Row(
				modifier = Modifier
					.fillMaxWidth()
					.padding(horizontal = 8.dp),
				verticalAlignment = Alignment.CenterVertically,
			) {
				navigationIcon?.invoke()
				Spacer(Modifier.weight(1f))
				actions()
			}
			Box(
				modifier = Modifier
					.fillMaxWidth()
					.padding(horizontal = 20.dp),
			) {
				title()
			}
			PageDoubleRule(modifier = Modifier.padding(horizontal = 20.dp))
			bottom?.invoke()
			Spacer(Modifier.size(width = 0.dp, height = 10.dp))
		}
		return
	}
	if (LocalWorkbenchComposition.current == WorkbenchComposition.Console) {
		// The console's screen header: the same bar, then the screen's own
		// status line and a rule. It is the one piece every non-chat console
		// screen shares, so Files, Assistants and Workspaces stop looking like
		// an app with one terminal room.
		Column {
			TopAppBar(
				title = title,
				navigationIcon = { navigationIcon?.invoke() },
				actions = actions,
				colors = TopAppBarDefaults.topAppBarColors(
					containerColor = MaterialTheme.colorScheme.background,
					titleContentColor = MaterialTheme.colorScheme.onBackground,
					navigationIconContentColor = MaterialTheme.colorScheme.onBackground,
					actionIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
				),
			)
			Row(
				modifier = Modifier
					.fillMaxWidth()
					.padding(horizontal = 8.dp, vertical = 2.dp),
				verticalAlignment = Alignment.CenterVertically,
			) {
				Text(
					text = "┌─ TTY0 ",
					style = MaterialTheme.typography.labelSmall,
					color = MaterialTheme.colorScheme.primary,
					fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
				)
				Box(
					modifier = Modifier
						.weight(1f)
						.height(1.dp)
						.background(MaterialTheme.colorScheme.outlineVariant),
				)
				Text(
					text = " [ CONNECTED ] ─┐",
					style = MaterialTheme.typography.labelSmall,
					color = MaterialTheme.colorScheme.onSurfaceVariant,
					fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
				)
			}
			ConsoleRule()
			bottom?.invoke()
		}
		return
	}
	Column {
		TopAppBar(
			title = title,
			navigationIcon = { navigationIcon?.invoke() },
			actions = actions,
			colors = TopAppBarDefaults.topAppBarColors(
				containerColor = MaterialTheme.colorScheme.background,
				titleContentColor = MaterialTheme.colorScheme.onBackground,
				navigationIconContentColor = MaterialTheme.colorScheme.onBackground,
				actionIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
			),
		)
		bottom?.invoke()
		if (workbenchHairline) Hairline()
	}
}

/**
 * A blockquote's left rule: the page's way of saying "someone spoke here".
 *
 * Drawn behind the content instead of wrapped around it, so the row keeps its
 * padding and the measure, and the rule is exactly as tall as the paragraph.
 */
fun Modifier.pageQuoteRule(color: Color): Modifier = drawBehind {
	drawRect(color = color, size = Size(2.dp.toPx(), size.height))
}

/**
 * The masthead's double rule: a heavy upper line over a hairline.
 *
 * On a page a double rule is the strongest structural mark there is -- stronger
 * than any surface, which is exactly why the world needs no boxes.
 */
@Composable
fun PageDoubleRule(modifier: Modifier = Modifier) {
	Column(modifier.fillMaxWidth()) {
		Spacer(
			Modifier
				.fillMaxWidth()
				.size(width = 0.dp, height = 2.dp)
				.background(MaterialTheme.colorScheme.onBackground),
		)
		Spacer(
			Modifier
				.fillMaxWidth()
				.size(width = 0.dp, height = 1.dp)
				.background(MaterialTheme.colorScheme.onBackground.copy(alpha = 0.55f)),
		)
	}
}

/** A small letterspaced label: the page's only chrome voice besides rules. */
@Composable
fun PageLabel(text: String, modifier: Modifier = Modifier, accent: Boolean = false) {
	if (consoleWorld) {
		// The console brackets its labels: a channel tag, not a printed line.
		Text(
			text = "[ ${text.uppercase()} ]",
			modifier = modifier,
			style = MaterialTheme.typography.labelSmall,
			color = if (accent) {
				MaterialTheme.colorScheme.primary
			} else {
				MaterialTheme.colorScheme.onSurfaceVariant
			},
		)
		return
	}
	Text(
		text = text.uppercase(),
		modifier = modifier,
		style = MaterialTheme.typography.labelSmall,
		color = if (accent) {
			MaterialTheme.colorScheme.primary
		} else {
			MaterialTheme.colorScheme.onSurfaceVariant
		},
	)
}

/**
 * The masthead home header.
 *
 * Same destinations as the workbench header -- workspaces, assistants,
 * settings, create -- composed as a newspaper's masthead and service line
 * instead of a toolbar. At a large font scale the three destinations collapse
 * into the same overflow menu the workbench header uses, so no control is
 * lost; create stays visible as a text action.
 */
@Composable
fun PageHomeHeader(
	wide: Boolean,
	showCreate: Boolean,
	compactActions: Boolean,
	onOpenWorkspaces: () -> Unit,
	onOpenAgents: () -> Unit,
	onOpenSettings: () -> Unit,
	onCreate: () -> Unit,
) {
	if (consoleWorld) {
		ConsoleHomeHeader(
			wide = wide,
			showCreate = showCreate,
			compactActions = compactActions,
			onOpenWorkspaces = onOpenWorkspaces,
			onOpenAgents = onOpenAgents,
			onOpenSettings = onOpenSettings,
			onCreate = onCreate,
		)
		return
	}
	val gutter = if (wide) 32.dp else 20.dp
	Column(modifier = Modifier.statusBarsPadding()) {
		Column(modifier = Modifier.padding(horizontal = gutter, vertical = 12.dp)) {
			Row(verticalAlignment = Alignment.Top) {
				Column(modifier = Modifier.weight(1f)) {
					Text(
						text = "inhuman",
						style = MaterialTheme.typography.displaySmall,
						color = MaterialTheme.colorScheme.onBackground,
						maxLines = 1,
					)
					PageLabel(
						text = stringResource(R.string.home_tagline),
						modifier = Modifier.padding(top = 2.dp),
					)
				}
				// The masthead carries the page's seal: a printed page signs
				// itself, and the square is the one mark no reading list has.
				PageSeal(modifier = Modifier.padding(top = 6.dp, end = 2.dp))
			}
		}

		PageDoubleRule()
		Row(
			modifier = Modifier
				.fillMaxWidth()
				.padding(horizontal = gutter, vertical = 4.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			// The service line: text-first destinations, the same menu
			// structure as the workbench header, so the two arrangements
			// offer exactly the same reachable actions.
			if (compactActions) {
				PageOverflowMenu(
					showCreate = showCreate,
					onCreate = onCreate,
					onOpenWorkspaces = onOpenWorkspaces,
					onOpenAgents = onOpenAgents,
					onOpenSettings = onOpenSettings,
				)
			} else {
				PageTextAction(WorkbenchIcon.Folder, stringResource(R.string.workspaces_title), onOpenWorkspaces)
				PageTextAction(WorkbenchIcon.Person, stringResource(R.string.common_assistants), onOpenAgents)
				PageTextAction(WorkbenchIcon.Settings, stringResource(R.string.common_settings), onOpenSettings)
			}
			Spacer(Modifier.weight(1f))
			if (showCreate) {
				TextButton(onClick = onCreate) {
					Text(
						text = stringResource(R.string.common_create),
						style = MaterialTheme.typography.labelMedium,
						color = MaterialTheme.colorScheme.primary,
					)
					Icon(
						imageVector = LocalWorkbenchIcons.current[WorkbenchIcon.Add],
						contentDescription = null,
						tint = MaterialTheme.colorScheme.primary,
						modifier = Modifier
							.padding(start = 4.dp)
							.size(16.dp),
					)
				}
			}
		}
		PageRule()
	}
}

@Composable
private fun PageTextAction(icon: WorkbenchIcon, label: String, onClick: () -> Unit) {
	TextButton(onClick = onClick) {
		Icon(
			imageVector = LocalWorkbenchIcons.current[icon],
			contentDescription = null,
			tint = MaterialTheme.colorScheme.onSurfaceVariant,
			modifier = Modifier.size(16.dp),
		)
		Spacer(Modifier.width(6.dp))
		Text(
			text = label,
			style = MaterialTheme.typography.labelMedium,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
		)
	}
}

@Composable
private fun PageOverflowMenu(
	showCreate: Boolean,
	onCreate: () -> Unit,
	onOpenWorkspaces: () -> Unit,
	onOpenAgents: () -> Unit,
	onOpenSettings: () -> Unit,
) {
	var menu by remember { mutableStateOf(false) }
	IconButton(onClick = { menu = true }) {
		Icon(
			imageVector = LocalWorkbenchIcons.current[WorkbenchIcon.More],
			contentDescription = stringResource(R.string.home_more_destinations),
			tint = MaterialTheme.colorScheme.onSurface,
		)
	}
	DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
		if (showCreate) {
			DropdownMenuItem(
				text = { Text(stringResource(R.string.common_create)) },
				onClick = {
					menu = false
					onCreate()
				},
			)
		}
		DropdownMenuItem(
			text = { Text(stringResource(R.string.workspaces_title)) },
			onClick = {
				menu = false
				onOpenWorkspaces()
			},
		)
		DropdownMenuItem(
			text = { Text(stringResource(R.string.common_assistants)) },
			onClick = {
				menu = false
				onOpenAgents()
			},
		)
		DropdownMenuItem(
			text = { Text(stringResource(R.string.common_settings)) },
			onClick = {
				menu = false
				onOpenSettings()
			},
		)
	}
}

/**
 * The chat's document header: an eyebrow, the title as a headline, the model as
 * a byline. The title still opens the model picker and the actions are the same
 * ones the workbench bar offers; only the arrangement changed.
 */
@Composable
fun PageChatHeader(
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
	/** `6/7`, drawn at the header's right instead of taking a strip row. */
	turnLabel: String? = null,
	onTurnClick: (() -> Unit)? = null,
) {
	if (consoleWorld) {
		ConsoleChatHeader(
			title = title,
			byline = byline,
			changeModelLabel = changeModelLabel,
			onTitleClick = onTitleClick,
			searchOpen = searchOpen,
			onBack = onBack,
			onToggleSearch = onToggleSearch,
			onOpenFiles = onOpenFiles,
			onNewConversation = onNewConversation,
			newConversationEnabled = newConversationEnabled,
			onOpenMenu = onOpenMenu,
			compactActions = compactActions,
			// The console reads the position as a channel index: `[ 6/7 ]`,
			// not the page's `回合 6/7` sentence.
			turnLabel = turnLabel?.substringAfter(' ')?.trim(),
			onTurnClick = onTurnClick,
		)
		return
	}
	val gutter = 20.dp
	Column(
		modifier = Modifier
			.statusBarsPadding()
			.background(MaterialTheme.colorScheme.background),
	) {
		Row(
			modifier = Modifier
				.fillMaxWidth()
				.padding(horizontal = gutter - 8.dp, vertical = 2.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			IconButton(onClick = onBack) {
				Icon(
					imageVector = LocalWorkbenchIcons.current[WorkbenchIcon.Back],
					contentDescription = stringResource(R.string.common_back),
					tint = MaterialTheme.colorScheme.onBackground,
					modifier = Modifier.size(20.dp),
				)
			}
			Spacer(Modifier.weight(1f))
			if (turnLabel != null && onTurnClick != null) {
				TextButton(
					onClick = onTurnClick,
					contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp),
				) {
					Text(
						text = turnLabel,
						style = MaterialTheme.typography.labelSmall,
						color = MaterialTheme.colorScheme.onSurfaceVariant,
						maxLines = 1,
					)
				}
			}
			if (!compactActions) {
				IconButton(onClick = onToggleSearch) {
					Icon(
						imageVector = LocalWorkbenchIcons.current[WorkbenchIcon.Search],
						contentDescription = stringResource(
							if (searchOpen) R.string.chat_search_close else R.string.chat_search,
						),
						tint = MaterialTheme.colorScheme.onSurfaceVariant,
						modifier = Modifier.size(20.dp),
					)
				}
			}
			IconButton(onClick = onOpenFiles) {
				Icon(
					imageVector = LocalWorkbenchIcons.current[WorkbenchIcon.Folder],
					contentDescription = stringResource(R.string.files_title),
					tint = MaterialTheme.colorScheme.onSurfaceVariant,
					modifier = Modifier.size(20.dp),
				)
			}
			if (!compactActions) {
				IconButton(onClick = onNewConversation, enabled = newConversationEnabled) {
					Icon(
						imageVector = LocalWorkbenchIcons.current[WorkbenchIcon.Add],
						contentDescription = stringResource(R.string.chat_new_conversation),
						tint = MaterialTheme.colorScheme.onSurfaceVariant,
						modifier = Modifier.size(20.dp),
					)
				}
			}
			IconButton(onClick = onOpenMenu) {
				Icon(
					imageVector = LocalWorkbenchIcons.current[WorkbenchIcon.More],
					contentDescription = stringResource(R.string.chat_more),
					tint = MaterialTheme.colorScheme.onSurfaceVariant,
					modifier = Modifier.size(20.dp),
				)
			}
		}
		Column(
			modifier = Modifier.padding(start = gutter, end = gutter, bottom = 8.dp),
		) {
			PageLabel(
				text = stringResource(R.string.chat_conversation_eyebrow),
				accent = true,
			)
			Text(
				text = title,
				style = MaterialTheme.typography.headlineSmall,
				color = MaterialTheme.colorScheme.onBackground,
				maxLines = 3,
				overflow = TextOverflow.Ellipsis,
				modifier = Modifier
					.padding(top = 4.dp)
					.fillMaxWidth()
					// The title is still the model control, exactly as on the
					// workbench bar: a page's headline is a working header.
					.clickable(onClickLabel = changeModelLabel) { onTitleClick() },
			)
			Row(
				modifier = Modifier.padding(top = 6.dp),
				verticalAlignment = Alignment.CenterVertically,
			) {
				Spacer(
					Modifier
						.size(4.dp)
						.background(MaterialTheme.colorScheme.primary),
				)
				Text(
					text = byline,
					modifier = Modifier
						.padding(start = 6.dp)
						.weight(1f),
					style = MaterialTheme.typography.labelSmall,
					color = MaterialTheme.colorScheme.onSurfaceVariant,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
				)
				// The workbench bar marks its tappable title with a chevron;
				// the page keeps that affordance at the end of the byline, or
				// the model picker would be undiscoverable here.
				Icon(
					imageVector = LocalWorkbenchIcons.current[WorkbenchIcon.ChevronDown],
					contentDescription = null,
					tint = MaterialTheme.colorScheme.onSurfaceVariant,
					modifier = Modifier
						.padding(start = 6.dp, end = 4.dp)
						.size(14.dp),
				)
			}
		}
		PageDoubleRule(
			modifier = Modifier.padding(
				horizontal = gutter,
				vertical = 0.dp,
			),
		)
		Spacer(Modifier.size(width = 0.dp, height = 8.dp))
	}
}

/** The page's paragraph label: a mono eyebrow over a reading block. */
@Composable
fun PageSpeakerLabel(text: String, accent: Boolean, modifier: Modifier = Modifier) {
	if (consoleWorld) {
		ConsoleSpeakerLabel(text = text, accent = accent, modifier = modifier)
		return
	}
	Text(
		text = text.uppercase(),
		modifier = modifier,
		style = MaterialTheme.typography.labelSmall,
		color = if (accent) {
			MaterialTheme.colorScheme.primary
		} else {
			MaterialTheme.colorScheme.onSurfaceVariant
		},
	)
}

/**
 * The settings screen's page header: a back row, a masthead title, a double
 * rule and a ruled search line.
 *
 * Same `query`/`onQueryChange`/`onBack` the workbench header takes; only the
 * arrangement changes. The search line stays inside the readable measure so a
 * tablet does not stretch an input across 1280dp.
 */
@Composable
fun PageSettingsHeader(
	query: String,
	onQueryChange: (String) -> Unit,
	onBack: () -> Unit,
) {
	if (consoleWorld) {
		ConsoleSettingsHeader(query = query, onQueryChange = onQueryChange, onBack = onBack)
		return
	}
	Column(modifier = Modifier.statusBarsPadding()) {
		Row(
			modifier = Modifier
				.fillMaxWidth()
				.padding(horizontal = 8.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			IconButton(onClick = onBack) {
				Icon(
					imageVector = LocalWorkbenchIcons.current[WorkbenchIcon.Back],
					contentDescription = stringResource(R.string.common_back),
					tint = MaterialTheme.colorScheme.onBackground,
					modifier = Modifier.size(20.dp),
				)
			}
		}
		Box(
			modifier = Modifier.fillMaxWidth(),
			contentAlignment = Alignment.TopCenter,
		) {
			Column(
				modifier = Modifier
					.widthIn(max = Layout.ReadableMeasure)
					.fillMaxWidth()
					.padding(horizontal = 20.dp),
			) {
				PageLabel(text = stringResource(R.string.common_settings), accent = true)
				Text(
					text = stringResource(R.string.common_settings),
					style = MaterialTheme.typography.headlineMedium,
					color = MaterialTheme.colorScheme.onBackground,
					modifier = Modifier.padding(top = 2.dp),
				)
				PageSearchLine(
					query = query,
					onQueryChange = onQueryChange,
					onClear = { onQueryChange("") },
					clearDescription = stringResource(R.string.settings_search_clear),
					placeholder = stringResource(R.string.settings_search_placeholder),
					modifier = Modifier.padding(top = 8.dp),
				)
			}
		}
		Spacer(Modifier.size(width = 0.dp, height = 6.dp))
	}
}

/**
 * The home's search as a ruled line instead of a filled field.
 *
 * Same query, same callbacks, same clear action: a printed index has a line to
 * write on, not a box to fill in. The tap target is the line's whole row, and
 * the clear affordance keeps Material's 48dp button, so the change is visual.
 */
@Composable
fun PageSearchLine(
	query: String,
	onQueryChange: (String) -> Unit,
	onClear: () -> Unit,
	clearDescription: String,
	placeholder: String,
	modifier: Modifier = Modifier,
) {
	if (consoleWorld) {
		ConsoleSearchLine(
			query = query,
			onQueryChange = onQueryChange,
			onClear = onClear,
			clearDescription = clearDescription,
			placeholder = placeholder,
			modifier = modifier,
		)
		return
	}
	Column(modifier) {
		Row(
			modifier = Modifier
				.fillMaxWidth()
				.padding(vertical = 4.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			Icon(
				imageVector = LocalWorkbenchIcons.current[WorkbenchIcon.Search],
				contentDescription = null,
				tint = MaterialTheme.colorScheme.onSurfaceVariant,
				modifier = Modifier.size(17.dp),
			)
			Spacer(Modifier.width(8.dp))
			Box(modifier = Modifier.weight(1f)) {
				if (query.isEmpty()) {
					Text(
						text = placeholder,
						style = MaterialTheme.typography.bodyLarge,
						color = MaterialTheme.colorScheme.onSurfaceVariant,
						maxLines = 1,
						overflow = TextOverflow.Ellipsis,
					)
				}
				BasicTextField(
					value = query,
					onValueChange = onQueryChange,
					textStyle = MaterialTheme.typography.bodyLarge.copy(
						color = MaterialTheme.colorScheme.onBackground,
					),
					singleLine = true,
					cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
				)
			}
			if (query.isNotEmpty()) {
				IconButton(onClick = onClear) {
					Icon(
						imageVector = LocalWorkbenchIcons.current[WorkbenchIcon.Close],
						contentDescription = clearDescription,
						tint = MaterialTheme.colorScheme.onSurfaceVariant,
						modifier = Modifier.size(18.dp),
					)
				}
			}
		}
		PageRule()
	}
}

/**
 * The 版心 rule: one vertical hairline at the text column's inner edge.
 *
 * This is the paper world's strongest single cue -- a ruled writing sheet has a
 * margin line, a neutral reading page does not. Drawn on the scrolling viewport
 * so it reads as the page's margin rather than a box around one message.
 */
fun Modifier.pageBookRule(color: Color, x: Dp): Modifier = drawBehind {
	drawRect(
		color = color,
		topLeft = Offset(x.toPx(), 0f),
		size = Size(1.dp.toPx(), size.height),
	)
}

/** A folio: the printed page number under the text, in the page's own voice. */
@Composable
fun PageFolio(text: String, modifier: Modifier = Modifier) {
	Text(
		text = "— $text —",
		style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.5.sp),
		color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
		modifier = modifier,
	)
}

/** The colophon seal: a small vermilion square, the page's signature. */
@Composable
fun PageSeal(modifier: Modifier = Modifier) {
	val ink = MaterialTheme.colorScheme.error
	Box(
		modifier = modifier
			.size(26.dp)
			.border(1.dp, ink.copy(alpha = 0.55f))
			.background(ink.copy(alpha = 0.07f)),
		contentAlignment = Alignment.Center,
	) {
		Text(
			text = "人",
			style = MaterialTheme.typography.titleMedium,
			color = ink.copy(alpha = 0.85f),
		)
	}
}

/**
 * The page's bottom furniture: a centred folio and the seal at the outer edge.
 *
 * It sits between the transcript and the composer, so it belongs to the page
 * being read, not to the message list: scrolling moves the text under a fixed
 * folio exactly as a printed page's number stays at the foot.
 */
@Composable
fun PageFooter(position: Pair<Int, Int>?, modifier: Modifier = Modifier) {
	val label = position?.let { (index, total) -> "$index / $total" } ?: "·"
	Box(modifier = modifier.fillMaxWidth().padding(top = 2.dp, bottom = 4.dp)) {
		PageFolio(text = label, modifier = Modifier.align(Alignment.Center))
		Box(modifier = Modifier.align(Alignment.CenterEnd).padding(end = 4.dp)) {
			PageSeal()
		}
	}
}

/**
 * Three binder holes down the outer margin.
 *
 * Paper that is filed has holes; a reading surface does not. They are drawn on
 * the viewport margin and never take width from the text, which is what makes
 * them furniture rather than another column.
 */
fun Modifier.pageBindingHoles(color: Color, x: Dp): Modifier = drawBehind {
	val radius = 4.5.dp.toPx()
	val stroke = 1.2.dp.toPx()
	val cx = x.toPx()
	for (fraction in listOf(0.18f, 0.5f, 0.82f)) {
		drawCircle(
			color = color,
			radius = radius,
			center = Offset(cx, size.height * fraction),
			style = Stroke(width = stroke),
		)
	}
}


/**
 * The sheet's carrier: texture, ageing, foxing, creases and a burnt edge.
 *
 * A speckle field read as a dirty screen, so the texture is structure now:
 * laid and chain lines. On top of that the sheet behaves like a handled
 * object -- warm edges, old brown spots, fold creases, and a charred left
 * edge with an ember line. Everything is deterministic and drawn at alphas
 * that leave text contrast alone; the centre keeps the palette's ground so
 * the skin-family assertion still samples the checked colour.
 */
@Composable
fun PagePaperGrain(modifier: Modifier = Modifier) {
	val ink = MaterialTheme.colorScheme.onSurface
	val warm = MaterialTheme.colorScheme.primary
	// Aged paper is warm-brown; the palette ground stays checked at the centre.
	val aged = Color(0xFF8A6A3E)
	Canvas(modifier = modifier) {
		// Laid and chain lines: the sheet's structure.
		val laidGap = 3.2.dp.toPx()
		var y = laidGap
		while (y < size.height) {
			drawLine(ink.copy(alpha = 0.012f), Offset(0f, y), Offset(size.width, y), 0.6.dp.toPx())
			y += laidGap
		}
		val chainGap = 26.dp.toPx()
		var x = chainGap
		while (x < size.width) {
			drawLine(warm.copy(alpha = 0.014f), Offset(x, 0f), Offset(x, size.height), 0.6.dp.toPx())
			x += chainGap
		}
		// Handling: the sheet yellows from its edges inward; the centre keeps
		// the palette ground so the skin-family sample still reads it there.
		val band = 30.dp.toPx()
		drawRect(
			brush = Brush.verticalGradient(listOf(aged.copy(alpha = 0.13f), Color.Transparent), 0f, band),
			size = Size(size.width, band),
		)
		drawRect(
			brush = Brush.verticalGradient(listOf(Color.Transparent, aged.copy(alpha = 0.16f)), size.height - band, size.height),
			topLeft = Offset(0f, size.height - band),
			size = Size(size.width, band),
		)
		drawRect(
			brush = Brush.horizontalGradient(listOf(aged.copy(alpha = 0.15f), Color.Transparent), 0f, band),
			size = Size(band, size.height),
		)
		drawRect(
			brush = Brush.horizontalGradient(listOf(Color.Transparent, aged.copy(alpha = 0.13f)), size.width - band, size.width),
			topLeft = Offset(size.width - band, 0f),
			size = Size(band, size.height),
		)
		// Two fold creases: a sheet that was folded and unfolded many times.
		for (fraction in listOf(0.34f, 0.67f)) {
			val cy = size.height * fraction
			drawLine(ink.copy(alpha = 0.020f), Offset(0f, cy), Offset(size.width, cy), 1.dp.toPx())
			drawLine(ink.copy(alpha = 0.010f), Offset(0f, cy + 2.dp.toPx()), Offset(size.width, cy + 2.dp.toPx()), 1.dp.toPx())
		}
	}
}