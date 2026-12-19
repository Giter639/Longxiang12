package com.focusdu.app.evaluation

import com.focusdu.app.hybrid.HybridFeatureWindow
import com.focusdu.app.hybrid.HybridTemporalModel
import com.focusdu.app.vision.algo.AttentionState
import com.focusdu.app.vision.algo.DistanceMonitor
import com.focusdu.app.vision.algo.FusionStateMachine
import com.focusdu.app.vision.algo.PostureDetector
import com.focusdu.app.vision.protocol.FusionState
import com.focusdu.app.vision.protocol.HybridRawFeatures
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.roundToInt

/**
 * 离线模型量化评测入口（测试源集，不参与生产）。
 *
 * 运行：
 *   ./gradlew :app:modelEvaluation --args="--datasets docs/评测/datasets --manifest docs/评测/models/manifest.json --out docs/评测 --commit=<sha>"
 */
object ModelEvaluationMain {

    private val LABELS = listOf(
        "normal", "head_down", "distracted_left", "distracted_right", "drowsy", "away",
    )

    @JvmStatic
    fun main(args: Array<String>) {
        val options = mutableMapOf<String, String>()
        var index = 0
        while (index < args.size) {
            val arg = args[index]
            if (!arg.startsWith("--")) {
                index++
                continue
            }
            if ("=" in arg) {
                val (key, value) = arg.removePrefix("--").split("=", limit = 2)
                options[key] = value
                index++
            } else {
                options[arg.removePrefix("--")] = args.getOrElse(index + 1) { "" }
                index += 2
            }
        }
        val root = File(".").canonicalFile
        val datasets = File(root, options["datasets"] ?: "docs/评测/datasets")
        val manifestFile = File(root, options["manifest"] ?: "docs/评测/models/manifest.json")
        val outDir = File(root, options["out"] ?: "docs/评测")
        val commit = options["commit"] ?: "unknown"
        outDir.mkdirs()

        val datasetManifest = JSONObject(File(datasets, "eval/manifest.json").readText())
        val datasetVersion = datasetManifest.optString("datasetVersion", "v1")
        val sourceType = datasetManifest.optString("sourceType", "synthetic")
        val trainParticipants = datasetManifest.getJSONArray("trainParticipants").toStringList()
        val evalParticipants = datasetManifest.getJSONArray("evalParticipants").toStringList()
        require(trainParticipants.intersect(evalParticipants.toSet()).isEmpty()) {
            "LeakageException: 训练与评测 participants 重叠: $trainParticipants / $evalParticipants"
        }

        val samples = evalParticipants
            .flatMap { name -> loadSamples(File(datasets, "eval/$name.jsonl")) }
        require(samples.isNotEmpty()) { "评测集为空" }

        val modelManifest = JSONObject(manifestFile.readText())
        val versions = modelManifest.getJSONArray("versions")
        val modelEntries = (0 until versions.length()).map { versions.getJSONObject(it) }
            .sortedBy { it.optInt("maxIter", 0) }
        require(modelEntries.isNotEmpty()) { "模型 manifest 为空" }

        val ruleResult = evaluateRuleGroup(samples)
        val temporalResults = modelEntries.map { entry ->
            val modelPath = File(root, entry.getString("modelPath"))
            val lopo = entry.optDouble("meanMacroF1", Double.NaN)
                .takeIf { !it.isNaN() }
            evaluateHybrid(
                samples, modelPath, entry.getString("version"),
                entry.optInt("maxIter"), lopo,
            )
        }

        val report = buildReport(
            datasetVersion, sourceType, commit, samples.size,
            ruleResult, temporalResults,
        )
        val reportFile = File(outDir, "模型评测报告.md")
        reportFile.writeText(report, Charsets.UTF_8)
        appendHistory(outDir, datasetVersion, sourceType, commit, ruleResult, temporalResults)

        println(report)
        println("报告已写入: ${reportFile.absolutePath}")
    }

    // ---------- data ----------

