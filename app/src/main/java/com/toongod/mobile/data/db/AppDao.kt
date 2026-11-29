package com.toongod.mobile.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface AppDao {

    @Query("SELECT * FROM favorites ORDER BY addedAt DESC")
    fun observeFavorites(): Flow<List<FavoriteEntity>>

    @Query("SELECT EXISTS(SELECT 1 FROM favorites WHERE seriesKey = :seriesKey)")
    fun observeIsFavorite(seriesKey: String): Flow<Boolean>

    @Query("SELECT EXISTS(SELECT 1 FROM favorites WHERE seriesKey = :seriesKey)")
    suspend fun isFavorite(seriesKey: String): Boolean

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFavorite(item: FavoriteEntity)

    @Query("DELETE FROM favorites WHERE seriesKey = :seriesKey")
    suspend fun deleteFavorite(seriesKey: String)

    @Query("DELETE FROM favorites")
    suspend fun clearAllFavorites()

    @Query("SELECT * FROM reading_history ORDER BY updatedAt DESC")
    fun observeHistory(): Flow<List<HistoryEntity>>

    @Query("SELECT * FROM reading_history WHERE seriesKey = :seriesKey LIMIT 1")
    suspend fun getHistoryForSeries(seriesKey: String): HistoryEntity?

    @Query("SELECT * FROM reading_history ORDER BY updatedAt DESC LIMIT 1")
    fun observeLatestHistory(): Flow<HistoryEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertHistory(item: HistoryEntity)

    @Query("DELETE FROM reading_history WHERE seriesKey = :seriesKey")
    suspend fun deleteHistory(seriesKey: String)

    @Query("DELETE FROM reading_history")
    suspend fun clearAllHistory()

    @Query("SELECT chapterKey FROM read_chapters WHERE seriesKey = :seriesKey")
    fun observeReadChapterKeys(seriesKey: String): Flow<List<String>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun markChapterRead(item: ReadChapterEntity)

    @Query("DELETE FROM read_chapters")
    suspend fun clearAllReadChapters()
}
