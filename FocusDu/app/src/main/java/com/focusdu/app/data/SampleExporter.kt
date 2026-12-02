package com.focusdu.app.data

import android.content.Context
import com.focusdu.app.data.db.AppDatabase
import java.io.File

/**
 * X41 精度基线：把落盘的视觉样本导出成 CSV，供端侧/PC 侧评测。
 *
 * 为什么需要：RollingCleaner 在报告生成后会立即删除该轮原始样本，
 * 精度验证必须在这之前导出；导出文件放在应用私有目录 files/exports/，
 * 可用 adb pull 取出（见 docs/精度自测说明.md）。
 *
 * CSV 列：sessionId,atMs,state,distanceBand,drowsiness,conf,faceScale,pitchDeg,yawDeg,lumFace,lumBackground,lightClass
 */
class SampleExporter(
    private val context: Context,
    private val db: AppDatabase,
) {

    /** @return 导出的文件；无样本时返回 null */
    suspend fun exportAll(): File? {
        val rows = db.visionSampleDao().all()
        if (rows.isEmpty()) return null
        val dir = File(context.filesDir, "exports").apply { mkdirs() }
        val file = File(dir, "vision_samples_${System.currentTimeMillis()}.csv")
        file.bufferedWriter().use { w ->
            w.appendLine(HEADER)
            rows.forEach { s ->
                w.appendLine(
                    listOf(
                        s.sessionId, s.atMs, s.state, s.distanceBand, s.drowsiness,
                        s.conf, s.faceScale, s.pitchDeg, s.yawDeg,
                        s.lumFace, s.lumBackground, s.lightClass,
                    ).joinToString(",")
                )
            }
        }
        return file
    }

    companion object {
        const val HEADER =
            "sessionId,atMs,state,distanceBand,drowsiness,conf,faceScale,pitchDeg,yawDeg,lumFace,lumBackground,lightClass"
    }
}