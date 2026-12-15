package com.focusdu.app.vision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.ImageFormat
import android.graphics.YuvImage
import android.util.Log
import com.focusdu.app.core.MonotonicClock
import com.focusdu.app.perf.FrameRateWindow
import com.focusdu.app.vision.algo.AngleNormalizer
import com.focusdu.app.vision.algo.AttentionStateTracker
import com.focusdu.app.vision.algo.BlinkCounter
import com.focusdu.app.vision.algo.DistanceMonitor
import com.focusdu.app.vision.algo.DrowsinessDetector
import com.focusdu.app.vision.algo.DrowsinessGrader
import com.focusdu.app.vision.algo.FaceLossHeadDownTracker
import com.focusdu.app.vision.algo.FusionStateMachine
import com.focusdu.app.vision.algo.LightClassifier
import com.focusdu.app.vision.algo.OffScreenTracker
import com.focusdu.app.vision.algo.PostureDetector
import com.focusdu.app.vision.algo.SceneRiskEvidenceTracker
import com.focusdu.app.vision.algo.UpperBodyLeanAnalyzer
import com.focusdu.app.vision.identity.BodyAnchor
import com.focusdu.app.vision.identity.BodyAnchorMapper
import com.focusdu.app.vision.identity.FaceAlignment
import com.focusdu.app.vision.identity.IdentityEmbeddingExtractor
import com.focusdu.app.vision.identity.IdentityFilterTelemetry
import com.focusdu.app.vision.identity.KeyPoint
import com.focusdu.app.vision.identity.Point2
import com.focusdu.app.vision.identity.PrimaryIdentityGate
import com.focusdu.app.vision.identity.PrimaryIdentityGracePolicy
import com.focusdu.app.vision.identity.PrimaryIdentityObservation
import com.focusdu.app.vision.identity.PrimaryIdentityProfile
import com.focusdu.app.vision.protocol.VisionSample
import com.focusdu.app.vision.protocol.VisionObject
import com.focusdu.app.vision.protocol.VisionObjectMapper
import com.focusdu.app.vision.protocol.UnknownReason
import com.focusdu.app.vision.protocol.FusionState
import com.focusdu.app.vision.protocol.HybridRawFeatures
import com.focusdu.app.vision.protocol.TrainingRawFeatures
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.framework.image.MPImage
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarkerResult
import com.google.mediapipe.tasks.vision.objectdetector.ObjectDetector
import com.google.mediapipe.tasks.vision.objectdetector.ObjectDetectorResult
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarkerResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import kotlin.math.abs

/**
 * R4 真引擎（X00 选型：MediaPipe Tasks Vision FaceLandmarker）。
 *
 * 链路：CameraStreamer.frames() → NV21→Bitmap → FaceLandmarker(LIVE_STREAM)
 *      → FaceFeatureMapper（纯映射，单测锚定）→ vision/algo 判定层 → VisionSample。
 *
 * - 判定阈值全部在 vision/algo 各模块的 Config（DRAFT_v0.1）；
 * - 肩线检测降级：FaceLandmarker 无肩部关键点，本版 shoulderTiltDeg 恒 0（不困倦误判，T2-02 肩线子项留待 Pose 增强）；
 * - 模型资产 assets/face_landmarker.task，加载失败在构造期抛明确异常（协议第 6 节，不静默黑屏）；
 * - 默认绑定即本引擎（AppContainer）；联调异常时可一行切回 MockVisionEngine 对比；
 * - 基线由上层经 [setBaseline] 注入，没有基线时不判距离（回退「正常」档）。
 */
