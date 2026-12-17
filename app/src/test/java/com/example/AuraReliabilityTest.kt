package com.example

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.media3.common.Player
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.AudioRepository
import com.example.data.AuraDatabase
import com.example.data.ImportTrackResult
import com.example.ui.AuraPlayerViewModel
import com.example.ui.RepeatMode
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AuraReliabilityTest {

  private lateinit var context: Context
  private lateinit var db: AuraDatabase
  private lateinit var repository: AudioRepository
  private val tempFiles = mutableListOf<File>()

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    db = Room.inMemoryDatabaseBuilder(context, AuraDatabase::class.java)
      .allowMainThreadQueries()
      .build()
    repository = AudioRepository(context, db.audioTrackDao())
  }

  @After
  fun tearDown() {
    db.close()
    tempFiles.forEach { it.delete() }
  }

  @Test
  fun `sha256 fingerprint is deterministic and tracks exact byte length`() {
    val payload = "AURA_PCM_SAMPLE_PAYLOAD_12345".toByteArray()
    val fp1 = AudioRepository.computeSha256AndSize(ByteArrayInputStream(payload))
    val fp2 = AudioRepository.computeSha256AndSize(ByteArrayInputStream(payload))
    val fpDifferent = AudioRepository.computeSha256AndSize(ByteArrayInputStream("DIFFERENT".toByteArray()))

    assertEquals(fp1.sha256Hex, fp2.sha256Hex)
    assertEquals(payload.size.toLong(), fp1.sizeBytes)
    assertNotEquals(fp1.sha256Hex, fpDifferent.sha256Hex)
  }

  @Test
  fun `duplicate import is blocked by URI and by identical content fingerprint`() = runBlocking {
    val originalTrack = repository.synthesizeCustomReferenceWav(
      title = "Sine 432",
      artist = "Aura Lab",
      baseFrequencyHz = 432.0,
      durationSeconds = 3
    )
    val originalFile = File(Uri.parse(originalTrack.uriString).path!!)
    tempFiles.add(originalFile)

    // 1. Re-importing exact same URI must be blocked as Duplicate
    val sameUriResult = repository.importLocalAudioUri(Uri.fromFile(originalFile))
    assertTrue(sameUriResult is ImportTrackResult.Duplicate)
    assertEquals(1, repository.getAllTracksSync().size)

    // 2. Copying exact same bytes to a new URI must still be blocked via SHA-256 fingerprint
    val copiedFile = File(context.cacheDir, "copy_sine_${System.currentTimeMillis()}.wav")
    originalFile.copyTo(copiedFile, overwrite = true)
    tempFiles.add(copiedFile)

    val copiedUriResult = repository.importLocalAudioUri(Uri.fromFile(copiedFile))
    assertTrue(copiedUriResult is ImportTrackResult.Duplicate)
    assertEquals(1, repository.getAllTracksSync().size)

    // 3. Distinct audio file imports cleanly as second track
    val distinctTrack = repository.synthesizeCustomReferenceWav(
      title = "Sine 528",
      artist = "Aura Lab",
      baseFrequencyHz = 528.0,
      durationSeconds = 3
    )
    tempFiles.add(File(Uri.parse(distinctTrack.uriString).path!!))
    assertEquals(2, repository.getAllTracksSync().size)
  }

  @Test
  fun `database migration 3 to 4 preserves existing tracks and folders`() {
    val dbName = "migration_test_${System.currentTimeMillis()}.db"
    val helperConfig = SupportSQLiteOpenHelper.Configuration.builder(context)
      .name(dbName)
      .callback(object : SupportSQLiteOpenHelper.Callback(3) {
        override fun onCreate(db: SupportSQLiteDatabase) {
          db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `audio_tracks` (
              `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
              `title` TEXT NOT NULL,
              `artist` TEXT NOT NULL,
              `album` TEXT NOT NULL,
              `uriString` TEXT NOT NULL,
              `coverUriString` TEXT,
              `durationMs` INTEGER NOT NULL,
              `mimeType` TEXT NOT NULL,
              `bitrateKbps` INTEGER NOT NULL,
              `sampleRateHz` INTEGER NOT NULL,
              `bitDepth` INTEGER NOT NULL,
              `channels` INTEGER NOT NULL,
              `isLossless` INTEGER NOT NULL,
              `qualityBadge` TEXT NOT NULL,
              `technicalSpecLabel` TEXT NOT NULL,
              `dominantColorHex` INTEGER NOT NULL,
              `addedAt` INTEGER NOT NULL
            )
            """.trimIndent()
          )
          db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `folders` (
              `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
              `name` TEXT NOT NULL,
              `createdAt` INTEGER NOT NULL
            )
            """.trimIndent()
          )
          db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `track_folder_cross_ref` (
              `trackId` INTEGER NOT NULL,
              `folderId` INTEGER NOT NULL,
              `addedAt` INTEGER NOT NULL,
              PRIMARY KEY(`trackId`, `folderId`)
            )
            """.trimIndent()
          )
          db.execSQL("CREATE INDEX IF NOT EXISTS `index_track_folder_cross_ref_folderId` ON `track_folder_cross_ref` (`folderId`)")
          db.execSQL("CREATE INDEX IF NOT EXISTS `index_track_folder_cross_ref_trackId` ON `track_folder_cross_ref` (`trackId`)")
          db.execSQL(
            """
            INSERT INTO audio_tracks (
              id, title, artist, album, uriString, coverUriString, durationMs, mimeType,
              bitrateKbps, sampleRateHz, bitDepth, channels, isLossless, qualityBadge,
              technicalSpecLabel, dominantColorHex, addedAt
            ) VALUES (
              1, 'Legacy Track', 'Artist', 'Album', 'content://legacy/1', NULL, 12000,
              'audio/flac', 900, 44100, 16, 2, 1, 'LOSSLESS', '44.1KHZ / 16-BIT FLAC', 0, 1000
            )
            """.trimIndent()
          )
          db.execSQL("INSERT INTO folders (id, name, createdAt) VALUES (1, 'Favorites', 1000)")
          db.execSQL("INSERT INTO track_folder_cross_ref (trackId, folderId, addedAt) VALUES (1, 1, 1000)")
        }

        override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
      })
      .build()

    val openHelper = FrameworkSQLiteOpenHelperFactory().create(helperConfig)
    val v3Db = openHelper.writableDatabase
    v3Db.close()

    val migratedDb = Room.databaseBuilder(context, AuraDatabase::class.java, dbName)
      .addMigrations(AuraDatabase.MIGRATION_3_4)
      .allowMainThreadQueries()
      .build()

    try {
      val tracks = runBlocking { migratedDb.audioTrackDao().getAllTracksSync() }
      assertEquals(1, tracks.size)
      assertEquals("Legacy Track", tracks.first().title)
      assertEquals("", tracks.first().fileHash)
      assertEquals(0L, tracks.first().fileSizeBytes)

      val folderTracks = runBlocking { migratedDb.audioTrackDao().getTracksForFolderSync(1L) }
      assertEquals(1, folderTracks.size)
    } finally {
      migratedDb.close()
      context.deleteDatabase(dbName)
    }
  }

  @Test
  fun `repeat mode defaults to ALL and maps deterministically to Media3`() {
    assertEquals(Player.REPEAT_MODE_ALL, RepeatMode.ALL.toMedia3RepeatMode())
    assertEquals(Player.REPEAT_MODE_ONE, RepeatMode.ONE.toMedia3RepeatMode())
    assertEquals(Player.REPEAT_MODE_OFF, RepeatMode.OFF.toMedia3RepeatMode())

    assertEquals(RepeatMode.ALL, RepeatMode.fromMedia3RepeatMode(Player.REPEAT_MODE_ALL))
    assertEquals(RepeatMode.ONE, RepeatMode.fromMedia3RepeatMode(Player.REPEAT_MODE_ONE))
    assertEquals(RepeatMode.OFF, RepeatMode.fromMedia3RepeatMode(Player.REPEAT_MODE_OFF))

    val viewModel = AuraPlayerViewModel(context as Application)
    assertEquals(RepeatMode.ALL, viewModel.uiState.value.repeatMode)
    viewModel.cycleRepeatMode()
    assertEquals(RepeatMode.ONE, viewModel.uiState.value.repeatMode)
    viewModel.cycleRepeatMode()
    assertEquals(RepeatMode.OFF, viewModel.uiState.value.repeatMode)
    viewModel.cycleRepeatMode()
    assertEquals(RepeatMode.ALL, viewModel.uiState.value.repeatMode)
  }
}
