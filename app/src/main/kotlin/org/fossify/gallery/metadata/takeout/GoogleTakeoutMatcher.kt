package org.fossify.gallery.metadata.takeout

import org.fossify.gallery.metadata.core.FieldUpdate
import org.fossify.gallery.metadata.core.MediaMetadata
import org.fossify.gallery.metadata.core.MetadataEditPatch
import org.fossify.gallery.metadata.time.TimeSyncEngine
import org.fossify.gallery.metadata.time.VideoSyncPreset
import org.json.JSONObject
import java.io.File
import java.util.Locale

data class TakeoutJsonRecord(
    val jsonFile: File,
    val title: String?,
    val photoTakenEpochMs: Long?,
    val creationEpochMs: Long?,
    val latitude: Double?,
    val longitude: Double?,
    val altitude: Double?,
    val description: String?
)

data class TakeoutMatchResult(
    val mediaFile: File,
    val record: TakeoutJsonRecord?,
    val matchStrategy: String
)

object GoogleTakeoutMatcher {

    fun parseTakeoutJson(jsonFile: File): TakeoutJsonRecord? = try {
        val o = JSONObject(jsonFile.readText(Charsets.UTF_8))
        val title = o.optString("title").takeIf { it.isNotBlank() }
        val takenSec = o.optJSONObject("photoTakenTime")?.optString("timestamp")?.toLongOrNull()
        val createSec = o.optJSONObject("creationTime")?.optString("timestamp")?.toLongOrNull()
        val geoObj = o.optJSONObject("geoDataExif") ?: o.optJSONObject("geoData")
        var lat: Double? = null; var lon: Double? = null; var alt: Double? = null
        if (geoObj != null) {
            val la = geoObj.optDouble("latitude", 0.0)
            val lo = geoObj.optDouble("longitude", 0.0)
            if (!(la == 0.0 && lo == 0.0) && la in -90.0..90.0 && lo in -180.0..180.0) {
                lat = la; lon = lo
                val al = geoObj.optDouble("altitude", Double.NaN)
                if (!al.isNaN() && al != 0.0) alt = al
            }
        }
        TakeoutJsonRecord(
            jsonFile, title, takenSec?.takeIf { it > 0L }?.times(1000L),
            createSec?.takeIf { it > 0L }?.times(1000L), lat, lon, alt,
            o.optString("description").takeIf { it.isNotBlank() }
        )
    } catch (_: Exception) { null }

    fun matchDirectory(directory: File): List<TakeoutMatchResult> {
        if (!directory.exists() || !directory.isDirectory) return emptyList()
        val allFiles = directory.listFiles()?.filter { it.isFile } ?: return emptyList()
        val jsonFiles = allFiles.filter { it.extension.equals("json", true) }
        val mediaFiles = allFiles.filter { !it.extension.equals("json", true) && !it.extension.equals("xmp", true) }
        val jsonByNameLower = jsonFiles.associateBy { it.name.lowercase(Locale.ROOT) }
        val parsedCache = mutableMapOf<String, TakeoutJsonRecord?>()
        fun loadRecord(f: File) = parsedCache.getOrPut(f.absolutePath) { parseTakeoutJson(f) }
        var titleIndex: Map<String, TakeoutJsonRecord>? = null

        return mediaFiles.map { media ->
            val name = media.name
            val lower = name.lowercase(Locale.ROOT)
            jsonByNameLower["$lower.json"]?.let { return@map TakeoutMatchResult(media, loadRecord(it), "精确匹配 (.json)") }
            jsonFiles.firstOrNull { val jl = it.name.lowercase(Locale.ROOT); jl.startsWith("$lower.supp") && jl.endsWith(".json") }
                ?.let { return@map TakeoutMatchResult(media, loadRecord(it), "新版匹配 (.supplemental-metadata.json)") }

            Regex("""^(.+)\((\d+)\)(\.[^.]+)$""").matchEntire(name)?.let { m ->
                val base = m.groupValues[1]; val num = m.groupValues[2]; val ext = m.groupValues[3]
                jsonByNameLower["$base$ext($num).json".lowercase(Locale.ROOT)]
                    ?.let { return@map TakeoutMatchResult(media, loadRecord(it), "重名编号匹配 ($num)") }
                jsonFiles.firstOrNull {
                    val jl = it.name.lowercase(Locale.ROOT)
                    jl.startsWith("${(base + ext).lowercase(Locale.ROOT)}.supp") && jl.endsWith("($num).json")
                }?.let { return@map TakeoutMatchResult(media, loadRecord(it), "重名新版匹配 ($num)") }
            }

            val baseNoExt = media.nameWithoutExtension; val ext = media.extension
            if (baseNoExt.lowercase(Locale.ROOT).endsWith("-edited")) {
                val origLower = (baseNoExt.dropLast(7) + if (ext.isNotEmpty()) ".$ext" else "").lowercase(Locale.ROOT)
                jsonByNameLower["$origLower.json"]?.let { return@map TakeoutMatchResult(media, loadRecord(it), "已编辑副本匹配 (-edited)") }
                jsonFiles.firstOrNull { it.name.lowercase(Locale.ROOT).startsWith("$origLower.supp") }
                    ?.let { return@map TakeoutMatchResult(media, loadRecord(it), "已编辑新版匹配 (-edited)") }
            }

            if (lower.length > 46) {
                jsonByNameLower["${lower.take(46)}.json"]?.let { return@map TakeoutMatchResult(media, loadRecord(it), "46 字符截断匹配") }
            }

            if (titleIndex == null) {
                val map = mutableMapOf<String, TakeoutJsonRecord>()
                jsonFiles.forEach { jf -> loadRecord(jf)?.let { rec -> rec.title?.lowercase(Locale.ROOT)?.let { map[it] = rec } } }
                titleIndex = map
            }
            titleIndex!![lower]?.let { return@map TakeoutMatchResult(media, it, "JSON title 字段匹配") }
            TakeoutMatchResult(media, null, "未找到匹配 JSON")
        }
    }

