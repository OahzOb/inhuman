package com.inhuman.ui.page

import androidx.compose.material3.Text
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.inhuman.core.design.LocalWorkbenchComposition
import com.inhuman.core.design.consoleCropMarks
import com.inhuman.core.design.LocalWorkbenchCorners
import com.inhuman.core.design.LocalWorkbenchSkin
import com.inhuman.core.design.WorkbenchComposition
import com.inhuman.core.design.workbenchHairline

/**
 * A dialog action framed as a terminal command: `[ 取消 ]`.
 *
 * The label is the caller's own button, painted in the console ink; only the
 * brackets around it are ours, so a dialog does not have to know that the
 * panel around it is a console.
 */
@Composable
private fun ConsoleDialogAction(
	accent: Boolean,
	content: @Composable () -> Unit,
) {
	val ink = if (accent) {
		MaterialTheme.colorScheme.primary
	} else {
		MaterialTheme.colorScheme.onSurfaceVariant
	}
	val mono = androidx.compose.ui.text.font.FontFamily.Monospace
	Row(verticalAlignment = Alignment.CenterVertically) {
		Text(
			text = "[",
			style = MaterialTheme.typography.labelMedium,
			color = ink,
			fontFamily = mono,
		)
		CompositionLocalProvider(LocalContentColor provides ink) {
			content()
		}
		Text(
			text = "]",
			style = MaterialTheme.typography.labelMedium,
			color = ink,
			fontFamily = mono,
		)
	}
}

