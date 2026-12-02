package com.mikucut.editor

import android.graphics.Color
import com.mikucut.shared.timeline.TimelineMath
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

private fun JSONObject.f(key: String, def: Float) = optDouble(key, def.toDouble()).toFloat()

val FILTER_NAMES = listOf("None", "Black & white", "Sepia", "Warm", "Cool", "Vivid", "Vintage")
val TRANSITION_NAMES = listOf("None", "Fade (via black)", "Slide in", "Zoom in")
val ASPECT_NAMES = listOf("Original", "16:9", "9:16", "1:1", "4:3")
val FONT_NAMES = listOf("Sans", "Serif", "Monospace", "Casual", "Cursive")
val FONT_FAMILIES = listOf("sans-serif", "serif", "monospace", "casual", "cursive")
val TEXT_ANIM_NAMES = listOf("None", "Fade", "Slide up", "Pop", "Typewriter")

data class VideoClip(
    val id: Long,
    var uri: Uri,
    var name: String,
    var durationMs: Long,
    var trimStartMs: Long = 0L,
    var trimEndMs: Long = durationMs,
    var speed: Float = 1f,
    var reverse: Boolean = false,
    var volume: Float = 1f,
    var rotation: Int = 0,          // clockwise degrees: 0/90/180/270
    var flipH: Boolean = false,
    var cropL: Float = 0f, var cropR: Float = 0f, var cropT: Float = 0f, var cropB: Float = 0f,
    var filter: Int = 0,
    var brightness: Float = 0f,     // -1..1
    var contrast: Float = 0f,       // -1..1
    var saturation: Float = 0f,     // -100..100
    var hue: Float = 0f,            // degrees
    var transition: Int = 0,        // into this clip
    var transitionMs: Long = 600L,
    var kfScale0: Float = 1f, var kfScale1: Float = 1f,
    var kfX0: Float = 0f, var kfX1: Float = 0f,
    var kfY0: Float = 0f, var kfY1: Float = 0f
) {
    val sourceLengthMs: Long get() = (trimEndMs - trimStartMs).coerceAtLeast(0L)
    val lengthMs: Long get() = (sourceLengthMs / speed.coerceAtLeast(0.1f)).toLong()
    val hasKeyframes: Boolean
        get() = kfScale0 != 1f || kfScale1 != 1f || kfX0 != 0f || kfX1 != 0f || kfY0 != 0f || kfY1 != 0f

    fun toJson() = JSONObject().apply {
        put("id", id); put("uri", uri.toString()); put("name", name); put("duration", durationMs)
        put("start", trimStartMs); put("end", trimEndMs); put("speed", speed.toDouble())
        put("reverse", reverse); put("volume", volume.toDouble()); put("rotation", rotation)
        put("flipH", flipH); put("cropL", cropL.toDouble()); put("cropR", cropR.toDouble())
        put("cropT", cropT.toDouble()); put("cropB", cropB.toDouble()); put("filter", filter)
        put("brightness", brightness.toDouble()); put("contrast", contrast.toDouble())
        put("saturation", saturation.toDouble()); put("hue", hue.toDouble())
        put("transition", transition); put("transitionMs", transitionMs)
        put("kfScale0", kfScale0.toDouble()); put("kfScale1", kfScale1.toDouble())
        put("kfX0", kfX0.toDouble()); put("kfX1", kfX1.toDouble())
        put("kfY0", kfY0.toDouble()); put("kfY1", kfY1.toDouble())
    }

    companion object {
        fun fromJson(o: JSONObject): VideoClip {
            val dur = o.optLong("duration")
            return VideoClip(
                id = o.optLong("id", System.nanoTime()), uri = Uri.parse(o.getString("uri")),
                name = o.optString("name", "Video"), durationMs = dur,
                trimStartMs = o.optLong("start"), trimEndMs = o.optLong("end", dur),
                speed = o.f("speed", 1f).coerceIn(0.1f, 8f), reverse = o.optBoolean("reverse"),
                volume = o.f("volume", 1f), rotation = o.optInt("rotation"), flipH = o.optBoolean("flipH"),
                cropL = o.f("cropL", 0f), cropR = o.f("cropR", 0f), cropT = o.f("cropT", 0f), cropB = o.f("cropB", 0f),
                filter = o.optInt("filter"), brightness = o.f("brightness", 0f), contrast = o.f("contrast", 0f),
                saturation = o.f("saturation", 0f), hue = o.f("hue", 0f),
                transition = o.optInt("transition"), transitionMs = o.optLong("transitionMs", 600L),
                kfScale0 = o.f("kfScale0", 1f), kfScale1 = o.f("kfScale1", 1f),
                kfX0 = o.f("kfX0", 0f), kfX1 = o.f("kfX1", 0f), kfY0 = o.f("kfY0", 0f), kfY1 = o.f("kfY1", 0f)
            )
        }
    }
}

data class AudioClip(
    val id: Long,
    var uri: Uri,
    var name: String,
    var durationMs: Long,
    var trimStartMs: Long = 0L,
    var trimEndMs: Long = durationMs,
    var offsetMs: Long = 0L,
    var volume: Float = 1f,
    var fadeInMs: Long = 0L,
    var fadeOutMs: Long = 0L
) {
    /** 0 when the source duration is unknown. */
    val lengthMs: Long get() = if (durationMs > 0) (trimEndMs - trimStartMs).coerceAtLeast(0L) else 0L
    val displayLengthMs: Long get() = if (lengthMs > 0) lengthMs else 5000L

    fun toJson() = JSONObject().apply {
        put("id", id); put("uri", uri.toString()); put("name", name); put("duration", durationMs)
        put("start", trimStartMs); put("end", trimEndMs); put("offset", offsetMs)
        put("volume", volume.toDouble()); put("fadeIn", fadeInMs); put("fadeOut", fadeOutMs)
    }

    companion object {
        fun fromJson(o: JSONObject): AudioClip {
            val dur = o.optLong("duration")
            return AudioClip(
                o.optLong("id", System.nanoTime()), Uri.parse(o.getString("uri")), o.optString("name", "Audio"), dur,
                o.optLong("start"), o.optLong("end", dur), o.optLong("offset"),
                o.f("volume", 1f), o.optLong("fadeIn"), o.optLong("fadeOut")
            )
        }
    }
}

