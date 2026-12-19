package org.fossify.gallery.metadata.time

import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

object TimeSyncEngine {

    private val EXIF_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss", Locale.US)
    private val DISPLAY_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.US)
    private val GPS_DATE_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy:MM:dd", Locale.US)
    private val GPS_TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.US)
    private val ISO_WITH_OFFSET_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US)

    fun defaultLocalOffsetSeconds(epochMs: Long = System.currentTimeMillis()): Int =
        ZoneId.systemDefault().rules.getOffset(Instant.ofEpochMilli(epochMs)).totalSeconds

    fun formatOffsetSeconds(offsetSeconds: Int): String {
        val sign = if (offsetSeconds >= 0) "+" else "-"
        val totalMin = abs(offsetSeconds) / 60
        return String.format(Locale.US, "%s%02d:%02d", sign, totalMin / 60, totalMin % 60)
    }

    fun parseOffsetStringToSeconds(raw: String?): Int? {
        if (raw.isNullOrBlank()) return null
        val t = raw.trim().uppercase(Locale.ROOT)
        if (t == "Z" || t == "UTC") return 0
        val m = Regex("""^([+-])(\d{2}):?(\d{2})$""").matchEntire(t) ?: return null
        val sign = if (m.groupValues[1] == "-") -1 else 1
        val h = m.groupValues[2].toIntOrNull() ?: return null
        val min = m.groupValues[3].toIntOrNull() ?: return null
        if (h > 14 || min > 59) return null
        return sign * (h * 3600 + min * 60)
    }

    fun formatDisplayDateTime(epochMs: Long, offsetSeconds: Int = defaultLocalOffsetSeconds(epochMs)): String {
        val dt = Instant.ofEpochMilli(epochMs).atOffset(ZoneOffset.ofTotalSeconds(offsetSeconds))
        return "${dt.format(DISPLAY_FMT)} (${formatOffsetSeconds(offsetSeconds)})"
    }

    fun formatDurationReadable(durationMs: Long): String {
        val totalSec = (durationMs / 1000L).coerceAtLeast(0L)
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s) else String.format(Locale.US, "%02d:%02d", m, s)
    }

    fun parseExifDateTimeToEpochMs(exifDateTime: String?, offsetString: String? = null): Long? {
        if (exifDateTime.isNullOrBlank()) return null
        val cleaned = exifDateTime.trim().replace("-", ":")
        val ldt = try { LocalDateTime.parse(cleaned.take(19), EXIF_FMT) } catch (_: Exception) { return null }
        val offsetSec = parseOffsetStringToSeconds(offsetString) ?: defaultLocalOffsetSeconds()
        return ldt.toInstant(ZoneOffset.ofTotalSeconds(offsetSec)).toEpochMilli()
    }

    fun parseIsoDateTimeToEpochMs(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        val t = raw.trim()
        try { return OffsetDateTime.parse(t).toInstant().toEpochMilli() } catch (_: Exception) {}
        val mmrRegex = Regex("""^(\d{4})(\d{2})(\d{2})T(\d{2})(\d{2})(\d{2})(?:\.(\d+))?Z?$""")
        mmrRegex.matchEntire(t)?.let { m ->
            return try {
                LocalDateTime.of(
                    m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt(),
                    m.groupValues[4].toInt(), m.groupValues[5].toInt(), m.groupValues[6].toInt()
                ).toInstant(ZoneOffset.UTC).toEpochMilli()
            } catch (_: Exception) { null }
        }
        return try {
            LocalDateTime.parse(t.take(19)).toInstant(ZoneOffset.ofTotalSeconds(defaultLocalOffsetSeconds())).toEpochMilli()
        } catch (_: Exception) {
            parseExifDateTimeToEpochMs(t)
        }
    }

    fun buildUnifiedPhotoTimes(
        epochMs: Long,
        offsetSeconds: Int = defaultLocalOffsetSeconds(epochMs)
    ): UnifiedPhotoTimeBundle {
        val instant = Instant.ofEpochMilli(epochMs)
        val local = instant.atOffset(ZoneOffset.ofTotalSeconds(offsetSeconds))
        val utc = instant.atOffset(ZoneOffset.UTC)
        val exifStr = local.format(EXIF_FMT)
        return UnifiedPhotoTimeBundle(
            epochMs = epochMs,
            offsetSeconds = offsetSeconds,
            offsetString = formatOffsetSeconds(offsetSeconds),
            dateTimeOriginal = exifStr,
            dateTimeDigitized = exifStr,
            dateTimeModified = exifStr,
            subSec = String.format(Locale.US, "%03d", (epochMs % 1000L + 1000L) % 1000L),
            gpsDateStamp = utc.format(GPS_DATE_FMT),
            gpsTimeStamp = utc.format(GPS_TIME_FMT),
            xmpCreateDate = local.format(ISO_WITH_OFFSET_FMT),
            fileMtimeMs = epochMs,
            mediaStoreDateTakenMs = epochMs
        )
    }

    fun computeVideoTimesFromStart(
        startEpochMs: Long,
        durationMs: Long,
        offsetSeconds: Int = defaultLocalOffsetSeconds(startEpochMs),
        preset: VideoSyncPreset = VideoSyncPreset.PRESET_A_START_END_LINKED
    ): VideoLinkedTimeBundle {
        val safeDur = durationMs.coerceAtLeast(0L)
        return buildVideoBundle(startEpochMs, startEpochMs + safeDur, safeDur, offsetSeconds, preset)
    }

    fun computeVideoTimesFromEnd(
        endEpochMs: Long,
        durationMs: Long,
        offsetSeconds: Int = defaultLocalOffsetSeconds(endEpochMs),
        preset: VideoSyncPreset = VideoSyncPreset.PRESET_A_START_END_LINKED
    ): VideoLinkedTimeBundle {
        val safeDur = durationMs.coerceAtLeast(0L)
        return buildVideoBundle((endEpochMs - safeDur).coerceAtLeast(0L), endEpochMs, safeDur, offsetSeconds, preset)
    }

    private fun buildVideoBundle(
        startEpochMs: Long,
        endEpochMs: Long,
        durationMs: Long,
        offsetSeconds: Int,
        preset: VideoSyncPreset
    ): VideoLinkedTimeBundle {
        val qtIso = Instant.ofEpochMilli(startEpochMs).atOffset(ZoneOffset.ofTotalSeconds(offsetSeconds)).format(ISO_WITH_OFFSET_FMT)
        return when (preset) {
            VideoSyncPreset.PRESET_A_START_END_LINKED,
            VideoSyncPreset.PRESET_F_ANDROID_COMPAT,
            VideoSyncPreset.PRESET_G_IOS_QUICKTIME -> VideoLinkedTimeBundle(
                startEpochMs, endEpochMs, durationMs, offsetSeconds,
                startEpochMs, endEpochMs, startEpochMs, endEpochMs,
                qtIso, endEpochMs, startEpochMs, preset
            )
            VideoSyncPreset.PRESET_B_ALL_EQUAL_START -> VideoLinkedTimeBundle(
                startEpochMs, endEpochMs, durationMs, offsetSeconds,
                startEpochMs, startEpochMs, startEpochMs, startEpochMs,
                qtIso, startEpochMs, startEpochMs, preset
            )
            VideoSyncPreset.PRESET_C_KEEP_MTIME -> VideoLinkedTimeBundle(
                startEpochMs, endEpochMs, durationMs, offsetSeconds,
                startEpochMs, endEpochMs, startEpochMs, endEpochMs,
                qtIso, null, startEpochMs, preset
            )
            VideoSyncPreset.PRESET_D_CREATION_ONLY -> VideoLinkedTimeBundle(
                startEpochMs, endEpochMs, durationMs, offsetSeconds,
                startEpochMs, startEpochMs, startEpochMs, startEpochMs,
                qtIso, null, startEpochMs, preset
            )
            VideoSyncPreset.PRESET_E_FILE_MTIME_ONLY -> VideoLinkedTimeBundle(
                startEpochMs, endEpochMs, durationMs, offsetSeconds,
                startEpochMs, endEpochMs, startEpochMs, endEpochMs,
                qtIso, endEpochMs, startEpochMs, preset
            )
        }
    }

    fun shiftEpochMs(baseEpochMs: Long, days: Int = 0, hours: Int = 0, minutes: Int = 0, seconds: Int = 0): Long {
        val delta = days.toLong() * 86_400_000L + hours.toLong() * 3_600_000L + minutes.toLong() * 60_000L + seconds.toLong() * 1_000L
        return (baseEpochMs + delta).coerceAtLeast(0L)
    }

    fun convertTimezone(
        exifDateTime: String,
        sourceOffsetStr: String?,
        targetOffsetSeconds: Int,
        mode: TimezoneEditMode
    ): Pair<String, String>? {
        val cleaned = exifDateTime.trim().replace("-", ":")
        val ldt = try { LocalDateTime.parse(cleaned.take(19), EXIF_FMT) } catch (_: Exception) { return null }
        val targetStr = formatOffsetSeconds(targetOffsetSeconds)
        return when (mode) {
            TimezoneEditMode.KEEP_WALL_CLOCK -> ldt.format(EXIF_FMT) to targetStr
            TimezoneEditMode.KEEP_INSTANT -> {
                val srcSec = parseOffsetStringToSeconds(sourceOffsetStr) ?: return null
                val converted = ldt.toInstant(ZoneOffset.ofTotalSeconds(srcSec)).atOffset(ZoneOffset.ofTotalSeconds(targetOffsetSeconds))
                converted.format(EXIF_FMT) to targetStr
            }
        }
    }
}
