package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface AudioTrackDao {
  // Track operations
  @Query("SELECT * FROM audio_tracks ORDER BY addedAt DESC")
  fun getAllTracks(): Flow<List<AudioTrackEntity>>

  @Query("SELECT * FROM audio_tracks ORDER BY addedAt DESC")
  suspend fun getAllTracksSync(): List<AudioTrackEntity>

  @Query("SELECT * FROM audio_tracks WHERE id = :id")
  suspend fun getTrackById(id: Long): AudioTrackEntity?

  @Query("SELECT * FROM audio_tracks WHERE uriString = :uriString LIMIT 1")
  suspend fun findTrackByUri(uriString: String): AudioTrackEntity?

  @Query(
    """
    SELECT * FROM audio_tracks
    WHERE fileHash = :fileHash
      AND fileSizeBytes = :fileSizeBytes
      AND fileHash != ''
    LIMIT 1
    """
  )
  suspend fun findTrackByFingerprint(fileHash: String, fileSizeBytes: Long): AudioTrackEntity?

  @Query("SELECT * FROM audio_tracks WHERE fileHash = ''")
  suspend fun getTracksMissingHash(): List<AudioTrackEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertTrack(track: AudioTrackEntity): Long

  @Update
  suspend fun updateTrack(track: AudioTrackEntity)

  @Query("DELETE FROM audio_tracks WHERE id = :id")
  suspend fun deleteTrackById(id: Long)

  // Folder operations
  @Query("SELECT * FROM folders ORDER BY createdAt ASC")
  fun getAllFolders(): Flow<List<FolderEntity>>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertFolder(folder: FolderEntity): Long

  @Update
  suspend fun updateFolder(folder: FolderEntity)

  @Query("DELETE FROM folders WHERE id = :folderId")
  suspend fun deleteFolderById(folderId: Long)

  // Folder <-> Track relations
  @Insert(onConflict = OnConflictStrategy.IGNORE)
  suspend fun insertTrackFolderCrossRef(crossRef: TrackFolderCrossRef)

  @Query("DELETE FROM track_folder_cross_ref WHERE trackId = :trackId AND folderId = :folderId")
  suspend fun removeTrackFromFolder(trackId: Long, folderId: Long)

  @Query("DELETE FROM track_folder_cross_ref WHERE folderId = :folderId")
  suspend fun clearFolderCrossRefs(folderId: Long)

  @Query("DELETE FROM track_folder_cross_ref WHERE trackId = :trackId")
  suspend fun clearTrackCrossRefs(trackId: Long)

  @Query("""
    SELECT t.* FROM audio_tracks t
    INNER JOIN track_folder_cross_ref r ON t.id = r.trackId
    WHERE r.folderId = :folderId
    ORDER BY r.addedAt DESC
  """)
  fun getTracksForFolder(folderId: Long): Flow<List<AudioTrackEntity>>

  @Query("""
    SELECT t.* FROM audio_tracks t
    INNER JOIN track_folder_cross_ref r ON t.id = r.trackId
    WHERE r.folderId = :folderId
    ORDER BY r.addedAt DESC
  """)
  suspend fun getTracksForFolderSync(folderId: Long): List<AudioTrackEntity>

  @Query("SELECT folderId FROM track_folder_cross_ref WHERE trackId = :trackId")
  fun getFolderIdsForTrack(trackId: Long): Flow<List<Long>>

  @Query("SELECT folderId FROM track_folder_cross_ref WHERE trackId = :trackId")
  suspend fun getFolderIdsForTrackSync(trackId: Long): List<Long>
}
