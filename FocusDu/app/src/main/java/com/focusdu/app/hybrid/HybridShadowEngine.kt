package com.focusdu.app.hybrid

import android.content.Context
import com.focusdu.app.debug.DebugPreferences
import com.focusdu.app.vision.protocol.FusionState
import com.focusdu.app.vision.protocol.VisionSample
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

/**
 * 第一阶段影子运行器：只记录模型与规则并行结果，不改变 UI、提醒或报告状态。
 */
class HybridShadowEngine(
    context: Context,
    private val scope: CoroutineScope,
    private val debugPreferences: DebugPreferences,
) {
    private data class ShadowRecord(
        val sessionId: Long,
        val atMs: Long,
        val ruleState: FusionState,
        val prediction: HybridTemporalModel.Prediction,
        val modelStatus: String,
    )

    private val appContext = context.applicationContext
    private val window = HybridFeatureWindow()
    private val records = Channel<ShadowRecord>(Channel.UNLIMITED)
    private val modelDeferred: Deferred<HybridTemporalModel?> = scope.async(Dispatchers.Default) {
        runCatching { HybridTemporalModel.load(appContext) }.getOrNull()
    }
    private val outputFile = File(appContext.filesDir, "hybrid_shadow/shadow_log.csv")
    private var lastInferenceMs = Long.MIN_VALUE

    init {
        scope.launch(Dispatchers.IO) {
            writeLoop()
        }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun onSample(
        sample: VisionSample,
        ruleState: FusionState,
        sessionId: Long,
        inFocus: Boolean,
    ) {
        if (!debugPreferences.hybridShadowEnabled.value || !inFocus || sessionId <= 0L) {
            window.reset()
            lastInferenceMs = Long.MIN_VALUE
            return
        }
        val raw = sample.hybridFeatures
        if (raw == null) {
            window.reset()
            lastInferenceMs = Long.MIN_VALUE
            return
        }
        val sequence = window.append(sample.tsMs, raw) ?: return
        if (sample.tsMs - lastInferenceMs < INFERENCE_INTERVAL_MS) return
        if (!modelDeferred.isCompleted) return
        val model = modelDeferred.getCompleted() ?: return
        val prediction = model.predict(sequence) ?: return
        lastInferenceMs = sample.tsMs
        records.trySend(
            ShadowRecord(
                sessionId = sessionId,
                atMs = sample.tsMs,
                ruleState = ruleState,
                prediction = prediction,
                modelStatus = model.metadata.status,
            ),
        )
    }

    suspend fun exportedLog(): File? {
        val model = runCatching { modelDeferred.await() }.getOrNull()
        if (model == null) return null
        return outputFile.takeIf { it.exists() && it.length() > 0L }
    }

    private suspend fun writeLoop() {
        outputFile.parentFile?.mkdirs()
        val needsHeader = !outputFile.exists() || outputFile.length() == 0L
        FileOutputStream(outputFile, true).bufferedWriter(Charsets.UTF_8).use { writer ->
            if (needsHeader) {
                writer.appendLine(HEADER)
                writer.flush()
            }
            for (record in records) {
                val p = record.prediction
                writer.appendLine(
                    listOf(
                        record.sessionId,
                        record.atMs,
                        record.ruleState.name,
                        p.label,
                        fmt(p.confidence),
                        fmt(p.probability("normal")),
                        fmt(p.probability("head_down")),
                        fmt(p.probability("distracted_left")),
                        fmt(p.probability("distracted_right")),
                        fmt(p.probability("drowsy")),
                        fmt(p.probability("away")),
                        record.modelStatus,
                    ).joinToString(","),
                )
                writer.flush()
            }
        }
    }

    private fun fmt(value: Float): String = String.format(Locale.US, "%.5f", value)

    companion object {
        const val INFERENCE_INTERVAL_MS = 500L
        const val HEADER =
            "sessionId,atMs,ruleState,modelLabel,modelConfidence," +
                "p_normal,p_head_down,p_distracted_left,p_distracted_right,p_drowsy,p_away,modelStatus"
    }
}