    data class EvalSample(
        val participant: String,
        val round: Int,
        val tsMs: Long,
        val truth: String,
        val relPitch: Float,
        val relYaw: Float,
        val scaleRatio: Float,
        val faceCx: Float,
        val faceCy: Float,
        val eyeOpen: Float,
        val mouthOpen: Float,
        val smile: Float,
        val earX: Float,
        val earY: Float,
        val earZ: Float,
        val shX: Float,
        val shY: Float,
        val shZ: Float,
        val axisX: Float,
        val axisY: Float,
        val axisZ: Float,
        val lumFace: Float,
        val lumFrame: Float,
    ) {
        fun toRaw() = HybridRawFeatures(
            relativePitchDeg = relPitch,
            relativeYawDeg = relYaw,
            scaleRatio = scaleRatio,
            faceCenterX = faceCx,
            faceCenterY = faceCy,
            eyeOpenRatio = eyeOpen,
            mouthOpenRatio = mouthOpen,
            smileRatio = smile,
            earX = earX,
            earY = earY,
            earZ = earZ,
            shoulderX = shX,
            shoulderY = shY,
            shoulderZ = shZ,
            shoulderAxisX = axisX,
            shoulderAxisY = axisY,
            shoulderAxisZ = axisZ,
            lumFace = lumFace,
            lumFrame = lumFrame,
        )
    }

    private fun loadSamples(file: File): List<EvalSample> = file.readLines()
        .filter { it.isNotBlank() }
        .map { line ->
            val o = JSONObject(line)
            EvalSample(
                participant = o.getString("participant"),
                round = o.getInt("round"),
                tsMs = o.getLong("tsMs"),
                truth = o.getString("truth"),
                relPitch = o.getDouble("relPitch").toFloat(),
                relYaw = o.getDouble("relYaw").toFloat(),
                scaleRatio = o.getDouble("scaleRatio").toFloat(),
                faceCx = o.getDouble("faceCx").toFloat(),
                faceCy = o.getDouble("faceCy").toFloat(),
                eyeOpen = o.getDouble("eyeOpen").toFloat(),
                mouthOpen = o.getDouble("mouthOpen").toFloat(),
                smile = o.getDouble("smile").toFloat(),
                earX = o.getDouble("earX").toFloat(),
                earY = o.getDouble("earY").toFloat(),
                earZ = o.getDouble("earZ").toFloat(),
                shX = o.getDouble("shX").toFloat(),
                shY = o.getDouble("shY").toFloat(),
                shZ = o.getDouble("shZ").toFloat(),
                axisX = o.getDouble("axisX").toFloat(),
                axisY = o.getDouble("axisY").toFloat(),
                axisZ = o.getDouble("axisZ").toFloat(),
                lumFace = o.getDouble("lumFace").toFloat(),
                lumFrame = o.getDouble("lumFrame").toFloat(),
            )
        }

    // ---------- metrics ----------

    data class ModelResult(
        val name: String,
        val group: String,
        val maxIter: Int?,
        val predictions: List<String?>,
        val truths: List<String>,
        val metrics: Metrics,
        val coverage: Double,
        val lopoMacroF1: Double? = null,
    )

    data class Metrics(
        val accuracy: Double,
        val macroF1: Double,
        val perClassF1: Map<String, Double>,
        val perClassPrecision: Map<String, Double>,
        val perClassRecall: Map<String, Double>,
        val confusion: Map<String, Map<String, Int>>,
        val switchF1: Double,
        val avgLatencySec: Double,
    )

    internal fun metrics(
        truths: List<String>,
        predictions: List<String?>,
        timestamps: List<Long>,
        labelSpace: List<String> = LABELS,
    ): Metrics {
        val pairs = truths.zip(predictions).filter { it.second != null }
        val evaluatedTruths = pairs.map { it.first }
        val evaluatedPreds = pairs.map { it.second!! }
        val confusion = mutableMapOf<String, MutableMap<String, Int>>()
        labelSpace.forEach { truthLabel ->
            confusion[truthLabel] = labelSpace.associateWith { 0 }.toMutableMap()
        }
        var correct = 0
        evaluatedTruths.zip(evaluatedPreds).forEach { (truth, pred) ->
            confusion.getOrPut(truth) { labelSpace.associateWith { 0 }.toMutableMap() }
                .merge(pred, 1, Int::plus)
            if (truth == pred) correct++
        }
        val perPrecision = mutableMapOf<String, Double>()
        val perRecall = mutableMapOf<String, Double>()
        val perF1 = mutableMapOf<String, Double>()
        labelSpace.forEach { label ->
            val tp = confusion[label]?.get(label) ?: 0
            val predicted = confusion.values.sumOf { it[label] ?: 0 }
            val actual = confusion[label]?.values?.sum() ?: 0
            val precision = if (predicted == 0) 0.0 else tp.toDouble() / predicted
            val recall = if (actual == 0) 0.0 else tp.toDouble() / actual
            val f1 = if (precision + recall == 0.0) 0.0 else 2 * precision * recall / (precision + recall)
            perPrecision[label] = precision
            perRecall[label] = recall
            perF1[label] = f1
        }
        val macroF1 = perF1.values.average()
        val switchF1 = switchF1(evaluatedTruths, evaluatedPreds)
        val latency = averageLatency(evaluatedTruths, evaluatedPreds, timestamps.take(evaluatedPreds.size))
        return Metrics(
            accuracy = if (evaluatedPreds.isEmpty()) 0.0 else correct.toDouble() / evaluatedPreds.size,
            macroF1 = macroF1,
            perClassF1 = perF1,
            perClassPrecision = perPrecision,
            perClassRecall = perRecall,
            confusion = confusion,
            switchF1 = switchF1,
            avgLatencySec = latency,
        )
    }

