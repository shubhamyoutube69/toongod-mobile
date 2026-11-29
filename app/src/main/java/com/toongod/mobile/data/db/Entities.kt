package com.toongod.mobile.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "favorites")
data class FavoriteEntity(
    @PrimaryKey val seriesKey: String,
    val seriesUrl: String,
    val title: String,
    val coverUrl: String,
    val latestChapter: String,
    val addedAt: Long
)

@Entity(tableName = "reading_history")
data class HistoryEntity(
    @PrimaryKey val seriesKey: String,
    val seriesUrl: String,
    val seriesTitle: String,
    val coverUrl: String,
    val lastChapterKey: String,
    val lastChapterUrl: String,
    val lastChapterTitle: String,
    val scrollImageIndex: Int,
    val scrollImageProgress: Float,
    val updatedAt: Long
)

@Entity(
    tableName = "read_chapters",
    indices = [Index(value = ["seriesKey"])]
)
data class ReadChapterEntity(
    @PrimaryKey val chapterKey: String,
    val seriesKey: String,
    val readAt: Long
)
