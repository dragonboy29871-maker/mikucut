package com.mikucut.editor

import android.content.ContentValues
import android.content.Intent
import android.graphics.Color
import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.effect.GaussianBlur
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions
import android.media.MediaMetadataRetriever
import com.mikucut.editor.ai.AiModelStore
import com.mikucut.editor.ai.LaMaInpaintingEngine
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.Executors
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Point
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import org.opencv.photo.Photo

@UnstableApi
class MainActivity : AppCompatActivity() {
    private val bg = Color.rgb(11, 11, 18)
    private val panel = Color.rgb(25, 25, 37)
    private val purple = Color.rgb(167, 139, 250)
    private val white = Color.rgb(245, 245, 250)
    private val muted = Color.rgb(160, 160, 180)

    private var selectedVideo: Uri? = null
    private var player: ExoPlayer? = null
    private var transformer: Transformer? = null
    private lateinit var playerView: PlayerView
    private lateinit var fileLabel: TextView
    private lateinit var exportButton: Button
    private lateinit var progress: ProgressBar
    private lateinit var status: TextView
    private lateinit var qualitySpinner: Spinner
    private lateinit var blurSpinner: Spinner
    private lateinit var aiPrompt: EditText
    private lateinit var aiResult: TextView
    private lateinit var aiRemoveButton: Button
    private val aiExecutor = Executors.newSingleThreadExecutor()
    private var lastDetectedFrame: Bitmap? = null
    private var lastDetectedBox: Rect? = null
    private var openCvReady = false
    private val modelStore by lazy { AiModelStore(this) }
    private val categorySynonyms = mapOf(
        "home good" to listOf("chair", "table", "sofa", "couch", "lamp", "bed", "desk", "furniture", "cup", "mug", "bottle", "vase", "clock", "tv", "television", "monitor", "laptop", "phone", "pillow", "object", "thing"),
        "fashion good" to listOf("shirt", "shoe", "shoes", "bag", "hat", "jacket", "clothes", "clothing", "dress", "glasses", "watch", "backpack", "person", "object", "thing"),
        "food" to listOf("food", "pizza", "burger", "apple", "banana", "cake", "fruit", "drink", "object", "thing"),
        "plant" to listOf("plant", "tree", "flower", "grass", "bush"),
        "place" to listOf("building", "house", "landmark", "place")
    )

