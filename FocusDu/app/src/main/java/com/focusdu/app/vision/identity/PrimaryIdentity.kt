package com.focusdu.app.vision.identity

import com.focusdu.app.vision.protocol.VisionObject
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.hypot
import kotlin.math.sqrt

data class Point2(val x: Float, val y: Float)

data class KeyPoint(
    val x: Float,
    val y: Float,
    val confidence: Float = 1f,
)

/** 上半身外观裁剪的归一化位置和尺度。 */
data class BodyAnchor(
    val centerX: Float,
    val centerY: Float,
    val width: Float,
    val height: Float,
)

/** 校准时保存到本机的主用户模板：只含数值特征，不保存原始人脸或画面。 */
data class PrimaryIdentityProfile(
    val faceCenterX: Float,
    val faceCenterY: Float,
    val faceScale: Float,
    val faceEmbedding: FloatArray,
    val bodyAnchor: BodyAnchor? = null,
    val bodyEmbedding: FloatArray? = null,
    val sampleCount: Int = 0,
    /** X83：模板版本；0 = 旧版模板（按旧阈值语义解释） */
    val templateVersion: Int = 1,
)

data class PrimaryIdentityObservation(
    val tsMs: Long,
    val faceCenterX: Float? = null,
    val faceCenterY: Float? = null,
    val faceScale: Float? = null,
    val faceEmbedding: FloatArray? = null,
    val bodyAnchor: BodyAnchor? = null,
    val bodyEmbedding: FloatArray? = null,
    val personCount: Int = 0,
    val objectsAtMs: Long = 0L,
)

enum class AnchorStatus {
    NORMAL,
    SHIFTED,
    UNAVAILABLE,
}

data class IdentityFilterTelemetry(
    val enabled: Boolean = false,
    val faceAccepted: Boolean = false,
    val bodyAccepted: Boolean = false,
    val ignoredPeople: Int = 0,
    val faceSimilarity: Float? = null,
    val bodySimilarity: Float? = null,
    val anchorStatus: AnchorStatus = AnchorStatus.UNAVAILABLE,
    val reason: String = "off",
    val faceId: Int? = null,
    val poseId: Int? = null,
    val pairing: PairStatus = PairStatus.OFF,
    // X83：候选竞争与裁决可解释信息
    val candidateCount: Int = 0,
    val runnerUpSimilarity: Float? = null,
    val margin: Float? = null,
    val evidenceTier: String = "none",
    val state: String = "no_evidence",
)

/** X83：主用户身份裁决状态（调试与 UI 用字符串，协议层不引入强枚举）。 */
object PrimaryIdentityStates {
    const val NO_EVIDENCE = "no_evidence"
    const val PENDING = "pending"
    const val PRIMARY_LOCKED = "primary_locked"
}

/** X83：单个候选的证据分级。 */
enum class IdentityEvidenceTier {
    FACE_BODY_MATCH,
    FACE_MATCH,
    BODY_RESCUE,
    BACKGROUND,
    NONE,
}

data class SimilarityTransform(
    val a: Float,
    val b: Float,
    val tx: Float,
    val ty: Float,
) {
    fun map(point: Point2): Point2 = Point2(
        x = a * point.x - b * point.y + tx,
        y = b * point.x + a * point.y + ty,
    )
}

object FaceAlignment {
    const val OUTPUT_SIZE = 112

    private val REFERENCE = listOf(
        Point2(38.2946f, 51.6963f),
        Point2(73.5318f, 51.5014f),
        Point2(56.0252f, 71.7366f),
        Point2(41.5493f, 92.3655f),
        Point2(70.7299f, 92.2041f),
    )

    fun sourcePoints(landmarks: List<Point2>): List<Point2>? {
        if (landmarks.size <= 291) return null
        return listOf(
            midpoint(landmarks[33], landmarks[133]),
            midpoint(landmarks[362], landmarks[263]),
            landmarks[1],
            landmarks[61],
            landmarks[291],
        )
    }

    fun transformFromPixels(landmarks: List<Point2>): SimilarityTransform? {
        val source = sourcePoints(landmarks) ?: return null
        return similarityTransform(source, REFERENCE)
    }

