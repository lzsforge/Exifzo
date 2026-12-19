package org.fossify.gallery.metadata.time

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.provider.MediaStore
import org.fossify.gallery.metadata.core.FileTimeInfo
import org.fossify.gallery.metadata.core.FileTimeWriteReport
import org.fossify.gallery.metadata.core.MediaStoreTimeInfo
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes

/**
 * Reads & writes filesystem `mtime` and Android MediaStore timestamps honestly:
 * - Reads `mtime`, `birthTime` (if exposed by `BasicFileAttributes`), and `accessTime`.
 * - Never fakes Birth Time modification on Android: always reports `birthTimeSupported = false`.
 */
object FileTimeManager {

    fun readFileSystemTimes(file: File): FileTimeInfo {
        if (!file.exists()) return FileTimeInfo()
        val mtime = file.lastModified().takeIf { it > 0L }
        var birthMs: Long? = null
        var accessMs: Long? = null
        try {
            val attrs = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java)
            birthMs = attrs.creationTime()?.toMillis()?.takeIf { it > 0L }
            accessMs = attrs.lastAccessTime()?.toMillis()?.takeIf { it > 0L }
        } catch (_: Exception) {}
        return FileTimeInfo(
            mtimeMs = mtime,
            birthTimeMs = birthMs,
            accessTimeMs = accessMs,
            canModifyMtime = file.canWrite(),
            canModifyBirthTime = false
        )
    }

    fun readMediaStoreTimes(context: Context, path: String, isVideo: Boolean): MediaStoreTimeInfo {
        val uri = if (isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            MediaStore.MediaColumns.DATE_TAKEN,
            MediaStore.MediaColumns.DATE_ADDED,
            MediaStore.MediaColumns.DATE_MODIFIED
        )
        return try {
            context.contentResolver.query(
                uri, projection, "${MediaStore.MediaColumns.DATA} = ?", arrayOf(path), null
            )?.use { c ->
                if (c.moveToFirst()) {
                    MediaStoreTimeInfo(
                        dateTakenMs = c.getLong(0).takeIf { it > 0L },
                        dateAddedSec = c.getLong(1).takeIf { it > 0L },
                        dateModifiedSec = c.getLong(2).takeIf { it > 0L }
                    )
                } else MediaStoreTimeInfo()
            } ?: MediaStoreTimeInfo()
        } catch (_: Exception) {
            MediaStoreTimeInfo()
        }
    }

    fun applyFileTimesAndRefreshMediaStore(
        context: Context,
        file: File,
        isVideo: Boolean,
        desiredMtimeMs: Long?,
        desiredBirthTimeMs: Long?,
        desiredDateTakenMs: Long?
    ): FileTimeWriteReport {
        var mtimeOk = false
        val notes = mutableListOf<String>()

        if (desiredMtimeMs != null && desiredMtimeMs > 0L) {
            mtimeOk = try {
                file.setLastModified(desiredMtimeMs)
            } catch (_: Exception) {
                false
            }
            if (!mtimeOk) notes.add("文件 mtime 同步受系统存储权限限制未能写入")
        }

        if (desiredBirthTimeMs != null) {
            notes.add("Android 文件系统不支持修改文件创建时间 (Birth Time)，未修改该字段")
        }

        // Update MediaStore row if accessible and trigger MediaScanner refresh
        var msRefreshed = false
        try {
            val uri = if (isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            val cv = ContentValues().apply {
                if (desiredDateTakenMs != null && desiredDateTakenMs > 0L) {
                    put(MediaStore.MediaColumns.DATE_TAKEN, desiredDateTakenMs)
                }
                if (desiredMtimeMs != null && desiredMtimeMs > 0L) {
                    put(MediaStore.MediaColumns.DATE_MODIFIED, desiredMtimeMs / 1000L)
                }
            }
            if (cv.size() > 0) {
                val updated = context.contentResolver.update(
                    uri, cv, "${MediaStore.MediaColumns.DATA} = ?", arrayOf(file.absolutePath)
                )
                if (updated > 0) msRefreshed = true
            }
            MediaScannerConnection.scanFile(context, arrayOf(file.absolutePath), null) { _, _ -> }
            msRefreshed = true
        } catch (_: Exception) {}

        return FileTimeWriteReport(
            mtimeUpdated = mtimeOk,
            birthTimeSupported = false,
            birthTimeUpdated = false,
            mediaStoreRefreshed = msRefreshed,
            message = notes.joinToString("；")
        )
    }
}