    private val pickModel = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            aiResult.text = "Verifying and installing the LaMa model (this can take a minute)…"
            aiExecutor.execute {
                val error = try {
                    contentResolver.openInputStream(uri)?.use { modelStore.installLama(it) } ?: "Could not open the selected file."
                } catch (e: Exception) { "Model install failed: ${e.localizedMessage}" }
                runOnUiThread {
                    aiResult.text = error ?: "LaMa model installed and verified. Frame cleanup will now use it."
                }
            }
        }
    }

    private val pickVideo = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            selectedVideo = uri
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            fileLabel.text = "Video ready · ${uri.lastPathSegment ?: "Selected clip"}"
            loadPreview(uri)
            exportButton.isEnabled = true
            status.text = "Ready to edit. Choose an export resolution when you're finished."
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        openCvReady = try { OpenCVLoader.initLocal() } catch (_: Throwable) { false }
        buildInterface()
    }

    private fun buildInterface() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
            setPadding(dp(18), dp(14), dp(18), dp(18))
        }
        val scroll = ScrollView(this).apply { isFillViewport = true }
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(content)

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val brand = TextView(this).apply {
            text = "MikuCut"
            textSize = 27f
            setTextColor(white)
            typeface = android.graphics.Typeface.create("sans-serif-black", android.graphics.Typeface.BOLD)
        }
        val beta = TextView(this).apply {
            text = "  BETA"
            textSize = 10f
            setTextColor(purple)
            setPadding(dp(8), dp(5), dp(8), dp(5))
            setBackgroundColor(Color.rgb(42, 31, 65))
        }
        header.addView(brand)
        header.addView(beta)
        content.addView(header)
        content.addView(label("Your video studio, without limits", muted, 13f).apply { setPadding(0, dp(3), 0, dp(16)) })

        val importButton = button("＋   Import video", purple, Color.BLACK)
        importButton.setOnClickListener { pickVideo.launch(arrayOf("video/*")) }
        content.addView(importButton)

        fileLabel = label("No video selected yet", muted, 12f).apply { setPadding(dp(2), dp(10), 0, dp(10)) }
        content.addView(fileLabel)

        playerView = PlayerView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(220))
            setBackgroundColor(Color.BLACK)
            useController = true
        }
        content.addView(playerView)

        content.addView(sectionTitle("EDITING WORKSPACE"))
        val timelineCard = card()
        val timelineText = label("TIMELINE", white, 12f)
        timelineCard.addView(timelineText)
        val tracks = listOf("VIDEO 1", "AUDIO 1", "TEXT / OVERLAYS")
        tracks.forEachIndexed { index, name ->
            val track = TextView(this).apply {
                text = "$name     ${if (index == 0) "━━━━━━━━━━━━━━" else "＋ Add track"}"
                textSize = 11f
                setTextColor(if (index == 0) purple else muted)
                setPadding(dp(10), dp(12), dp(10), dp(12))
                setBackgroundColor(if (index == 0) Color.rgb(43, 34, 65) else Color.rgb(31, 31, 44))
            }
            val params = LinearLayout.LayoutParams(-1, -2)
            params.topMargin = dp(7)
            timelineCard.addView(track, params)
        }
        content.addView(timelineCard)
        content.addView(label("This first build establishes video import, preview and export. Multi-clip editing, trimming, overlays and effects are the next development stages.", muted, 12f).apply { setPadding(0, dp(8), 0, dp(8)) })

        content.addView(sectionTitle("EXPORT SETTINGS"))
        val exportCard = card()
        exportCard.addView(label("Resolution", white, 14f))
        qualitySpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("Source resolution", "720p HD", "1080p Full HD", "4K UHD (2160p)"))
        }
        exportCard.addView(qualitySpinner)
        exportCard.addView(label("MP4 · H.264 video · AAC audio · No watermark", muted, 11f).apply { setPadding(0, dp(8), 0, dp(2)) })
        content.addView(exportCard)

        content.addView(sectionTitle("EFFECTS STUDIO"))
        val effectsCard = card()
        effectsCard.addView(label("Full-frame Gaussian blur", white, 14f))
        blurSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("Blur off", "Soft blur", "Medium blur", "Strong blur"))
        }
        effectsCard.addView(blurSpinner)
        effectsCard.addView(label("This applies blur to the whole video frame. Selective/background blur is a later masking feature.", muted, 11f).apply { setPadding(0, dp(7), 0, 0) })
        content.addView(effectsCard)

        content.addView(sectionTitle("MIKUCUT AI STUDIO · ON-DEVICE"))
        val aiCard = card()
        aiCard.addView(label("Describe what you want removed", white, 14f))
        aiPrompt = EditText(this).apply {
            hint = "Example: chair, bottle, plant, building"
            setTextColor(white)
            setHintTextColor(muted)
            textSize = 13f
            setPadding(dp(10), dp(10), dp(10), dp(10))
            setBackgroundColor(Color.rgb(38, 38, 54))
        }
        aiCard.addView(aiPrompt, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        val aiInfo = label("Offline AI object detection is now wired into the app using Google's bundled on-device model. Google's detector only knows five broad categories (home goods, fashion goods, food, plants, places), so type a simple word like chair, bottle, shirt or tree. It works on one frame; whole-video removal is not available yet.", muted, 11f)
        aiInfo.setPadding(0, dp(8), 0, 0)
        aiCard.addView(aiInfo)
        aiResult = label("AI status: waiting for a video and description", purple, 12f).apply { setPadding(0, dp(9), 0, 0) }
        aiCard.addView(aiResult)
        val aiButton = button("Find object with offline AI", Color.rgb(71, 55, 105), white).apply {
            setOnClickListener { scanForPromptedObject() }
        }
        aiCard.addView(aiButton)
        aiRemoveButton = button("Remove detected object from this frame", Color.rgb(46, 125, 95), white).apply {
            isEnabled = false
            alpha = 0.45f
            setOnClickListener { removeDetectedObjectFromFrame() }
        }
        aiCard.addView(aiRemoveButton)
        aiCard.addView(button("Install LaMa model (optional, better quality)", Color.rgb(55, 65, 105), white).apply {
            setOnClickListener { pickModel.launch(arrayOf("*/*")) }
        })
        val aiLimits = label(
            if (openCvReady) "Local cleanup ready (OpenCV; LaMa is used automatically once its model is installed). Frame cleanup saves a PNG; whole-video removal is not available yet." else "OpenCV cleanup engine did not load. Object detection may still work, but frame cleanup is unavailable on this build.",
            muted, 10f
        ).apply { setPadding(0, dp(7), 0, 0) }
        aiCard.addView(aiLimits)
        content.addView(aiCard)

        exportButton = button("Export video", Color.rgb(34, 211, 238), Color.BLACK).apply {
            isEnabled = false
            alpha = 0.45f
            setOnClickListener { startExport() }
        }
        content.addView(exportButton)
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            visibility = View.GONE
        }
        content.addView(progress)
        status = label("Import a video to get started.", muted, 12f).apply { setPadding(0, dp(10), 0, dp(12)) }
        content.addView(status)
        content.addView(label("MikuCut is free. 4K output depends on the device's video encoder, source footage and available memory. Upscaling does not create detail that isn't in the original.", muted, 10f))

        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }

    private fun scanForPromptedObject() {
        val uri = selectedVideo
        val prompt = aiPrompt.text.toString().trim().lowercase()
        if (uri == null) {
            Toast.makeText(this, "Import a video first.", Toast.LENGTH_SHORT).show()
            return
        }
        if (prompt.isBlank()) {
            Toast.makeText(this, "Describe the object first, for example: car", Toast.LENGTH_SHORT).show()
            return
        }
        aiResult.text = "AI is analysing a frame on this device…"
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(this, uri)
            // Analyse the frame at the current preview playhead position.
            val frameTimeUs = (player?.currentPosition ?: 0L) * 1_000L
            val frame = retriever.getFrameAtTime(frameTimeUs, MediaMetadataRetriever.OPTION_CLOSEST)
            retriever.release()
            if (frame == null) {
                aiResult.text = "Could not read a frame from this video."
                return
            }
            val options = ObjectDetectorOptions.Builder()
                .setDetectorMode(ObjectDetectorOptions.SINGLE_IMAGE_MODE)
                .enableClassification()
                .build()
            val detector = ObjectDetection.getClient(options)
            detector.process(InputImage.fromBitmap(frame, 0))
                .addOnSuccessListener { objects ->
                    val terms = prompt.split(Regex("[^a-z0-9]+"))
                        .filter { it.length > 2 }
                    val matches = objects.mapNotNull { obj ->
                        val labels = obj.labels.map { it.text.lowercase() }
                        val matched = labels.firstOrNull { label ->
                            terms.any { term -> label.contains(term) || term.contains(label) ||
                                (categorySynonyms[label]?.contains(term) == true) }
                        }
                        if (matched != null) obj to matched else null
                    }
                    if (matches.isEmpty()) {
                        aiResult.text = "No matching object found in this frame. The detector only knows broad categories: try chair, bottle, shirt, food, tree or building."
                        lastDetectedBox = null
                        lastDetectedFrame?.recycle()
                        lastDetectedFrame = null
                        aiRemoveButton.isEnabled = false
                        aiRemoveButton.alpha = 0.45f
                    } else {
                        val (target, matchedLabel) = matches.maxByOrNull { it.first.boundingBox.width() * it.first.boundingBox.height() }!!
                        lastDetectedFrame?.recycle()
                        lastDetectedFrame = frame.copy(Bitmap.Config.ARGB_8888, false)
                        lastDetectedBox = Rect(target.boundingBox)
                        aiResult.text = "Detected $matchedLabel (${matches.size} matching object(s)). Largest match selected. You can now clean this frame locally."
                        aiRemoveButton.isEnabled = openCvReady
                        aiRemoveButton.alpha = if (openCvReady) 1f else 0.45f
                    }
                    detector.close()
                    frame.recycle()
                }
                .addOnFailureListener { error ->
                    aiResult.text = "On-device AI scan failed: ${error.localizedMessage ?: "unknown error"}"
                    detector.close()
                    frame.recycle()
                }
        } catch (error: Exception) {
            try { retriever.release() } catch (_: Exception) {}
            aiResult.text = "Could not analyse this video: ${error.localizedMessage}"
        }
    }

    private fun removeDetectedObjectFromFrame() {
        val source = lastDetectedFrame
        val detected = lastDetectedBox
        if (!openCvReady) {
            aiResult.text = "Local cleanup library is unavailable in this build."
            return
        }
        if (source == null || detected == null) {
            aiResult.text = "Run object detection first."
            return
        }
        aiRemoveButton.isEnabled = false
        aiResult.text = "Cleaning selected object on this device…"
        // Work on a private copy so the retained detection frame remains available for another attempt.
        val input = source.copy(Bitmap.Config.ARGB_8888, true)
        val box = Rect(detected)
        aiExecutor.execute {
            var imageMat: Mat? = null
            var mask: Mat? = null
            var resultMat: Mat? = null
            try {
                imageMat = Mat()
                Utils.bitmapToMat(input, imageMat)
                // ML Kit supplies an object rectangle. Expand it slightly so edge pixels are included.
                val padX = (box.width() * 0.08f).toInt().coerceAtLeast(5)
                val padY = (box.height() * 0.08f).toInt().coerceAtLeast(5)
                val left = (box.left - padX).coerceIn(0, input.width - 1)
                val top = (box.top - padY).coerceIn(0, input.height - 1)
                val right = (box.right + padX).coerceIn(left + 1, input.width)
                val bottom = (box.bottom + padY).coerceIn(top + 1, input.height)
                mask = Mat.zeros(imageMat.rows(), imageMat.cols(), CvType.CV_8UC1)
                Imgproc.rectangle(mask, Point(left.toDouble(), top.toDouble()), Point((right - 1).toDouble(), (bottom - 1).toDouble()), Scalar(255.0), -1)
                val kernelSize = 9
                val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(kernelSize.toDouble(), kernelSize.toDouble()))
                Imgproc.dilate(mask, mask, kernel)
                kernel.release()
                var usedLama = false
                var outputBitmap: Bitmap? = null
                if (modelStore.isLamaInstalled()) {
                    try {
                        val maskBitmap = Bitmap.createBitmap(input.width, input.height, Bitmap.Config.ARGB_8888)
                        android.graphics.Canvas(maskBitmap).apply {
                            drawColor(Color.BLACK)
                            drawRect(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat(),
                                android.graphics.Paint().apply { color = Color.WHITE })
                        }
                        LaMaInpaintingEngine(modelStore.lamaModel().absolutePath).use { engine ->
                            outputBitmap = engine.inpaint(input, maskBitmap)
                        }
                        maskBitmap.recycle()
                        usedLama = true
                    } catch (_: Throwable) {
                        outputBitmap = null // fall back to OpenCV below
                    }
                }
                if (outputBitmap == null) {
                    resultMat = Mat()
                    Photo.inpaint(imageMat, mask, resultMat, 7.0, Photo.INPAINT_TELEA)
                    val fallback = Bitmap.createBitmap(input.width, input.height, Bitmap.Config.ARGB_8888)
                    Utils.matToBitmap(resultMat, fallback)
                    outputBitmap = fallback
                }
                val savedUri = saveAiFrame(outputBitmap!!)
                outputBitmap!!.recycle()
                runOnUiThread {
                    aiResult.text = if (savedUri != null) "Frame cleanup saved to Pictures/MikuCut AI using ${if (usedLama) "LaMa AI inpainting" else "classical OpenCV inpainting (install the LaMa model for better results)"}. The mask is the detected box, so some background is repainted too." else "Cleanup completed, but the image could not be saved."
                    aiRemoveButton.isEnabled = true
                }
            } catch (error: Exception) {
                runOnUiThread {
                    aiResult.text = "Frame cleanup failed: ${error.localizedMessage ?: "unknown error"}"
                    aiRemoveButton.isEnabled = true
                }
            } finally {
                imageMat?.release()
                mask?.release()
                resultMat?.release()
                input.recycle()
            }
        }
    }

    private fun saveAiFrame(bitmap: Bitmap): Uri? {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "MikuCut_AI_${System.currentTimeMillis()}.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/MikuCut AI")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = contentResolver.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values) ?: return null
        contentResolver.openOutputStream(uri)?.use { stream ->
            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) throw IllegalStateException("PNG encoding failed")
        } ?: throw IllegalStateException("Could not open image output")
        val complete = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
        contentResolver.update(uri, complete, null, null)
        return uri
    }

    private fun loadPreview(uri: Uri) {
        player?.release()
        player = ExoPlayer.Builder(this).build().also { exo ->
            playerView.player = exo
            exo.setMediaItem(MediaItem.fromUri(uri))
            exo.prepare()
            exo.playWhenReady = false
        }
    }

    private fun startExport() {
        val uri = selectedVideo ?: return
        val (shortSide, label) = when (qualitySpinner.selectedItemPosition) {
            1 -> 720 to "720p"
            2 -> 1080 to "1080p"
            3 -> 2160 to "4K UHD"
            else -> 0 to "Source resolution"
        }
        val output = File(cacheDir, "mikucut_export_${System.currentTimeMillis()}.mp4")
        exportButton.isEnabled = false
        progress.visibility = View.VISIBLE
        progress.isIndeterminate = true
        status.text = "Preparing $label export…"

        val mediaItem = MediaItem.Builder().setUri(uri).build()
        val videoEffects = mutableListOf<androidx.media3.common.Effect>()
        if (shortSide > 0) videoEffects.add(Presentation.createForShortSide(shortSide))
        when (blurSpinner.selectedItemPosition) {
            1 -> videoEffects.add(GaussianBlur(4f))
            2 -> videoEffects.add(GaussianBlur(10f))
            3 -> videoEffects.add(GaussianBlur(20f))
        }
        val edited = EditedMediaItem.Builder(mediaItem)
            .setEffects(Effects(emptyList(), videoEffects))
            .build()

        transformer = Transformer.Builder(this)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: androidx.media3.transformer.Composition, exportResult: ExportResult) {
                    runOnUiThread {
                        try {
                            val saved = saveToGallery(output)
                            progress.visibility = View.GONE
                            status.text = "Export complete · Saved to Movies/MikuCut"
                            Toast.makeText(this@MainActivity, "Video exported successfully", Toast.LENGTH_LONG).show()
                            if (saved != null) shareVideo(saved)
                        } catch (e: Exception) {
                            status.text = "Export finished, but saving failed: ${e.localizedMessage}"
                        } finally {
                            output.delete()
                            exportButton.isEnabled = true
                        }
                    }
                }

                override fun onError(
                    composition: androidx.media3.transformer.Composition,
                    exportResult: ExportResult,
                    exportException: ExportException
                ) {
                    runOnUiThread {
                        progress.visibility = View.GONE
                        status.text = "Export failed: ${exportException.errorCodeName}. Try a lower resolution or another clip."
                        exportButton.isEnabled = true
                        output.delete()
                    }
                }
            })
            .build()
        try {
            transformer?.start(edited, output.absolutePath)
        } catch (e: Exception) {
            progress.visibility = View.GONE
            status.text = "Could not start export: ${e.localizedMessage}"
            exportButton.isEnabled = true
            output.delete()
        }
    }

    private fun saveToGallery(source: File): Uri? {
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "MikuCut_${System.currentTimeMillis()}.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/MikuCut")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = contentResolver.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
            ?: throw IllegalStateException("Unable to create gallery item")
        contentResolver.openOutputStream(uri)?.use { output -> FileInputStream(source).use { input -> input.copyTo(output) } }
            ?: throw IllegalStateException("Unable to write exported video")
        values.clear()
        values.put(MediaStore.Video.Media.IS_PENDING, 0)
        contentResolver.update(uri, values, null, null)
        return uri
    }

    private fun shareVideo(uri: Uri) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, "Share your MikuCut export"))
    }

    private fun sectionTitle(text: String) = label(text, purple, 10f).apply {
        letterSpacing = 0.12f
        setPadding(0, dp(20), 0, dp(9))
        typeface = android.graphics.Typeface.DEFAULT_BOLD
    }

    private fun label(text: String, color: Int, size: Float) = TextView(this).apply {
        this.text = text
        setTextColor(color)
        textSize = size
    }

    private fun button(text: String, color: Int, textColor: Int) = Button(this).apply {
        this.text = text
        setTextColor(textColor)
        backgroundTintList = android.content.res.ColorStateList.valueOf(color)
        isAllCaps = false
        textSize = 15f
        minHeight = dp(50)
        stateListAnimator = null
        val p = LinearLayout.LayoutParams(-1, -2)
        p.topMargin = dp(7)
        layoutParams = p
    }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(13), dp(13), dp(13), dp(13))
        setBackgroundColor(panel)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    override fun onStop() {
        super.onStop()
        player?.pause()
    }

    override fun onDestroy() {
        playerView.player = null
        player?.release()
        player = null
        lastDetectedFrame?.recycle()
        lastDetectedFrame = null
        aiExecutor.shutdownNow()
        transformer?.cancel()
        super.onDestroy()
    }
}
