package org.fossify.gallery.metadata.video

import android.media.MediaExtractor
import android.media.MediaFormat as AndroidMediaFormat
import android.media.MediaMetadataRetriever
import org.fossify.gallery.metadata.core.FieldUpdate
import org.fossify.gallery.metadata.core.HandlerWriteResult
import org.fossify.gallery.metadata.core.MediaFormat
import org.fossify.gallery.metadata.core.MediaMetadata
import org.fossify.gallery.metadata.core.MetadataCapability
import org.fossify.gallery.metadata.core.MetadataEditPatch
import org.fossify.gallery.metadata.photo.JpegLosslessXmpHelper
import java.io.File

object VideoMetadataHandler {

    fun readVideoMetadata(
        file: File,
        format: MediaFormat,
        capability: MetadataCapability
    ): MediaMetadata {
        val boxSnap = if (capability.supportsQuickTimeAtoms) Mp4BoxEngine.readMetadata(file) else Mp4MetadataSnapshot()
        val sidecarXml = JpegLosslessXmpHelper.readSidecarXmp(file)
        val parsedSidecar = JpegLosslessXmpHelper.parseXmpXml(sidecarXml)

        var width: Int? = null
        var height: Int? = null
        var durationMs: Long? = boxSnap.durationMs
        var rotation: Int? = null
        var bitrate: Long? = null
        var retrieverLoc: Iso6709Location? = null
        var retrieverDate: String? = null
        var videoCodec: String? = null
        var audioCodec: String? = null
        var fps: Double? = null
        var isHdr = false

        val mmr = MediaMetadataRetriever()
        try {
            mmr.setDataSource(file.absolutePath)
            width = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
            height = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
            mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.let { if (it > 0) durationMs = it }
            rotation = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull()
            bitrate = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull()
            retrieverLoc = Iso6709Parser.parse(mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION))
            retrieverDate = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE)
            val colorTransfer = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_COLOR_TRANSFER)?.toIntOrNull()
            if (colorTransfer == 6 || colorTransfer == 7) isHdr = true
        } catch (_: Exception) {
        } finally {
            try { mmr.release() } catch (_: Exception) {}
        }

        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            for (i in 0 until extractor.trackCount) {
                val tf = extractor.getTrackFormat(i)
                val mime = tf.getString(AndroidMediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/") && videoCodec == null) {
                    videoCodec = mime.removePrefix("video/")
                    if (tf.containsKey(AndroidMediaFormat.KEY_FRAME_RATE)) {
                        fps = try { tf.getInteger(AndroidMediaFormat.KEY_FRAME_RATE).toDouble() } catch (_: Exception) {
                            try { tf.getFloat(AndroidMediaFormat.KEY_FRAME_RATE).toDouble() } catch (_: Exception) { null }
                        }
                    }
                } else if (mime.startsWith("audio/") && audioCodec == null) {
                    audioCodec = mime.removePrefix("audio/")
                }
            }
        } catch (_: Exception) {
        } finally {
            try { extractor.release() } catch (_: Exception) {}
        }

        val finalLoc = boxSnap.iso6709Location ?: retrieverLoc
        return MediaMetadata(
            path = file.absolutePath,
            fileName = file.name,
            fileSizeBytes = file.length(),
            format = format,
            capability = capability,
            width = width,
            height = height,
            videoDurationMs = durationMs,
            videoCreateEpochMs = boxSnap.mvhdCreateEpochMs,
            videoModifyEpochMs = boxSnap.mvhdModifyEpochMs,
            quickTimeCreationDateRaw = boxSnap.quickTimeCreationDate ?: retrieverDate,
            videoCodec = videoCodec,
            audioCodec = audioCodec,
            videoFrameRate = fps,
            videoBitrateBps = bitrate,
            videoRotationDegrees = rotation,
            isHdrVideo = isHdr,
            tracks = boxSnap.tracks,
            xmpCreateDate = parsedSidecar.createDate,
            xmpTitle = parsedSidecar.title ?: boxSnap.title,
            xmpDescription = parsedSidecar.description ?: boxSnap.description,
            xmpKeywords = parsedSidecar.keywords,
            xmpRating = parsedSidecar.rating,
            xmpLabel = parsedSidecar.label,
            hasSidecarXmp = sidecarXml != null,
            latitude = finalLoc?.latitude,
            longitude = finalLoc?.longitude,
            altitudeMeters = finalLoc?.altitude,
            make = boxSnap.make,
            model = boxSnap.model,
            software = boxSnap.software,
            artist = boxSnap.artist,
            imageDescription = boxSnap.description,
            userComment = boxSnap.comment
        )
    }

    fun writeVideoMetadataLossless(
        sourceFile: File,
        patch: MetadataEditPatch,
        format: MediaFormat,
        capability: MetadataCapability
    ): HandlerWriteResult {
        if (!capability.supportsQuickTimeAtoms) {
            return try {
                val cur = readVideoMetadata(sourceFile, format, capability)
                val xml = JpegLosslessXmpHelper.buildXmpPacket(
                    createDate = (patch.xmpCreateDate as? FieldUpdate.Set)?.value ?: (patch.quickTimeCreationDateIso as? FieldUpdate.Set)?.value ?: cur.xmpCreateDate,
                    title = (patch.xmpTitle as? FieldUpdate.Set)?.value ?: cur.xmpTitle,
                    description = (patch.imageDescription as? FieldUpdate.Set)?.value ?: cur.imageDescription,
                    keywords = (patch.xmpKeywords as? FieldUpdate.Set)?.value ?: cur.xmpKeywords,
                    rating = (patch.xmpRating as? FieldUpdate.Set)?.value ?: cur.xmpRating,
                    label = (patch.xmpLabel as? FieldUpdate.Set)?.value ?: cur.xmpLabel,
                    latitude = if (patch.clearAllGps) null else (patch.latitude as? FieldUpdate.Set)?.value ?: cur.latitude,
                    longitude = if (patch.clearAllGps) null else (patch.longitude as? FieldUpdate.Set)?.value ?: cur.longitude,
                    make = (patch.make as? FieldUpdate.Set)?.value ?: cur.make,
                    model = (patch.model as? FieldUpdate.Set)?.value ?: cur.model,
                    artist = (patch.artist as? FieldUpdate.Set)?.value ?: cur.artist
                )
                val sidecar = JpegLosslessXmpHelper.writeSidecarXmp(sourceFile, xml)
                HandlerWriteResult(
                    success = true, outputPath = sourceFile.absolutePath,
                    wroteToSidecar = true, sidecarPath = sidecar.absolutePath, losslessVerified = true,
                    warnings = listOf("容器 ${format.displayName} 已安全写入伴随文件 ${sidecar.name}（原视频流未改动）")
                )
            } catch (e: Exception) {
                HandlerWriteResult(false, sourceFile.absolutePath, errorMessage = "写入视频伴随 XMP 失败：${e.message}")
            }
        }

        val destFile = if (patch.saveAsCopy) createCopyFile(sourceFile) else sourceFile
        val newLat = (patch.latitude as? FieldUpdate.Set)?.value
        val newLon = (patch.longitude as? FieldUpdate.Set)?.value
        val newAlt = (patch.altitudeMeters as? FieldUpdate.Set)?.value
        val locSpec = if (!patch.clearAllGps && newLat != null && newLon != null) Iso6709Location(newLat, newLon, newAlt) else null

        val spec = Mp4MetadataWriteSpec(
            mvhdCreateEpochMs = (patch.videoCreateEpochMs as? FieldUpdate.Set)?.value,
            mvhdModifyEpochMs = (patch.videoModifyEpochMs as? FieldUpdate.Set)?.value,
            trackCreateEpochMs = (patch.videoTrackCreateEpochMs as? FieldUpdate.Set)?.value,
            trackModifyEpochMs = (patch.videoTrackModifyEpochMs as? FieldUpdate.Set)?.value,
            quickTimeCreationDateIso = (patch.quickTimeCreationDateIso as? FieldUpdate.Set)?.value,
            clearQuickTimeCreationDate = patch.quickTimeCreationDateIso is FieldUpdate.Clear,
            setIso6709Location = locSpec,
            clearLocation = patch.clearAllGps,
            make = (patch.make as? FieldUpdate.Set)?.value,
            clearMake = patch.make is FieldUpdate.Clear,
            model = (patch.model as? FieldUpdate.Set)?.value,
            clearModel = patch.model is FieldUpdate.Clear,
            software = (patch.software as? FieldUpdate.Set)?.value,
            clearSoftware = patch.software is FieldUpdate.Clear,
            title = (patch.xmpTitle as? FieldUpdate.Set)?.value,
            clearTitle = patch.xmpTitle is FieldUpdate.Clear,
            artist = (patch.artist as? FieldUpdate.Set)?.value,
            clearArtist = patch.artist is FieldUpdate.Clear,
            description = (patch.imageDescription as? FieldUpdate.Set)?.value ?: (patch.xmpDescription as? FieldUpdate.Set)?.value,
            clearDescription = patch.imageDescription is FieldUpdate.Clear
        )

        val rewrite = Mp4BoxEngine.rewriteMetadataLossless(sourceFile, destFile, spec)
        if (!rewrite.success) {
            return HandlerWriteResult(false, sourceFile.absolutePath, losslessVerified = false, errorMessage = rewrite.errorMessage)
        }
        val warns = mutableListOf<String>()
        if (rewrite.upgradedToCo64Count > 0) {
            warns.add("已自动将 ${rewrite.upgradedToCo64Count} 个大视频索引表由 stco 升级为 64 位 co64")
        }
        return HandlerWriteResult(
            success = true, outputPath = destFile.absolutePath,
            losslessVerified = rewrite.mdatVerified, warnings = warns
        )
    }

    private fun createCopyFile(sourceFile: File): File {
        val base = sourceFile.nameWithoutExtension
        val ext = sourceFile.extension
        var idx = 1
        while (true) {
            val candidate = File(sourceFile.parentFile, "${base}_meta_$idx${if (ext.isNotEmpty()) ".$ext" else ""}")
            if (!candidate.exists()) return candidate
            idx++
        }
    }
}
