package com.inhuman.ui.page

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
