package com.mikucut.editor

import android.content.ContentValues
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.media.MediaMetadataRetriever
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Brightness
import androidx.media3.effect.Contrast
import androidx.media3.effect.Crop
import androidx.media3.effect.GaussianBlur
import androidx.media3.effect.HslAdjustment
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.RgbAdjustment
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.effect.TextureOverlay
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.ui.PlayerView
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream

@UnstableApi
class MainActivity : AppCompatActivity() {
    private val bg = Color.rgb(11, 11, 18)
    private val panel = Color.rgb(25, 25, 37)
    private val purple = Color.rgb(167, 139, 250)
    private val white = Color.rgb(245, 245, 250)
    private val muted = Color.rgb(160, 160, 180)
    private val toolTint = Color.rgb(48, 48, 68)

    private lateinit var store: ProjectStore
    private var project = Project("", "")
    private var selKind = 0              // 0 video, 1 audio, 2 text
    private var selIndex = -1
    private val undoStack = ArrayDeque<String>()
    private val redoStack = ArrayDeque<String>()
    private var dragSnapshot: String? = null

    private var player: ExoPlayer? = null
    private var previewKey = ""
    private var previewClipId = -1L
    private var transformer: Transformer? = null
    private var exporting = false
    private var exportOutput: File? = null
    private val handler = Handler(Looper.getMainLooper())
    private val progressHolder = ProgressHolder()

    private lateinit var playerView: PlayerView
    private lateinit var fileLabel: TextView
    private lateinit var projectButton: Button
    private lateinit var timelineView: TimelineView
    private lateinit var timelineScroll: HorizontalScrollView
    private lateinit var timelineInfo: TextView
    private lateinit var selectionLabel: TextView
    private lateinit var undoButton: Button
    private lateinit var redoButton: Button
    private lateinit var exportButton: Button
    private lateinit var exportProgress: ProgressBar
    private lateinit var status: TextView
    private lateinit var qualitySpinner: Spinner
    private lateinit var aspectSpinner: Spinner
    private lateinit var blurSpinner: Spinner

    // ---- pickers ---------------------------------------------------------------------------

