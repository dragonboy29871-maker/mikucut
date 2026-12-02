package com.mikucut.editor

import android.content.ContentValues
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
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

private class Tool(val icon: String, val label: String, val action: () -> Unit)

@UnstableApi
class MainActivity : AppCompatActivity() {
    private var bg = Color.rgb(11, 17, 30)
    private var panel = Color.rgb(22, 31, 51)
    private var barBg = Color.rgb(14, 21, 37)
    private var purple = Color.rgb(255, 107, 157)
    private var accent = Color.rgb(93, 225, 215)
    private var white = Color.rgb(226, 236, 235)
    private var muted = Color.rgb(168, 189, 187)
    private var chipBg = Color.rgb(32, 44, 71)
    private var themeName = "Miku Cyan"

    private lateinit var store: ProjectStore
    private var project = Project("", "")
    private var selKind = -1             // -1 none, 0 video, 1 audio, 2 text
    private var selIndex = -1
    private val undoStack = ArrayDeque<String>()
    private val redoStack = ArrayDeque<String>()
    private var dragSnapshot: String? = null
    private var playheadMs = 0L

    private var player: ExoPlayer? = null
    // Each imported music clip has its own preview player so it can overlap video
    // audio and other music clips without inheriting the video mute state.
    private val audioPreviewPlayers = linkedMapOf<Long, ExoPlayer>()
    private var audioPreviewKey = ""
    private var previewKey = ""
    private var pendingSeekMs = -1L
    private var transformer: Transformer? = null
    private var exporting = false
    private var exportOutput: File? = null
    private val handler = Handler(Looper.getMainLooper())
    private val progressHolder = ProgressHolder()

    private lateinit var playerView: PlayerView
    private lateinit var previewText: FrameLayout
    private lateinit var projectLabel: TextView
    private lateinit var resButton: TextView
    private lateinit var exportButton: TextView
    private lateinit var exportProgress: ProgressBar
    private lateinit var timeLabel: TextView
    private lateinit var status: TextView
    private lateinit var playButton: TextView
    private lateinit var undoButton: TextView
    private lateinit var redoButton: TextView
    private lateinit var timelineView: TimelineView
    private lateinit var toolRow: LinearLayout
    private var lastPreviewW = 0
    private var lastPreviewH = 0

    // ---- pickers ---------------------------------------------------------------------------

