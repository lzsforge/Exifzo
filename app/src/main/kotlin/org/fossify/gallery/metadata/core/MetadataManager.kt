package org.fossify.gallery.metadata.core

import android.content.Context
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.fossify.gallery.extensions.config
import org.fossify.gallery.helpers.BACKUP_MODE_FULL_FILE
import org.fossify.gallery.helpers.BACKUP_MODE_SAVE_COPY
import org.fossify.gallery.metadata.backup.MetadataBackupManager
import org.fossify.gallery.metadata.database.EditHistoryEntity
import org.fossify.gallery.metadata.database.MetadataRepositories
import org.fossify.gallery.metadata.photo.PhotoMetadataHandler
import org.fossify.gallery.metadata.privacy.PrivacyCleanOptions
import org.fossify.gallery.metadata.privacy.PrivacyCleaner
import org.fossify.gallery.metadata.time.FileTimeManager
import org.fossify.gallery.metadata.time.TimeSyncEngine
import org.fossify.gallery.metadata.time.VideoSyncPreset
import org.fossify.gallery.metadata.validation.MetadataValidator
import org.fossify.gallery.metadata.video.VideoMetadataHandler
import java.io.File

class MetadataManager private constructor(private val appContext: Context) {

    val repositories: MetadataRepositories by lazy { MetadataRepositories(appContext) }
    val backupManager: MetadataBackupManager by lazy { MetadataBackupManager(appContext) }

    private data class CachedEntry(val mtime: Long, val size: Long, val meta: MediaMetadata)
    private val cache = LruCache<String, CachedEntry>(120)

    fun invalidateCache(path: String) {
        cache.remove(path)
    }

    suspend fun readMetadata(path: String, forceRefresh: Boolean = false): MediaMetadata = withContext(Dispatchers.IO) {
        val file = File(path)
        if (!file.exists()) return@withContext MediaMetadata(path = path, fileName = file.name)
        val mtime = file.lastModified(); val size = file.length()
        if (!forceRefresh) {
            cache.get(path)?.let { hit -> if (hit.mtime == mtime && hit.size == size) return@withContext hit.meta }
        }
        val format = MetadataCapabilityRegistry.detectFormat(file)
        val capability = MetadataCapabilityRegistry.capabilityOf(format)
        val baseMeta = if (format.isVideo) VideoMetadataHandler.readVideoMetadata(file, format, capability)
        else PhotoMetadataHandler.readPhotoMetadata(file, format, capability)
        val full = baseMeta.copy(
            fileTimes = FileTimeManager.readFileSystemTimes(file),
            mediaStoreTimes = FileTimeManager.readMediaStoreTimes(appContext, file.absolutePath, format.isVideo)
        )
        cache.put(path, CachedEntry(mtime, size, full))
        full
    }

    suspend fun writeMetadata(path: String, rawPatch: MetadataEditPatch): MetadataWriteResult = withContext(Dispatchers.IO) {
        val file = File(path)
        val beforeMeta = readMetadata(path, forceRefresh = true)
        val backupMode = appContext.config.metadataBackupMode
        val effectivePatch = if (!rawPatch.saveAsCopy && backupMode == BACKUP_MODE_SAVE_COPY) rawPatch.copy(saveAsCopy = true) else rawPatch

        val validation = MetadataValidator.validateBeforeWrite(file, beforeMeta, effectivePatch)
        if (!validation.isValid) {
            return@withContext MetadataWriteResult(false, path, errorMessage = validation.errors.joinToString("\n") { it.message })
        }

        val originalMtime = beforeMeta.fileTimes.mtimeMs ?: file.lastModified().takeIf { it > 0L }
        val backupFilePath = if (!effectivePatch.saveAsCopy) backupManager.createFullFileBackupIfNeeded(file, backupMode) else null
        val isFileTimeOnly = !effectivePatch.hasAnyMetadataChange() || effectivePatch.videoSyncPresetUsed == VideoSyncPreset.PRESET_E_FILE_MTIME_ONLY

        var outputPath = path; var wroteToSidecar = false; var sidecarPath: String? = null
        var losslessVerified = true; val warnings = mutableListOf<String>()

        if (!isFileTimeOnly) {
            val res = if (beforeMeta.isVideo) VideoMetadataHandler.writeVideoMetadataLossless(file, effectivePatch, beforeMeta.format, beforeMeta.capability)
            else PhotoMetadataHandler.writePhotoMetadataLossless(file, effectivePatch, beforeMeta.format, beforeMeta.capability)
            if (!res.success) return@withContext MetadataWriteResult(false, path, errorMessage = res.errorMessage)
            outputPath = res.outputPath; wroteToSidecar = res.wroteToSidecar; sidecarPath = res.sidecarPath
            losslessVerified = res.losslessVerified; warnings.addAll(res.warnings)
        }

        val desiredMtime: Long? = when (val fm = effectivePatch.fileMtimeMs) {
            is FieldUpdate.Set -> fm.value
            else -> if (!effectivePatch.hasAnyTimeChange() && effectivePatch.preserveOriginalMtimeIfUnchanged && appContext.config.keepMtimeOnNonTimeEdit) originalMtime else null
        }
        val desiredBirth: Long? = (effectivePatch.fileBirthTimeMs as? FieldUpdate.Set)?.value
        val desiredDateTaken: Long? = (effectivePatch.mediaStoreDateTakenMs as? FieldUpdate.Set)?.value
            ?: (effectivePatch.videoCreateEpochMs as? FieldUpdate.Set)?.value
            ?: (effectivePatch.dateTimeOriginal as? FieldUpdate.Set)?.value?.let {
                TimeSyncEngine.parseExifDateTimeToEpochMs(it, (effectivePatch.offsetTimeOriginal as? FieldUpdate.Set)?.value)
            }

        val fsReport = FileTimeManager.applyFileTimesAndRefreshMediaStore(
            appContext, File(outputPath), beforeMeta.isVideo, desiredMtime, desiredBirth, desiredDateTaken
        )

        cache.remove(path); cache.remove(outputPath)
        val afterMeta = readMetadata(outputPath, forceRefresh = true)
        val diffs = MetadataValidator.buildDiffItems(beforeMeta, effectivePatch)
        val summary = if (diffs.isNotEmpty()) diffs.take(3).joinToString("、") { it.fieldLabel } + if (diffs.size > 3) " 等 ${diffs.size} 项" else "" else "元数据更新"

        val historyId = try {
            repositories.history.insert(
                EditHistoryEntity(
                    mediaPath = outputPath, fileName = File(outputPath).name, batchTaskId = effectivePatch.batchTaskId,
                    summary = summary, beforeSnapshotJson = MetadataBackupManager.serializeSnapshot(beforeMeta),
                    afterSnapshotJson = MetadataBackupManager.serializeSnapshot(afterMeta),
                    backupMode = backupMode, backupFilePath = backupFilePath, canUndo = !effectivePatch.saveAsCopy
                )
            )
        } catch (_: Exception) { null }

        MetadataWriteResult(true, outputPath, wroteToSidecar, sidecarPath, historyId, losslessVerified, fsReport, warnings)
    }

