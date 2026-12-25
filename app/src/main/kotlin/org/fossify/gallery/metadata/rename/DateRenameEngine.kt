package org.fossify.gallery.metadata.rename

import org.fossify.gallery.metadata.core.MediaMetadata
import org.fossify.gallery.metadata.time.TimeSyncEngine
import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale

enum class DateRenamePreset(
    val id: String,
    val titleZh: String,
    val photoPattern: String,
    val videoPattern: String
) {
    STANDARD_DEFAULT(
        id = "standard_default",
        titleZh = "默认标准（IMG_ / video_）",
        photoPattern = "IMG_{yyyy}{MM}{dd}_{HH}{mm}{ss}",
        videoPattern = "video_{yyyy}{MM}{dd}_{HH}{mm}{ss}"
    ),
    ANDROID_IMG_VID(
        id = "android_img_vid",
        titleZh = "相机通用（IMG_ / VID_）",
        photoPattern = "IMG_{yyyy}{MM}{dd}_{HH}{mm}{ss}",
        videoPattern = "VID_{yyyy}{MM}{dd}_{HH}{mm}{ss}"
    ),
    ISO_DASHED(
        id = "iso_dashed",
        titleZh = "短横线日期（yyyy-MM-dd_HH-mm-ss）",
        photoPattern = "{yyyy}-{MM}-{dd}_{HH}-{mm}-{ss}",
        videoPattern = "{yyyy}-{MM}-{dd}_{HH}-{mm}-{ss}"
    ),
    COMPACT_NUMERIC(
        id = "compact_numeric",
        titleZh = "纯数字紧凑（yyyyMMdd_HHmmss）",
        photoPattern = "{yyyy}{MM}{dd}_{HH}{mm}{ss}",
        videoPattern = "{yyyy}{MM}{dd}_{HH}{mm}{ss}"
    ),
    DATE_WITH_MODEL(
        id = "date_with_model",
        titleZh = "日期 + 设备型号",
        photoPattern = "{yyyy}{MM}{dd}_{HH}{mm}{ss}_{MODEL}",
        videoPattern = "{yyyy}{MM}{dd}_{HH}{mm}{ss}_{MODEL}"
    ),
    STANDARD_WITH_MILLIS(
        id = "standard_with_millis",
        titleZh = "默认标准 + 毫秒（防连拍重名）",
        photoPattern = "IMG_{yyyy}{MM}{dd}_{HH}{mm}{ss}_{SSS}",
        videoPattern = "video_{yyyy}{MM}{dd}_{HH}{mm}{ss}_{SSS}"
    ),
    CUSTOM(
        id = "custom",
        titleZh = "自定义格式",
        photoPattern = "IMG_{yyyy}{MM}{dd}_{HH}{mm}{ss}",
        videoPattern = "video_{yyyy}{MM}{dd}_{HH}{mm}{ss}"
    );

    companion object {
        fun fromId(id: String?): DateRenamePreset =
            entries.firstOrNull { it.id == id } ?: STANDARD_DEFAULT
    }
}

enum class DateSourceStrategy(val titleZh: String, val descZh: String) {
    METADATA_THEN_MTIME(
        "优先拍摄时间，缺失回退文件时间",
        "优先读取 EXIF / QuickTime / XMP 拍摄时间，缺失时自动回退使用文件修改时间 (mtime)"
    ),
    METADATA_ONLY(
        "仅使用内嵌拍摄时间",
        "只使用照片 EXIF 或视频内嵌拍摄时间；没有内嵌时间的文件将跳过，防止误改"
    ),
    FILE_MTIME_ONLY(
        "仅使用文件修改时间 (mtime)",
        "忽略内嵌元数据，直接按文件系统修改时间重命名"
    )
}

