package org.fossify.gallery.metadata

import org.fossify.gallery.metadata.photo.ExifRationalFormatter
import org.fossify.gallery.metadata.photo.JpegLosslessXmpHelper
import org.fossify.gallery.metadata.takeout.GoogleTakeoutMatcher
import org.fossify.gallery.metadata.video.Iso6709Location
import org.fossify.gallery.metadata.video.Mp4BoxEngine
import org.fossify.gallery.metadata.video.Mp4MetadataWriteSpec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.LocalDateTime
import java.time.ZoneOffset

class LosslessContainerAndTakeoutTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun jpegLosslessXmpRewritePreservesScanHashAndMotionPhotoTrailingBytes() {
        val jpegFile = tmp.newFile("motion_test.jpg")
        val trailingPayload = "FAKE_EMBEDDED_MP4_MOTION_PHOTO_BYTES_1234567890".toByteArray(Charsets.US_ASCII)

        // Minimal valid JPEG structure: SOI + APP0 + SOS + scan data + EOI + trailing Motion Photo bytes
        val baos = ByteArrayOutputStream().apply {
            write(byteArrayOf(0xFF.toByte(), 0xD8.toByte())) // SOI
            write(byteArrayOf(0xFF.toByte(), 0xE0.toByte(), 0x00, 0x07, 'J'.code.toByte(), 'F'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), 0x00)) // APP0
            write(byteArrayOf(0xFF.toByte(), 0xDA.toByte(), 0x00, 0x06, 0x01, 0x01, 0x00, 0x00)) // SOS
            write(byteArrayOf(0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77, 0x88.toByte())) // entropy scan bytes
            write(byteArrayOf(0xFF.toByte(), 0xD9.toByte())) // EOI
            write(trailingPayload)
        }
        jpegFile.writeBytes(baos.toByteArray())

        val beforeHash = JpegLosslessXmpHelper.computeJpegScanDataSha256(jpegFile)
        val beforeTrailing = JpegLosslessXmpHelper.extractTrailingBytesAfterEoi(jpegFile)
        assertNotNull(beforeHash)
        assertArrayEquals(trailingPayload, beforeTrailing)

        val xmp = JpegLosslessXmpHelper.buildXmpPacket(
            createDate = "2024-05-01T10:20:30+08:00",
            title = "MetaGallery 测试标题",
            description = "无损 XMP 测试",
            keywords = listOf("胶片", "无损"),
            rating = 5,
            label = "Green"
        )
        assertTrue(JpegLosslessXmpHelper.writeEmbeddedJpegXmpLossless(jpegFile, xmp))

        val afterHash = JpegLosslessXmpHelper.computeJpegScanDataSha256(jpegFile)
        val afterTrailing = JpegLosslessXmpHelper.extractTrailingBytesAfterEoi(jpegFile)
        assertEquals("JPEG scan data SHA-256 must remain identical", beforeHash, afterHash)
        assertArrayEquals("Motion Photo trailing bytes must remain intact", trailingPayload, afterTrailing)

        val parsed = JpegLosslessXmpHelper.parseXmpXml(JpegLosslessXmpHelper.readEmbeddedJpegXmp(jpegFile))
        assertEquals("2024-05-01T10:20:30+08:00", parsed.createDate)
        assertEquals("MetaGallery 测试标题", parsed.title)
        assertEquals(listOf("胶片", "无损"), parsed.keywords)
        assertEquals(5, parsed.rating)
    }

    @Test
    fun mp4LosslessRewriteWithMoovBeforeMdatPatchesStcoAndVerifiesMdatBitForBit() {
        val srcFile = tmp.newFile("sample_video.mp4")
        val dstFile = tmp.newFile("sample_video_out.mp4")

        val mdatPayload = ByteArray(1024) { (it * 31 % 251).toByte() }
        val ftyp = makeBox("ftyp", "isom".toByteArray() + ByteArray(8))

        // Build mvhd v0 (duration = 10000 / timescale 1000 = 10s)
        val mvhdBody = ByteBuffer.allocate(100).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(0) // version=0, flags=0
            putInt(Mp4BoxEngine.epochMsToMacSeconds(1_700_000_000_000L).toInt())
            putInt(Mp4BoxEngine.epochMsToMacSeconds(1_700_000_010_000L).toInt())
            putInt(1000) // timescale
            putInt(10000) // duration = 10s
        }.array()
        val mvhd = makeBox("mvhd", mvhdBody)

        // Build tkhd + mdia/mdhd + stbl/stco inside trak so stco points to mdatPayload offset
        val tkhdBody = ByteBuffer.allocate(84).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(0)
            putInt(Mp4BoxEngine.epochMsToMacSeconds(1_700_000_000_000L).toInt())
            putInt(Mp4BoxEngine.epochMsToMacSeconds(1_700_000_010_000L).toInt())
            putInt(1) // trackId
        }.array()
        val tkhd = makeBox("tkhd", tkhdBody)

        val mdhdBody = ByteBuffer.allocate(24).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(0)
            putInt(Mp4BoxEngine.epochMsToMacSeconds(1_700_000_000_000L).toInt())
            putInt(Mp4BoxEngine.epochMsToMacSeconds(1_700_000_010_000L).toInt())
            putInt(1000)
            putInt(10000)
        }.array()
        val mdhd = makeBox("mdhd", mdhdBody)

        // Dummy stco with 1 entry, patched below once exact mdat data offset is known
        fun buildFileWithChunkOffset(chunkOffset: Int): ByteArray {
            val stcoBody = ByteBuffer.allocate(12).order(ByteOrder.BIG_ENDIAN).apply {
                putInt(0); putInt(1); putInt(chunkOffset)
            }.array()
            val stbl = makeBox("stbl", makeBox("stco", stcoBody))
            val minf = makeBox("minf", stbl)
            val mdia = makeBox("mdia", mdhd + minf)
            val trak = makeBox("trak", tkhd + mdia)
            val moov = makeBox("moov", mvhd + trak)
            val mdat = makeBox("mdat", mdatPayload)
            return ftyp + moov + mdat
        }

        val probe = buildFileWithChunkOffset(0)
        val origMdatDataOffset = probe.size - mdatPayload.size
        srcFile.writeBytes(buildFileWithChunkOffset(origMdatDataOffset))

        val newStartMs = LocalDateTime.of(2024, 9, 10, 18, 0, 0).toInstant(ZoneOffset.ofHours(8)).toEpochMilli()
        val newEndMs = newStartMs + 10_000L
        val res = Mp4BoxEngine.rewriteMetadataLossless(
            srcFile,
            dstFile,
            Mp4MetadataWriteSpec(
                mvhdCreateEpochMs = newStartMs,
                mvhdModifyEpochMs = newEndMs,
                trackCreateEpochMs = newStartMs,
                trackModifyEpochMs = newEndMs,
                quickTimeCreationDateIso = "2024-09-10T18:00:00+08:00",
                setIso6709Location = Iso6709Location(39.9042, 116.4074, 42.0),
                make = "Sony",
                model = "ILCE-7M4"
            )
        )

        assertTrue("MP4 rewrite must succeed: ${res.errorMessage}", res.success)
        assertTrue("mdat SHA-256 bit-for-bit verification must pass", res.mdatVerified)
        assertTrue("stco chunk offset must be patched when moov grows before mdat", res.stcoPatchedCount >= 1)

        val snap = Mp4BoxEngine.readMetadata(dstFile)
        assertEquals(newStartMs, snap.mvhdCreateEpochMs)
        assertEquals(newEndMs, snap.mvhdModifyEpochMs)
        assertEquals(10_000L, snap.durationMs)
        assertEquals("2024-09-10T18:00:00+08:00", snap.quickTimeCreationDate)
        assertNotNull(snap.iso6709Location)
        assertEquals(39.9042, snap.iso6709Location!!.latitude, 1e-4)
        assertEquals("Sony", snap.make)
        assertEquals("ILCE-7M4", snap.model)
    }

    @Test
    fun googleTakeoutMatcherHandlesAllSixNamingStrategiesAndFiltersZeroGps() {
        val dir = tmp.newFolder("takeout_dir")
        fun touch(name: String, content: String = "x") = File(dir, name).apply { writeText(content) }
        fun json(title: String, ts: Long, lat: Double, lon: Double) =
            """{"title":"$title","photoTakenTime":{"timestamp":"$ts"},"geoDataExif":{"latitude":$lat,"longitude":$lon,"altitude":10.0},"description":"ok"}"""

        // 1. Exact .json
        touch("IMG_001.jpg")
        touch("IMG_001.jpg.json", json("IMG_001.jpg", 1700000000L, 39.9, 116.4))

        // 2. New .supplemental-metadata.json
        touch("IMG_002.jpg")
        touch("IMG_002.jpg.supplemental-metadata.json", json("IMG_002.jpg", 1700000100L, 0.0, 0.0))

        // 3. Duplicate (1)
        touch("IMG_003(1).jpg")
        touch("IMG_003.jpg(1).json", json("IMG_003.jpg", 1700000200L, 31.2, 121.4))

        // 4. -edited copy
        touch("IMG_004-edited.jpg")
        touch("IMG_004.jpg.json", json("IMG_004.jpg", 1700000300L, 30.2, 120.1))

        // 5. 46-char truncation
        val longName = "VERY_LONG_GOOGLE_PHOTOS_FILENAME_EXCEEDING_46_CHARACTERS_005.jpg"
        touch(longName)
        touch("${longName.take(46)}.json", json(longName, 1700000400L, 35.6, 139.7))

        // 6. Title fallback
        touch("IMG_006.jpg")
        touch("random_sidecar.json", json("IMG_006.jpg", 1700000500L, 48.8, 2.3))

        val matches = GoogleTakeoutMatcher.matchDirectory(dir).associateBy { it.mediaFile.name }
        assertEquals(6, matches.size)
        matches.values.forEach { assertNotNull("Expected match for ${it.mediaFile.name}", it.record) }

        // 0.0, 0.0 GPS must be filtered out as null
        val rec2 = matches["IMG_002.jpg"]!!.record!!
        assertNull(rec2.latitude)
        assertNull(rec2.longitude)
        assertEquals(1700000100_000L, rec2.photoTakenEpochMs)
    }

    @Test
    fun exifRationalFormatterParsesAndFormatsPhotographyUnits() {
        assertEquals("1/250 s", ExifRationalFormatter.formatShutterSpeed(1.0 / 250.0))
        assertEquals(0.004, ExifRationalFormatter.parseShutterSpeed("1/250 s")!!, 1e-6)
        assertEquals("f/1.8", ExifRationalFormatter.formatAperture(1.8))
        assertEquals(1.8, ExifRationalFormatter.parseAperture("f/1.8")!!, 1e-6)
        assertEquals("6.7 mm", ExifRationalFormatter.formatFocalLength(6.7))
        assertEquals(6.7, ExifRationalFormatter.parseFocalLength("6.7 mm")!!, 1e-6)
        assertEquals("-0.3 EV", ExifRationalFormatter.formatEvBias(-0.3))
        assertEquals(-0.3, ExifRationalFormatter.parseEvBias("-0.3 EV")!!, 1e-6)
        assertEquals("9/5", ExifRationalFormatter.toExifRational(1.8, 100L))
    }

    private fun makeBox(type: String, body: ByteArray): ByteArray {
        val total = 8 + body.size
        return ByteBuffer.allocate(total).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(total)
            put(type.toByteArray(Charsets.US_ASCII))
            put(body)
        }.array()
    }
}
