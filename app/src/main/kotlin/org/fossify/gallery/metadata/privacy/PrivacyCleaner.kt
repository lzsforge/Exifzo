package org.fossify.gallery.metadata.privacy

import org.fossify.gallery.metadata.core.FieldUpdate
import org.fossify.gallery.metadata.core.MediaMetadata
import org.fossify.gallery.metadata.core.MetadataEditPatch

data class PrivacyCleanOptions(
    val clearGps: Boolean = true,
    val clearSerialNumbers: Boolean = true,
    val clearDeviceAndLens: Boolean = false,
    val clearAuthorAndCopyright: Boolean = false,
    val clearCommentsAndDescriptions: Boolean = true,
    val clearKeywordsAndRating: Boolean = false,
    val clearShootingParams: Boolean = false,
    val clearTime: Boolean = false,
    val saveAsCleanCopy: Boolean = false
) {
    companion object {
        fun recommendedShareClean(saveAsCopy: Boolean = true) = PrivacyCleanOptions(saveAsCleanCopy = saveAsCopy)
    }
}

object PrivacyCleaner {
    fun buildCleanPatch(options: PrivacyCleanOptions): MetadataEditPatch = MetadataEditPatch(
        dateTimeOriginal = if (options.clearTime) FieldUpdate.Clear else FieldUpdate.Unchanged,
        dateTimeDigitized = if (options.clearTime) FieldUpdate.Clear else FieldUpdate.Unchanged,
        dateTimeModifiedExif = if (options.clearTime) FieldUpdate.Clear else FieldUpdate.Unchanged,
        offsetTimeOriginal = if (options.clearTime) FieldUpdate.Clear else FieldUpdate.Unchanged,
        offsetTimeDigitized = if (options.clearTime) FieldUpdate.Clear else FieldUpdate.Unchanged,
        offsetTime = if (options.clearTime) FieldUpdate.Clear else FieldUpdate.Unchanged,
        gpsDateStamp = if (options.clearGps || options.clearTime) FieldUpdate.Clear else FieldUpdate.Unchanged,
        gpsTimeStamp = if (options.clearGps || options.clearTime) FieldUpdate.Clear else FieldUpdate.Unchanged,
        quickTimeCreationDateIso = if (options.clearTime) FieldUpdate.Clear else FieldUpdate.Unchanged,
        xmpCreateDate = if (options.clearTime) FieldUpdate.Clear else FieldUpdate.Unchanged,
        clearAllGps = options.clearGps,
        bodySerialNumber = if (options.clearSerialNumbers) FieldUpdate.Clear else FieldUpdate.Unchanged,
        lensSerialNumber = if (options.clearSerialNumbers) FieldUpdate.Clear else FieldUpdate.Unchanged,
        make = if (options.clearDeviceAndLens) FieldUpdate.Clear else FieldUpdate.Unchanged,
        model = if (options.clearDeviceAndLens) FieldUpdate.Clear else FieldUpdate.Unchanged,
        lensMake = if (options.clearDeviceAndLens) FieldUpdate.Clear else FieldUpdate.Unchanged,
        lensModel = if (options.clearDeviceAndLens) FieldUpdate.Clear else FieldUpdate.Unchanged,
        lensSpecification = if (options.clearDeviceAndLens) FieldUpdate.Clear else FieldUpdate.Unchanged,
        software = if (options.clearDeviceAndLens) FieldUpdate.Clear else FieldUpdate.Unchanged,
        artist = if (options.clearAuthorAndCopyright) FieldUpdate.Clear else FieldUpdate.Unchanged,
        copyright = if (options.clearAuthorAndCopyright) FieldUpdate.Clear else FieldUpdate.Unchanged,
        imageDescription = if (options.clearCommentsAndDescriptions) FieldUpdate.Clear else FieldUpdate.Unchanged,
        userComment = if (options.clearCommentsAndDescriptions) FieldUpdate.Clear else FieldUpdate.Unchanged,
        xmpTitle = if (options.clearCommentsAndDescriptions) FieldUpdate.Clear else FieldUpdate.Unchanged,
        xmpDescription = if (options.clearCommentsAndDescriptions) FieldUpdate.Clear else FieldUpdate.Unchanged,
        xmpKeywords = if (options.clearKeywordsAndRating) FieldUpdate.Clear else FieldUpdate.Unchanged,
        xmpRating = if (options.clearKeywordsAndRating) FieldUpdate.Clear else FieldUpdate.Unchanged,
        xmpLabel = if (options.clearKeywordsAndRating) FieldUpdate.Clear else FieldUpdate.Unchanged,
        clearShootingParams = options.clearShootingParams,
        saveAsCopy = options.saveAsCleanCopy
    )

    fun verifyCleaned(afterMeta: MediaMetadata, options: PrivacyCleanOptions): List<String> {
        val rem = mutableListOf<String>()
        if (options.clearGps && (afterMeta.latitude != null || afterMeta.longitude != null)) rem.add("GPS 坐标")
        if (options.clearSerialNumbers && (!afterMeta.bodySerialNumber.isNullOrBlank() || !afterMeta.lensSerialNumber.isNullOrBlank())) rem.add("序列号")
        if (options.clearDeviceAndLens && (!afterMeta.make.isNullOrBlank() || !afterMeta.model.isNullOrBlank())) rem.add("设备信息")
        return rem
    }
}
