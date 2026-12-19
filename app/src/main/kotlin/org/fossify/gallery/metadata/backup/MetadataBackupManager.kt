package org.fossify.gallery.metadata.backup

import android.content.Context
import org.fossify.gallery.helpers.BACKUP_MODE_FULL_FILE
import org.fossify.gallery.metadata.core.FieldUpdate
import org.fossify.gallery.metadata.core.MediaMetadata
import org.fossify.gallery.metadata.core.MetadataEditPatch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class MetadataBackupManager(private val context: Context) {

    private val backupDir: File
        get() = File(context.filesDir, "metagallery_backups").apply { if (!exists()) mkdirs() }

    fun createFullFileBackupIfNeeded(sourceFile: File, backupMode: Int): String? {
        if (backupMode != BACKUP_MODE_FULL_FILE || !sourceFile.exists() || !sourceFile.isFile) return null
        return try {
            val dest = File(backupDir, "${System.currentTimeMillis()}_${sourceFile.name}")
            sourceFile.copyTo(dest, overwrite = true)
            dest.setLastModified(sourceFile.lastModified())
            dest.absolutePath
        } catch (_: Exception) { null }
    }

    fun restoreFullFileBackup(backupFilePath: String, targetPath: String): Boolean {
        val bak = File(backupFilePath)
        val target = File(targetPath)
        if (!bak.exists() || !bak.isFile) return false
        return try {
            val mtime = bak.lastModified()
            bak.copyTo(target, overwrite = true)
            if (mtime > 0L) target.setLastModified(mtime)
            true
        } catch (_: Exception) { false }
    }

    fun cleanupOldBackups(retentionDays: Int = 30, maxTotalMb: Int = 500) {
        val dir = backupDir
        val cutoff = System.currentTimeMillis() - retentionDays.toLong() * 86_400_000L
        dir.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.delete() }

        val remaining = dir.listFiles()?.sortedBy { it.lastModified() }?.toMutableList() ?: return
        var totalBytes = remaining.sumOf { it.length() }
        val limitBytes = maxTotalMb.toLong() * 1024L * 1024L
        while (totalBytes > limitBytes && remaining.isNotEmpty()) {
            val oldest = remaining.removeAt(0)
            totalBytes -= oldest.length()
            oldest.delete()
        }
    }

    fun getTotalBackupSizeBytes(): Long = backupDir.listFiles()?.sumOf { it.length() } ?: 0L
    fun clearAllBackupFiles() { backupDir.listFiles()?.forEach { it.delete() } }

    companion object {
        fun serializeSnapshot(meta: MediaMetadata): String = JSONObject().apply {
            putOpt("dateTimeOriginal", meta.dateTimeOriginal)
            putOpt("dateTimeDigitized", meta.dateTimeDigitized)
            putOpt("dateTimeModifiedExif", meta.dateTimeModifiedExif)
            putOpt("offsetTimeOriginal", meta.offsetTimeOriginal)
            putOpt("offsetTimeDigitized", meta.offsetTimeDigitized)
            putOpt("offsetTime", meta.offsetTime)
            putOpt("subSecTimeOriginal", meta.subSecTimeOriginal)
            putOpt("gpsDateStamp", meta.gpsDateStamp)
            putOpt("gpsTimeStamp", meta.gpsTimeStamp)
            putOpt("xmpCreateDate", meta.xmpCreateDate)
            putOpt("xmpTitle", meta.xmpTitle)
            putOpt("xmpDescription", meta.xmpDescription)
            put("xmpKeywords", JSONArray(meta.xmpKeywords))
            putOpt("xmpRating", meta.xmpRating)
            putOpt("xmpLabel", meta.xmpLabel)
            putOpt("videoCreateEpochMs", meta.videoCreateEpochMs)
            putOpt("videoModifyEpochMs", meta.videoModifyEpochMs)
            putOpt("quickTimeCreationDateRaw", meta.quickTimeCreationDateRaw)
            putOpt("fileMtimeMs", meta.fileTimes.mtimeMs)
            putOpt("latitude", meta.latitude)
            putOpt("longitude", meta.longitude)
            putOpt("altitudeMeters", meta.altitudeMeters)
            putOpt("make", meta.make); putOpt("model", meta.model)
            putOpt("lensMake", meta.lensMake); putOpt("lensModel", meta.lensModel)
            putOpt("lensSpecification", meta.lensSpecification)
            putOpt("bodySerialNumber", meta.bodySerialNumber); putOpt("lensSerialNumber", meta.lensSerialNumber)
            putOpt("software", meta.software); putOpt("artist", meta.artist)
            putOpt("copyright", meta.copyright); putOpt("imageDescription", meta.imageDescription)
            putOpt("userComment", meta.userComment); putOpt("iso", meta.iso)
            putOpt("fNumber", meta.fNumber); putOpt("exposureTimeSeconds", meta.exposureTimeSeconds)
            putOpt("focalLengthMm", meta.focalLengthMm); putOpt("focalLength35mm", meta.focalLength35mm)
            putOpt("exposureBiasEv", meta.exposureBiasEv); putOpt("orientation", meta.orientation)
        }.toString()

        fun buildRestorePatchFromSnapshot(snapshotJson: String): MetadataEditPatch {
            val o = try { JSONObject(snapshotJson) } catch (_: Exception) { return MetadataEditPatch() }
            fun strUpd(k: String) = if (o.has(k) && !o.isNull(k)) FieldUpdate.Set(o.optString(k)) else FieldUpdate.Clear
            fun longUpd(k: String) = if (o.has(k) && !o.isNull(k)) FieldUpdate.Set(o.optLong(k)) else FieldUpdate.Unchanged
            fun dblUpd(k: String) = if (o.has(k) && !o.isNull(k)) FieldUpdate.Set(o.optDouble(k)) else FieldUpdate.Clear
            fun intUpd(k: String) = if (o.has(k) && !o.isNull(k)) FieldUpdate.Set(o.optInt(k)) else FieldUpdate.Clear
            val hasGps = o.has("latitude") && !o.isNull("latitude") && o.has("longitude") && !o.isNull("longitude")
            val kwArr = o.optJSONArray("xmpKeywords")
            val kws = if (kwArr != null) (0 until kwArr.length()).map { kwArr.optString(it) } else emptyList()

            return MetadataEditPatch(
                dateTimeOriginal = strUpd("dateTimeOriginal"), dateTimeDigitized = strUpd("dateTimeDigitized"),
                dateTimeModifiedExif = strUpd("dateTimeModifiedExif"), offsetTimeOriginal = strUpd("offsetTimeOriginal"),
                offsetTimeDigitized = strUpd("offsetTimeDigitized"), offsetTime = strUpd("offsetTime"),
                subSecTimeOriginal = strUpd("subSecTimeOriginal"), gpsDateStamp = strUpd("gpsDateStamp"),
                gpsTimeStamp = strUpd("gpsTimeStamp"), xmpCreateDate = strUpd("xmpCreateDate"),
                xmpTitle = strUpd("xmpTitle"), xmpDescription = strUpd("xmpDescription"),
                xmpKeywords = if (kws.isNotEmpty()) FieldUpdate.Set(kws) else FieldUpdate.Clear,
                xmpRating = intUpd("xmpRating"), xmpLabel = strUpd("xmpLabel"),
                videoCreateEpochMs = longUpd("videoCreateEpochMs"), videoModifyEpochMs = longUpd("videoModifyEpochMs"),
                quickTimeCreationDateIso = strUpd("quickTimeCreationDateRaw"), fileMtimeMs = longUpd("fileMtimeMs"),
                latitude = if (hasGps) FieldUpdate.Set(o.optDouble("latitude")) else FieldUpdate.Clear,
                longitude = if (hasGps) FieldUpdate.Set(o.optDouble("longitude")) else FieldUpdate.Clear,
                altitudeMeters = dblUpd("altitudeMeters"), clearAllGps = !hasGps,
                make = strUpd("make"), model = strUpd("model"), lensMake = strUpd("lensMake"),
                lensModel = strUpd("lensModel"), lensSpecification = strUpd("lensSpecification"),
                bodySerialNumber = strUpd("bodySerialNumber"), lensSerialNumber = strUpd("lensSerialNumber"),
                software = strUpd("software"), artist = strUpd("artist"), copyright = strUpd("copyright"),
                imageDescription = strUpd("imageDescription"), userComment = strUpd("userComment"),
                iso = intUpd("iso"), fNumber = dblUpd("fNumber"), exposureTimeSeconds = dblUpd("exposureTimeSeconds"),
                focalLengthMm = dblUpd("focalLengthMm"), focalLength35mm = intUpd("focalLength35mm"),
                exposureBiasEv = dblUpd("exposureBiasEv"), orientation = intUpd("orientation")
            )
        }
    }
}
