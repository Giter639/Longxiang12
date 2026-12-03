package com.focusdu.app.data.plan

import androidx.room.withTransaction
import com.focusdu.app.data.db.AppDatabase
import com.focusdu.app.data.db.PlanItemEntity
import com.focusdu.app.data.db.PlanSubtaskEntity
import com.focusdu.app.plan.TaskReminderScheduler
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate

enum class PlanItemType(val storageValue: String) {
    FOCUS_TASK("FOCUS_TASK"),
    EVENT("EVENT");

    companion object {
        fun fromStorage(value: String): PlanItemType =
            entries.firstOrNull { it.storageValue == value } ?: FOCUS_TASK
    }
}

data class PlanSubtaskDraft(
    val id: Long = 0,
    val title: String,
    val completed: Boolean = false,
)

data class PlanItemDraft(
    val id: Long = 0,
    val type: PlanItemType,
    val title: String,
    val note: String = "",
    val date: LocalDate,
    val startMinuteOfDay: Int,
    val durationMinutes: Int,
    val completed: Boolean = false,
    val demo: Boolean = false,
    val subtasks: List<PlanSubtaskDraft> = emptyList(),
)

data class PlanEntry(
    val item: PlanItemEntity,
    val subtasks: List<PlanSubtaskEntity>,
) {
    val type: PlanItemType get() = PlanItemType.fromStorage(item.type)
}

class PlanTaskRepository(
    private val db: AppDatabase,
    private val reminderScheduler: TaskReminderScheduler,
) {
    private val seedMutex = Mutex()

    suspend fun entriesForDate(date: LocalDate): List<PlanEntry> =
        db.planItemDao().byDate(date.toEpochDay()).map { item ->
            PlanEntry(item, db.planSubtaskDao().byItem(item.id))
        }

    suspend fun entriesBetween(start: LocalDate, endInclusive: LocalDate): List<PlanEntry> =
        db.planItemDao().between(start.toEpochDay(), endInclusive.toEpochDay()).map { item ->
            PlanEntry(item, db.planSubtaskDao().byItem(item.id))
        }

    suspend fun byId(id: Long): PlanEntry? {
        val item = db.planItemDao().byId(id) ?: return null
        return PlanEntry(item, db.planSubtaskDao().byItem(id))
    }

    suspend fun nextFocusTask(fromDate: LocalDate = LocalDate.now()): PlanItemEntity? =
        db.planItemDao().upcomingIncompleteByType(
            fromDate = fromDate.toEpochDay(),
            type = PlanItemType.FOCUS_TASK.storageValue,
            limit = 1,
        ).firstOrNull()

    suspend fun save(draft: PlanItemDraft): Long {
        require(draft.title.isNotBlank()) { "title is required" }
        val now = System.currentTimeMillis()
        val itemId = db.withTransaction {
            val existing = draft.id.takeIf { it > 0 }?.let { db.planItemDao().byId(it) }
            val item = PlanItemEntity(
                id = existing?.id ?: 0,
                type = draft.type.storageValue,
                title = draft.title.trim(),
                note = draft.note.trim(),
                dateEpochDay = draft.date.toEpochDay(),
                startMinuteOfDay = draft.startMinuteOfDay.coerceIn(0, 23 * 60 + 59),
                durationMinutes = draft.durationMinutes.coerceIn(1, 24 * 60),
                completed = draft.completed,
                demo = draft.demo,
                createdAtWall = existing?.createdAtWall ?: now,
                updatedAtWall = now,
            )
            val savedId = if (item.id == 0L) {
                db.planItemDao().insert(item)
            } else {
                db.planItemDao().update(item)
                item.id
            }
            db.planSubtaskDao().deleteForItem(savedId)
            val subtasks = draft.subtasks
                .filter { it.title.isNotBlank() }
                .mapIndexed { index, subtask ->
                    PlanSubtaskEntity(
                        planItemId = savedId,
                        title = subtask.title.trim(),
                        completed = subtask.completed,
                        sortOrder = index,
                    )
                }
            if (subtasks.isNotEmpty()) db.planSubtaskDao().insertAll(subtasks)
            savedId
        }
        val saved = db.planItemDao().byId(itemId)!!
        if (saved.demo) reminderScheduler.cancel(saved.id) else reminderScheduler.schedule(saved)
        return itemId
    }

    suspend fun setCompleted(id: Long, completed: Boolean) {
        db.planItemDao().setCompleted(id, completed, System.currentTimeMillis())
        val item = db.planItemDao().byId(id) ?: return
        if (completed || item.demo) reminderScheduler.cancel(id) else reminderScheduler.schedule(item)
    }

    suspend fun setSubtaskCompleted(id: Long, completed: Boolean) {
        db.planSubtaskDao().setCompleted(id, completed)
    }

    suspend fun delete(id: Long) {
        db.withTransaction {
            val item = db.planItemDao().byId(id) ?: return@withTransaction
            db.planSubtaskDao().deleteForItem(id)
            db.planItemDao().delete(item)
        }
        reminderScheduler.cancel(id)
    }

    suspend fun demoCount(): Int = db.planItemDao().demoCount()

    suspend fun clearDemoData() {
        db.withTransaction {
            val ids = db.planItemDao().demoItems().map { it.id }
            db.planSubtaskDao().deleteDemoSubtasks()
            db.planItemDao().deleteDemoItems()
            ids.forEach(reminderScheduler::cancel)
        }
    }

    suspend fun seedDemoDataIfEmpty(): Boolean = seedMutex.withLock {
        if (db.planItemDao().count() > 0) return@withLock false
        val today = LocalDate.now()
        val demos = listOf(
            PlanItemDraft(
                type = PlanItemType.FOCUS_TASK,
                title = "复习数据结构",
                note = "演示任务：整理树与图的重点",
                date = today,
                startMinuteOfDay = 9 * 60 + 30,
                durationMinutes = 25,
                demo = true,
                subtasks = listOf(
                    PlanSubtaskDraft(title = "复习二叉树遍历"),
                    PlanSubtaskDraft(title = "整理图的最短路径"),
                ),
            ),
            PlanItemDraft(
                type = PlanItemType.EVENT,
                title = "软件工程课程",
                note = "演示日程：课程与地点",
                date = today,
                startMinuteOfDay = 11 * 60,
                durationMinutes = 60,
                demo = true,
            ),
            PlanItemDraft(
                type = PlanItemType.FOCUS_TASK,
                title = "完成课程报告提纲",
                note = "演示任务：完成后再勾选",
                date = today.plusDays(1),
                startMinuteOfDay = 18 * 60,
                durationMinutes = 45,
                demo = true,
            ),
        )
        demos.forEach {
            save(it.copy(demo = true))
        }
        true
    }

    suspend fun scheduleUpcoming() {
        val today = LocalDate.now().toEpochDay()
        db.planItemDao().scheduleCandidates(today)
            .filterNot { it.demo }
            .forEach(reminderScheduler::schedule)
    }
}
