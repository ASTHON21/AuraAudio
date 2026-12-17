package com.example.data

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlin.math.PI
import kotlin.math.sin

sealed class ImportTrackResult {
  data class Imported(val track: AudioTrackEntity) : ImportTrackResult()
  data class Duplicate(val existingTrack: AudioTrackEntity) : ImportTrackResult()
  object Failed : ImportTrackResult()
}

data class AudioFingerprint(
  val sha256Hex: String,
  val sizeBytes: Long,
)

class AudioRepository(
  private val context: Context,
  private val dao: AudioTrackDao,
) {
  val allTracks: Flow<List<AudioTrackEntity>> = dao.getAllTracks()
  val allFolders: Flow<List<FolderEntity>> = dao.getAllFolders()

  fun getTracksForFolder(folderId: Long): Flow<List<AudioTrackEntity>> {
    return dao.getTracksForFolder(folderId)
  }

  suspend fun getAllTracksSync(): List<AudioTrackEntity> = withContext(Dispatchers.IO) {
    dao.getAllTracksSync()
  }

  suspend fun getTracksForFolderSync(folderId: Long): List<AudioTrackEntity> = withContext(Dispatchers.IO) {
    dao.getTracksForFolderSync(folderId)
  }

  suspend fun getFolderIdsForTrackSync(trackId: Long): List<Long> {
    return dao.getFolderIdsForTrackSync(trackId)
  }

  suspend fun createFolder(name: String): Long = withContext(Dispatchers.IO) {
    val cleanName = name.trim().ifEmpty { "New Folder" }
    dao.insertFolder(FolderEntity(name = cleanName))
  }

  suspend fun renameFolder(folderId: Long, newName: String) = withContext(Dispatchers.IO) {
    val cleanName = newName.trim().ifEmpty { "Folder" }
    dao.updateFolder(FolderEntity(id = folderId, name = cleanName))
  }

  suspend fun deleteFolder(folderId: Long) = withContext(Dispatchers.IO) {
    dao.clearFolderCrossRefs(folderId)
    dao.deleteFolderById(folderId)
  }

  suspend fun toggleTrackInFolder(trackId: Long, folderId: Long, isContained: Boolean) = withContext(Dispatchers.IO) {
    if (isContained) {
      dao.removeTrackFromFolder(trackId, folderId)
    } else {
      dao.insertTrackFolderCrossRef(TrackFolderCrossRef(trackId = trackId, folderId = folderId))
    }
  }

  suspend fun updateTrackMetadata(
    track: AudioTrackEntity,
    newTitle: String,
    newArtist: String,
    newAlbum: String,
  ) {
    dao.updateTrack(
      track.copy(
        title = newTitle.trim().ifEmpty { track.title },
        artist = newArtist.trim().ifEmpty { track.artist },
        album = newAlbum.trim().ifEmpty { track.album },
      )
    )
  }

  suspend fun deleteTrack(track: AudioTrackEntity) {
    withContext(Dispatchers.IO) {
      dao.clearTrackCrossRefs(track.id)
      track.coverUriString?.let { coverPath ->
        if (coverPath.startsWith("file://")) {
          runCatching { File(Uri.parse(coverPath).path ?: "").delete() }
        }
      }
      if (track.uriString.startsWith("file://")) {
        runCatching { File(Uri.parse(track.uriString).path ?: "").delete() }
      }
      dao.deleteTrackById(track.id)
    }
  }

  suspend fun importLocalAudioUri(uri: Uri): ImportTrackResult = withContext(Dispatchers.IO) {
    runCatching {
      try {
        context.contentResolver.takePersistableUriPermission(
          uri,
          Intent.FLAG_GRANT_READ_URI_PERMISSION
        )
      } catch (_: SecurityException) {
        // Not all providers support persistable permissions; safe to ignore
      }

      val uriString = uri.toString()
      // 1. Fast URI match check
      dao.findTrackByUri(uriString)?.let { existingByUri ->
        return@withContext ImportTrackResult.Duplicate(existingByUri)
      }

      // 2. Streamed SHA-256 audio fingerprint + byte size check
      val fingerprint = computeUriFingerprint(uri)
      if (fingerprint != null && fingerprint.sizeBytes > 0L) {
        backfillMissingFingerprintsIfNeeded()
        dao.findTrackByFingerprint(fingerprint.sha256Hex, fingerprint.sizeBytes)?.let { existingByHash ->
          return@withContext ImportTrackResult.Duplicate(existingByHash)
        }
      }

      val fallbackName = queryDisplayName(uri) ?: uri.lastPathSegment ?: "Untitled Audio"
      val cleanFallbackTitle = fallbackName.substringBeforeLast(".")

      val retriever = MediaMetadataRetriever()
      var title = cleanFallbackTitle
      var artist = "Unknown Artist"
      var album = "Local Sanctuary"
      var durationMs = 0L
      var mimeType = context.contentResolver.getType(uri) ?: "audio/mpeg"
      var bitrateBps = 0
      var sampleRateHz = 44100
      var bitDepth = 16
      var channels = 2
      var coverUriString: String? = null
      var dominantColorHex = 0xFF4F75FFL

      try {
        retriever.setDataSource(context, uri)
        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
          ?.takeIf { it.isNotBlank() }
          ?.let { title = it }
        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
          ?.takeIf { it.isNotBlank() }
          ?.let { artist = it }
        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
          ?.takeIf { it.isNotBlank() }
          ?.let { album = it }
        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
          ?.toLongOrNull()
          ?.let { durationMs = it }
        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)
          ?.takeIf { it.isNotBlank() }
          ?.let { mimeType = it }
        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)
          ?.toIntOrNull()
          ?.let { bitrateBps = it }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
          retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE)
            ?.toIntOrNull()
            ?.let { sampleRateHz = it }
          retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITS_PER_SAMPLE)
            ?.toIntOrNull()
            ?.let { bitDepth = it }
        }

        val embeddedPic = retriever.embeddedPicture
        if (embeddedPic != null && embeddedPic.isNotEmpty()) {
          val coversDir = File(context.filesDir, "covers").apply { mkdirs() }
          val coverFile = File(coversDir, "cover_${System.currentTimeMillis()}.jpg")
          FileOutputStream(coverFile).use { it.write(embeddedPic) }
          coverUriString = Uri.fromFile(coverFile).toString()

          val bitmap = BitmapFactory.decodeByteArray(embeddedPic, 0, embeddedPic.size)
          if (bitmap != null) {
            dominantColorHex = extractDominantColor(bitmap)
            bitmap.recycle()
          }
        }
      } finally {
        runCatching { retriever.release() }
      }

      val lowerMime = mimeType.lowercase()
      val lowerName = fallbackName.lowercase()
      val isLossless = lowerMime.contains("flac") ||
        lowerMime.contains("wav") ||
        lowerMime.contains("raw") ||
        lowerMime.contains("alac") ||
        lowerMime.contains("aiff") ||
        lowerName.endsWith(".flac") ||
        lowerName.endsWith(".wav") ||
        lowerName.endsWith(".alac") ||
        lowerName.endsWith(".aiff")

      val formatShort = when {
        lowerMime.contains("flac") || lowerName.endsWith(".flac") -> "FLAC"
        lowerMime.contains("wav") || lowerName.endsWith(".wav") -> "WAV"
        lowerMime.contains("alac") || lowerName.endsWith(".alac") -> "ALAC"
        lowerMime.contains("aac") || lowerName.endsWith(".m4a") -> "AAC"
        lowerMime.contains("ogg") || lowerName.endsWith(".ogg") -> "OGG"
        lowerMime.contains("opus") || lowerName.endsWith(".opus") -> "OPUS"
        else -> "MP3"
      }

      val bitrateKbps = if (bitrateBps > 0) {
        bitrateBps / 1000
      } else if (isLossless) {
        (sampleRateHz * bitDepth * channels) / 1000
      } else {
        320
      }

      val qualityBadge = when {
        isLossless && (sampleRateHz >= 88200 || bitDepth >= 24) -> "HI-RES"
        isLossless -> "LOSSLESS"
        else -> formatShort
      }

      val kHzString = if (sampleRateHz % 1000 == 0) {
        "${sampleRateHz / 1000}KHZ"
      } else {
        "${sampleRateHz / 1000.0}KHZ"
      }

      val technicalSpecLabel = if (isLossless) {
        "$kHzString / ${bitDepth}-BIT $formatShort"
      } else {
        "$kHzString / $bitrateKbps KBPS $formatShort"
      }

      val entity = AudioTrackEntity(
        title = title,
        artist = artist,
        album = album,
        uriString = uriString,
        coverUriString = coverUriString,
        durationMs = durationMs,
        mimeType = mimeType,
        bitrateKbps = bitrateKbps,
        sampleRateHz = sampleRateHz,
        bitDepth = bitDepth,
        channels = channels,
        isLossless = isLossless,
        qualityBadge = qualityBadge,
        technicalSpecLabel = technicalSpecLabel,
        dominantColorHex = dominantColorHex,
        fileHash = fingerprint?.sha256Hex.orEmpty(),
        fileSizeBytes = fingerprint?.sizeBytes ?: 0L,
      )
      val id = dao.insertTrack(entity)
      ImportTrackResult.Imported(entity.copy(id = id))
    }.getOrElse { ImportTrackResult.Failed }
  }

  suspend fun synthesizeCustomReferenceWav(
    title: String,
    artist: String,
    baseFrequencyHz: Double,
    durationSeconds: Int,
  ): AudioTrackEntity = withContext(Dispatchers.IO) {
    val sampleRate = 44100
    val channels = 2
    val bitsPerSample = 16
    val clampedDuration = durationSeconds.coerceIn(3, 120)
    val totalFrames = sampleRate * clampedDuration
    val dataSize = totalFrames * channels * (bitsPerSample / 8)

    val synthDir = File(context.filesDir, "synthesized").apply { mkdirs() }
    val outFile = File(synthDir, "aura_ref_${System.currentTimeMillis()}.wav")

    FileOutputStream(outFile).use { fos ->
      val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
      header.put("RIFF".toByteArray(Charsets.US_ASCII))
      header.putInt(36 + dataSize)
      header.put("WAVE".toByteArray(Charsets.US_ASCII))
      header.put("fmt ".toByteArray(Charsets.US_ASCII))
      header.putInt(16)
      header.putShort(1)
      header.putShort(channels.toShort())
      header.putInt(sampleRate)
      header.putInt(sampleRate * channels * (bitsPerSample / 8))
      header.putShort((channels * (bitsPerSample / 8)).toShort())
      header.putShort(bitsPerSample.toShort())
      header.put("data".toByteArray(Charsets.US_ASCII))
      header.putInt(dataSize)
      fos.write(header.array())

      val chunkFrames = 2048
      val buffer = ByteBuffer.allocate(chunkFrames * channels * 2).order(ByteOrder.LITTLE_ENDIAN)
      val fadeFrames = (sampleRate * 0.4).toInt().coerceAtLeast(1)

      var frame = 0
      while (frame < totalFrames) {
        buffer.clear()
        val end = minOf(frame + chunkFrames, totalFrames)
        while (frame < end) {
          val t = frame.toDouble() / sampleRate.toDouble()
          val env = when {
            frame < fadeFrames -> frame.toDouble() / fadeFrames
            frame > totalFrames - fadeFrames -> (totalFrames - frame).toDouble() / fadeFrames
            else -> 1.0
          }
          val lfo = 0.85 + 0.15 * sin(2.0 * PI * 0.25 * t)
          val fundamentalL = sin(2.0 * PI * baseFrequencyHz * t)
          val fundamentalR = sin(2.0 * PI * (baseFrequencyHz + 1.5) * t)
          val harmonicFifth = 0.28 * sin(2.0 * PI * (baseFrequencyHz * 1.498) * t)
          val subHarmonic = 0.20 * sin(2.0 * PI * (baseFrequencyHz * 0.5) * t)

          val sampleL = ((fundamentalL * 0.52 + harmonicFifth + subHarmonic) * env * lfo * 18000.0)
            .toInt()
            .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            .toShort()
          val sampleR = ((fundamentalR * 0.52 + harmonicFifth + subHarmonic) * env * lfo * 18000.0)
            .toInt()
            .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            .toShort()

          buffer.putShort(sampleL)
          buffer.putShort(sampleR)
          frame++
        }
        fos.write(buffer.array(), 0, buffer.position())
      }
    }

    val fingerprint = runCatching {
      FileInputStream(outFile).use { computeSha256AndSize(it) }
    }.getOrNull()

    val uri = Uri.fromFile(outFile)
    val entity = AudioTrackEntity(
      title = title.trim(),
      artist = artist.trim(),
      album = "${baseFrequencyHz.toInt()} Hz Reference Signal",
      uriString = uri.toString(),
      coverUriString = null,
      durationMs = clampedDuration * 1000L,
      mimeType = "audio/wav",
      bitrateKbps = 1411,
      sampleRateHz = sampleRate,
      bitDepth = bitsPerSample,
      channels = channels,
      isLossless = true,
      qualityBadge = "LOSSLESS",
      technicalSpecLabel = "44.1KHZ / 16-BIT WAV",
      dominantColorHex = if (baseFrequencyHz > 400.0) 0xFFFFA877L else 0xFF4F75FFL,
      fileHash = fingerprint?.sha256Hex.orEmpty(),
      fileSizeBytes = fingerprint?.sizeBytes ?: outFile.length(),
    )
    val id = dao.insertTrack(entity)
    entity.copy(id = id)
  }

  private suspend fun backfillMissingFingerprintsIfNeeded() {
    val missing = dao.getTracksMissingHash()
    if (missing.isEmpty()) return
    for (track in missing) {
      val uri = Uri.parse(track.uriString)
      val fp = computeUriFingerprint(uri)
      if (fp != null && fp.sizeBytes > 0L) {
        dao.updateTrack(
          track.copy(
            fileHash = fp.sha256Hex,
            fileSizeBytes = fp.sizeBytes
          )
        )
      }
    }
  }

  private fun computeUriFingerprint(uri: Uri): AudioFingerprint? {
    return runCatching {
      context.contentResolver.openInputStream(uri)?.use { input ->
        computeSha256AndSize(input)
      }
    }.getOrNull()
  }

  private fun queryDisplayName(uri: Uri): String? {
    return runCatching {
      context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { cursor ->
          if (cursor.moveToFirst()) {
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0) cursor.getString(idx) else null
          } else null
        }
    }.getOrNull()
  }

  private fun extractDominantColor(bitmap: android.graphics.Bitmap): Long {
    val cx = bitmap.width / 2
    val cy = bitmap.height / 2
    val pixel = bitmap.getPixel(cx.coerceAtLeast(0), cy.coerceAtLeast(0))
    val r = (pixel shr 16) and 0xFF
    val g = (pixel shr 8) and 0xFF
    val b = pixel and 0xFF
    if (r + g + b < 60) {
      return 0xFF4F75FFL
    }
    return (0xFF000000L) or (r.toLong() shl 16) or (g.toLong() shl 8) or b.toLong()
  }

  companion object {
    fun computeSha256AndSize(inputStream: InputStream): AudioFingerprint {
      val digest = MessageDigest.getInstance("SHA-256")
      val buffer = ByteArray(8192)
      var totalBytes = 0L
      while (true) {
        val read = inputStream.read(buffer)
        if (read <= 0) break
        digest.update(buffer, 0, read)
        totalBytes += read
      }
      val hex = digest.digest().joinToString(separator = "") { byte ->
        "%02x".format(byte)
      }
      return AudioFingerprint(sha256Hex = hex, sizeBytes = totalBytes)
    }
  }
}
