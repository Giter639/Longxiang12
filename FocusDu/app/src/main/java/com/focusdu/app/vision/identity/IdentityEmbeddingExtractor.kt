package com.focusdu.app.vision.identity

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.util.Log
import org.tensorflow.lite.Interpreter
import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.floor

/** X63：在本机提取 MobileFaceNet 人脸身份向量和 OSNet 上半身外观向量。 */
class IdentityEmbeddingExtractor(context: Context) : Closeable {
    data class Embeddings(
        val face: FloatArray?,
        val body: FloatArray?,
    )

    private val appContext = context.applicationContext
    private val lock = Any()
    private val runtime: Runtime? by lazy { loadRuntime() }

    val available: Boolean get() = runtime != null
    val faceAvailable: Boolean get() = runtime?.face != null
    val bodyAvailable: Boolean get() = runtime?.body != null

    private var faceBitmap: Bitmap? = null
    private var faceCanvas: Canvas? = null
    private var bodyBitmap: Bitmap? = null
    private var bodyCanvas: Canvas? = null
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val pixels = IntArray(FaceAlignment.OUTPUT_SIZE * FaceAlignment.OUTPUT_SIZE)
    private val bodyPixels = IntArray(BODY_WIDTH * BODY_HEIGHT)
    private val faceInput by lazy {
        ByteBuffer.allocateDirect(
            FaceAlignment.OUTPUT_SIZE * FaceAlignment.OUTPUT_SIZE * 3 * Float.SIZE_BYTES,
        ).order(ByteOrder.nativeOrder())
    }
    private val bodyInput by lazy {
        ByteBuffer.allocateDirect(BODY_WIDTH * BODY_HEIGHT * 3 * Float.SIZE_BYTES)
            .order(ByteOrder.nativeOrder())
    }

    fun extract(
        source: Bitmap,
        faceTransform: SimilarityTransform?,
        bodyAnchor: BodyAnchor?,
    ): Embeddings = synchronized(lock) {
        val active = runtime ?: return Embeddings(null, null)
        Embeddings(
            face = faceTransform?.let { transform ->
                active.face?.let { runFace(source, it, transform) }
            },
            body = bodyAnchor?.let { anchor ->
                active.body?.let { runBody(source, it, anchor) }
            },
        )
    }

    fun extractFace(
        source: Bitmap,
        faceTransform: SimilarityTransform,
    ): FloatArray? = synchronized(lock) {
        runtime?.face?.let { runFace(source, it, faceTransform) }
    }

    fun extractBody(
        source: Bitmap,
        bodyAnchor: BodyAnchor,
    ): FloatArray? = synchronized(lock) {
        runtime?.body?.let { runBody(source, it, bodyAnchor) }
    }

    override fun close() {
        synchronized(lock) {
            runtime?.face?.close()
            runtime?.body?.close()
            faceBitmap?.recycle()
            bodyBitmap?.recycle()
            faceBitmap = null
            bodyBitmap = null
            faceCanvas = null
            bodyCanvas = null
        }
    }

    private fun runFace(source: Bitmap, interpreter: Interpreter, transform: SimilarityTransform): FloatArray? {
        val bitmap = faceBitmap ?: Bitmap.createBitmap(
            FaceAlignment.OUTPUT_SIZE,
            FaceAlignment.OUTPUT_SIZE,
            Bitmap.Config.ARGB_8888,
        ).also { faceBitmap = it }
        val canvas = faceCanvas ?: Canvas(bitmap).also { faceCanvas = it }
        canvas.drawColor(Color.BLACK)
        val matrix = Matrix().apply {
            setValues(
                floatArrayOf(
                    transform.a, -transform.b, transform.tx,
                    transform.b, transform.a, transform.ty,
                    0f, 0f, 1f,
                ),
            )
        }
        canvas.drawBitmap(source, matrix, paint)
        bitmap.getPixels(pixels, 0, FaceAlignment.OUTPUT_SIZE, 0, 0, FaceAlignment.OUTPUT_SIZE, FaceAlignment.OUTPUT_SIZE)

        val input = faceInput.apply { clear() }
        val floats = input.asFloatBuffer()
        for (channel in 0..2) {
            for (pixel in pixels) {
                val value = when (channel) {
                    0 -> (pixel shr 16) and 0xFF
                    1 -> (pixel shr 8) and 0xFF
                    else -> pixel and 0xFF
                }
                floats.put(value / 255f)
            }
        }
        input.rewind()
        val secondInput = input.duplicate()
        val output = Array(2) { FloatArray(PrimaryIdentityMath.FACE_DIM) }
        return runCatching {
            interpreter.runForMultipleInputsOutputs(
                arrayOf(input, secondInput),
                mapOf(0 to output),
            )
            PrimaryIdentityMath.l2Normalize(output[0])
        }.onFailure { Log.w(TAG, "MobileFaceNet inference failed", it) }.getOrNull()
    }