    fun similarityTransform(
        source: List<Point2>,
        target: List<Point2> = REFERENCE,
    ): SimilarityTransform? {
        if (source.size != target.size || source.size < 2) return null
        val sourceCx = source.map { it.x }.average().toFloat()
        val sourceCy = source.map { it.y }.average().toFloat()
        val targetCx = target.map { it.x }.average().toFloat()
        val targetCy = target.map { it.y }.average().toFloat()
        var denominator = 0f
        var aNumerator = 0f
        var bNumerator = 0f
        source.zip(target).forEach { (s, t) ->
            val x = s.x - sourceCx
            val y = s.y - sourceCy
            val u = t.x - targetCx
            val v = t.y - targetCy
            denominator += x * x + y * y
            aNumerator += x * u + y * v
            bNumerator += x * v - y * u
        }
        if (denominator < 1e-6f) return null
        val a = aNumerator / denominator
        val b = bNumerator / denominator
        if (!a.isFinite() || !b.isFinite()) return null
        val tx = targetCx - (a * sourceCx - b * sourceCy)
        val ty = targetCy - (b * sourceCx + a * sourceCy)
        return SimilarityTransform(a, b, tx, ty)
    }

    private fun midpoint(a: Point2, b: Point2) = Point2(
        (a.x + b.x) / 2f,
        (a.y + b.y) / 2f,
    )
}

object BodyAnchorMapper {
    const val MIN_SHOULDER_CONFIDENCE = 0.35f
    const val LEFT_SHOULDER = 11
    const val RIGHT_SHOULDER = 12

    fun measure(
        landmarks: List<KeyPoint>,
        imageWidth: Int,
        imageHeight: Int,
    ): BodyAnchor? {
        if (imageWidth <= 0 || imageHeight <= 0 || landmarks.size <= RIGHT_SHOULDER) return null
        val left = landmarks[LEFT_SHOULDER]
        val right = landmarks[RIGHT_SHOULDER]
        if (minOf(left.confidence, right.confidence) < MIN_SHOULDER_CONFIDENCE) return null

        val leftPxX = left.x * imageWidth
        val leftPxY = left.y * imageHeight
        val rightPxX = right.x * imageWidth
        val rightPxY = right.y * imageHeight
        val shoulderWidthPx = hypot(
            (rightPxX - leftPxX).toDouble(),
            (rightPxY - leftPxY).toDouble(),
        ).toFloat()
        if (!shoulderWidthPx.isFinite() || shoulderWidthPx < 12f) return null

        var cropWidth = (shoulderWidthPx * 1.45f).coerceAtMost(imageWidth.toFloat())
        var cropHeight = (cropWidth * 2f).coerceAtMost(imageHeight.toFloat())
        cropWidth = cropHeight / 2f

        val desiredCenterX = (leftPxX + rightPxX) / 2f
        val desiredCenterY = (leftPxY + rightPxY) / 2f + shoulderWidthPx * 0.65f
        val leftEdge = (desiredCenterX - cropWidth / 2f).coerceIn(0f, imageWidth - cropWidth)
        val topEdge = (desiredCenterY - cropHeight / 2f).coerceIn(0f, imageHeight - cropHeight)
        return BodyAnchor(
            centerX = (leftEdge + cropWidth / 2f) / imageWidth,
            centerY = (topEdge + cropHeight / 2f) / imageHeight,
            width = cropWidth / imageWidth,
            height = cropHeight / imageHeight,
        )
    }
}

object PrimaryIdentityMath {
    const val FACE_DIM = 128
    const val BODY_DIM = 512

    fun l2Normalize(values: FloatArray): FloatArray {
        var sum = 0.0
        values.forEach { sum += it.toDouble() * it.toDouble() }
        val norm = sqrt(sum).toFloat()
        if (!norm.isFinite() || norm < 1e-8f) return FloatArray(values.size)
        return FloatArray(values.size) { index -> values[index] / norm }
    }

    fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        if (a.size != b.size || a.isEmpty()) return 0f
        var dot = 0.0
        var normA = 0.0
        var normB = 0.0
        for (i in a.indices) {
            dot += a[i].toDouble() * b[i].toDouble()
            normA += a[i].toDouble() * a[i].toDouble()
            normB += b[i].toDouble() * b[i].toDouble()
        }
        val denominator = sqrt(normA) * sqrt(normB)
        if (denominator < 1e-8) return 0f
        return (dot / denominator).toFloat().coerceIn(-1f, 1f)
    }

    fun averageEmbedding(values: List<FloatArray>, expectedSize: Int): FloatArray? {
        if (values.isEmpty()) return null
        val result = FloatArray(expectedSize)
        values.filter { it.size == expectedSize }.forEach { embedding ->
            for (i in 0 until expectedSize) result[i] = result[i] + embedding[i]
        }
        val validCount = values.count { it.size == expectedSize }
        if (validCount == 0) return null
        for (i in result.indices) result[i] = result[i] / validCount
        return l2Normalize(result)
    }

    fun median(values: List<Float>): Float {
        if (values.isEmpty()) return 0f
        val sorted = values.sorted()
        val middle = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[middle]
        else (sorted[middle - 1] + sorted[middle]) / 2f
    }
}

