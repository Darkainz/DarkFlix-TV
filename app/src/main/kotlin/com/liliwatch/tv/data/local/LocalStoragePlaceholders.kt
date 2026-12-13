package com.liliwatch.tv.data.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "favorites")
data class FavoriteEntity(
    @PrimaryKey val animeId: String,
    val savedAt: Long,
)

@Entity(tableName = "history")
data class HistoryEntity(
    @PrimaryKey val animeId: String,
    val viewedAt: Long,
)

@Entity(tableName = "anime_sama_cache")
data class AnimeSamaCacheEntity(
    @PrimaryKey val key: String,
    val payload: String,
    val expiresAt: Long,
)

@Dao
interface LibraryDao {
    @Query("SELECT payload FROM anime_sama_cache WHERE `key` = :key AND expiresAt > :now LIMIT 1")
    suspend fun cachedPayload(key: String, now: Long): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun cachePayload(item: AnimeSamaCacheEntity)

    @Query("DELETE FROM anime_sama_cache WHERE `key` = :key")
    suspend fun deleteCachedPayload(key: String)

    @Query("DELETE FROM anime_sama_cache WHERE expiresAt <= :now")
    suspend fun deleteExpiredCachedPayloads(now: Long)

    @Query("SELECT animeId FROM favorites ORDER BY savedAt DESC")
    fun favoriteIds(): Flow<List<String>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun setFavorite(item: FavoriteEntity)

    @Query("DELETE FROM favorites WHERE animeId = :animeId")
    suspend fun removeFavorite(animeId: String)

    @Query("SELECT animeId FROM history ORDER BY viewedAt DESC")
    fun historyIds(): Flow<List<String>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun markViewed(item: HistoryEntity)
}

@Database(
    entities = [
        FavoriteEntity::class,
        HistoryEntity::class,
        AnimeSamaCacheEntity::class,
    ],
    version = 2,
    exportSchema = false,
)
abstract class LiliWatchDatabase : RoomDatabase() {
    abstract fun libraryDao(): LibraryDao

    companion object {
        @Volatile
        private var instance: LiliWatchDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `anime_sama_cache` (" +
                        "`key` TEXT NOT NULL, `payload` TEXT NOT NULL, `expiresAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`key`))",
                )
            }
        }

        fun create(context: Context): LiliWatchDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    LiliWatchDatabase::class.java,
                    "liliwatch-library",
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { instance = it }
            }
    }
}
