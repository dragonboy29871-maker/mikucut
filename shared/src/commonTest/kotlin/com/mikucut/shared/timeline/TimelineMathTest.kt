package com.mikucut.shared.timeline

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TimelineMathTest {
    @Test fun totalDurationSumsClipLengths() {
        assertEquals(4500L, TimelineMath.totalDuration(listOf(1000L, 2500L, 1000L)))
    }

    @Test fun totalDurationClampsNegativeLengths() {
        assertEquals(1200L, TimelineMath.totalDuration(listOf(1000L, -50L, 200L)))
    }

    @Test fun startOfUsesPreviousClips() {
        assertEquals(3500L, TimelineMath.startOf(2, listOf(1000L, 2500L, 400L)))
    }

    @Test fun locateFindsClipAndLocalOffset() {
        assertEquals(1 to 500L, TimelineMath.locate(1500L, listOf(1000L, 2000L)))
    }

    @Test fun locateClampsPastEndToLastClipEnd() {
        assertEquals(1 to 2000L, TimelineMath.locate(9000L, listOf(1000L, 2000L)))
    }

    @Test fun locateReturnsNullForEmptyTimeline() {
        assertNull(TimelineMath.locate(0L, emptyList()))
    }
}