    internal fun switchF1(truths: List<String>, preds: List<String>): Double {
        data class Change(val index: Int, val label: String)
        val truthChanges = mutableListOf<Change>()
        val predChanges = mutableListOf<Change>()
        for (i in 1 until truths.size) {
            if (truths[i] != truths[i - 1]) truthChanges += Change(i, truths[i])
            if (preds[i] != preds[i - 1]) predChanges += Change(i, preds[i])
        }
        if (truthChanges.isEmpty() && predChanges.isEmpty()) return 1.0
        if (truthChanges.isEmpty() || predChanges.isEmpty()) return 0.0
        val used = mutableSetOf<Int>()
        var matched = 0
        truthChanges.forEach { truthChange ->
            val hit = predChanges.indices.firstOrNull { index ->
                index !in used && predChanges[index].label == truthChange.label &&
                    kotlin.math.abs(predChanges[index].index - truthChange.index) <= 2
            }
            if (hit != null) {
                used += hit
                matched++
            }
        }
        val precision = matched.toDouble() / predChanges.size
        val recall = matched.toDouble() / truthChanges.size
        return if (precision + recall == 0.0) 0.0 else 2 * precision * recall / (precision + recall)
    }

    internal fun averageLatency(truths: List<String>, preds: List<String>, timestamps: List<Long>): Double {
        val latencies = mutableListOf<Double>()
        for (i in 1 until truths.size) {
            if (truths[i] == truths[i - 1]) continue
            val target = truths[i]
            val hit = (i until minOf(truths.size, i + 100)).firstOrNull { preds[it] == target }
            if (hit != null && hit < timestamps.size && i < timestamps.size) {
                latencies += (timestamps[hit] - timestamps[i]).coerceAtLeast(0L) / 1000.0
            }
        }
        return if (latencies.isEmpty()) 0.0 else latencies.average()
    }

    // ---------- evaluators ----------

    private fun evaluateRuleGroup(samples: List<EvalSample>): ModelResult {
        val fusion = FusionStateMachine()
        var currentRound: Pair<String, Int>? = null
        val predictions = samples.map { sample ->
            if (currentRound != sample.participant to sample.round) {
                fusion.reset()
                currentRound = sample.participant to sample.round
            }
            mapFusionToLabel(
                fusion.update(sample.tsMs, ruleInput(sample)),
                sample,
            )
        }
        return ModelResult(
            name = "规则模型组",
            group = "RULE",
            maxIter = null,
            predictions = predictions,
            truths = samples.map { it.truth },
            metrics = metrics(samples.map { it.truth }, predictions, samples.map { it.tsMs }),
            coverage = 1.0,
        )
    }

    private fun ruleInput(sample: EvalSample): FusionStateMachine.FusionInput {
        val posture = when {
            sample.relPitch >= 35f -> PostureDetector.EVENT_HEAD_DOWN
            sample.relPitch >= 22f -> PostureDetector.EVENT_LEANING_FORWARD
            else -> PostureDetector.EVENT_NONE
        }
        val drowsiness = when {
            sample.eyeOpen < 0.15f -> "severe"
            sample.eyeOpen < 0.25f -> "moderate"
            else -> "none"
        }
        val attention = when {
            sample.relYaw >= 25f -> AttentionState.DISTRACTED_LEFT
            sample.relYaw <= -25f -> AttentionState.DISTRACTED_RIGHT
            else -> AttentionState.NORMAL
        }
        val atDesk = sample.scaleRatio > 0.15f && sample.eyeOpen > 0.02f
        val band = if (sample.scaleRatio > 1.25f) DistanceMonitor.BAND_NEAR else DistanceMonitor.BAND_NORMAL
        return FusionStateMachine.FusionInput(
            distanceBand = band,
            postureEvent = posture,
            drowsiness = drowsiness,
            atDesk = atDesk,
            attentionState = attention,
            deskEvidence = atDesk,
            pasting = false,
        )
    }