    private val pickVideos = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@registerForActivityResult
        mutate {
            uris.forEach { uri ->
                takePerm(uri)
                project.videos.add(VideoClip(System.nanoTime(), uri, displayName(uri, "Video ${project.videos.size + 1}"), readDuration(uri)))
            }
            selKind = -1; selIndex = -1
        }
        say("${uris.size} clip(s) added.")
    }

    private val pickAudio = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@registerForActivityResult
        mutate {
            uris.forEach { uri ->
                takePerm(uri)
                project.audios.add(AudioClip(System.nanoTime(), uri, displayName(uri, "Audio ${project.audios.size + 1}"), readDuration(uri), offsetMs = playheadMs))
            }
            selKind = 1; selIndex = project.audios.size - 1
        }
        say("${uris.size} audio clip(s) added at the playhead.")
    }

    // ---- lifecycle -------------------------------------------------------------------------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        themeName = getSharedPreferences("mikucut_meta", MODE_PRIVATE).getString("theme", "Miku Cyan") ?: "Miku Cyan"
        applyPalette(themeName)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        store = ProjectStore(File(filesDir, "projects"))
        buildInterface()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (selKind >= 0) { selectNone() } else { isEnabled = false; onBackPressedDispatcher.onBackPressed() }
            }
        })
        loadInitialProject()
    }

    override fun onPause() {
        if (project.id.isNotEmpty()) persistSafe()
        super.onPause()
    }

    override fun onStop() {
        super.onStop()
        player?.pause()
        audioPreviewPlayers.values.forEach { it.pause() }
        handler.removeCallbacks(ticker)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        playerView.player = null
        player?.release()
        player = null
        releaseAudioPreviewPlayers()
        transformer?.cancel()
        super.onDestroy()
    }

    // ---- interface -------------------------------------------------------------------------

    private fun rounded(color: Int, radiusDp: Int) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radiusDp).toFloat()
    }

    private fun chip(text: String, bgColor: Int, fg: Int, action: () -> Unit) = TextView(this).apply {
        this.text = text; setTextColor(fg); textSize = 14f
        gravity = Gravity.CENTER
        setPadding(dp(14), dp(7), dp(14), dp(7))
        background = rounded(bgColor, 10)
        isClickable = true
        setOnClickListener { action() }
    }

    private fun iconText(glyph: String, sizeSp: Float, action: () -> Unit) = TextView(this).apply {
        text = glyph; setTextColor(white); textSize = sizeSp
        gravity = Gravity.CENTER
        setPadding(dp(12), dp(6), dp(12), dp(6))
        minimumWidth = dp(44); minimumHeight = dp(44)
        background = rounded(panel, 12)
        isClickable = true
        setOnClickListener { action() }
    }

    private fun buildInterface() {
        // Android reports dimensions in dp, so the UI follows the device's actual
        // density-independent size rather than assuming one fixed pixel resolution.
        val config = resources.configuration
        val widthDp = config.screenWidthDp.takeIf { it > 0 } ?: (resources.displayMetrics.widthPixels / resources.displayMetrics.density).toInt()
        val heightDp = config.screenHeightDp.takeIf { it > 0 } ?: (resources.displayMetrics.heightPixels / resources.displayMetrics.density).toInt()
        val landscape = config.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        val tablet = widthDp >= 600
        val compact = widthDp < 380
        val shortScreen = heightDp < 600
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(bg) }

        // top bar
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(12), dp(6)); setBackgroundColor(bg)
        }
        top.addView(iconText("☰", 22f) { showProjects() })
        projectLabel = TextView(this).apply { setTextColor(muted); textSize = 13f; isClickable = true; setOnClickListener { showProjects() } }
        top.addView(projectLabel, LinearLayout.LayoutParams(0, -2, 1f).apply {
            marginStart = dp(if (compact) 6 else 10)
            marginEnd = dp(if (compact) 4 else 8)
        })
        projectLabel.maxLines = 1
        projectLabel.ellipsize = android.text.TextUtils.TruncateAt.END
        top.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        resButton = chip("1080p ▾", chipBg, white) { resolutionDialog() }
        if (compact) resButton.textSize = 11f
        top.addView(resButton, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(if (compact) 5 else 10) })
        exportButton = chip("Export", accent, Color.BLACK) { startExport() }.apply { setTypeface(typeface, Typeface.BOLD) }
        top.addView(exportButton)
        root.addView(top, LinearLayout.LayoutParams(-1, dp(if (compact) 46 else 52)))

        exportProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; visibility = View.GONE }
        root.addView(exportProgress, LinearLayout.LayoutParams(-1, dp(4)))

        // preview
        val previewArea = FrameLayout(this).apply { setBackgroundColor(bg) }
        playerView = PlayerView(this).apply { useController = false; setBackgroundColor(Color.BLACK); setShutterBackgroundColor(Color.BLACK) }
        previewArea.addView(playerView, FrameLayout.LayoutParams(-1, -1))
        previewText = FrameLayout(this)
        previewText.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            if (v.width != lastPreviewW || v.height != lastPreviewH) {
                lastPreviewW = v.width; lastPreviewH = v.height
                v.post { updatePreviewText() }
            }
        }
        previewArea.addView(previewText, FrameLayout.LayoutParams(-1, -1))
        root.addView(previewArea, LinearLayout.LayoutParams(-1, 0, 1f))

        // controls row: time/status | play | undo/redo
        val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), 0, dp(8), 0) }
        val left = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        timeLabel = TextView(this).apply { setTextColor(white); textSize = 12f; text = "00:00 / 00:00" }
        status = TextView(this).apply { setTextColor(muted); textSize = 11f; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(dp(14), 0, 0, 0) }
        left.addView(timeLabel); left.addView(status, LinearLayout.LayoutParams(0, -2, 1f))
        controls.addView(left, LinearLayout.LayoutParams(0, -2, 1f))
        playButton = iconText("▶", 26f) { togglePlay() }
        controls.addView(playButton)
        val right = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END or Gravity.CENTER_VERTICAL }
        undoButton = iconText("↶", 22f) { undo() }
        redoButton = iconText("↷", 22f) { redo() }
        right.addView(undoButton); right.addView(redoButton)
        controls.addView(right, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(controls, LinearLayout.LayoutParams(-1, dp(46)))

        // timeline
        timelineView = TimelineView(this)
        timelineView.setThemeColors(panel, barBg, chipBg, Color.rgb(54, 75, 105), Color.rgb(24, 120, 104), Color.rgb(160, 110, 40), accent)
        timelineView.onSelect = { kind, idx -> selKind = kind; selIndex = idx; refreshToolbar() }
        timelineView.onDragBegin = { dragSnapshot = snapshot() }
        timelineView.onDragEnd = { kind, idx ->
            selKind = kind; selIndex = idx
            dragSnapshot?.let { commit(it) }
            dragSnapshot = null
        }
        timelineView.onSeek = { ms -> player?.pause(); setPlayhead(ms, true) }
        timelineView.onAddVideo = { pickVideos.launch(arrayOf("video/*")) }
        timelineView.onAddAudio = { pickAudio.launch(arrayOf("audio/*")) }
        timelineView.onAddText = { addTextClip() }
        timelineView.onMute = { toggleMute() }
        timelineView.onTransition = { idx -> transitionDialog(idx) }
        val wideLayout = landscape || tablet
        val timelineHeight = when {
            shortScreen -> 132
            tablet && landscape -> 190
            landscape -> 164
            tablet -> 190
            else -> 184
        }
        root.addView(timelineView, LinearLayout.LayoutParams(-1, dp(timelineHeight)))

        // bottom tool strip
        val toolScroll = HorizontalScrollView(this).apply { setBackgroundColor(barBg); isHorizontalScrollBarEnabled = false }
        toolRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        toolScroll.addView(toolRow, FrameLayout.LayoutParams(-2, -1))
        root.addView(toolScroll, LinearLayout.LayoutParams(-1, dp(when { shortScreen -> 56; tablet -> 64; compact -> 62; else -> 68 })))

        setContentView(root)
    }

    private fun setTools(tools: List<Tool>) {
        toolRow.removeAllViews()
        tools.forEach { t ->
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                background = rounded(chipBg, 12)
                setPadding(dp(3), dp(4), dp(3), dp(4))
                minimumHeight = dp(48)
                isClickable = true
                setOnClickListener { t.action() }
            }
            item.addView(TextView(this).apply { text = t.icon; setTextColor(accent); textSize = 21f; gravity = Gravity.CENTER })
            item.addView(TextView(this).apply { text = t.label; setTextColor(white); textSize = 10.5f; gravity = Gravity.CENTER; maxLines = 1 })
            val widthDp = resources.configuration.screenWidthDp.takeIf { it > 0 } ?: (resources.displayMetrics.widthPixels / resources.displayMetrics.density).toInt()
            val wide = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE || widthDp >= 600
            val itemWidth = when { widthDp < 380 -> 68; widthDp >= 840 -> 88; wide -> 82; else -> 76 }
            toolRow.addView(item, LinearLayout.LayoutParams(dp(itemWidth), -1).apply { setMargins(dp(3), dp(6), dp(3), dp(6)) })
        }
    }

    private fun refreshToolbar() {
        setTools(when (selKind) {
            0 -> clipTools()
            1 -> audioTools()
            2 -> textTools()
            else -> rootTools()
        })
    }

    private fun backTool() = Tool("‹", "Back") { selectNone() }

    private fun rootTools() = listOf(
        Tool("✂", "Edit") { selectClipAtPlayhead() },
        Tool("♫", "Audio") { pickAudio.launch(arrayOf("audio/*")) },
        Tool("T", "Text") { addTextClip() },
        Tool("◎", "Filters") { withClip { filtersDialog(it) } },
        Tool("☼", "Adjust") { withClip { adjustDialog(it) } },
        Tool("⇄", "Transitions") { withClip { transitionDialog(it) } },
        Tool("◈", "Animation") { withClip { keyframeDialog(it) } },
        Tool("▭", "Aspect ratio") { aspectDialog() },
        Tool("✦", "Effects") { effectsDialog() },
        Tool("▤", "Projects") { showProjects() },
        Tool("⚙", "Appearance") { appearanceDialog() }
    )

    private fun clipTools() = listOf(
        backTool(),
        Tool("✂", "Split") { splitAtPlayhead() },
        Tool("⇤⇥", "Trim") { trimSelected() },
        Tool("⏱", "Speed") { withClip { speedDialog(it) } },
        Tool("🔊", "Volume") { withClip { volumeDialog(it) } },
        Tool("⟲", "Reverse") { toggleReverse() },
        Tool("⟳", "Rotate") { rotateSelected() },
        Tool("⇋", "Mirror") { mirrorSelected() },
        Tool("⛶", "Crop") { withClip { cropDialog(it) } },
        Tool("◎", "Filters") { withClip { filtersDialog(it) } },
        Tool("☼", "Adjust") { withClip { adjustDialog(it) } },
        Tool("⇄", "Transition") { withClip { transitionDialog(it) } },
        Tool("◈", "Animation") { withClip { keyframeDialog(it) } },
        Tool("🗑", "Delete") { deleteSelected() }
    )

    private fun audioTools() = listOf(
        backTool(),
        Tool("🔊", "Volume") { audioDialog("Volume") { b, a -> addSlider(b, "Volume", 0f, 2f, a.volume, { "${(it * 100).toInt()}%" }) { a.volume = it } } },
        Tool("◢", "Fade") { audioDialog("Fade") { b, a ->
            val maxFade = minOf(10f, a.displayLengthMs / 1000f)
            addSlider(b, "Fade in", 0f, maxFade, a.fadeInMs / 1000f, { "%.1fs".format(it) }) { a.fadeInMs = (it * 1000f).toLong() }
            addSlider(b, "Fade out", 0f, maxFade, a.fadeOutMs / 1000f, { "%.1fs".format(it) }) { a.fadeOutMs = (it * 1000f).toLong() }
        } },
        Tool("⇤⇥", "Trim & start") { audioDialog("Trim & start") { b, a ->
            val maxStart = maxOf(project.totalMs(), a.offsetMs, 1000L) / 1000f
            addSlider(b, "Start position", 0f, maxStart, a.offsetMs / 1000f, { "%.1fs".format(it) }) { a.offsetMs = (it * 1000f).toLong() }
            if (a.durationMs > 0) {
                addSlider(b, "Trim start", 0f, a.durationMs / 1000f, a.trimStartMs / 1000f, { "%.1fs".format(it) }) { v ->
                    a.trimStartMs = (v * 1000f).toLong().coerceAtMost(a.trimEndMs - 500L).coerceAtLeast(0L)
                }
                addSlider(b, "Trim end", 0f, a.durationMs / 1000f, a.trimEndMs / 1000f, { "%.1fs".format(it) }) { v ->
                    a.trimEndMs = (v * 1000f).toLong().coerceAtLeast(a.trimStartMs + 500L).coerceAtMost(a.durationMs)
                }
            }
            b.addView(label("Audio longer than the video is cut at the end of the video.", muted, 10f).apply { setPadding(0, dp(10), 0, 0) })
        } },
        Tool("🗑", "Delete") { deleteSelected() }
    )

    private fun textTools() = listOf(
        backTool(),
        Tool("✎", "Edit") { textDialog("Text") { b, t ->
            val field = EditText(this).apply {
                setText(t.text); hint = "Text to display"; setTextColor(white); setHintTextColor(muted); setSingleLine(true)
                doAfterTextChanged { t.text = it?.toString() ?: "" }
            }
            b.addView(field)
            val maxStart = maxOf(project.totalMs(), t.startMs, 1000L) / 1000f
            addSlider(b, "Start", 0f, maxStart, t.startMs / 1000f, { "%.1fs".format(it) }) { t.startMs = (it * 1000f).toLong() }
            addSlider(b, "Duration", 0.3f, 30f, t.durationMs / 1000f, { "%.1fs".format(it) }) { t.durationMs = (it * 1000f).toLong() }
        } },
        Tool("Aa", "Style") { textDialog("Style") { b, t ->
            addSpinner(b, "Font", FONT_NAMES, t.font) { t.font = it }
            addCheck(b, "Bold", t.bold) { t.bold = it }
            addCheck(b, "Italic", t.italic) { t.italic = it }
            addCheck(b, "Dark background box", t.box) { t.box = it }
            addColors(b, "Colour", t.color) { t.color = it }
            addSlider(b, "Size", 0.2f, 3f, t.size, { "%.2f".format(it) }) { t.size = it }
            b.addView(label("Text is a single line; shrink Size if it runs off the frame.", muted, 10f).apply { setPadding(0, dp(10), 0, 0) })
        } },
        Tool("⌖", "Position") { textDialog("Position") { b, t ->
            addSlider(b, "Horizontal", -0.95f, 0.95f, t.posX, { "%.2f".format(it) }) { t.posX = it }
            addSlider(b, "Vertical (top = +)", -0.95f, 0.95f, t.posY, { "%.2f".format(it) }) { t.posY = it }
        } },
        Tool("◈", "Animation") { textDialog("Animation") { b, t -> addSpinner(b, "Animation", TEXT_ANIM_NAMES, t.anim) { t.anim = it } } },
        Tool("🗑", "Delete") { deleteSelected() }
    )

    private fun applyPalette(name: String) {
        themeName = name
        val palette = when (name) {
            "Sakura" -> intArrayOf(Color.rgb(18, 15, 27), Color.rgb(39, 27, 46), Color.rgb(25, 19, 34), Color.rgb(255, 158, 191), Color.rgb(255, 107, 157), Color.rgb(250, 239, 247), Color.rgb(190, 158, 184), Color.rgb(65, 42, 66))
            "Ocean Blue" -> intArrayOf(Color.rgb(8, 17, 31), Color.rgb(19, 37, 61), Color.rgb(12, 27, 47), Color.rgb(111, 180, 255), Color.rgb(62, 150, 255), Color.rgb(231, 242, 255), Color.rgb(155, 180, 207), Color.rgb(31, 55, 83))
            "Classic Dark" -> intArrayOf(Color.rgb(18, 18, 18), Color.rgb(30, 30, 33), Color.rgb(22, 22, 24), Color.rgb(167, 139, 250), Color.rgb(0, 208, 240), Color.rgb(245, 245, 250), Color.rgb(160, 160, 175), Color.rgb(44, 44, 48))
            else -> intArrayOf(Color.rgb(11, 17, 30), Color.rgb(22, 31, 51), Color.rgb(14, 21, 37), Color.rgb(255, 107, 157), Color.rgb(93, 225, 215), Color.rgb(226, 236, 235), Color.rgb(168, 189, 187), Color.rgb(32, 44, 71))
        }
        bg = palette[0]; panel = palette[1]; barBg = palette[2]; purple = palette[3]
        accent = palette[4]; white = palette[5]; muted = palette[6]; chipBg = palette[7]
    }

    private fun appearanceDialog() {
        val choices = listOf("Miku Cyan", "Ocean Blue", "Sakura", "Classic Dark")
        makeDialog("Appearance & layout", false, {}, { body ->
            body.addView(label("Choose a colour theme", muted, 12f).apply { setPadding(0, dp(8), 0, dp(6)) })
            choices.forEach { choice ->
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(8), dp(8), dp(8)) }
                val swatch = View(this).apply { background = rounded(when (choice) { "Sakura" -> Color.rgb(255,107,157); "Ocean Blue" -> Color.rgb(111,180,255); "Classic Dark" -> Color.rgb(167,139,250); else -> Color.rgb(93,225,215) }, 20) }
                row.addView(swatch, LinearLayout.LayoutParams(dp(28), dp(28)))
                row.addView(TextView(this).apply { text = choice + if (choice == themeName) "  ✓" else ""; setTextColor(white); textSize = 15f; setPadding(dp(12), 0, 0, 0) })
                row.isClickable = true
                row.setOnClickListener {
                    getSharedPreferences("mikucut_meta", MODE_PRIVATE).edit().putString("theme", choice).apply()
                    applyPalette(choice)
                    window.statusBarColor = bg; window.navigationBarColor = bg
                    buildInterface()
                    afterChange()
                    say("$choice theme applied.")
                }
                body.addView(row)
            }
            body.addView(label("Layout adapts automatically to phone, tablet and landscape screen sizes. Rotate your device to switch workspace proportions.", muted, 11f).apply { setPadding(0, dp(12), 0, 0) })
        })
    }

    private fun say(msg: String) { status.text = msg }

    // ---- project load / save ---------------------------------------------------------------

    private fun loadInitialProject() {
        val meta = getSharedPreferences("mikucut_meta", MODE_PRIVATE)
        var p = meta.getString("current", null)?.let { store.load(it) }
        if (p == null && store.list().isEmpty()) p = migrateLegacy()
        if (p == null) p = store.list().firstOrNull()?.let { store.load(it.id) }
        if (p == null) p = store.create("Project 1")
        project = p
        selKind = -1; selIndex = -1
        applyProjectToUi()
    }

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
        projectLabel.text = project.name
        previewKey = ""
        playheadMs = 0L
        afterChange()
    }

    private fun openProject(id: String) {
        persistSafe()
        val p = store.load(id) ?: run { say("Could not open that project."); return }
        project = p
        selKind = -1; selIndex = -1
        applyProjectToUi()
        say("Project \"${project.name}\" opened.")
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
        say("Undone.")
    }

    private fun redo() {
        val s = redoStack.removeLastOrNull() ?: return
        undoStack.addLast(snapshot())
        restoreSnapshot(s)
        say("Redone.")
    }

    private fun clampSelection() {
        if (selKind < 0) { selIndex = -1; return }
        val size = when (selKind) { 0 -> project.videos.size; 1 -> project.audios.size; else -> project.texts.size }
        if (size == 0) { selKind = -1; selIndex = -1 } else selIndex = selIndex.coerceIn(0, size - 1)
    }

    private fun afterChange() {
        clampSelection()
        persistSafe()
        timelineView.project = project
        timelineView.selKind = selKind
        timelineView.selIndex = selIndex
        timelineView.videoMuted = project.videos.isNotEmpty() && project.videos.all { it.volume == 0f }
        playheadMs = playheadMs.coerceIn(0L, project.totalMs())
        timelineView.playheadMs = playheadMs
        timelineView.refresh()
        ensurePreview()
        ensureAudioPreview()
        refreshToolbar()
        updateTime()
        updatePreviewText()
        resButton.text = when (project.quality) { 1 -> "720p ▾"; 2 -> "1080p ▾"; else -> "Source ▾" }
        exportButton.alpha = if (project.videos.isEmpty() && !exporting) 0.45f else 1f
        undoButton.alpha = if (undoStack.isEmpty()) 0.35f else 1f
        redoButton.alpha = if (redoStack.isEmpty()) 0.35f else 1f
    }

    private fun selectNone() { selKind = -1; selIndex = -1; timelineView.selKind = -1; timelineView.selIndex = -1; timelineView.invalidate(); refreshToolbar() }

    // ---- preview / playhead ----------------------------------------------------------------

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            playButton.text = if (isPlaying) "❚❚" else "▶"
            if (isPlaying) handler.post(ticker) else audioPreviewPlayers.values.forEach { it.pause() }
        }
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val e = player ?: return
            project.videos.getOrNull(e.currentMediaItemIndex)?.let {
                e.setPlaybackSpeed(it.speed)
                e.volume = it.volume.coerceIn(0f, 1f)
            }
        }
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY && pendingSeekMs >= 0L) {
                val ms = pendingSeekMs
                pendingSeekMs = -1L
                seekPreview(ms)
            }
        }
        override fun onVideoSizeChanged(videoSize: VideoSize) { updatePreviewText() }
    }

    private val ticker = object : Runnable {
        override fun run() {
            val exo = player
            if (exo == null || !exo.isPlaying) return
            val idx = exo.currentMediaItemIndex
            project.videos.getOrNull(idx)?.let { c ->
                // Video mute is per active source clip, never a global project mute.
                exo.volume = c.volume.coerceIn(0f, 1f)
                setPlayhead(startOf(idx) + (exo.currentPosition / c.speed).toLong(), false)
            }
            syncAudioPreview(playheadMs, true)
            handler.postDelayed(this, 33L)
        }
    }

    private fun startOf(i: Int): Long = project.videos.take(i).sumOf { it.lengthMs }

    private fun locate(ms: Long): Pair<Int, Long>? {
        var s = 0L
        project.videos.forEachIndexed { i, c ->
            val e = s + c.lengthMs
            if (ms < e || i == project.videos.lastIndex) return Pair(i, (ms - s).coerceIn(0L, c.lengthMs))
            s = e
        }
        return null
    }

    private fun ensurePreview() {
        val vids = project.videos
        if (vids.isEmpty()) {
            player?.release(); player = null; playerView.player = null; previewKey = ""
            playButton.text = "▶"
            return
        }

        locate(playheadMs)?.let { (index, _) ->
            player?.volume = vids[index].volume.coerceIn(0f, 1f)
        }
        val key = vids.joinToString("|") { "${it.id}:${it.trimStartMs}:${it.trimEndMs}:${it.speed}:${it.uri}" }
        if (key == previewKey && player != null) return
        previewKey = key
        val items = vids.map { c ->
            val b = MediaItem.Builder().setUri(c.uri)
            if (c.durationMs > 0 && c.trimEndMs > c.trimStartMs) {
                b.setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder().setStartPositionMs(c.trimStartMs).setEndPositionMs(c.trimEndMs).build()
                )
            }
            b.build()
        }
        player?.release()
        player = ExoPlayer.Builder(this).build().also { exo ->
            exo.volume = vids.firstOrNull()?.volume?.coerceIn(0f, 1f) ?: 1f
            playerView.player = exo
            exo.addListener(playerListener)
            exo.setMediaItems(items)
            exo.prepare()
            exo.playWhenReady = false
        }
        pendingSeekMs = playheadMs
        seekPreview(playheadMs)
    }

    private fun seekPreview(ms: Long) {
        val exo = player ?: return
        val loc = locate(ms) ?: return
        val clip = project.videos[loc.first]
        exo.setPlaybackSpeed(clip.speed)
        exo.volume = clip.volume.coerceIn(0f, 1f)
        exo.seekTo(loc.first, (loc.second * clip.speed).toLong())
        syncAudioPreview(ms, false)
    }

    private fun setPlayhead(ms: Long, seek: Boolean) {
        playheadMs = ms.coerceIn(0L, project.totalMs())
        timelineView.playheadMs = playheadMs
        timelineView.invalidate()
        if (seek) seekPreview(playheadMs)
        updateTime()
        updatePreviewText()
    }

    private fun togglePlay() {
        val exo = player ?: return
        if (exo.isPlaying) {
            exo.pause()
            audioPreviewPlayers.values.forEach { it.pause() }
            handler.removeCallbacks(ticker)
        } else {
            if (playheadMs >= project.totalMs() - 50L) setPlayhead(0L, true)
            syncAudioPreview(playheadMs, false)
            exo.play()
        }
    }

    private fun releaseAudioPreviewPlayers() {
        audioPreviewPlayers.values.forEach { it.release() }
        audioPreviewPlayers.clear()
        audioPreviewKey = ""
    }

    /** Build independent players for imported audio clips; these are mixed by Android's audio output. */
    private fun ensureAudioPreview() {
        val key = project.audios.joinToString("|") {
            "${it.id}:${it.uri}:${it.trimStartMs}:${it.trimEndMs}:${it.volume}:${it.fadeInMs}:${it.fadeOutMs}"
        }
        if (key == audioPreviewKey) {
            syncAudioPreview(playheadMs, false)
            return
        }
        releaseAudioPreviewPlayers()
        audioPreviewKey = key
        project.audios.forEach { clip ->
            val audioPlayer = ExoPlayer.Builder(this).build()
            audioPlayer.volume = clip.volume.coerceIn(0f, 1f)
            audioPlayer.setMediaItem(MediaItem.fromUri(clip.uri))
            audioPlayer.prepare()
            audioPlayer.playWhenReady = false
            audioPreviewPlayers[clip.id] = audioPlayer
        }
        syncAudioPreview(playheadMs, false)
    }

    /**
     * Align each audio source to the project playhead. Audio clips are independent
     * players, so overlapping music clips mix naturally and never share video mute.
     */
    private fun syncAudioPreview(ms: Long, correctDrift: Boolean) {
        audioPreviewPlayers.forEach { (id, audioPlayer) ->
            val clip = project.audios.firstOrNull { it.id == id } ?: return@forEach
            val localMs = ms - clip.offsetMs
            val active = localMs >= 0L && (clip.lengthMs <= 0L || localMs < clip.lengthMs)
            if (!active) {
                if (audioPlayer.isPlaying) audioPlayer.pause()
                return@forEach
            }
            val sourcePosition = clip.trimStartMs + localMs
            val duration = if (clip.durationMs > 0L) clip.durationMs else Long.MAX_VALUE
            if (sourcePosition >= duration) {
                if (audioPlayer.isPlaying) audioPlayer.pause()
                return@forEach
            }
            audioPlayer.volume = clip.volume.coerceIn(0f, 1f)
            val target = sourcePosition.coerceAtLeast(0L)
            val delta = kotlin.math.abs(audioPlayer.currentPosition - target)
            if (!audioPlayer.isPlaying || (!correctDrift || delta > 180L)) {
                if (delta > 80L || audioPlayer.currentPosition == 0L) audioPlayer.seekTo(target)
            }
            if (player?.isPlaying == true) audioPlayer.play() else audioPlayer.pause()
        }
    }

    private fun updateTime() { timeLabel.text = "${formatTime(playheadMs)} / ${formatTime(project.totalMs())}" }

    /** Approximate on-screen preview of text items (font, colour, size, position, box). Animations are export-only. */
    private fun updatePreviewText() {
        if (!::previewText.isInitialized) return
        previewText.removeAllViews()
        val w = previewText.width
        val h = previewText.height
        if (w == 0 || h == 0) return
        val vs = player?.videoSize
        val vw = vs?.width ?: 0
        val vh = vs?.height ?: 0
        val frameW: Float
        val frameH: Float
        if (vw > 0 && vh > 0) {
            val s = minOf(w.toFloat() / vw, h.toFloat() / vh); frameW = vw * s; frameH = vh * s
        } else { frameW = w.toFloat(); frameH = h.toFloat() }
        val shortSide = when (project.quality) {
            1 -> 720f; 2 -> 1080f
            else -> if (vw > 0 && vh > 0) minOf(vw, vh).toFloat() else 720f
        }
        project.texts.forEach { t ->
            if (t.text.isBlank() || playheadMs < t.startMs || playheadMs >= t.startMs + t.durationMs) return@forEach
            val style = (if (t.bold) Typeface.BOLD else 0) or (if (t.italic) Typeface.ITALIC else 0)
            val tv = TextView(this).apply {
                text = t.text.replace('\n', ' ')
                setTextColor(t.color)
                setTextSize(TypedValue.COMPLEX_UNIT_PX, (t.size * 100f / shortSide * minOf(frameW, frameH)).coerceAtLeast(6f))
                typeface = Typeface.create(FONT_FAMILIES.getOrElse(t.font) { "sans-serif" }, style)
                if (t.box) setBackgroundColor(Color.argb(170, 0, 0, 0))
                setSingleLine(true)
                translationX = t.posX * frameW / 2f
                translationY = -t.posY * frameH / 2f
            }
            previewText.addView(tv, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        }
    }

    // ---- editing actions -------------------------------------------------------------------

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun selectClipAtPlayhead() {
        val idx = locate(playheadMs)?.first
        if (idx == null) { toast("Add a video first."); return }
        selKind = 0; selIndex = idx
        timelineView.selKind = 0; timelineView.selIndex = idx; timelineView.invalidate()
        refreshToolbar()
    }

    /** Runs [block] with the selected video clip, or the clip under the playhead. */
    private fun withClip(block: (Int) -> Unit) {
        val idx = if (selKind == 0 && selIndex in project.videos.indices) selIndex else locate(playheadMs)?.first
        if (idx == null) { toast("Add a video first."); return }
        block(idx)
    }

    private fun splitAtPlayhead() {
        val loc = locate(playheadMs)
        if (loc == null) { toast("Add a video first."); return }
        val idx = loc.first
        val clip = project.videos[idx]
        val localMs = loc.second
        if (localMs <= 100L || localMs >= clip.lengthMs - 100L) { toast("Move the playhead inside a clip to split it."); return }
        val splitSrc = clip.trimStartMs + (localMs * clip.speed).toLong()
        mutate {
            val right = clip.copy(id = System.nanoTime(), name = clip.name + " (split)", trimStartMs = splitSrc, transition = 0)
            clip.trimEndMs = splitSrc
            project.videos.add(idx + 1, right)
            selKind = 0; selIndex = idx
        }
        say("Clip split at the playhead.")
    }

    /** Trim relative to the playhead: cut everything before it, or everything after it, in the clip under it. */
    private fun trimSelected() {
        val loc = locate(playheadMs)
        if (loc == null) { toast("Add a video first."); return }
        val idx = loc.first
        val clip = project.videos[idx]
        val before = snapshot()
        var info: TextView? = null
        makeDialog("Trim ${clip.name}", false, { commit(before) }) { b ->
            b.addView(label("Move the white playhead line to where you want to cut, then choose:", muted, 12f))
            fun cutPos(): Long? {
                val l = locate(playheadMs) ?: return null
                if (l.first != idx) return null
                val srcPos = clip.trimStartMs + (l.second * clip.speed).toLong()
                return if (srcPos > clip.trimStartMs + 100L && srcPos < clip.trimEndMs - 100L) srcPos else null
            }
            b.addView(chip("Trim start  (remove everything before the playhead)", chipBg, white) {
                val pos = cutPos()
                if (pos == null) { toast("Put the playhead inside this clip first.") } else {
                    clip.trimStartMs = pos
                    info?.text = "Start trimmed to ${formatTime(pos)} of the source."
                }
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
            b.addView(chip("Trim end  (remove everything after the playhead)", chipBg, white) {
                val pos = cutPos()
                if (pos == null) { toast("Put the playhead inside this clip first.") } else {
                    clip.trimEndMs = pos
                    info?.text = "End trimmed to ${formatTime(pos)} of the source."
                }
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
            info = label("You can also drag the white handles on a selected clip.", muted, 11f).apply { setPadding(0, dp(8), 0, 0) }
            b.addView(info)
            if (clip.durationMs > 0L) {
                addSlider(b, "Fine tune start", 0f, clip.durationMs / 1000f, clip.trimStartMs / 1000f, { "%.2fs".format(it) }) { v ->
                    clip.trimStartMs = (v * 1000f).toLong().coerceAtMost(clip.trimEndMs - 100L).coerceAtLeast(0L)
                }
                addSlider(b, "Fine tune end", 0f, clip.durationMs / 1000f, clip.trimEndMs / 1000f, { "%.2fs".format(it) }) { v ->
                    clip.trimEndMs = (v * 1000f).toLong().coerceAtLeast(clip.trimStartMs + 100L).coerceAtMost(clip.durationMs)
                }
            }
        }
    }

    private fun deleteSelected() {
        val size = when (selKind) { 0 -> project.videos.size; 1 -> project.audios.size; 2 -> project.texts.size; else -> 0 }
        if (selIndex !in 0 until size) { toast("Select something first."); return }
        mutate {
            when (selKind) {
                0 -> project.videos.removeAt(selIndex)
                1 -> project.audios.removeAt(selIndex)
                else -> project.texts.removeAt(selIndex)
            }
            selKind = -1; selIndex = -1
        }
        say("Removed from the timeline.")
    }

    private fun toggleMute() {
        if (project.videos.isEmpty()) return
        mutate {
            val allMuted = project.videos.all { it.volume == 0f }
            project.videos.forEach { it.volume = if (allMuted) 1f else 0f }
        }
        say(if (project.videos.all { it.volume == 0f }) "Original audio muted." else "Original audio on.")
    }

    private fun toggleReverse() = withClip { i -> mutate { project.videos[i].reverse = !project.videos[i].reverse }; say(if (project.videos[i].reverse) "Reverse on (renders silent at export)." else "Reverse off.") }

    private fun rotateSelected() = withClip { i -> mutate { project.videos[i].rotation = (project.videos[i].rotation + 90) % 360 }; say("Rotated ${project.videos[i].rotation}° clockwise (applies at export).") }

    private fun mirrorSelected() = withClip { i -> mutate { project.videos[i].flipH = !project.videos[i].flipH }; say(if (project.videos[i].flipH) "Mirrored (applies at export)." else "Mirror off.") }

    private fun addTextClip() {
        mutate {
            project.texts.add(TextItem(System.nanoTime(), "Your text", playheadMs))
            selKind = 2; selIndex = project.texts.size - 1
        }
        textTools()[1].action()
    }

    // ---- dialogs ---------------------------------------------------------------------------

    private fun clipDialog(index: Int, title: String, build: (LinearLayout, VideoClip) -> Unit) {
        val clip = project.videos.getOrNull(index) ?: return
        val before = snapshot()
        makeDialog(title, false, { commit(before) }) { b -> build(b, clip) }
    }

    private fun audioDialog(title: String, build: (LinearLayout, AudioClip) -> Unit) {
        val a = project.audios.getOrNull(selIndex) ?: return
        val before = snapshot()
        makeDialog(title, false, { commit(before) }) { b -> build(b, a) }
    }

    private fun textDialog(title: String, build: (LinearLayout, TextItem) -> Unit) {
        val t = project.texts.getOrNull(selIndex) ?: return
        val before = snapshot()
        makeDialog(title, false, { commit(before) }) { b -> build(b, t) }
    }

    private fun speedDialog(i: Int) = clipDialog(i, "Speed") { b, c ->
        addSlider(b, "Speed", 0.25f, 4f, c.speed, { "%.2f×".format(it) }) { c.speed = (Math.round(it * 20f) / 20f).coerceIn(0.25f, 4f) }
        b.addView(label("Pitch changes with speed. The preview plays at this speed.", muted, 10f).apply { setPadding(0, dp(8), 0, 0) })
    }

    private fun volumeDialog(i: Int) = clipDialog(i, "Volume") { b, c ->
        addSlider(b, "Clip volume", 0f, 2f, c.volume, { "${(it * 100).toInt()}%" }) { c.volume = it }
    }

    private fun cropDialog(i: Int) = clipDialog(i, "Crop") { b, c ->
        val pct: (Float) -> String = { "${(it * 100).toInt()}%" }
        addSlider(b, "Left", 0f, 0.45f, c.cropL, pct) { c.cropL = it }
        addSlider(b, "Right", 0f, 0.45f, c.cropR, pct) { c.cropR = it }
        addSlider(b, "Top", 0f, 0.45f, c.cropT, pct) { c.cropT = it }
        addSlider(b, "Bottom", 0f, 0.45f, c.cropB, pct) { c.cropB = it }
        b.addView(label("Crop applies at export.", muted, 10f).apply { setPadding(0, dp(8), 0, 0) })
    }

    private fun filtersDialog(i: Int) = clipDialog(i, "Filters") { b, c ->
        addSpinner(b, "Filter", FILTER_NAMES, c.filter) { c.filter = it }
        b.addView(label("Filters apply at export.", muted, 10f).apply { setPadding(0, dp(8), 0, 0) })
    }

    private fun adjustDialog(i: Int) = clipDialog(i, "Adjust") { b, c ->
        addSlider(b, "Brightness", -1f, 1f, c.brightness, { "%.2f".format(it) }) { c.brightness = it }
        addSlider(b, "Contrast", -1f, 1f, c.contrast, { "%.2f".format(it) }) { c.contrast = it }
        addSlider(b, "Saturation", -100f, 100f, c.saturation, { "%d".format(it.toInt()) }) { c.saturation = it }
        addSlider(b, "Hue shift", -180f, 180f, c.hue, { "%d°".format(it.toInt()) }) { c.hue = it }
    }

    private fun transitionDialog(i: Int) = clipDialog(i, "Transition into clip ${i + 1}") { b, c ->
        addSpinner(b, "Type", TRANSITION_NAMES, c.transition) { c.transition = it }
        addSlider(b, "Duration", 0.2f, 2f, c.transitionMs / 1000f, { "%.1fs".format(it) }) { c.transitionMs = (it * 1000f).toLong() }
    }

    private fun keyframeDialog(i: Int) = clipDialog(i, "Animation (keyframes)") { b, c ->
        b.addView(label("Values animate linearly from the start to the end of the clip.", muted, 10f))
        addSlider(b, "Start zoom", 0.5f, 3f, c.kfScale0, { "%.2f×".format(it) }) { c.kfScale0 = it }
        addSlider(b, "End zoom", 0.5f, 3f, c.kfScale1, { "%.2f×".format(it) }) { c.kfScale1 = it }
        addSlider(b, "Start pan X", -1f, 1f, c.kfX0, { "%.2f".format(it) }) { c.kfX0 = it }
        addSlider(b, "End pan X", -1f, 1f, c.kfX1, { "%.2f".format(it) }) { c.kfX1 = it }
        addSlider(b, "Start pan Y", -1f, 1f, c.kfY0, { "%.2f".format(it) }) { c.kfY0 = it }
        addSlider(b, "End pan Y", -1f, 1f, c.kfY1, { "%.2f".format(it) }) { c.kfY1 = it }
    }

    private fun resolutionDialog() = makeDialog("Export resolution", false, { afterChange() }) { b ->
        addSpinner(b, "Resolution", listOf("Source resolution", "720p HD", "1080p Full HD"), project.quality) { project.quality = it; persistSafe() }
        b.addView(label("MP4 · H.264 video · AAC audio · No watermark", muted, 11f).apply { setPadding(0, dp(10), 0, 0) })
    }

    private fun aspectDialog() = makeDialog("Aspect ratio", false, { afterChange() }) { b ->
        addSpinner(b, "Output aspect ratio (crops to fill)", ASPECT_NAMES, project.aspect) { project.aspect = it; persistSafe() }
    }

    private fun effectsDialog() = makeDialog("Effects", false, { afterChange() }) { b ->
        addSpinner(b, "Full-frame Gaussian blur (whole project)", listOf("Blur off", "Soft blur", "Medium blur", "Strong blur"), project.blur) { project.blur = it; persistSafe() }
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
                    background = rounded(if (m.id == project.id) Color.rgb(63, 45, 91) else Color.rgb(40, 40, 46), 8)
                }
                val info = label("${m.name}\n${m.clips} clip(s) · ${java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(java.util.Date(m.modified))}", white, 13f)
                info.setOnClickListener { dialog?.dismiss(); if (m.id != project.id) openProject(m.id) }
                row.addView(info)
                val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                actions.addView(chip("Rename", chipBg, white) {
                    showRename(m.id, m.name) { fill(); if (m.id == project.id) projectLabel.text = project.name }
                }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6); topMargin = dp(6) })
                actions.addView(chip("Duplicate", chipBg, white) { store.duplicate(m.id); fill() }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6); topMargin = dp(6) })
                val del = chip("Delete", Color.rgb(120, 40, 60), white) {}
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
                actions.addView(del, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(6) })
                row.addView(actions)
                list.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
            }
        }
        dialog = makeDialog("Projects", true, {}) { b ->
            b.addView(chip("＋  New project", purple, Color.BLACK) {
                val p = store.create("Project ${store.list().size + 1}")
                dialog?.dismiss(); openProject(p.id)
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
            background = rounded(panel, 14)
            setPadding(dp(18), dp(14), dp(18), dp(12))
        }
        root.addView(label(title, white, 17f).apply { setPadding(0, 0, 0, dp(8)) })
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        build(body)
        val scroll = ScrollView(this).apply { addView(body) }
        root.addView(scroll, if (tall) LinearLayout.LayoutParams(-1, 0, 1f) else LinearLayout.LayoutParams(-1, -2))
        root.addView(chip("Done", accent, Color.BLACK) { dialog.dismiss() }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        dialog.setContentView(root)
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        dialog.setOnDismissListener { onClose() }
        dialog.show()
        val dm = resources.displayMetrics
        val width = minOf((dm.widthPixels * 0.92f).toInt(), dp(560))
        dialog.window?.setLayout(width, if (tall) (dm.heightPixels * 0.88f).toInt() else ViewGroup.LayoutParams.WRAP_CONTENT)
        return dialog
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
        val buttons = mutableListOf<TextView>()
        var chosen = current
        fun refresh() { buttons.forEachIndexed { i, b -> b.text = if (palette[i] == chosen) "✓" else "" } }
        palette.forEachIndexed { i, c ->
            val b = TextView(this).apply {
                gravity = Gravity.CENTER; textSize = 16f
                setTextColor(if (c == Color.WHITE || c == Color.rgb(255, 235, 59)) Color.BLACK else Color.WHITE)
                background = rounded(c, 8)
                setOnClickListener { chosen = palette[i]; onPick(chosen); refresh() }
            }
            buttons.add(b)
            row.addView(b, LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(4) })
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
        if (project.videos.isEmpty()) { toast("Add a video first."); return }
        val bad = project.videos.firstOrNull { it.lengthMs <= 0L }
        if (bad != null) { say("Clip \"${bad.name}\" has an empty trim range or unreadable duration."); return }

        player?.pause()
        exporting = true
        exportButton.text = "Cancel"
        exportProgress.visibility = View.VISIBLE
        exportProgress.isIndeterminate = true
        val frozen = Project.fromJson(project.toJson())
        say("Preparing ${frozen.videos.size} clip(s)…")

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
                            runOnUiThread { say("Reversing clip ${n + 1}/${toReverse.size}… $pct%") }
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
                                say("Export complete · saved to Movies/MikuCut")
                                Toast.makeText(this@MainActivity, "Video exported successfully", Toast.LENGTH_LONG).show()
                                if (saved != null) shareVideo(saved)
                            } catch (e: Exception) {
                                say("Export finished, but saving failed: ${e.localizedMessage}")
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
            say("Exporting…")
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
                say("Exporting… ${progressHolder.progress}%")
            }
            handler.postDelayed(this, 400L)
        }
    }

    private fun endExportUi() {
        exporting = false
        handler.removeCallbacks(progressPoller)
        exportProgress.visibility = View.GONE
        exportButton.text = "Export"
        afterChange()
    }

    private fun failExport(message: String) {
        say(message)
        exportOutput?.delete()
        endExportUi()
    }

    private fun cancelExport() {
        transformer?.cancel()
        exportOutput?.delete()
        say("Export cancelled.")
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

    private fun label(text: String, color: Int, size: Float) = TextView(this).apply {
        this.text = text
        setTextColor(color)
        textSize = size
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}
