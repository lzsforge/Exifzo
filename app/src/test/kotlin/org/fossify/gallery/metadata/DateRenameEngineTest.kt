package org.fossify.gallery.metadata

import org.fossify.gallery.metadata.core.FileTimeInfo
import org.fossify.gallery.metadata.core.MediaFormat
import org.fossify.gallery.metadata.core.MediaMetadata
import org.fossify.gallery.metadata.rename.DateRenameEngine
import org.fossify.gallery.metadata.rename.DateRenameOptions
import org.fossify.gallery.metadata.rename.DateRenamePreset
import org.fossify.gallery.metadata.rename.DateSourceStrategy
import org.fossify.gallery.metadata.time.TimeSyncEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DateRenameEngineTest {

    @get:Rule
    val tmpDir = TemporaryFolder()

    @Test
    fun defaultPresetProducesExactRequestedPhotoAndVideoFormats() {
        val options = DateRenameOptions(preset = DateRenamePreset.STANDARD_DEFAULT)
        val (photoExample, videoExample) = DateRenameEngine.buildExamplePair(options)
        assertEquals("IMG_20250718_083837.jpg", photoExample)
        assertEquals("video_20230903_095646.mp4", videoExample)
    }

    @Test
    fun buildsPlanForPhotoAndVideoWithDefaultPresetAndLowercaseExtension() {
        val folder = tmpDir.newFolder("dcim")
        val photo = File(folder, "DSC0001.JPG").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val video = File(folder, "CLIP_99.MP4").apply { writeBytes(byteArrayOf(4, 5, 6)) }

        val photoMeta = MediaMetadata(
            path = photo.absolutePath,
            fileName = photo.name,
            format = MediaFormat.JPEG,
            dateTimeOriginal = "2025:07:18 08:38:37",
            offsetTimeOriginal = "+08:00"
        )
        val videoMeta = MediaMetadata(
            path = video.absolutePath,
            fileName = video.name,
            format = MediaFormat.MP4,
            quickTimeCreationDateRaw = "2023-09-03T09:56:46+08:00"
        )

        val plan = DateRenameEngine.buildRenamePlan(
            listOf(photoMeta, videoMeta),
            DateRenameOptions(
                preset = DateRenamePreset.STANDARD_DEFAULT,
                lowercaseExtension = true,
                offsetSecondsOverride = 8 * 3600
            )
        )

        assertEquals(2, plan.size)
        assertEquals("IMG_20250718_083837.jpg", plan[0].targetName)
        assertEquals("video_20230903_095646.mp4", plan[1].targetName)
        assertTrue(plan[0].willRename)
        assertTrue(plan[1].willRename)
    }

    @Test
    fun handlesSameSecondCollisionAndSidecarAndUndo() {
        val folder = tmpDir.newFolder("burst")
        val p1 = File(folder, "a.jpg").apply { writeText("photo1") }
        val p1Xmp = File(folder, "a.jpg.xmp").apply { writeText("<xmp/>") }
        val p2 = File(folder, "b.jpg").apply { writeText("photo2") }

        val m1 = MediaMetadata(
            path = p1.absolutePath,
            fileName = p1.name,
            format = MediaFormat.JPEG,
            dateTimeOriginal = "2025:07:18 08:38:37",
            offsetTimeOriginal = "+08:00"
        )
        val m2 = MediaMetadata(
            path = p2.absolutePath,
            fileName = p2.name,
            format = MediaFormat.JPEG,
            dateTimeOriginal = "2025:07:18 08:38:37",
            offsetTimeOriginal = "+08:00"
        )

        val plan = DateRenameEngine.buildRenamePlan(
            listOf(m1, m2),
            DateRenameOptions(preset = DateRenamePreset.STANDARD_DEFAULT, offsetSecondsOverride = 8 * 3600)
        )
        assertEquals("IMG_20250718_083837.jpg", plan[0].targetName)
        assertEquals("IMG_20250718_083837_1.jpg", plan[1].targetName)
        assertTrue(plan[1].conflictAdjusted)

        val report = DateRenameEngine.executePlan(plan, renameSidecarXmp = true)
        assertEquals(2, report.succeeded)
        assertEquals(0, report.failed)
        assertTrue(File(folder, "IMG_20250718_083837.jpg").exists())
        assertTrue(File(folder, "IMG_20250718_083837.jpg.xmp").exists())
        assertTrue(File(folder, "IMG_20250718_083837_1.jpg").exists())
        assertFalse(p1Xmp.exists())

        val (restored, failed) = DateRenameEngine.undoRenamedRecords(report.renamedRecords)
        assertEquals(2, restored)
        assertEquals(0, failed)
        assertTrue(p1.exists())
        assertTrue(p1Xmp.exists())
        assertTrue(p2.exists())
    }

    @Test
    fun supportsCustomPatternsWithBracesAndBareTokensAndMissingModelCleanup() {
        val folder = tmpDir.newFolder("custom")
        val f1 = File(folder, "raw1.jpg").apply { writeBytes(byteArrayOf(1)) }
        val f2 = File(folder, "raw2.mp4").apply { writeBytes(byteArrayOf(2)) }

        val m1 = MediaMetadata(
            path = f1.absolutePath,
            fileName = f1.name,
            format = MediaFormat.JPEG,
            dateTimeOriginal = "2025:07:18 08:38:37",
            offsetTimeOriginal = "+08:00",
            model = null // missing model should cleanly drop trailing separator
        )
        val m2 = MediaMetadata(
            path = f2.absolutePath,
            fileName = f2.name,
            format = MediaFormat.MP4,
            fileTimes = FileTimeInfo(mtimeMs = TimeSyncEngine.parseExifDateTimeToEpochMs("2023:09:03 09:56:46", "+08:00"))
        )

        val planModel = DateRenameEngine.buildRenamePlan(
            listOf(m1),
            DateRenameOptions(preset = DateRenamePreset.DATE_WITH_MODEL, offsetSecondsOverride = 8 * 3600)
        )
        assertEquals("20250718_083837.jpg", planModel[0].targetName)

        val planBare = DateRenameEngine.buildRenamePlan(
            listOf(m1, m2),
            DateRenameOptions(
                preset = DateRenamePreset.CUSTOM,
                customPhotoPattern = "PIC_yyyy-MM-dd_HHmmss",
                customVideoPattern = "CLIP_yyyyMMdd_HHmmss",
                dateSource = DateSourceStrategy.METADATA_THEN_MTIME,
                offsetSecondsOverride = 8 * 3600
            )
        )
        assertEquals("PIC_2025-07-18_083837.jpg", planBare[0].targetName)
        assertEquals("CLIP_20230903_095646.mp4", planBare[1].targetName)
    }

    @Test
    fun skipsWhenMetadataOnlyAndNoEmbeddedDate() {
        val folder = tmpDir.newFolder("nodate")
        val f = File(folder, "screenshot.png").apply { writeBytes(byteArrayOf(9)) }
        val meta = MediaMetadata(
            path = f.absolutePath,
            fileName = f.name,
            format = MediaFormat.PNG,
            fileTimes = FileTimeInfo(mtimeMs = 1_700_000_000_000L)
        )

        val plan = DateRenameEngine.buildRenamePlan(
            listOf(meta),
            DateRenameOptions(dateSource = DateSourceStrategy.METADATA_ONLY)
        )
        assertFalse(plan[0].willRename)
        assertEquals("缺少可用日期", plan[0].skipReason)
    }
}