    suspend fun undoHistoryEntry(historyId: Long): MetadataWriteResult = withContext(Dispatchers.IO) {
        val entry = repositories.history.getById(historyId) ?: return@withContext MetadataWriteResult(false, "", errorMessage = "找不到该历史记录")
        if (!entry.canUndo) return@withContext MetadataWriteResult(false, entry.mediaPath, errorMessage = "该记录已撤销或不可撤销")
        val res = if (entry.backupMode == BACKUP_MODE_FULL_FILE && !entry.backupFilePath.isNullOrBlank()) {
            val ok = backupManager.restoreFullFileBackup(entry.backupFilePath, entry.mediaPath)
            if (ok) {
                cache.remove(entry.mediaPath)
                FileTimeManager.applyFileTimesAndRefreshMediaStore(appContext, File(entry.mediaPath), false, null, null, null)
                MetadataWriteResult(true, entry.mediaPath, losslessVerified = true)
            } else MetadataWriteResult(false, entry.mediaPath, errorMessage = "完整备份文件已丢失，无法恢复")
        } else {
            writeMetadata(entry.mediaPath, MetadataBackupManager.buildRestorePatchFromSnapshot(entry.beforeSnapshotJson).copy(saveAsCopy = false))
        }
        if (res.success) repositories.history.markUndone(historyId)
        res
    }

    suspend fun undoBatchTask(batchTaskId: String): Pair<Int, Int> = withContext(Dispatchers.IO) {
        val entries = repositories.history.getByBatchId(batchTaskId).filter { it.canUndo }
        var ok = 0; var fail = 0
        for (e in entries) { if (undoHistoryEntry(e.id).success) ok++ else fail++ }
        ok to fail
    }

    suspend fun createCleanCopyForShare(sourcePath: String, options: PrivacyCleanOptions): MetadataWriteResult = withContext(Dispatchers.IO) {
        val src = File(sourcePath)
        val shareDir = File(appContext.cacheDir, "metagallery_clean_share").apply { if (!exists()) mkdirs() }
        val cleanDest = File(shareDir, "clean_${System.currentTimeMillis()}_${src.name}")
        try {
            src.copyTo(cleanDest, overwrite = true)
            val patch = PrivacyCleaner.buildCleanPatch(options.copy(saveAsCleanCopy = false))
            val meta = readMetadata(cleanDest.absolutePath, forceRefresh = true)
            val r = if (meta.isVideo) VideoMetadataHandler.writeVideoMetadataLossless(cleanDest, patch, meta.format, meta.capability)
            else PhotoMetadataHandler.writePhotoMetadataLossless(cleanDest, patch, meta.format, meta.capability)
            MetadataWriteResult(r.success, r.outputPath, r.wroteToSidecar, r.sidecarPath, null, r.losslessVerified, warnings = r.warnings, errorMessage = r.errorMessage)
        } catch (e: Exception) {
            MetadataWriteResult(false, sourcePath, errorMessage = "生成干净分享副本失败: ${e.message}")
        }
    }

    companion object {
        @Volatile private var INSTANCE: MetadataManager? = null
        fun getInstance(context: Context): MetadataManager =
            INSTANCE ?: synchronized(this) { INSTANCE ?: MetadataManager(context.applicationContext).also { INSTANCE = it } }
    }
}
