package org.fossify.gallery.metadata.photo

import android.graphics.BitmapFactory
import androidx.exifinterface.media.ExifInterface
import org.fossify.gallery.metadata.core.FieldUpdate
import org.fossify.gallery.metadata.core.HandlerWriteResult
import org.fossify.gallery.metadata.core.MediaFormat
import org.fossify.gallery.metadata.core.MediaMetadata
import org.fossify.gallery.metadata.core.MetadataCapability
import org.fossify.gallery.metadata.core.MetadataEditPatch
import org.fossify.gallery.metadata.core.SpecialMediaDetector
import java.io.File
import kotlin.math.abs

object PhotoMetadataHandler {

    fun readPhotoMetadata(file: File, format: MediaFormat, capability: MetadataCapability): MediaMetadata {
        val exif = try { ExifInterface(file.absolutePath) } catch (_: Exception) { null }
        val embeddedXmp = if (format == MediaFormat.JPEG) JpegLosslessXmpHelper.readEmbeddedJpegXmp(file) else null
        val sidecarXmp = JpegLosslessXmpHelper.readSidecarXmp(file)
        val parsedEmbedded = JpegLosslessXmpHelper.parseXmpXml(embeddedXmp)
        val parsedSidecar = JpegLosslessXmpHelper.parseXmpXml(sidecarXmp)
        val special = SpecialMediaDetector.detect(file, format, embeddedXmp)

        var width = exif?.getAttributeInt(ExifInterface.TAG_IMAGE_WIDTH, 0)?.takeIf { it > 0 }
        var height = exif?.getAttributeInt(ExifInterface.TAG_IMAGE_LENGTH, 0)?.takeIf { it > 0 }
        if (width == null || height == null) {
            try {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, opts)
                if (opts.outWidth > 0 && opts.outHeight > 0) { width = opts.outWidth; height = opts.outHeight }
            } catch (_: Exception) {}
        }

        val latLon = exif?.latLong
        val alt = exif?.getAltitude(Double.NaN)?.takeIf { !it.isNaN() }
        val gpsDir = ExifRationalFormatter.parseExifRational(exif?.getAttribute(ExifInterface.TAG_GPS_IMG_DIRECTION))