data class DateRenameOptions(
    val preset: DateRenamePreset = DateRenamePreset.STANDARD_DEFAULT,
    val customPhotoPattern: String = DateRenamePreset.STANDARD_DEFAULT.photoPattern,
    val customVideoPattern: String = DateRenamePreset.STANDARD_DEFAULT.videoPattern,
    val dateSource: DateSourceStrategy = DateSourceStrategy.METADATA_THEN_MTIME,
    val lowercaseExtension: Boolean = true,
    val renameSidecarXmp: Boolean = true,
    val offsetSecondsOverride: Int? = null
) {
    fun effectivePhotoPattern(): String =
        if (preset == DateRenamePreset.CUSTOM) {
            customPhotoPattern.trim().ifBlank { DateRenamePreset.STANDARD_DEFAULT.photoPattern }
        } else {
            preset.photoPattern
        }

    fun effectiveVideoPattern(): String =
        if (preset == DateRenamePreset.CUSTOM) {
            customVideoPattern.trim().ifBlank { DateRenamePreset.STANDARD_DEFAULT.videoPattern }
        } else {
            preset.videoPattern
        }
}

data class ResolvedRenameDate(
    val epochMs: Long,
    val offsetSeconds: Int,
    val sourceLabel: String,
    val subSecMillis: Int = ((epochMs % 1000L + 1000L) % 1000L).toInt()
)

data class DateRenamePlanItem(
    val sourcePath: String,
    val sourceName: String,
    val targetPath: String?,
    val targetName: String?,
    val isVideo: Boolean,
    val dateSourceLabel: String = "",
    val conflictAdjusted: Boolean = false,
    val unchanged: Boolean = false,
    val skipReason: String? = null
) {
    val willRename: Boolean get() = targetPath != null && !unchanged && skipReason == null
}

data class RenamedFileRecord(
    val oldPath: String,
    val newPath: String,
    val oldSidecarPath: String? = null,
    val newSidecarPath: String? = null
)

data class DateRenameItemResult(
    val oldPath: String,
    val oldName: String,
    val newPath: String?,
    val newName: String?,
    val success: Boolean,
    val skipped: Boolean = false,
    val message: String = ""
)

data class DateRenameExecutionReport(
    val total: Int,
    val succeeded: Int,
    val skipped: Int,
    val failed: Int,
    val renamedRecords: List<RenamedFileRecord>,
    val results: List<DateRenameItemResult>
)

/**
 * Pure-Kotlin lossless filename formatting, conflict resolution, and safe rename engine
 * for photos and videos based on capture / file timestamps.
 */
object DateRenameEngine {

    val SUPPORTED_PLACEHOLDERS: List<Pair<String, String>> = listOf(
        "{yyyy}" to "4位年(2025)",
        "{yy}" to "2位年(25)",
        "{MM}" to "月(07)",
        "{dd}" to "日(18)",
        "{HH}" to "时(08)",
        "{mm}" to "分(38)",
        "{ss}" to "秒(37)",
        "{SSS}" to "毫秒(000)",
        "{TYPE}" to "IMG/video",
        "{TYPE_UPPER}" to "IMG/VID",
        "{MODEL}" to "机型",
        "{MAKE}" to "品牌",
        "{ORIG}" to "原文件名"
    )

    private val INVALID_FILENAME_CHARS = Regex("""[\\/:*?"<>|\u0000-\u001F]""")
    private val MULTI_UNDERSCORE = Regex("""_{2,}""")
    private val MULTI_DASH = Regex("""-{2,}""")
    private val MULTI_SPACE = Regex("""\s{2,}""")

    /**
     * Resolves the best timestamp and timezone offset for renaming a media file.
     */
    fun resolveDate(meta: MediaMetadata, options: DateRenameOptions): ResolvedRenameDate? {
        fun localOff(ms: Long) = options.offsetSecondsOverride ?: TimeSyncEngine.defaultLocalOffsetSeconds(ms)

        if (options.dateSource == DateSourceStrategy.FILE_MTIME_ONLY) {
            val mtime = meta.fileTimes.mtimeMs?.takeIf { it > 0L } ?: return null
            return ResolvedRenameDate(mtime, localOff(mtime), "文件 mtime")
        }

        val embedded: ResolvedRenameDate? = if (meta.isVideo) {
            resolveVideoEmbeddedDate(meta, options.offsetSecondsOverride)
        } else {
            resolvePhotoEmbeddedDate(meta, options.offsetSecondsOverride)
        }

        if (embedded != null) return embedded

        if (options.dateSource == DateSourceStrategy.METADATA_THEN_MTIME) {
            val mtime = meta.fileTimes.mtimeMs?.takeIf { it > 0L }
            if (mtime != null) {
                return ResolvedRenameDate(mtime, localOff(mtime), "文件 mtime（回退）")
            }
        }
        return null
    }