    private fun mapFusionToLabel(state: FusionState, sample: EvalSample): String = when (state) {
        FusionState.NORMAL -> "normal"
        FusionState.NEAR -> "normal"
        FusionState.HEAD_DOWN -> "head_down"
        FusionState.LEANING_FORWARD -> "head_down"
        FusionState.SHOULDER_TILT -> "head_down"
        FusionState.PASTING -> "head_down"
        FusionState.LOOKING_AT_DEVICE -> "distracted_left"
        FusionState.DISTRACTED_LEFT -> "distracted_left"
        FusionState.DISTRACTED_RIGHT -> "distracted_right"
        FusionState.DROWSY -> "drowsy"
        FusionState.AWAY -> "away"
        FusionState.UNKNOWN -> if (sample.relYaw >= 0f) "distracted_left" else "distracted_right"
    }

    private fun evaluateHybrid(
        samples: List<EvalSample>,
        modelPath: File,
        version: String,
        maxIter: Int,
        lopoMacroF1: Double?,
    ): ModelResult {
        val model = HybridTemporalModel.parse(modelPath.readText())
        val window = HybridFeatureWindow(
            (model.metadata.windowSec * 1000).toLong(),
            (model.metadata.minWindowSec * 1000).toLong(),
        )
        var currentRound: Pair<String, Int>? = null
        val predictions = samples.map { sample ->
            if (currentRound != sample.participant to sample.round) {
                window.reset()
                currentRound = sample.participant to sample.round
            }
            val features = window.append(sample.tsMs, sample.toRaw())
            if (features == null) null else model.predict(features)?.label
        }
        val evaluated = predictions.count { it != null }
        return ModelResult(
            name = "时序模型 $version",
            group = "TEMPORAL",
            maxIter = maxIter,
            predictions = predictions,
            truths = samples.map { it.truth },
            metrics = metrics(samples.map { it.truth }, predictions, samples.map { it.tsMs }),
            coverage = predictions.size.takeIf { it > 0 }?.let { evaluated.toDouble() / it } ?: 0.0,
            lopoMacroF1 = lopoMacroF1,
        )
    }

    // ---------- report ----------

