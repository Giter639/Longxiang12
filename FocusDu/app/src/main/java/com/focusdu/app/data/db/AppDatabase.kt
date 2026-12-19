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
        PlanItemEntity::class,
        PlanSubtaskEntity::class,
    ],
    version = 7,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun trackEventDao(): TrackEventDao
    abstract fun visionSampleDao(): VisionSampleDao
    abstract fun sessionDao(): SessionDao
    abstract fun checkpointDao(): CheckpointDao
    abstract fun reportDao(): ReportDao
    abstract fun baselineDao(): BaselineDao
    abstract fun planItemDao(): PlanItemDao
    abstract fun planSubtaskDao(): PlanSubtaskDao

    companion object {
        /** v1→v2（X36）：checkpoint 增加 bootCount 列，用于跨重启检测 */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE checkpoint ADD COLUMN bootCount INTEGER NOT NULL DEFAULT 0")
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sessions ADD COLUMN taskId INTEGER")
                db.execSQL("ALTER TABLE sessions ADD COLUMN taskTitleSnapshot TEXT")
                db.execSQL("ALTER TABLE checkpoint ADD COLUMN taskId INTEGER")
                db.execSQL("ALTER TABLE checkpoint ADD COLUMN taskTitleSnapshot TEXT")
                db.execSQL("ALTER TABLE reports ADD COLUMN taskTitleSnapshot TEXT")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS plan_items (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        type TEXT NOT NULL,
                        title TEXT NOT NULL,
                        note TEXT NOT NULL,
                        dateEpochDay INTEGER NOT NULL,
                        startMinuteOfDay INTEGER NOT NULL,
                        durationMinutes INTEGER NOT NULL,
                        completed INTEGER NOT NULL,
                        demo INTEGER NOT NULL,
                        createdAtWall INTEGER NOT NULL,
                        updatedAtWall INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_plan_items_dateEpochDay ON plan_items(dateEpochDay)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_plan_items_type ON plan_items(type)")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS plan_subtasks (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        planItemId INTEGER NOT NULL,
                        title TEXT NOT NULL,
                        completed INTEGER NOT NULL,
                        sortOrder INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_plan_subtasks_planItemId ON plan_subtasks(planItemId)")
            }
        }

        /** v3→v4（X51）：保存无髋部场景下的耳肩三维校准向量。 */
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                listOf(
                    "bodyUpX",
                    "bodyUpY",
                    "bodyUpZ",
                    "bodySideX",
                    "bodySideY",
                    "bodySideZ",
                    "bodyForwardX",
                    "bodyForwardY",
                    "bodyForwardZ",
                    "bodyShoulderWidthMeters",
                ).forEach { column ->
                    db.execSQL("ALTER TABLE baseline ADD COLUMN $column REAL")
                }
            }
        }

        /** v4→v5（X52）：保存个人正常肩线角，用于三维肩轴相对倾斜判定。 */
        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE baseline ADD COLUMN bodyShoulderTiltDeg REAL")
            }
        }

        /** v5→v6（X63）：保存主用户人脸/上半身模板和位置锚点，仅存数值特征。 */
        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE baseline ADD COLUMN primaryIdentityJson TEXT")
            }
        }

        /** v6→v7（X82）：保存第二校准点（读写姿势）的头部俯仰/偏航和上身角度，全部可空。 */
        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE baseline ADD COLUMN studyPitchDeg REAL")
                db.execSQL("ALTER TABLE baseline ADD COLUMN studyYawDeg REAL")
                db.execSQL("ALTER TABLE baseline ADD COLUMN studyForwardDeg REAL")
                db.execSQL("ALTER TABLE baseline ADD COLUMN studyShoulderTiltDeg REAL")
                db.execSQL("ALTER TABLE baseline ADD COLUMN studySampleCount INTEGER")
            }
        }

        fun build(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "focusdu.db")
                .addMigrations(
                    MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7,
                )
                .build()
    }
}
