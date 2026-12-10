package com.inhuman.ui.chat

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.inhuman.ui.page.BenchAlertDialog as AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import com.inhuman.ui.page.BenchFilterChip as FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import com.inhuman.ui.page.BenchOutlinedTextField as OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.inhuman.R
import com.inhuman.core.ai.provider.comfy.ComfyProgress
import com.inhuman.ui.common.FlowRowCompat
import com.inhuman.ui.common.openWorkspaceFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Render an image on the user's ComfyUI server by hand.
 *
 * The point of this dialog is that the agent is not in the loop: pick a recipe,
 * type a prompt, press generate. It uses the same pipeline the `comfy_image`
 * tool uses, so a recipe that works here works there -- and it saves into the
 * open conversation's workspace, which is where the user can find it, attach it
 * and send it to the model later.
 *
 * Editing a recipe is deliberately *not* here: that lives in Settings, where a
 * mistake in the graph is a configuration change rather than a chat action.
 */
@Composable
internal fun ComfyRenderDialog(
	workspaceId: String?,
	loadRecipes: suspend () -> List<ComfyRecipeSummary>,
	/** Workspace images the dialog may offer as an input. */
	loadImages: suspend () -> List<String> = { emptyList() },
	onRender: suspend (ComfyManualRequest, (ComfyProgress) -> Unit) ->
		Result<ChatViewModel.ComfyManualImage>,
	/**
	 * Writes a preview into the workspace at [path] (null = the default location).
	 *
	 * A render is kept in memory until the user answers: no file, no quota, no workspace
	 * change. Iterating on a prompt used to leave a folder of rejects behind.
	 */
	onSave: suspend (ChatViewModel.ComfyManualImage, String?) ->
		Result<ChatViewModel.ComfyManualImage>,
	onDismiss: () -> Unit,
	/**
	 * Values copied from an agent's `comfy_image` call, when the dialog was opened
	 * from one. The recipe, prompt and size are editable like any other entry.
	 */
	initial: ComfyManualSeed? = null,
) {
	val scope = rememberCoroutineScope()
	val context = LocalContext.current
	var recipes by remember { mutableStateOf<List<ComfyRecipeSummary>>(emptyList()) }
	var loaded by remember { mutableStateOf(false) }
	var recipe by remember { mutableStateOf(initial?.recipe.orEmpty()) }
	var prompt by remember { mutableStateOf(initial?.prompt.orEmpty()) }
	var size by remember { mutableStateOf(initial?.size.orEmpty()) }
	var seedText by remember { mutableStateOf(initial?.seed?.toString().orEmpty()) }
	var negative by remember { mutableStateOf(initial?.negative.orEmpty()) }
	var checkpoint by remember { mutableStateOf(initial?.checkpoint.orEmpty()) }
	var checkpoint2 by remember { mutableStateOf(initial?.secondCheckpoint.orEmpty()) }
	var lora by remember { mutableStateOf(initial?.lora.orEmpty()) }
	var loraStrength by remember { mutableStateOf(initial?.loraStrength?.toString().orEmpty()) }
	var steps by remember { mutableStateOf(initial?.steps?.toString().orEmpty()) }
	var cfg by remember { mutableStateOf(initial?.cfg?.toString().orEmpty()) }
	var outputPath by remember { mutableStateOf(initial?.path.orEmpty()) }
	var busy by remember { mutableStateOf(false) }
	var saved by remember { mutableStateOf<ChatViewModel.ComfyManualImage?>(null) }
	// A render that exists only in memory, and its decoded copy for the thumbnail. Both are
	// cleared by 放弃 and by the dialog closing.
	var preview by remember { mutableStateOf<ChatViewModel.ComfyManualImage?>(null) }
	var previewBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
	LaunchedEffect(preview) {
		val data = preview?.data
		previewBitmap = if (data == null) {
			null
		} else {
			withContext(Dispatchers.Default) {
				runCatching {
					android.graphics.BitmapFactory.decodeByteArray(data, 0, data.size)
						?.asImageBitmap()
				}.getOrNull()
			}
		}
	}
	var error by remember { mutableStateOf<String?>(null) }
	var reloadKey by remember { mutableLongStateOf(0L) }
	var images by remember { mutableStateOf<List<String>>(emptyList()) }
	var inputImage by remember { mutableStateOf(initial?.image) }
	var imagesOpen by remember { mutableStateOf(false) }
	var progress by remember { mutableStateOf<ComfyProgress?>(null) }

	LaunchedEffect(Unit) {
		images = runCatching { loadImages() }.getOrDefault(emptyList())
	}

	LaunchedEffect(reloadKey) {
		val list = runCatching { loadRecipes() }.getOrDefault(emptyList())
		recipes = list
		loaded = true
		if (recipe.isBlank() || list.none { it.name == recipe }) {
			recipe = list.firstOrNull()?.name.orEmpty()
		}
		Unit
	}

	AlertDialog(
		onDismissRequest = { if (!busy) onDismiss() },
		title = { Text(stringResource(R.string.chat_comfy_render_title)) },
		text = {
			Column(
				modifier = Modifier
					.fillMaxWidth()
					.heightIn(max = 460.dp)
					.verticalScroll(rememberScrollState()),
				verticalArrangement = Arrangement.spacedBy(10.dp),
			) {
				Text(
					text = stringResource(R.string.chat_comfy_render_body),
					style = MaterialTheme.typography.bodySmall,
					color = MaterialTheme.colorScheme.onSurfaceVariant,
				)
				if (loaded && recipes.isEmpty()) {
					Text(
						text = stringResource(R.string.chat_comfy_no_recipes),
						style = MaterialTheme.typography.bodySmall,
						color = MaterialTheme.colorScheme.error,
					)
				}
				if (recipes.isNotEmpty()) {
					Text(
						text = stringResource(R.string.chat_comfy_recipe),
						style = MaterialTheme.typography.labelLarge,
						color = MaterialTheme.colorScheme.onSurfaceVariant,
					)
					FlowRowCompat {
						recipes.filter { it.problem == null }.forEach { summary ->
							FilterChip(
								selected = summary.name == recipe,
								enabled = !busy,
								onClick = { recipe = summary.name },
								label = { Text(summary.name) },
							)
						}
					}
				}
				OutlinedTextField(
					value = prompt,
					onValueChange = { prompt = it },
					modifier = Modifier.fillMaxWidth(),
					label = { Text(stringResource(R.string.chat_image_prompt)) },
					minLines = 3,
					enabled = !busy,
				)
				// What the copied call used that this form cannot reproduce. Saying it is
				// the difference between "edited the agent's render" and "got a different
				// image and did not know why".
				initial?.unavailable?.takeIf { it.isNotEmpty() }?.let { missing ->
					Text(
						text = stringResource(
							R.string.chat_comfy_copied_without,
							missing.joinToString(", "),
						),
						style = MaterialTheme.typography.bodySmall,
						color = MaterialTheme.colorScheme.onSurfaceVariant,
					)
				}
				OutlinedTextField(
					value = size,
					onValueChange = { size = it },
					modifier = Modifier.fillMaxWidth(),
					label = { Text(stringResource(R.string.chat_comfy_size)) },
					supportingText = { Text(stringResource(R.string.chat_comfy_size_hint)) },
					singleLine = true,
					enabled = !busy,
				)
				// Everything the tool takes, so a copied call renders the same image.
				// Empty means "whatever the recipe binds", which is what blank did before.
				OutlinedTextField(
					value = negative,
					onValueChange = { negative = it },
					modifier = Modifier.fillMaxWidth(),
					label = { Text(stringResource(R.string.chat_comfy_negative)) },
					minLines = 2,
					enabled = !busy,
				)
				Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
					OutlinedTextField(
						value = steps,
						onValueChange = { steps = it },
						modifier = Modifier.weight(1f),
						label = { Text(stringResource(R.string.chat_comfy_steps)) },
						singleLine = true,
						enabled = !busy,
					)
					OutlinedTextField(
						value = cfg,
						onValueChange = { cfg = it },
						modifier = Modifier.weight(1f),
						label = { Text(stringResource(R.string.chat_comfy_cfg)) },
						singleLine = true,
						enabled = !busy,
					)
				}
				OutlinedTextField(
					value = checkpoint,
					onValueChange = { checkpoint = it },
					modifier = Modifier.fillMaxWidth(),
					label = { Text(stringResource(R.string.chat_comfy_checkpoint)) },
					singleLine = true,
					enabled = !busy,
				)
				OutlinedTextField(
					value = checkpoint2,
					onValueChange = { checkpoint2 = it },
					modifier = Modifier.fillMaxWidth(),
					label = { Text(stringResource(R.string.chat_comfy_checkpoint2)) },
					singleLine = true,
					enabled = !busy,
				)
				Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
					OutlinedTextField(
						value = lora,
						onValueChange = { lora = it },
						modifier = Modifier.weight(1f),
						label = { Text(stringResource(R.string.chat_comfy_lora)) },
						singleLine = true,
						enabled = !busy,
					)
					OutlinedTextField(
						value = loraStrength,
						onValueChange = { loraStrength = it },
						modifier = Modifier.weight(1f),
						label = { Text(stringResource(R.string.chat_comfy_lora_strength)) },
						singleLine = true,
						enabled = !busy,
					)
				}
				OutlinedTextField(
					value = outputPath,
					onValueChange = { outputPath = it },
					modifier = Modifier.fillMaxWidth(),
					label = { Text(stringResource(R.string.chat_comfy_output_path)) },
					singleLine = true,
					enabled = !busy,
				)
				OutlinedTextField(
					value = seedText,
					onValueChange = { seedText = it.filter(Char::isDigit) },
					modifier = Modifier.fillMaxWidth(),
					label = { Text(stringResource(R.string.chat_comfy_seed)) },
					supportingText = { Text(stringResource(R.string.chat_comfy_seed_hint)) },
					singleLine = true,
					enabled = !busy,
				)
				if (busy) {
					val current = progress
					Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
						Row(
							verticalAlignment = Alignment.CenterVertically,
							horizontalArrangement = Arrangement.spacedBy(10.dp),
						) {
							CircularProgressIndicator(strokeWidth = 2.dp)
							Text(stringResource(R.string.chat_generating))
						}
						// The bar is the point: a render can take half a minute and
						// "it is doing something" is not the same as "it is 40% through
						// step 11 of 28". Queued is indeterminate because the server
						// has not started this job yet, and the line under it says
						// where it stands.
						val fraction = current?.percent?.let { it / 100f }
						if (fraction != null) {
							LinearProgressIndicator(
								progress = { fraction },
								modifier = Modifier.fillMaxWidth(),
							)
						} else {
							LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
						}
						Text(
							text = when {
								current == null -> stringResource(R.string.chat_comfy_progress_running)
								current.phase == ComfyProgress.Phase.Queued ->
									stringResource(R.string.chat_comfy_progress_queued, current.value)
								current.percent != null -> stringResource(
									R.string.chat_comfy_progress_step,
									current.value,
									current.max,
									current.percent ?: 0,
								)
								current.phase == ComfyProgress.Phase.Finishing ->
									stringResource(R.string.chat_comfy_progress_finishing)
								else -> stringResource(R.string.chat_comfy_progress_running)
							},
							style = MaterialTheme.typography.labelSmall,
							color = MaterialTheme.colorScheme.onSurfaceVariant,
						)
					}
				}
				// The input image, for an img2img or upscale recipe: the same
				// workspace file the tool would take as image=.
				Text(
					text = stringResource(R.string.chat_comfy_input_image),
					style = MaterialTheme.typography.labelLarge,
					color = MaterialTheme.colorScheme.onSurfaceVariant,
				)
				Text(
					text = inputImage ?: stringResource(R.string.chat_comfy_input_none),
					style = MaterialTheme.typography.bodySmall,
					color = MaterialTheme.colorScheme.onSurface,
					fontFamily = FontFamily.Monospace,
				)
				Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
					TextButton(onClick = { imagesOpen = !imagesOpen }, enabled = !busy) {
						Text(stringResource(R.string.chat_comfy_input_pick))
					}
					if (inputImage != null) {
						TextButton(
							onClick = { inputImage = null },
							enabled = !busy,
						) { Text(stringResource(R.string.chat_comfy_input_clear)) }
					}
				}
				if (imagesOpen) {
					if (images.isEmpty()) {
						Text(
							text = stringResource(R.string.chat_comfy_input_empty),
							style = MaterialTheme.typography.bodySmall,
							color = MaterialTheme.colorScheme.onSurfaceVariant,
						)
					}
					Column(modifier = Modifier.heightIn(max = 180.dp).verticalScroll(rememberScrollState())) {
						images.forEach { path ->
							Text(
								text = path,
								style = MaterialTheme.typography.bodySmall,
								color = MaterialTheme.colorScheme.onSurface,
								fontFamily = FontFamily.Monospace,
								modifier = Modifier
									.fillMaxWidth()
									.clickable {
										inputImage = path
										imagesOpen = false
									}
									.padding(vertical = 6.dp),
							)
						}
					}
				}

				preview?.let { image ->
					previewBitmap?.let { bitmap ->
						Image(
							bitmap = bitmap,
							contentDescription = null,
							modifier = Modifier
								.fillMaxWidth()
								.heightIn(max = 280.dp),
							contentScale = ContentScale.Fit,
						)
					}
					Text(
						text = stringResource(
							R.string.chat_comfy_preview,
							image.width,
							image.height,
							image.seconds,
							image.seed,
						),
						style = MaterialTheme.typography.bodySmall,
					)
					// The question the dialog exists to ask. Nothing has been written yet, so
					// 放弃 costs nothing -- not a file, not a quota byte, not an undo.
					Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
						TextButton(
							enabled = !busy,
							onClick = {
								busy = true
								error = null
								scope.launch {
									val path = outputPath.trim().takeIf { it.isNotBlank() }
									onSave(image, path).fold(
										onSuccess = {
											saved = it
											preview = null
											busy = false
										},
										onFailure = {
											error = it.message ?: "save failed"
											busy = false
										},
									)
								}
							},
						) { Text(stringResource(R.string.chat_comfy_keep)) }
						TextButton(
							enabled = !busy,
							onClick = { preview = null },
						) { Text(stringResource(R.string.chat_comfy_discard)) }
					}
				}
				saved?.let { image ->
					Text(
						text = stringResource(
							R.string.chat_comfy_saved,
							image.relativePath,
							image.width,
							image.height,
							image.seconds,
							image.seed,
						),
					)
					workspaceId?.let { id ->
						TextButton(onClick = {
							openWorkspaceFile(context, id, image.relativePath, "image/png")
						}) { Text(stringResource(R.string.chat_open)) }
					}
				}
				error?.let {
					Text(it, color = MaterialTheme.colorScheme.error)
				}
			}
		},
		confirmButton = {
			TextButton(
				enabled = recipe.isNotBlank() && !busy,
				onClick = {
					busy = true
					error = null
					saved = null
					preview = null
					scope.launch {
						onRender(
						ComfyManualRequest(
							prompt = prompt.trim(),
							recipe = recipe,
							size = size.trim().takeIf { it.isNotBlank() },
							seed = seedText.trim().toLongOrNull(),
							image = inputImage,
							negative = negative.trim().takeIf { it.isNotBlank() },
							checkpoint = checkpoint.trim().takeIf { it.isNotBlank() },
							secondCheckpoint = checkpoint2.trim().takeIf { it.isNotBlank() },
							lora = lora.trim().takeIf { it.isNotBlank() },
							loraStrength = loraStrength.trim().toDoubleOrNull(),
							steps = steps.trim().toIntOrNull(),
							cfg = cfg.trim().toDoubleOrNull(),
							path = outputPath.trim().takeIf { it.isNotBlank() },
						),
						{ progress = it },
						).fold(
							onSuccess = {
								preview = it
								busy = false
							},
							onFailure = {
								error = it.message ?: "render failed"
								busy = false
							},
						)
					}
				},
			) { Text(stringResource(R.string.common_generate)) }
		},
		dismissButton = {
			TextButton(onClick = onDismiss, enabled = !busy) {
				Text(stringResource(R.string.common_cancel))
			}
		},
	)
}
