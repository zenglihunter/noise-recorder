package com.noiserecorder.app.storage

import com.noiserecorder.app.model.ExportedVideoMeta
import org.json.JSONObject
import java.io.File

/**
 * Manages the app's persistent exported videos folder (`filesDir/videos/<id>/`).
 * Each video folder holds:
 * - the exported MP4 file (`noise_YYYYMMDD_HHMMSS.mp4`)
 * - atomic `meta.json` (title, optional note, recorded timestamp, gallery MediaStore URI)
 * - optional cached thumbnail (`thumb.jpg`) for fast list rendering
 *
 * Zero storage permission is required to browse, play, edit, rename, share, or delete these videos.
 */
class ExportedVideoRepository(
    val rootDir: File
) {
    init {
        if (!rootDir.exists()) {
            rootDir.mkdirs()
        }
    }

    fun getVideoDir(id: String): File = File(rootDir, id)

    fun createVideoDir(id: String): File {
        val dir = getVideoDir(id)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun getVideoFile(meta: ExportedVideoMeta): File = File(getVideoDir(meta.id), meta.fileName)

    fun getThumbFile(meta: ExportedVideoMeta): File = File(getVideoDir(meta.id), "thumb.jpg")

    fun saveMetaAtomic(meta: ExportedVideoMeta) {
        val dir = createVideoDir(meta.id)
        val tmp = File(dir, "meta.json.tmp")
        val target = File(dir, "meta.json")
        tmp.writeText(metaToJson(meta).toString(2), Charsets.UTF_8)
        if (!tmp.renameTo(target)) {
            target.writeText(tmp.readText(Charsets.UTF_8), Charsets.UTF_8)
            tmp.delete()
        }
    }

    fun loadMeta(id: String): ExportedVideoMeta? {
        val file = File(getVideoDir(id), "meta.json")
        if (!file.exists()) return null
        return runCatching {
            jsonToMeta(JSONObject(file.readText(Charsets.UTF_8)))
        }.getOrNull()
    }

    fun listVideos(): List<ExportedVideoMeta> {
        val dirs = rootDir.listFiles()?.filter { it.isDirectory } ?: return emptyList()
        return dirs.mapNotNull { dir ->
            val metaFile = File(dir, "meta.json")
            if (!metaFile.exists()) return@mapNotNull null
            val meta = runCatching { jsonToMeta(JSONObject(metaFile.readText(Charsets.UTF_8))) }.getOrNull()
                ?: return@mapNotNull null
            val videoFile = File(dir, meta.fileName)
            if (!videoFile.exists() || videoFile.length() == 0L) return@mapNotNull null
            meta.copy(sizeBytes = videoFile.length())
        }.sortedByDescending { it.createdEpochMs }
    }

    fun renameVideo(id: String, newDisplayName: String): ExportedVideoMeta? {
        val current = loadMeta(id) ?: return null
        val trimmed = newDisplayName.trim().ifEmpty { current.displayName }
        val updated = current.copy(displayName = trimmed)
        saveMetaAtomic(updated)
        return updated
    }

    fun updateNote(id: String, newNote: String): ExportedVideoMeta? {
        val current = loadMeta(id) ?: return null
        val updated = current.copy(note = newNote.trim())
        saveMetaAtomic(updated)
        return updated
    }

    fun updateTitleAndNote(id: String, newDisplayName: String, newNote: String): ExportedVideoMeta? {
        val current = loadMeta(id) ?: return null
        val trimmedTitle = newDisplayName.trim().ifEmpty { current.displayName }
        val updated = current.copy(displayName = trimmedTitle, note = newNote.trim())
        saveMetaAtomic(updated)
        return updated
    }

    fun updateMediaStoreUri(id: String, uriString: String?): ExportedVideoMeta? {
        val current = loadMeta(id) ?: return null
        val updated = current.copy(mediaStoreUri = uriString)
        saveMetaAtomic(updated)
        return updated
    }

    fun deleteVideo(id: String): Boolean {
        val dir = getVideoDir(id)
        return if (dir.exists()) dir.deleteRecursively() else false
    }

    fun getTotalVideosBytes(): Long {
        return rootDir.listFiles()
            ?.filter { it.isDirectory }
            ?.sumOf { dir -> dir.walkTopDown().filter { it.isFile }.sumOf { it.length() } }
            ?: 0L
    }

    companion object {
        fun metaToJson(meta: ExportedVideoMeta): JSONObject {
            return JSONObject().apply {
                put("id", meta.id)
                put("fileName", meta.fileName)
                put("displayName", meta.displayName)
                put("note", meta.note)
                put("createdEpochMs", meta.createdEpochMs)
                put("recordedStartEpochMs", meta.recordedStartEpochMs)
                put("durationMs", meta.durationMs)
                put("sizeBytes", meta.sizeBytes)
                put("eventCount", meta.eventCount)
                put("sourceRecordingId", meta.sourceRecordingId)
                if (meta.mediaStoreUri != null) {
                    put("mediaStoreUri", meta.mediaStoreUri)
                }
            }
        }

        fun jsonToMeta(obj: JSONObject): ExportedVideoMeta {
            return ExportedVideoMeta(
                id = obj.getString("id"),
                fileName = obj.getString("fileName"),
                displayName = obj.optString("displayName", obj.getString("fileName")),
                note = obj.optString("note", ""),
                createdEpochMs = obj.optLong("createdEpochMs", 0L),
                recordedStartEpochMs = obj.optLong("recordedStartEpochMs", 0L),
                durationMs = obj.optLong("durationMs", 0L),
                sizeBytes = obj.optLong("sizeBytes", 0L),
                eventCount = obj.optInt("eventCount", 0),
                sourceRecordingId = obj.optString("sourceRecordingId", ""),
                mediaStoreUri = obj.optString("mediaStoreUri", "").takeIf { it.isNotBlank() }
            )
        }
    }
}
