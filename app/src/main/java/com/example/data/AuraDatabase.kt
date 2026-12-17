package com.example.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
  entities = [
    AudioTrackEntity::class,
    FolderEntity::class,
    TrackFolderCrossRef::class,
  ],
  version = 4,
  exportSchema = false
)
abstract class AuraDatabase : RoomDatabase() {
  abstract fun audioTrackDao(): AudioTrackDao

  companion object {
    val MIGRATION_3_4 = object : Migration(3, 4) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE audio_tracks ADD COLUMN fileHash TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE audio_tracks ADD COLUMN fileSizeBytes INTEGER NOT NULL DEFAULT 0")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_audio_tracks_uriString` ON `audio_tracks` (`uriString`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_audio_tracks_fileHash_fileSizeBytes` ON `audio_tracks` (`fileHash`, `fileSizeBytes`)")
      }
    }

    @Volatile
    private var INSTANCE: AuraDatabase? = null

    fun getDatabase(context: Context): AuraDatabase {
      return INSTANCE ?: synchronized(this) {
        val instance = Room.databaseBuilder(
          context.applicationContext,
          AuraDatabase::class.java,
          "aura_audio_db"
        )
          .addMigrations(MIGRATION_3_4)
          .fallbackToDestructiveMigration()
          .build()
        INSTANCE = instance
        instance
      }
    }
  }
}
