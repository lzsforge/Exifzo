package org.fossify.gallery.metadata.time

import org.fossify.gallery.metadata.core.MediaMetadata
import kotlin.math.abs

/**
 * Multi-source time inference, anomaly detection, duplicate-timestamp cluster detection,
 * and neighbor interpolation engine.
 */
object TimeInferenceEngine {

    private const val YEAR_2000_MS = 946_684_800_000L

    fun analyze(
        meta: MediaMetadata,
        nowMs: Long = System.currentTimeMillis(),
        customFilenameRegex: String? = null
    ): TimeInferenceReport {
        val candidates = mutableListOf<TimeCandidate>()
        val anomalies = mutableListOf<TimeAnomaly>()
        val localOff = TimeSyncEngine.defaultLocalOffsetSeconds()

        // Collect all candidate sources
        if (!meta.isVideo) {
            meta.dateTimeOriginal?.let { raw ->
                val ms = TimeSyncEngine.parseExifDateTimeToEpochMs(raw, meta.offsetTimeOriginal)
                candidates.add(
                    TimeCandidate(
                        sourceName = "EXIF DateTimeOriginal",
                        rawValue = if (meta.offsetTimeOriginal != null) "$raw (${meta.offsetTimeOriginal})" else raw,
                        epochMs = ms,
                        offsetSeconds = TimeSyncEngine.parseOffsetStringToSeconds(meta.offsetTimeOriginal),
                        confidence = if (meta.offsetTimeOriginal != null) ConfidenceLevel.HIGH else ConfidenceLevel.MEDIUM
                    )
                )
            }
            meta.dateTimeDigitized?.let { raw ->
                if (raw != meta.dateTimeOriginal) {
                    candidates.add(
                        TimeCandidate(
                            sourceName = "EXIF DateTimeDigitized",
                            rawValue = raw,
                            epochMs = TimeSyncEngine.parseExifDateTimeToEpochMs(raw, meta.offsetTimeDigitized),
                            offsetSeconds = TimeSyncEngine.parseOffsetStringToSeconds(meta.offsetTimeDigitized),
                            confidence = ConfidenceLevel.MEDIUM
                        )
                    )
                }
            }
            if (!meta.gpsDateStamp.isNullOrBlank() && !meta.gpsTimeStamp.isNullOrBlank()) {
                val gpsRaw = "${meta.gpsDateStamp} ${meta.gpsTimeStamp}"
                val gpsMs = TimeSyncEngine.parseExifDateTimeToEpochMs(gpsRaw, "+00:00")
                candidates.add(TimeCandidate("GPS UTC 时间戳", "$gpsRaw UTC", gpsMs, 0, ConfidenceLevel.HIGH))
            }
        } else {
            meta.quickTimeCreationDateRaw?.let { raw ->
                candidates.add(
                    TimeCandidate(
                        sourceName = "QuickTime CreationDate",
                        rawValue = raw,
                        epochMs = TimeSyncEngine.parseIsoDateTimeToEpochMs(raw),
                        confidence = ConfidenceLevel.HIGH
                    )
                )
            }
            meta.videoCreateEpochMs?.let { ms ->
                candidates.add(
                    TimeCandidate(
                        sourceName = "MP4 mvhd 创建时间",
                        rawValue = TimeSyncEngine.formatDisplayDateTime(ms, localOff),
                        epochMs = ms,
                        confidence = ConfidenceLevel.HIGH
                    )
                )
            }
        }

        meta.xmpCreateDate?.let { raw ->
            candidates.add(
                TimeCandidate("XMP CreateDate", raw, TimeSyncEngine.parseIsoDateTimeToEpochMs(raw), confidence = ConfidenceLevel.MEDIUM)
            )
        }

        val parsedName = FileNameTimeParser.parse(meta.fileName, localOff, customFilenameRegex)
        if (parsedName != null) {
            candidates.add(
                TimeCandidate(
                    sourceName = "文件名 (${parsedName.matchedPatternName})",
                    rawValue = parsedName.matchedText,
                    epochMs = parsedName.epochMs,
                    offsetSeconds = if (parsedName.isUtc) 0 else localOff,
                    confidence = if (parsedName.isDateOnly) ConfidenceLevel.LOW else ConfidenceLevel.HIGH,
                    isDateOnly = parsedName.isDateOnly
                )
            )
        }

        meta.mediaStoreTimes.dateTakenMs?.let { ms ->
            candidates.add(
                TimeCandidate("MediaStore DATE_TAKEN", TimeSyncEngine.formatDisplayDateTime(ms, localOff), ms, localOff, ConfidenceLevel.MEDIUM)
            )
        }
        meta.fileTimes.mtimeMs?.let { ms ->
            candidates.add(
                TimeCandidate("文件修改时间 (mtime)", TimeSyncEngine.formatDisplayDateTime(ms, localOff), ms, localOff, ConfidenceLevel.LOW)
            )
        }

        // Anomaly checks
        val primary = meta.primaryCaptureEpochMs()
        val hasEmbeddedCapture = if (meta.isVideo) {
            meta.quickTimeCreationDateRaw != null || meta.videoCreateEpochMs != null
        } else {
            !meta.dateTimeOriginal.isNullOrBlank()
        }

        if (!hasEmbeddedCapture) {
            anomalies.add(
                TimeAnomaly(
                    TimeAnomalyType.MISSING_CAPTURE_TIME,
                    "文件缺少内嵌拍摄时间标签，在跨设备拷贝或云相册同步时容易时间错乱。",
                    "建议使用文件名或文件时间一键写回内嵌元数据"
                )
            )
        }
        if (!meta.isVideo && !meta.dateTimeOriginal.isNullOrBlank() && meta.offsetTimeOriginal.isNullOrBlank()) {
            anomalies.add(
                TimeAnomaly(
                    TimeAnomalyType.MISSING_TIMEZONE_OFFSET,
                    "存在 DateTimeOriginal 但缺少 OffsetTimeOriginal 时区偏移标签。",
                    "建议补充正确的时区偏移（如 +08:00）"
                )
            )
        }
        if (primary != null) {
            if (primary > nowMs + 3_600_000L) {
                anomalies.add(
                    TimeAnomaly(
                        TimeAnomalyType.FUTURE_TIMESTAMP,
                        "拍摄时间晚于当前时间（${TimeSyncEngine.formatDisplayDateTime(primary, localOff)}）。",
                        "请检查相机时钟或使用时间偏移修正"
                    )
                )
            }
            if (primary < YEAR_2000_MS) {
                anomalies.add(
                    TimeAnomaly(
                        TimeAnomalyType.EPOCH_1970_OR_1904,
                        "拍摄时间早于 2000 年（疑似 1970/1904 零点重置）。",
                        "建议根据文件名或同组照片插值恢复"
                    )
                )
            }
            if (parsedName != null && !parsedName.isDateOnly && abs(primary - parsedName.epochMs) > 3_600_000L) {
                anomalies.add(
                    TimeAnomaly(
                        TimeAnomalyType.CONFLICT_WITH_FILENAME,
                        "内嵌时间与文件名时间 (${parsedName.matchedText}) 相差超过 1 小时。",
                        "可一键以文件名时间为准同步修复"
                    )
                )
            }
            val mtime = meta.fileTimes.mtimeMs
            if (mtime != null && abs(primary - mtime) > 86_400_000L) {
                anomalies.add(
                    TimeAnomaly(
                        TimeAnomalyType.CONFLICT_WITH_MTIME,
                        "内嵌拍摄时间与文件 mtime 相差超过 24 小时。",
                        "可使用“同步文件时间”将 mtime 对齐内嵌拍摄时间"
                    )
                )
            }
        }

        if (meta.isVideo && meta.videoCreateEpochMs != null && meta.videoModifyEpochMs != null && meta.videoDurationMs != null && meta.videoDurationMs > 2000L) {
            val expectedEnd = meta.videoCreateEpochMs + meta.videoDurationMs
            val diffFromEnd = abs(meta.videoModifyEpochMs - expectedEnd)
            val diffFromStart = abs(meta.videoModifyEpochMs - meta.videoCreateEpochMs)
            if (diffFromEnd > 5_000L && diffFromStart > 5_000L) {
                anomalies.add(
                    TimeAnomaly(
                        TimeAnomalyType.VIDEO_DURATION_MISMATCH,
                        "视频容器修改时间既不等于开始时间，也不等于开始时间 + 时长 (${TimeSyncEngine.formatDurationReadable(meta.videoDurationMs)})。",
                        "建议使用视频智能开始/结束联动一键修复"
                    )
                )
            }
        }

        val recommended = candidates
            .filter { it.epochMs != null && it.epochMs in YEAR_2000_MS..(nowMs + 3_600_000L) }
            .maxByOrNull { it.confidence.score }

        return TimeInferenceReport(candidates, anomalies, recommended)
    }

