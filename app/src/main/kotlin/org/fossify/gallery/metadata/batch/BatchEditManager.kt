package org.fossify.gallery.metadata.batch

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.fossify.gallery.metadata.core.FieldUpdate
import org.fossify.gallery.metadata.core.MediaMetadata
import org.fossify.gallery.metadata.core.MetadataClipboard
import org.fossify.gallery.metadata.core.MetadataEditPatch
import org.fossify.gallery.metadata.core.MetadataManager
import org.fossify.gallery.metadata.database.DeviceTemplateEntity
import org.fossify.gallery.metadata.database.FavoriteLocationEntity
import org.fossify.gallery.metadata.database.MetadataRepositories
import org.fossify.gallery.metadata.database.MetadataTemplateEntity
import org.fossify.gallery.metadata.privacy.PrivacyCleanOptions
import org.fossify.gallery.metadata.privacy.PrivacyCleaner
import org.fossify.gallery.metadata.time.FileNameTimeParser
import org.fossify.gallery.metadata.time.TimeSyncEngine
import org.fossify.gallery.metadata.time.VideoSyncPreset
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

enum class BatchOperationMode(val titleZh: String, val descZh: String) {
    UNIFIED_TIME("批量统一时间", "将所选文件统一设置为指定时间（视频自动按各自时长联动）"),
    TIME_OFFSET("批量时间偏移", "对所选文件整体增加或减少指定天/小时/分钟/秒（修正相机时钟或时区错误）"),
    SEQUENTIAL_TIME("批量递增时间", "从起始时间开始按固定间隔递增（适合扫描件或无时间戳连拍）"),
    VIDEO_DURATION_REPAIR("批量视频时长联动修复", "逐个读取每段视频真实时长，自动修复创建/修改/文件时间关系"),
    SYNC_FILE_TIME_FROM_META("批量同步文件时间 ← 元数据", "将文件修改时间 mtime 与内嵌拍摄时间对齐"),
    SYNC_META_FROM_FILE_TIME("批量修复元数据 ← 文件时间", "将文件 mtime 写入缺失或错误的内嵌拍摄时间"),
    SMART_FIX_FROM_FILENAME("批量按文件名智能修复时间", "自动识别 IMG_/VID_/PXL_/时间戳等文件名并写回元数据"),
    SET_LOCATION("批量修改 GPS 位置", "统一写入指定坐标或收藏地点（支持仅补全缺失）"),
    SET_DEVICE("批量修改设备 / 镜头信息", "应用设备模板或自定义品牌/型号/镜头/作者/版权"),
    APPLY_METADATA_TEMPLATE("批量应用元数据模板", "将保存的综合模板批量写入所选文件"),
    PRIVACY_CLEAN("批量清除敏感元数据", "按勾选项目批量清除 GPS、序列号、设备信息等隐私标签")
}

data class BatchItemPreview(val path: String, val fileName: String, val isVideo: Boolean, val summary: String, val patch: MetadataEditPatch?, val skipReason: String? = null)
data class BatchItemResult(val path: String, val fileName: String, val success: Boolean, val skipped: Boolean = false, val message: String = "")
data class BatchProgress(
    val batchTaskId: String = "", val total: Int = 0, val processed: Int = 0, val succeeded: Int = 0,
    val skipped: Int = 0, val failed: Int = 0, val currentFileName: String = "", val etaSeconds: Long = 0L,
    val isPaused: Boolean = false, val isFinished: Boolean = false, val isCancelled: Boolean = false,
    val results: List<BatchItemResult> = emptyList()
)

data class BatchRequest(
    val paths: List<String>, val mode: BatchOperationMode, val targetEpochMs: Long = System.currentTimeMillis(),
    val shiftDays: Int = 0, val shiftHours: Int = 0, val shiftMinutes: Int = 0, val shiftSeconds: Int = 0,
    val sequentialStepSec: Long = 5L, val videoPreset: VideoSyncPreset = VideoSyncPreset.PRESET_A_START_END_LINKED,
    val syncFileMtime: Boolean = true, val fillMissingOnly: Boolean = false,
    val latitude: Double? = null, val longitude: Double? = null, val altitude: Double? = null,
    val favoriteLocation: FavoriteLocationEntity? = null, val deviceTemplate: DeviceTemplateEntity? = null,
    val metadataTemplate: MetadataTemplateEntity? = null,
    val privacyOptions: PrivacyCleanOptions = PrivacyCleanOptions.recommendedShareClean(false),
    val customFilenameRegex: String? = null
)

