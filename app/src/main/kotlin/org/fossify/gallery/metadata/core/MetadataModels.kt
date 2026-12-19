package org.fossify.gallery.metadata.core

import org.fossify.gallery.metadata.time.TimeSyncEngine
import org.fossify.gallery.metadata.time.VideoSyncPreset

sealed class FieldUpdate<out T> {
    data object Unchanged : FieldUpdate<Nothing>()
    data object Clear : FieldUpdate<Nothing>()
    data class Set<T>(val value: T) : FieldUpdate<T>()
}

data class MediaTrackInfo(
    val trackId: Int,
    val trackType: String,
    val codec: String? = null,
    val durationMs: Long? = null,
    val createEpochMs: Long? = null,
    val modifyEpochMs: Long? = null
)

data class FileTimeInfo(
    val mtimeMs: Long? = null,
    val birthTimeMs: Long? = null,
    val accessTimeMs: Long? = null,
    val canModifyMtime: Boolean = true,
    val canModifyBirthTime: Boolean = false,
    val birthTimeHonestNote: String = "Android 系统与底层文件系统（F2FS/EXT4/FUSE）不支持修改文件创建时间（Birth Time），MetaGallery 仅同步修改时间（mtime）与媒体库索引，绝不伪造 Birth Time 写入结果。"
)

data class MediaStoreTimeInfo(
    val dateTakenMs: Long? = null,
    val dateAddedSec: Long? = null,
    val dateModifiedSec: Long? = null
)

data class FileTimeWriteReport(
    val mtimeUpdated: Boolean = false,
    val birthTimeSupported: Boolean = false,
    val birthTimeUpdated: Boolean = false,
    val mediaStoreRefreshed: Boolean = false,
    val message: String = ""
)

data class MediaMetadata(
    val path: String = "",
    val fileName: String = "",
    val fileSizeBytes: Long = 0L,
    val format: MediaFormat = MediaFormat.UNKNOWN,
    val capability: MetadataCapability = MetadataCapabilityRegistry.capabilityOf(MediaFormat.UNKNOWN),
    val specialMedia: SpecialMediaInfo = SpecialMediaInfo(),
    val width: Int? = null,
    val height: Int? = null,
    val orientation: Int? = null,

    val dateTimeOriginal: String? = null,
    val dateTimeDigitized: String? = null,
    val dateTimeModifiedExif: String? = null,
    val offsetTimeOriginal: String? = null,
    val offsetTimeDigitized: String? = null,
    val offsetTime: String? = null,
    val subSecTime: String? = null,
    val subSecTimeOriginal: String? = null,
    val subSecTimeDigitized: String? = null,
    val gpsDateStamp: String? = null,
    val gpsTimeStamp: String? = null,

    val videoDurationMs: Long? = null,
    val videoCreateEpochMs: Long? = null,
    val videoModifyEpochMs: Long? = null,
    val quickTimeCreationDateRaw: String? = null,
    val videoCodec: String? = null,
    val audioCodec: String? = null,
    val videoFrameRate: Double? = null,
    val videoBitrateBps: Long? = null,
    val videoRotationDegrees: Int? = null,
    val isHdrVideo: Boolean = false,
    val tracks: List<MediaTrackInfo> = emptyList(),

    val xmpCreateDate: String? = null,
    val xmpModifyDate: String? = null,
    val xmpTitle: String? = null,
    val xmpDescription: String? = null,
    val xmpKeywords: List<String> = emptyList(),
    val xmpRating: Int? = null,
    val xmpLabel: String? = null,
    val hasSidecarXmp: Boolean = false,

    val latitude: Double? = null,
    val longitude: Double? = null,
    val altitudeMeters: Double? = null,
    val gpsImgDirection: Double? = null,
    val gpsSpeed: Double? = null,
    val locationNote: String? = null,

    val make: String? = null,
    val model: String? = null,
    val lensMake: String? = null,
    val lensModel: String? = null,
    val lensSpecification: String? = null,
    val bodySerialNumber: String? = null,
    val lensSerialNumber: String? = null,
    val software: String? = null,
    val artist: String? = null,
    val copyright: String? = null,
    val imageDescription: String? = null,
    val userComment: String? = null,

    val iso: Int? = null,
    val fNumber: Double? = null,
    val exposureTimeSeconds: Double? = null,
    val focalLengthMm: Double? = null,
    val focalLength35mm: Int? = null,
    val exposureBiasEv: Double? = null,
    val exposureMode: Int? = null,
    val meteringMode: Int? = null,
    val whiteBalance: Int? = null,
    val flash: Int? = null,
    val lightSource: Int? = null,
    val digitalZoomRatio: Double? = null,
    val sceneCaptureType: Int? = null,

    val fileTimes: FileTimeInfo = FileTimeInfo(),
    val mediaStoreTimes: MediaStoreTimeInfo = MediaStoreTimeInfo()
) {
    val isVideo: Boolean get() = format.isVideo

    fun primaryCaptureEpochMs(): Long? = if (isVideo) {
        TimeSyncEngine.parseIsoDateTimeToEpochMs(quickTimeCreationDateRaw)
            ?: videoCreateEpochMs
            ?: TimeSyncEngine.parseIsoDateTimeToEpochMs(xmpCreateDate)
            ?: mediaStoreTimes.dateTakenMs
            ?: fileTimes.mtimeMs
    } else {
        TimeSyncEngine.parseExifDateTimeToEpochMs(dateTimeOriginal, offsetTimeOriginal)
            ?: TimeSyncEngine.parseExifDateTimeToEpochMs(dateTimeDigitized, offsetTimeDigitized)
            ?: TimeSyncEngine.parseIsoDateTimeToEpochMs(xmpCreateDate)
            ?: TimeSyncEngine.parseExifDateTimeToEpochMs(dateTimeModifiedExif, offsetTime)
            ?: mediaStoreTimes.dateTakenMs
    }
}

