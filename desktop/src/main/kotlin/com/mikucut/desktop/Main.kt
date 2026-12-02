package com.mikucut.desktop

import com.mikucut.shared.model.*
import java.awt.BorderLayout
import java.awt.Dimension
import java.io.File
import java.util.UUID
import java.nio.file.Files
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.swing.*
import javax.swing.filechooser.FileNameExtensionFilter

private class MikuCutDesktop : JFrame("MikuCut Desktop") {
    private var project = ProjectDocument(id = UUID.randomUUID().toString(), name = "Untitled")
    private var currentFile: File? = null
    private var assetFiles = mutableMapOf<String, File>()
    private val model = DefaultListModel<String>()
    private val clips = JList(model)
    private val status = JLabel("Ready · Portable .mikucut projects")
    private val updateScheduler = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "MikuCut-update-poller").apply { isDaemon = true } }
    @Volatile private var lastNotifiedUpdate = ""
    @Volatile private var updateCheckRunning = false

    init {
        defaultCloseOperation = EXIT_ON_CLOSE
        minimumSize = Dimension(900, 600)
        layout = BorderLayout(8, 8)
        val toolbar = JPanel()
        listOf(
            "New" to ::newProject,
            "Open" to ::openProject,
            "Save" to ::saveProject,
            "Import media" to ::importMedia
        ).forEach { (label, action) -> toolbar.add(JButton(label).apply { addActionListener { action() } }) }
        add(toolbar, BorderLayout.NORTH)
        clips.border = BorderFactory.createTitledBorder("Timeline clips")
        add(JScrollPane(clips), BorderLayout.CENTER)
        add(status, BorderLayout.SOUTH)
        refresh()
        setLocationRelativeTo(null)
        updateScheduler.scheduleWithFixedDelay({ checkForUpdates() }, 0, 30, TimeUnit.SECONDS)
    }

    private fun newProject() {
        project = ProjectDocument(id = UUID.randomUUID().toString(), name = "Untitled")
        currentFile = null; assetFiles.clear(); refresh(); status.text = "New project"
    }

    private fun choosePackage(save: Boolean): File? {
        val chooser = JFileChooser().apply { fileFilter = FileNameExtensionFilter("MikuCut project (*.mikucut)", "mikucut") }
        val result = if (save) chooser.showSaveDialog(this) else chooser.showOpenDialog(this)
        if (result != JFileChooser.APPROVE_OPTION) return null
        var file = chooser.selectedFile
        if (save && !file.name.endsWith(".mikucut", true)) file = File(file.parentFile, file.name + ".mikucut")
        return file
    }

    private fun openProject() {
        val file = choosePackage(false) ?: return
        try {
            val unpackRoot = Files.createTempDirectory("mikucut-open-").toFile()
            ZipInputStream(file.inputStream().buffered()).use { zip ->
                var projectJson: String? = null
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val target = File(unpackRoot, entry.name).canonicalFile
                    require(target.toPath().startsWith(unpackRoot.canonicalFile.toPath())) { "Unsafe archive path" }
                    if (entry.isDirectory) target.mkdirs()
                    else if (entry.name == "project.json") projectJson = zip.readBytes().decodeToString()
                    else if (entry.name.startsWith("assets/")) {
                        target.parentFile?.mkdirs(); target.outputStream().use { zip.copyTo(it) }
                    }
                    zip.closeEntry()
                }
                project = ProjectCodec.decode(projectJson ?: error("project.json missing"))
            }
            assetFiles = project.assets.mapNotNull { asset ->
                val candidate = File(unpackRoot, asset.relativePath).canonicalFile
                require(candidate.toPath().startsWith(unpackRoot.canonicalFile.toPath())) { "Unsafe asset path" }
                val f = candidate.takeIf { it.isFile }
                if (f != null) asset.id to f else null
            }.toMap().toMutableMap()
            currentFile = file; refresh(); status.text = "Opened ${file.name}"
        } catch (e: Exception) { error("Could not open project: ${e.message}") }
    }

    private fun saveProject() {
        val file = currentFile ?: choosePackage(true) ?: return
        try {
            ZipOutputStream(file.outputStream().buffered()).use { zip ->
                zip.putNextEntry(ZipEntry("project.json"))
                zip.write(ProjectCodec.encode(project).encodeToByteArray())
                zip.closeEntry()
                project.assets.forEach { asset ->
                    val source = assetFiles[asset.id]
                    if (source != null && source.isFile) {
                        zip.putNextEntry(ZipEntry(asset.relativePath))
                        source.inputStream().use { it.copyTo(zip) }
                        zip.closeEntry()
                    }
                }
            }
            currentFile = file; status.text = "Saved ${file.name}"
        } catch (e: Exception) { error("Could not save project: ${e.message}") }
    }

    private fun importMedia() {
        val chooser = JFileChooser().apply { isMultiSelectionEnabled = true }
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return
        val added = chooser.selectedFiles.map { file ->
            val id = UUID.randomUUID().toString()
            val mime = when (file.extension.lowercase()) {
                "mp4", "mov", "mkv", "webm", "avi" -> "video/${file.extension.lowercase()}"
                "mp3", "wav", "m4a", "aac", "flac", "ogg" -> "audio/${file.extension.lowercase()}"
                else -> "application/octet-stream"
            }
            val relative = "assets/${id}_${file.name.replace(Regex("[^A-Za-z0-9._-]"), "_")}"
            assetFiles[id] = file
            AssetReference(id, relative, file.name, mime, 0L, null)
        }
        project = project.copy(assets = project.assets + added)
        refresh(); status.text = "Added ${added.size} asset reference(s). Media packaging is the next desktop backend task."
    }

    private fun refresh() {
        model.clear()
        project.clips.forEach { clip -> model.addElement("${clip.trackId} · ${clip.assetId} · ${clip.startMs} ms · ${clip.durationMs} ms") }
        project.assets.forEach { asset -> model.addElement("Asset · ${asset.displayName}") }
        title = "MikuCut Desktop — ${project.name}"
    }

    private fun checkForUpdates() {
        if (updateCheckRunning) return
        updateCheckRunning = true
        Thread {
            try {
                // GitHub Releases Atom feed avoids the unauthenticated REST API's 60/hour limit.
                val request = HttpRequest.newBuilder(URI("https://github.com/dragonboy29871-maker/mikucut/releases.atom"))
                    .timeout(Duration.ofSeconds(8)).header("User-Agent", "MikuCut-Updater").GET().build()
                val response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString())
                if (response.statusCode() !in 200..299) return@Thread
                val entry = Regex("(?s)<entry>(.*?)</entry>").find(response.body())?.groupValues?.get(1) ?: return@Thread
                val tag = Regex("<title>(.*?)</title>", RegexOption.DOT_MATCHES_ALL).find(entry)?.groupValues?.get(1)
                    ?.replace("&amp;", "&")?.replace("&lt;", "<")?.replace("&gt;", ">")?.trim() ?: return@Thread
                val url = "https://github.com/dragonboy29871-maker/mikucut/releases/tag/${tag.removePrefix("v").let { "v$it" }}"
                if (isNewer(tag, "0.4.0") && lastNotifiedUpdate != tag) SwingUtilities.invokeLater {
                    if (!isDisplayable || lastNotifiedUpdate == tag) return@invokeLater
                    lastNotifiedUpdate = tag
                    if (JOptionPane.showConfirmDialog(this, "MikuCut $tag is available. Open the GitHub release to install it?", "Update available", JOptionPane.YES_NO_OPTION) == JOptionPane.YES_OPTION) {
                        java.awt.Desktop.getDesktop().browse(URI(url))
                    }
                }
            } catch (_: Exception) { /* Offline: the editor remains usable; the next 30-second check retries. */ }
            finally { updateCheckRunning = false }
        }.apply { isDaemon = true; name = "MikuCut-update-check" }.start()
    }

    private fun isNewer(remote: String, local: String): Boolean {
        fun parts(v: String) = v.removePrefix("v").substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val a = parts(remote); val b = parts(local)
        for (i in 0 until maxOf(a.size, b.size)) {
            val c = a.getOrElse(i) { 0 }.compareTo(b.getOrElse(i) { 0 })
            if (c != 0) return c > 0
        }
        return false
    }

    override fun dispose() { updateScheduler.shutdownNow(); super.dispose() }

    private fun error(message: String) { JOptionPane.showMessageDialog(this, message, "MikuCut", JOptionPane.ERROR_MESSAGE) }
}

fun main() { SwingUtilities.invokeLater { MikuCutDesktop().isVisible = true } }
