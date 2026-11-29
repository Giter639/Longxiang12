package com.focusdu.app.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * T7-03 本地数据存储与离线：全 App 唯一数据库。
 * 表结构变更必须过 Code Review（R1），因为涉及历史报告兼容。
 */
@Database(
    entities = [
        PomodoroSessionEntity::class,
        PomodoroCheckpointEntity::class,
        TrackEventEntity::class,
        VisionSampleEntity::class,
        ReportEntity::class,
        BaselineEntity::class,
    ],
    version = 2,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun trackEventDao(): TrackEventDao
    abstract fun visionSampleDao(): VisionSampleDao
    abstract fun sessionDao(): SessionDao
    abstract fun checkpointDao(): CheckpointDao
    abstract fun reportDao(): ReportDao
    abstract fun baselineDao(): BaselineDao

    companion object {
        /** v1→v2（X36）：checkpoint 增加 bootCount 列，用于跨重启检测 */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE checkpoint ADD COLUMN bootCount INTEGER NOT NULL DEFAULT 0")
            }
        }

        fun build(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "focusdu.db")
                .addMigrations(MIGRATION_1_2)
                .build()
    }
}
