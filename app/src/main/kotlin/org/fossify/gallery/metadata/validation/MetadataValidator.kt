package org.fossify.gallery.metadata.validation

import org.fossify.gallery.metadata.core.FieldUpdate
import org.fossify.gallery.metadata.core.MediaMetadata
import org.fossify.gallery.metadata.core.MetadataDiffItem
import org.fossify.gallery.metadata.core.MetadataEditPatch
import org.fossify.gallery.metadata.time.TimeSyncEngine
import java.io.File

data class ValidationIssue(val message: String, val isBlocking: Boolean)

data class ValidationResult(val errors: List<ValidationIssue>, val warnings: List<ValidationIssue>) {
    val isValid: Boolean get() = errors.isEmpty()
}

object MetadataValidator {

    fun validateBeforeWrite(file: File, meta: MediaMetadata, patch: MetadataEditPatch): ValidationResult {
        val errors = mutableListOf<ValidationIssue>()
        val warnings = mutableListOf<ValidationIssue>()

        if (!file.exists() || !file.isFile) {
            errors.add(ValidationIssue("目标文件不存在：${file.name}", true))
            return ValidationResult(errors, warnings)
        }
        if (!file.canRead()) errors.add(ValidationIssue("无读取权限：${file.name}", true))
        if (!patch.saveAsCopy && (meta.capability.supportsExifWrite || meta.capability.supportsQuickTimeAtoms) && !file.canWrite()) {
            errors.add(ValidationIssue("无写入权限，请先在系统设置中授予“所有文件访问权限”", true))
        }

        val parent = file.parentFile
        if (parent != null) {
            val usable = parent.usableSpace
            val needed = file.length() + 16L * 1024L * 1024L
            if (usable in 1 until needed) {
                errors.add(ValidationIssue("存储空间不足（需要至少 ${needed / (1024 * 1024)} MB 临时空间用于安全原子写入）", true))
            }
        }

        val lat = (patch.latitude as? FieldUpdate.Set)?.value
        val lon = (patch.longitude as? FieldUpdate.Set)?.value
        if (lat != null && (lat < -90.0 || lat > 90.0 || lat.isNaN())) errors.add(ValidationIssue("纬度超出合法范围 (-90 ~ +90)：$lat", true))
        if (lon != null && (lon < -180.0 || lon > 180.0 || lon.isNaN())) errors.add(ValidationIssue("经度超出合法范围 (-180 ~ +180)：$lon", true))
        if ((lat != null) != (lon != null)) errors.add(ValidationIssue("经度与纬度必须成对提供", true))

        listOf(patch.offsetTimeOriginal, patch.offsetTimeDigitized, patch.offsetTime).forEach { upd ->
            if (upd is FieldUpdate.Set && TimeSyncEngine.parseOffsetStringToSeconds(upd.value) == null) {
                errors.add(ValidationIssue("时区格式无效（应如 +08:00 或 -05:00）：${upd.value}", true))
            }
        }

        (patch.iso as? FieldUpdate.Set)?.value?.let { if (it !in 1..4_000_000) errors.add(ValidationIssue("ISO 数值异常：$it", true)) }
        (patch.fNumber as? FieldUpdate.Set)?.value?.let { if (it <= 0.0 || it > 128.0) errors.add(ValidationIssue("光圈 FNumber 数值异常：$it", true)) }
        (patch.exposureTimeSeconds as? FieldUpdate.Set)?.value?.let { if (it <= 0.0 || it > 36000.0) errors.add(ValidationIssue("曝光时间数值异常：$it", true)) }
        (patch.focalLengthMm as? FieldUpdate.Set)?.value?.let { if (it <= 0.0 || it > 5000.0) errors.add(ValidationIssue("焦距数值异常：$it", true)) }

        meta.specialMedia.warnings.forEach { warnings.add(ValidationIssue(it, false)) }
        if (!meta.capability.supportsExifWrite && !meta.capability.supportsQuickTimeAtoms) {
            warnings.add(ValidationIssue("当前格式 ${meta.format.displayName} 将采用伴随 .xmp 文件保存，不修改原文件内容。", false))
        }
        if (patch.fileBirthTimeMs is FieldUpdate.Set) {
            warnings.add(ValidationIssue("Android 文件系统不支持修改文件创建时间 (Birth Time)，仅同步修改时间 (mtime)。", false))
        }
        return ValidationResult(errors, warnings)
    }

