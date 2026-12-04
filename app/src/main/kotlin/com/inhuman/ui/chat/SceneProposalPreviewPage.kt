package com.inhuman.ui.chat

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.inhuman.R
import com.inhuman.core.design.Eyebrow
import com.inhuman.core.design.currentWindowFrame
import com.inhuman.core.engine.roleplay.RoleplayCard
import com.inhuman.core.engine.roleplay.RoleplayCast
import com.inhuman.core.engine.roleplay.RoleplayCastMember
import com.inhuman.core.engine.roleplay.RoleplayCodec
import com.inhuman.core.engine.roleplay.RoleplayScene
import com.inhuman.core.engine.roleplay.RoleplayState
import com.inhuman.core.engine.roleplay.SceneFront
import com.inhuman.core.engine.roleplay.SceneState
import com.inhuman.core.engine.roleplay.StageFooter
import com.inhuman.core.engine.roleplay.StageHeaderStyle
import com.inhuman.core.engine.roleplay.StageOrnament
import com.inhuman.core.engine.roleplay.StagePanelPlacement

/**
 * Everything a proposal would create, before it creates anything.
 *
 * ## Why this page exists
 *
 * The proposal card can only show one line of the card and a thumbnail of the
 * page. But a scene is more than its header: the world text, the premise, who the
 * player is, the narration format, the card's voice, and -- since the status work
 * -- the typed status document with its people and pins. Approving that from a
 * thumbnail means the user cannot check what they are about to start, and the
 * agent cannot see the result it designed. So the preview renders the same page,
 * HUD and status fields the created scene will render, from the same decoders and
 * the same composables, plus the text settings in full.
 *
 * ## Same shape rule as the status page
 *
 * A phone gets the page full screen; a wide window gets a capped pane over the
 * workshop transcript. Read-only: the only actions are **Create** (the ordinary
 * scene-creation path) and **Close**. Nothing here writes.
 */
