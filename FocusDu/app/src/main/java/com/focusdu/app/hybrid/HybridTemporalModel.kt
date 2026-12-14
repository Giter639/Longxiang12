package com.focusdu.app.hybrid

import android.content.Context
import org.json.JSONObject
import kotlin.math.exp

/**
 * 便携式梯度提升树推理器。模型只消费 76 维窗口统计，不读取图像。
 */
class HybridTemporalModel private constructor(
    val classes: List<String>,
    private val mean: DoubleArray,
    private val scale: DoubleArray,
    private val baseline: DoubleArray,
    private val trees: List<Tree>,
    val metadata: Metadata,
) {
    data class Metadata(
        val status: String,
        val participantCount: Int,
        val meanMacroF1: Double,
        val windowSec: Double,
        val minWindowSec: Double,
        val causalWindow: Boolean,
    )

    data class Prediction(
        val label: String,
        val confidence: Float,
        val probabilities: FloatArray,
        val labels: List<String>,
    ) {
        fun probability(label: String): Float {
            val index = labels.indexOf(label)
            return if (index in probabilities.indices) probabilities[index] else 0f
        }
    }

    private data class Node(
        val leaf: Boolean,
        val value: Double,
        val feature: Int,
        val threshold: Double,
        val left: Int,
        val right: Int,
        val missingLeft: Boolean,
    )

    private data class Tree(val classIndex: Int, val nodes: List<Node>)

    fun predict(windowFeatures: FloatArray): Prediction? {
        if (windowFeatures.size != mean.size || mean.size != scale.size) return null
        val scaled = DoubleArray(windowFeatures.size) { index ->
            (windowFeatures[index].toDouble() - mean[index]) / scale[index]
        }
        val logits = baseline.copyOf()
        trees.forEach { tree ->
            logits[tree.classIndex] += evaluate(tree, scaled)
        }
        val maxLogit = logits.maxOrNull() ?: return null
        val expValues = DoubleArray(logits.size) { exp(logits[it] - maxLogit) }
        val sum = expValues.sum().takeIf { it > 0.0 } ?: return null
        val probabilities = FloatArray(expValues.size) { (expValues[it] / sum).toFloat() }
        val bestIndex = probabilities.indices.maxByOrNull { probabilities[it] } ?: return null
        return Prediction(
            label = classes[bestIndex],
            confidence = probabilities[bestIndex],
            probabilities = probabilities,
            labels = classes,
        )
    }

    private fun evaluate(tree: Tree, features: DoubleArray): Double {
        var nodeIndex = 0
        while (true) {
            val node = tree.nodes[nodeIndex]
            if (node.leaf) return node.value
            val value = features.getOrElse(node.feature) { Double.NaN }
            nodeIndex = if (value.isNaN()) {
                if (node.missingLeft) node.left else node.right
            } else if (value <= node.threshold) {
                node.left
            } else {
                node.right
            }
        }
    }

    companion object {
        const val DEFAULT_ASSET = "hybrid_shadow_model_v1.json"

        fun load(context: Context, assetPath: String = DEFAULT_ASSET): HybridTemporalModel {
            val text = context.assets.open(assetPath).bufferedReader(Charsets.UTF_8).use { it.readText() }
            return parse(text)
        }

        fun parse(text: String): HybridTemporalModel {
            val root = JSONObject(text)
            val classes = root.getJSONArray("classes").let { array ->
                List(array.length()) { array.getString(it) }
            }
            val scaler = root.getJSONObject("scaler")
            val mean = scaler.getJSONArray("mean").toDoubleArray()
            val scale = scaler.getJSONArray("scale").toDoubleArray()
            val baseline = root.getJSONArray("baseline").toDoubleArray()
            val treesJson = root.getJSONArray("trees")
            val trees = ArrayList<Tree>(treesJson.length())
            for (treeIndex in 0 until treesJson.length()) {
                val treeJson = treesJson.getJSONObject(treeIndex)
                val nodesJson = treeJson.getJSONArray("nodes")
                val nodes = ArrayList<Node>(nodesJson.length())
                for (nodeIndex in 0 until nodesJson.length()) {
                    val node = nodesJson.getJSONObject(nodeIndex)
                    nodes += Node(
                        leaf = node.getBoolean("leaf"),
                        value = node.getDouble("value"),
                        feature = node.getInt("feature"),
                        threshold = node.getDouble("threshold"),
                        left = node.getInt("left"),
                        right = node.getInt("right"),
                        missingLeft = node.getBoolean("missingLeft"),
                    )
                }
                trees += Tree(treeJson.getInt("classIndex"), nodes)
            }
            val metaJson = root.optJSONObject("metadata")
            val metadata = Metadata(
                status = metaJson?.optString("status", "unknown") ?: "unknown",
                participantCount = metaJson?.optInt("participantCount", 0) ?: 0,
                meanMacroF1 = metaJson?.optDouble("meanMacroF1", 0.0) ?: 0.0,
                windowSec = root.optDouble("windowSec", 3.0),
                minWindowSec = root.optDouble("minWindowSec", 1.5),
                causalWindow = metaJson?.optBoolean("causalWindow", true) ?: true,
            )
            return HybridTemporalModel(
                classes = classes,
                mean = mean,
                scale = scale,
                baseline = baseline,
                trees = trees,
                metadata = metadata,
            )
        }

        private fun org.json.JSONArray.toDoubleArray(): DoubleArray =
            DoubleArray(length()) { getDouble(it) }
    }
}
