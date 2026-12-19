package org.fossify.gallery.metadata

import org.fossify.gallery.metadata.core.FileTimeInfo
import org.fossify.gallery.metadata.core.MediaFormat
import org.fossify.gallery.metadata.core.MediaMetadata
import org.fossify.gallery.metadata.time.FileNameTimeParser
import org.fossify.gallery.metadata.time.TimeAnomalyType
import org.fossify.gallery.metadata.time.TimeInferenceEngine
import org.fossify.gallery.metadata.time.TimeSyncEngine
import org.fossify.gallery.metadata.time.TimezoneEditMode
import org.fossify.gallery.metadata.time.VideoSyncPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneOffset

class TimeSyncAndParserTest {

    @Test
    fun unifiedPhotoTimesSyncAllFieldsAndUtcGps() {
        // 2024-06-15 10:30:45 +08:00 -> UTC 2024-06-15 02:30:45
        val epochMs = LocalDateTime.of(2024, 6, 15, 10, 30, 45)
            .toInstant(ZoneOffset.ofHours(8)).toEpochMilli() + 250L
        val bundle = TimeSyncEngine.buildUnifiedPhotoTimes(epochMs, 8 * 3600)

        assertEquals("2024:06:15 10:30:45", bundle.dateTimeOriginal)
        assertEquals("2024:06:15 10:30:45", bundle.dateTimeDigitized)
        assertEquals("2024:06:15 10:30:45", bundle.dateTimeModified)
        assertEquals("+08:00", bundle.offsetString)
        assertEquals("250", bundle.subSec)
        assertEquals("2024:06:15", bundle.gpsDateStamp)
        assertEquals("02:30:45", bundle.gpsTimeStamp)
        assertEquals("2024-06-15T10:30:45+08:00", bundle.xmpCreateDate)
        assertEquals(epochMs, bundle.fileMtimeMs)
    }

    @Test
    fun videoBidirectionalLinkageAcrossMidnightLeapYearAndPresets() {
        // Leap day midnight boundary: 2024-02-28 23:59:30 +08:00 + 90s -> 2024-02-29 00:01:00 +08:00
        val startMs = LocalDateTime.of(2024, 2, 28, 23, 59, 30)
            .toInstant(ZoneOffset.ofHours(8)).toEpochMilli()
        val durationMs = 90_000L
        val expectedEndMs = LocalDateTime.of(2024, 2, 29, 0, 1, 0)
            .toInstant(ZoneOffset.ofHours(8)).toEpochMilli()

        val fromStart = TimeSyncEngine.computeVideoTimesFromStart(startMs, durationMs, 8 * 3600, VideoSyncPreset.PRESET_A_START_END_LINKED)
        assertEquals(startMs, fromStart.startEpochMs)
        assertEquals(expectedEndMs, fromStart.endEpochMs)
        assertEquals(startMs, fromStart.mediaCreateEpochMs)
        assertEquals(expectedEndMs, fromStart.mediaModifyEpochMs)
        assertEquals(expectedEndMs, fromStart.fileMtimeMs)
        assertEquals("2024-02-28T23:59:30+08:00", fromStart.quickTimeCreationIso)

        val fromEnd = TimeSyncEngine.computeVideoTimesFromEnd(expectedEndMs, durationMs, 8 * 3600, VideoSyncPreset.PRESET_A_START_END_LINKED)
        assertEquals(startMs, fromEnd.startEpochMs)
        assertEquals(expectedEndMs, fromEnd.endEpochMs)

        // Preset B: all equal start
        val presetB = TimeSyncEngine.computeVideoTimesFromStart(startMs, durationMs, 8 * 3600, VideoSyncPreset.PRESET_B_ALL_EQUAL_START)
        assertEquals(startMs, presetB.mediaModifyEpochMs)
        assertEquals(startMs, presetB.fileMtimeMs)

        // Preset C: keep mtime null
        val presetC = TimeSyncEngine.computeVideoTimesFromStart(startMs, durationMs, 8 * 3600, VideoSyncPreset.PRESET_C_KEEP_MTIME)
        assertNull(presetC.fileMtimeMs)
        assertEquals(expectedEndMs, presetC.mediaModifyEpochMs)
    }

    @Test
    fun timezoneConvertWallClockVsKeepInstantAndMissingOffsetGuard() {
        val wall = TimeSyncEngine.convertTimezone("2024:08:01 12:00:00", "+08:00", 9 * 3600, TimezoneEditMode.KEEP_WALL_CLOCK)
        assertEquals("2024:08:01 12:00:00" to "+09:00", wall)

        val instant = TimeSyncEngine.convertTimezone("2024:08:01 12:00:00", "+08:00", 9 * 3600, TimezoneEditMode.KEEP_INSTANT)
        assertEquals("2024:08:01 13:00:00" to "+09:00", instant)

        // Guard: KEEP_INSTANT must return null if source offset is missing
        val missing = TimeSyncEngine.convertTimezone("2024:08:01 12:00:00", null, 9 * 3600, TimezoneEditMode.KEEP_INSTANT)
        assertNull(missing)
    }

