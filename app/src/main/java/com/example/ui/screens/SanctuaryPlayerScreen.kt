package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.AudioTrackEntity
import com.example.ui.PlaybackScope
import com.example.ui.PlayerUiState
import com.example.ui.components.AuraAcousticWaveCanvas
import com.example.ui.components.AuraHairlineScrubber
import com.example.ui.components.AuraMetadataBadge
import com.example.ui.components.AuraTransportControls
import com.example.ui.components.LocalCoverArtwork
import com.example.ui.theme.AuraColors
import com.example.ui.theme.AuraTypeTokens

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SanctuaryPlayerScreen(
  uiState: PlayerUiState,
  currentTrack: AudioTrackEntity?,
  trackCount: Int,
  onImportLocalAudio: () -> Unit,
  onOpenSynthesizeSheet: () -> Unit,
  onOpenTelemetrySheet: () -> Unit,
  onOpenTrackMenu: (AudioTrackEntity) -> Unit,
  onOpenManageFolders: (AudioTrackEntity) -> Unit,
  onSeekToFraction: (Float) -> Unit,
  onToggleShuffle: () -> Unit,
  onSkipPrevious: () -> Unit,
  onTogglePlayPause: () -> Unit,
  onSkipNext: () -> Unit,
  onCycleRepeat: () -> Unit,
  modifier: Modifier = Modifier,
) {
  BoxWithConstraints(
    modifier = modifier
      .fillMaxSize()
      .testTag("sanctuary_player_screen"),
    contentAlignment = Alignment.TopCenter
  ) {
    val isTablet = maxWidth >= 600.dp
    val horizontalMargin = if (isTablet) 32.dp else 20.dp

    // On tablets, constrain canvas height; on phones, adapt dynamically so controls never scroll
    val canvasMaxHeight = if (maxHeight < 640.dp) 140.dp else if (maxHeight < 800.dp) 180.dp else 220.dp

    Column(
      modifier = Modifier
        .fillMaxSize()
        .widthIn(max = 560.dp)
        .padding(horizontal = horizontalMargin, vertical = 8.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.SpaceBetween
    ) {
      // 1. Top Sanctuary Header Bar
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(top = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Column {
          Text(
            text = "AURA SANCTUARY",
            style = AuraTypeTokens.LabelSm,
            color = AuraColors.OnSurfaceVariant
          )
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
          ) {
            Text(
              text = if (currentTrack != null) {
                if (uiState.isPlaying) "Signal Active" else "Signal Paused"
              } else {
                "Standby Mode"
              },
              style = AuraTypeTokens.LabelMd,
              color = if (uiState.isPlaying) AuraColors.DawnAzure else AuraColors.AuroraSilver
            )
            val scopeLabel = when (val s = uiState.playbackScope) {
              is PlaybackScope.All -> "ALL"
              is PlaybackScope.Folder -> s.folderName
            }
            Box(
              modifier = Modifier
                .clip(CircleShape)
                .background(AuraColors.PillInputFill)
                .border(1.dp, AuraColors.HairlineBorder, CircleShape)
                .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
              Text(
                text = "LOOP: $scopeLabel".uppercase(),
                style = AuraTypeTokens.LabelSm,
                color = AuraColors.DawnAzure
              )
            }
          }
        }

        Row(
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalAlignment = Alignment.CenterVertically
        ) {
          AuraMetadataBadge(
            text = currentTrack?.qualityBadge ?: "24-BIT READY",
            isHighlight = currentTrack?.isLossless ?: true,
            onClick = onOpenTelemetrySheet,
            modifier = Modifier.testTag("header_signal_badge")
          )

          IconButton(
            onClick = onImportLocalAudio,
            modifier = Modifier
              .size(44.dp)
              .clip(CircleShape)
              .background(AuraColors.GlassLevel1Surface)
              .border(1.dp, AuraColors.HairlineBorder, CircleShape)
              .testTag("top_import_audio_button")
          ) {
            Icon(
              imageVector = Icons.Filled.AudioFile,
              contentDescription = stringResource(R.string.import_local_audio),
              tint = AuraColors.AuroraSilver,
              modifier = Modifier.size(18.dp)
            )
          }

          if (currentTrack != null) {
            IconButton(
              onClick = { onOpenTrackMenu(currentTrack) },
              modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(AuraColors.GlassLevel1Surface)
                .border(1.dp, AuraColors.HairlineBorder, CircleShape)
                .testTag("top_track_options_button")
            ) {
              Icon(
                imageVector = Icons.Filled.MoreHoriz,
                contentDescription = stringResource(R.string.track_options),
                tint = AuraColors.AuroraSilver,
                modifier = Modifier.size(18.dp)
              )
            }
          }
        }
      }

      // 2. Compact Soundstage & Artwork Canvas (Height strictly constrained to prevent any vertical scroll)
      val artworkShape = RoundedCornerShape(20.dp)
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .height(canvasMaxHeight)
          .clip(artworkShape)
          .background(
            brush = Brush.linearGradient(
              colors = listOf(
                Color(0xFFF4F5F7).copy(alpha = 0.05f),
                Color(0xFF0D0E12).copy(alpha = 0.85f)
              )
            )
          )
          .border(width = 1.dp, color = AuraColors.HairlineBorder, shape = artworkShape)
          .testTag("album_artwork_canvas"),
        contentAlignment = Alignment.Center
      ) {
        if (currentTrack != null && !currentTrack.coverUriString.isNullOrBlank()) {
          LocalCoverArtwork(
            coverUriString = currentTrack.coverUriString,
            contentDescription = currentTrack.title,
            modifier = Modifier.fillMaxSize()
          )
          Box(
            modifier = Modifier
              .fillMaxWidth()
              .height(56.dp)
              .align(Alignment.BottomCenter)
              .background(
                Brush.verticalGradient(
                  colors = listOf(Color.Transparent, AuraColors.BaseVoid.copy(alpha = 0.85f))
                )
              )
              .padding(horizontal = 16.dp, vertical = 6.dp),
            contentAlignment = Alignment.BottomCenter
          ) {
            AuraAcousticWaveCanvas(
              isPlaying = uiState.isPlaying,
              dominantColorHex = currentTrack.dominantColorHex,
              modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
            )
          }
        } else if (currentTrack != null) {
          Column(
            modifier = Modifier
              .fillMaxSize()
              .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically
            ) {
              AuraMetadataBadge(
                text = currentTrack.qualityBadge,
                isHighlight = currentTrack.isLossless
              )
              Text(
                text = "${currentTrack.sampleRateHz} HZ",
                style = AuraTypeTokens.LabelSm,
                color = AuraColors.OnSurfaceVariant
              )
            }

            AuraAcousticWaveCanvas(
              isPlaying = uiState.isPlaying,
              dominantColorHex = currentTrack.dominantColorHex,
              modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
            )

            Text(
              text = currentTrack.technicalSpecLabel,
              style = AuraTypeTokens.LabelSm,
              color = AuraColors.OnSurfaceVariant
            )
          }
        } else {
          // Empty Sanctuary State: Clean quick triggers
          Column(
            modifier = Modifier
              .fillMaxSize()
              .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
          ) {
            AuraAcousticWaveCanvas(
              isPlaying = false,
              dominantColorHex = 0xFF4F75FFL,
              modifier = Modifier
                .fillMaxWidth()
                .height(36.dp)
            )

            Spacer(modifier = Modifier.height(10.dp))

            Text(
              text = "ENGAGE LOCAL AUDIO",
              style = AuraTypeTokens.LabelSm,
              color = AuraColors.WarmApricot
            )

            Spacer(modifier = Modifier.height(12.dp))

            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
              CanvasSourceActionPill(
                icon = Icons.Filled.AudioFile,
                label = "Import",
                accentColor = AuraColors.DawnAzure,
                onClick = onImportLocalAudio,
                modifier = Modifier.weight(1f),
                testTag = "canvas_import_local_button"
              )
              CanvasSourceActionPill(
                icon = Icons.Filled.Tune,
                label = "Synthesize",
                accentColor = AuraColors.WarmApricot,
                onClick = onOpenSynthesizeSheet,
                modifier = Modifier.weight(1f),
                testTag = "canvas_synthesize_wav_button"
              )
            }
          }
        }
      }

      // 3. Track Metadata Block
      Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
      ) {
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
          AuraMetadataBadge(
            text = currentTrack?.qualityBadge ?: "SIGNAL STANDBY",
            isHighlight = currentTrack?.isLossless ?: false,
            onClick = onOpenTelemetrySheet
          )
          AuraMetadataBadge(
            text = currentTrack?.technicalSpecLabel ?: "OFFLINE PCM / FLAC / WAV",
            isHighlight = false,
            onClick = onOpenTelemetrySheet
          )
          if (uiState.playbackSpeed != 1.0f) {
            AuraMetadataBadge(
              text = "${uiState.playbackSpeed}X CLOCK",
              isHighlight = true,
              onClick = onOpenTelemetrySheet
            )
          }
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
          ) {
            Text(
              text = currentTrack?.title ?: stringResource(R.string.awaiting_audio_signal),
              style = if (isTablet) AuraTypeTokens.HeadlineLg else AuraTypeTokens.HeadlineSm,
              color = AuraColors.AuroraSilver,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.testTag("now_playing_title")
            )
            Text(
              text = if (currentTrack != null) {
                "${currentTrack.artist} • ${currentTrack.album}"
              } else {
                stringResource(R.string.awaiting_audio_subtitle)
              },
              style = AuraTypeTokens.BodyMd,
              color = AuraColors.OnSurfaceVariant,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.testTag("now_playing_artist")
            )
          }

          if (currentTrack != null) {
            IconButton(
              onClick = { onOpenManageFolders(currentTrack) },
              modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(AuraColors.GlassLevel1Surface)
                .border(1.dp, AuraColors.HairlineBorder, CircleShape)
                .testTag("track_folder_button")
            ) {
              Icon(
                imageVector = Icons.Filled.Folder,
                contentDescription = "Add to Folder",
                tint = AuraColors.DawnAzure,
                modifier = Modifier.size(20.dp)
              )
            }
          }
        }
      }

      // 4. Hairline Scrubber & Timestamps
      AuraHairlineScrubber(
        currentPositionMs = uiState.currentPositionMs,
        durationMs = uiState.durationMs,
        bufferedFraction = uiState.bufferedFraction,
        onSeekToFraction = onSeekToFraction,
        modifier = Modifier.fillMaxWidth()
      )

      // 5. Primary & Secondary Transports
      AuraTransportControls(
        isPlaying = uiState.isPlaying,
        isShuffleEnabled = uiState.isShuffleEnabled,
        repeatMode = uiState.repeatMode,
        hasTracks = trackCount > 0,
        onToggleShuffle = onToggleShuffle,
        onSkipPrevious = onSkipPrevious,
        onTogglePlayPause = {
          if (currentTrack != null) {
            onTogglePlayPause()
          } else {
            onImportLocalAudio()
          }
        },
        onSkipNext = onSkipNext,
        onCycleRepeat = onCycleRepeat,
        modifier = Modifier
          .fillMaxWidth()
          .padding(bottom = 6.dp)
      )
    }
  }
}

@Composable
private fun CanvasSourceActionPill(
  icon: ImageVector,
  label: String,
  accentColor: Color,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  testTag: String,
) {
  Row(
    modifier = modifier
      .height(44.dp)
      .clip(CircleShape)
      .background(AuraColors.GlassLevel1Surface)
      .border(width = 1.dp, color = AuraColors.HairlineBorder, shape = CircleShape)
      .clickable(onClick = onClick)
      .padding(horizontal = 14.dp)
      .testTag(testTag),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.Center
  ) {
    Icon(
      imageVector = icon,
      contentDescription = null,
      tint = accentColor,
      modifier = Modifier.size(16.dp)
    )
    Spacer(modifier = Modifier.width(6.dp))
    Text(
      text = label,
      style = AuraTypeTokens.LabelMd,
      color = AuraColors.AuroraSilver,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis
    )
  }
}