object PrimaryIdentityCodec {
    fun encode(profile: PrimaryIdentityProfile): String {
        val json = JSONObject()
            .put("faceCenterX", profile.faceCenterX.toDouble())
            .put("faceCenterY", profile.faceCenterY.toDouble())
            .put("faceScale", profile.faceScale.toDouble())
            .put("faceEmbedding", JSONArray(profile.faceEmbedding.toList()))
            .put("sampleCount", profile.sampleCount)
            .put("templateVersion", profile.templateVersion)
        profile.bodyAnchor?.let { anchor ->
            json.put(
                "bodyAnchor",
                JSONObject()
                    .put("centerX", anchor.centerX.toDouble())
                    .put("centerY", anchor.centerY.toDouble())
                    .put("width", anchor.width.toDouble())
                    .put("height", anchor.height.toDouble()),
            )
        }
        profile.bodyEmbedding?.let { json.put("bodyEmbedding", JSONArray(it.toList())) }
        return json.toString()
    }

    fun decode(raw: String?): PrimaryIdentityProfile? {
        if (raw.isNullOrBlank()) return null
        return runCatching {
            val json = JSONObject(raw)
            val faceEmbedding = json.getJSONArray("faceEmbedding").toFloatArray()
            if (faceEmbedding.size != PrimaryIdentityMath.FACE_DIM) return null
            val bodyAnchor = json.optJSONObject("bodyAnchor")?.let { anchor ->
                BodyAnchor(
                    centerX = anchor.getDouble("centerX").toFloat(),
                    centerY = anchor.getDouble("centerY").toFloat(),
                    width = anchor.getDouble("width").toFloat(),
                    height = anchor.getDouble("height").toFloat(),
                )
            }
            val bodyEmbedding = json.optJSONArray("bodyEmbedding")?.toFloatArray()
                ?.takeIf { it.size == PrimaryIdentityMath.BODY_DIM }
            PrimaryIdentityProfile(
                faceCenterX = json.getDouble("faceCenterX").toFloat(),
                faceCenterY = json.getDouble("faceCenterY").toFloat(),
                faceScale = json.getDouble("faceScale").toFloat(),
                faceEmbedding = faceEmbedding,
                bodyAnchor = bodyAnchor,
                bodyEmbedding = bodyEmbedding,
                sampleCount = json.optInt("sampleCount", 0),
                templateVersion = json.optInt("templateVersion", 0),
            )
        }.getOrNull()
    }

    private fun JSONArray.toFloatArray(): FloatArray =
        FloatArray(length()) { index -> getDouble(index).toFloat() }
}

class PrimaryIdentityAccumulator(
    private val minFaceSamples: Int = 3,
    private val minBodySamples: Int = 2,
) {
    private val observations = mutableListOf<PrimaryIdentityObservation>()
    private val multiPersonObjectTimes = mutableSetOf<Long>()

    fun add(observation: PrimaryIdentityObservation) {
        if (observations.lastOrNull()?.tsMs == observation.tsMs) return
        observations += observation
        if (observation.personCount >= 2) {
            multiPersonObjectTimes += if (observation.objectsAtMs > 0L) {
                observation.objectsAtMs
            } else {
                observation.tsMs
            }
        }
    }

    fun hasMultiplePeopleDetections(): Boolean = multiPersonObjectTimes.isNotEmpty()

    fun observationCount(): Int = observations.size

    fun buildProfile(): PrimaryIdentityProfile? {
        val faces = observations.filter {
            it.faceEmbedding?.size == PrimaryIdentityMath.FACE_DIM &&
                it.faceCenterX != null &&
                it.faceCenterY != null &&
                (it.faceScale ?: 0f) > 0f
        }
        if (faces.size < minFaceSamples) return null

        val bodies = observations.filter {
            it.bodyEmbedding?.size == PrimaryIdentityMath.BODY_DIM && it.bodyAnchor != null
        }
        val bodyAnchor = bodies.takeIf { it.size >= minBodySamples }
            ?.mapNotNull { it.bodyAnchor }
            ?.let { anchors ->
                BodyAnchor(
                    centerX = PrimaryIdentityMath.median(anchors.map { it.centerX }),
                    centerY = PrimaryIdentityMath.median(anchors.map { it.centerY }),
                    width = PrimaryIdentityMath.median(anchors.map { it.width }),
                    height = PrimaryIdentityMath.median(anchors.map { it.height }),
                )
            }
        val bodyEmbedding = bodies.takeIf { it.size >= minBodySamples }
            ?.mapNotNull { it.bodyEmbedding }
            ?.let { PrimaryIdentityMath.averageEmbedding(it, PrimaryIdentityMath.BODY_DIM) }

        return PrimaryIdentityProfile(
            faceCenterX = PrimaryIdentityMath.median(faces.mapNotNull { it.faceCenterX }),
            faceCenterY = PrimaryIdentityMath.median(faces.mapNotNull { it.faceCenterY }),
            faceScale = PrimaryIdentityMath.median(faces.mapNotNull { it.faceScale }),
            faceEmbedding = PrimaryIdentityMath.averageEmbedding(
                faces.mapNotNull { it.faceEmbedding },
                PrimaryIdentityMath.FACE_DIM,
            ) ?: return null,
            bodyAnchor = bodyAnchor,
            bodyEmbedding = bodyEmbedding,
            sampleCount = faces.size,
            templateVersion = 1,
        )
    }
}

