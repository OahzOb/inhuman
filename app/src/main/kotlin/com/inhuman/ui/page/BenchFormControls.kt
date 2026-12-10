package com.inhuman.ui.page

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.SelectableChipColors
import androidx.compose.material3.SelectableChipElevation
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import com.inhuman.core.design.LocalWorkbenchComposition
import com.inhuman.core.design.WorkbenchSwitch
import com.inhuman.core.design.LocalWorkbenchCorners
import com.inhuman.core.design.WorkbenchComposition
import com.inhuman.core.design.workbenchHairline
import androidx.compose.ui.graphics.takeOrElse

/** Internal: the page's form-field palette follows the theme, not call sites. */
private val pageUnfocusedInk: Color
	@Composable get() = MaterialTheme.colorScheme.onSurfaceVariant

/**
 * The app's text field, drawn two ways.
 *
 * The workbench arrangement is Material's `OutlinedTextField` unchanged; the
 * page arrangement is a ruled writing line: a label above the first row, the
 * value set on the reading face, and a single hairline instead of a box. The
 * signatures mirror both Material overloads, so a screen switches by changing
 * its import and its call sites do not move.
 */
@Composable
fun BenchOutlinedTextField(
	value: String,
	onValueChange: (String) -> Unit,
	modifier: Modifier = Modifier,
	enabled: Boolean = true,
	readOnly: Boolean = false,
	textStyle: TextStyle = LocalTextStyle.current,
	label: (@Composable () -> Unit)? = null,
	placeholder: (@Composable () -> Unit)? = null,
	leadingIcon: (@Composable () -> Unit)? = null,
	trailingIcon: (@Composable () -> Unit)? = null,
	prefix: (@Composable () -> Unit)? = null,
	suffix: (@Composable () -> Unit)? = null,
	supportingText: (@Composable () -> Unit)? = null,
	isError: Boolean = false,
	visualTransformation: VisualTransformation = VisualTransformation.None,
	keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
	keyboardActions: KeyboardActions = KeyboardActions.Default,
	singleLine: Boolean = false,
	maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
	minLines: Int = 1,
	interactionSource: androidx.compose.foundation.interaction.MutableInteractionSource? = null,
	shape: Shape = OutlinedTextFieldDefaults.shape,
	colors: TextFieldColors = OutlinedTextFieldDefaults.colors(),
) {
	if (LocalWorkbenchComposition.current != WorkbenchComposition.Page) {
		androidx.compose.material3.OutlinedTextField(
			value = value,
			onValueChange = onValueChange,
			modifier = modifier,
			enabled = enabled,
			readOnly = readOnly,
			textStyle = textStyle,
			label = label,
			placeholder = placeholder,
			leadingIcon = leadingIcon,
			trailingIcon = trailingIcon,
			prefix = prefix,
			suffix = suffix,
			supportingText = supportingText,
			isError = isError,
			visualTransformation = visualTransformation,
			keyboardOptions = keyboardOptions,
			keyboardActions = keyboardActions,
			singleLine = singleLine,
			maxLines = maxLines,
			minLines = minLines,
			interactionSource = interactionSource,
			shape = shape,
			colors = colors,
		)
		return
	}
	PageField(
		modifier = modifier,
		enabled = enabled,
		label = label,
		supportingText = supportingText,
		isError = isError,
	) {
		BasicTextField(
			value = value,
			onValueChange = onValueChange,
			modifier = Modifier.fillMaxWidth(),
			enabled = enabled,
			readOnly = readOnly,
			textStyle = textStyle.copy(
				color = if (textStyle.color == Color.Unspecified) MaterialTheme.colorScheme.onSurface else textStyle.color,
			),
			visualTransformation = visualTransformation,
			keyboardOptions = keyboardOptions,
			keyboardActions = keyboardActions,
			singleLine = singleLine,
			maxLines = maxLines,
			minLines = minLines,
			interactionSource = interactionSource,
			cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
			decorationBox = { field ->
				PageFieldDecoration(
					enabled = enabled,
					leadingIcon = leadingIcon,
					trailingIcon = trailingIcon,
					prefix = prefix,
					suffix = suffix,
					placeholder = placeholder,
					showPlaceholder = value.isEmpty(),
					isError = isError,
					field = field,
				)
			},
		)
	}
}

