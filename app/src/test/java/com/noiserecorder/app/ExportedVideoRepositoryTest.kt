package com.noiserecorder.app

import com.noiserecorder.app.model.ExportedVideoMeta
import com.noiserecorder.app.storage.ExportedVideoRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class ExportedVideoRepositoryTest {

    @Test
    fun saveListRenameUpdateNoteAndDeleteVideo() {
        val tempRoot = createTempDirectory("noise_vid_test_").toFile()
        try {
            val repo = ExportedVideoRepository(tempRoot)
            val id1 = "vid_20261227_093640_aaaa"
            val dir1 = repo.createVideoDir(id1)
            val f1 = File(dir1, "noise_20261227_093640.mp4")
            f1.writeBytes(ByteArray(2048) { 0x11 })

            val meta1 = ExportedVideoMeta(
                id = id1,
                fileName = f1.name,
                displayName = "噪音视频 12-27 09:36",
                note = "",
                createdEpochMs = 1_700_000_000_000L,
                recordedStartEpochMs = 1_699_999_900_000L,
                durationMs = 24_000L,
                sizeBytes = 0L, // listVideos should refresh real file length
                eventCount = 3,
                sourceRecordingId = "rec_001",
                mediaStoreUri = "content://media/external/video/media/42"
            )
            repo.saveMetaAtomic(meta1)

            // Orphan directory without video file should be ignored safely
            val orphanDir = repo.createVideoDir("vid_empty")
            repo.saveMetaAtomic(meta1.copy(id = "vid_empty", fileName = "missing.mp4"))
            assertTrue(orphanDir.exists())

            val list = repo.listVideos()
            assertEquals(1, list.size)
            assertEquals(2048L, list[0].sizeBytes)
            assertEquals("content://media/external/video/media/42", list[0].mediaStoreUri)

            // Edit title and note
            val updated = repo.updateTitleAndNote(id1, "凌晨脚步声", "楼上拖椅子")
            assertNotNull(updated)
            assertEquals("凌晨脚步声", updated!!.displayName)
            assertEquals("楼上拖椅子", updated.note)

            // Clear mediaStoreUri safely
            val cleared = repo.updateMediaStoreUri(id1, null)
            assertNotNull(cleared)
            assertNull(cleared!!.mediaStoreUri)

            // Delete removes folder & video
            assertTrue(repo.deleteVideo(id1))
            assertTrue(repo.listVideos().isEmpty())
            assertNull(repo.loadMeta(id1))
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
