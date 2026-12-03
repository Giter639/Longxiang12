package com.focusdu.app.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "plan_items",
    indices = [Index("dateEpochDay"), Index("type")],
)
data class PlanItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val type: String,
    val title: String,
    val note: String = "",
    val dateEpochDay: Long,
    val startMinuteOfDay: Int,
    val durationMinutes: Int,
    val completed: Boolean = false,
    val demo: Boolean = false,
    val createdAtWall: Long,
    val updatedAtWall: Long,
)

@Entity(
    tableName = "plan_subtasks",
    indices = [Index("planItemId")],
)
data class PlanSubtaskEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val planItemId: Long,
    val title: String,
    val completed: Boolean = false,
    val sortOrder: Int,
)
