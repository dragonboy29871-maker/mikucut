package com.mikucut.editor.ai

import android.content.Context
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.security.MessageDigest

/** Local-only registry for optional, separately packaged AI weights. */
class AiModelStore(context: Context) {
    companion object {
        const val LAMA_SHA256 = "1faef5301d78db7dda502fe59966957ec4b79dd64e16f03ed96913c7a4eb68d6"
    }

    private val modelDirectory = File(context.filesDir, "models").apply { mkdirs() }

    fun lamaModel(): File = File(modelDirectory, LaMaInpaintingEngine.MODEL_FILE)

    fun isLamaInstalled(): Boolean = lamaModel().let { it.isFile && it.length() > 50_000_000L }

    /** SHA-256 helper used by the model installer before accepting downloaded/copied weights. */
    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(1024 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count <= 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun hasEnoughFreeSpace(requiredBytes: Long): Boolean = modelDirectory.usableSpace >= requiredBytes

    /**
     * Copies a user-selected LaMa model into private storage and keeps it only if its
     * SHA-256 matches the published Carve/LaMa-ONNX hash. Returns null on success, or an error message.
     */
    fun installLama(input: InputStream): String? {
        if (!hasEnoughFreeSpace(600_000_000L)) return "Not enough free storage (need about 600 MB)."
        val temp = File(modelDirectory, LaMaInpaintingEngine.MODEL_FILE + ".part")
        return try {
            temp.outputStream().use { out -> input.copyTo(out, 1024 * 1024) }
            val actual = sha256(temp)
            if (actual != LAMA_SHA256) {
                temp.delete()
                "Model rejected: checksum mismatch. Use the official lama_fp32.onnx from Carve/LaMa-ONNX."
            } else {
                val target = lamaModel()
                if (target.exists()) target.delete()
                if (!temp.renameTo(target)) { temp.delete(); "Could not store the model file." } else null
            }
        } catch (e: Exception) {
            temp.delete()
            "Model install failed: ${e.localizedMessage ?: "unknown error"}"
        }
    }
}