@Composable
internal fun SceneProposalPreviewPage(
	proposal: SceneProposal,
	busy: Boolean,
	error: String?,
	onCreate: () -> Unit,
	onDismiss: () -> Unit,
) {
	val wide = currentWindowFrame().usesTwoPane
	val scene = remember(proposal.sceneJson) { RoleplayCodec.decodeScene(proposal.sceneJson) }
	val card = remember(proposal.cardJson) { RoleplayCodec.decodeCard(proposal.cardJson) }
	val skin = rememberSceneSkin(scene?.stage)
	val state = scene?.state

	Dialog(
		onDismissRequest = onDismiss,
		properties = DialogProperties(usePlatformDefaultWidth = false),
	) {
		BoxWithConstraints(
			modifier = Modifier.fillMaxSize(),
			contentAlignment = if (wide) Alignment.CenterEnd else Alignment.Center,
		) {
			// Same shape rule as the status page: 62% of the window, capped at
			// 640dp, computed before the width is forced.
			val paneWidth = if (wide) minOf(640.dp, maxWidth * 0.62f) else maxWidth
			Surface(
				modifier = Modifier
					.fillMaxHeight()
					.width(paneWidth),
				color = MaterialTheme.colorScheme.background,
			) {
				Column(modifier = Modifier.fillMaxSize()) {
					PreviewHeader(title = proposal.title, onDismiss = onDismiss)
					HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
					Column(
						modifier = Modifier
							.weight(1f)
							.verticalScroll(rememberScrollState())
							.padding(horizontal = 20.dp, vertical = 16.dp),
						verticalArrangement = Arrangement.spacedBy(18.dp),
					) {
						PreviewSection(text = stringResource(R.string.chat_scene_preview_page)) {
							ScenePagePreview(
								skin = skin,
								front = scene?.front,
								title = proposal.characterName.ifBlank { proposal.title },
								premise = scene?.premise.orEmpty(),
								greeting = card?.greeting.orEmpty(),
								state = state,
								cast = RoleplayCast.roster(
									scene?.cast.orEmpty(),
									proposal.characterName,
								),
							)
						}
						PreviewSection(text = stringResource(R.string.chat_scene_preview_state)) {
							if (state == null) {
								Text(
									text = stringResource(R.string.chat_scene_preview_no_state),
									style = MaterialTheme.typography.bodyMedium,
									color = MaterialTheme.colorScheme.onSurfaceVariant,
								)
							} else {
								SceneStatusColumn(state = state)
							}
						}
						PreviewSection(text = stringResource(R.string.chat_scene_preview_opening)) {
							val opening = scene?.opening
							if (opening == null) {
								Text(
									text = stringResource(R.string.chat_scene_preview_no_opening),
									style = MaterialTheme.typography.bodyMedium,
									color = MaterialTheme.colorScheme.onSurfaceVariant,
								)
							} else {
								OpeningSummary(opening = opening)
							}
						}
						PreviewSection(text = stringResource(R.string.chat_scene_preview_setting)) {
							SceneSettingsSummary(scene = scene, card = card)
						}
					}
					HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
					if (error != null) {
						Text(
							text = error,
							style = MaterialTheme.typography.bodySmall,
							color = MaterialTheme.colorScheme.error,
							modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
						)
					}
					Row(
						modifier = Modifier
							.fillMaxWidth()
							.padding(horizontal = 20.dp, vertical = 12.dp),
						horizontalArrangement = Arrangement.spacedBy(10.dp),
						verticalAlignment = Alignment.CenterVertically,
					) {
						Button(onClick = onCreate, enabled = !busy) {
							Text(
								stringResource(
									if (busy) {
										R.string.chat_scene_proposal_creating
									} else {
										R.string.chat_scene_proposal_create
									},
								),
							)
						}
						TextButton(onClick = onDismiss, enabled = !busy) {
							Text(stringResource(R.string.common_cancel))
						}
					}
				}
			}
		}
	}
}

@Composable
private fun PreviewHeader(title: String, onDismiss: () -> Unit) {
	Row(
		modifier = Modifier
			.fillMaxWidth()
			.padding(horizontal = 20.dp, vertical = 14.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
			Text(
				text = stringResource(R.string.chat_scene_preview_title),
				style = MaterialTheme.typography.labelMedium,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
			)
			Text(
				text = title,
				style = MaterialTheme.typography.titleLarge,
				color = MaterialTheme.colorScheme.onBackground,
				maxLines = 1,
				overflow = TextOverflow.Ellipsis,
			)
		}
		Spacer(Modifier.weight(1f))
		TextButton(onClick = onDismiss) {
			Text(text = stringResource(R.string.chat_close))
		}
	}
}

@Composable
private fun PreviewSection(text: String, content: @Composable () -> Unit) {
	Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
		Text(
			text = text,
			style = MaterialTheme.typography.labelLarge,
			color = MaterialTheme.colorScheme.primary,
		)
		content()
	}
}

/**
 * The created scene's page, as it will look: stage header, greeting and the HUD.
 *
 * A scene with no stage still gets the neutral header, because "no page" is a
 * choice the user should see rather than an empty gap.
 */
