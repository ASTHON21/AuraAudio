package com.example.ui

import android.app.Application
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AudioRepository
import com.example.data.AudioTrackEntity
import com.example.data.AuraDatabase
import com.example.data.FolderEntity
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

enum class AuraScreen {
  SANCTUARY,
  INDEX,
  SIGNAL,
}

enum class RepeatMode {
  OFF,
  ALL,
  ONE,
}

sealed class PlaybackScope {
  object All : PlaybackScope() {
    override fun toString(): String = "ALL TRACKS"
  }
  data class Folder(val folderId: Long, val folderName: String) : PlaybackScope() {
    override fun toString(): String = "FOLDER: $folderName"
  }
}

data class HardwareAudioTelemetry(
  val outputDeviceName: String = "Internal DAC / Speaker",
  val nativeSampleRateHz: String = "48000",
  val framesPerBuffer: String = "256",
)

data class PlayerUiState(
  val currentScreen: AuraScreen = AuraScreen.SANCTUARY,
  val currentTrackId: Long? = null,
  val isPlaying: Boolean = false,
  val isBuffering: Boolean = false,
  val currentPositionMs: Long = 0L,
  val durationMs: Long = 0L,
  val bufferedFraction: Float = 0f,
  val isShuffleEnabled: Boolean = false,
  val repeatMode: RepeatMode = RepeatMode.OFF,
  val playbackSpeed: Float = 1.0f,
  val outputGain: Float = 1.0f,
  val searchQuery: String = "",
  val selectedFolderId: Long? = null, // null means "ALL"
  val playbackScope: PlaybackScope = PlaybackScope.All,
  val showFeatureGuideCard: Boolean = false,
  val showSynthesizeSheet: Boolean = false,
  val showSignalTelemetrySheet: Boolean = false,
  val showCreateFolderDialog: Boolean = false,
  val showManageFolderTrackSheet: AudioTrackEntity? = null,
  val folderIdsForManagingTrack: List<Long> = emptyList(),
  val selectedTrackForMenu: AudioTrackEntity? = null,
  val selectedTrackForEdit: AudioTrackEntity? = null,
  val selectedFolderForAction: FolderEntity? = null,
  val statusMessage: String? = null,
  val hardwareTelemetry: HardwareAudioTelemetry = HardwareAudioTelemetry(),
)

@OptIn(ExperimentalCoroutinesApi::class)
class AuraPlayerViewModel(application: Application) : AndroidViewModel(application) {
  private val repository: AudioRepository
  private var mediaPlayer: MediaPlayer? = null
  private var progressJob: Job? = null

  private val _uiState = MutableStateFlow(PlayerUiState())
  val uiState: StateFlow<PlayerUiState> = _uiState.asStateFlow()

  val allTracks: StateFlow<List<AudioTrackEntity>>
  val allFolders: StateFlow<List<FolderEntity>>

  // Tracks currently listed in the Index view based on selected tab (All or Folder)
  val displayedTracks: StateFlow<List<AudioTrackEntity>>

  // Filtered tracks matching the search query
  val filteredDisplayedTracks: StateFlow<List<AudioTrackEntity>>

  // Active playback queue (either All tracks or tracks belonging to active playbackScope)
  val activePlaybackQueue: StateFlow<List<AudioTrackEntity>>

  val currentTrack: StateFlow<AudioTrackEntity?>

  init {
    val dao = AuraDatabase.getDatabase(application).audioTrackDao()
    repository = AudioRepository(application, dao)

    allTracks = repository.allTracks.stateIn(
      scope = viewModelScope,
      started = SharingStarted.WhileSubscribed(5000),
      initialValue = emptyList()
    )

    allFolders = repository.allFolders.stateIn(
      scope = viewModelScope,
      started = SharingStarted.WhileSubscribed(5000),
      initialValue = emptyList()
    )

    displayedTracks = _uiState
      .flatMapLatest { state ->
        val folderId = state.selectedFolderId
        if (folderId == null) {
          repository.allTracks
        } else {
          repository.getTracksForFolder(folderId)
        }
      }
      .stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
      )