/** The `TextFieldValue` overload, mirrored for the same import-switch trick. */
@Composable
fun BenchOutlinedTextField(
	value: androidx.compose.ui.text.input.TextFieldValue,
	onValueChange: (androidx.compose.ui.text.input.TextFieldValue) -> Unit,
	modifier: Modifier = Modifier,
	enabled: Boolean = true,
	readOnly: Boolean = false,
	textStyle: TextStyle = LocalTextStyle.current,
	label: (@Composable () -> Unit)? = null,
	placeholder: (@Composable () -> Unit)? = null,
	leadingIcon: (@Composable () -> Unit)? = null,
	trailingIcon: (@Composable () -> Unit)? = null,
	prefix: (@Composable () -> Unit)? = null,
	suffix: (@Composable () -> Unit)? = null,
	supportingText: (@Composable () -> Unit)? = null,
	isError: Boolean = false,
	visualTransformation: VisualTransformation = VisualTransformation.None,
	keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
	keyboardActions: KeyboardActions = KeyboardActions.Default,
	singleLine: Boolean = false,
	maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
	minLines: Int = 1,
	interactionSource: androidx.compose.foundation.interaction.MutableInteractionSource? = null,
	shape: Shape = OutlinedTextFieldDefaults.shape,
	colors: TextFieldColors = OutlinedTextFieldDefaults.colors(),
) {
	if (LocalWorkbenchComposition.current != WorkbenchComposition.Page) {
		androidx.compose.material3.OutlinedTextField(
			value = value,
			onValueChange = onValueChange,
			modifier = modifier,
			enabled = enabled,
			readOnly = readOnly,
			textStyle = textStyle,
			label = label,
			placeholder = placeholder,
			leadingIcon = leadingIcon,
			trailingIcon = trailingIcon,
			prefix = prefix,
			suffix = suffix,
			supportingText = supportingText,
			isError = isError,
			visualTransformation = visualTransformation,
			keyboardOptions = keyboardOptions,
			keyboardActions = keyboardActions,
			singleLine = singleLine,
			maxLines = maxLines,
			minLines = minLines,
			interactionSource = interactionSource,
			shape = shape,
			colors = colors,
		)
		return
	}
	PageField(
		modifier = modifier,
		enabled = enabled,
		label = label,
		supportingText = supportingText,
		isError = isError,
	) {
		BasicTextField(
			value = value,
			onValueChange = onValueChange,
			modifier = Modifier.fillMaxWidth(),
			enabled = enabled,
			readOnly = readOnly,
			textStyle = textStyle.copy(
				color = if (textStyle.color == Color.Unspecified) MaterialTheme.colorScheme.onSurface else textStyle.color,
			),
			visualTransformation = visualTransformation,
			keyboardOptions = keyboardOptions,
			keyboardActions = keyboardActions,
			singleLine = singleLine,
			maxLines = maxLines,
			minLines = minLines,
			interactionSource = interactionSource,
			cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
			decorationBox = { field ->
				PageFieldDecoration(
					enabled = enabled,
					leadingIcon = leadingIcon,
					trailingIcon = trailingIcon,
					prefix = prefix,
					suffix = suffix,
					placeholder = placeholder,
					showPlaceholder = value.text.isEmpty(),
					isError = isError,
					field = field,
				)
			},
		)
	}
}