    /** Detects clusters of >= [minClusterSize] files in a folder sharing the exact same second (common after bulk copy/export). */
    fun detectDuplicateTimestampClusters(
        items: List<MediaMetadata>,
        minClusterSize: Int = 5
    ): Map<Long, List<MediaMetadata>> {
        val grouped = items
            .mapNotNull { m -> m.primaryCaptureEpochMs()?.let { (it / 1000L) to m } }
            .groupBy({ it.first }, { it.second })
        return grouped.filterValues { it.size >= minClusterSize }
    }

    /** Linearly interpolates a capture timestamp between the nearest known neighbors before & after [targetIndex]. */
    fun interpolateFromNeighbors(sortedItems: List<MediaMetadata>, targetIndex: Int): Long? {
        if (targetIndex !in sortedItems.indices) return null
        var prevIdx = -1
        var prevMs: Long? = null
        for (i in targetIndex - 1 downTo 0) {
            val t = sortedItems[i].primaryCaptureEpochMs()
            if (t != null && t >= YEAR_2000_MS) {
                prevIdx = i; prevMs = t; break
            }
        }
        var nextIdx = -1
        var nextMs: Long? = null
        for (i in targetIndex + 1 until sortedItems.size) {
            val t = sortedItems[i].primaryCaptureEpochMs()
            if (t != null && t >= YEAR_2000_MS) {
                nextIdx = i; nextMs = t; break
            }
        }
        return when {
            prevMs != null && nextMs != null && nextIdx > prevIdx -> {
                val ratio = (targetIndex - prevIdx).toDouble() / (nextIdx - prevIdx).toDouble()
                prevMs + ((nextMs - prevMs) * ratio).toLong()
            }
            prevMs != null -> prevMs + (targetIndex - prevIdx) * 5_000L
            nextMs != null -> (nextMs - (nextIdx - targetIndex) * 5_000L).coerceAtLeast(0L)
            else -> null
        }
    }
}