    filteredDisplayedTracks = combine(displayedTracks, _uiState) { tracks, state ->
      val query = state.searchQuery.trim().lowercase()
      if (query.isEmpty()) {
        tracks
      } else {
        tracks.filter { track ->
          track.title.lowercase().contains(query) ||
            track.artist.lowercase().contains(query) ||
            track.album.lowercase().contains(query) ||
            track.qualityBadge.lowercase().contains(query) ||
            track.technicalSpecLabel.lowercase().contains(query)
        }
      }
    }.stateIn(
      scope = viewModelScope,
      started = SharingStarted.WhileSubscribed(5000),
      initialValue = emptyList()
    )

    activePlaybackQueue = _uiState
      .flatMapLatest { state ->
        when (val scope = state.playbackScope) {
          is PlaybackScope.All -> repository.allTracks
          is PlaybackScope.Folder -> repository.getTracksForFolder(scope.folderId)
        }
      }
      .stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
      )

    currentTrack = combine(allTracks, _uiState) { tracks, state ->
      tracks.find { it.id == state.currentTrackId } ?: tracks.firstOrNull()
    }.stateIn(
      scope = viewModelScope,
      started = SharingStarted.WhileSubscribed(5000),
      initialValue = null
    )

    refreshHardwareTelemetry()
  }

  fun refreshHardwareTelemetry() {
    runCatching {
      val audioManager =
        getApplication<Application>().getSystemService(Context.AUDIO_SERVICE) as? AudioManager
      val sampleRate =
        audioManager?.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE) ?: "48000"
      val bufferFrames =
        audioManager?.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER) ?: "256"
      val devices = audioManager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS).orEmpty()
      val activeDevice = devices.firstOrNull {
        it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
          it.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
          it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
          it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
          it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
          it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
      } ?: devices.firstOrNull()

      val deviceLabel = when (activeDevice?.type) {
        AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE -> "External USB Audio DAC"
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Analog 3.5mm Headphone Out"
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET -> "Wireless Bluetooth Audio"
        else -> "Internal Direct PCM Speaker"
      }

      _uiState.update {
        it.copy(
          hardwareTelemetry = HardwareAudioTelemetry(
            outputDeviceName = deviceLabel,
            nativeSampleRateHz = sampleRate,
            framesPerBuffer = bufferFrames,
          )
        )
      }
    }
  }

  fun navigateTo(screen: AuraScreen) {
    _uiState.update { it.copy(currentScreen = screen) }
    if (screen == AuraScreen.SIGNAL) {
      refreshHardwareTelemetry()
    }
  }

  fun dismissFeatureGuide() {
    _uiState.update { it.copy(showFeatureGuideCard = false) }
  }

  fun updateSearchQuery(query: String) {
    _uiState.update { it.copy(searchQuery = query) }
  }

  fun selectFolderTab(folderId: Long?) {
    _uiState.update { it.copy(selectedFolderId = folderId) }
  }

  fun setShowSynthesizeSheet(show: Boolean) {
    _uiState.update { it.copy(showSynthesizeSheet = show) }
  }

  fun setShowSignalTelemetrySheet(show: Boolean) {
    if (show) refreshHardwareTelemetry()
    _uiState.update { it.copy(showSignalTelemetrySheet = show) }
  }

  fun setShowCreateFolderDialog(show: Boolean) {
    _uiState.update { it.copy(showCreateFolderDialog = show) }
  }

  fun openTrackMenu(track: AudioTrackEntity?) {
    _uiState.update { it.copy(selectedTrackForMenu = track) }
  }

  fun openTrackEdit(track: AudioTrackEntity?) {
    _uiState.update {
      it.copy(
        selectedTrackForMenu = null,
        selectedTrackForEdit = track
      )
    }
  }

  fun openManageFolderTrack(track: AudioTrackEntity?) {
    if (track == null) {
      _uiState.update {
        it.copy(
          showManageFolderTrackSheet = null,
          folderIdsForManagingTrack = emptyList()
        )
      }
      return
    }
    viewModelScope.launch {
      val ids = repository.getFolderIdsForTrackSync(track.id)
      _uiState.update {
        it.copy(
          selectedTrackForMenu = null,
          showManageFolderTrackSheet = track,
          folderIdsForManagingTrack = ids
        )
      }
    }
  }

  fun openFolderAction(folder: FolderEntity?) {
    _uiState.update { it.copy(selectedFolderForAction = folder) }
  }

  fun clearStatusMessage() {
    _uiState.update { it.copy(statusMessage = null) }
  }

  fun createFolder(name: String) {
    if (name.isBlank()) return
    viewModelScope.launch {
      val newId = repository.createFolder(name)
      _uiState.update {
        it.copy(
          showCreateFolderDialog = false,
          selectedFolderId = newId,
          statusMessage = "Created folder: ${name.trim()}"
        )
      }
    }
  }

  fun renameFolder(folderId: Long, newName: String) {
    if (newName.isBlank()) return
    viewModelScope.launch {
      repository.renameFolder(folderId, newName)
      _uiState.update {
        it.copy(
          selectedFolderForAction = null,
          statusMessage = "Renamed folder to: ${newName.trim()}"
        )
      }
    }
  }

  fun deleteFolder(folder: FolderEntity) {
    viewModelScope.launch {
      repository.deleteFolder(folder.id)
      _uiState.update { state ->
        val newFolderId = if (state.selectedFolderId == folder.id) null else state.selectedFolderId
        val newScope = if (state.playbackScope is PlaybackScope.Folder && state.playbackScope.folderId == folder.id) {
          PlaybackScope.All
        } else {
          state.playbackScope
        }
        state.copy(
          selectedFolderForAction = null,
          selectedFolderId = newFolderId,
          playbackScope = newScope,
          statusMessage = "Removed folder: ${folder.name}"
        )
      }
    }
  }

  fun toggleTrackInFolder(track: AudioTrackEntity, folder: FolderEntity) {
    viewModelScope.launch {
      val currentContained = _uiState.value.folderIdsForManagingTrack.contains(folder.id)
      repository.toggleTrackInFolder(track.id, folder.id, currentContained)
      val updatedIds = if (currentContained) {
        _uiState.value.folderIdsForManagingTrack - folder.id
      } else {
        _uiState.value.folderIdsForManagingTrack + folder.id
      }
      _uiState.update { it.copy(folderIdsForManagingTrack = updatedIds) }
    }
  }

  fun importAudioUris(uris: List<Uri>) {
    if (uris.isEmpty()) return
    viewModelScope.launch {
      var firstImported: AudioTrackEntity? = null
      var count = 0
      for (uri in uris) {
        val imported = repository.importLocalAudioUri(uri)
        if (imported != null) {
          count++
          if (firstImported == null) firstImported = imported
          // If a folder tab is currently selected, also associate new track to this folder
          val currentFolderId = _uiState.value.selectedFolderId
          if (currentFolderId != null) {
            repository.toggleTrackInFolder(imported.id, currentFolderId, false)
          }
        }
      }
      if (firstImported != null) {
        _uiState.update {
          it.copy(
            statusMessage = "Imported $count local audio ${if (count == 1) "track" else "tracks"} into Sanctuary"
          )
        }
        if (_uiState.value.currentTrackId == null) {
          playTrack(firstImported, scope = if (_uiState.value.selectedFolderId != null) {
            val f = allFolders.value.find { it.id == _uiState.value.selectedFolderId }
            if (f != null) PlaybackScope.Folder(f.id, f.name) else PlaybackScope.All
          } else PlaybackScope.All)
        }
      } else {
        _uiState.update {
          it.copy(statusMessage = "Unable to decode selected local audio file")
        }
      }
    }
  }

  fun synthesizeCustomTone(
    title: String,
    artist: String,
    frequencyHz: Double,
    durationSec: Int,
  ) {
    viewModelScope.launch {
      val created = repository.synthesizeCustomReferenceWav(
        title = title,
        artist = artist,
        baseFrequencyHz = frequencyHz,
        durationSeconds = durationSec,
      )
      // Associate with current folder if selected
      val currentFolderId = _uiState.value.selectedFolderId
      if (currentFolderId != null) {
        repository.toggleTrackInFolder(created.id, currentFolderId, false)
      }
      _uiState.update {
        it.copy(
          showSynthesizeSheet = false,
          statusMessage = "Synthesized 16-bit/44.1kHz WAV: ${created.title}"
        )
      }
      playTrack(created, scope = if (currentFolderId != null) {
        val f = allFolders.value.find { it.id == currentFolderId }
        if (f != null) PlaybackScope.Folder(f.id, f.name) else PlaybackScope.All
      } else PlaybackScope.All)
    }
  }

  fun saveEditedMetadata(
    track: AudioTrackEntity,
    title: String,
    artist: String,
    album: String,
  ) {
    viewModelScope.launch {
      repository.updateTrackMetadata(track, title, artist, album)
      _uiState.update {
        it.copy(
          selectedTrackForEdit = null,
          statusMessage = "Updated track metadata"
        )
      }
    }
  }

  fun deleteTrack(track: AudioTrackEntity) {
    viewModelScope.launch {
      val wasCurrent = _uiState.value.currentTrackId == track.id
      if (wasCurrent) {
        stopAndReleasePlayer()
      }
      repository.deleteTrack(track)
      _uiState.update {
        it.copy(
          selectedTrackForMenu = null,
          currentTrackId = if (wasCurrent) null else it.currentTrackId,
          statusMessage = "Removed ${track.title}"
        )
      }
    }
  }

  /**
   * Starts playback with an explicit playback queue scope (either ALL or specific FOLDER)
   */
  fun playTrack(track: AudioTrackEntity, scope: PlaybackScope? = null) {
    stopAndReleasePlayer()
    val resolvedScope = scope ?: _uiState.value.playbackScope
    _uiState.update {
      it.copy(
        currentTrackId = track.id,
        playbackScope = resolvedScope,
        isBuffering = true,
        currentPositionMs = 0L,
        durationMs = track.durationMs,
        bufferedFraction = 1.0f,
      )
    }

    runCatching {
      val player = MediaPlayer()
      mediaPlayer = player
      player.setAudioAttributes(
        AudioAttributes.Builder()
          .setUsage(AudioAttributes.USAGE_MEDIA)
          .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
          .build()
      )

      val uri = Uri.parse(track.uriString)
      player.setDataSource(getApplication(), uri)

      player.setOnPreparedListener { mp ->
        val resolvedDuration = mp.duration.toLong().coerceAtLeast(track.durationMs)
        val gain = _uiState.value.outputGain
        mp.setVolume(gain, gain)
        applyPlaybackSpeedInternal(mp, _uiState.value.playbackSpeed)
        mp.start()
        _uiState.update {
          it.copy(
            isPlaying = true,
            isBuffering = false,
            durationMs = if (resolvedDuration > 0) resolvedDuration else track.durationMs,
            bufferedFraction = 1f,
          )
        }
        startProgressTicker()
      }

      player.setOnCompletionListener {
        handleTrackCompletion()
      }

      player.setOnErrorListener { _, _, _ ->
        _uiState.update {
          it.copy(
            isPlaying = false,
            isBuffering = false,
            statusMessage = "Signal interrupted: unable to play local audio source"
          )
        }
        true
      }

      player.prepareAsync()
    }.onFailure {
      _uiState.update {
        it.copy(
          isPlaying = false,
          isBuffering = false,
          statusMessage = "Could not initialize local audio source"
        )
      }
    }
  }

  fun togglePlayPause() {
    val activeTrack = currentTrack.value ?: return
    val player = mediaPlayer
    if (player == null) {
      playTrack(activeTrack)
      return
    }
    runCatching {
      if (player.isPlaying) {
        player.pause()
        _uiState.update { it.copy(isPlaying = false) }
        progressJob?.cancel()
      } else {
        player.start()
        _uiState.update { it.copy(isPlaying = true) }
        startProgressTicker()
      }
    }.onFailure {
      playTrack(activeTrack)
    }
  }

  fun seekToFraction(fraction: Float) {
    val clamped = fraction.coerceIn(0f, 1f)
    val duration = _uiState.value.durationMs.takeIf { it > 0L }
      ?: currentTrack.value?.durationMs
      ?: return
    val targetMs = (duration * clamped).toLong()
    _uiState.update { it.copy(currentPositionMs = targetMs) }
    runCatching {
      mediaPlayer?.seekTo(targetMs.toInt())
    }
  }

  fun skipNext() {
    val queue = activePlaybackQueue.value.ifEmpty { allTracks.value }
    if (queue.isEmpty()) return
    val current = currentTrack.value ?: queue.first()
    val nextTrack = if (_uiState.value.isShuffleEnabled && queue.size > 1) {
      queue.filter { it.id != current.id }.random()
    } else {
      val idx = queue.indexOfFirst { it.id == current.id }
      if (idx in 0 until queue.lastIndex) {
        queue[idx + 1]
      } else {
        queue.first()
      }
    }
    playTrack(nextTrack, _uiState.value.playbackScope)
  }

  fun skipPrevious() {
    val queue = activePlaybackQueue.value.ifEmpty { allTracks.value }
    if (queue.isEmpty()) return
    if (_uiState.value.currentPositionMs > 3500L) {
      seekToFraction(0f)
      return
    }
    val current = currentTrack.value ?: queue.first()
    val idx = queue.indexOfFirst { it.id == current.id }
    val prevTrack = if (idx > 0) {
      queue[idx - 1]
    } else {
      queue.last()
    }
    playTrack(prevTrack, _uiState.value.playbackScope)
  }

  fun toggleShuffle() {
    _uiState.update { it.copy(isShuffleEnabled = !it.isShuffleEnabled) }
  }

  fun cycleRepeatMode() {
    _uiState.update { state ->
      val next = when (state.repeatMode) {
        RepeatMode.OFF -> RepeatMode.ALL
        RepeatMode.ALL -> RepeatMode.ONE
        RepeatMode.ONE -> RepeatMode.OFF
      }
      state.copy(repeatMode = next)
    }
  }

  fun setPlaybackSpeed(speed: Float) {
    val clamped = speed.coerceIn(0.5f, 2.0f)
    _uiState.update { it.copy(playbackSpeed = clamped) }
    mediaPlayer?.let { mp ->
      if (mp.isPlaying) {
        applyPlaybackSpeedInternal(mp, clamped)
      }
    }
  }

  fun setOutputGain(gain: Float) {
    val clamped = gain.coerceIn(0.1f, 1.0f)
    _uiState.update { it.copy(outputGain = clamped) }
    runCatching {
      mediaPlayer?.setVolume(clamped, clamped)
    }
  }

  private fun applyPlaybackSpeedInternal(mp: MediaPlayer, speed: Float) {
    runCatching {
      val params = PlaybackParams().setSpeed(speed)
      mp.playbackParams = params
    }
  }

  private fun handleTrackCompletion() {
    progressJob?.cancel()
    val queue = activePlaybackQueue.value.ifEmpty { allTracks.value }
    val state = _uiState.value
    val active = currentTrack.value

    when (state.repeatMode) {
      RepeatMode.ONE -> {
        if (active != null) playTrack(active, state.playbackScope)
      }
      RepeatMode.ALL -> {
        skipNext()
      }
      RepeatMode.OFF -> {
        if (queue.size > 1 && active != null) {
          val idx = queue.indexOfFirst { it.id == active.id }
          if (idx in 0 until queue.lastIndex) {
            playTrack(queue[idx + 1], state.playbackScope)
          } else {
            _uiState.update { it.copy(isPlaying = false, currentPositionMs = 0L) }
          }
        } else {
          _uiState.update { it.copy(isPlaying = false, currentPositionMs = 0L) }
        }
      }
    }
  }

  private fun startProgressTicker() {
    progressJob?.cancel()
    progressJob = viewModelScope.launch {
      while (isActive) {
        val mp = mediaPlayer
        if (mp != null) {
          runCatching {
            if (mp.isPlaying) {
              val pos = mp.currentPosition.toLong().coerceAtLeast(0L)
              val dur = mp.duration.toLong()
              _uiState.update { state ->
                state.copy(
                  currentPositionMs = pos,
                  durationMs = if (dur > 0) dur else state.durationMs
                )
              }
            }
          }
        }
        delay(50L)
      }
    }
  }

  private fun stopAndReleasePlayer() {
    progressJob?.cancel()
    runCatching {
      mediaPlayer?.stop()
    }
    runCatching {
      mediaPlayer?.release()
    }
    mediaPlayer = null
    _uiState.update { it.copy(isPlaying = false, isBuffering = false) }
  }

  override fun onCleared() {
    super.onCleared()
    stopAndReleasePlayer()
  }
}
