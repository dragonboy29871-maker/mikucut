package com.mikucut.shared.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

/** Portable references only: platform adapters resolve these paths to native file handles/URIs. */
@Serializable
data class AssetReference(
    val id: String,
    val relativePath: String,
    val displayName: String,
    val mimeType: String = "application/octet-stream",
    val durationMs: Long = 0L,
    val sha256: String? = null
)

@Serializable
data class TimelineClip(
    val id: String,
    val assetId: String,
    val trackId: String = "video-1",
    val startMs: Long = 0L,
    val sourceInMs: Long = 0L,
    val sourceOutMs: Long = 0L,
    val speed: Float = 1f,
    val volume: Float = 1f,
    val muted: Boolean = false
) {
    val durationMs: Long
        get() = ((sourceOutMs - sourceInMs).coerceAtLeast(0L) / speed.coerceIn(0.1f, 8f)).toLong()
}

@Serializable
data class TimelineTrack(val id: String, val name: String, val kind: TrackKind, val muted: Boolean = false)

@Serializable
enum class TrackKind { VIDEO, AUDIO, TEXT }

@Serializable
data class ProjectDocument(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val id: String,
    val name: String,
    val width: Int = 1920,
    val height: Int = 1080,
    val frameRate: Int = 30,
    val assets: List<AssetReference> = emptyList(),
    val tracks: List<TimelineTrack> = listOf(
        TimelineTrack("video-1", "Video", TrackKind.VIDEO),
        TimelineTrack("audio-1", "Audio", TrackKind.AUDIO)
    ),
    val clips: List<TimelineClip> = emptyList(),
    val modifiedEpochMs: Long = 0L
) {
    fun validate(): List<String> = buildList {
        if (schemaVersion !in 1..CURRENT_SCHEMA_VERSION) add("Unsupported project schema version: $schemaVersion")
        if (id.isBlank()) add("Project id is empty")
        if (name.isBlank()) add("Project name is empty")
        if (width !in 16..16384 || height !in 16..16384) add("Invalid project dimensions")
        if (frameRate !in 1..240) add("Invalid frame rate")
        val assetIds = assets.map { it.id }.toSet()
        if (assetIds.size != assets.size) add("Duplicate asset id")
        assets.forEach { asset ->
            if (asset.id.isBlank()) add("Asset id is empty")
            if (asset.relativePath.isBlank() || asset.relativePath.startsWith("/") || asset.relativePath.split('/').any { it == ".." }) add("Asset ${asset.id} has an unsafe relative path")
        }
        val trackIds = tracks.map { it.id }.toSet()
        if (trackIds.size != tracks.size) add("Duplicate track id")
        clips.forEach {
            if (it.assetId !in assetIds) add("Clip ${it.id} references missing asset ${it.assetId}")
            if (it.trackId !in trackIds) add("Clip ${it.id} references missing track ${it.trackId}")
            if (it.startMs < 0 || it.sourceInMs < 0 || it.sourceOutMs < it.sourceInMs) add("Clip ${it.id} has invalid timing")
            if (it.speed !in 0.1f..8f) add("Clip ${it.id} has invalid speed")
        }
    }

    companion object { const val CURRENT_SCHEMA_VERSION = 1 }
}

object ProjectCodec {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }
    fun encode(project: ProjectDocument): String {
        val errors = project.validate()
        require(errors.isEmpty()) { errors.joinToString("; ") }
        return json.encodeToString(project)
    }
    fun decode(source: String): ProjectDocument {
        val project = json.decodeFromString<ProjectDocument>(source)
        val errors = project.validate()
        require(errors.isEmpty()) { errors.joinToString("; ") }
        return project
    }
}
