package com.mikucut.editor.ai

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.Closeable
import java.nio.FloatBuffer

/**
 * Offline LaMa inpainting adapter.
 *
 * Model contract: image float32 [1,3,512,512] RGB in 0..1;
 * mask float32 [1,1,512,512], 1 = erase and 0 = preserve;
 * output float32 [1,3,512,512] RGB in 0..255.
 *
 * The model file is deliberately kept outside the APK source tree because the
 * upstream weights are a large separate asset. Install the verified model at
 * filesDir/models/lama_fp32.onnx before constructing this class.
 */
class LaMaInpaintingEngine(modelPath: String) : Closeable {
    companion object {
        const val MODEL_FILE = "lama_fp32.onnx"
        private const val SIDE = 512
        private const val IMAGE_INPUT = "image"
        private const val MASK_INPUT = "mask"
        private const val OUTPUT = "output"
    }

    private val environment = OrtEnvironment.getEnvironment()
    private val session: OrtSession
    private val sessionOptions: OrtSession.SessionOptions

    init {
        sessionOptions = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(2)
            setInterOpNumThreads(1)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.BASIC_OPT)
        }
        session = environment.createSession(modelPath, sessionOptions)
        require(session.inputNames.contains(IMAGE_INPUT)) { "LaMa model is missing '$IMAGE_INPUT' input" }
        require(session.inputNames.contains(MASK_INPUT)) { "LaMa model is missing '$MASK_INPUT' input" }
        require(session.outputNames.contains(OUTPUT)) { "LaMa model is missing '$OUTPUT' output" }
    }

    /**
     * Runs inpainting on a still frame. The mask must be a same-sized ARGB bitmap;
     * any non-transparent, non-black pixel is treated as part of the removal area.
     * Returns a new bitmap and never mutates the caller's bitmaps.
     */
    fun inpaint(source: Bitmap, removalMask: Bitmap): Bitmap {
        require(source.width > 0 && source.height > 0)
        require(removalMask.width == source.width && removalMask.height == source.height) {
            "Mask dimensions must match the source frame"
        }

        // Letterbox instead of stretching: preserve the source aspect ratio.
        val scale = minOf(SIDE.toFloat() / source.width, SIDE.toFloat() / source.height)
        val scaledWidth = (source.width * scale).toInt().coerceIn(1, SIDE)
        val scaledHeight = (source.height * scale).toInt().coerceIn(1, SIDE)
        val offsetX = (SIDE - scaledWidth) / 2
        val offsetY = (SIDE - scaledHeight) / 2
        val scaledImage = Bitmap.createBitmap(scaledWidth, scaledHeight, Bitmap.Config.ARGB_8888)
        Canvas(scaledImage).drawBitmap(source, null, android.graphics.Rect(0, 0, scaledWidth, scaledHeight), Paint(Paint.FILTER_BITMAP_FLAG))
        val scaledMask = Bitmap.createBitmap(scaledWidth, scaledHeight, Bitmap.Config.ARGB_8888)
        Canvas(scaledMask).drawBitmap(removalMask, null, android.graphics.Rect(0, 0, scaledWidth, scaledHeight), Paint(Paint.FILTER_BITMAP_FLAG))
        val modelImage = Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888)
        val modelMask = Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888)
        try {
            Canvas(modelImage).apply {
                drawColor(android.graphics.Color.BLACK)
                drawBitmap(scaledImage, offsetX.toFloat(), offsetY.toFloat(), Paint(Paint.FILTER_BITMAP_FLAG))
            }
            Canvas(modelMask).apply {
                drawColor(android.graphics.Color.BLACK)
                drawBitmap(scaledMask, offsetX.toFloat(), offsetY.toFloat(), Paint(Paint.FILTER_BITMAP_FLAG))
            }
            val imagePixels = IntArray(SIDE * SIDE)
            val maskPixels = IntArray(SIDE * SIDE)
            modelImage.getPixels(imagePixels, 0, SIDE, 0, 0, SIDE, SIDE)
            modelMask.getPixels(maskPixels, 0, SIDE, 0, 0, SIDE, SIDE)

            val imageData = FloatArray(3 * SIDE * SIDE)
            val maskData = FloatArray(SIDE * SIDE)
            val plane = SIDE * SIDE
            for (i in imagePixels.indices) {
                val pixel = imagePixels[i]
                imageData[i] = ((pixel shr 16) and 0xff) / 255f
                imageData[plane + i] = ((pixel shr 8) and 0xff) / 255f
                imageData[2 * plane + i] = (pixel and 0xff) / 255f
                val m = maskPixels[i]
                val alpha = (m ushr 24) and 0xff
                val brightness = (((m shr 16) and 0xff) + ((m shr 8) and 0xff) + (m and 0xff)) / 3
                maskData[i] = if (alpha > 0 && brightness > 16) 1f else 0f
            }

            val imageTensor = OnnxTensor.createTensor(
                environment, FloatBuffer.wrap(imageData), longArrayOf(1, 3, SIDE.toLong(), SIDE.toLong())
            )
            val maskTensor = OnnxTensor.createTensor(
                environment, FloatBuffer.wrap(maskData), longArrayOf(1, 1, SIDE.toLong(), SIDE.toLong())
            )
            try {
                session.run(mapOf(IMAGE_INPUT to imageTensor, MASK_INPUT to maskTensor)).use { result ->
                    val output = result.get(OUTPUT).orElseThrow { IllegalStateException("LaMa returned no output") }
                    val values = output.value as? Array<*> ?: error("Unexpected LaMa output tensor")
                    val batch = values[0] as Array<*>
                    require(batch.size == 3) { "Expected three RGB output channels" }
                    val red = batch[0] as Array<*>
                    val green = batch[1] as Array<*>
                    val blue = batch[2] as Array<*>
                    val modelOut = IntArray(plane)
                    for (y in 0 until SIDE) {
                        val rRow = red[y] as FloatArray
                        val gRow = green[y] as FloatArray
                        val bRow = blue[y] as FloatArray
                        for (x in 0 until SIDE) {
                            val i = y * SIDE + x
                            val r = rRow[x].toInt().coerceIn(0, 255)
                            val g = gRow[x].toInt().coerceIn(0, 255)
                            val b = bRow[x].toInt().coerceIn(0, 255)
                            modelOut[i] = (0xff shl 24) or (r shl 16) or (g shl 8) or b
                        }
                    }
                    val modelOutputBitmap = Bitmap.createBitmap(modelOut, SIDE, SIDE, Bitmap.Config.ARGB_8888)
                    val cropped = Bitmap.createBitmap(modelOutputBitmap, offsetX, offsetY, scaledWidth, scaledHeight)
                    val fullRepair = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
                    Canvas(fullRepair).drawBitmap(cropped, null, android.graphics.Rect(0, 0, source.width, source.height), Paint(Paint.FILTER_BITMAP_FLAG))
                    // Composite row-by-row to avoid allocating three full 4K pixel arrays on older tablets.
                    val finalBitmap = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
                    val originalRow = IntArray(source.width)
                    val repairRow = IntArray(source.width)
                    val maskRow = IntArray(source.width)
                    for (y in 0 until source.height) {
                        source.getPixels(originalRow, 0, source.width, 0, y, source.width, 1)
                        fullRepair.getPixels(repairRow, 0, source.width, 0, y, source.width, 1)
                        removalMask.getPixels(maskRow, 0, source.width, 0, y, source.width, 1)
                        for (x in 0 until source.width) {
                            val m = maskRow[x]
                            val alpha = (m ushr 24) and 0xff
                            val strength = (((m shr 16) and 0xff) + ((m shr 8) and 0xff) + (m and 0xff)) / 3
                            val a = (alpha * strength / 255).coerceIn(0, 255)
                            if (a == 0) continue
                            val src = originalRow[x]
                            val dst = repairRow[x]
                            val inv = 255 - a
                            val r = ((((src shr 16) and 0xff) * inv) + (((dst shr 16) and 0xff) * a)) / 255
                            val g = ((((src shr 8) and 0xff) * inv) + (((dst shr 8) and 0xff) * a)) / 255
                            val b = (((src and 0xff) * inv) + ((dst and 0xff) * a)) / 255
                            originalRow[x] = (0xff shl 24) or (r shl 16) or (g shl 8) or b
                        }
                        finalBitmap.setPixels(originalRow, 0, source.width, 0, y, source.width, 1)
                    }
                    modelOutputBitmap.recycle()
                    cropped.recycle()
                    fullRepair.recycle()
                    return finalBitmap
                }
            } finally {
                imageTensor.close()
                maskTensor.close()
            }
        } finally {
            scaledImage.recycle()
            scaledMask.recycle()
            modelImage.recycle()
            modelMask.recycle()
        }
    }

    override fun close() {
        session.close()
        sessionOptions.close()
    }
}
