package com.inhuman.ui.roleplay

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.inhuman.R
import com.inhuman.core.common.diag.Diag
import com.inhuman.core.engine.roleplay.RoleplayCard
import com.inhuman.core.engine.roleplay.RoleplayCardImages
import com.inhuman.core.engine.roleplay.RoleplayLimits
import com.inhuman.core.files.SessionWorkspace
import com.inhuman.core.files.WorkspaceTransfer
import com.inhuman.ui.chat.loadWorkspaceImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/**
 * A card's pictures: one portrait and a gallery, stored as workspace files.
 *
 * ## Why a copy in the workshop
 *
 * A content URI from the device picker is a permission, not a file: it can be
 * revoked, it does not travel with a backup, and it means nothing to another
 * device. The card therefore stores a **workspace-relative path** and the
 * picture itself is imported into the workshop under `rp/cards/<slug>/`, the
 * same home as the story folders. The image then survives the card editor, the
 * conversation, a rewind and a workspace export, and the app resolves it
 * through the ordinary workspace fence when it paints.
 *
 * The card's `avatar`/`gallery` fields are display data (see
 * [RoleplayCardImages]): they never enter the system message. The workshop is
 * app-owned material, not a capability: the user chose the pictures here.
 */
internal object CardImageFiles {

	/** Where a card's copies live, next to the story folders it is exported to. */
	const val ROOT: String = "rp/cards"

	/** The same 16 MiB ceiling the card import uses; a portrait is not a disk image. */
	const val MAX_BYTES: Long = 16L * 1024 * 1024

	private val UNSAFE = Regex("[\\\\/:*?\"<>|\\u0000-\\u001f]")

	/** A stable, safe folder name for one character's pictures. */
	fun folderFor(characterName: String): String {
		val cleaned = characterName.trim()
			.replace(UNSAFE, "-")
			.trim()
			.trim('.', ' ', '-')
			.take(60)
		return cleaned.ifBlank { "card" }
	}

	/** The extension the bytes really are, by signature; never the picker's MIME. */
	fun extensionOf(bytes: ByteArray): String? {
		if (bytes.size >= 8 &&
			bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
			bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte() &&
			bytes[4] == 0x0D.toByte() && bytes[5] == 0x0A.toByte() &&
			bytes[6] == 0x1A.toByte() && bytes[7] == 0x0A.toByte()
		) {
			return "png"
		}
		if (bytes.size >= 3 &&
			bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()
		) {
			return "jpg"
		}
		if (bytes.size >= 6) {
			val head = String(bytes, 0, 6, Charsets.US_ASCII)
			if (head == "GIF87a" || head == "GIF89a") return "gif"
		}
		if (bytes.size >= 12 &&
			String(bytes, 0, 4, Charsets.US_ASCII) == "RIFF" &&
			String(bytes, 8, 4, Charsets.US_ASCII) == "WEBP"
		) {
			return "webp"
		}
		return null
	}

	/** The portrait's path; a fixed name, so a replacement overwrites by meaning. */
	fun avatarPath(characterName: String, extension: String): String =
		"$ROOT/${folderFor(characterName)}/avatar.$extension"

	/** The first free gallery slot, so adding never overwrites another picture. */
	fun galleryPath(workspace: SessionWorkspace, characterName: String, extension: String): String? {
		val folder = "$ROOT/${folderFor(characterName)}"
		for (index in 1..RoleplayLimits.MAX_GALLERY) {
			val path = "$folder/gallery-$index.$extension"
			when (val resolved = workspace.resolve(path)) {
				is SessionWorkspace.Resolution.Rejected -> return null
				is SessionWorkspace.Resolution.Ok -> if (!resolved.file.exists()) return path
			}
		}
		return null
	}
}

/** Which slot an imported picture fills. */
internal enum class CardImageSlot { Avatar, Gallery }

/** The outcome of one import, small enough that the UI can name the failure. */
internal sealed interface CardImageImport {
	data class Ok(val path: String) : CardImageImport

	data class Failed(val reason: Reason) : CardImageImport

	enum class Reason { Unreadable, Unsupported, TooLarge, WriteFailed, Unavailable }
}

/**
 * Read one picked picture and copy it into the workshop.
 *
 * Blocking file and content-resolver work: the caller wraps it in
 * [Dispatchers.IO] (the card editor's view model does). Success is the
 * workspace-relative path the card should store; the bytes are already on disk
 * when this returns, and a failed import leaves no half file behind
 * ([WorkspaceTransfer] stages and renames).
 */