    private fun resolvePhotoEmbeddedDate(meta: MediaMetadata, offsetOverride: Int?): ResolvedRenameDate? {
        val subSec = parseSubSecMillis(meta.subSecTimeOriginal ?: meta.subSecTimeDigitized ?: meta.subSecTime)

        TimeSyncEngine.parseExifDateTimeToEpochMs(meta.dateTimeOriginal, meta.offsetTimeOriginal)?.let { ms ->
            val off = offsetOverride ?: TimeSyncEngine.parseOffsetStringToSeconds(meta.offsetTimeOriginal)
                ?: TimeSyncEngine.defaultLocalOffsetSeconds(ms)
            return ResolvedRenameDate(ms, off, "EXIF 拍摄时间", subSec ?: ((ms % 1000L + 1000L) % 1000L).toInt())
        }
        TimeSyncEngine.parseExifDateTimeToEpochMs(meta.dateTimeDigitized, meta.offsetTimeDigitized)?.let { ms ->
            val off = offsetOverride ?: TimeSyncEngine.parseOffsetStringToSeconds(meta.offsetTimeDigitized)
                ?: TimeSyncEngine.defaultLocalOffsetSeconds(ms)
            return ResolvedRenameDate(ms, off, "EXIF 数字化时间", subSec ?: ((ms % 1000L + 1000L) % 1000L).toInt())
        }
        TimeSyncEngine.parseIsoDateTimeToEpochMs(meta.xmpCreateDate)?.let { ms ->
            val off = offsetOverride ?: extractIsoOffsetSeconds(meta.xmpCreateDate)
                ?: TimeSyncEngine.defaultLocalOffsetSeconds(ms)
            return ResolvedRenameDate(ms, off, "XMP 创建时间")
        }
        TimeSyncEngine.parseExifDateTimeToEpochMs(meta.dateTimeModifiedExif, meta.offsetTime)?.let { ms ->
            val off = offsetOverride ?: TimeSyncEngine.parseOffsetStringToSeconds(meta.offsetTime)
                ?: TimeSyncEngine.defaultLocalOffsetSeconds(ms)
            return ResolvedRenameDate(ms, off, "EXIF 修改时间")
        }
        meta.mediaStoreTimes.dateTakenMs?.takeIf { it > 0L }?.let { ms ->
            val off = offsetOverride ?: TimeSyncEngine.defaultLocalOffsetSeconds(ms)
            return ResolvedRenameDate(ms, off, "媒体库拍摄时间")
        }
        return null
    }

    private fun resolveVideoEmbeddedDate(meta: MediaMetadata, offsetOverride: Int?): ResolvedRenameDate? {
        TimeSyncEngine.parseIsoDateTimeToEpochMs(meta.quickTimeCreationDateRaw)?.let { ms ->
            val off = offsetOverride ?: extractIsoOffsetSeconds(meta.quickTimeCreationDateRaw)
                ?: TimeSyncEngine.defaultLocalOffsetSeconds(ms)
            return ResolvedRenameDate(ms, off, "QuickTime 创建时间")
        }
        meta.videoCreateEpochMs?.takeIf { it > 0L }?.let { ms ->
            val off = offsetOverride ?: TimeSyncEngine.defaultLocalOffsetSeconds(ms)
            return ResolvedRenameDate(ms, off, "MP4 容器创建时间")
        }
        TimeSyncEngine.parseIsoDateTimeToEpochMs(meta.xmpCreateDate)?.let { ms ->
            val off = offsetOverride ?: extractIsoOffsetSeconds(meta.xmpCreateDate)
                ?: TimeSyncEngine.defaultLocalOffsetSeconds(ms)
            return ResolvedRenameDate(ms, off, "XMP 创建时间")
        }
        meta.mediaStoreTimes.dateTakenMs?.takeIf { it > 0L }?.let { ms ->
            val off = offsetOverride ?: TimeSyncEngine.defaultLocalOffsetSeconds(ms)
            return ResolvedRenameDate(ms, off, "媒体库拍摄时间")
        }
        return null
    }

