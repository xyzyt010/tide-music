package com.example.tidemusic.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** DAO for the yt-dlp download task list (spec Section 3). */
@Dao
interface DownloadTaskDao {

    @Query("SELECT * FROM download_tasks ORDER BY added_at DESC")
    fun observeAll(): Flow<List<DownloadTaskEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: DownloadTaskEntity): Long

    @Query("UPDATE download_tasks SET status = :status, progress = MAX(progress, :progress) WHERE id = :id AND status NOT LIKE 'Done%' AND status NOT LIKE 'Failed%'")
    suspend fun updateProgress(id: Long, status: String, progress: Int)

    @Query("UPDATE download_tasks SET status = :status, progress = 100, destination_path = :path WHERE id = :id")
    suspend fun updateFinal(id: Long, status: String, path: String?)

    /** Completed downloads with a known destination file, newest first (source-link backfill). */
    @Query("SELECT * FROM download_tasks WHERE destination_path IS NOT NULL AND destination_path != '' AND status LIKE 'Done%' ORDER BY added_at DESC")
    suspend fun getCompletedWithPaths(): List<DownloadTaskEntity>

    @Query("DELETE FROM download_tasks WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM download_tasks")
    suspend fun deleteAll()
}