    private fun buildReport(
        datasetVersion: String,
        sourceType: String,
        commit: String,
        sampleCount: Int,
        rule: ModelResult,
        temporal: List<ModelResult>,

    ): String {
        val bestTemporal = temporal.maxByOrNull { it.metrics.macroF1 }
        val deltaVsRule = (bestTemporal?.metrics?.macroF1 ?: 0.0) - rule.metrics.macroF1
        val trend = temporal.sortedBy { it.maxIter ?: 0 }
        val regressions = mutableListOf<String>()
        trend.zipWithNext { previous, current ->
            val delta = current.metrics.macroF1 - previous.metrics.macroF1
            if (delta <= -0.02) regressions += "${current.name} 较 ${previous.name} 宏F1 下降 ${"%.3f".format(delta)}"
        }
        val monotonic = trend.zipWithNext().all { (a, b) -> b.metrics.macroF1 + 1e-9 >= a.metrics.macroF1 }
        val pass = deltaVsRule >= 0.03
        val allResults = listOf(rule) + temporal

        return buildString {
            appendLine("# 模型评测报告")
            appendLine()
            appendLine("- 评测时间：${java.time.OffsetDateTime.now()}")
            appendLine("- 数据集版本：$datasetVersion（来源：$sourceType）")
            appendLine("- 代码提交：$commit")
            appendLine("- 评测样本：$sampleCount 帧（held-out participants: evalC）")
            appendLine("- 标签空间：${LABELS.joinToString(" / ")}")
            appendLine()
            appendLine("## 一、规则模型 vs 时序模型各版本")
            appendLine()
            appendLine("| 模型 | 组别 | maxIter | LOPO宏F1 | 覆盖率 | 准确率 | 宏F1 | 切换F1 | 平均检测延迟(s) |")
            appendLine("|---|---|---:|---:|---:|---:|---:|---:|---:|")
            allResults.forEach { result ->
                appendLine(
                    "| ${result.name} | ${result.group} | ${result.maxIter ?: "-"} | "
                        + "${result.lopoMacroF1?.let { f3(it) } ?: "-"} | ${(result.coverage * 100).roundToInt()}% | "
                        + "${pct(result.metrics.accuracy)} | ${f3(result.metrics.macroF1)} | "
                        + "${f3(result.metrics.switchF1)} | ${f2(result.metrics.avgLatencySec)} |",
                )
            }
            appendLine()
            appendLine("## 二、分模型分类指标（宏F1）")
            appendLine()
            appendLine("| 模型 | " + LABELS.joinToString(" | ") { it } + " |")
            appendLine("|---|" + LABELS.joinToString("|") { "---:" } + "|")
            allResults.forEach { result ->
                appendLine("| ${result.name} | " + LABELS.joinToString(" | ") { f3(result.metrics.perClassF1[it] ?: 0.0) } + " |")
            }
            appendLine()
            appendLine("## 三、版本趋势与结论")
            appendLine()
            appendLine("- 时序模型相对规则模型宏F1提升：${"%+.3f".format(deltaVsRule)}（验收阈值 +0.030 → ${if (pass) "达标 ✅" else "未达标 ⚠️"}）")
            appendLine("- 20→40→61 轮宏F1趋势（held-out evalC）：${if (monotonic) "单调不降 ✅" else "存在回落 ⚠️"}")
            trend.joinToString(" → ") { "${it.name}:${f3(it.metrics.macroF1)}" }.let { appendLine("- 趋势明细：$it") }
            trend.mapNotNull { result -> result.lopoMacroF1?.let { result.name to it } }
                .joinToString(" → ") { "${it.first}:${f3(it.second)}" }
                .takeIf { it.isNotEmpty() }
                ?.let { appendLine("- LOPO 交叉验证趋势（训练集内）：$it") }
            val lopoValues = trend.mapNotNull { it.lopoMacroF1 }
            if (lopoValues.size >= 2) {
                val lopoMonotonic = lopoValues.zipWithNext().all { (a, b) -> b + 1e-9 >= a }
                appendLine("- LOPO 趋势判定：${if (lopoMonotonic) "单调不降 ✅" else "存在回落（说明增加轮数未带来稳定提升）⚠️"}")
            }
            if (regressions.isNotEmpty()) {
                appendLine("- 🔴 回归告警：")
                regressions.forEach { appendLine("  - $it") }
            } else {
                appendLine("- 无回归告警（阈值 −0.020）")
            }
            appendLine()
            appendLine("## 四、数据来源声明")
            appendLine()
            appendLine("- 本次评测数据为 **$sourceType**：由 `tools/gen_eval_dataset.py` 以固定随机种子生成，仅用于评测工具基线与回归对比，**不是真机数据**。")
            appendLine("- 真机数据接入后使用同一命令与同一报告格式，来源将标注为 `real-device`。")
            appendLine("- 评测不参与生产判定；只使用数值特征。")
        }
    }

    private fun appendHistory(
        outDir: File,
        datasetVersion: String,
        sourceType: String,
        commit: String,
        rule: ModelResult,
        temporal: List<ModelResult>,
    ) {
        val historyFile = File(outDir, "history.json")
        val history = if (historyFile.exists()) JSONArray(historyFile.readText()) else JSONArray()
        val record = JSONObject()
            .put("evaluatedAt", java.time.OffsetDateTime.now().toString())
            .put("datasetVersion", datasetVersion)
            .put("sourceType", sourceType)
            .put("commit", commit)
            .put(
                "models",
                JSONArray().apply {
                    put(modelJson(rule))
                    temporal.forEach { put(modelJson(it)) }
                },
            )
        history.put(record)
        historyFile.writeText(history.toString(2), Charsets.UTF_8)
    }

    private fun modelJson(result: ModelResult): JSONObject = JSONObject()
        .put("name", result.name)
        .put("group", result.group)
        .put("maxIter", result.maxIter ?: JSONObject.NULL)
        .put("coverage", result.coverage)
        .put("accuracy", result.metrics.accuracy)
        .put("macroF1", result.metrics.macroF1)
        .put("lopoMacroF1", result.lopoMacroF1 ?: JSONObject.NULL)
        .put("switchF1", result.metrics.switchF1)
        .put("avgLatencySec", result.metrics.avgLatencySec)

    private fun JSONArray.toStringList(): List<String> = (0 until length()).map { getString(it) }

    private fun pct(value: Double): String = "${(value * 1000).roundToInt() / 10.0}%"

    private fun f2(value: Double): String = "%.2f".format(value)

    private fun f3(value: Double): String = "%.3f".format(value)
}

fun main(args: Array<String>) = ModelEvaluationMain.main(args)