    private fun extractIsoOffsetSeconds(raw: String?): Int? {
        if (raw.isNullOrBlank()) return null
        val match = Regex("""([+-]\d{2}:?\d{2}|Z)$""", RegexOption.IGNORE_CASE).find(raw.trim()) ?: return null
        return TimeSyncEngine.parseOffsetStringToSeconds(match.groupValues[1])
    }

    private fun parseSubSecMillis(raw: String?): Int? {
        val digits = raw?.trim()?.filter { it.isDigit() }?.take(3) ?: return null
        if (digits.isEmpty()) return null
        val padded = digits.padEnd(3, '0')
        return padded.toIntOrNull()?.coerceIn(0, 999)
    }

    /**
     * Renders a filename (without extension) from a pattern and resolved timestamp/metadata.
     * Supports both brace tokens (`{yyyy}`, `{MM}`, `{dd}`, `{HH}`, `{mm}`, `{ss}`, `{SSS}`,
     * `{TYPE}`, `{TYPE_UPPER}`, `{MODEL}`, `{MAKE}`, `{ORIG}`) and bare date tokens
     * (e.g. `IMG_yyyyMMdd_HHmmss`) when no brace tokens are present.
     */
    fun formatBaseName(
        pattern: String,
        date: ResolvedRenameDate,
        isVideo: Boolean,
        originalBaseName: String = "",
        make: String? = null,
        model: String? = null
    ): String {
        val dt = Instant.ofEpochMilli(date.epochMs).atOffset(ZoneOffset.ofTotalSeconds(date.offsetSeconds))
        val yyyy = String.format(Locale.US, "%04d", dt.year)
        val yy = String.format(Locale.US, "%02d", dt.year % 100)
        val mmMonth = String.format(Locale.US, "%02d", dt.monthValue)
        val dd = String.format(Locale.US, "%02d", dt.dayOfMonth)
        val hh = String.format(Locale.US, "%02d", dt.hour)
        val min = String.format(Locale.US, "%02d", dt.minute)
        val ss = String.format(Locale.US, "%02d", dt.second)
        val sss = String.format(Locale.US, "%03d", date.subSecMillis.coerceIn(0, 999))
        val typeDefault = if (isVideo) "video" else "IMG"
        val typeUpper = if (isVideo) "VID" else "IMG"
        val cleanModel = cleanMetaSegment(model)
        val cleanMake = cleanMetaSegment(make)
        val cleanOrig = sanitizeFilename(originalBaseName)

        var rendered = pattern.trim()
        val hasBraces = rendered.contains('{') && rendered.contains('}')

        if (hasBraces) {
            rendered = rendered
                .replace("{yyyy}", yyyy)
                .replace("{YYYY}", yyyy)
                .replace("{yy}", yy)
                .replace("{MM}", mmMonth)
                .replace("{dd}", dd)
                .replace("{DD}", dd)
                .replace("{HH}", hh)
                .replace("{mm}", min)
                .replace("{ss}", ss)
                .replace("{SSS}", sss)
                .replace("{TYPE}", typeDefault)
                .replace("{TYPE_UPPER}", typeUpper)
                .replace("{MODEL}", cleanModel)
                .replace("{MAKE}", cleanMake)
                .replace("{ORIG}", cleanOrig)
        } else {
            // Support direct patterns like "IMG_yyyyMMdd_HHmmss" or "video_yyyy-MM-dd_HH-mm-ss"
            rendered = rendered
                .replace("yyyy", yyyy)
                .replace("YYYY", yyyy)
                .replace("MM", mmMonth)
                .replace("dd", dd)
                .replace("HH", hh)
                .replace("mm", min)
                .replace("ss", ss)
                .replace("SSS", sss)
        }

        return sanitizeFilename(rendered).ifBlank {
            "${typeDefault}_${yyyy}${mmMonth}${dd}_${hh}${min}${ss}"
        }
    }