    fun buildDiffItems(orig: MediaMetadata, patch: MetadataEditPatch): List<MetadataDiffItem> {
        val diffs = mutableListOf<MetadataDiffItem>()
        val off = TimeSyncEngine.defaultLocalOffsetSeconds()

        fun addStr(key: String, label: String, oldVal: String?, upd: FieldUpdate<String>) = when (upd) {
            is FieldUpdate.Set -> if (upd.value != oldVal) diffs.add(MetadataDiffItem(key, label, oldVal ?: "（空）", upd.value)) else Unit
            is FieldUpdate.Clear -> if (!oldVal.isNullOrBlank()) diffs.add(MetadataDiffItem(key, label, oldVal, "（清空）")) else Unit
            is FieldUpdate.Unchanged -> Unit
        }

        fun addEpoch(key: String, label: String, oldVal: Long?, upd: FieldUpdate<Long>) = when (upd) {
            is FieldUpdate.Set -> if (upd.value != oldVal) diffs.add(
                MetadataDiffItem(key, label, oldVal?.let { TimeSyncEngine.formatDisplayDateTime(it, off) } ?: "（空）", TimeSyncEngine.formatDisplayDateTime(upd.value, off))
            ) else Unit
            is FieldUpdate.Clear -> if (oldVal != null) diffs.add(
                MetadataDiffItem(key, label, TimeSyncEngine.formatDisplayDateTime(oldVal, off), "（清空）")
            ) else Unit
            is FieldUpdate.Unchanged -> Unit
        }

        addStr("dateTimeOriginal", "原始拍摄时间 (DateTimeOriginal)", orig.dateTimeOriginal, patch.dateTimeOriginal)
        addStr("dateTimeDigitized", "数字化时间 (DateTimeDigitized)", orig.dateTimeDigitized, patch.dateTimeDigitized)
        addStr("dateTimeModifiedExif", "EXIF 修改时间 (DateTime)", orig.dateTimeModifiedExif, patch.dateTimeModifiedExif)
        addStr("offsetTimeOriginal", "拍摄时区偏移", orig.offsetTimeOriginal, patch.offsetTimeOriginal)
        addStr("subSecTimeOriginal", "原始亚秒毫秒", orig.subSecTimeOriginal, patch.subSecTimeOriginal)
        addStr("gpsDateStamp", "GPS UTC 日期", orig.gpsDateStamp, patch.gpsDateStamp)
        addStr("gpsTimeStamp", "GPS UTC 时间", orig.gpsTimeStamp, patch.gpsTimeStamp)
        addStr("xmpCreateDate", "XMP CreateDate", orig.xmpCreateDate, patch.xmpCreateDate)
        addStr("quickTimeCreationDateIso", "QuickTime CreationDate", orig.quickTimeCreationDateRaw, patch.quickTimeCreationDateIso)
        addEpoch("videoCreateEpochMs", "视频容器创建时间 (mvhd)", orig.videoCreateEpochMs, patch.videoCreateEpochMs)
        addEpoch("videoModifyEpochMs", "视频容器修改时间 (mvhd)", orig.videoModifyEpochMs, patch.videoModifyEpochMs)
        addEpoch("fileMtimeMs", "文件修改时间 (mtime)", orig.fileTimes.mtimeMs, patch.fileMtimeMs)

        if (patch.clearAllGps) {
            if (orig.latitude != null || orig.longitude != null) {
                diffs.add(MetadataDiffItem("gps", "GPS 位置信息", "${orig.latitude}, ${orig.longitude}", "（全部清除）"))
            }
        } else {
            val newLat = (patch.latitude as? FieldUpdate.Set)?.value
            val newLon = (patch.longitude as? FieldUpdate.Set)?.value
            if (newLat != null && newLon != null && (newLat != orig.latitude || newLon != orig.longitude)) {
                val oldStr = if (orig.latitude != null && orig.longitude != null) "${orig.latitude}, ${orig.longitude}" else "（无位置）"
                diffs.add(MetadataDiffItem("gps", "GPS 坐标 (WGS84)", oldStr, "%.6f, %.6f".format(newLat, newLon)))
            }
            when (val alt = patch.altitudeMeters) {
                is FieldUpdate.Set -> if (alt.value != orig.altitudeMeters) diffs.add(MetadataDiffItem("altitude", "海拔高度", orig.altitudeMeters?.let { "${it}m" } ?: "（空）", "${alt.value}m"))
                is FieldUpdate.Clear -> if (orig.altitudeMeters != null) diffs.add(MetadataDiffItem("altitude", "海拔高度", "${orig.altitudeMeters}m", "（清空）"))
                is FieldUpdate.Unchanged -> Unit
            }
        }

        addStr("make", "设备制造商 (Make)", orig.make, patch.make)
        addStr("model", "设备型号 (Model)", orig.model, patch.model)
        addStr("lensMake", "镜头制造商", orig.lensMake, patch.lensMake)
        addStr("lensModel", "镜头型号", orig.lensModel, patch.lensModel)
        addStr("lensSpecification", "镜头规格", orig.lensSpecification, patch.lensSpecification)
        addStr("bodySerialNumber", "相机序列号", orig.bodySerialNumber, patch.bodySerialNumber)
        addStr("lensSerialNumber", "镜头序列号", orig.lensSerialNumber, patch.lensSerialNumber)
        addStr("software", "软件版本", orig.software, patch.software)
        addStr("artist", "作者 (Artist)", orig.artist, patch.artist)
        addStr("copyright", "版权 (Copyright)", orig.copyright, patch.copyright)
        addStr("imageDescription", "描述 (Description)", orig.imageDescription, patch.imageDescription)
        addStr("userComment", "用户备注", orig.userComment, patch.userComment)
        addStr("xmpTitle", "XMP 标题", orig.xmpTitle, patch.xmpTitle)
        addStr("xmpDescription", "XMP 描述", orig.xmpDescription, patch.xmpDescription)
        addStr("xmpLabel", "XMP 颜色标签", orig.xmpLabel, patch.xmpLabel)

        if (patch.xmpKeywords is FieldUpdate.Set && patch.xmpKeywords.value != orig.xmpKeywords) {
            diffs.add(MetadataDiffItem("xmpKeywords", "关键词", orig.xmpKeywords.joinToString(", ").ifBlank { "（空）" }, patch.xmpKeywords.value.joinToString(", ").ifBlank { "（清空）" }))
        } else if (patch.xmpKeywords is FieldUpdate.Clear && orig.xmpKeywords.isNotEmpty()) {
            diffs.add(MetadataDiffItem("xmpKeywords", "关键词", orig.xmpKeywords.joinToString(", "), "（清空）"))
        }

        if (patch.clearShootingParams) {
            diffs.add(MetadataDiffItem("shootingParams", "拍摄参数 (ISO/光圈/快门/焦距)", "保留值", "（全部清除）"))
        } else {
            (patch.iso as? FieldUpdate.Set)?.value?.let { if (it != orig.iso) diffs.add(MetadataDiffItem("iso", "ISO", orig.iso?.toString() ?: "（空）", it.toString())) }
            (patch.fNumber as? FieldUpdate.Set)?.value?.let { if (it != orig.fNumber) diffs.add(MetadataDiffItem("fNumber", "光圈", orig.fNumber?.let { v -> "f/$v" } ?: "（空）", "f/$it")) }
            (patch.exposureTimeSeconds as? FieldUpdate.Set)?.value?.let { if (it != orig.exposureTimeSeconds) diffs.add(MetadataDiffItem("exposure", "曝光时间", orig.exposureTimeSeconds?.toString() ?: "（空）", "$it s")) }
            (patch.focalLengthMm as? FieldUpdate.Set)?.value?.let { if (it != orig.focalLengthMm) diffs.add(MetadataDiffItem("focal", "焦距", orig.focalLengthMm?.let { v -> "${v}mm" } ?: "（空）", "${it}mm")) }
            (patch.focalLength35mm as? FieldUpdate.Set)?.value?.let { if (it != orig.focalLength35mm) diffs.add(MetadataDiffItem("focal35", "等效 35mm 焦距", orig.focalLength35mm?.let { v -> "${v}mm" } ?: "（空）", "${it}mm")) }
            (patch.exposureBiasEv as? FieldUpdate.Set)?.value?.let { if (it != orig.exposureBiasEv) diffs.add(MetadataDiffItem("ev", "曝光补偿", orig.exposureBiasEv?.let { v -> "${v} EV" } ?: "（空）", "$it EV")) }
        }
        (patch.orientation as? FieldUpdate.Set)?.value?.let { if (it != orig.orientation) diffs.add(MetadataDiffItem("orientation", "方向 (Orientation)", orig.orientation?.toString() ?: "（空）", it.toString())) }
        return diffs
    }
}
