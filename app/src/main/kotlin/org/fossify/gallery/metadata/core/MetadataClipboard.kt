package org.fossify.gallery.metadata.core

enum class CopyMetadataScope(val labelZh: String) {
    ALL("全部常用元数据（时间 + 地点 + 设备 + 备注）"),
    TIME_ONLY("仅复制时间信息"),
    LOCATION_ONLY("仅复制 GPS 位置"),
    DEVICE_ONLY("仅复制设备与镜头信息"),
    AUTHOR_AND_TAGS("仅复制作者、版权与关键词")
}

data class MetadataClipboardEntry(
    val sourceFileName: String,
    val scope: CopyMetadataScope,
    val summary: String,
    val patch: MetadataEditPatch,
    val copiedAtMs: Long = System.currentTimeMillis()
)

object MetadataClipboard {

    private val history = ArrayDeque<MetadataClipboardEntry>(10)

    fun copyFrom(meta: MediaMetadata, scope: CopyMetadataScope): MetadataClipboardEntry {
        val patch = when (scope) {
            CopyMetadataScope.TIME_ONLY -> MetadataEditPatch(
                dateTimeOriginal = meta.dateTimeOriginal?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                dateTimeDigitized = meta.dateTimeDigitized?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                dateTimeModifiedExif = meta.dateTimeModifiedExif?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                offsetTimeOriginal = meta.offsetTimeOriginal?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                offsetTimeDigitized = meta.offsetTimeDigitized?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                offsetTime = meta.offsetTime?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                videoCreateEpochMs = meta.videoCreateEpochMs?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                videoModifyEpochMs = meta.videoModifyEpochMs?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                quickTimeCreationDateIso = meta.quickTimeCreationDateRaw?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                xmpCreateDate = meta.xmpCreateDate?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged
            )
            CopyMetadataScope.LOCATION_ONLY -> MetadataEditPatch(
                latitude = meta.latitude?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                longitude = meta.longitude?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                altitudeMeters = meta.altitudeMeters?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                locationNote = meta.locationNote?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged
            )
            CopyMetadataScope.DEVICE_ONLY -> MetadataEditPatch(
                make = meta.make?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                model = meta.model?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                lensMake = meta.lensMake?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                lensModel = meta.lensModel?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                lensSpecification = meta.lensSpecification?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                software = meta.software?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged
            )
            CopyMetadataScope.AUTHOR_AND_TAGS -> MetadataEditPatch(
                artist = meta.artist?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                copyright = meta.copyright?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                imageDescription = meta.imageDescription?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                userComment = meta.userComment?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                xmpTitle = meta.xmpTitle?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                xmpDescription = meta.xmpDescription?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                xmpKeywords = if (meta.xmpKeywords.isNotEmpty()) FieldUpdate.Set(meta.xmpKeywords) else FieldUpdate.Unchanged,
                xmpRating = meta.xmpRating?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                xmpLabel = meta.xmpLabel?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged
            )
            CopyMetadataScope.ALL -> MetadataEditPatch(
                dateTimeOriginal = meta.dateTimeOriginal?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                dateTimeDigitized = meta.dateTimeDigitized?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                dateTimeModifiedExif = meta.dateTimeModifiedExif?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                offsetTimeOriginal = meta.offsetTimeOriginal?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                quickTimeCreationDateIso = meta.quickTimeCreationDateRaw?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                videoCreateEpochMs = meta.videoCreateEpochMs?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                latitude = meta.latitude?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                longitude = meta.longitude?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                altitudeMeters = meta.altitudeMeters?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                make = meta.make?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                model = meta.model?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                lensMake = meta.lensMake?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                lensModel = meta.lensModel?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                artist = meta.artist?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                copyright = meta.copyright?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                imageDescription = meta.imageDescription?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                xmpKeywords = if (meta.xmpKeywords.isNotEmpty()) FieldUpdate.Set(meta.xmpKeywords) else FieldUpdate.Unchanged
            )
        }
        val entry = MetadataClipboardEntry(meta.fileName, scope, scope.labelZh, patch)
        history.addFirst(entry)
        while (history.size > 10) history.removeLast()
        return entry
    }

    fun getLatest(): MetadataClipboardEntry? = history.firstOrNull()

    fun getHistory(): List<MetadataClipboardEntry> = history.toList()

    fun adaptPatchForTarget(patch: MetadataEditPatch, target: MediaMetadata, fillMissingOnly: Boolean): MetadataEditPatch {
        if (!fillMissingOnly) return patch
        fun <T> keepIfTargetHas(upd: FieldUpdate<T>, targetVal: Any?): FieldUpdate<T> {
            val has = when (targetVal) {
                null -> false
                is String -> targetVal.isNotBlank()
                is Collection<*> -> targetVal.isNotEmpty()
                else -> true
            }
            return if (has) FieldUpdate.Unchanged else upd
        }
        val hasGps = target.latitude != null && target.longitude != null
        return patch.copy(
            dateTimeOriginal = keepIfTargetHas(patch.dateTimeOriginal, target.dateTimeOriginal),
            dateTimeDigitized = keepIfTargetHas(patch.dateTimeDigitized, target.dateTimeDigitized),
            dateTimeModifiedExif = keepIfTargetHas(patch.dateTimeModifiedExif, target.dateTimeModifiedExif),
            offsetTimeOriginal = keepIfTargetHas(patch.offsetTimeOriginal, target.offsetTimeOriginal),
            latitude = if (hasGps) FieldUpdate.Unchanged else patch.latitude,
            longitude = if (hasGps) FieldUpdate.Unchanged else patch.longitude,
            altitudeMeters = if (target.altitudeMeters != null) FieldUpdate.Unchanged else patch.altitudeMeters,
            make = keepIfTargetHas(patch.make, target.make),
            model = keepIfTargetHas(patch.model, target.model),
            lensMake = keepIfTargetHas(patch.lensMake, target.lensMake),
            lensModel = keepIfTargetHas(patch.lensModel, target.lensModel),
            lensSpecification = keepIfTargetHas(patch.lensSpecification, target.lensSpecification),
            software = keepIfTargetHas(patch.software, target.software),
            artist = keepIfTargetHas(patch.artist, target.artist),
            copyright = keepIfTargetHas(patch.copyright, target.copyright),
            imageDescription = keepIfTargetHas(patch.imageDescription, target.imageDescription),
            userComment = keepIfTargetHas(patch.userComment, target.userComment),
            xmpTitle = keepIfTargetHas(patch.xmpTitle, target.xmpTitle),
            xmpDescription = keepIfTargetHas(patch.xmpDescription, target.xmpDescription),
            xmpKeywords = keepIfTargetHas(patch.xmpKeywords, target.xmpKeywords),
            xmpRating = keepIfTargetHas(patch.xmpRating, target.xmpRating),
            xmpLabel = keepIfTargetHas(patch.xmpLabel, target.xmpLabel)
        )
    }
}