object PrimaryIdentityGate {
    enum class Match { MATCH, MISMATCH, UNCERTAIN }

    data class Config(
        val faceCenterTolerance: Float = 0.38f,
        val faceScaleMinRatio: Float = 0.55f,
        val faceScaleMaxRatio: Float = 1.65f,
        val bodyCenterTolerance: Float = 0.40f,
        val bodyScaleMinRatio: Float = 0.50f,
        val bodyScaleMaxRatio: Float = 1.80f,
        /** X83：人脸进入/退出双阈值（已锁定时用退出阈值维持） */
        val faceEnterSimilarity: Float = 0.50f,
        val faceExitSimilarity: Float = 0.36f,
        val faceRejectSimilarity: Float = 0.18f,
        val bodyEnterSimilarity: Float = 0.72f,
        val bodyExitSimilarity: Float = 0.50f,
        val bodyRejectSimilarity: Float = 0.40f,
        val personCenterTolerance: Float = 0.42f,
        val personScaleMinRatio: Float = 0.35f,
        val personScaleMaxRatio: Float = 2.20f,
    )

    data class MatchResult(
        val faceMatch: Match,
        val bodyMatch: Match,
        val faceSimilarity: Float?,
        val bodySimilarity: Float?,
    )

    fun evaluate(
        profile: PrimaryIdentityProfile,
        observation: PrimaryIdentityObservation,
        config: Config = Config(),
    ): MatchResult {
        val faceSimilarity = matchFace(profile, observation, config)
        val bodySimilarity = matchBody(profile, observation, config)
        return MatchResult(
            faceMatch = faceSimilarity.first,
            bodyMatch = bodySimilarity.first,
            faceSimilarity = faceSimilarity.second,
            bodySimilarity = bodySimilarity.second,
        )
    }

    fun matchFace(
        profile: PrimaryIdentityProfile,
        observation: PrimaryIdentityObservation,
        config: Config = Config(),
        wasLocked: Boolean = false,
    ): Pair<Match, Float?> {
        val embedding = observation.faceEmbedding ?: return Match.UNCERTAIN to null
        val similarity = PrimaryIdentityMath.cosineSimilarity(profile.faceEmbedding, embedding)
        return classifyFace(similarity, wasLocked, config) to similarity
    }

    fun matchBody(
        profile: PrimaryIdentityProfile,
        observation: PrimaryIdentityObservation,
        config: Config = Config(),
        wasLocked: Boolean = false,
    ): Pair<Match, Float?> {
        val profileEmbedding = profile.bodyEmbedding ?: return Match.UNCERTAIN to null
        val embedding = observation.bodyEmbedding ?: return Match.UNCERTAIN to null
        val similarity = PrimaryIdentityMath.cosineSimilarity(profileEmbedding, embedding)
        return classifyBody(similarity, wasLocked, config) to similarity
    }

    /** X85：双阈值只用于已锁定的主用户候选；其他候选必须达到进入阈值。 */
    fun classifyFace(
        similarity: Float,
        wasLocked: Boolean,
        config: Config = Config(),
    ): Match = classify(
        similarity,
        if (wasLocked) config.faceExitSimilarity else config.faceEnterSimilarity,
        config.faceRejectSimilarity,
        if (wasLocked) config.faceExitSimilarity else null,
    )

    fun classifyBody(
        similarity: Float,
        wasLocked: Boolean,
        config: Config = Config(),
    ): Match = classify(
        similarity,
        if (wasLocked) config.bodyExitSimilarity else config.bodyEnterSimilarity,
        config.bodyRejectSimilarity,
        if (wasLocked) config.bodyExitSimilarity else null,
    )