    private fun cleanMetaSegment(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return raw.trim()
            .replace(INVALID_FILENAME_CHARS, "")
            .replace(Regex("""\s+"""), "")
            .take(32)
    }

    fun sanitizeFilename(raw: String): String {
        return raw
            .replace(INVALID_FILENAME_CHARS, "_")
            .replace(MULTI_UNDERSCORE, "_")
            .replace(MULTI_DASH, "-")
            .replace(MULTI_SPACE, " ")
            .trim(' ', '.', '_', '-')
    }

    /**
     * Generates live example names for the UI using the exact sample timestamps:
     * Photo: 2025-07-18 08:38:37.420 → e.g. IMG_20250718_083837.jpg
     * Video: 2023-09-03 09:56:46.420 → e.g. video_20230903_095646.mp4
     */
    fun buildExamplePair(options: DateRenameOptions): Pair<String, String> {
        val photoDate = ResolvedRenameDate(
            epochMs = TimeSyncEngine.parseExifDateTimeToEpochMs("2025:07:18 08:38:37", "+08:00")!!,
            offsetSeconds = 8 * 3600,
            sourceLabel = "示例",
            subSecMillis = 420
        )
        val videoDate = ResolvedRenameDate(
            epochMs = TimeSyncEngine.parseExifDateTimeToEpochMs("2023:09:03 09:56:46", "+08:00")!!,
            offsetSeconds = 8 * 3600,
            sourceLabel = "示例",
            subSecMillis = 420
        )
        val photoName = formatBaseName(
            pattern = options.effectivePhotoPattern(),
            date = photoDate,
            isVideo = false,
            originalBaseName = "DSC01234",
            make = "Xiaomi",
            model = "Xiaomi 14"
        ) + ".jpg"
        val videoName = formatBaseName(
            pattern = options.effectiveVideoPattern(),
            date = videoDate,
            isVideo = true,
            originalBaseName = "MOV_0012",
            make = "Xiaomi",
            model = "Xiaomi 14"
        ) + ".mp4"
        return photoName to videoName
    }

