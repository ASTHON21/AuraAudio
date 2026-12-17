package com.example.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
  tableName = "audio_tracks",
  indices = [
    Index(value = ["uriString"]),
    Index(value = ["fileHash", "fileSizeBytes"])
  ]
)
data class AudioTrackEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val title: String,
  val artist: String,
  val album: String,
  val uriString: String,
  val coverUriString: String? = null,
  val durationMs: Long,
  val mimeType: String,
  val bitrateKbps: Int,
  val sampleRateHz: Int,
  val bitDepth: Int,
  val channels: Int,
  val isLossless: Boolean,
  val qualityBadge: String,
  val technicalSpecLabel: String,
  val dominantColorHex: Long = 0xFF4F75FF,
  val addedAt: Long = System.currentTimeMillis(),
  val fileHash: String = "",
  val fileSizeBytes: Long = 0L,
)

@Entity(tableName = "folders")
data class FolderEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val name: String,
  val createdAt: Long = System.currentTimeMillis(),
)

@Entity(
  tableName = "track_folder_cross_ref",
  primaryKeys = ["trackId", "folderId"],
  indices = [Index(value = ["folderId"]), Index(value = ["trackId"])]
)
data class TrackFolderCrossRef(
  val trackId: Long,
  val folderId: Long,
  val addedAt: Long = System.currentTimeMillis(),
)
