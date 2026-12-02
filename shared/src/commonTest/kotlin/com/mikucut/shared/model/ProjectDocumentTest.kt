package com.mikucut.shared.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ProjectDocumentTest {
    @Test fun portableProjectRoundTrips() {
        val project = ProjectDocument(
            id = "test", name = "Miku edit",
            assets = listOf(AssetReference("a1", "assets/clip.mp4", "clip.mp4", "video/mp4")),
            clips = listOf(TimelineClip("c1", "a1", startMs = 250, sourceOutMs = 5000))
        )
        assertEquals(project, ProjectCodec.decode(ProjectCodec.encode(project)))
    }

    @Test fun missingAssetIsRejected() {
        val project = ProjectDocument(id = "test", name = "Test", clips = listOf(TimelineClip("c1", "missing")))
        assertTrue(project.validate().any { it.contains("missing asset") })
    }
}