    /**
     * Builds a collision-free rename plan for one or more media files.
     */
    fun buildRenamePlan(
        items: List<MediaMetadata>,
        options: DateRenameOptions,
        existingNamesProvider: (File) -> Set<String> = { dir ->
            dir.listFiles()?.map { it.name.lowercase(Locale.ROOT) }?.toSet() ?: emptySet()
        }
    ): List<DateRenamePlanItem> {
        val dirReservedLower = HashMap<String, MutableSet<String>>()
        val plan = ArrayList<DateRenamePlanItem>(items.size)

        for (meta in items) {
            val srcFile = File(meta.path)
            val parentDir = srcFile.parentFile
            if (parentDir == null) {
                plan.add(DateRenamePlanItem(meta.path, srcFile.name, null, null, meta.isVideo, skipReason = "无效文件路径"))
                continue
            }

            val resolved = resolveDate(meta, options)
            if (resolved == null) {
                plan.add(DateRenamePlanItem(meta.path, srcFile.name, null, null, meta.isVideo, skipReason = "缺少可用日期"))
                continue
            }

            val (origBase, origExt) = splitNameAndExtension(srcFile.name)
            val ext = if (options.lowercaseExtension) origExt.lowercase(Locale.ROOT) else origExt
            val pattern = if (meta.isVideo) options.effectiveVideoPattern() else options.effectivePhotoPattern()
            val desiredBase = formatBaseName(
                pattern = pattern,
                date = resolved,
                isVideo = meta.isVideo,
                originalBaseName = origBase,
                make = meta.make,
                model = meta.model
            )
            val desiredFileName = if (ext.isNotEmpty()) "$desiredBase.$ext" else desiredBase

            val parentKey = parentDir.absolutePath
            val reserved = dirReservedLower.getOrPut(parentKey) {
                existingNamesProvider(parentDir).toMutableSet()
            }

            val srcLower = srcFile.name.lowercase(Locale.ROOT)
            val desiredLower = desiredFileName.lowercase(Locale.ROOT)

            // Exact same name (including case) → skip
            if (srcFile.name == desiredFileName) {
                reserved.add(srcLower)
                plan.add(
                    DateRenamePlanItem(
                        sourcePath = meta.path,
                        sourceName = srcFile.name,
                        targetPath = meta.path,
                        targetName = desiredFileName,
                        isVideo = meta.isVideo,
                        dateSourceLabel = resolved.sourceLabel,
                        unchanged = true,
                        skipReason = "文件名已符合格式"
                    )
                )
                continue
            }

            // Case-only rename (e.g. .JPG -> .jpg) on same file is allowed without suffix
            var finalName = desiredFileName
            var conflictAdjusted = false
            if (desiredLower != srcLower && reserved.contains(desiredLower)) {
                conflictAdjusted = true
                var idx = 1
                while (true) {
                    val candidate = if (ext.isNotEmpty()) "${desiredBase}_$idx.$ext" else "${desiredBase}_$idx"
                    if (!reserved.contains(candidate.lowercase(Locale.ROOT))) {
                        finalName = candidate
                        break
                    }
                    idx++
                }
            }

            reserved.remove(srcLower)
            reserved.add(finalName.lowercase(Locale.ROOT))

            val targetFile = File(parentDir, finalName)
            plan.add(
                DateRenamePlanItem(
                    sourcePath = meta.path,
                    sourceName = srcFile.name,
                    targetPath = targetFile.absolutePath,
                    targetName = finalName,
                    isVideo = meta.isVideo,
                    dateSourceLabel = resolved.sourceLabel,
                    conflictAdjusted = conflictAdjusted
                )
            )
        }
        return plan
    }

    /**
     * Executes a pre-built rename plan on disk (pure file operations + optional sidecar .xmp).
     * Android DB / MediaStore syncing is performed via [onFileRenamed] callback.
     */
    fun executePlan(
        plan: List<DateRenamePlanItem>,
        renameSidecarXmp: Boolean = true,
        onProgress: ((processed: Int, total: Int, currentName: String) -> Unit)? = null,
        onFileRenamed: ((oldPath: String, newPath: String) -> Unit)? = null
    ): DateRenameExecutionReport {
        val total = plan.size
        var succeeded = 0
        var skipped = 0
        var failed = 0
        val renamedRecords = mutableListOf<RenamedFileRecord>()
        val results = mutableListOf<DateRenameItemResult>()

        for ((index, item) in plan.withIndex()) {
            onProgress?.invoke(index, total, item.sourceName)
            if (!item.willRename || item.targetPath == null || item.targetName == null) {
                skipped++
                results.add(
                    DateRenameItemResult(
                        oldPath = item.sourcePath,
                        oldName = item.sourceName,
                        newPath = item.targetPath,
                        newName = item.targetName,
                        success = true,
                        skipped = true,
                        message = item.skipReason ?: "已跳过"
                    )
                )
                continue
            }

            val src = File(item.sourcePath)
            val dst = File(item.targetPath)
            if (!src.exists()) {
                failed++
                results.add(DateRenameItemResult(item.sourcePath, item.sourceName, null, null, false, message = "原文件不存在"))
                continue
            }

            val originalMtime = src.lastModified()
            val ok = safeRenameFile(src, dst)
            if (ok) {
                if (originalMtime > 0L && dst.lastModified() != originalMtime) {
                    runCatching { dst.setLastModified(originalMtime) }
                }
                val (oldXmp, newXmp) = if (renameSidecarXmp) renameCompanionSidecar(src, dst) else (null to null)
                renamedRecords.add(RenamedFileRecord(src.absolutePath, dst.absolutePath, oldXmp, newXmp))
                runCatching { onFileRenamed?.invoke(src.absolutePath, dst.absolutePath) }
                succeeded++
                val suffixNote = if (item.conflictAdjusted) "（重名自动编号）" else ""
                results.add(
                    DateRenameItemResult(
                        oldPath = src.absolutePath,
                        oldName = src.name,
                        newPath = dst.absolutePath,
                        newName = dst.name,
                        success = true,
                        message = "${item.dateSourceLabel}$suffixNote"
                    )
                )
            } else {
                failed++
                results.add(
                    DateRenameItemResult(
                        oldPath = src.absolutePath,
                        oldName = src.name,
                        newPath = dst.absolutePath,
                        newName = dst.name,
                        success = false,
                        message = "重命名失败（请检查存储写入权限）"
                    )
                )
            }
        }
        onProgress?.invoke(total, total, "")
        return DateRenameExecutionReport(total, succeeded, skipped, failed, renamedRecords, results)
    }

