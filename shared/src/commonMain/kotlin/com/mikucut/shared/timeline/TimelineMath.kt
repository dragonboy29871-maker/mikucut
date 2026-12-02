package com.mikucut.shared.timeline

/** Platform-independent timeline calculations shared by every MikuCut frontend. */
object TimelineMath {
    /** Returns the total timeline duration, treating negative clip lengths as zero. */
    fun totalDuration(lengthsMs: List<Long>): Long =
        lengthsMs.sumOf { it.coerceAtLeast(0L) }

    /** Returns the start time of [index], or zero for an index at/before the first clip. */
    fun startOf(index: Int, lengthsMs: List<Long>): Long {
        if (index <= 0) return 0L
        return lengthsMs.take(index.coerceAtMost(lengthsMs.size))
            .sumOf { it.coerceAtLeast(0L) }
    }

    /**
     * Finds the clip containing [positionMs] and its local timeline offset.
     * A position beyond the end resolves to the final clip's end, matching the Android editor.
     * Empty timelines return null.
     */
    fun locate(positionMs: Long, lengthsMs: List<Long>): Pair<Int, Long>? {
        if (lengthsMs.isEmpty()) return null
        var start = 0L
        lengthsMs.forEachIndexed { index, rawLength ->
            val length = rawLength.coerceAtLeast(0L)
            val end = start + length
            if (positionMs < end || index == lengthsMs.lastIndex) {
                return index to (positionMs - start).coerceIn(0L, length)
            }
            start = end
        }
        return null
    }
}
