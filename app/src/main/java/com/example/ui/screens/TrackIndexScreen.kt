package com.example.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.AudioTrackEntity
import com.example.data.FolderEntity
import com.example.ui.PlaybackScope
import com.example.ui.PlayerUiState
import com.example.ui.components.AuraMetadataBadge
import com.example.ui.components.AuraRecessedSearchField
import com.example.ui.components.AuraTrackRowItem
import com.example.ui.theme.AuraColors
import com.example.ui.theme.AuraTypeTokens

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TrackIndexScreen(
  uiState: PlayerUiState,
  tracks: List<AudioTrackEntity>,
  totalTrackCount: Int,
  folders: List<FolderEntity>,
  currentTrackId: Long?,
  onSearchQueryChange: (String) -> Unit,
  onSelectFolderTab: (Long?) -> Unit,
  onCreateFolderClick: () -> Unit,
  onFolderActionClick: (FolderEntity) -> Unit,
  onSelectTrack: (AudioTrackEntity, PlaybackScope) -> Unit,
  onOpenTrackMenu: (AudioTrackEntity) -> Unit,
  onImportLocalAudio: () -> Unit,
  onOpenSynthesizeSheet: () -> Unit,
  modifier: Modifier = Modifier,
) {
  BoxWithConstraints(
    modifier = modifier
      .fillMaxSize()
      .testTag("track_index_screen"),
    contentAlignment = Alignment.TopCenter
  ) {
    val isTablet = maxWidth >= 600.dp
    val horizontalMargin = if (isTablet) 32.dp else 20.dp

    val activeFolder = folders.find { it.id == uiState.selectedFolderId }
    val currentScope: PlaybackScope = if (activeFolder != null) {
      PlaybackScope.Folder(activeFolder.id, activeFolder.name)
    } else {
      PlaybackScope.All
    }

    Column(
      modifier = Modifier
        .fillMaxSize()
        .widthIn(max = 640.dp)
        .padding(horizontal = horizontalMargin, vertical = 12.dp)
    ) {
      // Header & Import triggers
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Column {
          Text(
            text = "OFFLINE ACOUSTIC ARCHIVE",
            style = AuraTypeTokens.LabelSm,
            color = AuraColors.WarmApricot
          )
          Text(
            text = if (activeFolder != null) activeFolder.name else "Audio Index",
            style = AuraTypeTokens.HeadlineLg,
            color = AuraColors.AuroraSilver,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
          )
        }

        Row(
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalAlignment = Alignment.CenterVertically
        ) {
          SmallActionChip(
            icon = Icons.Filled.Add,
            label = "Import",
            onClick = onImportLocalAudio,
            testTag = "index_import_local_button"
          )
          SmallActionChip(
            icon = Icons.Filled.Tune,
            label = "WAV",
            onClick = onOpenSynthesizeSheet,
            testTag = "index_synthesize_wav_button"
          )
        }
      }

      Spacer(modifier = Modifier.height(14.dp))

      // Recessed Search Field
      AuraRecessedSearchField(
        query = uiState.searchQuery,
        onQueryChange = onSearchQueryChange
      )

      Spacer(modifier = Modifier.height(12.dp))

      // ALL + Dynamic Custom Folder Tabs Bar (Replaces Favorites/Lossless)
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
      ) {
        // "ALL" Primary Tab
        val isAllSelected = uiState.selectedFolderId == null
        AuraMetadataBadge(
          text = "ALL ($totalTrackCount)",
          isHighlight = isAllSelected,
          onClick = { onSelectFolderTab(null) },
          modifier = Modifier
            .height(34.dp)
            .testTag("tab_all_tracks")
        )

        // Custom Folder Tabs
        folders.forEach { folder ->
          val isFolderSelected = uiState.selectedFolderId == folder.id
          val shape = RoundedCornerShape(8.dp)

          Box(
            modifier = Modifier
              .height(34.dp)
              .clip(shape)
              .background(
                if (isFolderSelected) AuraColors.DawnAzure.copy(alpha = 0.16f) else AuraColors.NeutralBadgeFill,
                shape
              )
              .border(
                1.dp,
                if (isFolderSelected) AuraColors.DawnAzure.copy(alpha = 0.40f) else AuraColors.NeutralBadgeBorder,
                shape
              )
              .combinedClickable(
                onClick = { onSelectFolderTab(folder.id) },
                onLongClick = { onFolderActionClick(folder) }
              )
              .padding(horizontal = 10.dp, vertical = 6.dp)
              .testTag("folder_tab_${folder.id}"),
            contentAlignment = Alignment.Center
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
              Icon(
                imageVector = if (isFolderSelected) Icons.Filled.FolderOpen else Icons.Filled.Folder,
                contentDescription = null,
                tint = if (isFolderSelected) AuraColors.DawnAzure else AuraColors.OnSurfaceVariant,
                modifier = Modifier.size(14.dp)
              )
              Text(
                text = folder.name.uppercase(),
                style = AuraTypeTokens.LabelSm,
                color = if (isFolderSelected) AuraColors.DawnAzure else AuraColors.OnSurfaceVariant
              )
            }
          }
        }

        // "+ New Folder" trigger chip
        Row(
          modifier = Modifier
            .height(34.dp)
            .clip(CircleShape)
            .background(AuraColors.PillInputFill)
            .border(1.dp, AuraColors.HairlineBorder, CircleShape)
            .clickable(onClick = onCreateFolderClick)
            .padding(horizontal = 10.dp)
            .testTag("create_folder_tab_button"),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
          Icon(
            imageVector = Icons.Filled.CreateNewFolder,
            contentDescription = "New Folder",
            tint = AuraColors.DawnAzure,
            modifier = Modifier.size(14.dp)
          )
          Text(
            text = "+ FOLDER",
            style = AuraTypeTokens.LabelSm,
            color = AuraColors.AuroraSilver
          )
        }
      }

      Spacer(modifier = Modifier.height(14.dp))

      // Track List or Empty View
      if (tracks.isEmpty()) {
        EmptyArchiveCard(
          hasActiveSearch = uiState.searchQuery.isNotEmpty(),
          isFolderView = uiState.selectedFolderId != null,
          folderName = activeFolder?.name ?: "Folder",
          onImportLocalAudio = onImportLocalAudio,
          onOpenSynthesizeSheet = onOpenSynthesizeSheet,
          onDeleteFolder = { activeFolder?.let { onFolderActionClick(it) } },
          modifier = Modifier.fillMaxWidth()
        )
      } else {
        LazyColumn(
          modifier = Modifier
            .fillMaxSize()
            .testTag("track_lazy_column"),
          contentPadding = PaddingValues(bottom = 24.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
          itemsIndexed(tracks, key = { _, item -> item.id }) { index, track ->
            AuraTrackRowItem(
              index = index,
              track = track,
              isCurrentTrack = track.id == currentTrackId,
              isPlaying = uiState.isPlaying && track.id == currentTrackId,
              onSelectTrack = { onSelectTrack(track, currentScope) },
              onOpenMenu = { onOpenTrackMenu(track) }
            )
          }
        }
      }
    }
  }
}

