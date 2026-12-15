package com.stillon.app.data.local

import android.content.Context
import android.content.pm.ApplicationInfo
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

class StillOnConverters {
  @TypeConverter
  fun fromStatus(status: CommitmentStatus): String = status.name

  @TypeConverter
  fun toStatus(value: String): CommitmentStatus =
    runCatching { CommitmentStatus.valueOf(value) }.getOrDefault(CommitmentStatus.ACTIVE)
}

@Database(
  entities =
    [
      CommitmentEntity::class,
      CommitmentChangeEntity::class,
      PendingReviewEntity::class,
      MonitoredAppEntity::class,
      MonitoredChatEntity::class,
      ProcessedMessageEntity::class,
    ],
  version = 2,
  exportSchema = true,
)
@TypeConverters(StillOnConverters::class)
abstract class StillOnDatabase : RoomDatabase() {
  abstract fun stillOnDao(): StillOnDao

  companion object {
    val MIGRATION_1_2 =
      object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
          db.execSQL("ALTER TABLE commitment_changes ADD COLUMN rawOldValue TEXT")
          db.execSQL("ALTER TABLE commitment_changes ADD COLUMN rawNewValue TEXT")
        }
      }

    @Volatile private var instance: StillOnDatabase? = null

    fun getInstance(context: Context): StillOnDatabase =
      instance
        ?: synchronized(this) {
          instance
            ?: Room.databaseBuilder(
                context.applicationContext,
                StillOnDatabase::class.java,
                "stillon.db",
              )
              .addMigrations(MIGRATION_1_2)
              .apply {
                val isDebug =
                  (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
                if (isDebug) {
                  fallbackToDestructiveMigration(dropAllTables = true)
                }
              }
              .build()
              .also { instance = it }
        }
  }
}
