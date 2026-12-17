package com.example.ui

import android.app.Application
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.example.data.AudioRepository
import com.example.data.AudioTrackEntity
import com.example.data.AuraDatabase
import com.example.data.FolderEntity
import com.example.data.ImportTrackResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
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
  ONE;

  fun toMedia3RepeatMode(): Int = when (this) {
    OFF -> Player.REPEAT_MODE_OFF
    ALL -> Player.REPEAT_MODE_ALL
    ONE -> Player.REPEAT_MODE_ONE
  }

  companion object {
    fun fromMedia3RepeatMode(mode: Int): RepeatMode = when (mode) {
      Player.REPEAT_MODE_ONE -> ONE
      Player.REPEAT_MODE_ALL -> ALL
      else -> OFF
    }
  }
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
  val repeatMode: RepeatMode = RepeatMode.ALL,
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
  private var exoPlayer: ExoPlayer? = null
  private var progressJob: Job? = null
  private var playRequestJob: Job? = null
  private var loadedScope: PlaybackScope? = null
  private var loadedMediaIds: List<Long> = emptyList()
  private var isUpdatingTimeline: Boolean = false

  private val _uiState = MutableStateFlow(PlayerUiState())
  val uiState: StateFlow<PlayerUiState> = _uiState.asStateFlow()

  val allTracks: StateFlow<List<AudioTrackEntity>>
  val allFolders: StateFlow<List<FolderEntity>>
  val displayedTracks: StateFlow<List<AudioTrackEntity>>
  val filteredDisplayedTracks: StateFlow<List<AudioTrackEntity>>
  val activePlaybackQueue: StateFlow<List<AudioTrackEntity>>
  val currentTrack: StateFlow<AudioTrackEntity?>

  private val playerListener = object : Player.Listener {
    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
      val transitionId = mediaItem?.mediaId?.toLongOrNull() ?: return
      val player = exoPlayer ?: return
      val knownTrack = allTracks.value.find { it.id == transitionId }
      val resolvedDuration = player.duration.takeIf { it != C.TIME_UNSET && it > 0L }
        ?: knownTrack?.durationMs
        ?: 0L

      _uiState.update { state ->
        state.copy(
          currentTrackId = transitionId,
          currentPositionMs = player.currentPosition.coerceAtLeast(0L),
          durationMs = resolvedDuration,
          bufferedFraction = 1f,
        )
      }
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
      _uiState.update { it.copy(isPlaying = isPlaying) }
      if (isPlaying) {
        startProgressTicker()
      } else {
        progressJob?.cancel()
      }
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
      val player = exoPlayer ?: return
      when (playbackState) {
        Player.STATE_BUFFERING -> {
          _uiState.update { it.copy(isBuffering = true) }
        }

        Player.STATE_READY -> {
          val resolvedDuration = player.duration.takeIf { it != C.TIME_UNSET && it > 0L }
          _uiState.update { state ->
            state.copy(
              isBuffering = false,
              durationMs = resolvedDuration ?: state.durationMs,
              bufferedFraction = 1f,
            )
          }
        }

        Player.STATE_ENDED -> {
          progressJob?.cancel()
          _uiState.update {
            it.copy(
              isPlaying = false,
              isBuffering = false,
              currentPositionMs = 0L,
            )
          }
        }

        Player.STATE_IDLE -> {
          _uiState.update { it.copy(isBuffering = false) }
        }
      }
    }

    override fun onRepeatModeChanged(repeatMode: Int) {
      _uiState.update { it.copy(repeatMode = RepeatMode.fromMedia3RepeatMode(repeatMode)) }
    }

    override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
      _uiState.update { it.copy(isShuffleEnabled = shuffleModeEnabled) }
    }

    override fun onPlayerError(error: PlaybackException) {
      progressJob?.cancel()
      _uiState.update {
        it.copy(
          isPlaying = false,
          isBuffering = false,
          statusMessage = "Signal interrupted: unable to play local audio source"
        )
      }
    }
  }

  init {
    val dao = AuraDatabase.getDatabase(application).audioTrackDao()
    repository = AudioRepository(application, dao)

    allTracks = repository.allTracks.stateIn(
      scope = viewModelScope,
      started = SharingStarted.Eagerly,
      initialValue = emptyList()
    )

    allFolders = repository.allFolders.stateIn(
      scope = viewModelScope,
      started = SharingStarted.Eagerly,
      initialValue = emptyList()
    )

    displayedTracks = _uiState
      .map { it.selectedFolderId }
      .distinctUntilChanged()
      .flatMapLatest { folderId ->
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

    filteredDisplayedTracks = combine(displayedTracks, _uiState.map { it.searchQuery }.distinctUntilChanged()) { tracks, searchQuery ->
      val query = searchQuery.trim().lowercase()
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
      .map { it.playbackScope }
      .distinctUntilChanged()
      .flatMapLatest { scope ->
        when (scope) {
          is PlaybackScope.All -> repository.allTracks
          is PlaybackScope.Folder -> repository.getTracksForFolder(scope.folderId)
        }
      }
      .stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = emptyList()
      )

    currentTrack = combine(
      allTracks,
      _uiState.map { it.currentTrackId }.distinctUntilChanged()
    ) { tracks, currentId ->
      if (currentId != null) {
        tracks.find { it.id == currentId } ?: tracks.firstOrNull()
      } else {
        tracks.firstOrNull()
      }
    }.stateIn(
      scope = viewModelScope,
      started = SharingStarted.Eagerly,
      initialValue = null
    )

    // Keep active Media3 playlist timeline synchronized with Room updates without interrupting playback
    viewModelScope.launch {
      activePlaybackQueue.collect { queue ->
        reconcileActiveTimeline(queue)
      }
    }

    refreshHardwareTelemetry()
  }

  private fun getOrCreatePlayer(): ExoPlayer {
    exoPlayer?.let { return it }
    val audioAttributes = AudioAttributes.Builder()
      .setUsage(C.USAGE_MEDIA)
      .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
      .build()

    return ExoPlayer.Builder(getApplication())
      .setAudioAttributes(audioAttributes, true)
      .setHandleAudioBecomingNoisy(true)
      .build()
      .also { player ->
        val state = _uiState.value
        player.repeatMode = state.repeatMode.toMedia3RepeatMode()
        player.shuffleModeEnabled = state.isShuffleEnabled
        player.setPlaybackSpeed(state.playbackSpeed)
        player.volume = state.outputGain
        player.addListener(playerListener)
        exoPlayer = player
      }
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
      val cleanName = newName.trim()
      repository.renameFolder(folderId, cleanName)
      _uiState.update { state ->
        val updatedScope = if (state.playbackScope is PlaybackScope.Folder && state.playbackScope.folderId == folderId) {
          PlaybackScope.Folder(folderId, cleanName)
        } else {
          state.playbackScope
        }
        state.copy(
          selectedFolderForAction = null,
          playbackScope = updatedScope,
          statusMessage = "Renamed folder to: $cleanName"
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
        if (loadedScope is PlaybackScope.Folder && (loadedScope as PlaybackScope.Folder).folderId == folder.id) {
          loadedScope = newScope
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
      var importedCount = 0
      var duplicateCount = 0
      val currentFolderId = _uiState.value.selectedFolderId

      for (uri in uris) {
        when (val result = repository.importLocalAudioUri(uri)) {
          is ImportTrackResult.Imported -> {
            importedCount++
            if (firstImported == null) firstImported = result.track
            if (currentFolderId != null) {
              repository.toggleTrackInFolder(result.track.id, currentFolderId, false)
            }
          }

          is ImportTrackResult.Duplicate -> {
            duplicateCount++
          }

          ImportTrackResult.Failed -> Unit
        }
      }

      val status = when {
        importedCount > 0 && duplicateCount > 0 ->
          "Imported $importedCount track(s); skipped $duplicateCount duplicate(s)"
        importedCount > 0 ->
          "Imported $importedCount local audio ${if (importedCount == 1) "track" else "tracks"} into Sanctuary"
        duplicateCount > 0 ->
          "Skipped $duplicateCount duplicate ${if (duplicateCount == 1) "track" else "tracks"} already in library"
        else ->
          "Unable to decode selected local audio file"
      }

      _uiState.update { it.copy(statusMessage = status) }

      if (firstImported != null && _uiState.value.currentTrackId == null) {
        val targetScope = if (currentFolderId != null) {
          val f = allFolders.value.find { it.id == currentFolderId }
          if (f != null) PlaybackScope.Folder(f.id, f.name) else PlaybackScope.All
        } else {
          PlaybackScope.All
        }
        playTrack(firstImported, scope = targetScope)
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
      val targetScope = if (currentFolderId != null) {
        val f = allFolders.value.find { it.id == currentFolderId }
        if (f != null) PlaybackScope.Folder(f.id, f.name) else PlaybackScope.All
      } else {
        PlaybackScope.All
      }
      playTrack(created, scope = targetScope)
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
        stopPlaybackInternal()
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
   * Loads the deterministic ordered playlist for [scope] into Media3 ExoPlayer and starts playing [track].
   */
  fun playTrack(track: AudioTrackEntity, scope: PlaybackScope? = null) {
    val resolvedScope = scope ?: _uiState.value.playbackScope
    playRequestJob?.cancel()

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

    playRequestJob = viewModelScope.launch {
      val scopeTracks = resolveTracksForScopeSync(resolvedScope)
      val queue = if (scopeTracks.any { it.id == track.id }) {
        scopeTracks
      } else {
        listOf(track) + scopeTracks
      }

      val startIndex = queue.indexOfFirst { it.id == track.id }.coerceAtLeast(0)
      val player = getOrCreatePlayer()
      val state = _uiState.value

      isUpdatingTimeline = true
      try {
        player.repeatMode = state.repeatMode.toMedia3RepeatMode()
        player.shuffleModeEnabled = state.isShuffleEnabled
        player.setPlaybackSpeed(state.playbackSpeed)
        player.volume = state.outputGain
        player.setMediaItems(queue.map { it.toMediaItem() }, startIndex, 0L)
        loadedScope = resolvedScope
        loadedMediaIds = queue.map { it.id }
        player.prepare()
        player.play()
      } finally {
        isUpdatingTimeline = false
      }
    }
  }

  fun togglePlayPause() {
    val activeTrack = currentTrack.value ?: return
    val player = exoPlayer
    if (player == null || player.mediaItemCount == 0) {
      playTrack(activeTrack, _uiState.value.playbackScope)
      return
    }
    if (player.isPlaying) {
      player.pause()
    } else {
      if (player.playbackState == Player.STATE_ENDED) {
        player.seekTo(0, 0L)
      }
      if (player.playbackState == Player.STATE_IDLE) {
        player.prepare()
      }
      player.play()
    }
  }

  fun seekToFraction(fraction: Float) {
    val clamped = fraction.coerceIn(0f, 1f)
    val duration = _uiState.value.durationMs.takeIf { it > 0L }
      ?: currentTrack.value?.durationMs
      ?: return
    val targetMs = (duration * clamped).toLong()
    _uiState.update { it.copy(currentPositionMs = targetMs) }
    exoPlayer?.seekTo(targetMs)
  }

  fun skipNext() {
    val player = exoPlayer
    if (player == null || player.mediaItemCount == 0) {
      val queue = activePlaybackQueue.value.ifEmpty { allTracks.value }
      queue.firstOrNull()?.let { playTrack(it, _uiState.value.playbackScope) }
      return
    }
    if (player.hasNextMediaItem()) {
      player.seekToNextMediaItem()
    } else if (player.mediaItemCount > 0) {
      player.seekTo(0, 0L)
    }
    if (player.playbackState == Player.STATE_IDLE) {
      player.prepare()
    }
    player.play()
  }

  fun skipPrevious() {
    val player = exoPlayer
    if (player == null || player.mediaItemCount == 0) {
      val queue = activePlaybackQueue.value.ifEmpty { allTracks.value }
      queue.lastOrNull()?.let { playTrack(it, _uiState.value.playbackScope) }
      return
    }
    if (player.currentPosition > 3500L) {
      player.seekTo(0L)
      _uiState.update { it.copy(currentPositionMs = 0L) }
      return
    }
    if (player.hasPreviousMediaItem()) {
      player.seekToPreviousMediaItem()
    } else if (player.mediaItemCount > 0) {
      player.seekTo(player.mediaItemCount - 1, 0L)
    }
    if (player.playbackState == Player.STATE_IDLE) {
      player.prepare()
    }
    player.play()
  }

  fun toggleShuffle() {
    val nextShuffle = !_uiState.value.isShuffleEnabled
    _uiState.update { it.copy(isShuffleEnabled = nextShuffle) }
    exoPlayer?.shuffleModeEnabled = nextShuffle
  }

  fun cycleRepeatMode() {
    val nextMode = when (_uiState.value.repeatMode) {
      RepeatMode.OFF -> RepeatMode.ALL
      RepeatMode.ALL -> RepeatMode.ONE
      RepeatMode.ONE -> RepeatMode.OFF
    }
    _uiState.update { it.copy(repeatMode = nextMode) }
    exoPlayer?.repeatMode = nextMode.toMedia3RepeatMode()
  }

  fun setPlaybackSpeed(speed: Float) {
    val clamped = speed.coerceIn(0.5f, 2.0f)
    _uiState.update { it.copy(playbackSpeed = clamped) }
    exoPlayer?.setPlaybackSpeed(clamped)
  }

  fun setOutputGain(gain: Float) {
    val clamped = gain.coerceIn(0.1f, 1.0f)
    _uiState.update { it.copy(outputGain = clamped) }
    exoPlayer?.volume = clamped
  }

  private suspend fun resolveTracksForScopeSync(scope: PlaybackScope): List<AudioTrackEntity> {
    return when (scope) {
      is PlaybackScope.All -> repository.getAllTracksSync()
      is PlaybackScope.Folder -> repository.getTracksForFolderSync(scope.folderId)
    }
  }

  private fun reconcileActiveTimeline(queue: List<AudioTrackEntity>) {
    val player = exoPlayer ?: return
    if (isUpdatingTimeline) return
    val currentScope = _uiState.value.playbackScope
    if (loadedScope != currentScope) return
    if (player.mediaItemCount == 0 && loadedMediaIds.isEmpty()) return

    val targetIds = queue.map { it.id }
    if (targetIds == loadedMediaIds) return

    isUpdatingTimeline = true
    try {
      if (queue.isEmpty()) {
        player.stop()
        player.clearMediaItems()
        loadedMediaIds = emptyList()
        _uiState.update {
          it.copy(
            isPlaying = false,
            isBuffering = false,
            currentTrackId = null,
            currentPositionMs = 0L,
            durationMs = 0L,
          )
        }
        return
      }

      val targetIdStrings = queue.map { it.id.toString() }.toSet()
      for (i in player.mediaItemCount - 1 downTo 0) {
        val existingId = player.getMediaItemAt(i).mediaId
        if (!targetIdStrings.contains(existingId)) {
          player.removeMediaItem(i)
        }
      }

      queue.forEachIndexed { targetIndex, track ->
        val mediaId = track.id.toString()
        var currentIndex = -1
        for (j in 0 until player.mediaItemCount) {
          if (player.getMediaItemAt(j).mediaId == mediaId) {
            currentIndex = j
            break
          }
        }
        if (currentIndex == -1) {
          player.addMediaItem(targetIndex.coerceAtMost(player.mediaItemCount), track.toMediaItem())
        } else if (currentIndex != targetIndex) {
          player.moveMediaItem(currentIndex, targetIndex.coerceAtMost(player.mediaItemCount - 1))
        }
      }

      loadedMediaIds = targetIds
    } finally {
      isUpdatingTimeline = false
    }
  }

  private fun startProgressTicker() {
    progressJob?.cancel()
    progressJob = viewModelScope.launch {
      while (isActive) {
        val player = exoPlayer
        if (player != null && player.isPlaying) {
          val pos = player.currentPosition.coerceAtLeast(0L)
          val dur = player.duration.takeIf { it != C.TIME_UNSET && it > 0L }
          _uiState.update { state ->
            state.copy(
              currentPositionMs = pos,
              durationMs = dur ?: state.durationMs
            )
          }
        }
        delay(120L)
      }
    }
  }

  private fun stopPlaybackInternal() {
    playRequestJob?.cancel()
    progressJob?.cancel()
    exoPlayer?.let { player ->
      player.stop()
      player.clearMediaItems()
    }
    loadedMediaIds = emptyList()
    _uiState.update {
      it.copy(
        isPlaying = false,
        isBuffering = false,
        currentPositionMs = 0L,
      )
    }
  }

  override fun onCleared() {
    super.onCleared()
    playRequestJob?.cancel()
    progressJob?.cancel()
    exoPlayer?.let { player ->
      player.removeListener(playerListener)
      player.release()
    }
    exoPlayer = null
  }

  private fun AudioTrackEntity.toMediaItem(): MediaItem {
    val metadata = MediaMetadata.Builder()
      .setTitle(title)
      .setArtist(artist)
      .setAlbumTitle(album)
      .build()
    return MediaItem.Builder()
      .setUri(Uri.parse(uriString))
      .setMediaId(id.toString())
      .setMediaMetadata(metadata)
      .setTag(this)
      .build()
  }
}