data class TextItem(
    val id: Long,
    var text: String,
    var startMs: Long,
    var durationMs: Long = 3000L,
    var color: Int = Color.WHITE,
    var size: Float = 0.6f,         // 1.0 = 100 px tall in the output frame
    var font: Int = 0,
    var bold: Boolean = true,
    var italic: Boolean = false,
    var posX: Float = 0f,           // -1..1 (NDC)
    var posY: Float = -0.7f,        // -1 bottom .. 1 top
    var box: Boolean = false,
    var anim: Int = 0
) {
    fun toJson() = JSONObject().apply {
        put("id", id); put("text", text); put("start", startMs); put("duration", durationMs)
        put("color", color); put("size", size.toDouble()); put("font", font); put("bold", bold)
        put("italic", italic); put("posX", posX.toDouble()); put("posY", posY.toDouble())
        put("box", box); put("anim", anim)
    }

    companion object {
        fun fromJson(o: JSONObject) = TextItem(
            o.optLong("id", System.nanoTime()), o.optString("text"), o.optLong("start"), o.optLong("duration", 3000L),
            o.optInt("color", Color.WHITE), o.f("size", 0.6f), o.optInt("font"), o.optBoolean("bold", true),
            o.optBoolean("italic"), o.f("posX", 0f), o.f("posY", -0.7f), o.optBoolean("box"), o.optInt("anim")
        )
    }
}

class Project(
    var id: String,
    var name: String,
    val videos: MutableList<VideoClip> = mutableListOf(),
    val audios: MutableList<AudioClip> = mutableListOf(),
    val texts: MutableList<TextItem> = mutableListOf(),
    var quality: Int = 0,
    var blur: Int = 0,
    var aspect: Int = 0,
    var modified: Long = System.currentTimeMillis()
) {
    fun totalMs(): Long = TimelineMath.totalDuration(videos.map { it.lengthMs })

    fun toJson() = JSONObject().apply {
        put("id", id); put("name", name); put("modified", modified)
        put("quality", quality); put("blur", blur); put("aspect", aspect)
        put("videos", JSONArray().also { a -> videos.forEach { a.put(it.toJson()) } })
        put("audios", JSONArray().also { a -> audios.forEach { a.put(it.toJson()) } })
        put("texts", JSONArray().also { a -> texts.forEach { a.put(it.toJson()) } })
    }

    /** Replace clips/settings with those of [o]; keeps this project's id and name. */
    fun replaceContent(o: Project) {
        videos.clear(); videos.addAll(o.videos)
        audios.clear(); audios.addAll(o.audios)
        texts.clear(); texts.addAll(o.texts)
        quality = o.quality; blur = o.blur; aspect = o.aspect
    }

    companion object {
        fun fromJson(o: JSONObject): Project {
            val p = Project(o.optString("id", UUID.randomUUID().toString()), o.optString("name", "Untitled"))
            p.modified = o.optLong("modified", System.currentTimeMillis())
            p.quality = o.optInt("quality"); p.blur = o.optInt("blur"); p.aspect = o.optInt("aspect")
            o.optJSONArray("videos")?.let { a -> for (i in 0 until a.length()) p.videos.add(VideoClip.fromJson(a.getJSONObject(i))) }
            o.optJSONArray("audios")?.let { a -> for (i in 0 until a.length()) p.audios.add(AudioClip.fromJson(a.getJSONObject(i))) }
            o.optJSONArray("texts")?.let { a -> for (i in 0 until a.length()) p.texts.add(TextItem.fromJson(a.getJSONObject(i))) }
            return p
        }
    }
}

class ProjectStore(private val dir: File) {
    data class Meta(val id: String, val name: String, val modified: Long, val clips: Int)

    init { dir.mkdirs() }

    private fun file(id: String) = File(dir, "$id.json")

    fun list(): List<Meta> = (dir.listFiles { f -> f.extension == "json" } ?: emptyArray())
        .mapNotNull { f ->
            try {
                val o = JSONObject(f.readText())
                Meta(o.getString("id"), o.optString("name", "Untitled"), o.optLong("modified"), o.optJSONArray("videos")?.length() ?: 0)
            } catch (_: Exception) { null }
        }.sortedByDescending { it.modified }

    fun load(id: String): Project? = try {
        val f = file(id)
        if (f.exists()) Project.fromJson(JSONObject(f.readText())) else null
    } catch (_: Exception) { null }

    fun save(p: Project) {
        p.modified = System.currentTimeMillis()
        val tmp = File(dir, "${p.id}.tmp")
        tmp.writeText(p.toJson().toString())
        val target = file(p.id)
        if (!tmp.renameTo(target)) { target.writeText(tmp.readText()); tmp.delete() }
    }

    fun create(name: String): Project = Project(UUID.randomUUID().toString(), name).also { save(it) }

    fun duplicate(id: String): Project? {
        val src = load(id) ?: return null
        val copy = Project.fromJson(src.toJson())
        copy.id = UUID.randomUUID().toString()
        copy.name = src.name + " copy"
        save(copy)
        return copy
    }

    fun delete(id: String) { file(id).delete() }
}