class BatchEditManager(private val metadataManager: MetadataManager) {

    private val _progress = MutableStateFlow(BatchProgress())
    val progress: StateFlow<BatchProgress> = _progress.asStateFlow()
    private val paused = AtomicBoolean(false)
    private val cancelled = AtomicBoolean(false)

    fun togglePause() {
        val next = !paused.get()
        paused.set(next)
        _progress.value = _progress.value.copy(isPaused = next)
    }

    fun cancel() { cancelled.set(true); paused.set(false) }

    suspend fun buildPreview(request: BatchRequest, maxPreviewCount: Int = 50): List<BatchItemPreview> = withContext(Dispatchers.IO) {
        request.paths.take(maxPreviewCount).mapIndexed { idx, path ->
            buildSingleItemPreview(metadataManager.readMetadata(path), idx, request, "preview")
        }
    }

    suspend fun execute(request: BatchRequest): BatchProgress = withContext(Dispatchers.IO) {
        paused.set(false); cancelled.set(false)
        val batchId = "batch_${UUID.randomUUID().toString().take(8)}"
        val total = request.paths.size
        val startMs = System.currentTimeMillis()
        val results = mutableListOf<BatchItemResult>()
        _progress.value = BatchProgress(batchTaskId = batchId, total = total)
        var ok = 0; var skipped = 0; var failed = 0

        for ((index, path) in request.paths.withIndex()) {
            while (paused.get() && !cancelled.get() && isActive) delay(150)
            if (cancelled.get() || !isActive) {
                val fin = _progress.value.copy(isCancelled = true, isFinished = true, results = results.toList())
                _progress.value = fin
                return@withContext fin
            }
            val fileName = File(path).name
            val elapsed = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
            val eta = if (index > 0) ((elapsed / index) * (total - index)) / 1000L else 0L
            _progress.value = _progress.value.copy(currentFileName = fileName, etaSeconds = eta)

            try {
                val meta = metadataManager.readMetadata(path)
                val preview = buildSingleItemPreview(meta, index, request, batchId)
                if (preview.patch == null) {
                    skipped++
                    results.add(BatchItemResult(path, fileName, true, skipped = true, message = preview.skipReason ?: "无需修改"))
                } else {
                    val res = metadataManager.writeMetadata(path, preview.patch)
                    if (res.success) { ok++; results.add(BatchItemResult(path, fileName, true, message = preview.summary)) }
                    else { failed++; results.add(BatchItemResult(path, fileName, false, message = res.errorMessage ?: "写入失败")) }
                }
            } catch (ce: CancellationException) { throw ce }
            catch (e: Exception) { failed++; results.add(BatchItemResult(path, fileName, false, message = e.message ?: "异常")) }

            _progress.value = _progress.value.copy(processed = index + 1, succeeded = ok, skipped = skipped, failed = failed, results = results.toList())
        }
        val done = _progress.value.copy(isFinished = true, etaSeconds = 0L, currentFileName = "")
        _progress.value = done
        done
    }

