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
import com.focusdu.app.vision.identity.AdaptiveBodyTemplate
import com.focusdu.app.vision.identity.BodyAnchor
import com.focusdu.app.vision.identity.BodyAnchorMapper
import com.focusdu.app.vision.identity.FaceAlignment
import com.focusdu.app.vision.identity.FacePosePairing
import com.focusdu.app.vision.identity.PairStatus
import com.focusdu.app.vision.identity.PersonBoxRoles
import com.focusdu.app.vision.identity.IdentityEmbeddingExtractor
import com.focusdu.app.vision.identity.IdentityEvidenceTier
import com.focusdu.app.vision.identity.IdentityFilterTelemetry
import com.focusdu.app.vision.identity.IdentityTemporalWindow
import com.focusdu.app.vision.identity.KeyPoint
import com.focusdu.app.vision.identity.Point2
import com.focusdu.app.vision.identity.PrimaryCandidateSelector
import com.focusdu.app.vision.identity.PrimaryIdentityCandidatePolicy
import com.focusdu.app.vision.identity.PrimaryIdentityGate
import com.focusdu.app.vision.identity.PrimaryIdentityGracePolicy
import com.focusdu.app.vision.identity.PrimaryIdentityMath
import com.focusdu.app.vision.identity.PrimaryIdentityObservation
import com.focusdu.app.vision.identity.PrimaryIdentityProfile
import com.focusdu.app.vision.identity.PrimaryIdentityStateMachine
import com.focusdu.app.vision.identity.PrimaryIdentityStates
import com.focusdu.app.vision.identity.SimilarityTransform
import com.focusdu.app.vision.protocol.VisionSample
import com.focusdu.app.vision.protocol.VisionObject
import com.focusdu.app.vision.protocol.VisionObjectMapper
import com.focusdu.app.vision.protocol.UnknownReason
import com.focusdu.app.vision.protocol.PoseDiagnosticStatus
import com.focusdu.app.vision.protocol.PoseDiagnostics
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
        val objectModelAssetPath: String = "efficientdet_lite0.tflite",
        val objectScoreThreshold: Float = 0.4f,
        val objectIntervalMs: Long = 500L,
        val calibrationObjectIntervalMs: Long = 1_000L,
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
        val maxFaceCandidates: Int = 2,
        val maxPoseCandidates: Int = 2,
        val multiCandidateMinCameraFps: Float = 4f,
        val identityTemporalWindowSize: Int = 3,
        val identityTemporalMinVotes: Int = 2,
        val adaptiveBodyAlpha: Float = 0.05f,
        val adaptiveFaceMinSimilarity: Float = 0.58f,
        /** X85：锁定后跨帧关联主用户候选的中心容差。 */
        val identityLockCenterTolerance: Float = 0.22f,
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
    @Volatile private var poseBackend = "unavailable"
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
    private var calibrationModeEnabled = false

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
    private val identityFaceWindow = IdentityTemporalWindow(
        cfg.identityTemporalWindowSize,
        cfg.identityTemporalMinVotes,
    )
    private val identityBodyWindow = IdentityTemporalWindow(
        cfg.identityTemporalWindowSize,
        cfg.identityTemporalMinVotes,
    )
    // X83：身份裁决状态机（唯一裁决源），候选证据由最近一次人脸评估提供
    private val identityStateMachine = PrimaryIdentityStateMachine()
    private var latestFaceEvaluations: List<FaceCandidateEvaluation> = emptyList()
    private var latestFaceEvaluationTsMs = -1L
    private var latestSelectedBodyEvaluation: BodyCandidateEvaluation? = null
    private var lastIdentityVerdict: PrimaryIdentityStateMachine.Verdict? = null
    private val adaptiveBodyTemplate = AdaptiveBodyTemplate(
        cfg.adaptiveBodyAlpha,
        cfg.adaptiveFaceMinSimilarity,
    )
    private val identityAdaptationLock = Any()
    private var adaptiveSourceProfile: PrimaryIdentityProfile? = null
    private var adaptedProfile: PrimaryIdentityProfile? = null
    private var lastPrimaryFaceCenter: Point2? = null
    private var lastPrimaryFaceScale: Float? = null
    private var lastPrimaryBodyCenter: Point2? = null
    private var lastFaceWindowCenter: Point2? = null
    private var lastBodyWindowCenter: Point2? = null
    private var lastSelectedFaceMatch = PrimaryIdentityGate.Match.UNCERTAIN
    private var lastSelectedBodyMatch = PrimaryIdentityGate.Match.UNCERTAIN
    private var lastSelectedFaceCenter: Point2? = null
    private var lastSelectedFaceScale: Float? = null
    private var lastSelectedBodyCenter: Point2? = null
    private var lastSelectedBodyScale: Float? = null
    private val cameraRateWindow = FrameRateWindow()
    @Volatile private var latestCameraFps = 0f
    private val faceRateWindow = FrameRateWindow()
    @Volatile private var latestFaceFps = 0f
    @Volatile private var cameraPlacementOverride: CameraPlacement? = null

    private data class PoseCandidate(
        val index: Int,
        val value: PosePostureMapper.BodyPosture,
        val points: List<KeyPoint>,
        val bodyAnchor: BodyAnchor? = null,
        val diagnostics: PoseDiagnostics = PoseDiagnostics(),
    )

    private data class RawFaceCandidate(
        val index: Int,
        val landmarks: List<NormalizedLandmark>,
        val rawPitch: Float,
        val rawYaw: Float,
        val expression: FaceFeatureMapper.EyeMouthSignals,
        val eyeGlareRatio: Float,
        val scale: Float,
        val box: FaceFeatureMapper.FaceBox?,
        val centerX: Float?,
        val centerY: Float?,
        val lum: FaceFeatureMapper.LumStats,
    )

    private data class FaceCandidateEvaluation(
        val raw: RawFaceCandidate,
        val embedding: FloatArray,
        val match: PrimaryIdentityGate.Match,
        val similarity: Float?,
        val anchorOk: Boolean,
        val continuity: Float,
        /** X85：该候选是否就是当前锁定的主用户（只有它可以走 0.36 退出阈值）。 */
        val isTrackedPrimary: Boolean = false,
    )

    private data class BodyCandidateEvaluation(
        val raw: PoseCandidate,
        val embedding: FloatArray,
        val match: PrimaryIdentityGate.Match,
        val similarity: Float?,
        val anchorOk: Boolean,
        val continuity: Float,
        /** X85：该身体候选是否就是当前锁定的主用户。 */
        val isTrackedPrimary: Boolean = false,
    )

    private data class CandidateFrameChoice(
        val face: RawFaceCandidate?,
        val body: PoseCandidate?,
        val pairing: PairStatus = PairStatus.OFF,
    )

    private val poseResultTracker = PoseResultTracker<PoseCandidate>()
    private var lastPoseDetectAtMs = -1L
    private val poseRateWindow = FrameRateWindow()

    @Volatile
    private var latestPoseFps = 0f

    @Volatile
    private var latestObjects: List<VisionObject> = emptyList()
    @Volatile
    private var latestObjectsReceivedAtMs = -1L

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
            .setNumFaces(cfg.maxFaceCandidates)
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
        poseBackend = if (poseLandmarker != null) "full" else "unavailable"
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
            .setNumPoses(cfg.maxPoseCandidates)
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
        cameraPlacementOverride = null
        distanceMonitor = b?.let { DistanceMonitor(it).also { m -> m.reset() } }
        resetRuntimeTrackers()
        resetIdentityTracking()
        clearAdaptiveProfile()
    }

    private fun resetRuntimeTrackers() {
        postureDetector.reset()
        blinkCounter.reset()
        drowsinessDetector.reset()
        faceLossHeadDown.reset()
        offScreenTracker.reset()
        sittingMonitor.reset()
        fusion.reset()
        sceneRiskEvidence.reset()
        attentionTracker.reset()
        headStabilityEma = 1f
        lastHeadPitch = 0f
        lastHeadYaw = 0f
    }

    override fun setIdentityEnrollmentEnabled(enabled: Boolean) {
        if (identityEnrollmentEnabled == enabled) return
        identityEnrollmentEnabled = enabled
        resetIdentityTracking()
        clearAdaptiveProfile()
    }

    override fun setCalibrationModeEnabled(enabled: Boolean) {
        if (calibrationModeEnabled == enabled) return
        calibrationModeEnabled = enabled
        if (!enabled) resetRuntimeTrackers()
    }

    override fun setTemporaryPrimaryIdentity(profile: PrimaryIdentityProfile?) {
        temporaryPrimaryIdentity = profile
        resetIdentityTracking()
        clearAdaptiveProfile()
    }

    override fun resetSessionIdentityAdaptation() {
        resetIdentityTracking()
        resetAdaptiveProfile()
    }

    override fun setCameraPlacementOverride(placement: CameraPlacement?) {
        cameraPlacementOverride = placement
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
        poseRateWindow.reset()
        latestPoseFps = 0f
        poseResultTracker.reset()
        latestObjectsReceivedAtMs = -1L
    }

    // —— 帧处理：NV21 → Bitmap → FaceLandmarker

    private var lastDetectTsMs = -1L

    private fun processFrame(frame: CameraFrame) {
        val detectTs = if (frame.tsMs <= lastDetectTsMs) lastDetectTsMs + 1 else frame.tsMs
        lastDetectTsMs = detectTs
        latestCameraFps = cameraRateWindow.record(detectTs)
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
        val objectIntervalMs = if (calibrationModeEnabled) {
            cfg.calibrationObjectIntervalMs
        } else {
            cfg.objectIntervalMs
        }
        objectDetector?.takeIf { detectTs - lastObjectDetectAtMs >= objectIntervalMs }?.let { detector ->
            lastObjectDetectAtMs = detectTs
            val objectImage: MPImage = BitmapImageBuilder(bitmap).build()
            detector.detectAsync(objectImage, detectTs)
        }
    }

    private fun onPoseResult(result: PoseLandmarkerResult) {
        val receivedAtMs = clock.nowMs()
        val resultTsMs = result.timestampMs()
        latestPoseFps = poseRateWindow.record(resultTsMs)
        val worlds = result.worldLandmarks()
        val normalized = result.landmarks()
        val placement = cameraPlacementOverride ?: CameraPlacement.fromStorage(baseline?.sceneTag)
        val diagnostics = worlds.take(cfg.maxPoseCandidates).map(PosePostureMapper::diagnose)
        val resultDiagnostics = diagnostics.firstOrNull()
            ?: PoseDiagnostics(status = PoseDiagnosticStatus.NO_PERSON)
        val candidates = buildList {
            worlds.forEachIndexed { index, world ->
                if (index >= cfg.maxPoseCandidates) return@forEachIndexed
                val body = PosePostureMapper.measure(
                    worldLandmarks = world,
                    cameraPlacement = placement,
                ) ?: return@forEachIndexed
                val points = normalized.getOrNull(index).orEmpty().map { landmark ->
                    KeyPoint(
                        x = landmark.x(),
                        y = landmark.y(),
                        confidence = minOf(
                            landmark.visibility().orElse(1f),
                            landmark.presence().orElse(1f),
                        ).coerceIn(0f, 1f),
                    )
                }
                val bodyAnchor = BodyAnchorMapper.measure(points, latestInputWidth, latestInputHeight)
                add(
                    PoseCandidate(
                        index = index,
                        value = body,
                        points = points,
                        bodyAnchor = bodyAnchor,
                        diagnostics = diagnostics.getOrElse(index) {
                            PoseDiagnostics(status = PoseDiagnosticStatus.NO_PERSON)
                        },
                    ),
                )
            }
        }
        poseResultTracker.onPoseResult(
            receivedAtMs = receivedAtMs,
            diagnostics = resultDiagnostics,
            candidates = candidates,
        )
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
        latestObjectsReceivedAtMs = clock.nowMs()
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
        latestFaceFps = faceRateWindow.record(tsMs)
        val faceCandidates = buildFaceCandidates(result)
        val nowMs = clock.nowMs()
        val objectFreshMs = maxOf(
            OBJECT_FRESH_MS,
            (if (calibrationModeEnabled) cfg.calibrationObjectIntervalMs else cfg.objectIntervalMs) * 2L,
        )
        val freshObjects = latestObjects.filter { tsMs - it.atMs in 0..objectFreshMs }
        val personObjects = freshObjects.filter { it.label == "person" }
        val personCount = personObjects.size
        val objectsAtMs = personObjects.maxOfOrNull { it.atMs } ?: 0L
        val scenePersonCount = if (
            latestObjectsReceivedAtMs >= 0 &&
            nowMs - latestObjectsReceivedAtMs <= objectFreshMs
        ) {
            latestObjects.count { it.label == "person" }
        } else {
            0
        }
        val resolvedPose = poseResultTracker.resolve(
            nowMs = nowMs,
            allowHold = !calibrationModeEnabled && !identityEnrollmentEnabled,
            sceneHasPerson = faceCandidates.isNotEmpty() || scenePersonCount > 0,
        )
        val poseCandidates = resolvedPose.candidates
        val framePoseDiagnostics = resolvedPose.diagnostics
        val usingHeldPoseCandidates = resolvedPose.usingHeldCandidates

        val baselineSnapshot = baseline
        val baseProfile = if (identityEnrollmentEnabled) {
            null
        } else {
            temporaryPrimaryIdentity ?: baselineSnapshot?.primaryIdentity
        }
        val activeProfile = if (identityEnrollmentEnabled) null else effectiveProfile(baseProfile)
        val shouldInferIdentity = (activeProfile != null || identityEnrollmentEnabled) &&
            (lastIdentityInferenceAtMs < 0L ||
                tsMs - lastIdentityInferenceAtMs >= cfg.identityIntervalMs)

        // P03 校准只消费人脸、Pose、身份模板和多人保护，跳过眨眼/困倦/注意力/离屏/融合/影子特征等计算。
        if (calibrationModeEnabled) {
            val selectedFace = faceCandidates.firstOrNull()
            val selectedBody = poseCandidates.firstOrNull()
            var identityObservation: PrimaryIdentityObservation? = null
            if (identityEnrollmentEnabled && shouldInferIdentity) {
                lastIdentityInferenceAtMs = tsMs
                identityObservation = buildEnrollmentObservation(
                    tsMs = tsMs,
                    face = selectedFace,
                    body = selectedBody,
                    personCount = personCount,
                    objectsAtMs = objectsAtMs,
                )
            }
            val facePresent = selectedFace != null
            val rawLum = selectedFace?.lum ?: currentLumStats(null)
            val lum = if (facePresent) rawLum else rawLum.copy(lumFace = 0f)
            val body = selectedBody?.value
            flow.tryEmit(
                VisionSample(
                    tsMs = tsMs,
                    seq = tsMs,
                    facePresent = facePresent,
                    conf = cfg.confidence,
                    faceScale = if (facePresent) selectedFace?.scale ?: 0f else 0f,
                    headPitchDeg = if (facePresent) selectedFace?.rawPitch ?: 0f else 0f,
                    headYawDeg = if (facePresent) selectedFace?.rawYaw ?: 0f else 0f,
                    headForwardDeg = body?.forwardLeanDeg ?: 0f,
                    shoulderTiltDeg = body?.shoulderTiltDeg ?: 0f,
                    eyeOpenRatio = 0f,
                    blinkRatePerMin = 0f,
                    mouthOpenRatio = 0f,
                    lumFace = lum.lumFace,
                    lumDesktop = lum.lumDesktop,
                    lumBackground = lum.lumBackground,
                    overexposureRatio = lum.overexposureRatio,
                    leftRightDelta = lum.leftRightDelta,
                    lightClass = "normal",
                    atDesk = facePresent || body != null,
                    offScreenRatio = 0f,
                    headStability = headStabilityEma,
                    distanceBand = "normal",
                    postureEvent = "none",
                    upperBodyGeometry = body?.upperBody,
                    attentionState = "unknown",
                    drowsiness = "none",
                    state = FusionState.UNKNOWN,
                    postureConfidence = body?.confidence ?: 0f,
                    poseFps = latestPoseFps,
                    poseBackend = poseBackend,
                    earShoulderLeanDeg = body?.earShoulderLeanDeg,
                    noseShoulderDropRatio = body?.noseShoulderDropRatio,
                    shoulderWidthMeters = body?.shoulderWidthMeters,
                    poseQuality = body?.quality ?: "invalid",
                    poseDiagnostics = if (usingHeldPoseCandidates) {
                        framePoseDiagnostics
                    } else {
                        selectedBody?.diagnostics ?: framePoseDiagnostics
                    },
                    objects = personObjects,
                    objectDetectorAvailable = objectDetector != null,
                    primaryIdentityObservation = identityObservation,
                ),
            )
            return
        }

        val multiCandidatesPresent = faceCandidates.size > 1 ||
            poseCandidates.size > 1 ||
            personCount > 1
        val allowSecondCandidate = PrimaryCandidateSelector.shouldEvaluateSecondCandidate(
            multiCandidatesPresent = multiCandidatesPresent,
            effectiveFps = minOf(latestCameraFps, latestFaceFps),
            minFps = cfg.multiCandidateMinCameraFps,
        )
        val fallbackFace = chooseFaceByPosition(faceCandidates, activeProfile)
        val fallbackBody = chooseBodyByPosition(poseCandidates, activeProfile)
        var identityObservation: PrimaryIdentityObservation? = null
        val choice: CandidateFrameChoice = when {
            identityEnrollmentEnabled -> {
                val first = CandidateFrameChoice(
                    face = faceCandidates.firstOrNull(),
                    body = poseCandidates.firstOrNull(),
                )
                if (shouldInferIdentity) {
                    lastIdentityInferenceAtMs = tsMs
                    identityObservation = buildEnrollmentObservation(
                        tsMs = tsMs,
                        face = first.face,
                        body = first.body,
                        personCount = personCount,
                        objectsAtMs = objectsAtMs,
                    )
                }
                first
            }

            activeProfile != null && shouldInferIdentity -> {
                lastIdentityInferenceAtMs = tsMs
                evaluateAndSelectCandidates(
                    tsMs = tsMs,
                    faceCandidates = faceCandidates,
                    poseCandidates = poseCandidates,
                    profile = activeProfile,
                    allowSecondCandidate = allowSecondCandidate,
                    fallbackFace = fallbackFace,
                    fallbackBody = fallbackBody,
                )
            }

            activeProfile != null -> pairCandidates(fallbackFace, fallbackBody, faceCandidates, poseCandidates)
            else -> CandidateFrameChoice(faceCandidates.firstOrNull(), poseCandidates.firstOrNull())
        }

        val selectedFace = choice.face
        val selectedBody = choice.body
        val rawFacePresent = selectedFace != null
        val candidatePitch = selectedFace?.rawPitch ?: 0f
        val candidateYaw = selectedFace?.rawYaw ?: 0f
        val rawExpression = selectedFace?.expression ?: FaceFeatureMapper.EyeMouthSignals()
        val rawEyeGlareRatio = selectedFace?.eyeGlareRatio ?: 0f
        val rawScale = selectedFace?.scale ?: 0f
        val rawBox = selectedFace?.box
        val rawLum = selectedFace?.lum ?: currentLumStats(null)
        val rawBody = selectedBody?.value
        val rawBodyAnchor = selectedBody?.bodyAnchor
        val faceCenterX = selectedFace?.centerX
        val faceCenterY = selectedFace?.centerY
        val currentFaceIdentityMatch = recentCandidateMatch(
            candidateX = faceCenterX,
            candidateY = faceCenterY,
            candidateScale = rawScale.takeIf { it > 0f },
            lastCenter = lastSelectedFaceCenter,
            lastScale = lastSelectedFaceScale,
            lastMatch = lastSelectedFaceMatch,
            tsMs = tsMs,
        )
        val currentBodyIdentityMatch = recentCandidateMatch(
            candidateX = rawBodyAnchor?.centerX,
            candidateY = rawBodyAnchor?.centerY,
            candidateScale = rawBodyAnchor?.width,
            lastCenter = lastSelectedBodyCenter,
            lastScale = lastSelectedBodyScale,
            lastMatch = lastSelectedBodyMatch,
            tsMs = tsMs,
        )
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
            currentFaceMatch = currentFaceIdentityMatch,
            currentBodyMatch = currentBodyIdentityMatch,
            selectedFaceIndex = selectedFace?.index,
            selectedBodyIndex = selectedBody?.index,
        )
        val telemetry = identityAcceptance.telemetry.copy(
            faceId = selectedFace?.index?.plus(1),
            poseId = selectedBody?.index?.plus(1),
            pairing = choice.pairing,
        )
        val debugObjects = PersonBoxRoles.assign(
            freshObjects, telemetry,
            selectedFace?.nose(), selectedBody?.points.orEmpty(),
            faceCandidates.filter { it !== selectedFace }.mapNotNull { it.nose() },
        )
        val strongPrimaryEvidence = identityAcceptance.faceAccepted ||
            identityAcceptance.bodyAccepted
        val identityGrace = if (activeProfile == null) {
            null
        } else {
            PrimaryIdentityGracePolicy.update(
                tsMs = tsMs,
                strongEvidence = strongPrimaryEvidence,
                weakPersonEvidence = identityAcceptance.weakPersonMatched ||
                    identityAcceptance.bodyRescue,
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
        val upperBodyForwardValid = upperBodyLean?.forwardValid == true
        val upperBodyShoulderTiltValid = upperBodyLean?.shoulderTiltValid == true
        val directPostureEvent = postureDetector.update(
            tsMs,
            angles.pitchDeg,
            if (upperBodyForwardValid && upperBodyLean != null) upperBodyLean.forwardDeg else 0f,
            if (upperBodyShoulderTiltValid && upperBodyLean != null) {
                kotlin.math.abs(upperBodyLean.shoulderTiltDeg)
            } else {
                0f
            },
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
                upperBodyForwardValid = upperBodyForwardValid,
                upperBodyShoulderTiltValid = upperBodyShoulderTiltValid,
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
                poseDiagnostics = if (usingHeldPoseCandidates) {
                    framePoseDiagnostics
                } else {
                    selectedBody?.diagnostics ?: framePoseDiagnostics
                },
                objects = debugObjects,
                objectDetectorAvailable = objectDetector != null,
                phoneRiskEvidence = phoneRiskEvidence,
                hybridFeatures = hybridFeatures,
                trainingFeatures = trainingFeatures,
                primaryIdentityObservation = if (identityEnrollmentEnabled) {
                    identityObservation
                } else {
                    null
                },
                identityFilter = telemetry.copy(ignoredPeople = debugObjects.count {
                    it.role == com.focusdu.app.vision.protocol.PersonRole.BACKGROUND
                }),
            ),
        )
    }

    private data class IdentityAcceptance(
        val faceAccepted: Boolean,
        val bodyAccepted: Boolean,
        val weakPersonMatched: Boolean,
        val telemetry: IdentityFilterTelemetry,
        val bodyRescue: Boolean = false,
    )

    private fun buildFaceCandidates(result: FaceLandmarkerResult): List<RawFaceCandidate> {
        val matrices = result.facialTransformationMatrixes().orElse(emptyList())
        val blendshapes = result.faceBlendshapes().orElse(emptyList())
        return result.faceLandmarks()
            .take(cfg.maxFaceCandidates)
            .mapIndexedNotNull { index, landmarks ->
                if (landmarks.isEmpty()) return@mapIndexedNotNull null
                var pitch = 0f
                var yaw = 0f
                matrices.getOrNull(index)?.let { matrix ->
                    val angles = FaceFeatureMapper.eulerFromTransform(matrix)
                    pitch = angles.pitchDeg
                    yaw = angles.yawDeg
                }
                val expression = blendshapes.getOrNull(index)
                    ?.let(FaceFeatureMapper::eyeAndMouthFromBlendshapes)
                    ?: FaceFeatureMapper.EyeMouthSignals()
                val box = FaceFeatureMapper.faceBox(landmarks, lastFrameW, lastFrameH)
                val glare = lastGray?.let { gray ->
                    FaceFeatureMapper.eyeGlareRatio(landmarks, gray, lastFrameW, lastFrameH)
                } ?: 0f
                RawFaceCandidate(
                    index = index,
                    landmarks = landmarks,
                    rawPitch = pitch,
                    rawYaw = yaw,
                    expression = expression,
                    eyeGlareRatio = glare,
                    scale = FaceFeatureMapper.faceScale(landmarks, lastFrameW, lastFrameH),
                    box = box,
                    centerX = box?.let { (it.left + it.right) / (2f * lastFrameW.coerceAtLeast(1)) },
                    centerY = box?.let { (it.top + it.bottom) / (2f * lastFrameH.coerceAtLeast(1)) },
                    lum = currentLumStats(box),
                )
            }
    }

    private fun buildFaceTransform(
        candidate: RawFaceCandidate,
        bitmap: Bitmap?,
    ): SimilarityTransform? {
        if (bitmap == null) return null
        if (candidate.scale < cfg.identityFaceMinScale) return null
        if (abs(candidate.rawYaw) > cfg.identityFaceMaxAbsYawDeg) return null
        if (candidate.rawPitch !in cfg.identityFaceMinPitchDeg..cfg.identityFaceMaxPitchDeg) return null
        val points = candidate.landmarks.map { landmark ->
            Point2(landmark.x() * bitmap.width, landmark.y() * bitmap.height)
        }
        return FaceAlignment.transformFromPixels(points)
    }

    private fun buildEnrollmentObservation(
        tsMs: Long,
        face: RawFaceCandidate?,
        body: PoseCandidate?,
        personCount: Int,
        objectsAtMs: Long,
    ): PrimaryIdentityObservation {
        val bitmap = latestInputBitmap
        val faceTransform = face?.let { buildFaceTransform(it, bitmap) }
        val faceEmbedding = if (bitmap != null && faceTransform != null) {
            identityExtractor.extractFace(bitmap, faceTransform)
        } else {
            null
        }
        val bodyAnchor = body?.bodyAnchor
        val bodyEmbedding = if (bitmap != null && bodyAnchor != null) {
            identityExtractor.extractBody(bitmap, bodyAnchor)
        } else {
            null
        }
        return PrimaryIdentityObservation(
            tsMs = tsMs,
            faceCenterX = face?.centerX?.takeIf { faceEmbedding != null },
            faceCenterY = face?.centerY?.takeIf { faceEmbedding != null },
            faceScale = face?.scale?.takeIf { faceEmbedding != null },
            faceEmbedding = faceEmbedding,
            bodyAnchor = bodyAnchor?.takeIf { bodyEmbedding != null },
            bodyEmbedding = bodyEmbedding,
            personCount = personCount,
            objectsAtMs = objectsAtMs,
        ).also { latestIdentityObservation = it }
    }

    private fun effectiveProfile(source: PrimaryIdentityProfile?): PrimaryIdentityProfile? =
        synchronized(identityAdaptationLock) {
            if (source == null) {
                adaptiveSourceProfile = null
                adaptedProfile = null
                adaptiveBodyTemplate.reset(null)
                return null
            }
            if (adaptiveSourceProfile !== source) {
                adaptiveSourceProfile = source
                adaptedProfile = source
                adaptiveBodyTemplate.reset(source.bodyEmbedding)
            }
            adaptedProfile
        }

    private fun resetAdaptiveProfile() {
        synchronized(identityAdaptationLock) {
            adaptedProfile = adaptiveSourceProfile
            adaptiveBodyTemplate.reset(adaptiveSourceProfile?.bodyEmbedding)
        }
    }

    private fun clearAdaptiveProfile() {
        synchronized(identityAdaptationLock) {
            adaptiveSourceProfile = null
            adaptedProfile = null
            adaptiveBodyTemplate.reset(null)
        }
    }

    private fun RawFaceCandidate.nose(): Point2? = landmarks.getOrNull(1)?.let { Point2(it.x(), it.y()) }

    // FaceLandmarker and PoseLandmarker use independent, frame-local indices.
    // Recheck geometry even between embedding updates and in low-FPS mode.
    private fun pairCandidates(
        face: RawFaceCandidate?,
        bodyWhenFaceMissing: PoseCandidate?,
        faces: List<RawFaceCandidate>,
        poses: List<PoseCandidate>,
    ): CandidateFrameChoice {
        if (face == null) return CandidateFrameChoice(null, bodyWhenFaceMissing, PairStatus.NO_FACE)
        if (poses.isEmpty()) return CandidateFrameChoice(face, null, PairStatus.NO_POSE)
        val geometry = faces.mapNotNull { candidate ->
            val points = candidate.landmarks
            if (points.size <= 454) return@mapNotNull null
            fun point(i: Int) = Point2(points[i].x(), points[i].y())
            FacePosePairing.Face(
                candidate.index, point(1), point(234), point(454),
                points.maxOf { it.x() } - points.minOf { it.x() },
                points.maxOf { it.y() } - points.minOf { it.y() },
            )
        }
        if (geometry.size != faces.size) return CandidateFrameChoice(face, null, PairStatus.INSUFFICIENT)
        val result = FacePosePairing.select(face.index, geometry, poses.map { FacePosePairing.Pose(it.index, it.points) })
        return CandidateFrameChoice(face, poses.firstOrNull { it.index == result.poseIndex }, result.status)
    }

    private fun evaluateAndSelectCandidates(
        tsMs: Long,
        faceCandidates: List<RawFaceCandidate>,
        poseCandidates: List<PoseCandidate>,
        profile: PrimaryIdentityProfile,
        allowSecondCandidate: Boolean,
        fallbackFace: RawFaceCandidate?,
        fallbackBody: PoseCandidate?,
    ): CandidateFrameChoice {
        val bitmap = latestInputBitmap
        val identityLocked = identityStateMachine.currentState() == PrimaryIdentityStates.PRIMARY_LOCKED
        val orderedFaces = orderFaceCandidates(faceCandidates, profile)
        // 画面里只要出现多张脸，就评估最多两张：单张候选漏掉主用户时无法靠位置补救。
        val faceLimit = cfg.maxFaceCandidates
        latestFaceEvaluationTsMs = tsMs

        val evaluatedFaces = orderedFaces.take(faceLimit).mapNotNull { candidate ->
            evaluateFaceCandidate(candidate, profile, bitmap)
        }

        val trackedFaceIndex = PrimaryIdentityCandidatePolicy.trackedPrimaryIndex(
            locked = identityLocked,
            lockedCenter = lastPrimaryFaceCenter,
            candidates = evaluatedFaces.map { eval ->
                PrimaryIdentityCandidatePolicy.CandidateInfo(
                    index = eval.raw.index,
                    centerX = eval.raw.centerX,
                    centerY = eval.raw.centerY,
                    similarity = eval.similarity,
                )
            },
            maxDistance = cfg.identityLockCenterTolerance,
        )
        val faceEvals = evaluatedFaces.map { eval ->
            val tracked = eval.raw.index == trackedFaceIndex
            eval.copy(
                match = PrimaryIdentityGate.classifyFace(eval.similarity ?: -1f, tracked),
                isTrackedPrimary = tracked,
            )
        }
        latestFaceEvaluations = faceEvals
        val bestFaceIndex = PrimaryCandidateSelector.choose(
            faceEvals.map { eval ->
                PrimaryCandidateSelector.Candidate(
                    index = eval.raw.index,
                    match = eval.match,
                    similarity = eval.similarity,
                    anchorOk = eval.anchorOk,
                    continuity = eval.continuity,
                )
            },
        )?.index
        val selectedFaceEval = faceEvals.firstOrNull { it.raw.index == bestFaceIndex }
        val choice = pairCandidates(
            selectedFaceEval?.raw ?: fallbackFace,
            fallbackBody,
            faceCandidates,
            poseCandidates,
        )

        val bodyPool = if (choice.face == null) {
            orderBodyCandidates(poseCandidates, profile)
                .take(if (allowSecondCandidate || identityLocked) cfg.maxPoseCandidates else 1)
        } else {
            listOfNotNull(choice.body)
        }
        val evaluatedBodies = bodyPool.mapNotNull { candidate ->
            evaluateBodyCandidate(candidate, profile, bitmap)
        }
        val trackedBodyIndex = PrimaryIdentityCandidatePolicy.trackedPrimaryIndex(
            locked = identityLocked,
            lockedCenter = lastPrimaryBodyCenter,
            candidates = evaluatedBodies.map { eval ->
                val anchor = eval.raw.bodyAnchor
                PrimaryIdentityCandidatePolicy.CandidateInfo(
                    index = eval.raw.index,
                    centerX = anchor?.centerX,
                    centerY = anchor?.centerY,
                    similarity = eval.similarity,
                )
            },
            maxDistance = cfg.identityLockCenterTolerance,
        )
        val bodyEvals = evaluatedBodies.map { eval ->
            val tracked = eval.raw.index == trackedBodyIndex
            eval.copy(
                match = if (eval.similarity != null) {
                    PrimaryIdentityGate.classifyBody(eval.similarity, tracked)
                } else {
                    PrimaryIdentityGate.Match.UNCERTAIN
                },
                isTrackedPrimary = tracked,
            )
        }
        val bestBodyIndex = PrimaryCandidateSelector.choose(
            bodyEvals.map { eval ->
                PrimaryCandidateSelector.Candidate(
                    index = eval.raw.index,
                    match = eval.match,
                    similarity = eval.similarity,
                    anchorOk = eval.anchorOk,
                    continuity = eval.continuity,
                )
            },
        )?.index
        val selectedBodyEval = bodyEvals.firstOrNull { it.raw.index == bestBodyIndex }
        lastSelectedFaceMatch = selectedFaceEval?.match ?: PrimaryIdentityGate.Match.UNCERTAIN
        lastSelectedFaceCenter = selectedFaceEval?.raw?.let { candidate ->
            candidate.centerX?.let { x -> candidate.centerY?.let { y -> Point2(x, y) } }
        }
        lastSelectedFaceScale = selectedFaceEval?.raw?.scale
        lastSelectedBodyMatch = selectedBodyEval?.match ?: PrimaryIdentityGate.Match.UNCERTAIN
        lastSelectedBodyCenter = selectedBodyEval?.raw?.bodyAnchor?.let { anchor ->
            Point2(anchor.centerX, anchor.centerY)
        }
        lastSelectedBodyScale = selectedBodyEval?.raw?.bodyAnchor?.width

        if (selectedFaceEval != null) {
            if (candidateJumped(
                    selectedFaceEval.raw.centerX,
                    selectedFaceEval.raw.centerY,
                    lastFaceWindowCenter,
                )
            ) {
                identityFaceWindow.reset()
            }
            val confirmed = identityFaceWindow.add(
                selectedFaceEval.match,
                tsMs,
                wasLocked = selectedFaceEval.isTrackedPrimary,
            )
            lastFaceIdentityAtMs = tsMs
            lastFaceIdentityMatch = confirmed
            lastFaceIdentitySimilarity = selectedFaceEval.similarity
            if (confirmed == PrimaryIdentityGate.Match.MATCH) {
                lastFaceWindowCenter = selectedFaceEval.raw.centerX?.let { x ->
                    selectedFaceEval.raw.centerY?.let { y -> Point2(x, y) }
                }
            }
        }
        if (selectedBodyEval != null) {
            val anchor = selectedBodyEval.raw.bodyAnchor
            if (candidateJumped(anchor?.centerX, anchor?.centerY, lastBodyWindowCenter)) {
                identityBodyWindow.reset()
            }
            val confirmed = identityBodyWindow.add(
                selectedBodyEval.match,
                tsMs,
                wasLocked = selectedBodyEval.isTrackedPrimary,
            )
            lastBodyIdentityAtMs = tsMs
            lastBodyIdentityMatch = confirmed
            lastBodyIdentitySimilarity = selectedBodyEval.similarity
            if (confirmed == PrimaryIdentityGate.Match.MATCH) {
                anchor?.let { lastBodyWindowCenter = Point2(it.centerX, it.centerY) }
            }
        }
        latestSelectedBodyEvaluation = selectedBodyEval
        if (choice.pairing == PairStatus.MATCHED && selectedBodyEval?.match == PrimaryIdentityGate.Match.MATCH) {
            maybeAdaptBodyTemplate(selectedFaceEval, selectedBodyEval)
        }
        return choice.copy(body = selectedBodyEval?.raw ?: choice.body)
    }

    private fun evaluateFaceCandidate(
        candidate: RawFaceCandidate,
        profile: PrimaryIdentityProfile,
        bitmap: Bitmap?,
    ): FaceCandidateEvaluation? {
        val transform = buildFaceTransform(candidate, bitmap) ?: return null
        val embedding = bitmap?.let { identityExtractor.extractFace(it, transform) } ?: return null
        val similarity = PrimaryIdentityMath.cosineSimilarity(profile.faceEmbedding, embedding)
        val anchorOk = candidate.centerX != null &&
            candidate.centerY != null &&
            PrimaryIdentityGate.faceGeometryMatches(
                profile,
                candidate.centerX,
                candidate.centerY,
                candidate.scale,
                identityGateConfig,
            )
        return FaceCandidateEvaluation(
            raw = candidate,
            embedding = embedding,
            match = PrimaryIdentityGate.Match.UNCERTAIN,
            similarity = similarity,
            anchorOk = anchorOk,
            continuity = PrimaryCandidateSelector.continuityScore(
                candidate.centerX,
                candidate.centerY,
                lastPrimaryFaceCenter,
            ),
        )
    }

    private fun evaluateBodyCandidate(
        candidate: PoseCandidate,
        profile: PrimaryIdentityProfile,
        bitmap: Bitmap?,
    ): BodyCandidateEvaluation? {
        val anchor = candidate.bodyAnchor ?: return null
        val embedding = bitmap?.let { identityExtractor.extractBody(it, anchor) } ?: return null
        val similarity = profile.bodyEmbedding?.let { template ->
            PrimaryIdentityMath.cosineSimilarity(template, embedding)
        }
        val anchorOk = profile.bodyAnchor?.let { baselineAnchor ->
            PrimaryIdentityGate.bodyGeometryMatches(baselineAnchor, anchor, identityGateConfig)
        } == true
        return BodyCandidateEvaluation(
            raw = candidate,
            embedding = embedding,
            match = PrimaryIdentityGate.Match.UNCERTAIN,
            similarity = similarity,
            anchorOk = anchorOk,
            continuity = PrimaryCandidateSelector.continuityScore(
                anchor.centerX,
                anchor.centerY,
                lastPrimaryBodyCenter,
            ),
        )
    }

    private fun candidateJumped(
        centerX: Float?,
        centerY: Float?,
        previous: Point2?,
        maxDistance: Float = 0.18f,
    ): Boolean {
        if (centerX == null || centerY == null || previous == null) return false
        val distance = kotlin.math.hypot(
            (centerX - previous.x).toDouble(),
            (centerY - previous.y).toDouble(),
        ).toFloat()
        return distance > maxDistance
    }

    private fun maybeAdaptBodyTemplate(
        faceEval: FaceCandidateEvaluation?,
        bodyEval: BodyCandidateEvaluation?,
    ) {
        val bodyEmbedding = bodyEval?.embedding ?: return
        synchronized(identityAdaptationLock) {
            val profile = adaptedProfile ?: return
            val updated = adaptiveBodyTemplate.maybeUpdate(
                candidate = bodyEmbedding,
                faceConfirmed = identityFaceWindow.confirmed(),
                faceSimilarity = faceEval?.similarity,
                bodyConfirmed = identityBodyWindow.confirmed(),
                anchorNormal = bodyEval.anchorOk,
            )
            if (updated) {
                adaptedProfile = profile.copy(bodyEmbedding = adaptiveBodyTemplate.current())
            }
        }
    }

    private fun chooseFaceByPosition(
        candidates: List<RawFaceCandidate>,
        profile: PrimaryIdentityProfile?,
    ): RawFaceCandidate? = orderFaceCandidates(candidates, profile).firstOrNull()

    private fun recentCandidateMatch(
        candidateX: Float?,
        candidateY: Float?,
        candidateScale: Float?,
        lastCenter: Point2?,
        lastScale: Float?,
        lastMatch: PrimaryIdentityGate.Match,
        tsMs: Long,
    ): PrimaryIdentityGate.Match {
        if (candidateX == null || candidateY == null || lastCenter == null) {
            return PrimaryIdentityGate.Match.UNCERTAIN
        }
        if (lastIdentityInferenceAtMs < 0L ||
            tsMs - lastIdentityInferenceAtMs > cfg.identityIntervalMs * 2
        ) {
            return PrimaryIdentityGate.Match.UNCERTAIN
        }
        // X85：距离和尺度同时连续才算同一个人；站位前后变化（尺度明显不同）不能沿用主用户身份。
        if (candidateScale != null && lastScale != null && lastScale > 0f) {
            val ratio = candidateScale / lastScale
            if (ratio !in 0.72f..1.38f) return PrimaryIdentityGate.Match.MISMATCH
        }
        val distance = kotlin.math.hypot(
            (candidateX - lastCenter.x).toDouble(),
            (candidateY - lastCenter.y).toDouble(),
        ).toFloat()
        return if (distance <= 0.12f) lastMatch else PrimaryIdentityGate.Match.MISMATCH
    }

    private fun orderFaceCandidates(
        candidates: List<RawFaceCandidate>,
        profile: PrimaryIdentityProfile?,
    ): List<RawFaceCandidate> {
        if (candidates.size <= 1) return candidates
        val reference = lastPrimaryFaceCenter ?: profile?.let {
            Point2(it.faceCenterX, it.faceCenterY)
        }
        return candidates.sortedByDescending { candidate ->
            PrimaryCandidateSelector.continuityScore(
                candidate.centerX,
                candidate.centerY,
                reference,
                maxDistance = 0.60f,
            )
        }
    }

    private fun chooseBodyByPosition(
        candidates: List<PoseCandidate>,
        profile: PrimaryIdentityProfile?,
    ): PoseCandidate? = orderBodyCandidates(candidates, profile).firstOrNull()

    private fun orderBodyCandidates(
        candidates: List<PoseCandidate>,
        profile: PrimaryIdentityProfile?,
    ): List<PoseCandidate> {
        if (candidates.size <= 1) return candidates
        val reference = lastPrimaryBodyCenter ?: profile?.bodyAnchor?.let {
            Point2(it.centerX, it.centerY)
        }
        return candidates.sortedByDescending { candidate ->
            val anchor = candidate.bodyAnchor
            PrimaryCandidateSelector.continuityScore(
                anchor?.centerX,
                anchor?.centerY,
                reference,
                maxDistance = 0.60f,
            )
        }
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
        currentFaceMatch: PrimaryIdentityGate.Match,
        currentBodyMatch: PrimaryIdentityGate.Match,
        selectedFaceIndex: Int?,
        selectedBodyIndex: Int?,
    ): IdentityAcceptance {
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
        val bodyGeometryOk = rawBodyAnchor != null &&
            profile.bodyAnchor != null &&
            PrimaryIdentityGate.bodyGeometryMatches(
                profile.bodyAnchor,
                rawBodyAnchor,
                identityGateConfig,
            )
        val bodyCacheFresh = lastBodyIdentityAtMs >= 0L &&
            tsMs - lastBodyIdentityAtMs <= cfg.identityDecisionFreshMs
        val weakPersonMatched = personObjects.any { person ->
            PrimaryIdentityGate.personBoxMatches(profile, person, identityGateConfig)
        }
        // X83：模型不可用时退回几何+锚点，并明确标记，不静默放行全部候选
        if (!faceModelAvailable || !bodyModelAvailable) {
            val faceAccepted = rawFacePresent && faceGeometryOk
            val bodyAccepted = rawBodyPresent && bodyGeometryOk && faceAccepted
            val anchorStatus = PrimaryIdentityGate.anchorStatus(
                profile = profile,
                faceGeometryOk = faceGeometryOk,
                bodyGeometryOk = bodyGeometryOk,
                identityMatched = faceAccepted || bodyAccepted,
            )
            return IdentityAcceptance(
                faceAccepted = faceAccepted,
                bodyAccepted = bodyAccepted,
                weakPersonMatched = weakPersonMatched,
                telemetry = IdentityFilterTelemetry(
                    enabled = true,
                    faceAccepted = faceAccepted,
                    bodyAccepted = bodyAccepted,
                    anchorStatus = anchorStatus,
                    reason = "model_unavailable",
                    candidateCount = if (rawFacePresent) 1 else 0,
                    state = PrimaryIdentityStates.NO_EVIDENCE,
                ),
            )
        }
        val bodyAcceptedNow = rawBodyPresent && bodyCacheFresh &&
            lastBodyIdentityMatch == PrimaryIdentityGate.Match.MATCH &&
            currentBodyMatch != PrimaryIdentityGate.Match.MISMATCH
        val bodyEvaluation = latestSelectedBodyEvaluation
        // 本帧候选证据：人脸为主，身体只对选中候选生效
        val stateCandidates = buildList {
            latestFaceEvaluations.forEach { eval ->
                val bodyMatch = if (eval.raw.index == selectedBodyIndex) {
                    bodyEvaluation?.match ?: PrimaryIdentityGate.Match.UNCERTAIN
                } else {
                    PrimaryIdentityGate.Match.UNCERTAIN
                }
                val tier = PrimaryCandidateSelector.evidenceTier(
                    faceMatch = eval.match,
                    bodyMatch = bodyMatch,
                    faceModelAvailable = true,
                    bodyModelAvailable = true,
                    anchorOk = eval.anchorOk,
                )
                add(
                    PrimaryIdentityStateMachine.Candidate(
                        index = eval.raw.index,
                        tier = tier,
                        faceSimilarity = eval.similarity,
                        bodySimilarity = if (eval.raw.index == selectedBodyIndex) {
                            bodyEvaluation?.similarity
                        } else {
                            null
                        },
                        anchorOk = eval.anchorOk,
                        continuity = eval.continuity,
                        centerX = eval.raw.centerX,
                        centerY = eval.raw.centerY,
                    ),
                )
            }
            // 人脸短丢或被背景人脸占据时，把仍匹配主用户模板的上半身作为救援证据喂给锁定分支。
            val hasNearbyMatchedFace = latestFaceEvaluations.any { eval ->
                eval.match == PrimaryIdentityGate.Match.MATCH &&
                    centersClose(
                        eval.raw.centerX,
                        eval.raw.centerY,
                        lastPrimaryFaceCenter?.x,
                        lastPrimaryFaceCenter?.y,
                        cfg.identityLockCenterTolerance,
                    )
            }
            if (!hasNearbyMatchedFace && bodyEvaluation != null &&
                bodyEvaluation.match == PrimaryIdentityGate.Match.MATCH
            ) {
                add(
                    PrimaryIdentityStateMachine.Candidate(
                        index = bodyEvaluation.raw.index,
                        tier = IdentityEvidenceTier.BODY_RESCUE,
                        bodySimilarity = bodyEvaluation.similarity,
                        anchorOk = bodyEvaluation.anchorOk,
                        continuity = bodyEvaluation.continuity,
                        centerX = bodyEvaluation.raw.bodyAnchor?.centerX,
                        centerY = bodyEvaluation.raw.bodyAnchor?.centerY,
                    ),
                )
            }
        }
        val hasNewFaceEvaluation = latestFaceEvaluationTsMs == tsMs
        // X85：状态机只在新的身份推理帧投票，禁止同一份评估被几十个视频帧重复计数。
        val verdict = if (hasNewFaceEvaluation) {
            identityStateMachine.update(tsMs, stateCandidates).also { lastIdentityVerdict = it }
        } else {
            lastIdentityVerdict
                ?: identityStateMachine.update(tsMs, stateCandidates).also { lastIdentityVerdict = it }
        }
        if (verdict.state == PrimaryIdentityStates.PRIMARY_LOCKED &&
            verdict.evidenceTier != "body_rescue"
        ) {
            latestFaceEvaluations.firstOrNull { it.raw.index == verdict.primaryIndex }?.raw?.let { face ->
                face.centerX?.let { x ->
                    face.centerY?.let { y -> lastPrimaryFaceCenter = Point2(x, y) }
                }
                lastPrimaryFaceScale = face.scale
            }
            if (verdict.primaryIndex == selectedBodyIndex) {
                rawBodyAnchor?.let { lastPrimaryBodyCenter = Point2(it.centerX, it.centerY) }
            }
        }
        val selectedEval = latestFaceEvaluations.firstOrNull { eval ->
            eval.raw.index == selectedFaceIndex &&
                centersClose(eval.raw.centerX, eval.raw.centerY, faceCenterX, faceCenterY)
        }
        val selectedFaceMatch = selectedEval?.match ?: currentFaceMatch
        // 新推理帧用评估 index；非推理帧 FaceLandmarker 序号可能交换，只能按锁定中心认人。
        val indexMatch = hasNewFaceEvaluation && selectedEval != null &&
            verdict.primaryIndex == selectedFaceIndex
        val centerMatch = selectedFaceIndex != null &&
            centersClose(faceCenterX, faceCenterY, lastPrimaryFaceCenter?.x, lastPrimaryFaceCenter?.y) &&
            scalesClose(faceScale, lastPrimaryFaceScale)
        val bodyIndexMatch = verdict.primaryIndex != null &&
            selectedBodyIndex == verdict.primaryIndex &&
            (selectedFaceIndex == null || verdict.evidenceTier == "body_rescue")
        val selectedIsPrimary = verdict.state == PrimaryIdentityStates.PRIMARY_LOCKED &&
            (indexMatch || centerMatch || bodyIndexMatch)
        val faceAccepted = selectedIsPrimary && selectedFaceMatch == PrimaryIdentityGate.Match.MATCH
        val bodyRescue = selectedIsPrimary && selectedFaceMatch != PrimaryIdentityGate.Match.MATCH &&
            bodyAcceptedNow
        val bodyAccepted = selectedIsPrimary && bodyAcceptedNow
        val anchorStatus = PrimaryIdentityGate.anchorStatus(
            profile = profile,
            faceGeometryOk = faceGeometryOk,
            bodyGeometryOk = bodyGeometryOk,
            identityMatched = faceAccepted || bodyAccepted || bodyRescue,
        )
        val reason = when {
            verdict.state == PrimaryIdentityStates.PRIMARY_LOCKED -> verdict.reason
            verdict.state == PrimaryIdentityStates.PENDING -> "ambiguous_multi"
            bodyRescue -> "body_rescue"
            weakPersonMatched || rawFacePresent -> "background_face"
            else -> "no_primary"
        }
        return IdentityAcceptance(
            faceAccepted = faceAccepted,
            bodyAccepted = bodyAccepted,
            weakPersonMatched = weakPersonMatched,
            bodyRescue = bodyRescue,
            telemetry = IdentityFilterTelemetry(
                enabled = true,
                faceAccepted = faceAccepted,
                bodyAccepted = bodyAccepted,
                faceSimilarity = lastFaceIdentitySimilarity.takeIf { faceCacheFresh && rawFacePresent },
                bodySimilarity = lastBodyIdentitySimilarity.takeIf { bodyCacheFresh && rawBodyPresent },
                anchorStatus = anchorStatus,
                reason = reason,
                candidateCount = verdict.candidateCount,
                runnerUpSimilarity = verdict.runnerUpSimilarity,
                margin = verdict.margin,
                evidenceTier = verdict.evidenceTier,
                state = verdict.state,
            ),
        )
    }

    private fun centersClose(
        x1: Float?,
        y1: Float?,
        x2: Float?,
        y2: Float?,
        maxDistance: Float = 0.15f,
    ): Boolean {
        if (x1 == null || y1 == null || x2 == null || y2 == null) return false
        val distance = kotlin.math.hypot(
            (x1 - x2).toDouble(),
            (y1 - y2).toDouble(),
        ).toFloat()
        return distance <= maxDistance
    }

    private fun scalesClose(current: Float?, reference: Float?, maxRatio: Float = 1.35f): Boolean {
        if (current == null || reference == null || reference <= 0f) return true
        val ratio = current / reference
        return ratio in (1f / maxRatio)..maxRatio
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
        identityFaceWindow.reset()
        identityBodyWindow.reset()
        identityStateMachine.reset()
        latestFaceEvaluations = emptyList()
        latestFaceEvaluationTsMs = -1L
        latestSelectedBodyEvaluation = null
        lastIdentityVerdict = null
        lastPrimaryFaceCenter = null
        lastPrimaryFaceScale = null
        lastPrimaryBodyCenter = null
        lastFaceWindowCenter = null
        lastBodyWindowCenter = null
        lastSelectedFaceMatch = PrimaryIdentityGate.Match.UNCERTAIN
        lastSelectedBodyMatch = PrimaryIdentityGate.Match.UNCERTAIN
        lastSelectedFaceCenter = null
        lastSelectedFaceScale = null
        lastSelectedBodyCenter = null
        lastSelectedBodyScale = null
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
        const val POSE_INTERVAL_MS = 250L
        const val OBJECT_FRESH_MS = 1_000L
        const val TAG = "FocusDuVision"
    }
}