    fun faceGeometryMatches(
        profile: PrimaryIdentityProfile,
        centerX: Float,
        centerY: Float,
        scale: Float,
        config: Config = Config(),
    ): Boolean {
        if (profile.faceScale <= 0f || scale <= 0f) return false
        val centerDistance = hypot(
            (centerX - profile.faceCenterX).toDouble(),
            (centerY - profile.faceCenterY).toDouble(),
        ).toFloat()
        val scaleRatio = scale / profile.faceScale
        return centerDistance <= config.faceCenterTolerance &&
            scaleRatio in config.faceScaleMinRatio..config.faceScaleMaxRatio
    }

    fun bodyGeometryMatches(
        profileAnchor: BodyAnchor,
        currentAnchor: BodyAnchor,
        config: Config = Config(),
    ): Boolean {
        if (profileAnchor.width <= 0f || currentAnchor.width <= 0f) return false
        val centerDistance = hypot(
            (currentAnchor.centerX - profileAnchor.centerX).toDouble(),
            (currentAnchor.centerY - profileAnchor.centerY).toDouble(),
        ).toFloat()
        val scaleRatio = currentAnchor.width / profileAnchor.width
        return centerDistance <= config.bodyCenterTolerance &&
            scaleRatio in config.bodyScaleMinRatio..config.bodyScaleMaxRatio
    }

    fun personBoxMatches(
        profile: PrimaryIdentityProfile,
        box: VisionObject,
        config: Config = Config(),
    ): Boolean {
        val anchor = profile.bodyAnchor ?: return false
        val width = box.right - box.left
        if (width <= 0f || anchor.width <= 0f) return false
        val centerX = (box.left + box.right) / 2f
        val centerY = (box.top + box.bottom) / 2f
        val centerDistance = hypot(
            (centerX - anchor.centerX).toDouble(),
            (centerY - anchor.centerY).toDouble(),
        ).toFloat()
        val scaleRatio = width / anchor.width
        return centerDistance <= config.personCenterTolerance &&
            scaleRatio in config.personScaleMinRatio..config.personScaleMaxRatio
    }

    fun anchorStatus(
        profile: PrimaryIdentityProfile,
        faceGeometryOk: Boolean,
        bodyGeometryOk: Boolean,
        identityMatched: Boolean,
    ): AnchorStatus = when {
        faceGeometryOk || bodyGeometryOk -> AnchorStatus.NORMAL
        identityMatched && (profile.faceScale > 0f || profile.bodyAnchor != null) ->
            AnchorStatus.SHIFTED
        else -> AnchorStatus.UNAVAILABLE
    }

    private fun classify(
        similarity: Float,
        matchThreshold: Float,
        rejectThreshold: Float,
        exitThreshold: Float? = null,
    ): Match = when {
        similarity >= matchThreshold -> Match.MATCH
        exitThreshold != null && similarity >= exitThreshold -> Match.MATCH
        similarity < rejectThreshold -> Match.MISMATCH
        else -> Match.UNCERTAIN
    }
}

/** X64：三层离场宽限：强身份、主用户区域内人物框弱证据、完全无证据。 */
object PrimaryIdentityGracePolicy {
    data class Config(
        val weakPersonGraceMs: Long = 10_000L,
        val noEvidenceGraceMs: Long = 2_000L,
    )

    data class State(
        val lastStrongAtMs: Long = 0L,
        val lastEvidenceAtMs: Long = 0L,
    )

    data class Result(
        val present: Boolean,
        val state: State,
        val tier: String,
    )

    fun update(
        tsMs: Long,
        strongEvidence: Boolean,
        weakPersonEvidence: Boolean,
        previous: State,
        config: Config = Config(),
    ): Result {
        val lastStrong = if (strongEvidence) tsMs else previous.lastStrongAtMs
        val weakAccepted = weakPersonEvidence &&
            lastStrong > 0L &&
            tsMs - lastStrong <= config.weakPersonGraceMs
        val lastEvidence = when {
            strongEvidence || weakAccepted -> tsMs
            weakPersonEvidence -> 0L
            else -> previous.lastEvidenceAtMs
        }
        val shortAccepted = !strongEvidence &&
            !weakPersonEvidence &&
            lastEvidence > 0L &&
            tsMs - lastEvidence <= config.noEvidenceGraceMs
        val present = strongEvidence || weakAccepted || shortAccepted
        val tier = when {
            strongEvidence -> "strong"
            weakAccepted -> "weak_person"
            shortAccepted -> "no_evidence_grace"
            else -> "absent"
        }
        return Result(
            present = present,
            state = State(lastStrongAtMs = lastStrong, lastEvidenceAtMs = lastEvidence),
            tier = tier,
        )
    }
}
