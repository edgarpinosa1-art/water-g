package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [DownloadTaskEntity::class, VaultMediaEntity::class],
    version = 2,
    exportSchema = false
)
abstract class ClearCutDatabase : RoomDatabase() {
    abstract fun downloadDao(): DownloadDao
    abstract fun vaultDao(): VaultDao

    companion object {
        @Volatile
        private var INSTANCE: ClearCutDatabase? = null

        fun getInstance(context: Context): ClearCutDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    ClearCutDatabase::class.java,
                    "clearcut_local.db"
                )
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