/**
 * The app's dialog, drawn two ways.
 *
 * The workbench arrangement delegates to Material's `AlertDialog` unchanged --
 * the default world does not move. The page arrangement is the same content in
 * a printed sheet: a square hairline-bordered surface on the page ground, with
 * the title in the serif headline style and the body in the reading style.
 *
 * The signature mirrors Material's `AlertDialog` exactly, so a screen switches
 * by changing its import (`com.inhuman.ui.page.BenchAlertDialog as AlertDialog`)
 * and no call site moves. Every dialog keeps its buttons, properties and
 * dismissal behaviour; only the container changes.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BenchAlertDialog(
	onDismissRequest: () -> Unit,
	confirmButton: @Composable () -> Unit,
	modifier: Modifier = Modifier,
	dismissButton: (@Composable () -> Unit)? = null,
	icon: (@Composable () -> Unit)? = null,
	title: (@Composable () -> Unit)? = null,
	text: (@Composable () -> Unit)? = null,
	shape: Shape = AlertDialogDefaults.shape,
	containerColor: Color = AlertDialogDefaults.containerColor,
	iconContentColor: Color = AlertDialogDefaults.iconContentColor,
	titleContentColor: Color = AlertDialogDefaults.titleContentColor,
	textContentColor: Color = AlertDialogDefaults.textContentColor,
	tonalElevation: Dp = AlertDialogDefaults.TonalElevation,
	properties: DialogProperties = DialogProperties(),
) {
	if (LocalWorkbenchComposition.current != WorkbenchComposition.Page) {
		androidx.compose.material3.AlertDialog(
			onDismissRequest = onDismissRequest,
			confirmButton = confirmButton,
			modifier = modifier,
			dismissButton = dismissButton,
			icon = icon,
			title = title,
			text = text,
			shape = shape,
			containerColor = containerColor,
			iconContentColor = iconContentColor,
			titleContentColor = titleContentColor,
			textContentColor = textContentColor,
			tonalElevation = tonalElevation,
			properties = properties,
		)
		return
	}
	if (LocalWorkbenchComposition.current == WorkbenchComposition.Console) {
		// A console dialog is a panel, not a speech bubble: a channel tag line,
		// a rule, then the same title, text and buttons inside crop marks.
		val consoleContainer = if (containerColor == AlertDialogDefaults.containerColor) {
			MaterialTheme.colorScheme.background
		} else {
			containerColor
		}
		val consoleShape = RoundedCornerShape(LocalWorkbenchCorners.current.sheet)
		BasicAlertDialog(
			onDismissRequest = onDismissRequest,
			properties = properties,
			modifier = modifier,
		) {
			Surface(
				shape = consoleShape,
				color = consoleContainer,
				contentColor = textContentColor,
				modifier = Modifier
					.widthIn(min = 280.dp, max = 560.dp)
					.border(1.dp, MaterialTheme.colorScheme.outlineVariant, consoleShape)
					.consoleCropMarks(MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)),
			) {
				Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
					Row(
						modifier = Modifier.fillMaxWidth(),
						verticalAlignment = Alignment.CenterVertically,
					) {
						Text(
							text = "[ DIALOG ]",
							style = MaterialTheme.typography.labelSmall,
							color = MaterialTheme.colorScheme.primary,
							fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
						)
						Spacer(Modifier.weight(1f))
						Text(
							text = "[ ESC ]",
							style = MaterialTheme.typography.labelSmall,
							color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
							fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
						)
					}
					Spacer(Modifier.size(width = 0.dp, height = 6.dp))
					ConsoleRule()
					Spacer(Modifier.size(width = 0.dp, height = 12.dp))
					icon?.let {
						CompositionLocalProvider(LocalContentColor provides iconContentColor) {
							Box(modifier = Modifier.padding(bottom = 12.dp)) { it() }
						}
					}
					title?.let {
						CompositionLocalProvider(LocalContentColor provides titleContentColor) {
							ProvideTextStyle(MaterialTheme.typography.headlineSmall) {
								Box(modifier = Modifier.padding(bottom = 10.dp)) { it() }
							}
						}
					}
					text?.let {
						CompositionLocalProvider(LocalContentColor provides textContentColor) {
							ProvideTextStyle(MaterialTheme.typography.bodyMedium) { it() }
						}
					}
					Row(
						modifier = Modifier
							.fillMaxWidth()
							.padding(top = 18.dp),
						horizontalArrangement = Arrangement.End,
						verticalAlignment = Alignment.CenterVertically,
					) {
						Text(
							text = ">",
							style = MaterialTheme.typography.labelLarge,
							color = MaterialTheme.colorScheme.primary,
							fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
						)
						Spacer(Modifier.weight(1f))
						dismissButton?.let {
							ConsoleDialogAction(accent = false) { it() }
							Spacer(modifier = Modifier.width(8.dp))
						}
						ConsoleDialogAction(accent = true) { confirmButton() }
					}
				}
			}
		}
		return
	}
	// The common case says "the theme's container", which on a page is a
	// raised tan panel; a page's dialog is a sheet of the same paper with a
	// rule around it. An explicit colour from a call site is still honoured.
	val pageContainer = if (containerColor == AlertDialogDefaults.containerColor) {
		MaterialTheme.colorScheme.background
	} else {
		containerColor
	}
	val pageShape = RoundedCornerShape(LocalWorkbenchCorners.current.sheet)
	BasicAlertDialog(
		onDismissRequest = onDismissRequest,
		properties = properties,
		modifier = modifier,
	) {
		Surface(
			shape = pageShape,
			color = pageContainer,
			contentColor = textContentColor,
			modifier = Modifier
				.widthIn(min = 280.dp, max = 560.dp)
				.border(
					1.dp,
					workbenchHairline(LocalWorkbenchSkin.current, MaterialTheme.colorScheme.outline),
					pageShape,
				)
				.then(
					if (LocalWorkbenchComposition.current == WorkbenchComposition.Console) {
						Modifier.consoleCropMarks(
							MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
						)
					} else {
						Modifier
					},
				),
		) {
			Column(modifier = Modifier.padding(horizontal = 24.dp, vertical = 20.dp)) {
				icon?.let {
					CompositionLocalProvider(LocalContentColor provides iconContentColor) {
						Box(modifier = Modifier.padding(bottom = 12.dp)) { it() }
					}
				}
				title?.let {
					CompositionLocalProvider(LocalContentColor provides titleContentColor) {
						ProvideTextStyle(MaterialTheme.typography.headlineSmall) {
							Box(modifier = Modifier.padding(bottom = 10.dp)) { it() }
						}
					}
				}
				text?.let {
					CompositionLocalProvider(LocalContentColor provides textContentColor) {
						ProvideTextStyle(MaterialTheme.typography.bodyMedium) { it() }
					}
				}
				Row(
					modifier = Modifier
						.fillMaxWidth()
						.padding(top = 18.dp),
					horizontalArrangement = Arrangement.End,
					verticalAlignment = Alignment.CenterVertically,
				) {
					dismissButton?.invoke()
					if (dismissButton != null) Spacer(modifier = Modifier.width(8.dp))
					confirmButton()
				}
			}
		}
	}
}