    /**
     * Reverses a list of [RenamedFileRecord] in reverse order to restore original filenames.
     */
    fun undoRenamedRecords(
        records: List<RenamedFileRecord>,
        onFileRenamed: ((oldPath: String, newPath: String) -> Unit)? = null
    ): Pair<Int, Int> {
        var restored = 0
        var failed = 0
        for (rec in records.asReversed()) {
            val current = File(rec.newPath)
            val original = File(rec.oldPath)
            if (!current.exists()) {
                failed++
                continue
            }
            val mtime = current.lastModified()
            if (safeRenameFile(current, original)) {
                if (mtime > 0L) runCatching { original.setLastModified(mtime) }
                if (rec.oldSidecarPath != null && rec.newSidecarPath != null) {
                    val curXmp = File(rec.newSidecarPath)
                    val origXmp = File(rec.oldSidecarPath)
                    if (curXmp.exists()) safeRenameFile(curXmp, origXmp)
                }
                runCatching { onFileRenamed?.invoke(rec.newPath, rec.oldPath) }
                restored++
            } else {
                failed++
            }
        }
        return restored to failed
    }

    private fun safeRenameFile(src: File, dst: File): Boolean {
        if (src.absolutePath == dst.absolutePath) return true
        // Case-only rename on case-insensitive Android FUSE / FAT32 requires a temporary intermediate hop.
        if (src.parentFile?.absolutePath == dst.parentFile?.absolutePath &&
            src.name.equals(dst.name, ignoreCase = true)
        ) {
            val tmp = File(src.parentFile, ".metagallery_tmp_${System.nanoTime()}_${dst.name}")
            if (!src.renameTo(tmp)) return false
            if (tmp.renameTo(dst)) return true
            tmp.renameTo(src)
            return false
        }
        if (dst.exists()) return false
        return src.renameTo(dst)
    }

    private fun renameCompanionSidecar(oldMedia: File, newMedia: File): Pair<String?, String?> {
        // Pattern 1: photo.jpg.xmp -> new_photo.jpg.xmp
        val fullXmp = File("${oldMedia.absolutePath}.xmp")
        if (fullXmp.exists()) {
            val dstXmp = File("${newMedia.absolutePath}.xmp")
            if (safeRenameFile(fullXmp, dstXmp)) return fullXmp.absolutePath to dstXmp.absolutePath
        }
        // Pattern 2: photo.xmp -> new_photo.xmp
        val (oldBase, _) = splitNameAndExtension(oldMedia.name)
        val (newBase, _) = splitNameAndExtension(newMedia.name)
        val shortXmp = File(oldMedia.parentFile, "$oldBase.xmp")
        if (shortXmp.exists() && oldBase != newBase) {
            val dstXmp = File(newMedia.parentFile, "$newBase.xmp")
            if (safeRenameFile(shortXmp, dstXmp)) return shortXmp.absolutePath to dstXmp.absolutePath
        }
        return null to null
    }

    fun splitNameAndExtension(fileName: String): Pair<String, String> {
        val dot = fileName.lastIndexOf('.')
        if (dot <= 0 || dot == fileName.length - 1) return fileName to ""
        return fileName.substring(0, dot) to fileName.substring(dot + 1)
    }
}