    private fun buildSingleItemPreview(meta: MediaMetadata, index: Int, req: BatchRequest, batchId: String): BatchItemPreview {
        val off = TimeSyncEngine.defaultLocalOffsetSeconds()
        fun timePatchForEpoch(epochMs: Long): MetadataEditPatch = if (meta.isVideo) {
            val l = TimeSyncEngine.computeVideoTimesFromStart(epochMs, meta.videoDurationMs ?: 0L, off, req.videoPreset)
            MetadataEditPatch(
                videoCreateEpochMs = FieldUpdate.Set(l.mediaCreateEpochMs), videoModifyEpochMs = FieldUpdate.Set(l.mediaModifyEpochMs),
                videoTrackCreateEpochMs = FieldUpdate.Set(l.trackCreateEpochMs), videoTrackModifyEpochMs = FieldUpdate.Set(l.trackModifyEpochMs),
                quickTimeCreationDateIso = FieldUpdate.Set(l.quickTimeCreationIso), xmpCreateDate = FieldUpdate.Set(l.quickTimeCreationIso),
                videoSyncPresetUsed = req.videoPreset,
                fileMtimeMs = if (req.syncFileMtime && l.fileMtimeMs != null) FieldUpdate.Set(l.fileMtimeMs) else FieldUpdate.Unchanged,
                mediaStoreDateTakenMs = FieldUpdate.Set(l.mediaStoreDateTakenMs), batchTaskId = batchId
            )
        } else {
            val u = TimeSyncEngine.buildUnifiedPhotoTimes(epochMs, off)
            MetadataEditPatch(
                dateTimeOriginal = FieldUpdate.Set(u.dateTimeOriginal), dateTimeDigitized = FieldUpdate.Set(u.dateTimeDigitized),
                dateTimeModifiedExif = FieldUpdate.Set(u.dateTimeModified), offsetTimeOriginal = FieldUpdate.Set(u.offsetString),
                offsetTimeDigitized = FieldUpdate.Set(u.offsetString), offsetTime = FieldUpdate.Set(u.offsetString),
                gpsDateStamp = FieldUpdate.Set(u.gpsDateStamp), gpsTimeStamp = FieldUpdate.Set(u.gpsTimeStamp),
                xmpCreateDate = FieldUpdate.Set(u.xmpCreateDate),
                fileMtimeMs = if (req.syncFileMtime) FieldUpdate.Set(u.fileMtimeMs) else FieldUpdate.Unchanged,
                mediaStoreDateTakenMs = FieldUpdate.Set(u.mediaStoreDateTakenMs), batchTaskId = batchId
            )
        }

        return when (req.mode) {
            BatchOperationMode.UNIFIED_TIME -> BatchItemPreview(meta.path, meta.fileName, meta.isVideo, "设为 ${TimeSyncEngine.formatDisplayDateTime(req.targetEpochMs, off)}", timePatchForEpoch(req.targetEpochMs))
            BatchOperationMode.SEQUENTIAL_TIME -> { val t = req.targetEpochMs + index * req.sequentialStepSec * 1000L; BatchItemPreview(meta.path, meta.fileName, meta.isVideo, "递增设为 ${TimeSyncEngine.formatDisplayDateTime(t, off)}", timePatchForEpoch(t)) }
            BatchOperationMode.TIME_OFFSET -> {
                val base = meta.primaryCaptureEpochMs() ?: return BatchItemPreview(meta.path, meta.fileName, meta.isVideo, "", null, "缺少原时间")
                val shifted = TimeSyncEngine.shiftEpochMs(base, req.shiftDays, req.shiftHours, req.shiftMinutes, req.shiftSeconds)
                BatchItemPreview(meta.path, meta.fileName, meta.isVideo, "偏移至 ${TimeSyncEngine.formatDisplayDateTime(shifted, off)}", timePatchForEpoch(shifted))
            }
            BatchOperationMode.VIDEO_DURATION_REPAIR -> {
                if (!meta.isVideo) return BatchItemPreview(meta.path, meta.fileName, false, "", null, "非视频文件已跳过")
                val base = meta.primaryCaptureEpochMs() ?: return BatchItemPreview(meta.path, meta.fileName, true, "", null, "缺少基准时间")
                BatchItemPreview(meta.path, meta.fileName, true, "时长 ${TimeSyncEngine.formatDurationReadable(meta.videoDurationMs ?: 0L)} → 联动开始/结束时间", timePatchForEpoch(base))
            }
            BatchOperationMode.SYNC_FILE_TIME_FROM_META -> {
                val taken = meta.primaryCaptureEpochMs() ?: return BatchItemPreview(meta.path, meta.fileName, meta.isVideo, "", null, "无内嵌拍摄时间")
                val mtime = if (meta.isVideo && meta.videoDurationMs != null && req.videoPreset == VideoSyncPreset.PRESET_A_START_END_LINKED) taken + meta.videoDurationMs else taken
                BatchItemPreview(meta.path, meta.fileName, meta.isVideo, "文件 mtime → ${TimeSyncEngine.formatDisplayDateTime(mtime, off)}", MetadataEditPatch(fileMtimeMs = FieldUpdate.Set(mtime), mediaStoreDateTakenMs = FieldUpdate.Set(taken), videoSyncPresetUsed = VideoSyncPreset.PRESET_E_FILE_MTIME_ONLY, batchTaskId = batchId))
            }
            BatchOperationMode.SYNC_META_FROM_FILE_TIME -> {
                val mtime = meta.fileTimes.mtimeMs ?: return BatchItemPreview(meta.path, meta.fileName, meta.isVideo, "", null, "无法读取文件 mtime")
                val start = if (meta.isVideo && meta.videoDurationMs != null && req.videoPreset == VideoSyncPreset.PRESET_A_START_END_LINKED) (mtime - meta.videoDurationMs).coerceAtLeast(0L) else mtime
                BatchItemPreview(meta.path, meta.fileName, meta.isVideo, "由 mtime 写入 ${TimeSyncEngine.formatDisplayDateTime(start, off)}", timePatchForEpoch(start))
            }
            BatchOperationMode.SMART_FIX_FROM_FILENAME -> {
                val parsed = FileNameTimeParser.parse(meta.fileName, off, req.customFilenameRegex) ?: return BatchItemPreview(meta.path, meta.fileName, meta.isVideo, "", null, "文件名未识别出时间")
                BatchItemPreview(meta.path, meta.fileName, meta.isVideo, "${parsed.matchedPatternName} → ${TimeSyncEngine.formatDisplayDateTime(parsed.epochMs, off)}", timePatchForEpoch(parsed.epochMs))
            }
            BatchOperationMode.SET_LOCATION -> {
                val lat = req.favoriteLocation?.latitude ?: req.latitude; val lon = req.favoriteLocation?.longitude ?: req.longitude
                val alt = req.favoriteLocation?.altitude ?: req.altitude
                if (lat == null || lon == null) return BatchItemPreview(meta.path, meta.fileName, meta.isVideo, "", null, "未选择目标位置")
                if (req.fillMissingOnly && meta.latitude != null && meta.longitude != null) return BatchItemPreview(meta.path, meta.fileName, meta.isVideo, "", null, "已有 GPS 坐标（仅补全模式跳过）")
                BatchItemPreview(meta.path, meta.fileName, meta.isVideo, "写入位置 ${req.favoriteLocation?.name ?: "%.4f, %.4f".format(lat, lon)}", MetadataEditPatch(latitude = FieldUpdate.Set(lat), longitude = FieldUpdate.Set(lon), altitudeMeters = alt?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged, locationNote = req.favoriteLocation?.name?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged, batchTaskId = batchId))
            }
            BatchOperationMode.SET_DEVICE -> {
                val d = req.deviceTemplate ?: return BatchItemPreview(meta.path, meta.fileName, meta.isVideo, "", null, "未选择设备模板")
                var p = MetadataEditPatch(
                    make = d.make.takeIf { it.isNotBlank() }?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                    model = d.model.takeIf { it.isNotBlank() }?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                    lensMake = d.lensMake.takeIf { it.isNotBlank() }?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                    lensModel = d.lensModel.takeIf { it.isNotBlank() }?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                    lensSpecification = d.lensSpecification.takeIf { it.isNotBlank() }?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                    software = d.software.takeIf { it.isNotBlank() }?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                    artist = d.artist.takeIf { it.isNotBlank() }?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                    copyright = d.copyright.takeIf { it.isNotBlank() }?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                    batchTaskId = batchId
                )
                if (req.fillMissingOnly) p = MetadataClipboard.adaptPatchForTarget(p, meta, true)
                BatchItemPreview(meta.path, meta.fileName, meta.isVideo, "应用设备模板：${d.name}", p)
            }
            BatchOperationMode.APPLY_METADATA_TEMPLATE -> {
                val tpl = req.metadataTemplate ?: return BatchItemPreview(meta.path, meta.fileName, meta.isVideo, "", null, "未选择元数据模板")
                val raw = MetadataRepositories.decodeTemplateToPatch(tpl).copy(batchTaskId = batchId)
                BatchItemPreview(meta.path, meta.fileName, meta.isVideo, "应用模板：${tpl.name}", MetadataClipboard.adaptPatchForTarget(raw, meta, req.fillMissingOnly || tpl.fillMissingOnly))
            }
            BatchOperationMode.PRIVACY_CLEAN -> BatchItemPreview(meta.path, meta.fileName, meta.isVideo, "按规则清除隐私元数据", PrivacyCleaner.buildCleanPatch(req.privacyOptions).copy(batchTaskId = batchId))
        }
    }
}
