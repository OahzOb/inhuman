package com.inhuman.core.design

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The app's wordmark.
 *
 * Lowercase and monospaced rather than a logo image: it is a working tool, and
 * the letterspacing is enough to make the name feel intentional without adding
 * an asset that has to be redrawn at every size.
 */
@Composable
fun Wordmark(
	modifier: Modifier = Modifier,
	size: Int = 20,
	color: Color = MaterialTheme.colorScheme.onBackground,
) {
	Row(
		modifier = modifier,
		verticalAlignment = Alignment.CenterVertically,
		horizontalArrangement = Arrangement.spacedBy(7.dp),
	) {
		Text(
			text = "inhuman",
			fontFamily = FontFamily.Monospace,
			fontWeight = FontWeight.Bold,
			fontSize = size.sp,
			letterSpacing = 1.2.sp,
			color = color,
		)
		Box(
			modifier = Modifier
				.size(4.dp)
				.clip(CircleShape)
				.background(MaterialTheme.colorScheme.primary),
		)
	}
}

/** A small uppercase label, for section codes and metadata. */
@Composable
fun Eyebrow(
	text: String,
	modifier: Modifier = Modifier,
	color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
	if (LocalWorkbenchComposition.current == WorkbenchComposition.Console) {
		// A section label is a channel tag on a screen: brackets, monospace and
		// a faint phosphor glow. Page keeps the printed small caps; this is the
		// one line every non-chat console screen shares.
		Text(
			text = "[ ${text.uppercase()} ]",
			modifier = modifier,
			style = MaterialTheme.typography.labelSmall.copy(
				shadow = androidx.compose.ui.graphics.Shadow(
					color = color.copy(alpha = 0.6f),
					blurRadius = 8f,
				),
			),
			color = color,
			fontFamily = FontFamily.Monospace,
		)
		return
	}
	Text(
		text = text.uppercase(),
		modifier = modifier,
		style = MaterialTheme.typography.labelMedium,
		color = color,
	)
}

/**
 * A one-pixel rule that does not rely on elevation.
 *
 * The default ink is the outline slot at the skin's hairline strength: softer
 * on Manuscript, crisper on Instrument, the original 55% on Workbench. It is
 * an alpha over the checked outline colour, never a colour of its own, so no
 * skin can turn a rule into text.
 */
@Composable
fun Hairline(
	modifier: Modifier = Modifier,
	color: Color = Color.Unspecified,
) {
	val ink = if (color == Color.Unspecified) {
		workbenchHairline(LocalWorkbenchSkin.current, MaterialTheme.colorScheme.outline)
	} else {
		color
	}
	Box(
		modifier = modifier
			.fillMaxWidth()
			.height(1.dp)
			.background(ink),
	)
}

/** A live/status dot, sized so it reads at a glance without becoming decoration. */
@Composable
fun StatusDot(
	color: Color,
	modifier: Modifier = Modifier,
	size: Dp = 6.dp,
) {
	Box(
		modifier = modifier
			.size(size)
			.clip(CircleShape)
			.background(color),
	)
}

/**
 * A faint measurement grid for otherwise empty canvases, over the skin's
 * material.
 *
 * It is deliberately almost invisible: the point is to give a large tablet
 * empty state a sense of place, not to become wallpaper. The lines are drawn
 * from the top-left so they align between the home rail and the chat welcome;
 * the step is the skin's. The material beneath -- paper grain for Manuscript,
 * scanlines for Instrument -- comes from the outline colour at hairline-grade
 * alpha, the same rule the scene textures follow: a blend of checked colours
 * too faint to read as content, so no material can lower a contrast floor.
 */
@Composable
fun WorkbenchGrid(
	modifier: Modifier = Modifier,
	step: Dp? = null,
) {
	val skin = LocalWorkbenchSkin.current
	val effectiveStep = step ?: workbenchTexture(skin).gridStep
	val material = workbenchIdentity(skin).material
	val ink = MaterialTheme.colorScheme.outlineVariant
	val line = ink.copy(alpha = 0.12f)
	// Bold enough to be seen at a glance, still hairline-grade: 16% of the
	// outline colour over the ground cannot read as content or lower any
	// text floor.
	val grain = ink.copy(alpha = 0.16f)
	Canvas(modifier) {
		// The skin's material first, so the grid lines sit on top of it.
		when (material) {
			WorkbenchMaterial.None -> {}
			WorkbenchMaterial.Grain -> {
				val dotStep = 12.dp.toPx()
				var gy = 0
				var y = 0f
				while (y < size.height) {
					var gx = 0
					var x = 0f
					while (x < size.width) {
						// A deterministic scatter: no randomness per frame, and
						// the same field on every canvas.
						if ((gx * 7 + gy * 13) % 5 == 0) {
							drawCircle(grain, radius = 1.dp.toPx(), center = androidx.compose.ui.geometry.Offset(x, y))
						}
						gx++
						x += dotStep
					}
					gy++
					y += dotStep
				}
			}
			WorkbenchMaterial.Scanline -> {
				val rowStep = 9.dp.toPx()
				var y = 0f
				while (y < size.height) {
					drawLine(
						grain,
						start = androidx.compose.ui.geometry.Offset(0f, y),
						end = androidx.compose.ui.geometry.Offset(size.width, y),
						strokeWidth = 1f,
					)
					y += rowStep
				}
			}
		}
		val px = effectiveStep.toPx()
		var x = 0f
		while (x < size.width) {
			drawLine(line, start = androidx.compose.ui.geometry.Offset(x, 0f), end = androidx.compose.ui.geometry.Offset(x, size.height), strokeWidth = 1f)
			x += px
		}
		var y = 0f
		while (y < size.height) {
			drawLine(line, start = androidx.compose.ui.geometry.Offset(0f, y), end = androidx.compose.ui.geometry.Offset(size.width, y), strokeWidth = 1f)
			y += px
		}
	}
}

