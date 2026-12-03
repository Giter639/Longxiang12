package com.focusdu.app.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update

@Dao
interface PlanItemDao {
    @Insert
    suspend fun insert(item: PlanItemEntity): Long

    @Update
    suspend fun update(item: PlanItemEntity)

    @Delete
    suspend fun delete(item: PlanItemEntity)

    @Query("SELECT * FROM plan_items WHERE id = :id LIMIT 1")
    suspend fun byId(id: Long): PlanItemEntity?

    @Query("SELECT * FROM plan_items WHERE dateEpochDay = :dateEpochDay ORDER BY startMinuteOfDay, id")
    suspend fun byDate(dateEpochDay: Long): List<PlanItemEntity>

    @Query("SELECT * FROM plan_items WHERE dateEpochDay BETWEEN :start AND :end ORDER BY dateEpochDay, startMinuteOfDay, id")
    suspend fun between(start: Long, end: Long): List<PlanItemEntity>

    @Query("SELECT * FROM plan_items WHERE completed = 0 AND dateEpochDay >= :fromDate ORDER BY dateEpochDay, startMinuteOfDay, id LIMIT :limit")
    suspend fun upcomingIncomplete(fromDate: Long, limit: Int): List<PlanItemEntity>

    @Query(
        "SELECT * FROM plan_items WHERE completed = 0 AND type = :type AND dateEpochDay >= :fromDate " +
            "ORDER BY dateEpochDay, startMinuteOfDay, id LIMIT :limit",
    )
    suspend fun upcomingIncompleteByType(
        fromDate: Long,
        type: String,
        limit: Int,
    ): List<PlanItemEntity>

    @Query("SELECT COUNT(*) FROM plan_items")
    suspend fun count(): Int

    @Query("SELECT * FROM plan_items WHERE demo = 1")
    suspend fun demoItems(): List<PlanItemEntity>

    @Query("SELECT COUNT(*) FROM plan_items WHERE demo = 1")
    suspend fun demoCount(): Int

    @Query("DELETE FROM plan_items WHERE demo = 1")
    suspend fun deleteDemoItems()

    @Query("UPDATE plan_items SET completed = :completed, updatedAtWall = :updatedAtWall WHERE id = :id")
    suspend fun setCompleted(id: Long, completed: Boolean, updatedAtWall: Long)

    @Query("SELECT * FROM plan_items WHERE completed = 0 AND dateEpochDay >= :fromDate ORDER BY dateEpochDay, startMinuteOfDay, id")
    suspend fun scheduleCandidates(fromDate: Long): List<PlanItemEntity>
}

@Dao
interface PlanSubtaskDao {
    @Insert
    suspend fun insertAll(items: List<PlanSubtaskEntity>)

    @Query("SELECT * FROM plan_subtasks WHERE planItemId = :planItemId ORDER BY sortOrder, id")
    suspend fun byItem(planItemId: Long): List<PlanSubtaskEntity>

    @Query("DELETE FROM plan_subtasks WHERE planItemId = :planItemId")
    suspend fun deleteForItem(planItemId: Long)

    @Query("DELETE FROM plan_subtasks WHERE planItemId IN (SELECT id FROM plan_items WHERE demo = 1)")
    suspend fun deleteDemoSubtasks()

    @Query("UPDATE plan_subtasks SET completed = :completed WHERE id = :id")
    suspend fun setCompleted(id: Long, completed: Boolean)
}
