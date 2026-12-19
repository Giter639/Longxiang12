package com.focusdu.app.report

import com.focusdu.app.ai.CoachReportContext
import com.focusdu.app.ai.ReportCoachContextBuilder
import com.focusdu.app.core.EventTypes
import com.focusdu.app.core.MonotonicClock
import com.focusdu.app.core.TrackEvent
import com.focusdu.app.data.RollingCleaner
import com.focusdu.app.data.db.AppDatabase
import com.focusdu.app.data.db.ReportEntity
import com.focusdu.app.track.Tracker
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.roundToInt

/**
 * T6-01 番茄结束自动生成报告：聚合本轮埋点 → 本地生成 → 落库 → 清理原始视觉样本。
 * 离线全流程可用（无任何网络代码）；验收「结束 3s 内出报告」由 REPORT_GENERATED
 * 埋点的 metricMs 记录耗时，D9 联调时核对。
 */
class ReportGenerator(
    private val db: AppDatabase,
    private val tracker: Tracker,
    private val clock: MonotonicClock,
    private val cleaner: RollingCleaner,
) {
    private val generationMutex = Mutex()

    suspend fun generate(sessionId: Long): ReportEntity? =
        generationMutex.withLock { generateLocked(sessionId) }

    private suspend fun generateLocked(sessionId: Long): ReportEntity? {
        db.reportDao().bySession(sessionId)?.let { return it }
        val session = db.sessionDao().byId(sessionId) ?: return null
        if (session.outcome == null) return null
        val t0 = clock.nowMs()
        val events = sessionEvents(sessionId)
        if (events.isEmpty()) return null
        val sampleCount = db.visionSampleDao().countForSession(sessionId)

        val m = MetricsCalculator.calculate(events, sampleCount)

        val entity = ReportEntity(
            sessionId = sessionId,
            generatedAtWall = System.currentTimeMillis(),
            summaryText = buildSummary(m),
            focusMs = m.focusMs,
            effectiveMs = m.effectiveStudyMs,
            riskRate = m.riskRate,
            reminderCount = m.reminderCount,
            improvementRate = m.improvementRate,
            effectiveRestCount = m.effectiveRestCount,
            completeness = m.completeness,
            taskTitleSnapshot = session.taskTitleSnapshot,
        )
        db.reportDao().upsert(entity)

        tracker.log(
            TrackEvent(sessionId, clock.nowMs(), EventTypes.REPORT_GENERATED, metricMs = clock.nowMs() - t0)
        )
        cleaner.onReportDone(sessionId)   // 报告落库后原始视觉样本即释放（T7-03 容量策略）
        return entity
    }

    suspend fun latest(): ReportEntity? = db.reportDao().recent(1).firstOrNull()

    suspend fun recent(n: Int): List<ReportEntity> = db.reportDao().recent(n)

    suspend fun report(sessionId: Long): ReportEntity? = db.reportDao().bySession(sessionId)

    /**
     * 本轮埋点 = 已落盘事件 ∪ 进程内镜像。休息结束时 REST_VALIDATED 刚 log、可能还没落盘，
     * 而报告由前台服务在 FINISHED 瞬间触发生成，只读库会漏掉它。
     */
    private suspend fun sessionEvents(sessionId: Long): List<TrackEvent> {
        val fromDb = db.trackEventDao().bySession(sessionId).map {
            TrackEvent(it.sessionId, it.atMs, it.type, it.refId, it.metricMs, it.detail)
        }
        return mergeSessionEvents(fromDb, inMemoryEvents(sessionId))
    }

    private fun inMemoryEvents(sessionId: Long): List<TrackEvent> =
        runCatching { tracker.sessionEvents(sessionId) }.getOrDefault(emptyList())

    /** P12 数据可视化页所需的同口径结构化数据；不从展示字符串反解析。 */
    suspend fun dashboard(sessionId: Long): ReportDashboardData? {
        val report = db.reportDao().bySession(sessionId) ?: return null
        val session = db.sessionDao().byId(sessionId) ?: return null
        val events = sessionEvents(sessionId)
        if (events.isEmpty()) return null
        val sampleCount = db.visionSampleDao().countForSession(sessionId)
        val metrics = MetricsCalculator.calculate(events, sampleCount).withStoredReliability(report)
        val history = db.reportDao().recent(8).filter {
            it.sessionId != sessionId &&
                it.completeness >= MetricDefs.MIN_RELIABLE_COMPLETENESS
        }
        val restSummary = events.lastOrNull { it.type == EventTypes.REST_VALIDATED }?.detail
        return ReportDashboardBuilder.build(
            report = report,
            session = session,
            events = events,
            metrics = metrics,
            history = history,
            restSummary = restSummary,
        )
    }

    /** Minimal, de-identified report context for the opt-in DeepSeek report action. */
    suspend fun coachContext(sessionId: Long): CoachReportContext? {
        val report = db.reportDao().bySession(sessionId) ?: return null
        val events = sessionEvents(sessionId)
        if (events.isEmpty()) return null
        val sampleCount = db.visionSampleDao().countForSession(sessionId)
        val calculated = MetricsCalculator.calculate(events, sampleCount)
        val metrics = calculated.withStoredReliability(report)
        return ReportCoachContextBuilder.build(
            report = report,
            metrics = metrics,
            events = events,
            localSuggestions = ReportAdvisor.advise(metrics),
        )
    }

    /** 报告结构化区块（P12 卡片化渲染用），对齐 docx 报告内容表七区块 */
    data class ReportSection(val title: String, val lines: List<String>)

    suspend fun buildSections(sessionId: Long): List<ReportSection> {
        val session = db.sessionDao().byId(sessionId)
        val events = sessionEvents(sessionId)
        val sampleCount = db.visionSampleDao().countForSession(sessionId)
        val calculated = MetricsCalculator.calculate(events, sampleCount)
        val stored = db.reportDao().bySession(sessionId)
        val m = if (stored == null) calculated else calculated.withStoredReliability(stored)
        val sections = mutableListOf<ReportSection>()

        if (!m.canSupportConclusions) {
            return listOf(
                ReportSection("本轮摘要", listOf(
                    "专注时长 ${fmtMin(m.focusMs)}",
                    "指标状态：视觉数据不足，本轮不判断有效学习、风险率与改善率",
                )),
                ReportSection("数据可信度", buildList {
                    add("有效样本 ${m.sampleCount}/${m.expectedSamples}，完整度 ${(m.completeness * 100).roundToInt()}%")
                    m.missingDataFlags.forEach { add("缺失：$it") }
                }),
                ReportSection("下一步建议", ReportAdvisor.advise(m)),
            )
        }

        sections += ReportSection("本轮摘要", listOf(
            "任务：${session?.taskTitleSnapshot ?: "自由专注"}",
            "专注时长 ${fmtMin(m.focusMs)}",
            "有效学习时长 ${fmtMin(m.effectiveStudyMs)}",
            "高风险时长 ${fmtMin(m.highRiskMs)}",
            "提醒 ${m.reminderCount} 次",
        ))

        sections += ReportSection("风险构成（占比 ${(m.riskRate * 100).roundToInt()}%）", listOf(
            "近距离用眼 ${fmtMin(m.nearMs)}",
            "姿态风险 ${fmtMin(m.headDownMs)}",
            "趴着 ${fmtMin(m.pastingMs)}",
            "困倦 ${fmtMin(m.drowsyMs)}",
            "光照异常 ${fmtMin(m.lightAnomalyMs)}",
            "久坐 ${fmtMin(m.sedentaryMs)}",
            "走神 ${fmtMin(m.offScreenMs)}",
            "离开 ${fmtMin(m.awayMs)}",
        ))

        sections += ReportSection("干预效果", if (m.reminderCount == 0) listOf(
            "本轮无提醒触发（风险未持续达到阈值或已被压制）"
        ) else listOf(
            "提醒 ${m.reminderCount} 次",
            "60 秒内恢复 ${m.improvementCount} 次（改善率 ${(m.improvementRate * 100).roundToInt()}%）",
        ))

        val restCheck = events.lastOrNull { it.type == EventTypes.REST_VALIDATED }?.detail
        sections += ReportSection("休息恢复", buildList {
            add("休息 ${fmtMin(m.breakMs)}，有效休息 ${m.effectiveRestCount} 次")
            restCheck?.let { add("恢复校验：$it") }
        })

        val current = db.reportDao().recent(10).firstOrNull { it.sessionId == sessionId }
        if (current != null) {
            val history = db.reportDao().recent(10).filter {
                it.sessionId != sessionId && it.completeness >= MetricDefs.MIN_RELIABLE_COMPLETENESS
            }
            val cmp = HistoryComparator.compare(current, history)
            sections += ReportSection("历史对比", if (cmp.ready) cmp.rows.map { r ->
                val ref = r.medianLast7
                "${r.name}: 本轮 ${fmtVal(r.current)}（近7中位 ${ref?.let { fmtVal(it) } ?: "—"}）"
            } else listOf(cmp.reason))
        }

        sections += ReportSection("数据可信度", buildList {
            add("有效样本 ${m.sampleCount}/${m.expectedSamples}，完整度 ${(m.completeness * 100).roundToInt()}%")
            m.missingDataFlags.forEach { add("缺失：$it") }
        })

        sections += ReportSection("下一步建议", ReportAdvisor.advise(m))
        return sections
    }

    /**
     * Raw samples are deleted after the first report is stored. Reconstruct the display-level
     * reliability from the persisted report instead of treating the cleaned table as a new 0% run.
     */
    private fun RoundMetrics.withStoredReliability(stored: ReportEntity): RoundMetrics {
        val recoveredSamples = if (stored.completeness <= 0.0) {
            0
        } else {
            (stored.completeness * expectedSamples).roundToInt().coerceAtLeast(1)
        }
        val missing = if (recoveredSamples > 0) {
            missingDataFlags.filterNot { it == "视觉样本缺失" }
        } else {
            missingDataFlags
        }
        return copy(
            sampleCount = recoveredSamples,
            completeness = stored.completeness,
            missingDataFlags = missing,
        )
    }

    private fun fmtVal(v: Double): String =
        if (v == v.toLong().toDouble()) "${v.toLong()}" else "%.1f".format(v)

    /** 时长展示：不足 1 分钟也可见（骨架演示轮多为几十秒） */
    private fun fmtMin(ms: Long): String = "${ms / 60_000}分${(ms % 60_000) / 1000}秒"

    private fun buildSummary(m: RoundMetrics): String = buildString {
        appendLine("口径版本：${MetricDefs.VERSION}")
        appendLine("专注时长：${fmtMin(m.focusMs)}")
        appendLine("数据可信度：样本 ${m.sampleCount}/${m.expectedSamples}，完整度 ${(m.completeness * 100).roundToInt()}%")
        if (!m.canSupportConclusions) {
            appendLine("指标状态：视觉数据不足，本轮不判断有效学习、风险率与改善率")
        } else {
            appendLine("有效学习：${fmtMin(m.effectiveStudyMs)}")
            appendLine("高风险占比：${(m.riskRate * 100).roundToInt()}%（很近 ${fmtMin(m.nearMs)} · 姿态 ${fmtMin(m.headDownMs)} · 趴着 ${fmtMin(m.pastingMs)} · 困倦 ${fmtMin(m.drowsyMs)} · 光照异常 ${fmtMin(m.lightAnomalyMs)} · 久坐 ${fmtMin(m.sedentaryMs)} · 走神 ${fmtMin(m.offScreenMs)} · 离开 ${fmtMin(m.awayMs)}）")
            if (m.improvementRate < 0) {
                appendLine("提醒：本轮无提醒触发")
            } else {
                appendLine("提醒：共 ${m.reminderCount} 次，60s 内恢复 ${m.improvementCount} 次（改善率 ${(m.improvementRate * 100).roundToInt()}%）")
            }
            appendLine("休息：共 ${fmtMin(m.breakMs)}，有效休息 ${m.effectiveRestCount} 次（累计 ${fmtMin(m.effectiveRestMs)}）")
        }
        val tips = ReportAdvisor.advise(m)
        appendLine("下一步建议：${tips.joinToString("；") { it }}")
        if (m.missingDataFlags.isNotEmpty()) {
            appendLine("缺失项：${m.missingDataFlags.joinToString("、")}")
        }
    }
}

/** 已落盘事件在前，补上只存在于内存镜像的事件（刚 log 还没落盘）；同一事件不重复。 */
internal fun mergeSessionEvents(fromDb: List<TrackEvent>, inMemory: List<TrackEvent>): List<TrackEvent> =
    (fromDb + inMemory).distinct()
