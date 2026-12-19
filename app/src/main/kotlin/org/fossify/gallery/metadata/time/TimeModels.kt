package org.fossify.gallery.metadata.time

enum class VideoSyncPreset(val titleZh: String, val descZh: String) {
    PRESET_A_START_END_LINKED(
        "方案 A：智能开始/结束联动（推荐）",
        "创建/拍摄时间 = 开始时间 Tstart，修改/文件时间 = 结束时间 Tend (Tstart + 时长)"
    ),
    PRESET_B_ALL_EQUAL_START(
        "方案 B：全部统一为开始时间",
        "容器创建、修改、轨道与文件 mtime 均统一为 Tstart"
    ),
    PRESET_C_KEEP_MTIME(
        "方案 C：仅改容器时间，保留文件 mtime",
        "同步 mvhd/tkhd/CreationDate，不修改文件系统修改时间"
    ),
    PRESET_D_CREATION_ONLY(
        "方案 D：仅修改拍摄/创建时间",
        "只更新 mvhd 创建时间与 QuickTime CreationDate，保留原修改时间"
    ),
    PRESET_E_FILE_MTIME_ONLY(
        "方案 E：仅同步文件修改时间 mtime",
        "完全不改动视频容器内容，仅调整文件系统 mtime 与 MediaStore"
    ),
    PRESET_F_ANDROID_COMPAT(
        "方案 F：Android/主流云相册兼容模式",
        "UTC 容器时间 + 带时区 QuickTime CreationDate + 同步 DATE_TAKEN 与 mtime=Tend"
    ),
    PRESET_G_IOS_QUICKTIME(
        "方案 G：iOS / QuickTime 完整规范模式",
        "严格遵循 ISO-8601 带时区 CreationDate 与全轨道 tkhd/mdhd 开始/结束对齐"
    )
}

enum class TimezoneEditMode(val labelZh: String) {
    KEEP_WALL_CLOCK("仅修改时区偏移标记（保持本地表盘时间不变）"),
    KEEP_INSTANT("保持绝对 UTC 时刻不变（按新时区自动换算本地时间）")
}

data class UnifiedPhotoTimeBundle(
    val epochMs: Long,
    val offsetSeconds: Int,
    val offsetString: String,
    val dateTimeOriginal: String,
    val dateTimeDigitized: String,
    val dateTimeModified: String,
    val subSec: String,
    val gpsDateStamp: String,
    val gpsTimeStamp: String,
    val xmpCreateDate: String,
    val fileMtimeMs: Long,
    val mediaStoreDateTakenMs: Long
)

data class VideoLinkedTimeBundle(
    val startEpochMs: Long,
    val endEpochMs: Long,
    val durationMs: Long,
    val offsetSeconds: Int,
    val mediaCreateEpochMs: Long,
    val mediaModifyEpochMs: Long,
    val trackCreateEpochMs: Long,
    val trackModifyEpochMs: Long,
    val quickTimeCreationIso: String,
    val fileMtimeMs: Long?,
    val mediaStoreDateTakenMs: Long,
    val preset: VideoSyncPreset
)

enum class ConfidenceLevel(val labelZh: String, val score: Int) {
    HIGH("高可信", 90),
    MEDIUM("中可信", 65),
    LOW("低可信", 35)
}

data class TimeCandidate(
    val sourceName: String,
    val rawValue: String,
    val epochMs: Long?,
    val offsetSeconds: Int? = null,
    val confidence: ConfidenceLevel,
    val isDateOnly: Boolean = false
)

enum class TimeAnomalyType(val labelZh: String) {
    MISSING_CAPTURE_TIME("缺少内嵌拍摄时间"),
    FUTURE_TIMESTAMP("拍摄时间晚于当前系统时间"),
    EPOCH_1970_OR_1904("疑似 1970/1904 零点异常时间戳"),
    CONFLICT_WITH_FILENAME("内嵌时间与文件名日期差异显著"),
    CONFLICT_WITH_MTIME("内嵌时间与文件 mtime 差异超过 24 小时"),
    VIDEO_DURATION_MISMATCH("视频结束/修改时间与 开始时间+时长 不一致"),
    MISSING_TIMEZONE_OFFSET("EXIF 缺少时区偏移标签 (OffsetTimeOriginal)"),
    DUPLICATE_TIMESTAMP_CLUSTER("同目录批量文件时间完全相同（疑似导出重置）")
}

data class TimeAnomaly(
    val type: TimeAnomalyType,
    val detail: String,
    val suggestedFix: String
)

data class TimeInferenceReport(
    val candidates: List<TimeCandidate>,
    val anomalies: List<TimeAnomaly>,
    val recommendedCandidate: TimeCandidate?
)