    private fun runBody(source: Bitmap, interpreter: Interpreter, anchor: BodyAnchor): FloatArray? {
        val bitmap = bodyBitmap ?: Bitmap.createBitmap(BODY_WIDTH, BODY_HEIGHT, Bitmap.Config.ARGB_8888)
            .also { bodyBitmap = it }
        val canvas = bodyCanvas ?: Canvas(bitmap).also { bodyCanvas = it }
        val sourceWidth = source.width
        val sourceHeight = source.height
        val left = floor((anchor.centerX - anchor.width / 2f) * sourceWidth).toInt()
            .coerceIn(0, (sourceWidth - 1).coerceAtLeast(0))
        val top = floor((anchor.centerY - anchor.height / 2f) * sourceHeight).toInt()
            .coerceIn(0, (sourceHeight - 1).coerceAtLeast(0))
        val right = ((anchor.centerX + anchor.width / 2f) * sourceWidth).toInt()
            .coerceIn(left + 1, sourceWidth)
        val bottom = ((anchor.centerY + anchor.height / 2f) * sourceHeight).toInt()
            .coerceIn(top + 1, sourceHeight)
        canvas.drawColor(Color.BLACK)
        canvas.drawBitmap(source, Rect(left, top, right, bottom), Rect(0, 0, BODY_WIDTH, BODY_HEIGHT), paint)
        bitmap.getPixels(
            bodyPixels,
            0,
            BODY_WIDTH,
            0,
            0,
            BODY_WIDTH,
            BODY_HEIGHT,
        )
        val input = bodyInput.apply { clear() }
        val floats = input.asFloatBuffer()
        for (pixel in bodyPixels) {
            floats.put(((pixel shr 16) and 0xFF) / 255f)
            floats.put(((pixel shr 8) and 0xFF) / 255f)
            floats.put((pixel and 0xFF) / 255f)
        }
        input.rewind()
        val output = Array(1) { FloatArray(PrimaryIdentityMath.BODY_DIM) }
        return runCatching {
            interpreter.run(input, output)
            PrimaryIdentityMath.l2Normalize(output[0])
        }.onFailure { Log.w(TAG, "OSNet inference failed", it) }.getOrNull()
    }

    private fun loadRuntime(): Runtime? {
        val face = loadInterpreter(FACE_MODEL_ASSET)
        val body = loadInterpreter(BODY_MODEL_ASSET)
        if (face == null && body == null) return null
        return Runtime(face, body)
    }

    private fun loadInterpreter(assetPath: String): Interpreter? = runCatching {
        val bytes = appContext.assets.open(assetPath).use { it.readBytes() }
        val buffer = ByteBuffer.allocateDirect(bytes.size)
            .order(ByteOrder.nativeOrder())
            .put(bytes)
            .apply { rewind() }
        Interpreter(
            buffer,
            Interpreter.Options()
                .setNumThreads(2)
                .setUseXNNPACK(true),
        )
    }.onFailure { Log.w(TAG, "Identity model load failed: $assetPath", it) }.getOrNull()

    private data class Runtime(
        val face: Interpreter?,
        val body: Interpreter?,
    )

    private companion object {
        const val TAG = "PrimaryIdentity"
        const val FACE_MODEL_ASSET = "mobilefacenet_face_recognizer.tflite"
        const val BODY_MODEL_ASSET = "osnet_person_reid.tflite"
        const val BODY_WIDTH = 128
        const val BODY_HEIGHT = 256
    }
}