@Composable
private fun PageField(
	modifier: Modifier,
	enabled: Boolean,
	label: (@Composable () -> Unit)?,
	supportingText: (@Composable () -> Unit)?,
	isError: Boolean,
	field: @Composable () -> Unit,
) {
	val ink = if (enabled) {
		MaterialTheme.colorScheme.onBackground
	} else {
		MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
	}
	Column(modifier = modifier) {
		label?.let {
			CompositionLocalProvider(
				LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant,
			) {
				ProvideTextStyle(MaterialTheme.typography.labelMedium) {
					Box(modifier = Modifier.padding(bottom = 4.dp)) { it() }
				}
			}
		}
		CompositionLocalProvider(LocalContentColor provides ink) { field() }
		Spacer(
			Modifier
				.fillMaxWidth()
				.height(1.dp)
				.padding(top = 4.dp)
				.background(
					if (isError) {
						MaterialTheme.colorScheme.error
					} else {
						workbenchHairline(
							com.inhuman.core.design.LocalWorkbenchSkin.current,
							MaterialTheme.colorScheme.outline,
						)
					},
				),
		)
		supportingText?.let {
			CompositionLocalProvider(
				LocalContentColor provides if (isError) {
					MaterialTheme.colorScheme.error
				} else {
					MaterialTheme.colorScheme.onSurfaceVariant
				},
			) {
				ProvideTextStyle(MaterialTheme.typography.bodySmall) {
					Box(modifier = Modifier.padding(top = 4.dp)) { it() }
				}
			}
		}
	}
}

@Composable
private fun PageFieldDecoration(
	enabled: Boolean,
	leadingIcon: (@Composable () -> Unit)?,
	trailingIcon: (@Composable () -> Unit)?,
	prefix: (@Composable () -> Unit)?,
	suffix: (@Composable () -> Unit)?,
	placeholder: (@Composable () -> Unit)?,
	showPlaceholder: Boolean,
	isError: Boolean,
	field: @Composable () -> Unit,
) {
	Row(verticalAlignment = Alignment.CenterVertically) {
		leadingIcon?.let {
			Box(modifier = Modifier.padding(end = 8.dp)) { it() }
		}
		prefix?.let {
			CompositionLocalProvider(
				LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant,
			) {
				Box(modifier = Modifier.padding(end = 2.dp)) { it() }
			}
		}
		Box(modifier = Modifier.weight(1f)) {
			if (showPlaceholder && placeholder != null) {
				CompositionLocalProvider(
					LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant,
				) { placeholder() }
			}
			field()
		}
		suffix?.let {
			CompositionLocalProvider(
				LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant,
			) {
				Box(modifier = Modifier.padding(start = 2.dp)) { it() }
			}
		}
		trailingIcon?.let {
			Box(modifier = Modifier.padding(start = 8.dp)) { it() }
		}
	}
}

/**
 * The app's filter chip, drawn two ways.
 *
 * The workbench arrangement is Material's `FilterChip` unchanged; the page
 * arrangement is a printed tag: square, hairline border, accent text when
 * selected. Same `selected`/`onClick`/`label` contract; import-switched.
 */
