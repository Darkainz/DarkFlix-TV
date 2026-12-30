package com.darkflix.tv.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * The offline downloads, in a database of their own: each row carries the headers, cookies and keyed
 * subtitle addresses of its stream, so it must stay on the device. The backup rules only include what
 * they name, and they do not name this one.
 */
@Database(
    entities = [DownloadEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class DarkFlixDownloadDatabase : RoomDatabase() {
    abstract fun downloadDao(): DownloadDao

    companion object {
        const val NAME = "darkflix-downloads"

        @Volatile
        private var instance: DarkFlixDownloadDatabase? = null

        fun create(context: Context): DarkFlixDownloadDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(context.applicationContext, DarkFlixDownloadDatabase::class.java, NAME)
                    .fallbackToDestructiveMigrationOnDowngrade(dropAllTables = true)
                    .build()
                    .also { instance = it }
            }
    }
}