    private val pickVideos = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@registerForActivityResult
        mutate {
            uris.forEach { uri ->
                takePerm(uri)
                project.videos.add(VideoClip(System.nanoTime(), uri, displayName(uri, "Video ${project.videos.size + 1}"), readDuration(uri)))
            }
            selKind = 0; selIndex = project.videos.size - 1
        }
        status.text = "${uris.size} clip(s) added. Tap a block to select it; drag to reorder."
    }

    private val pickAudio = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@registerForActivityResult
        mutate {
            uris.forEach { uri ->
                takePerm(uri)
                project.audios.add(AudioClip(System.nanoTime(), uri, displayName(uri, "Audio ${project.audios.size + 1}"), readDuration(uri)))
            }
            selKind = 1; selIndex = project.audios.size - 1
        }
        status.text = "${uris.size} audio clip(s) added. Drag a block to position it; use Properties for volume and fades."
    }

    // ---- lifecycle -------------------------------------------------------------------------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        store = ProjectStore(File(filesDir, "projects"))
        buildInterface()
        loadInitialProject()
    }

    override fun onPause() {
        if (project.id.isNotEmpty()) persist()
        super.onPause()
    }

    override fun onStop() {
        super.onStop()
        player?.pause()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        playerView.player = null
        player?.release()
        player = null
        transformer?.cancel()
        super.onDestroy()
    }

    // ---- interface -------------------------------------------------------------------------

    private fun buildInterface() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
            setPadding(dp(18), dp(14), dp(18), dp(18))
        }
        val scroll = ScrollView(this).apply { isFillViewport = true }
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(content)

        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        header.addView(label("MikuCut", white, 27f).apply {
            typeface = android.graphics.Typeface.create("sans-serif-black", android.graphics.Typeface.BOLD)
        })
        header.addView(label("  BETA", purple, 10f).apply {
            setPadding(dp(8), dp(5), dp(8), dp(5)); setBackgroundColor(Color.rgb(42, 31, 65))
        })
        header.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        projectButton = Button(this).apply {
            text = "Projects"; isAllCaps = false; textSize = 12f; setTextColor(white)
            backgroundTintList = android.content.res.ColorStateList.valueOf(Color.rgb(65, 55, 92))
            setOnClickListener { showProjects() }
        }
        header.addView(projectButton, LinearLayout.LayoutParams(-2, dp(42)))
        content.addView(header)
        content.addView(label("Your video studio, without limits", muted, 13f).apply { setPadding(0, dp(3), 0, dp(14)) })

        content.addView(button("＋   Import video", purple, Color.BLACK).apply {
            setOnClickListener { pickVideos.launch(arrayOf("video/*")) }
        })
        fileLabel = label("No video selected yet", muted, 12f).apply { setPadding(dp(2), dp(10), 0, dp(10)) }
        content.addView(fileLabel)

        playerView = PlayerView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(220))
            setBackgroundColor(Color.BLACK)
            useController = true
        }
        content.addView(playerView)

        content.addView(sectionTitle("TIMELINE"))
        val timelineCard = card()
        timelineInfo = label("", muted, 11f)
        timelineCard.addView(timelineInfo)
        timelineView = TimelineView(this)
        timelineScroll = HorizontalScrollView(this).apply { isFillViewport = true; isHorizontalScrollBarEnabled = true }
        timelineScroll.addView(timelineView, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        timelineView.scrollHost = timelineScroll
        timelineView.onSelect = { kind, idx -> selKind = kind; selIndex = idx; ensurePreview(); updateLabels() }
        timelineView.onDragBegin = { dragSnapshot = snapshot() }
        timelineView.onDragEnd = { kind, idx ->
            selKind = kind; selIndex = idx
            dragSnapshot?.let { commit(it) }
            dragSnapshot = null
        }
        timelineCard.addView(timelineScroll, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        val addRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        addRow.addView(toolButton("＋ Video", Color.rgb(65, 55, 92)) { pickVideos.launch(arrayOf("video/*")) }, toolParams())
        addRow.addView(toolButton("＋ Audio", Color.rgb(65, 55, 92)) { pickAudio.launch(arrayOf("audio/*")) }, toolParams())
        addRow.addView(toolButton("＋ Text", Color.rgb(65, 55, 92)) { addTextClip() }, toolParams())
        timelineCard.addView(addRow)

        val editRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        undoButton = toolButton("Undo", toolTint) { undo() }
        redoButton = toolButton("Redo", toolTint) { redo() }
        editRow.addView(undoButton, toolParams())
        editRow.addView(redoButton, toolParams())
        editRow.addView(toolButton("Split", toolTint) { splitSelected() }, toolParams())
        editRow.addView(toolButton("Trim", toolTint) { trimSelected() }, toolParams())
        editRow.addView(toolButton("Delete", toolTint) { deleteSelected() }, toolParams())
        editRow.addView(toolButton("Properties", Color.rgb(65, 55, 92)) { editSelected() }, toolParams())
        timelineCard.addView(editRow)

        selectionLabel = label("", white, 12f).apply { setPadding(0, dp(8), 0, 0) }
        timelineCard.addView(selectionLabel)
        timelineCard.addView(label(
            "Drag blocks to reorder (video) or move in time (audio, text). Drag the right edge of an audio/text block to resize. Pinch to zoom, drag empty space to scroll. The preview plays the selected clip only.",
            muted, 10f).apply { setPadding(0, dp(6), 0, 0) })
        content.addView(timelineCard)

        content.addView(sectionTitle("EXPORT SETTINGS"))
        val exportCard = card()
        exportCard.addView(label("Resolution", white, 14f))
        qualitySpinner = Spinner(this).apply {
            adapter = styledAdapter(listOf("Source resolution", "720p HD", "1080p Full HD"))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    if (project.quality != pos) { project.quality = pos; persistSafe() }
                }
                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        }
        exportCard.addView(qualitySpinner)
        exportCard.addView(label("Aspect ratio (crops to fill)", white, 14f).apply { setPadding(0, dp(10), 0, 0) })
        aspectSpinner = Spinner(this).apply {
            adapter = styledAdapter(ASPECT_NAMES)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    if (project.aspect != pos) { project.aspect = pos; persistSafe() }
                }
                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        }
        exportCard.addView(aspectSpinner)
        exportCard.addView(label("MP4 · H.264 video · AAC audio · No watermark", muted, 11f).apply { setPadding(0, dp(8), 0, dp(2)) })
        content.addView(exportCard)

        content.addView(sectionTitle("PROJECT EFFECTS"))
        val effectsCard = card()
        effectsCard.addView(label("Full-frame Gaussian blur", white, 14f))
        blurSpinner = Spinner(this).apply {
            adapter = styledAdapter(listOf("Blur off", "Soft blur", "Medium blur", "Strong blur"))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    if (project.blur != pos) { project.blur = pos; persistSafe() }
                }
                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        }
        effectsCard.addView(blurSpinner)
        effectsCard.addView(label("Per-clip colour, filters, crop, rotation, speed, keyframes and transitions are in Properties.", muted, 11f).apply { setPadding(0, dp(7), 0, 0) })
        content.addView(effectsCard)

        exportButton = button("Export video", Color.rgb(34, 211, 238), Color.BLACK).apply {
            isEnabled = false; alpha = 0.45f
            setOnClickListener { startExport() }
        }
        content.addView(exportButton)
        exportProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; visibility = View.GONE
        }
        content.addView(exportProgress)
        status = label("Import a video to get started.", muted, 12f).apply { setPadding(0, dp(10), 0, dp(12)) }
        content.addView(status)
        content.addView(label("MikuCut is free and exports without a watermark. Use source resolution for the best compatibility on older devices.", muted, 10f))

        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }

    private fun toolParams() = LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(3); topMargin = dp(4) }

    private fun toolButton(title: String, tint: Int, action: () -> Unit) = Button(this).apply {
        text = title; isAllCaps = false; textSize = 10f; minWidth = 0; minimumWidth = 0
        setPadding(dp(2), 0, dp(2), 0)
        setTextColor(white)
        backgroundTintList = android.content.res.ColorStateList.valueOf(tint)
        setOnClickListener { action() }
    }

    // ---- project load / save ---------------------------------------------------------------

    private fun loadInitialProject() {
        val meta = getSharedPreferences("mikucut_meta", MODE_PRIVATE)
        var p = meta.getString("current", null)?.let { store.load(it) }
        if (p == null && store.list().isEmpty()) p = migrateLegacy()
        if (p == null) p = store.list().firstOrNull()?.let { store.load(it.id) }
        if (p == null) p = store.create("Project 1")
        project = p
        selKind = 0; selIndex = if (project.videos.isEmpty()) -1 else 0
        applyProjectToUi()
        if (project.videos.isNotEmpty() || project.audios.isNotEmpty() || project.texts.isNotEmpty())
            status.text = "Project \"${project.name}\" opened."
    }

    /** Imports the single-project preference data written by earlier MikuCut builds. */
    private fun migrateLegacy(): Project? {
        val prefs = getSharedPreferences("mikucut_project", MODE_PRIVATE)
        if (!prefs.contains("videos") && !prefs.contains("audios") && !prefs.contains("texts")) return null
        return try {
            val p = Project(java.util.UUID.randomUUID().toString(), "Imported project")
            val videos = JSONArray(prefs.getString("videos", "[]"))
            for (i in 0 until videos.length()) {
                val o = videos.getJSONObject(i)
                val uri = Uri.parse(o.getString("uri")); takePerm(uri)
                val dur = o.optLong("duration")
                p.videos.add(VideoClip(System.nanoTime(), uri, o.optString("name", "Video ${i + 1}"), dur, o.optLong("start"), o.optLong("end", dur)))
            }
            val audios = JSONArray(prefs.getString("audios", "[]"))
            for (i in 0 until audios.length()) {
                val uri = Uri.parse(audios.getString(i)); takePerm(uri)
                p.audios.add(AudioClip(System.nanoTime(), uri, displayName(uri, "Audio ${i + 1}"), readDuration(uri)))
            }
            val texts = JSONArray(prefs.getString("texts", "[]"))
            for (i in 0 until texts.length()) {
                val o = texts.getJSONObject(i)
                p.texts.add(TextItem(System.nanoTime(), o.optString("text"), o.optLong("start"), o.optLong("duration", 3000L)))
            }
            prefs.edit().clear().apply()
            store.save(p)
            p
        } catch (_: Exception) { null }
    }

    private fun persist() {
        store.save(project)
        getSharedPreferences("mikucut_meta", MODE_PRIVATE).edit().putString("current", project.id).apply()
    }

    private fun persistSafe() { try { persist() } catch (_: Exception) {} }

    private fun applyProjectToUi() {
        undoStack.clear(); redoStack.clear()
        qualitySpinner.setSelection(project.quality.coerceIn(0, 2))
        aspectSpinner.setSelection(project.aspect.coerceIn(0, ASPECT_NAMES.size - 1))
        blurSpinner.setSelection(project.blur.coerceIn(0, 3))
        projectButton.text = "▾ ${project.name}"
        previewKey = ""; previewClipId = -1L
        afterChange()
    }

    private fun openProject(id: String) {
        persistSafe()
        val p = store.load(id) ?: run { status.text = "Could not open that project."; return }
        project = p
        selKind = 0; selIndex = if (project.videos.isEmpty()) -1 else 0
        applyProjectToUi()
        status.text = "Project \"${project.name}\" opened."
    }

    // ---- undo / redo -----------------------------------------------------------------------

    private fun snapshot(): String {
        val o = project.toJson()
        o.remove("id"); o.remove("name"); o.remove("modified")
        return o.toString()
    }

    private fun commit(before: String) {
        if (before == snapshot()) return
        undoStack.addLast(before)
        while (undoStack.size > 60) undoStack.removeFirst()
        redoStack.clear()
        afterChange()
    }

    private fun mutate(block: () -> Unit) {
        val before = snapshot()
        block()
        commit(before)
        // Always refresh, even when the change was only a selection move.
        afterChange()
    }

    private fun restoreSnapshot(json: String) {
        project.replaceContent(Project.fromJson(JSONObject(json)))
        afterChange()
    }

    private fun undo() {
        val s = undoStack.removeLastOrNull() ?: return
        redoStack.addLast(snapshot())
        restoreSnapshot(s)
        status.text = "Undone."
    }

    private fun redo() {
        val s = redoStack.removeLastOrNull() ?: return
        undoStack.addLast(snapshot())
        restoreSnapshot(s)
        status.text = "Redone."
    }

    private fun clampSelection() {
        val size = when (selKind) { 0 -> project.videos.size; 1 -> project.audios.size; else -> project.texts.size }
        if (size == 0) {
            selKind = 0
            selIndex = if (project.videos.isEmpty()) -1 else selIndex.coerceIn(0, project.videos.size - 1)
        } else selIndex = selIndex.coerceIn(0, size - 1)
    }

    private fun afterChange() {
        clampSelection()
        persistSafe()
        renderTimeline()
        ensurePreview()
        updateLabels()
        val canExport = project.videos.isNotEmpty() && !exporting
        exportButton.isEnabled = canExport || exporting
        exportButton.alpha = if (exportButton.isEnabled) 1f else 0.45f
        undoButton.alpha = if (undoStack.isEmpty()) 0.4f else 1f
        redoButton.alpha = if (redoStack.isEmpty()) 0.4f else 1f
    }

    private fun renderTimeline() {
        timelineView.project = project
        timelineView.selKind = selKind
        timelineView.selIndex = selIndex
        timelineView.refresh()
        timelineInfo.text = "${project.videos.size} video · ${project.audios.size} audio · ${project.texts.size} text · ${formatTime(project.totalMs())} · autosaved"
    }

    private fun updateLabels() {
        selectionLabel.text = when (selKind) {
            0 -> project.videos.getOrNull(selIndex)?.let { c ->
                "Selected video ${selIndex + 1} · ${c.name} · ${formatTime(c.lengthMs)}" +
                    (if (c.speed != 1f) " · ${"%.2f".format(c.speed)}×" else "") + (if (c.reverse) " · reversed" else "")
            } ?: "Nothing selected"
            1 -> project.audios.getOrNull(selIndex)?.let { a ->
                "Selected audio ${selIndex + 1} · ${a.name} · starts ${"%.1f".format(a.offsetMs / 1000f)}s · volume ${(a.volume * 100).toInt()}%"
            } ?: "Nothing selected"
            else -> project.texts.getOrNull(selIndex)?.let { t ->
                "Selected text · \"${t.text}\" · ${"%.1f".format(t.startMs / 1000f)}s for ${"%.1f".format(t.durationMs / 1000f)}s"
            } ?: "Nothing selected"
        }
    }

    // ---- preview ---------------------------------------------------------------------------

    private fun ensurePreview() {
        val clip = (if (selKind == 0) project.videos.getOrNull(selIndex) else null)
            ?: project.videos.firstOrNull { it.id == previewClipId }
            ?: project.videos.firstOrNull()
        if (clip == null) {
            player?.release(); player = null; playerView.player = null
            previewKey = ""; previewClipId = -1L
            fileLabel.text = "No video selected yet"
            return
        }
        previewClipId = clip.id
        fileLabel.text = "Preview · ${clip.name}"
        val key = "${clip.id}:${clip.trimStartMs}:${clip.trimEndMs}:${clip.speed}:${clip.uri}"
        if (key == previewKey && player != null) return
        previewKey = key
        val builder = MediaItem.Builder().setUri(clip.uri)
        if (clip.durationMs > 0 && clip.trimEndMs > clip.trimStartMs) {
            builder.setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(clip.trimStartMs).setEndPositionMs(clip.trimEndMs).build()
            )
        }
        player?.release()
        player = ExoPlayer.Builder(this).build().also { exo ->
            playerView.player = exo
            exo.setMediaItem(builder.build())
            exo.setPlaybackSpeed(clip.speed)
            exo.prepare()
            exo.playWhenReady = false
        }
    }

    private fun playheadProjectMs(): Long {
        val idx = project.videos.indexOfFirst { it.id == previewClipId }
        if (idx < 0) return 0L
        val start = project.videos.take(idx).sumOf { it.lengthMs }
        return start + ((player?.currentPosition ?: 0L) / project.videos[idx].speed).toLong()
    }

    // ---- editing actions -------------------------------------------------------------------

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun splitSelected() {
        val clip = if (selKind == 0) project.videos.getOrNull(selIndex) else null
        if (clip == null) { toast("Select a video clip first."); return }
        if (clip.id != previewClipId) { toast("Select the clip so it loads in the preview, then move the playhead."); return }
        val playhead = clip.trimStartMs + (player?.currentPosition ?: 0L)
        if (playhead <= clip.trimStartMs + 100 || playhead >= clip.trimEndMs - 100) {
            toast("Move the preview playhead inside the selected clip before splitting."); return
        }
        mutate {
            val right = clip.copy(id = System.nanoTime(), name = clip.name + " (split)", trimStartMs = playhead, transition = 0)
            clip.trimEndMs = playhead
            project.videos.add(selIndex + 1, right)
            selIndex += 1
        }
        status.text = "Clip split into two timeline segments."
    }

    private fun trimSelected() {
        val clip = if (selKind == 0) project.videos.getOrNull(selIndex) else null
        if (clip == null) { toast("Select a video clip first."); return }
        if (clip.durationMs <= 0L) { toast("This clip's duration could not be read."); return }
        val before = snapshot()
        makeDialog("Trim ${clip.name}", false, { commit(before) }) { b ->
            addSlider(b, "Start", 0f, clip.durationMs / 1000f, clip.trimStartMs / 1000f, { "%.2fs".format(it) }) { v ->
                clip.trimStartMs = (v * 1000f).toLong().coerceAtMost(clip.trimEndMs - 100L).coerceAtLeast(0L)
            }
            addSlider(b, "End", 0f, clip.durationMs / 1000f, clip.trimEndMs / 1000f, { "%.2fs".format(it) }) { v ->
                clip.trimEndMs = (v * 1000f).toLong().coerceAtLeast(clip.trimStartMs + 100L).coerceAtMost(clip.durationMs)
            }
        }
    }

    private fun deleteSelected() {
        val size = when (selKind) { 0 -> project.videos.size; 1 -> project.audios.size; else -> project.texts.size }
        if (selIndex !in 0 until size) { toast("Nothing selected."); return }
        mutate {
            when (selKind) {
                0 -> project.videos.removeAt(selIndex)
                1 -> project.audios.removeAt(selIndex)
                else -> project.texts.removeAt(selIndex)
            }
            selIndex = (selIndex - 1).coerceAtLeast(0)
        }
        status.text = "Removed from the timeline."
    }

    private fun editSelected() {
        when (selKind) {
            0 -> if (selIndex in project.videos.indices) showVideoProps(selIndex) else toast("Select a clip first.")
            1 -> if (selIndex in project.audios.indices) showAudioProps(selIndex) else toast("Select an audio clip first.")
            else -> if (selIndex in project.texts.indices) showTextProps(selIndex) else toast("Select a text item first.")
        }
    }

    private fun addTextClip() {
        mutate {
            project.texts.add(TextItem(System.nanoTime(), "Your text", playheadProjectMs()))
            selKind = 2; selIndex = project.texts.size - 1
        }
        showTextProps(selIndex)
    }

    // ---- property dialogs ------------------------------------------------------------------

    private fun showVideoProps(index: Int) {
        val clip = project.videos.getOrNull(index) ?: return
        val before = snapshot()
        val pct: (Float) -> String = { "${(it * 100).toInt()}%" }
        makeDialog("Clip ${index + 1} · ${clip.name}", true, { commit(before) }) { b ->
            section(b, "SPEED & AUDIO")
            addSlider(b, "Speed", 0.25f, 4f, clip.speed, { "%.2f×".format(it) }) { clip.speed = (Math.round(it * 20f) / 20f).coerceIn(0.25f, 4f) }
            addCheck(b, "Reverse (rendered silent, up to 720p, slow on long clips)", clip.reverse) { clip.reverse = it }
            addSlider(b, "Clip volume", 0f, 2f, clip.volume, pct) { clip.volume = it }

            section(b, "ROTATE, FLIP & CROP")
            addSpinner(b, "Rotate (clockwise)", listOf("0°", "90°", "180°", "270°"), clip.rotation / 90) { clip.rotation = it * 90 }
            addCheck(b, "Flip horizontally", clip.flipH) { clip.flipH = it }
            addSlider(b, "Crop left", 0f, 0.45f, clip.cropL, pct) { clip.cropL = it }
            addSlider(b, "Crop right", 0f, 0.45f, clip.cropR, pct) { clip.cropR = it }
            addSlider(b, "Crop top", 0f, 0.45f, clip.cropT, pct) { clip.cropT = it }
            addSlider(b, "Crop bottom", 0f, 0.45f, clip.cropB, pct) { clip.cropB = it }

            section(b, "COLOUR GRADING & FILTERS")
            addSpinner(b, "Filter", FILTER_NAMES, clip.filter) { clip.filter = it }
            addSlider(b, "Brightness", -1f, 1f, clip.brightness, { "%.2f".format(it) }) { clip.brightness = it }
            addSlider(b, "Contrast", -1f, 1f, clip.contrast, { "%.2f".format(it) }) { clip.contrast = it }
            addSlider(b, "Saturation", -100f, 100f, clip.saturation, { "%d".format(it.toInt()) }) { clip.saturation = it }
            addSlider(b, "Hue shift", -180f, 180f, clip.hue, { "%d°".format(it.toInt()) }) { clip.hue = it }

            section(b, "TRANSITION INTO THIS CLIP")
            addSpinner(b, "Type", TRANSITION_NAMES, clip.transition) { clip.transition = it }
            addSlider(b, "Duration", 0.2f, 2f, clip.transitionMs / 1000f, { "%.1fs".format(it) }) { clip.transitionMs = (it * 1000f).toLong() }

            section(b, "KEYFRAMES (START → END OF CLIP, LINEAR)")
            addSlider(b, "Start zoom", 0.5f, 3f, clip.kfScale0, { "%.2f×".format(it) }) { clip.kfScale0 = it }
            addSlider(b, "End zoom", 0.5f, 3f, clip.kfScale1, { "%.2f×".format(it) }) { clip.kfScale1 = it }
            addSlider(b, "Start pan X", -1f, 1f, clip.kfX0, { "%.2f".format(it) }) { clip.kfX0 = it }
            addSlider(b, "End pan X", -1f, 1f, clip.kfX1, { "%.2f".format(it) }) { clip.kfX1 = it }
            addSlider(b, "Start pan Y", -1f, 1f, clip.kfY0, { "%.2f".format(it) }) { clip.kfY0 = it }
            addSlider(b, "End pan Y", -1f, 1f, clip.kfY1, { "%.2f".format(it) }) { clip.kfY1 = it }
        }
    }

    private fun showAudioProps(index: Int) {
        val a = project.audios.getOrNull(index) ?: return
        val before = snapshot()
        val maxStart = maxOf(project.totalMs(), a.offsetMs, 1000L) / 1000f
        val maxFade = minOf(10f, a.displayLengthMs / 1000f)
        makeDialog("Audio · ${a.name}", true, { commit(before) }) { b ->
            addSlider(b, "Start position", 0f, maxStart, a.offsetMs / 1000f, { "%.1fs".format(it) }) { a.offsetMs = (it * 1000f).toLong() }
            addSlider(b, "Volume", 0f, 2f, a.volume, { "${(it * 100).toInt()}%" }) { a.volume = it }
            addSlider(b, "Fade in", 0f, maxFade, a.fadeInMs / 1000f, { "%.1fs".format(it) }) { a.fadeInMs = (it * 1000f).toLong() }
            addSlider(b, "Fade out", 0f, maxFade, a.fadeOutMs / 1000f, { "%.1fs".format(it) }) { a.fadeOutMs = (it * 1000f).toLong() }
            if (a.durationMs > 0) {
                addSlider(b, "Trim start", 0f, a.durationMs / 1000f, a.trimStartMs / 1000f, { "%.1fs".format(it) }) { v ->
                    a.trimStartMs = (v * 1000f).toLong().coerceAtMost(a.trimEndMs - 500L).coerceAtLeast(0L)
                }
                addSlider(b, "Trim end", 0f, a.durationMs / 1000f, a.trimEndMs / 1000f, { "%.1fs".format(it) }) { v ->
                    a.trimEndMs = (v * 1000f).toLong().coerceAtLeast(a.trimStartMs + 500L).coerceAtMost(a.durationMs)
                }
            }
            b.addView(label("Audio longer than the video is cut at the end of the video.", muted, 10f).apply { setPadding(0, dp(10), 0, 0) })
        }
    }

    private fun showTextProps(index: Int) {
        val t = project.texts.getOrNull(index) ?: return
        val before = snapshot()
        val maxStart = maxOf(project.totalMs(), t.startMs, 1000L) / 1000f
        makeDialog("Text", true, { commit(before) }) { b ->
            val field = EditText(this).apply {
                setText(t.text); hint = "Text to display"; setTextColor(white); setHintTextColor(muted)
                setSingleLine(true)
                doAfterTextChanged { t.text = it?.toString() ?: "" }
            }
            b.addView(field)
            addSlider(b, "Start", 0f, maxStart, t.startMs / 1000f, { "%.1fs".format(it) }) { t.startMs = (it * 1000f).toLong() }
            addSlider(b, "Duration", 0.3f, 30f, t.durationMs / 1000f, { "%.1fs".format(it) }) { t.durationMs = (it * 1000f).toLong() }
            addSlider(b, "Size", 0.2f, 3f, t.size, { "%.2f".format(it) }) { t.size = it }
            addSlider(b, "Horizontal position", -0.95f, 0.95f, t.posX, { "%.2f".format(it) }) { t.posX = it }
            addSlider(b, "Vertical position (top = +)", -0.95f, 0.95f, t.posY, { "%.2f".format(it) }) { t.posY = it }
            addSpinner(b, "Font", FONT_NAMES, t.font) { t.font = it }
            addCheck(b, "Bold", t.bold) { t.bold = it }
            addCheck(b, "Italic", t.italic) { t.italic = it }
            addCheck(b, "Dark background box", t.box) { t.box = it }
            addColors(b, "Colour", t.color) { t.color = it }
            addSpinner(b, "Animation", TEXT_ANIM_NAMES, t.anim) { t.anim = it }
            b.addView(label("Text is a single line; shrink Size if it runs off the frame.", muted, 10f).apply { setPadding(0, dp(10), 0, 0) })
        }
    }

    private fun showProjects() {
        persistSafe()
        var dialog: android.app.Dialog? = null
        lateinit var list: LinearLayout
        fun fill() {
            list.removeAllViews()
            store.list().forEach { m ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                    setBackgroundColor(if (m.id == project.id) Color.rgb(63, 45, 91) else Color.rgb(35, 35, 49))
                }
                val info = label("${m.name}\n${m.clips} clip(s) · ${java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(java.util.Date(m.modified))}", white, 13f)
                info.setOnClickListener { dialog?.dismiss(); if (m.id != project.id) openProject(m.id) }
                row.addView(info)
                val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                actions.addView(toolButton("Rename", toolTint) {
                    showRename(m.id, m.name) { fill(); if (m.id == project.id) projectButton.text = "▾ ${project.name}" }
                }, toolParams())
                actions.addView(toolButton("Duplicate", toolTint) { store.duplicate(m.id); fill() }, toolParams())
                val del = toolButton("Delete", Color.rgb(120, 40, 60)) {}
                del.setOnClickListener {
                    if (del.text.toString() != "Confirm") { del.text = "Confirm"; return@setOnClickListener }
                    val wasCurrent = m.id == project.id
                    store.delete(m.id)
                    if (wasCurrent) {
                        dialog?.dismiss()
                        val next = store.list().firstOrNull()?.id ?: store.create("Project 1").id
                        openProject(next)
                    } else fill()
                }
                actions.addView(del, toolParams())
                row.addView(actions)
                list.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
            }
        }
        dialog = makeDialog("Projects", true, {}) { b ->
            b.addView(button("＋  New project", purple, Color.BLACK).apply {
                setOnClickListener {
                    val p = store.create("Project ${store.list().size + 1}")
                    dialog?.dismiss(); openProject(p.id)
                }
            })
            list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            b.addView(list)
            fill()
        }
    }

    private fun showRename(id: String, current: String, done: () -> Unit) {
        val field = EditText(this).apply { setText(current); setTextColor(white); setSingleLine(true); selectAll() }
        var newName = current
        field.doAfterTextChanged { newName = it?.toString()?.trim().orEmpty() }
        makeDialog("Rename project", false, {
            if (newName.isNotEmpty()) {
                val p = if (id == project.id) project else store.load(id)
                if (p != null) { p.name = newName; store.save(p) }
            }
            done()
        }) { b -> b.addView(field) }
    }

    // ---- dialog helpers --------------------------------------------------------------------

    private fun makeDialog(title: String, tall: Boolean, onClose: () -> Unit, build: (LinearLayout) -> Unit): android.app.Dialog {
        val dialog = android.app.Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(panel)
            setPadding(dp(18), dp(14), dp(18), dp(10))
        }
        root.addView(label(title, white, 17f).apply { setPadding(0, 0, 0, dp(8)) })
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        build(body)
        val scroll = ScrollView(this).apply { addView(body) }
        root.addView(scroll, if (tall) LinearLayout.LayoutParams(-1, 0, 1f) else LinearLayout.LayoutParams(-1, -2))
        root.addView(button("Done", purple, Color.BLACK).apply { setOnClickListener { dialog.dismiss() } })
        dialog.setContentView(root)
        dialog.setOnDismissListener { onClose() }
        dialog.show()
        val dm = resources.displayMetrics
        dialog.window?.setLayout((dm.widthPixels * 0.92f).toInt(), if (tall) (dm.heightPixels * 0.88f).toInt() else ViewGroup.LayoutParams.WRAP_CONTENT)
        return dialog
    }

    private fun section(parent: LinearLayout, text: String) {
        parent.addView(sectionTitle(text).apply { setPadding(0, dp(16), 0, dp(2)) })
    }

    private fun addSlider(
        parent: LinearLayout, title: String, min: Float, max: Float, value: Float,
        fmt: (Float) -> String, onChange: (Float) -> Unit
    ) {
        val lab = label("$title: ${fmt(value)}", muted, 12f).apply { setPadding(0, dp(8), 0, 0) }
        val bar = SeekBar(this)
        bar.max = 1000
        bar.progress = (((value - min) / (max - min)) * 1000f).toInt().coerceIn(0, 1000)
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                if (!fromUser) return
                val v = min + (max - min) * p / 1000f
                lab.text = "$title: ${fmt(v)}"
                onChange(v)
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        parent.addView(lab)
        parent.addView(bar)
    }

    private fun addCheck(parent: LinearLayout, title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
        parent.addView(CheckBox(this).apply {
            text = title; setTextColor(white); isChecked = checked
            setOnCheckedChangeListener { _, v -> onChange(v) }
        })
    }

    private fun addSpinner(parent: LinearLayout, title: String, items: List<String>, selected: Int, onSelect: (Int) -> Unit) {
        parent.addView(label(title, muted, 12f).apply { setPadding(0, dp(10), 0, 0) })
        parent.addView(Spinner(this).apply {
            adapter = styledAdapter(items)
            setSelection(selected.coerceIn(0, items.size - 1))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) { onSelect(pos) }
                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        })
    }

    private fun addColors(parent: LinearLayout, title: String, current: Int, onPick: (Int) -> Unit) {
        parent.addView(label(title, muted, 12f).apply { setPadding(0, dp(10), 0, dp(4)) })
        val palette = listOf(
            Color.WHITE, Color.rgb(255, 235, 59), Color.rgb(34, 211, 238), Color.rgb(244, 114, 182),
            Color.rgb(74, 222, 128), Color.rgb(248, 113, 113), Color.rgb(251, 146, 60), Color.rgb(167, 139, 250), Color.BLACK
        )
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val buttons = mutableListOf<Button>()
        var chosen = current
        fun refresh() { buttons.forEachIndexed { i, b -> b.text = if (palette[i] == chosen) "✓" else "" } }
        palette.forEachIndexed { i, c ->
            val b = Button(this).apply {
                minWidth = 0; minimumWidth = 0; setPadding(0, 0, 0, 0)
                setTextColor(if (c == Color.WHITE || c == Color.rgb(255, 235, 59)) Color.BLACK else Color.WHITE)
                backgroundTintList = android.content.res.ColorStateList.valueOf(c)
                setOnClickListener { chosen = palette[i]; onPick(chosen); refresh() }
            }
            buttons.add(b)
            row.addView(b, LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(3) })
        }
        refresh()
        parent.addView(row)
    }

    private fun styledAdapter(items: List<String>) = object : ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, items) {
        init { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
            (super.getView(position, convertView, parent) as TextView).apply { setTextColor(white) }
        override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View =
            (super.getDropDownView(position, convertView, parent) as TextView).apply { setTextColor(white); setBackgroundColor(panel) }
    }

    // ---- export ----------------------------------------------------------------------------

    private fun startExport() {
        if (exporting) { cancelExport(); return }
        if (project.videos.isEmpty()) return
        val bad = project.videos.firstOrNull { it.lengthMs <= 0L }
        if (bad != null) { status.text = "Clip \"${bad.name}\" has an empty trim range or unreadable duration."; return }

        exporting = true
        exportButton.text = "Cancel export"
        exportProgress.visibility = View.VISIBLE
        exportProgress.isIndeterminate = true
        val frozen = Project.fromJson(project.toJson())
        status.text = "Preparing ${frozen.videos.size} clip(s)…"

        Thread {
            try {
                val reversed = HashMap<Long, File>()
                val toReverse = frozen.videos.filter { it.reverse }
                val dir = File(cacheDir, "reversed").apply { mkdirs() }
                toReverse.forEachIndexed { n, clip ->
                    if (!exporting) return@Thread
                    val f = File(dir, "rev_${clip.id}_${clip.trimStartMs}_${clip.trimEndMs}.mp4")
                    if (!f.exists() || f.length() == 0L) {
                        val tmp = File(dir, f.name + ".tmp")
                        ReverseRenderer.render(this, clip.uri, clip.trimStartMs, clip.trimEndMs, tmp, 720) { pct ->
                            runOnUiThread { status.text = "Reversing clip ${n + 1}/${toReverse.size}… $pct%" }
                        }
                        tmp.renameTo(f)
                    }
                    reversed[clip.id] = f
                }
                runOnUiThread { if (exporting) launchTransformer(frozen, reversed) }
            } catch (e: Exception) {
                runOnUiThread { failExport("Reverse failed: ${e.localizedMessage}") }
            }
        }.start()
    }

    private fun outputPresentation(p: Project): Presentation? {
        val shortSide = when (p.quality) { 1 -> 720; 2 -> 1080; else -> 0 }
        if (p.aspect == 0) return if (shortSide > 0) Presentation.createForShortSide(shortSide) else null
        val ratio = when (p.aspect) { 1 -> 16f / 9f; 2 -> 9f / 16f; 3 -> 1f; else -> 4f / 3f }
        val s = if (shortSide > 0) shortSide else 1080
        val w: Int
        val h: Int
        if (ratio >= 1f) { h = s; w = Math.round(s * ratio) } else { w = s; h = Math.round(s / ratio) }
        return Presentation.createForWidthAndHeight(w and 1.inv(), h and 1.inv(), Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP)
    }

    private fun buildVideoEffects(p: Project, i: Int, clip: VideoClip, clipStartMs: Long): List<Effect> {
        val fx = mutableListOf<Effect>()
        if (clip.cropL + clip.cropR + clip.cropT + clip.cropB > 0f) {
            fx.add(Crop(-1f + 2f * clip.cropL, 1f - 2f * clip.cropR, -1f + 2f * clip.cropB, 1f - 2f * clip.cropT))
        }
        if (clip.rotation != 0 || clip.flipH) {
            fx.add(
                ScaleAndRotateTransformation.Builder()
                    .setRotationDegrees(((360 - clip.rotation) % 360).toFloat())
                    .setScale(if (clip.flipH) -1f else 1f, 1f)
                    .build()
            )
        }
        outputPresentation(p)?.let { fx.add(it) }

        var sat = clip.saturation
        var contrast = clip.contrast
        val tint = mutableListOf<Effect>()
        when (clip.filter) {
            1 -> sat = -100f
            2 -> tint.add(StaticRgbMatrix(sepiaMatrix()))
            3 -> tint.add(RgbAdjustment.Builder().setRedScale(1.12f).setBlueScale(0.88f).build())
            4 -> tint.add(RgbAdjustment.Builder().setRedScale(0.9f).setBlueScale(1.12f).build())
            5 -> { sat += 35f; contrast += 0.12f }
            6 -> { sat -= 30f; contrast -= 0.1f; tint.add(RgbAdjustment.Builder().setRedScale(1.08f).setBlueScale(0.9f).build()) }
        }
        sat = sat.coerceIn(-100f, 100f)
        contrast = contrast.coerceIn(-1f, 1f)
        if (sat != 0f || clip.hue != 0f) fx.add(HslAdjustment.Builder().adjustSaturation(sat).adjustHue(clip.hue).build())
        if (contrast != 0f) fx.add(Contrast(contrast))
        if (clip.brightness != 0f) fx.add(Brightness(clip.brightness.coerceIn(-1f, 1f)))
        fx.addAll(tint)

        when (p.blur) {
            1 -> fx.add(GaussianBlur(4f))
            2 -> fx.add(GaussianBlur(10f))
            3 -> fx.add(GaussianBlur(20f))
        }

        val lenUs = clip.lengthMs * 1000L
        val introMotion = clip.transition == 2 || clip.transition == 3
        val transUs = minOf(clip.transitionMs, clip.lengthMs / 2) * 1000L
        if (clip.hasKeyframes || introMotion) {
            fx.add(
                ClipMotion(
                    lenUs, clip.kfScale0, clip.kfScale1, clip.kfX0, clip.kfX1, clip.kfY0, clip.kfY1,
                    if (introMotion) clip.transition else 0, if (introMotion) transUs else 0L
                )
            )
        }
        var fadeInMs = 0L
        var fadeOutMs = 0L
        if (clip.transition == 1) fadeInMs = minOf(clip.transitionMs, clip.lengthMs) / 2
        val next = p.videos.getOrNull(i + 1)
        if (next != null && next.transition == 1) fadeOutMs = minOf(next.transitionMs, clip.lengthMs) / 2
        if (fadeInMs > 0L || fadeOutMs > 0L) fx.add(FadeMatrix(lenUs, fadeInMs * 1000L, fadeOutMs * 1000L))

        val clipEndMs = clipStartMs + clip.lengthMs
        val overlays: List<TextureOverlay> = p.texts.mapNotNull { t ->
            val s = t.startMs.coerceAtLeast(0L)
            val e = s + t.durationMs.coerceAtLeast(0L)
            if (t.text.isBlank() || e <= clipStartMs || s >= clipEndMs) null
            else StyledCaptionOverlay(t, clipStartMs * 1000L)
        }
        if (overlays.isNotEmpty()) fx.add(OverlayEffect(overlays))
        return fx
    }

    private fun launchTransformer(p: Project, reversed: Map<Long, File>) {
        val output = File(cacheDir, "mikucut_export_${System.currentTimeMillis()}.mp4")
        exportOutput = output
        try {
            var offsetMs = 0L
            val items = p.videos.mapIndexed { i, clip ->
                val rev = reversed[clip.id]
                val media = MediaItem.Builder().setUri(if (rev != null) Uri.fromFile(rev) else clip.uri)
                if (rev == null) {
                    media.setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(clip.trimStartMs).setEndPositionMs(clip.trimEndMs).build()
                    )
                }
                val audioFx = mutableListOf<AudioProcessor>()
                if (clip.volume != 1f) audioFx.add(GainFadeAudioProcessor(clip.volume, 0L, 0L, 0L))
                val builder = EditedMediaItem.Builder(media.build())
                    .setEffects(Effects(audioFx, buildVideoEffects(p, i, clip, offsetMs)))
                if (clip.speed != 1f) builder.setSpeed(ConstantSpeed(clip.speed))
                offsetMs += clip.lengthMs
                builder.build()
            }
            val sequences = mutableListOf<EditedMediaItemSequence>()
            sequences.add(EditedMediaItemSequence.withAudioAndVideoFrom(items))

            val projectMs = p.totalMs()
            p.audios.forEach { a ->
                if (a.offsetMs >= projectMs) return@forEach
                val room = projectMs - a.offsetMs
                val startMs = a.trimStartMs
                val endMs = if (a.durationMs > 0) minOf(a.trimEndMs, startMs + room) else 0L
                val media = MediaItem.Builder().setUri(a.uri)
                if (a.durationMs > 0 && endMs > startMs) {
                    media.setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder().setStartPositionMs(startMs).setEndPositionMs(endMs).build()
                    )
                }
                val effectiveLen = if (a.durationMs > 0) endMs - startMs else 0L
                val processor = GainFadeAudioProcessor(a.volume, a.fadeInMs, a.fadeOutMs, effectiveLen)
                val item = EditedMediaItem.Builder(media.build())
                    .setEffects(Effects(listOf<AudioProcessor>(processor), emptyList<Effect>())).build()
                val sb = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO))
                if (a.offsetMs > 0L) sb.addGap(a.offsetMs * 1000L)
                sb.addItem(item)
                sequences.add(sb.build())
            }

            val composition = Composition.Builder(sequences).build()
            transformer = Transformer.Builder(this)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        runOnUiThread {
                            try {
                                val saved = saveToGallery(output)
                                status.text = "Export complete · ${p.videos.size} video clip(s) · Saved to Movies/MikuCut"
                                Toast.makeText(this@MainActivity, "Video exported successfully", Toast.LENGTH_LONG).show()
                                if (saved != null) shareVideo(saved)
                            } catch (e: Exception) {
                                status.text = "Export finished, but saving failed: ${e.localizedMessage}"
                            } finally {
                                output.delete()
                                endExportUi()
                            }
                        }
                    }

                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                        runOnUiThread { failExport("Export failed: ${exportException.errorCodeName}. Try a lower resolution or check the source clips.") }
                    }
                }).build()
            transformer?.start(composition, output.absolutePath)
            status.text = "Exporting ${p.videos.size} clip(s), ${p.audios.size} audio track(s), ${p.texts.size} text item(s)…"
            handler.postDelayed(progressPoller, 400L)
        } catch (e: Exception) {
            failExport("Could not start export: ${e.localizedMessage}")
        }
    }

    private val progressPoller = object : Runnable {
        override fun run() {
            val t = transformer
            if (!exporting || t == null) return
            if (t.getProgress(progressHolder) == Transformer.PROGRESS_STATE_AVAILABLE) {
                exportProgress.isIndeterminate = false
                exportProgress.progress = progressHolder.progress
                status.text = "Exporting… ${progressHolder.progress}%"
            }
            handler.postDelayed(this, 400L)
        }
    }

    private fun endExportUi() {
        exporting = false
        handler.removeCallbacks(progressPoller)
        exportProgress.visibility = View.GONE
        exportButton.text = "Export video"
        afterChange()
    }

    private fun failExport(message: String) {
        status.text = message
        exportOutput?.delete()
        endExportUi()
    }

    private fun cancelExport() {
        transformer?.cancel()
        exportOutput?.delete()
        status.text = "Export cancelled."
        endExportUi()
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
        contentResolver.openOutputStream(uri)?.use { out -> FileInputStream(source).use { input -> input.copyTo(out) } }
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

    // ---- small helpers ---------------------------------------------------------------------

    private fun takePerm(uri: Uri) {
        try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
    }

    private fun displayName(uri: Uri, fallback: String): String {
        val name = try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (_: Exception) { null }
        return name ?: fallback
    }

    private fun readDuration(uri: Uri): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(this, uri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (_: Exception) { 0L } finally { try { retriever.release() } catch (_: Exception) {} }
    }

    private fun formatTime(ms: Long): String {
        val seconds = ms.coerceAtLeast(0L) / 1000L
        return "%02d:%02d".format(seconds / 60, seconds % 60)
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
}