internal fun importCardImage(
	context: Context,
	workspace: SessionWorkspace,
	characterName: String,
	slot: CardImageSlot,
	uri: Uri,
): CardImageImport {
	val stream = runCatching { context.contentResolver.openInputStream(uri) }
		.onFailure { Diag.w("card", "image pick could not be opened ${it.javaClass.simpleName}") }
		.getOrNull() ?: return CardImageImport.Failed(CardImageImport.Reason.Unreadable)

	val bytes = stream.use { input ->
		val output = ByteArrayOutputStream()
		val buffer = ByteArray(64 * 1024)
		try {
			while (true) {
				val read = input.read(buffer)
				if (read < 0) break
				if (output.size().toLong() + read > CardImageFiles.MAX_BYTES) {
					return CardImageImport.Failed(CardImageImport.Reason.TooLarge)
				}
				output.write(buffer, 0, read)
			}
		} catch (failure: Exception) {
			Diag.w("card", "image pick could not be read ${failure.javaClass.simpleName}")
			return CardImageImport.Failed(CardImageImport.Reason.Unreadable)
		}
		output.toByteArray()
	}
	if (bytes.isEmpty()) return CardImageImport.Failed(CardImageImport.Reason.Unreadable)

	val extension = CardImageFiles.extensionOf(bytes)
		?: return CardImageImport.Failed(CardImageImport.Reason.Unsupported)
	val path = when (slot) {
		CardImageSlot.Avatar -> CardImageFiles.avatarPath(characterName, extension)
		CardImageSlot.Gallery -> CardImageFiles.galleryPath(workspace, characterName, extension)
			?: return CardImageImport.Failed(CardImageImport.Reason.Unavailable)
	}
	val outcome = WorkspaceTransfer(workspace).import(
		destinationPath = path,
		maxBytes = CardImageFiles.MAX_BYTES,
	) { ByteArrayInputStream(bytes) }
	return when (outcome) {
		is WorkspaceTransfer.Outcome.Ok -> CardImageImport.Ok(outcome.relativePath)
		is WorkspaceTransfer.Outcome.Failed -> {
			Diag.w("card", "image import failed: ${outcome.reason}")
			CardImageImport.Failed(CardImageImport.Reason.WriteFailed)
		}
	}
}

/** The words the card editor shows for one failed import. */
internal fun CardImageImport.Failed.message(context: Context): String = when (reason) {
	CardImageImport.Reason.Unsupported -> context.getString(R.string.roleplay_card_image_unsupported)
	CardImageImport.Reason.TooLarge -> context.getString(R.string.roleplay_card_image_too_large)
	else -> context.getString(R.string.roleplay_card_image_failed)
}

/** Every picture a card would show, portrait first. */
internal fun roleplayCardImages(card: RoleplayCard?): List<String> =
	card?.let(RoleplayCardImages::all).orEmpty()

/**
 * One card image from the conversation's workspace.
 *
 * Null while loading and for a missing or undecodable file: the caller draws a
 * placeholder rather than a broken page. This is the card surfaces' counterpart
 * of the reply's inline-image loader and uses the same provider URI, so it adds
 * no new file path.
 */
@Composable
internal fun rememberCardImage(
	workspaceId: String?,
	path: String,
	maxDimension: Int = 1_280,
): ImageBitmap? {
	val context = LocalContext.current
	var image by remember(workspaceId, path) { mutableStateOf<ImageBitmap?>(null) }
	LaunchedEffect(workspaceId, path, maxDimension) {
		image = if (workspaceId == null || path.isBlank()) {
			null
		} else {
			withContext(Dispatchers.IO) {
				loadWorkspaceImage(context, workspaceId, path, maxDimension)
			}
		}
	}
	return image
}

/**
 * A character's round portrait: the picture, or its monogram while loading or
 * when the file is gone.
 *
 * One composable for every card surface -- the card editor, the scene picker and
 * the scene page -- so "the character's picture" looks the same wherever it is
 * not the page's own art. A tap is supplied only where opening the gallery is a
 * reading move; the editor has its own controls and passes no tap.
 */
@Composable
internal fun CardPortrait(
	image: ImageBitmap?,
	name: String,
	modifier: Modifier = Modifier,
	size: Dp = 40.dp,
	onClick: (() -> Unit)? = null,
) {
	val shape = CircleShape
	Box(
		modifier = modifier
			.size(size)
			.clip(shape)
			.background(MaterialTheme.colorScheme.surfaceVariant)
			.then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
		contentAlignment = Alignment.Center,
	) {
		if (image != null) {
			Image(
				bitmap = image,
				contentDescription = name,
				contentScale = ContentScale.Crop,
				modifier = Modifier.matchParentSize(),
			)
		} else {
			Text(
				text = cardMonogram(name),
				style = MaterialTheme.typography.labelLarge,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
			)
		}
	}
}

/** The first letter (or two initials) of a name, for a picture-less portrait. */
internal fun cardMonogram(name: String): String {
	val trimmed = name.trim()
	if (trimmed.isEmpty()) return "?"
	val words = trimmed.split(Regex("\\s+")).filter { it.isNotBlank() }
	val initials = words.take(2).mapNotNull { word -> word.firstOrNull { it.isLetterOrDigit() } }
	if (initials.size == 2) return initials.joinToString("").uppercase()
	return trimmed.first { it.isLetterOrDigit() }.uppercase()
}