    fun buildRepairPatch(
        meta: MediaMetadata, record: TakeoutJsonRecord, overwriteExisting: Boolean = false, syncFileMtime: Boolean = true
    ): MetadataEditPatch? {
        val targetEpoch = record.photoTakenEpochMs ?: record.creationEpochMs
        val off = TimeSyncEngine.defaultLocalOffsetSeconds(targetEpoch ?: System.currentTimeMillis())
        var patch = MetadataEditPatch()
        var changed = false

        if (targetEpoch != null && (overwriteExisting || meta.primaryCaptureEpochMs() == null || (meta.dateTimeOriginal == null && !meta.isVideo))) {
            patch = if (meta.isVideo) {
                val linked = TimeSyncEngine.computeVideoTimesFromStart(targetEpoch, meta.videoDurationMs ?: 0L, off, VideoSyncPreset.PRESET_A_START_END_LINKED)
                patch.copy(
                    videoCreateEpochMs = FieldUpdate.Set(linked.mediaCreateEpochMs),
                    videoModifyEpochMs = FieldUpdate.Set(linked.mediaModifyEpochMs),
                    videoTrackCreateEpochMs = FieldUpdate.Set(linked.trackCreateEpochMs),
                    videoTrackModifyEpochMs = FieldUpdate.Set(linked.trackModifyEpochMs),
                    quickTimeCreationDateIso = FieldUpdate.Set(linked.quickTimeCreationIso),
                    xmpCreateDate = FieldUpdate.Set(linked.quickTimeCreationIso),
                    fileMtimeMs = if (syncFileMtime && linked.fileMtimeMs != null) FieldUpdate.Set(linked.fileMtimeMs) else FieldUpdate.Unchanged,
                    mediaStoreDateTakenMs = FieldUpdate.Set(linked.mediaStoreDateTakenMs)
                )
            } else {
                val u = TimeSyncEngine.buildUnifiedPhotoTimes(targetEpoch, off)
                patch.copy(
                    dateTimeOriginal = FieldUpdate.Set(u.dateTimeOriginal),
                    dateTimeDigitized = FieldUpdate.Set(u.dateTimeDigitized),
                    dateTimeModifiedExif = FieldUpdate.Set(u.dateTimeModified),
                    offsetTimeOriginal = FieldUpdate.Set(u.offsetString),
                    offsetTimeDigitized = FieldUpdate.Set(u.offsetString),
                    offsetTime = FieldUpdate.Set(u.offsetString),
                    gpsDateStamp = FieldUpdate.Set(u.gpsDateStamp),
                    gpsTimeStamp = FieldUpdate.Set(u.gpsTimeStamp),
                    xmpCreateDate = FieldUpdate.Set(u.xmpCreateDate),
                    fileMtimeMs = if (syncFileMtime) FieldUpdate.Set(u.fileMtimeMs) else FieldUpdate.Unchanged,
                    mediaStoreDateTakenMs = FieldUpdate.Set(u.mediaStoreDateTakenMs)
                )
            }
            changed = true
        }

        if (record.latitude != null && record.longitude != null && (overwriteExisting || meta.latitude == null)) {
            patch = patch.copy(
                latitude = FieldUpdate.Set(record.latitude), longitude = FieldUpdate.Set(record.longitude),
                altitudeMeters = record.altitude?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged
            )
            changed = true
        }
        if (!record.description.isNullOrBlank() && (overwriteExisting || meta.imageDescription.isNullOrBlank())) {
            patch = patch.copy(imageDescription = FieldUpdate.Set(record.description), xmpDescription = FieldUpdate.Set(record.description))
            changed = true
        }
        return if (changed) patch else null
    }
}