data class MetadataEditPatch(
    val dateTimeOriginal: FieldUpdate<String> = FieldUpdate.Unchanged,
    val dateTimeDigitized: FieldUpdate<String> = FieldUpdate.Unchanged,
    val dateTimeModifiedExif: FieldUpdate<String> = FieldUpdate.Unchanged,
    val offsetTimeOriginal: FieldUpdate<String> = FieldUpdate.Unchanged,
    val offsetTimeDigitized: FieldUpdate<String> = FieldUpdate.Unchanged,
    val offsetTime: FieldUpdate<String> = FieldUpdate.Unchanged,
    val subSecTime: FieldUpdate<String> = FieldUpdate.Unchanged,
    val subSecTimeOriginal: FieldUpdate<String> = FieldUpdate.Unchanged,
    val subSecTimeDigitized: FieldUpdate<String> = FieldUpdate.Unchanged,
    val gpsDateStamp: FieldUpdate<String> = FieldUpdate.Unchanged,
    val gpsTimeStamp: FieldUpdate<String> = FieldUpdate.Unchanged,

    val videoCreateEpochMs: FieldUpdate<Long> = FieldUpdate.Unchanged,
    val videoModifyEpochMs: FieldUpdate<Long> = FieldUpdate.Unchanged,
    val videoTrackCreateEpochMs: FieldUpdate<Long> = FieldUpdate.Unchanged,
    val videoTrackModifyEpochMs: FieldUpdate<Long> = FieldUpdate.Unchanged,
    val quickTimeCreationDateIso: FieldUpdate<String> = FieldUpdate.Unchanged,
    val videoSyncPresetUsed: VideoSyncPreset? = null,

    val fileMtimeMs: FieldUpdate<Long> = FieldUpdate.Unchanged,
    val fileBirthTimeMs: FieldUpdate<Long> = FieldUpdate.Unchanged,
    val mediaStoreDateTakenMs: FieldUpdate<Long> = FieldUpdate.Unchanged,
    val preserveOriginalMtimeIfUnchanged: Boolean = true,

    val clearAllGps: Boolean = false,
    val latitude: FieldUpdate<Double> = FieldUpdate.Unchanged,
    val longitude: FieldUpdate<Double> = FieldUpdate.Unchanged,
    val altitudeMeters: FieldUpdate<Double> = FieldUpdate.Unchanged,
    val gpsImgDirection: FieldUpdate<Double> = FieldUpdate.Unchanged,
    val locationNote: FieldUpdate<String> = FieldUpdate.Unchanged,

    val make: FieldUpdate<String> = FieldUpdate.Unchanged,
    val model: FieldUpdate<String> = FieldUpdate.Unchanged,
    val lensMake: FieldUpdate<String> = FieldUpdate.Unchanged,
    val lensModel: FieldUpdate<String> = FieldUpdate.Unchanged,
    val lensSpecification: FieldUpdate<String> = FieldUpdate.Unchanged,
    val bodySerialNumber: FieldUpdate<String> = FieldUpdate.Unchanged,
    val lensSerialNumber: FieldUpdate<String> = FieldUpdate.Unchanged,
    val software: FieldUpdate<String> = FieldUpdate.Unchanged,
    val artist: FieldUpdate<String> = FieldUpdate.Unchanged,
    val copyright: FieldUpdate<String> = FieldUpdate.Unchanged,
    val imageDescription: FieldUpdate<String> = FieldUpdate.Unchanged,
    val userComment: FieldUpdate<String> = FieldUpdate.Unchanged,

    val clearShootingParams: Boolean = false,
    val iso: FieldUpdate<Int> = FieldUpdate.Unchanged,
    val fNumber: FieldUpdate<Double> = FieldUpdate.Unchanged,
    val exposureTimeSeconds: FieldUpdate<Double> = FieldUpdate.Unchanged,
    val focalLengthMm: FieldUpdate<Double> = FieldUpdate.Unchanged,
    val focalLength35mm: FieldUpdate<Int> = FieldUpdate.Unchanged,
    val exposureBiasEv: FieldUpdate<Double> = FieldUpdate.Unchanged,
    val orientation: FieldUpdate<Int> = FieldUpdate.Unchanged,

    val xmpCreateDate: FieldUpdate<String> = FieldUpdate.Unchanged,
    val xmpTitle: FieldUpdate<String> = FieldUpdate.Unchanged,
    val xmpDescription: FieldUpdate<String> = FieldUpdate.Unchanged,
    val xmpKeywords: FieldUpdate<List<String>> = FieldUpdate.Unchanged,
    val xmpRating: FieldUpdate<Int> = FieldUpdate.Unchanged,
    val xmpLabel: FieldUpdate<String> = FieldUpdate.Unchanged,

    val saveAsCopy: Boolean = false,
    val batchTaskId: String? = null
) {
    fun hasAnyTimeChange(): Boolean =
        dateTimeOriginal !is FieldUpdate.Unchanged || dateTimeDigitized !is FieldUpdate.Unchanged ||
            dateTimeModifiedExif !is FieldUpdate.Unchanged || offsetTimeOriginal !is FieldUpdate.Unchanged ||
            offsetTimeDigitized !is FieldUpdate.Unchanged || offsetTime !is FieldUpdate.Unchanged ||
            subSecTimeOriginal !is FieldUpdate.Unchanged || gpsDateStamp !is FieldUpdate.Unchanged ||
            gpsTimeStamp !is FieldUpdate.Unchanged || videoCreateEpochMs !is FieldUpdate.Unchanged ||
            videoModifyEpochMs !is FieldUpdate.Unchanged || videoTrackCreateEpochMs !is FieldUpdate.Unchanged ||
            videoTrackModifyEpochMs !is FieldUpdate.Unchanged || quickTimeCreationDateIso !is FieldUpdate.Unchanged ||
            xmpCreateDate !is FieldUpdate.Unchanged || fileMtimeMs !is FieldUpdate.Unchanged

    fun hasAnyMetadataChange(): Boolean = hasAnyTimeChange() || clearAllGps ||
        latitude !is FieldUpdate.Unchanged || longitude !is FieldUpdate.Unchanged ||
        altitudeMeters !is FieldUpdate.Unchanged || gpsImgDirection !is FieldUpdate.Unchanged ||
        locationNote !is FieldUpdate.Unchanged || make !is FieldUpdate.Unchanged ||
        model !is FieldUpdate.Unchanged || lensMake !is FieldUpdate.Unchanged ||
        lensModel !is FieldUpdate.Unchanged || lensSpecification !is FieldUpdate.Unchanged ||
        bodySerialNumber !is FieldUpdate.Unchanged || lensSerialNumber !is FieldUpdate.Unchanged ||
        software !is FieldUpdate.Unchanged || artist !is FieldUpdate.Unchanged ||
        copyright !is FieldUpdate.Unchanged || imageDescription !is FieldUpdate.Unchanged ||
        userComment !is FieldUpdate.Unchanged || clearShootingParams ||
        iso !is FieldUpdate.Unchanged || fNumber !is FieldUpdate.Unchanged ||
        exposureTimeSeconds !is FieldUpdate.Unchanged || focalLengthMm !is FieldUpdate.Unchanged ||
        focalLength35mm !is FieldUpdate.Unchanged || exposureBiasEv !is FieldUpdate.Unchanged ||
        orientation !is FieldUpdate.Unchanged || xmpTitle !is FieldUpdate.Unchanged ||
        xmpDescription !is FieldUpdate.Unchanged || xmpKeywords !is FieldUpdate.Unchanged ||
        xmpRating !is FieldUpdate.Unchanged || xmpLabel !is FieldUpdate.Unchanged

    fun hasAnyXmpChange(): Boolean =
        xmpCreateDate !is FieldUpdate.Unchanged || xmpTitle !is FieldUpdate.Unchanged ||
            xmpDescription !is FieldUpdate.Unchanged || xmpKeywords !is FieldUpdate.Unchanged ||
            xmpRating !is FieldUpdate.Unchanged || xmpLabel !is FieldUpdate.Unchanged ||
            locationNote !is FieldUpdate.Unchanged
}

data class MetadataDiffItem(
    val fieldKey: String,
    val fieldLabel: String,
    val originalDisplay: String,
    val newDisplay: String,
    var enabled: Boolean = true
)

data class HandlerWriteResult(
    val success: Boolean,
    val outputPath: String,
    val wroteToSidecar: Boolean = false,
    val sidecarPath: String? = null,
    val losslessVerified: Boolean = true,
    val warnings: List<String> = emptyList(),
    val errorMessage: String? = null
)

data class MetadataWriteResult(
    val success: Boolean,
    val outputPath: String,
    val wroteToSidecar: Boolean = false,
    val sidecarPath: String? = null,
    val backupId: Long? = null,
    val losslessVerified: Boolean = true,
    val fileTimeReport: FileTimeWriteReport = FileTimeWriteReport(),
    val warnings: List<String> = emptyList(),
    val errorMessage: String? = null
)
