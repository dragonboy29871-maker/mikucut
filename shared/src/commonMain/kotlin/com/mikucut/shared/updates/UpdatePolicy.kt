package com.mikucut.shared.updates

/** Update metadata consumed by each platform's native installer/update mechanism. */
data class ReleaseInfo(
    val version: String,
    val channel: String,
    val minimumSupportedVersion: String,
    val releaseNotes: String,
    val publishedAt: String,
    val downloads: Map<String, String>
)

object UpdatePolicy {
    fun isCompatible(currentVersion: String, release: ReleaseInfo): Boolean =
        compareVersions(currentVersion, release.minimumSupportedVersion) >= 0

    fun isNewer(currentVersion: String, release: ReleaseInfo): Boolean =
        compareVersions(release.version, currentVersion) > 0

    private fun compareVersions(a: String, b: String): Int {
        val left = a.trim().removePrefix("v").substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val right = b.trim().removePrefix("v").substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(left.size, right.size)) {
            val diff = (left.getOrElse(i) { 0 }).compareTo(right.getOrElse(i) { 0 })
            if (diff != 0) return diff
        }
        return 0
    }
}
