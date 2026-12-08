package com.inhuman.ui.files

import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.inhuman.R
import com.inhuman.ui.common.WorkbenchIcon
import com.inhuman.ui.common.benchIcon
import com.inhuman.ui.common.WorkspaceAudioPlayer

/**
 * In-place playback for an audio preview in Files.
 *
 * The alternative was "Open with…", which sends the user out of the app to hear
 * a file the app had just produced. A recording is the one file type where the
 * comparison loop — play it, trim it, play it again — is the whole task, so it
 * gets a player where it was found.
 *
 * The player is the same [WorkspaceAudioPlayer] the read-aloud bar uses, which
 * plays through the workspace's DocumentsProvider URI: no private path is
 * handed out, and the streamed-WAV header repair applies here too.
 *
 * Callbacks arrive on the MediaPlayer's thread, so every state write is posted
 * to the main looper. A snapshot write from a background thread is not a
 * crash, but it can be observed out of order by a recomposition, and the
 * visible symptom is a play button that never goes back to play.
 */
@Composable
internal fun AudioPreview(
	workspaceId: String?,
	relativePath: String,
) {
	val context = LocalContext.current
	val main = remember { Handler(Looper.getMainLooper()) }
	val player = remember(relativePath) { WorkspaceAudioPlayer(context) }
	var playing by remember(relativePath) { mutableStateOf(false) }
	var durationMs by remember(relativePath) { mutableIntStateOf(0) }
	var failed by remember(relativePath) { mutableStateOf(false) }

	DisposableEffect(player, relativePath) {
		player.onStarted = {
			main.post {
				playing = true
				failed = false
			}
		}
		player.onFinished = { main.post { playing = false } }
		player.onFailed = {
			main.post {
				playing = false
				failed = true
			}
		}
		player.onDurationKnown = { known -> main.post { durationMs = known } }
		onDispose { player.release() }
	}

	Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
		Row(verticalAlignment = Alignment.CenterVertically) {
			FilledTonalButton(
				onClick = {
					if (playing) {
						player.stop()
						playing = false
					} else {
						failed = false
						val started = workspaceId != null && player.play(workspaceId, relativePath)
						if (!started) failed = true
					}
				},
			) {
				Icon(
					imageVector = if (playing) benchIcon(WorkbenchIcon.Stop, Icons.Filled.Stop) else benchIcon(WorkbenchIcon.Play, Icons.Filled.PlayArrow),
					contentDescription = null,
					modifier = Modifier.size(18.dp),
				)
				Spacer(Modifier.width(6.dp))
				Text(
					if (playing) {
						stringResource(R.string.files_audio_stop)
					} else {
						stringResource(R.string.files_audio_play)
					},
				)
			}
			if (durationMs > 0) {
				Spacer(Modifier.width(12.dp))
				Text(
					text = durationLabel(durationMs),
					style = MaterialTheme.typography.labelLarge,
					color = MaterialTheme.colorScheme.onSurfaceVariant,
				)
			}
		}
		if (failed) {
			Text(
				text = stringResource(R.string.files_audio_failed),
				style = MaterialTheme.typography.bodyMedium,
				color = MaterialTheme.colorScheme.error,
			)
		}
	}
}

/** `m:ss` for a duration the player reports, or "" when it has none yet. */
private fun durationLabel(durationMs: Int): String {
	val totalSeconds = (durationMs.coerceAtLeast(0) + 500) / 1000
	return "%d:%02d".format(totalSeconds / 60, totalSeconds % 60)
}