@Composable
fun BenchFilterChip(
	selected: Boolean,
	onClick: () -> Unit,
	label: @Composable () -> Unit,
	modifier: Modifier = Modifier,
	enabled: Boolean = true,
	leadingIcon: (@Composable () -> Unit)? = null,
	trailingIcon: (@Composable () -> Unit)? = null,
	shape: Shape = FilterChipDefaults.shape,
	colors: SelectableChipColors = FilterChipDefaults.filterChipColors(),
	elevation: SelectableChipElevation? = FilterChipDefaults.filterChipElevation(),
	border: BorderStroke? = FilterChipDefaults.filterChipBorder(enabled, selected),
	interactionSource: androidx.compose.foundation.interaction.MutableInteractionSource? = null,
) {
	if (LocalWorkbenchComposition.current != WorkbenchComposition.Page) {
		androidx.compose.material3.FilterChip(
			selected = selected,
			onClick = onClick,
			label = label,
			modifier = modifier,
			enabled = enabled,
			leadingIcon = leadingIcon,
			trailingIcon = trailingIcon,
			shape = shape,
			colors = colors,
			elevation = elevation,
			border = border,
			interactionSource = interactionSource,
		)
		return
	}
	if (LocalWorkbenchComposition.current == WorkbenchComposition.Console) {
		// A filter is a switch on a console panel: `[ label ]`, prompt ink when
		// on. No pill, no icon row -- the bracket is the whole affordance.
		val ink = when {
			!enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
			selected -> MaterialTheme.colorScheme.primary
			else -> MaterialTheme.colorScheme.onSurfaceVariant
		}
		Row(
			modifier = modifier
				.selectable(
					selected = selected,
					enabled = enabled,
					role = Role.Checkbox,
					onClick = onClick,
				)
				.padding(horizontal = 4.dp, vertical = 2.dp),
			verticalAlignment = Alignment.CenterVertically,
			horizontalArrangement = Arrangement.spacedBy(2.dp),
		) {
			Text(
				text = "[",
				style = MaterialTheme.typography.labelMedium,
				color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
				fontFamily = FontFamily.Monospace,
			)
			CompositionLocalProvider(LocalContentColor provides ink) {
				ProvideTextStyle(
					MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
				) {
					label()
				}
			}
			Text(
				text = "]",
				style = MaterialTheme.typography.labelMedium,
				color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
				fontFamily = FontFamily.Monospace,
			)
		}
		return
	}
	val tagShape = RoundedCornerShape(LocalWorkbenchCorners.current.chip)
	val ink = when {
		!enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
		selected -> MaterialTheme.colorScheme.primary
		else -> MaterialTheme.colorScheme.onSurfaceVariant
	}
	val rule = if (selected) {
		MaterialTheme.colorScheme.primary
	} else {
		workbenchHairline(
			com.inhuman.core.design.LocalWorkbenchSkin.current,
			MaterialTheme.colorScheme.outline,
		)
	}
	Row(
		modifier = modifier
			.selectable(
				selected = selected,
				enabled = enabled,
				role = Role.Checkbox,
				onClick = onClick,
			)
			.border(1.dp, rule, tagShape)
			.padding(horizontal = 10.dp, vertical = 6.dp),
		verticalAlignment = Alignment.CenterVertically,
		horizontalArrangement = Arrangement.spacedBy(6.dp),
	) {
		CompositionLocalProvider(LocalContentColor provides ink) {
			leadingIcon?.invoke()
			ProvideTextStyle(MaterialTheme.typography.labelMedium) { label() }
			trailingIcon?.invoke()
		}
	}
}
/**
 * The app's switch, drawn two ways: Material's pill in the workbench world, a
 * ruled slot with a square indicator on a page. Same state and callback.
 */
@Composable
fun BenchSwitch(
	checked: Boolean,
	onCheckedChange: ((Boolean) -> Unit)?,
	modifier: Modifier = Modifier,
	thumbContent: (@Composable () -> Unit)? = null,
	enabled: Boolean = true,
	colors: androidx.compose.material3.SwitchColors = androidx.compose.material3.SwitchDefaults.colors(),
	interactionSource: androidx.compose.foundation.interaction.MutableInteractionSource? = null,
) {
	// Both composition worlds draw their own switch; WorkbenchSwitch owns the
	// page slot and the console readout. Only the original world keeps Material.
	if (LocalWorkbenchComposition.current != WorkbenchComposition.Workbench) {
		WorkbenchSwitch(
			checked = checked,
			onCheckedChange = onCheckedChange,
			modifier = modifier,
			enabled = enabled,
		)
		return
	}
	androidx.compose.material3.Switch(
		checked = checked,
		onCheckedChange = onCheckedChange,
		modifier = modifier,
		thumbContent = thumbContent,
		enabled = enabled,
		colors = colors,
		interactionSource = interactionSource,
	)
	val accent = MaterialTheme.colorScheme.primary
	val ink = MaterialTheme.colorScheme.onSurfaceVariant
	val rule = if (checked) accent else MaterialTheme.colorScheme.outline
	Box(
		modifier = modifier
			.size(width = 44.dp, height = 24.dp)
			.border(1.dp, rule, RoundedCornerShape(1.dp))
			.then(
				if (onCheckedChange != null) {
					Modifier.toggleable(
						value = checked,
						enabled = enabled,
						role = Role.Switch,
						onValueChange = onCheckedChange,
					)
				} else {
					Modifier
				},
			)
			.padding(3.dp),
	) {
		Box(
			Modifier
				.align(if (checked) Alignment.CenterEnd else Alignment.CenterStart)
				.size(16.dp)
				.background(
					color = if (checked) accent else ink.copy(alpha = if (enabled) 1f else 0.4f),
					shape = RoundedCornerShape(1.dp),
				),
		) {
			thumbContent?.invoke()
		}
	}
}