        return MediaMetadata(
            path = file.absolutePath, fileName = file.name, fileSizeBytes = file.length(),
            format = format, capability = capability, specialMedia = special, width = width, height = height,
            orientation = exif?.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_UNDEFINED)?.takeIf { it != ExifInterface.ORIENTATION_UNDEFINED },
            dateTimeOriginal = exif?.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL),
            dateTimeDigitized = exif?.getAttribute(ExifInterface.TAG_DATETIME_DIGITIZED),
            dateTimeModifiedExif = exif?.getAttribute(ExifInterface.TAG_DATETIME),
            offsetTimeOriginal = exif?.getAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL),
            offsetTimeDigitized = exif?.getAttribute(ExifInterface.TAG_OFFSET_TIME_DIGITIZED),
            offsetTime = exif?.getAttribute(ExifInterface.TAG_OFFSET_TIME),
            subSecTime = exif?.getAttribute(ExifInterface.TAG_SUBSEC_TIME),
            subSecTimeOriginal = exif?.getAttribute(ExifInterface.TAG_SUBSEC_TIME_ORIGINAL),
            subSecTimeDigitized = exif?.getAttribute(ExifInterface.TAG_SUBSEC_TIME_DIGITIZED),
            gpsDateStamp = exif?.getAttribute(ExifInterface.TAG_GPS_DATESTAMP),
            gpsTimeStamp = exif?.getAttribute(ExifInterface.TAG_GPS_TIMESTAMP),
            xmpCreateDate = parsedSidecar.createDate ?: parsedEmbedded.createDate,
            xmpModifyDate = parsedSidecar.modifyDate ?: parsedEmbedded.modifyDate,
            xmpTitle = parsedSidecar.title ?: parsedEmbedded.title,
            xmpDescription = parsedSidecar.description ?: parsedEmbedded.description,
            xmpKeywords = if (parsedSidecar.keywords.isNotEmpty()) parsedSidecar.keywords else parsedEmbedded.keywords,
            xmpRating = parsedSidecar.rating ?: parsedEmbedded.rating,
            xmpLabel = parsedSidecar.label ?: parsedEmbedded.label,
            hasSidecarXmp = sidecarXmp != null,
            latitude = latLon?.getOrNull(0), longitude = latLon?.getOrNull(1), altitudeMeters = alt, gpsImgDirection = gpsDir,
            make = exif?.getAttribute(ExifInterface.TAG_MAKE), model = exif?.getAttribute(ExifInterface.TAG_MODEL),
            lensMake = exif?.getAttribute(ExifInterface.TAG_LENS_MAKE), lensModel = exif?.getAttribute(ExifInterface.TAG_LENS_MODEL),
            lensSpecification = exif?.getAttribute(ExifInterface.TAG_LENS_SPECIFICATION),
            bodySerialNumber = exif?.getAttribute(ExifInterface.TAG_BODY_SERIAL_NUMBER),
            lensSerialNumber = exif?.getAttribute(ExifInterface.TAG_LENS_SERIAL_NUMBER),
            software = exif?.getAttribute(ExifInterface.TAG_SOFTWARE), artist = exif?.getAttribute(ExifInterface.TAG_ARTIST),
            copyright = exif?.getAttribute(ExifInterface.TAG_COPYRIGHT),
            imageDescription = exif?.getAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION),
            userComment = exif?.getAttribute(ExifInterface.TAG_USER_COMMENT),
            iso = exif?.getAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY)?.toIntOrNull(),
            fNumber = ExifRationalFormatter.parseExifRational(exif?.getAttribute(ExifInterface.TAG_F_NUMBER)),
            exposureTimeSeconds = ExifRationalFormatter.parseExifRational(exif?.getAttribute(ExifInterface.TAG_EXPOSURE_TIME)),
            focalLengthMm = ExifRationalFormatter.parseExifRational(exif?.getAttribute(ExifInterface.TAG_FOCAL_LENGTH)),
            focalLength35mm = exif?.getAttributeInt(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, 0)?.takeIf { it > 0 },
            exposureBiasEv = ExifRationalFormatter.parseExifRational(exif?.getAttribute(ExifInterface.TAG_EXPOSURE_BIAS_VALUE)),
            exposureMode = exif?.getAttributeInt(ExifInterface.TAG_EXPOSURE_MODE, -1)?.takeIf { it >= 0 },
            meteringMode = exif?.getAttributeInt(ExifInterface.TAG_METERING_MODE, -1)?.takeIf { it >= 0 },
            whiteBalance = exif?.getAttributeInt(ExifInterface.TAG_WHITE_BALANCE, -1)?.takeIf { it >= 0 },
            flash = exif?.getAttributeInt(ExifInterface.TAG_FLASH, -1)?.takeIf { it >= 0 },
            lightSource = exif?.getAttributeInt(ExifInterface.TAG_LIGHT_SOURCE, -1)?.takeIf { it >= 0 },
            digitalZoomRatio = ExifRationalFormatter.parseExifRational(exif?.getAttribute(ExifInterface.TAG_DIGITAL_ZOOM_RATIO)),
            sceneCaptureType = exif?.getAttributeInt(ExifInterface.TAG_SCENE_CAPTURE_TYPE, -1)?.takeIf { it >= 0 }
        )
    }

    fun writePhotoMetadataLossless(
        sourceFile: File, patch: MetadataEditPatch, format: MediaFormat, capability: MetadataCapability
    ): HandlerWriteResult {
        val warnings = mutableListOf<String>()
        if (!capability.supportsExifWrite) {
            return try {
                val cur = readPhotoMetadata(sourceFile, format, capability)
                val sidecar = JpegLosslessXmpHelper.writeSidecarXmp(sourceFile, buildMergedXmp(cur, patch))
                warnings.add("已采用无损伴随文件保存：${sidecar.name}（原文件像素与容器未改动）")
                HandlerWriteResult(true, sourceFile.absolutePath, true, sidecar.absolutePath, true, warnings)
            } catch (e: Exception) {
                HandlerWriteResult(false, sourceFile.absolutePath, errorMessage = "写入伴随 XMP 失败：${e.message}")
            }
        }

        val targetFile = if (patch.saveAsCopy) createCopyFile(sourceFile) else sourceFile
        val preScanSha = if (format == MediaFormat.JPEG) JpegLosslessXmpHelper.computeJpegScanDataSha256(sourceFile) else null
        val trailingBytes = if (format == MediaFormat.JPEG) JpegLosslessXmpHelper.extractTrailingBytesAfterEoi(sourceFile) else null
        val workFile = File(targetFile.parentFile, ".metagallery_work_${System.currentTimeMillis()}_${targetFile.name}")

        return try {
            sourceFile.copyTo(workFile, overwrite = true)
            val exif = ExifInterface(workFile.absolutePath)
            applyExifUpdates(exif, patch)
            exif.saveAttributes()

            if (format == MediaFormat.JPEG && trailingBytes != null) {
                JpegLosslessXmpHelper.restoreTrailingBytesIfStripped(workFile, trailingBytes)
            }
            if (format == MediaFormat.JPEG && patch.hasAnyXmpChange()) {
                val xml = buildMergedXmp(readPhotoMetadata(workFile, format, capability), patch)
                if (!JpegLosslessXmpHelper.writeEmbeddedJpegXmpLossless(workFile, xml)) {
                    warnings.add("内嵌 XMP 超限，已改用伴随 .xmp 保存")
                    JpegLosslessXmpHelper.writeSidecarXmp(targetFile, xml)
                }
            } else if (format != MediaFormat.JPEG && patch.hasAnyXmpChange()) {
                JpegLosslessXmpHelper.writeSidecarXmp(targetFile, buildMergedXmp(readPhotoMetadata(workFile, format, capability), patch))
            }

            if (format == MediaFormat.JPEG && preScanSha != null) {
                val postScanSha = JpegLosslessXmpHelper.computeJpegScanDataSha256(workFile)
                if (postScanSha != preScanSha) {
                    workFile.delete()
                    return HandlerWriteResult(false, sourceFile.absolutePath, losslessVerified = false, errorMessage = "无损校验失败：JPEG 扫描流 SHA-256 前后不一致，已自动回滚。")
                }
            }

            if (!workFile.renameTo(targetFile)) { workFile.copyTo(targetFile, overwrite = true); workFile.delete() }
            HandlerWriteResult(true, targetFile.absolutePath, losslessVerified = true, warnings = warnings)
        } catch (e: Exception) {
            workFile.delete()
            HandlerWriteResult(false, sourceFile.absolutePath, errorMessage = "EXIF 写入失败：${e.message}")
        }
    }

    private fun applyExifUpdates(exif: ExifInterface, p: MetadataEditPatch) {
        fun setStr(tag: String, upd: FieldUpdate<String>) = when (upd) {
            is FieldUpdate.Set -> exif.setAttribute(tag, upd.value)
            is FieldUpdate.Clear -> exif.setAttribute(tag, null)
            is FieldUpdate.Unchanged -> Unit
        }
        setStr(ExifInterface.TAG_DATETIME_ORIGINAL, p.dateTimeOriginal)
        setStr(ExifInterface.TAG_DATETIME_DIGITIZED, p.dateTimeDigitized)
        setStr(ExifInterface.TAG_DATETIME, p.dateTimeModifiedExif)
        setStr(ExifInterface.TAG_OFFSET_TIME_ORIGINAL, p.offsetTimeOriginal)
        setStr(ExifInterface.TAG_OFFSET_TIME_DIGITIZED, p.offsetTimeDigitized)
        setStr(ExifInterface.TAG_OFFSET_TIME, p.offsetTime)
        setStr(ExifInterface.TAG_SUBSEC_TIME, p.subSecTime)
        setStr(ExifInterface.TAG_SUBSEC_TIME_ORIGINAL, p.subSecTimeOriginal)
        setStr(ExifInterface.TAG_SUBSEC_TIME_DIGITIZED, p.subSecTimeDigitized)
        setStr(ExifInterface.TAG_GPS_DATESTAMP, p.gpsDateStamp)
        setStr(ExifInterface.TAG_GPS_TIMESTAMP, p.gpsTimeStamp)

        if (p.clearAllGps) {
            listOf(
                ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF,
                ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF,
                ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF,
                ExifInterface.TAG_GPS_IMG_DIRECTION, ExifInterface.TAG_GPS_IMG_DIRECTION_REF,
                ExifInterface.TAG_GPS_SPEED, ExifInterface.TAG_GPS_SPEED_REF,
                ExifInterface.TAG_GPS_PROCESSING_METHOD, ExifInterface.TAG_GPS_AREA_INFORMATION,
                ExifInterface.TAG_GPS_DATESTAMP, ExifInterface.TAG_GPS_TIMESTAMP
            ).forEach { exif.setAttribute(it, null) }
        } else {
            val lat = (p.latitude as? FieldUpdate.Set)?.value
            val lon = (p.longitude as? FieldUpdate.Set)?.value
            if (lat != null && lon != null) exif.setLatLong(lat, lon)
            when (val alt = p.altitudeMeters) {
                is FieldUpdate.Set -> exif.setAltitude(alt.value)
                is FieldUpdate.Clear -> { exif.setAttribute(ExifInterface.TAG_GPS_ALTITUDE, null); exif.setAttribute(ExifInterface.TAG_GPS_ALTITUDE_REF, null) }
                is FieldUpdate.Unchanged -> Unit
            }
            when (val dir = p.gpsImgDirection) {
                is FieldUpdate.Set -> {
                    exif.setAttribute(ExifInterface.TAG_GPS_IMG_DIRECTION, ExifRationalFormatter.toExifRational(abs(dir.value), 100L))
                    exif.setAttribute(ExifInterface.TAG_GPS_IMG_DIRECTION_REF, "T")
                }
                is FieldUpdate.Clear -> { exif.setAttribute(ExifInterface.TAG_GPS_IMG_DIRECTION, null); exif.setAttribute(ExifInterface.TAG_GPS_IMG_DIRECTION_REF, null) }
                is FieldUpdate.Unchanged -> Unit
            }
        }

        setStr(ExifInterface.TAG_MAKE, p.make); setStr(ExifInterface.TAG_MODEL, p.model)
        setStr(ExifInterface.TAG_LENS_MAKE, p.lensMake); setStr(ExifInterface.TAG_LENS_MODEL, p.lensModel)
        setStr(ExifInterface.TAG_LENS_SPECIFICATION, p.lensSpecification)
        setStr(ExifInterface.TAG_BODY_SERIAL_NUMBER, p.bodySerialNumber); setStr(ExifInterface.TAG_LENS_SERIAL_NUMBER, p.lensSerialNumber)
        setStr(ExifInterface.TAG_SOFTWARE, p.software); setStr(ExifInterface.TAG_ARTIST, p.artist)
        setStr(ExifInterface.TAG_COPYRIGHT, p.copyright); setStr(ExifInterface.TAG_IMAGE_DESCRIPTION, p.imageDescription)
        setStr(ExifInterface.TAG_USER_COMMENT, p.userComment)

        if (p.clearShootingParams) {
            listOf(
                ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, ExifInterface.TAG_F_NUMBER,
                ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_FOCAL_LENGTH,
                ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, ExifInterface.TAG_EXPOSURE_BIAS_VALUE
            ).forEach { exif.setAttribute(it, null) }
        } else {
            when (val v = p.iso) { is FieldUpdate.Set -> exif.setAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, v.value.toString()); is FieldUpdate.Clear -> exif.setAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, null); is FieldUpdate.Unchanged -> Unit }
            when (val v = p.fNumber) { is FieldUpdate.Set -> exif.setAttribute(ExifInterface.TAG_F_NUMBER, ExifRationalFormatter.toExifRational(v.value, 100L)); is FieldUpdate.Clear -> exif.setAttribute(ExifInterface.TAG_F_NUMBER, null); is FieldUpdate.Unchanged -> Unit }
            when (val v = p.exposureTimeSeconds) { is FieldUpdate.Set -> exif.setAttribute(ExifInterface.TAG_EXPOSURE_TIME, v.value.toString()); is FieldUpdate.Clear -> exif.setAttribute(ExifInterface.TAG_EXPOSURE_TIME, null); is FieldUpdate.Unchanged -> Unit }
            when (val v = p.focalLengthMm) { is FieldUpdate.Set -> exif.setAttribute(ExifInterface.TAG_FOCAL_LENGTH, ExifRationalFormatter.toExifRational(v.value, 100L)); is FieldUpdate.Clear -> exif.setAttribute(ExifInterface.TAG_FOCAL_LENGTH, null); is FieldUpdate.Unchanged -> Unit }
            when (val v = p.focalLength35mm) { is FieldUpdate.Set -> exif.setAttribute(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, v.value.toString()); is FieldUpdate.Clear -> exif.setAttribute(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, null); is FieldUpdate.Unchanged -> Unit }
            when (val v = p.exposureBiasEv) { is FieldUpdate.Set -> exif.setAttribute(ExifInterface.TAG_EXPOSURE_BIAS_VALUE, ExifRationalFormatter.toExifSignedRational(v.value, 100L)); is FieldUpdate.Clear -> exif.setAttribute(ExifInterface.TAG_EXPOSURE_BIAS_VALUE, null); is FieldUpdate.Unchanged -> Unit }
        }
        when (val o = p.orientation) {
            is FieldUpdate.Set -> exif.setAttribute(ExifInterface.TAG_ORIENTATION, o.value.toString())
            is FieldUpdate.Clear -> exif.setAttribute(ExifInterface.TAG_ORIENTATION, null)
            is FieldUpdate.Unchanged -> Unit
        }
    }

    private fun buildMergedXmp(cur: MediaMetadata, p: MetadataEditPatch): String {
        fun res(upd: FieldUpdate<String>, old: String?): String? = when (upd) { is FieldUpdate.Set -> upd.value; is FieldUpdate.Clear -> null; is FieldUpdate.Unchanged -> old }
        return JpegLosslessXmpHelper.buildXmpPacket(
            createDate = res(p.xmpCreateDate, cur.xmpCreateDate),
            title = res(p.xmpTitle, cur.xmpTitle),
            description = res(p.xmpDescription, cur.xmpDescription ?: cur.imageDescription),
            keywords = when (val u = p.xmpKeywords) { is FieldUpdate.Set -> u.value; is FieldUpdate.Clear -> emptyList(); is FieldUpdate.Unchanged -> cur.xmpKeywords },
            rating = when (val u = p.xmpRating) { is FieldUpdate.Set -> u.value; is FieldUpdate.Clear -> null; is FieldUpdate.Unchanged -> cur.xmpRating },
            label = res(p.xmpLabel, cur.xmpLabel),
            latitude = if (p.clearAllGps) null else (p.latitude as? FieldUpdate.Set)?.value ?: cur.latitude,
            longitude = if (p.clearAllGps) null else (p.longitude as? FieldUpdate.Set)?.value ?: cur.longitude,
            make = res(p.make, cur.make), model = res(p.model, cur.model),
            artist = res(p.artist, cur.artist), copyright = res(p.copyright, cur.copyright)
        )
    }

    private fun createCopyFile(sourceFile: File): File {
        val base = sourceFile.nameWithoutExtension; val ext = sourceFile.extension
        var idx = 1
        while (true) {
            val c = File(sourceFile.parentFile, "${base}_meta_$idx${if (ext.isNotEmpty()) ".$ext" else ""}")
            if (!c.exists()) return c
            idx++
        }
    }
}
