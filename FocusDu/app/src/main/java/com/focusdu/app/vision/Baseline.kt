package com.focusdu.app.vision

import androidx.room.withTransaction
import com.focusdu.app.data.db.AppDatabase
import com.focusdu.app.data.db.BaselineEntity
import com.focusdu.app.vision.algo.UpperBodyLeanAnalyzer
import com.focusdu.app.vision.identity.PrimaryIdentityCodec
import com.focusdu.app.vision.identity.PrimaryIdentityProfile

/**
 * X82 第二校准点：平时读书、写字时的头部和上身姿势（相机坐标，与 [PersonalBaseline.pitchDeg] 同一参考系）。
 * 录了它，低头/前倾/肩线判定线才以读写姿势为下界再留余量；没录则沿用单点校准的固定阈值。
 */
data class StudyPosture(
    val pitchDeg: Float,
    val yawDeg: Float,
    val forwardDeg: Float?,      // 读写姿势下的上身前倾角（相对第一零点）；肩膀不可见时为 null
    val shoulderTiltDeg: Float?, // 读写姿势下的肩线倾角（带符号）；肩膀不可见时为 null
    val sampleCount: Int,
)

/** 个人基线（T1-04 算法侧字段，R1 存储侧对齐） */
data class PersonalBaseline(
    val faceScale: Float,
    val pitchDeg: Float,
    val yawDeg: Float,
    val forwardDeg: Float,
    val shoulderTiltDeg: Float,
    val lumFace: Float,
    val lumBackground: Float,
    val confidence: Float,
    val sampleCount: Int,
    val createdAtWall: Long,
    val sceneTag: String,             // X71：复用原列保存机位模式（front/left/right）
    val upperBodyLean: UpperBodyLeanAnalyzer.Baseline? = null,
    val primaryIdentity: PrimaryIdentityProfile? = null,
    val studyPosture: StudyPosture? = null,
)

/**
 * 基线读写入口。P03 在显示校准成功前提交基线和身份模板，
 * 距离/姿态判定时 current() 取用；无基线时上层应引导重新校准。
 */
class BaselineStore(private val db: AppDatabase) {

    suspend fun current(): PersonalBaseline? =
        db.baselineDao().load()?.toModel()

    suspend fun saveCalibration(b: PersonalBaseline): PersonalBaseline = db.withTransaction {
        requireNotNull(b.primaryIdentity)
        val entity = b.toEntity()
        val dao = db.baselineDao()
        dao.upsert(entity)
        val stored = checkNotNull(dao.load())
        // 比对实际写入的 JSON，避免 FloatArray 按引用比较；解码失败也必须回滚。
        check(stored.createdAtWall == entity.createdAtWall && stored.primaryIdentityJson == entity.primaryIdentityJson)
        stored.toModel().also { checkNotNull(it.primaryIdentity) }
    }

    suspend fun saveDemoIfEmpty(b: PersonalBaseline): Boolean = db.withTransaction {
        val dao = db.baselineDao()
        if (dao.load() != null) return@withTransaction false
        dao.upsert(b.toEntity())
        true
    }

    private fun BaselineEntity.toModel() = PersonalBaseline(
        faceScale, pitchDeg, yawDeg, forwardDeg, shoulderTiltDeg,
        lumFace, lumBackground, confidence, sampleCount, createdAtWall, sceneTag,
        upperBodyLean = if (
            bodyUpX != null && bodyUpY != null && bodyUpZ != null &&
            bodySideX != null && bodySideY != null && bodySideZ != null &&
            bodyForwardX != null && bodyForwardY != null && bodyForwardZ != null &&
            bodyShoulderWidthMeters != null
        ) {
            UpperBodyLeanAnalyzer.Baseline(
                upX = bodyUpX,
                upY = bodyUpY,
                upZ = bodyUpZ,
                sideX = bodySideX,
                sideY = bodySideY,
                sideZ = bodySideZ,
                forwardX = bodyForwardX,
                forwardY = bodyForwardY,
                forwardZ = bodyForwardZ,
                shoulderWidthMeters = bodyShoulderWidthMeters,
                shoulderTiltDeg = bodyShoulderTiltDeg ?: 0f,
            )
        } else {
            null
        },
        primaryIdentity = PrimaryIdentityCodec.decode(primaryIdentityJson),
        studyPosture = if (studyPitchDeg != null && studyYawDeg != null) {
            StudyPosture(
                pitchDeg = studyPitchDeg,
                yawDeg = studyYawDeg,
                forwardDeg = studyForwardDeg,
                shoulderTiltDeg = studyShoulderTiltDeg,
                sampleCount = studySampleCount ?: 0,
            )
        } else {
            null
        },
    )

    private fun PersonalBaseline.toEntity() = BaselineEntity(
        faceScale = faceScale, pitchDeg = pitchDeg, yawDeg = yawDeg,
        forwardDeg = forwardDeg, shoulderTiltDeg = shoulderTiltDeg,
        lumFace = lumFace, lumBackground = lumBackground,
        confidence = confidence, sampleCount = sampleCount,
        createdAtWall = createdAtWall, sceneTag = sceneTag,
        bodyUpX = upperBodyLean?.upX,
        bodyUpY = upperBodyLean?.upY,
        bodyUpZ = upperBodyLean?.upZ,
        bodySideX = upperBodyLean?.sideX,
        bodySideY = upperBodyLean?.sideY,
        bodySideZ = upperBodyLean?.sideZ,
        bodyForwardX = upperBodyLean?.forwardX,
        bodyForwardY = upperBodyLean?.forwardY,
        bodyForwardZ = upperBodyLean?.forwardZ,
        bodyShoulderWidthMeters = upperBodyLean?.shoulderWidthMeters,
        bodyShoulderTiltDeg = upperBodyLean?.shoulderTiltDeg,
        primaryIdentityJson = primaryIdentity?.let(PrimaryIdentityCodec::encode),
        studyPitchDeg = studyPosture?.pitchDeg,
        studyYawDeg = studyPosture?.yawDeg,
        studyForwardDeg = studyPosture?.forwardDeg,
        studyShoulderTiltDeg = studyPosture?.shoulderTiltDeg,
        studySampleCount = studyPosture?.sampleCount,
    )
}
