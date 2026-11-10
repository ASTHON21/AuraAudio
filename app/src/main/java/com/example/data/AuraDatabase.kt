package com.example.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
  entities = [
    AudioTrackEntity::class,
    FolderEntity::class,
    TrackFolderCrossRef::class,
  ],
  version = 3,
  exportSchema = false
)
abstract class AuraDatabase : RoomDatabase() {
  abstract fun audioTrackDao(): AudioTrackDao

  companion object {
    @Volatile
    private var INSTANCE: AuraDatabase? = null

    fun getDatabase(context: Context): AuraDatabase {
      return INSTANCE ?: synchronized(this) {
        val instance = Room.databaseBuilder(
          context.applicationContext,
          AuraDatabase::class.java,
          "aura_audio_db"
        )
          .fallbackToDestructiveMigration()
          .build()
        INSTANCE = instance
        instance
      }
    }
  }
}