    @Test
    fun fileNameTimeParserRecognizesCommonPatternsAndCustomRegex() {
        val off = 8 * 3600

        val img = FileNameTimeParser.parse("IMG_20240501_142530.jpg", off)
        assertNotNull(img)
        assertEquals(false, img!!.isDateOnly)
        assertEquals(LocalDateTime.of(2024, 5, 1, 14, 25, 30).toInstant(ZoneOffset.ofHours(8)).toEpochMilli(), img.epochMs)

        val pxl = FileNameTimeParser.parse("PXL_20240501_062530123.MP.jpg", off)
        assertNotNull(pxl)
        assertTrue(pxl!!.isUtc)
        assertEquals(LocalDateTime.of(2024, 5, 1, 6, 25, 30).toInstant(ZoneOffset.UTC).toEpochMilli() + 123L, pxl.epochMs)

        val wx = FileNameTimeParser.parse("mmexport1714544730000.jpg", off)
        assertNotNull(wx)
        assertEquals(1714544730000L, wx!!.epochMs)

        val wa = FileNameTimeParser.parse("IMG-20240501-WA0012.jpg", off)
        assertNotNull(wa)
        assertTrue(wa!!.isDateOnly)

        val custom = FileNameTimeParser.parse(
            "ROLL01_2023x11x09_08h05m02s.jpg",
            off,
            """(\d{4})x(\d{2})x(\d{2})_(\d{2})h(\d{2})m(\d{2})s"""
        )
        assertNotNull(custom)
        assertEquals("自定义正则", custom!!.matchedPatternName)
    }

    @Test
    fun anomalyDetectionDuplicateClustersAndNeighborInterpolation() {
        val nowMs = LocalDateTime.of(2025, 1, 1, 0, 0, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val futureMeta = MediaMetadata(
            fileName = "IMG_20240501_120000.jpg",
            format = MediaFormat.JPEG,
            dateTimeOriginal = "2026:01:01 12:00:00",
            fileTimes = FileTimeInfo(mtimeMs = LocalDateTime.of(2024, 5, 1, 12, 0, 0).toInstant(ZoneOffset.UTC).toEpochMilli())
        )
        val rep = TimeInferenceEngine.analyze(futureMeta, nowMs = nowMs)
        val types = rep.anomalies.map { it.type }.toSet()
        assertTrue(TimeAnomalyType.FUTURE_TIMESTAMP in types)
        assertTrue(TimeAnomalyType.MISSING_TIMEZONE_OFFSET in types)
        assertTrue(TimeAnomalyType.CONFLICT_WITH_FILENAME in types)

        // Video duration mismatch detection
        val vidBase = LocalDateTime.of(2024, 6, 1, 10, 0, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val vidMeta = MediaMetadata(
            fileName = "VID_20240601_100000.mp4",
            format = MediaFormat.MP4,
            videoDurationMs = 60_000L,
            videoCreateEpochMs = vidBase,
            videoModifyEpochMs = vidBase + 300_000L
        )
        val vidRep = TimeInferenceEngine.analyze(vidMeta, nowMs = nowMs)
        assertTrue(vidRep.anomalies.any { it.type == TimeAnomalyType.VIDEO_DURATION_MISMATCH })

        // Duplicate cluster detection
        val sameSec = LocalDateTime.of(2024, 7, 1, 9, 0, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val dupItems = (1..6).map { i ->
            MediaMetadata(fileName = "P$i.jpg", format = MediaFormat.JPEG, dateTimeOriginal = "2024:07:01 09:00:00", offsetTimeOriginal = "+00:00")
        }
        val clusters = TimeInferenceEngine.detectDuplicateTimestampClusters(dupItems, minClusterSize = 5)
        assertEquals(1, clusters.size)
        assertEquals(6, clusters[sameSec / 1000L]?.size)

        // Neighbor interpolation
        val t0 = LocalDateTime.of(2024, 7, 1, 10, 0, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val t2 = LocalDateTime.of(2024, 7, 1, 10, 10, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val seq = listOf(
            MediaMetadata(fileName = "1.jpg", dateTimeOriginal = "2024:07:01 10:00:00", offsetTimeOriginal = "+00:00"),
            MediaMetadata(fileName = "2.jpg"),
            MediaMetadata(fileName = "3.jpg", dateTimeOriginal = "2024:07:01 10:10:00", offsetTimeOriginal = "+00:00")
        )
        val interp = TimeInferenceEngine.interpolateFromNeighbors(seq, 1)
        assertEquals((t0 + t2) / 2L, interp)
    }
}