/**
 * A section heading in the settings/assistant surfaces.
 *
 * The code is the small mono line above the title. It is useful for scanning:
 * the eye finds `01 / MODEL` faster than it finds a sentence.
 */
@Composable
fun SectionHeading(
	code: String,
	title: String,
	modifier: Modifier = Modifier,
	detail: String? = null,
) {
	// A world is arrangement: the page prints its section head as an accent
	// code over a headline -- the same two strings, a different document.
	val page = LocalWorkbenchComposition.current == WorkbenchComposition.Page
	Column(
		modifier = modifier.fillMaxWidth(),
		verticalArrangement = Arrangement.spacedBy(if (page) 6.dp else 4.dp),
	) {
		Eyebrow(
			text = code,
			color = if (page) {
				MaterialTheme.colorScheme.primary
			} else {
				MaterialTheme.colorScheme.onSurfaceVariant
			},
		)
		Text(
			text = title,
			style = if (page) {
				MaterialTheme.typography.headlineSmall
			} else {
				MaterialTheme.typography.titleLarge
			},
			color = MaterialTheme.colorScheme.onBackground,
		)
		detail?.let {
			Text(
				text = it,
				style = MaterialTheme.typography.bodyMedium,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
			)
		}
	}
}

/**
 * A switch with an explicit thumb/track contrast contract.
 *
 * The Material default derives the checked thumb from `onPrimary`. In this
 * palette that is deliberately a dark ink in the dark scheme and warm paper in
 * the light one, so on some surfaces the thumb can read as part of the track.
 * The working rule here is simpler: the thumb is always the app background, the
 * track is the signal accent, and the border is the accent. That is legible in
 * both schemes and stays legible if the accent changes.
 */
@Composable
fun WorkbenchSwitch(
	checked: Boolean,
	onCheckedChange: ((Boolean) -> Unit)?,
	modifier: Modifier = Modifier,
	enabled: Boolean = true,
) {
	if (LocalWorkbenchComposition.current == WorkbenchComposition.Console) {
		// A console's switch is a readout, not a track: the state is the label.
		val accent = MaterialTheme.colorScheme.primary
		val ink = MaterialTheme.colorScheme.onSurfaceVariant
		val on = checked && enabled
		Text(
			text = if (checked) "[ ON ]" else "[ OFF ]",
			modifier = modifier.then(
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
			),
			style = MaterialTheme.typography.labelMedium,
			color = if (on) accent else ink,
		)
		return
	}

	if (LocalWorkbenchComposition.current == WorkbenchComposition.Page) {
		// A page's switch is a printed toggle: a ruled slot with a square
		// indicator, accent when on. Same checked state and same callback.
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
			)
		}
		return
	}
	Switch(
		checked = checked,
		onCheckedChange = onCheckedChange,
		modifier = modifier,
		enabled = enabled,
		colors = SwitchDefaults.colors(
			checkedThumbColor = MaterialTheme.colorScheme.background,
			checkedTrackColor = MaterialTheme.colorScheme.primary,
			checkedBorderColor = MaterialTheme.colorScheme.primary,
			uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
			uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant,
			uncheckedBorderColor = MaterialTheme.colorScheme.outline,
		),
	)
}

/** A compact label/value pair used in the home rail and chat welcome. */
@Composable
fun MetaLine(
	label: String,
	value: String,
	modifier: Modifier = Modifier,
) {
	Row(
		modifier = modifier.fillMaxWidth(),
		verticalAlignment = Alignment.Top,
	) {
		Text(
			text = label.uppercase(),
			modifier = Modifier.width(108.dp),
			style = MaterialTheme.typography.labelSmall,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
		)
		Text(
			text = value,
			modifier = Modifier.weight(1f),
			style = MaterialTheme.typography.bodySmall,
			color = MaterialTheme.colorScheme.onSurface,
		)
	}
}

/** Breathing room used by the screen shells, not a general-purpose spacer. */
@Composable
fun ScreenTopSpace(height: Dp = 8.dp) {
	Spacer(Modifier.height(height))
}