@Composable
private fun ScenePagePreview(
	skin: SceneSkin?,
	front: SceneFront?,
	title: String,
	premise: String,
	greeting: String,
	state: SceneState?,
	cast: List<RoleplayCastMember>,
) {
	val hud = remember(state) { RoleplayState.hud(state) }
	val hudAtHeader = StagePanelPlacement.from(skin?.stage?.panelPlacement ?: "") ==
		StagePanelPlacement.Header
	val page: @Composable () -> Unit = {
		Box(
			modifier = Modifier
				.fillMaxWidth()
				.clip(RoundedCornerShape(8.dp))
				.border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp)),
		) {
			ScenePageFrame(
				skin = skin,
				modifier = Modifier.fillMaxWidth(),
				fillHeight = false,
			) {
				Column(
					modifier = Modifier
						.fillMaxWidth()
						.padding(horizontal = 16.dp, vertical = 14.dp),
					verticalArrangement = Arrangement.spacedBy(6.dp),
				) {
					// The same header the conversation paints, so a proposed scene
					// cannot advertise a header composition or kicker it would not draw.
					SceneHeader(
						name = title,
						premise = premise,
						skin = skin,
						style = StageHeaderStyle.from(skin?.stage?.header ?: ""),
					)
					if (front != null) {
						SceneFrontMatter(
							front = front,
							ornament = StageOrnament.from(skin?.stage?.ornament ?: ""),
						)
					}
					if (hudAtHeader && state != null && !hud.isEmpty) {
						SceneStateHud(state = state)
					}
					if (greeting.isNotBlank()) {
						// The same painter the conversation uses, so the preview cannot
						// promise a layout the created scene would not draw.
						RoleplayText(
							text = greeting,
							isStreaming = false,
							stage = skin?.stage,
							cast = cast,
						)
					}
					if (!hudAtHeader && state != null && !hud.isEmpty) {
						// The same HUD the conversation page paints, so a proposed scene
						// cannot advertise pins the created one would not show.
						SceneStateHud(state = state)
					}
					if (skin?.footer == StageFooter.Running) {
						SceneFooter(title = title)
					}
				}
			}
		}
	}
	if (skin != null) SceneTheme(skin) { page() } else page()
}

/**
 * The story text and card text in full: what the thumbnail had to drop.
 *
 * Blank fields still get a row with a placeholder, because "the agent left the
 * narration format empty" is something the user is deciding about.
 */
@Composable
private fun SceneSettingsSummary(scene: RoleplayScene?, card: RoleplayCard?) {
	Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
		SettingRow(stringResource(R.string.chat_scene_preview_world), scene?.world)
		SettingRow(stringResource(R.string.chat_scene_preview_premise), scene?.premise)
		SettingRow(stringResource(R.string.scene_front_place), scene?.front?.place)
		SettingRow(stringResource(R.string.scene_front_time), scene?.front?.time)
		SettingRow(stringResource(R.string.scene_front_epigraph), scene?.front?.epigraph)
		SettingRow(stringResource(R.string.scene_front_attribution), scene?.front?.attribution)
		SettingRow(stringResource(R.string.chat_scene_preview_persona), scene?.userPersona)
		SettingRow(stringResource(R.string.chat_scene_preview_format), scene?.format)
		SettingRow(stringResource(R.string.chat_scene_preview_notes), scene?.notes)
		SettingRow(stringResource(R.string.chat_scene_preview_description), card?.description)
		SettingRow(stringResource(R.string.chat_scene_preview_personality), card?.personality)
		SettingRow(stringResource(R.string.chat_scene_preview_scenario), card?.scenario)
		SettingRow(stringResource(R.string.chat_scene_preview_greeting), card?.greeting)
		SettingRow(stringResource(R.string.chat_scene_preview_example), card?.exampleDialogue)
		SettingRow(stringResource(R.string.chat_scene_preview_boundaries), card?.boundaries)
		SettingRow(stringResource(R.string.chat_scene_preview_author_note), card?.authorNote)
	}
}

@Composable
private fun SettingRow(label: String, value: String?) {
	Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
		Text(
			text = label,
			style = MaterialTheme.typography.labelMedium,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
		)
		Text(
			text = value?.trim()?.takeIf { it.isNotEmpty() }
				?: stringResource(R.string.chat_scene_preview_unset),
			style = MaterialTheme.typography.bodyMedium,
			color = if (value.isNullOrBlank()) {
				MaterialTheme.colorScheme.onSurfaceVariant
			} else {
				MaterialTheme.colorScheme.onSurface
			},
		)
	}
}