class MediaPipeVisionEngine(
    context: Context,
    private val clock: MonotonicClock,
    private val scope: CoroutineScope,
    private val cameraStreamer: CameraStreamer,
    config: Config = Config(),
) : VisionEngine {

    private val appContext = context.applicationContext

    data class Config(
        val modelAssetPath: String = "face_landmarker.task",
        val poseFullModelAssetPath: String = "pose_landmarker_full.task",
        val poseLiteModelAssetPath: String = "pose_landmarker_lite.task",
        val objectModelAssetPath: String = "efficientdet_lite0.tflite",
        val objectScoreThreshold: Float = 0.4f,
        val objectIntervalMs: Long = 500L,
        val poseFallbackFps: Float = 2f,
        val poseFallbackWarmupMs: Long = 15_000L,
        val confidence: Float = 0.95f,          // 管线健康即输出高置信，缺席用 facePresent 表达
        val lookAwayYawDeg: Float = 20f,        // 逐帧原始离屏判定（喂 OffScreenTracker 平滑）
        val lookDownPitchDeg: Float = 25f,
        val lookUpPitchDeg: Float = -10f,
        val grayDownscaleW: Int = 160,
        val grayDownscaleH: Int = 120,
        val eyeGlareInvalidRatio: Float = 0.18f, // 双眼区域高光占比超过该值则降级
        val identityIntervalMs: Long = 500L,
        val identityDecisionFreshMs: Long = 1_200L,
        val identityFaceMinScale: Float = 0.045f,
        val identityFaceMaxAbsYawDeg: Float = 70f,
        val identityFaceMinPitchDeg: Float = -55f,
        val identityFaceMaxPitchDeg: Float = 65f,
        val identityWeakPersonGraceMs: Long = 10_000L,
        val identityNoEvidenceGraceMs: Long = 2_000L,
    )

    private val cfg = config
    private val flow = MutableSharedFlow<VisionSample>(
        extraBufferCapacity = 16,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    private var job: Job? = null

    // —— 判定层（vision/algo），阈值都在各自 Config
    @Volatile private var baseline: PersonalBaseline? = null

    // setBaseline 在主线程调用，判定在 MediaPipe 回调线程读取，必须保证可见性
    @Volatile private var distanceMonitor: DistanceMonitor? = null
    private val postureDetector = PostureDetector()
    private val blinkCounter = BlinkCounter()
    private val drowsinessDetector = DrowsinessDetector()
    private val faceLossHeadDown = FaceLossHeadDownTracker()
    private val offScreenTracker = OffScreenTracker()
    private val sittingMonitor = com.focusdu.app.vision.algo.SittingMonitor()
    private val fusion = FusionStateMachine()
    private val sceneRiskEvidence = SceneRiskEvidenceTracker()
    private val attentionTracker = AttentionStateTracker()

    // 逐帧平滑状态
    private var headStabilityEma = 1f
    private var lastHeadYaw = 0f
    private var lastHeadPitch = 0f
    private var lastFaceAtMs = 0L

    private val landmarker: FaceLandmarker
    @Volatile private var poseLandmarker: PoseLandmarker?
    @Volatile private var poseBackend = "full"
    private val poseSwitchLock = Any()
    private var poseStartedAtMs = -1L
    private var poseFallbackAttempted = false
    private val objectDetector: ObjectDetector?
    private val identityExtractor: IdentityEmbeddingExtractor by lazy {
        IdentityEmbeddingExtractor(appContext)
    }
    private val identityGateConfig = PrimaryIdentityGate.Config()

    @Volatile
    private var temporaryPrimaryIdentity: PrimaryIdentityProfile? = null

    @Volatile
    private var identityEnrollmentEnabled = false

    @Volatile
    private var latestInputBitmap: Bitmap? = null

    @Volatile
    private var latestIdentityObservation: PrimaryIdentityObservation? = null
    private var lastIdentityInferenceAtMs = -1L
    private var lastFaceIdentityAtMs = -1L
    private var lastBodyIdentityAtMs = -1L
    private var lastFaceIdentityMatch = PrimaryIdentityGate.Match.UNCERTAIN
    private var lastBodyIdentityMatch = PrimaryIdentityGate.Match.UNCERTAIN
    private var lastFaceIdentitySimilarity: Float? = null
    private var lastBodyIdentitySimilarity: Float? = null
    private var identityGraceState = PrimaryIdentityGracePolicy.State()

    private data class TimedBodyPosture(
        val tsMs: Long,
        val value: PosePostureMapper.BodyPosture,
        val bodyAnchor: BodyAnchor? = null,
    )

    @Volatile
    private var latestBodyPosture: TimedBodyPosture? = null
    private var lastPoseDetectAtMs = -1L
    private val poseRateWindow = FrameRateWindow()

    @Volatile
    private var latestPoseFps = 0f

    @Volatile
    private var latestObjects: List<VisionObject> = emptyList()

    @Volatile
    private var latestInputWidth = 0

    @Volatile
    private var latestInputHeight = 0
    private var lastObjectDetectAtMs = -1L

    init {
        val baseOpts = BaseOptions.builder()
            .setModelAssetPath(cfg.modelAssetPath)
            .setDelegate(Delegate.CPU)
            .build()
        val opts = FaceLandmarker.FaceLandmarkerOptions.builder()
            .setBaseOptions(baseOpts)
            .setRunningMode(RunningMode.LIVE_STREAM)
            .setNumFaces(1)
            .setOutputFaceBlendshapes(true)
            .setOutputFacialTransformationMatrixes(true)
            .setResultListener { result, _ -> onLandmarkerResult(result) }
            .setErrorListener { e ->
                throw IllegalStateException("FaceLandmarker 运行错误：${e.message}", e)
            }
            .build()
        landmarker = try {
            FaceLandmarker.createFromOptions(context, opts)
        } catch (e: Exception) {
            throw IllegalStateException(
                "R4 真引擎模型加载失败（${cfg.modelAssetPath}）——检查 assets 与依赖，禁止静默黑屏", e,
            )
        }
        poseLandmarker = createPoseLandmarker(cfg.poseFullModelAssetPath)
            ?: run {
                poseBackend = "lite"
                createPoseLandmarker(cfg.poseLiteModelAssetPath)
            }
        objectDetector = createObjectDetector()
    }

    private fun createPoseLandmarker(modelAssetPath: String): PoseLandmarker? {
        val options = PoseLandmarker.PoseLandmarkerOptions.builder()
            .setBaseOptions(
                BaseOptions.builder()
                    .setModelAssetPath(modelAssetPath)
                    .setDelegate(Delegate.CPU)
                    .build()
            )
            .setRunningMode(RunningMode.LIVE_STREAM)
            .setNumPoses(1)
            .setMinPoseDetectionConfidence(0.5f)
            .setMinPosePresenceConfidence(0.5f)
            .setMinTrackingConfidence(0.5f)
            .setOutputSegmentationMasks(false)
            .setResultListener { result, _ -> onPoseResult(result) }
            .setErrorListener { error ->
                Log.w(TAG, "PoseLandmarker runtime error", error)
            }
            .build()
        return try {
            PoseLandmarker.createFromOptions(appContext, options)
        } catch (error: Exception) {
            Log.w(TAG, "PoseLandmarker unavailable: $modelAssetPath", error)
            null
        } catch (error: LinkageError) {
            Log.w(TAG, "PoseLandmarker native library unavailable: $modelAssetPath", error)
            null
        }
    }

    private fun createObjectDetector(): ObjectDetector? {
        val options = ObjectDetector.ObjectDetectorOptions.builder()
            .setBaseOptions(
                BaseOptions.builder()
                    .setModelAssetPath(cfg.objectModelAssetPath)
                    .setDelegate(Delegate.CPU)
                    .build(),
            )
            .setRunningMode(RunningMode.LIVE_STREAM)
            .setMaxResults(10)
            .setScoreThreshold(cfg.objectScoreThreshold)
            .setResultListener { result, _ -> onObjectResult(result) }
            .setErrorListener { error -> Log.w(TAG, "ObjectDetector runtime error", error) }
            .build()
        return try {
            ObjectDetector.createFromOptions(appContext, options)
        } catch (error: Exception) {
            Log.w(TAG, "ObjectDetector unavailable; scene context disabled", error)
            null
        } catch (error: LinkageError) {
            Log.w(TAG, "ObjectDetector native library unavailable; scene context disabled", error)
            null
        }
    }

    /** 距离判定需要个人基线（P03 校准完成、P04 写入或 App 重启恢复后由上层注入） */
    override fun setBaseline(b: PersonalBaseline?) {
        baseline = b
        distanceMonitor = b?.let { DistanceMonitor(it).also { m -> m.reset() } }
        postureDetector.reset()
        drowsinessDetector.reset()
        faceLossHeadDown.reset()
        offScreenTracker.reset()
        attentionTracker.reset()
        headStabilityEma = 1f
        lastHeadPitch = 0f
        lastHeadYaw = 0f
        resetIdentityTracking()
    }

    override fun setIdentityEnrollmentEnabled(enabled: Boolean) {
        if (identityEnrollmentEnabled == enabled) return
        identityEnrollmentEnabled = enabled
        resetIdentityTracking()
    }

    override fun setTemporaryPrimaryIdentity(profile: PrimaryIdentityProfile?) {
        temporaryPrimaryIdentity = profile
        resetIdentityTracking()
    }

    override fun samples(): Flow<VisionSample> {
        ensureStarted()
        return flow
    }

    private fun ensureStarted() {
        if (job?.isActive == true) return
        // 每帧的格式转换与推理提交不能占用主线程（传入的 scope 是主线程域），放到后台线程收集
        job = scope.launch(Dispatchers.Default) {
            cameraStreamer.frames().collect { frame -> processFrame(frame) }
        }
    }

    override fun stop() {
        job?.cancel()
        job = null
        latestInputBitmap = null
        resetIdentityTracking()
        sceneRiskEvidence.reset()
    }

    // —— 帧处理：NV21 → Bitmap → FaceLandmarker

    private var lastDetectTsMs = -1L

    private fun processFrame(frame: CameraFrame) {
        val detectTs = if (frame.tsMs <= lastDetectTsMs) lastDetectTsMs + 1 else frame.tsMs
        lastDetectTsMs = detectTs
        val bitmap = nv21ToBitmap(frame) ?: return
        latestInputBitmap = bitmap
        latestInputWidth = bitmap.width
        latestInputHeight = bitmap.height
        cacheGray(bitmap)
        val image: MPImage = BitmapImageBuilder(bitmap).build()
        landmarker.detectAsync(image, detectTs)
        poseLandmarker?.takeIf { detectTs - lastPoseDetectAtMs >= POSE_INTERVAL_MS }?.let { pose ->
            lastPoseDetectAtMs = detectTs
            val poseImage: MPImage = BitmapImageBuilder(bitmap).build()
            pose.detectAsync(poseImage, detectTs)
        }
        objectDetector?.takeIf { detectTs - lastObjectDetectAtMs >= cfg.objectIntervalMs }?.let { detector ->
            lastObjectDetectAtMs = detectTs
            val objectImage: MPImage = BitmapImageBuilder(bitmap).build()
            detector.detectAsync(objectImage, detectTs)
        }
    }

    private fun onPoseResult(result: PoseLandmarkerResult) {
        val resultTsMs = result.timestampMs()
        if (poseStartedAtMs < 0) poseStartedAtMs = resultTsMs
        latestPoseFps = poseRateWindow.record(resultTsMs)
        if (!poseFallbackAttempted &&
            poseBackend == "full" &&
            resultTsMs - poseStartedAtMs >= cfg.poseFallbackWarmupMs &&
            latestPoseFps < cfg.poseFallbackFps
        ) {
            switchPoseBackendToLite()
        }
        val body = result.worldLandmarks().firstOrNull()
            ?.let { PosePostureMapper.measure(it) }
            ?: return
        val bodyAnchor = result.landmarks().firstOrNull()
            ?.let { landmarks ->
                BodyAnchorMapper.measure(
                    landmarks.map { landmark ->
                        KeyPoint(
                            x = landmark.x(),
                            y = landmark.y(),
                            confidence = minOf(
                                landmark.visibility().orElse(1f),
                                landmark.presence().orElse(1f),
                            ).coerceIn(0f, 1f),
                        )
                    },
                    latestInputWidth,
                    latestInputHeight,
                )
            }
        latestBodyPosture = TimedBodyPosture(resultTsMs, body, bodyAnchor)
    }

    private fun switchPoseBackendToLite() {
        synchronized(poseSwitchLock) {
            if (poseFallbackAttempted || poseBackend != "full") return
            poseFallbackAttempted = true
            val lite = createPoseLandmarker(cfg.poseLiteModelAssetPath) ?: return
            val old = poseLandmarker
            poseLandmarker = lite
            poseBackend = "lite"
            poseRateWindow.reset()
            poseStartedAtMs = -1L
            latestBodyPosture = null
            old?.close()
            Log.i(TAG, "Pose Full fell below ${cfg.poseFallbackFps} fps; switched to Lite")
        }
    }

    private fun onObjectResult(result: ObjectDetectorResult) {
        val width = latestInputWidth
        val height = latestInputHeight
        if (width <= 0 || height <= 0) return
        latestObjects = VisionObjectMapper.sortForDebug(result.detections().mapNotNull { detection ->
            val category = detection.categories().maxByOrNull { it.score() } ?: return@mapNotNull null
            val box = detection.boundingBox()
            VisionObjectMapper.fromPixelBox(
                label = category.categoryName().ifBlank { category.displayName() },
                score = category.score(),
                left = box.left.toFloat(),
                top = box.top.toFloat(),
                right = box.right.toFloat(),
                bottom = box.bottom.toFloat(),
                inputWidth = width,
                inputHeight = height,
                atMs = result.timestampMs(),
            )
        })
    }

    private fun nv21ToBitmap(frame: CameraFrame): Bitmap? = try {
        val yuv = YuvImage(frame.nv21, ImageFormat.NV21, frame.width, frame.height, null)
        val out = ByteArrayOutputStream()
        yuv.compressToJpeg(Rect(0, 0, frame.width, frame.height), 85, out)
        val decoded = BitmapFactory.decodeByteArray(out.toByteArray(), 0, out.size())
        if (decoded == null) null
        else if (frame.rotationDegrees == 0) decoded
        else {
            val m = Matrix().apply { postRotate(frame.rotationDegrees.toFloat()) }
            val rotated = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, m, true)
            if (rotated !== decoded) decoded.recycle()
            rotated
        }
    } catch (e: Exception) {
        null // 单帧解码失败直接丢帧，取流层 KEEP_ONLY_LATEST 会补上
    }

    // —— 结果 → 协议样本

    private fun onLandmarkerResult(result: FaceLandmarkerResult) {
        val tsMs = result.timestampMs()
        val landmarks = result.faceLandmarks().firstOrNull()
        val rawFacePresent = landmarks != null && landmarks.isNotEmpty()

        // 头位
        var candidatePitch = 0f
        var candidateYaw = 0f
        result.facialTransformationMatrixes().ifPresent { mats ->
            mats.firstOrNull()?.let { m ->
                val a = FaceFeatureMapper.eulerFromTransform(m)
                candidatePitch = a.pitchDeg
                candidateYaw = a.yawDeg
            }
        }

        // 眼口原始信号
        var rawExpression = FaceFeatureMapper.EyeMouthSignals()
        result.faceBlendshapes().ifPresent { bs ->
            bs.firstOrNull()?.let { cats ->
                rawExpression = FaceFeatureMapper.eyeAndMouthFromBlendshapes(cats)
            }
        }
        val rawEyeGlareRatio = if (rawFacePresent && landmarks != null) {
            lastGray?.let { gray ->
                FaceFeatureMapper.eyeGlareRatio(landmarks, gray, lastFrameW, lastFrameH)
            } ?: 0f
        } else {
            0f
        }

        // 尺度与亮度
        val rawScale = if (rawFacePresent && landmarks != null)
            FaceFeatureMapper.faceScale(landmarks, lastFrameW, lastFrameH) else 0f
        val rawBox = if (rawFacePresent && landmarks != null)
            FaceFeatureMapper.faceBox(landmarks, lastFrameW, lastFrameH) else null
        val rawLum = currentLumStats(rawBox)

        // 原始 Body 与目标检测，用于主用户过滤及训练观察。
        val bodyObservation = latestBodyPosture
            ?.takeIf { tsMs - it.tsMs in 0..BODY_POSTURE_FRESH_MS }
        val rawBody = bodyObservation?.value
        val rawBodyAnchor = bodyObservation?.bodyAnchor
        val freshObjects = latestObjects.filter { tsMs - it.atMs in 0..OBJECT_FRESH_MS }
        val personObjects = freshObjects.filter { it.label == "person" }
        val personCount = personObjects.size
        val objectsAtMs = personObjects.maxOfOrNull { it.atMs } ?: 0L

        val baselineSnapshot = baseline
        val activeProfile = if (identityEnrollmentEnabled) {
            null
        } else {
            temporaryPrimaryIdentity ?: baselineSnapshot?.primaryIdentity
        }
        val faceCenterX = rawBox?.let { (it.left + it.right) / (2f * lastFrameW.coerceAtLeast(1)) }
        val faceCenterY = rawBox?.let { (it.top + it.bottom) / (2f * lastFrameH.coerceAtLeast(1)) }
        val identityObservation = if (activeProfile != null || identityEnrollmentEnabled) {
            maybeBuildIdentityObservation(
                tsMs = tsMs,
                rawFacePresent = rawFacePresent,
                landmarks = landmarks,
                rawPitch = candidatePitch,
                rawYaw = candidateYaw,
                rawScale = rawScale,
                faceCenterX = faceCenterX,
                faceCenterY = faceCenterY,
                rawBodyAnchor = rawBodyAnchor,
                personCount = personCount,
                objectsAtMs = objectsAtMs,
                profile = activeProfile,
            )
        } else {
            null
        }
        val identityAcceptance = evaluatePrimaryIdentity(
            tsMs = tsMs,
            profile = activeProfile,
            rawFacePresent = rawFacePresent,
            faceCenterX = faceCenterX,
            faceCenterY = faceCenterY,
            faceScale = rawScale,
            rawBodyPresent = rawBody != null,
            rawBodyAnchor = rawBodyAnchor,
            personObjects = personObjects,
        )
        val strongPrimaryEvidence = identityAcceptance.faceAccepted ||
            identityAcceptance.bodyAccepted
        val identityGrace = if (activeProfile == null) {
            null
        } else {
            PrimaryIdentityGracePolicy.update(
                tsMs = tsMs,
                strongEvidence = strongPrimaryEvidence,
                weakPersonEvidence = identityAcceptance.weakPersonMatched,
                previous = identityGraceState,
                config = PrimaryIdentityGracePolicy.Config(
                    weakPersonGraceMs = cfg.identityWeakPersonGraceMs,
                    noEvidenceGraceMs = cfg.identityNoEvidenceGraceMs,
                ),
            ).also { identityGraceState = it.state }
        }

        val facePresent = if (activeProfile == null) rawFacePresent else identityAcceptance.faceAccepted
        val body = if (activeProfile == null) rawBody else rawBody.takeIf { identityAcceptance.bodyAccepted }
        val scale = if (facePresent) rawScale else 0f
        val box = if (facePresent) rawBox else null
        val rawPitch = if (facePresent) candidatePitch else 0f
        val rawYaw = if (facePresent) candidateYaw else 0f
        val expression = if (facePresent) rawExpression else FaceFeatureMapper.EyeMouthSignals()
        val eyeGlareRatio = if (facePresent) rawEyeGlareRatio else 0f
        val eyeSignalValid = facePresent &&
            expression.eyeAvailable &&
            eyeGlareRatio <= cfg.eyeGlareInvalidRatio
        val mouthSignalValid = facePresent && expression.mouthAvailable
        val lum = if (facePresent) rawLum else rawLum.copy(lumFace = 0f)
        if (facePresent) lastFaceAtMs = tsMs

        val angles = AngleNormalizer.normalize(
            rawPitchDeg = rawPitch,
            rawYawDeg = rawYaw,
            baselinePitchDeg = baselineSnapshot?.pitchDeg,
            baselineYawDeg = baselineSnapshot?.yawDeg,
        )

        // —— 判定层逐级计算
        val upperBodyLean = body?.upperBody?.let {
            UpperBodyLeanAnalyzer.measure(it, baselineSnapshot?.upperBodyLean)
        }
        val attentionState = attentionTracker.update(
            tsMs = tsMs,
            rawYawDeg = rawYaw,
            rawPitchDeg = rawPitch,
            relativeYawDeg = angles.yawDeg,
            relativePitchDeg = angles.pitchDeg,
            facePresent = facePresent,
            baselineCalibrated = angles.calibrated,
        )
        val band = distanceMonitor?.update(tsMs, scale, cfg.confidence)
            ?: DistanceMonitor.BAND_NORMAL // 无基线不判距离（上层引导校准）
        val directPostureEvent = postureDetector.update(
            tsMs,
            angles.pitchDeg,
            upperBodyLean?.takeIf { it.valid }?.forwardDeg ?: 0f,
            kotlin.math.abs(upperBodyLean?.takeIf { it.valid }?.shoulderTiltDeg ?: 0f),
            cfg.confidence,
        )
        val faceLossHeadDownActive = faceLossHeadDown.update(
            tsMs = tsMs,
            facePresent = facePresent,
            pitchDeg = angles.pitchDeg,
            yawDeg = angles.yawDeg,
            bodyVisible = body != null,
        )
        val postureEvent = if (
            directPostureEvent == PostureDetector.EVENT_NONE && faceLossHeadDownActive
        ) {
            PostureDetector.EVENT_HEAD_DOWN
        } else {
            directPostureEvent
        }
        val postureEvents = buildSet {
            addAll(postureDetector.activeEvents)
            if (directPostureEvent == PostureDetector.EVENT_NONE && faceLossHeadDownActive) {
                add(PostureDetector.EVENT_HEAD_DOWN)
            }
        }.toList()
        val blinkStats = blinkCounter.update(
            tsMs,
            expression.eyeOpenRatio,
            cfg.confidence,
            facePresent,
            eyeSignalValid,
        )
        val drowsyFeatures = drowsinessDetector.update(
            tsMs,
            expression.eyeOpenRatio,
            blinkStats.blinkRatePerMin,
            angles.pitchDeg,
            expression.mouthOpenRatio,
            cfg.confidence,
            facePresent,
            eyeSignalValid,
            mouthSignalValid,
        )
        val drowsiness = DrowsinessGrader.grade(drowsyFeatures)
        val rawOffScreen = if (kotlin.math.abs(angles.yawDeg) >= cfg.lookAwayYawDeg ||
            angles.pitchDeg >= cfg.lookDownPitchDeg || angles.pitchDeg <= cfg.lookUpPitchDeg
        ) 1f else 0f
        val offStats = offScreenTracker.update(
            tsMs, rawOffScreen, headStabilityEma, angles.yawDeg, angles.pitchDeg, cfg.confidence,
        )
        val rawPersonVisible = personCount > 0
        val phoneVisible = freshObjects.any { it.label == "cell phone" }
        val primaryPersonVisible = if (activeProfile == null) {
            rawPersonVisible
        } else {
            strongPrimaryEvidence || identityAcceptance.weakPersonMatched
        }
        val atDesk = if (activeProfile == null) {
            facePresent || body != null || rawPersonVisible ||
                tsMs - lastFaceAtMs <= FACE_GRACE_MS
        } else {
            identityGrace?.present == true
        }
        val sitting = sittingMonitor.update(tsMs, atDesk)
        val present = Presence.resolve(atDesk, sitting.away)
        val state = fusion.update(
            tsMs,
            FusionStateMachine.FusionInput(
                band,
                postureEvent,
                drowsiness,
                present,
                attentionState,
            ),
        )
        val trainingFeatures = buildTrainingFeatures(
            rawPitchDeg = rawPitch,
            rawYawDeg = rawYaw,
            scale = scale,
            facePresent = facePresent,
            expression = expression,
            eyeSignalValid = eyeSignalValid,
            mouthSignalValid = mouthSignalValid,
            box = box,
            imageWidth = lastFrameW,
            imageHeight = lastFrameH,
            body = body,
            lum = lum,
        )
        val hybridFeatures = if (
            baselineSnapshot != null &&
            baselineSnapshot.faceScale > 1e-6f &&
            angles.calibrated
        ) {
            buildHybridFeatures(
                angles = angles,
                scale = scale,
                baseline = baselineSnapshot,
                facePresent = facePresent,
                expression = expression,
                eyeSignalValid = eyeSignalValid,
                mouthSignalValid = mouthSignalValid,
                box = box,
                imageWidth = lastFrameW,
                imageHeight = lastFrameH,
                body = body,
                lum = lum,
            )
        } else {
            null
        }
        val phoneRiskEvidence = sceneRiskEvidence.update(tsMs, state, phoneVisible)
        val unknownReason = if (state == FusionState.UNKNOWN) {
            when {
                !angles.calibrated -> UnknownReason.NO_BASELINE
                !facePresent && (body != null || primaryPersonVisible) -> UnknownReason.FACE_OCCLUDED
                !facePresent && body == null && !primaryPersonVisible -> UnknownReason.PERSON_CHECKING
                body?.quality == "invalid" || body == null -> UnknownReason.SIGNAL_TOO_WEAK
                else -> UnknownReason.UNDEFINED_STATE
            }
        } else {
            null
        }

        // 头部朝向稳定性：朝向突变的 EMA（纯展示指标，不出分数口径）
        val turn = (
            kotlin.math.abs(angles.yawDeg - lastHeadYaw) +
                kotlin.math.abs(angles.pitchDeg - lastHeadPitch)
            ) / 30f
        headStabilityEma += 0.1f * ((1f - turn.coerceIn(0f, 1f)) - headStabilityEma)
        lastHeadYaw = angles.yawDeg; lastHeadPitch = angles.pitchDeg

        flow.tryEmit(
            VisionSample(
                tsMs = tsMs,
                seq = tsMs,
                facePresent = facePresent,
                conf = cfg.confidence,
                faceScale = scale,
                headPitchDeg = rawPitch,
                headYawDeg = rawYaw,
                relativeHeadPitchDeg = angles.pitchDeg,
                relativeHeadYawDeg = angles.yawDeg,
                baselineHeadPitchDeg = angles.baselinePitchDeg,
                baselineHeadYawDeg = angles.baselineYawDeg,
                baselineCalibrated = angles.calibrated,
                headForwardDeg = body?.forwardLeanDeg ?: 0f,
                shoulderTiltDeg = body?.shoulderTiltDeg ?: 0f,
                eyeOpenRatio = if (eyeSignalValid) expression.eyeOpenRatio else 0f,
                blinkRatePerMin = blinkStats.blinkRatePerMin,
                mouthOpenRatio = if (mouthSignalValid) expression.mouthOpenRatio else 0f,
                lumFace = lum.lumFace,
                lumDesktop = lum.lumDesktop,
                lumBackground = lum.lumBackground,
                overexposureRatio = lum.overexposureRatio,
                leftRightDelta = lum.leftRightDelta,
                lightClass = LightClassifier.classify(
                    lum.lumFace, lum.lumDesktop, lum.lumBackground,
                    lum.overexposureRatio, lum.leftRightDelta,
                ),
                atDesk = present,
                continuousSittingMs = sitting.sedentaryMs,
                offScreenRatio = offStats.avgOffScreenRatio,
                headStability = headStabilityEma,
                distanceBand = band,
                postureEvent = postureEvent,
                postureEvents = postureEvents,
                upperBodyForwardDeg = upperBodyLean?.forwardDeg ?: 0f,
                upperBodySideDeg = upperBodyLean?.sideDeg ?: 0f,
                upperBodyVectorAngleDeg = upperBodyLean?.vectorAngleDeg ?: 0f,
                upperBodyShoulderTiltDeg = upperBodyLean?.shoulderTiltDeg ?: 0f,
                upperBodyLeanValid = upperBodyLean?.valid == true,
                upperBodyGeometry = body?.upperBody,
                attentionState = attentionState.name.lowercase(),
                unknownReason = unknownReason,
                drowsiness = drowsiness,
                state = state,
                postureConfidence = body?.confidence ?: 0f,
                eyeSignalValid = eyeSignalValid,
                mouthSignalValid = mouthSignalValid,
                poseFps = latestPoseFps,
                poseBackend = poseBackend,
                earShoulderLeanDeg = body?.earShoulderLeanDeg,
                noseShoulderDropRatio = body?.noseShoulderDropRatio,
                shoulderWidthMeters = body?.shoulderWidthMeters,
                poseQuality = body?.quality ?: "invalid",
                objects = freshObjects,
                objectDetectorAvailable = objectDetector != null,
                phoneRiskEvidence = phoneRiskEvidence,
                hybridFeatures = hybridFeatures,
                trainingFeatures = trainingFeatures,
                primaryIdentityObservation = if (identityEnrollmentEnabled) {
                    identityObservation
                } else {
                    null
                },
                identityFilter = identityAcceptance.telemetry,
            ),
        )
    }

    private data class IdentityAcceptance(
        val faceAccepted: Boolean,
        val bodyAccepted: Boolean,
        val weakPersonMatched: Boolean,
        val telemetry: IdentityFilterTelemetry,
    )

    private fun maybeBuildIdentityObservation(
        tsMs: Long,
        rawFacePresent: Boolean,
        landmarks: List<NormalizedLandmark>?,
        rawPitch: Float,
        rawYaw: Float,
        rawScale: Float,
        faceCenterX: Float?,
        faceCenterY: Float?,
        rawBodyAnchor: BodyAnchor?,
        personCount: Int,
        objectsAtMs: Long,
        profile: PrimaryIdentityProfile?,
    ): PrimaryIdentityObservation? {
        if (lastIdentityInferenceAtMs >= 0L &&
            tsMs - lastIdentityInferenceAtMs < cfg.identityIntervalMs
        ) {
            return null
        }
        lastIdentityInferenceAtMs = tsMs

        val bitmap = latestInputBitmap
        val faceQualityOk = rawFacePresent &&
            landmarks != null &&
            bitmap != null &&
            faceCenterX != null &&
            faceCenterY != null &&
            rawScale >= cfg.identityFaceMinScale &&
            abs(rawYaw) <= cfg.identityFaceMaxAbsYawDeg &&
            rawPitch in cfg.identityFaceMinPitchDeg..cfg.identityFaceMaxPitchDeg
        val faceTransform = if (faceQualityOk && landmarks != null && bitmap != null) {
            val pixelPoints = landmarks.map { landmark ->
                Point2(landmark.x() * bitmap.width, landmark.y() * bitmap.height)
            }
            FaceAlignment.transformFromPixels(pixelPoints)
        } else {
            null
        }
        val embeddings = if (bitmap != null && (faceTransform != null || rawBodyAnchor != null)) {
            identityExtractor.extract(bitmap, faceTransform, rawBodyAnchor)
        } else {
            IdentityEmbeddingExtractor.Embeddings(null, null)
        }
        val observation = PrimaryIdentityObservation(
            tsMs = tsMs,
            faceCenterX = faceCenterX.takeIf { embeddings.face != null },
            faceCenterY = faceCenterY.takeIf { embeddings.face != null },
            faceScale = rawScale.takeIf { embeddings.face != null },
            faceEmbedding = embeddings.face,
            bodyAnchor = rawBodyAnchor.takeIf { embeddings.body != null },
            bodyEmbedding = embeddings.body,
            personCount = personCount,
            objectsAtMs = objectsAtMs,
        )
        latestIdentityObservation = observation
        if (profile != null) {
            val result = PrimaryIdentityGate.evaluate(profile, observation, identityGateConfig)
            if (result.faceMatch != PrimaryIdentityGate.Match.UNCERTAIN ||
                observation.faceEmbedding != null
            ) {
                val geometryOk = observation.faceCenterX != null &&
                    observation.faceCenterY != null &&
                    observation.faceScale != null &&
                    PrimaryIdentityGate.faceGeometryMatches(
                        profile,
                        observation.faceCenterX,
                        observation.faceCenterY,
                        observation.faceScale,
                        identityGateConfig,
                    )
                if (geometryOk) {
                    lastFaceIdentityMatch = result.faceMatch
                    lastFaceIdentityAtMs = tsMs
                    lastFaceIdentitySimilarity = result.faceSimilarity
                }
            }
            if (result.bodyMatch != PrimaryIdentityGate.Match.UNCERTAIN ||
                observation.bodyEmbedding != null
            ) {
                val profileAnchor = profile.bodyAnchor
                val geometryOk = profileAnchor != null &&
                    observation.bodyAnchor != null &&
                    PrimaryIdentityGate.bodyGeometryMatches(
                        profileAnchor,
                        observation.bodyAnchor,
                        identityGateConfig,
                    )
                if (geometryOk) {
                    lastBodyIdentityMatch = result.bodyMatch
                    lastBodyIdentityAtMs = tsMs
                    lastBodyIdentitySimilarity = result.bodySimilarity
                }
            }
        }
        return observation
    }

    private fun evaluatePrimaryIdentity(
        tsMs: Long,
        profile: PrimaryIdentityProfile?,
        rawFacePresent: Boolean,
        faceCenterX: Float?,
        faceCenterY: Float?,
        faceScale: Float,
        rawBodyPresent: Boolean,
        rawBodyAnchor: BodyAnchor?,
        personObjects: List<VisionObject>,
    ): IdentityAcceptance {
        val personCount = personObjects.size
        if (profile == null) {
            return IdentityAcceptance(
                faceAccepted = rawFacePresent,
                bodyAccepted = rawBodyPresent,
                weakPersonMatched = false,
                telemetry = IdentityFilterTelemetry(),
            )
        }
        val faceModelAvailable = identityExtractor.faceAvailable
        val bodyModelAvailable = identityExtractor.bodyAvailable
        val faceGeometryOk = rawFacePresent &&
            faceCenterX != null &&
            faceCenterY != null &&
            PrimaryIdentityGate.faceGeometryMatches(
                profile,
                faceCenterX,
                faceCenterY,
                faceScale,
                identityGateConfig,
            )
        val faceCacheFresh = lastFaceIdentityAtMs >= 0L &&
            tsMs - lastFaceIdentityAtMs <= cfg.identityDecisionFreshMs
        val faceIdentityConflict = faceGeometryOk &&
            faceCacheFresh &&
            lastFaceIdentityMatch == PrimaryIdentityGate.Match.MISMATCH
        val bodyGeometryOk = rawBodyAnchor != null &&
            profile.bodyAnchor != null &&
            PrimaryIdentityGate.bodyGeometryMatches(
                profile.bodyAnchor,
                rawBodyAnchor,
                identityGateConfig,
            )
        val bodyCacheFresh = lastBodyIdentityAtMs >= 0L &&
            tsMs - lastBodyIdentityAtMs <= cfg.identityDecisionFreshMs
        val bodyAccepted = when {
            !bodyGeometryOk -> false
            faceIdentityConflict -> false
            !bodyModelAvailable || profile.bodyEmbedding == null -> true
            bodyCacheFresh -> lastBodyIdentityMatch == PrimaryIdentityGate.Match.MATCH
            else -> false
        }
        val faceAccepted = when {
            !faceGeometryOk -> false
            !faceModelAvailable -> true
            !faceCacheFresh -> bodyAccepted
            lastFaceIdentityMatch == PrimaryIdentityGate.Match.MATCH -> true
            lastFaceIdentityMatch == PrimaryIdentityGate.Match.UNCERTAIN && bodyAccepted -> true
            else -> false
        }
        val weakPersonMatched = personObjects.any { person ->
            PrimaryIdentityGate.personBoxMatches(profile, person, identityGateConfig)
        }

        val primaryAccepted = faceAccepted || bodyAccepted || weakPersonMatched
        val ignoredPeople = (personCount - if (primaryAccepted) 1 else 0).coerceAtLeast(0)
        val reason = when {
            faceAccepted && bodyAccepted -> "face_body_match"
            faceAccepted -> if (!faceModelAvailable) "face_geometry_fallback" else "face_match"
            bodyAccepted -> if (!bodyModelAvailable || profile.bodyEmbedding == null) {
                "body_geometry_fallback"
            } else {
                "body_match"
            }
            weakPersonMatched -> "weak_person"
            rawFacePresent -> "background_face"
            rawBodyPresent -> "background_body"
            else -> "no_primary"
        }
        return IdentityAcceptance(
            faceAccepted = faceAccepted,
            bodyAccepted = bodyAccepted,
            weakPersonMatched = weakPersonMatched,
            telemetry = IdentityFilterTelemetry(
                enabled = true,
                faceAccepted = faceAccepted,
                bodyAccepted = bodyAccepted,
                ignoredPeople = ignoredPeople,
                faceSimilarity = lastFaceIdentitySimilarity.takeIf { faceCacheFresh },
                bodySimilarity = lastBodyIdentitySimilarity.takeIf { bodyCacheFresh },
                reason = reason,
            ),
        )
    }

    private fun resetIdentityTracking() {
        latestIdentityObservation = null
        lastIdentityInferenceAtMs = -1L
        lastFaceIdentityAtMs = -1L
        lastBodyIdentityAtMs = -1L
        lastFaceIdentityMatch = PrimaryIdentityGate.Match.UNCERTAIN
        lastBodyIdentityMatch = PrimaryIdentityGate.Match.UNCERTAIN
        lastFaceIdentitySimilarity = null
        lastBodyIdentitySimilarity = null
        identityGraceState = PrimaryIdentityGracePolicy.State()
    }

    private fun buildTrainingFeatures(
        rawPitchDeg: Float,
        rawYawDeg: Float,
        scale: Float,
        facePresent: Boolean,
        expression: FaceFeatureMapper.EyeMouthSignals,
        eyeSignalValid: Boolean,
        mouthSignalValid: Boolean,
        box: FaceFeatureMapper.FaceBox?,
        imageWidth: Int,
        imageHeight: Int,
        body: PosePostureMapper.BodyPosture?,
        lum: FaceFeatureMapper.LumStats,
    ): TrainingRawFeatures {
        val upperBody = body?.upperBody
        val ear = upperBody?.earMid
        val shoulder = upperBody?.shoulderMid
        val axis = upperBody?.shoulderAxis
        val faceCx = if (facePresent && box != null && imageWidth > 0) {
            (box.left + box.right) / (2f * imageWidth)
        } else {
            0f
        }
        val faceCy = if (facePresent && box != null && imageHeight > 0) {
            (box.top + box.bottom) / (2f * imageHeight)
        } else {
            0f
        }
        return TrainingRawFeatures(
            rawPitchDeg = rawPitchDeg,
            rawYawDeg = rawYawDeg,
            faceScale = if (facePresent) scale else 0f,
            faceCenterX = faceCx,
            faceCenterY = faceCy,
            eyeOpenRatio = if (facePresent && eyeSignalValid) expression.eyeOpenRatio else 0f,
            mouthOpenRatio = if (facePresent && mouthSignalValid) expression.mouthOpenRatio else 0f,
            smileRatio = if (facePresent && mouthSignalValid) expression.smileRatio else 0f,
            earX = ear?.x ?: 0f,
            earY = ear?.y ?: 0f,
            earZ = ear?.z ?: 0f,
            shoulderX = shoulder?.x ?: 0f,
            shoulderY = shoulder?.y ?: 0f,
            shoulderZ = shoulder?.z ?: 0f,
            shoulderAxisX = axis?.x ?: 0f,
            shoulderAxisY = axis?.y ?: 0f,
            shoulderAxisZ = axis?.z ?: 0f,
            lumFace = if (facePresent) lum.lumFace else 0f,
            lumFrame = lum.lumFrame,
        )
    }

    private fun buildHybridFeatures(
        angles: AngleNormalizer.RelativeAngles,
        scale: Float,
        baseline: PersonalBaseline,
        facePresent: Boolean,
        expression: FaceFeatureMapper.EyeMouthSignals,
        eyeSignalValid: Boolean,
        mouthSignalValid: Boolean,
        box: FaceFeatureMapper.FaceBox?,
        imageWidth: Int,
        imageHeight: Int,
        body: PosePostureMapper.BodyPosture?,
        lum: FaceFeatureMapper.LumStats,
    ): HybridRawFeatures {
        val upperBody = body?.upperBody
        val ear = upperBody?.earMid
        val shoulder = upperBody?.shoulderMid
        val axis = upperBody?.shoulderAxis
        val faceCx = if (facePresent && box != null && imageWidth > 0) {
            (box.left + box.right) / (2f * imageWidth)
        } else {
            0f
        }
        val faceCy = if (facePresent && box != null && imageHeight > 0) {
            (box.top + box.bottom) / (2f * imageHeight)
        } else {
            0f
        }
        return HybridRawFeatures(
            relativePitchDeg = angles.pitchDeg,
            relativeYawDeg = angles.yawDeg,
            scaleRatio = scale / baseline.faceScale,
            faceCenterX = faceCx,
            faceCenterY = faceCy,
            eyeOpenRatio = if (facePresent && eyeSignalValid) expression.eyeOpenRatio else 0f,
            mouthOpenRatio = if (facePresent && mouthSignalValid) expression.mouthOpenRatio else 0f,
            smileRatio = if (facePresent && mouthSignalValid) expression.smileRatio else 0f,
            earX = ear?.x ?: 0f,
            earY = ear?.y ?: 0f,
            earZ = ear?.z ?: 0f,
            shoulderX = shoulder?.x ?: 0f,
            shoulderY = shoulder?.y ?: 0f,
            shoulderZ = shoulder?.z ?: 0f,
            shoulderAxisX = axis?.x ?: 0f,
            shoulderAxisY = axis?.y ?: 0f,
            shoulderAxisZ = axis?.z ?: 0f,
            lumFace = if (facePresent) lum.lumFace else 0f,
            lumFrame = lum.lumFrame,
        )
    }

    // 最近一帧的灰度缓存（亮度统计与解码在帧线程，结果线程只读）
    @Volatile private var lastFrameW = 0
    @Volatile private var lastFrameH = 0
    @Volatile private var lastGray: IntArray? = null

    private fun currentLumStats(box: FaceFeatureMapper.FaceBox?): FaceFeatureMapper.LumStats {
        val gray = lastGray ?: return FaceFeatureMapper.LumStats(128f, 96f, 110f, 0f, 0f)
        return FaceFeatureMapper.lumStats(gray, lastFrameW, lastFrameH, box)
    }

    /** 帧线程调用：缓存降采样灰度图供亮度统计 */
    private fun cacheGray(bmp: Bitmap) {
        val w = cfg.grayDownscaleW; val h = cfg.grayDownscaleH
        val small = Bitmap.createScaledBitmap(bmp, w, h, true)
        val pixels = IntArray(w * h)
        small.getPixels(pixels, 0, w, 0, 0, w, h)
        val gray = IntArray(w * h) { i ->
            val p = pixels[i]
            (0.299f * (p shr 16 and 0xFF) + 0.587f * (p shr 8 and 0xFF) + 0.114f * (p and 0xFF)).toInt()
        }
        lastFrameW = w; lastFrameH = h; lastGray = gray
        if (small !== bmp) small.recycle()
    }

    private companion object {
        const val FACE_GRACE_MS = 10_000L // 人脸短暂丢失时保持在场，防离座误判（遮挡/低头出画）
        const val BODY_POSTURE_FRESH_MS = 1_000L
        const val POSE_INTERVAL_MS = 250L
        const val OBJECT_FRESH_MS = 1_000L
        const val TAG = "FocusDuVision"
    }
}