@Composable
private fun SmallActionChip(
  icon: ImageVector,
  label: String,
  onClick: () -> Unit,
  testTag: String,
) {
  Row(
    modifier = Modifier
      .height(38.dp)
      .clip(CircleShape)
      .background(AuraColors.GlassLevel1Surface)
      .border(width = 1.dp, color = AuraColors.HairlineBorder, shape = CircleShape)
      .clickable(onClick = onClick)
      .padding(horizontal = 12.dp)
      .testTag(testTag),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(6.dp)
  ) {
    Icon(
      imageVector = icon,
      contentDescription = null,
      tint = AuraColors.DawnAzure,
      modifier = Modifier.size(15.dp)
    )
    Text(
      text = label,
      style = AuraTypeTokens.LabelMd,
      color = AuraColors.AuroraSilver
    )
  }
}

@Composable
private fun EmptyArchiveCard(
  hasActiveSearch: Boolean,
  isFolderView: Boolean,
  folderName: String,
  onImportLocalAudio: () -> Unit,
  onOpenSynthesizeSheet: () -> Unit,
  onDeleteFolder: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val shape = RoundedCornerShape(24.dp)
  Column(
    modifier = modifier
      .clip(shape)
      .background(AuraColors.GlassLevel1Surface)
      .border(width = 1.dp, color = AuraColors.HairlineBorder, shape = shape)
      .padding(24.dp)
      .testTag("empty_archive_card"),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(12.dp)
  ) {
    Text(
      text = if (hasActiveSearch) {
        "No Matching Tracks"
      } else if (isFolderView) {
        "Folder '$folderName' is Empty"
      } else {
        stringResource(R.string.empty_library_title)
      },
      style = AuraTypeTokens.HeadlineSm,
      color = AuraColors.AuroraSilver,
      textAlign = TextAlign.Center
    )
    Text(
      text = if (hasActiveSearch) {
        "Adjust your search query to view matching tracks."
      } else if (isFolderView) {
        "Add tracks to this folder using the (⋮) menu on any track in ALL. Adding tracks does not copy or move files."
      } else {
        stringResource(R.string.empty_library_body)
      },
      style = AuraTypeTokens.BodySm,
      color = AuraColors.OnSurfaceVariant,
      textAlign = TextAlign.Center
    )

    if (!hasActiveSearch) {
      Spacer(modifier = Modifier.height(4.dp))
      if (isFolderView) {
        EmptyStateActionButton(
          icon = Icons.Filled.Folder,
          text = "Folder Options (Rename / Delete)",
          tint = AuraColors.DawnAzure,
          onClick = onDeleteFolder,
          modifier = Modifier.fillMaxWidth(),
          testTag = "empty_folder_options_button"
        )
      } else {
        EmptyStateActionButton(
          icon = Icons.Filled.AudioFile,
          text = "Import Audio Files from Device",
          tint = AuraColors.DawnAzure,
          onClick = onImportLocalAudio,
          modifier = Modifier.fillMaxWidth(),
          testTag = "empty_import_files_button"
        )
        EmptyStateActionButton(
          icon = Icons.Filled.Tune,
          text = "Synthesize 16-Bit / 44.1kHz Reference WAV",
          tint = AuraColors.WarmApricot,
          onClick = onOpenSynthesizeSheet,
          modifier = Modifier.fillMaxWidth(),
          testTag = "empty_synthesize_wav_button"
        )
      }
    }
  }
}

@Composable
private fun EmptyStateActionButton(
  icon: ImageVector,
  text: String,
  tint: Color,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  testTag: String,
) {
  Row(
    modifier = modifier
      .height(48.dp)
      .clip(CircleShape)
      .background(AuraColors.PillInputFill)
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
      tint = tint,
      modifier = Modifier.size(18.dp)
    )
    Spacer(modifier = Modifier.size(8.dp))
    Text(
      text = text,
      style = AuraTypeTokens.LabelMd,
      color = AuraColors.AuroraSilver
    )
  }
}
