package org.fossify.gallery.metadata.core

import java.io.File
import java.io.RandomAccessFile

data class SpecialMediaInfo(
    val isMotionPhoto: Boolean = false,
    val isUltraHdr: Boolean = false,
    val isLivePhotoVideo: Boolean = false,
    val isBurstPhoto: Boolean = false,
    val hasTrailingData: Boolean = false,
    val jpegEoiOffset: Long = -1L,
    val trailingByteCount: Long = 0L,
    val badges: List<String> = emptyList(),
    val warnings: List<String> = emptyList()
)

object SpecialMediaDetector {

    fun detect(file: File, format: MediaFormat, xmpRaw: String? = null): SpecialMediaInfo {
        if (!file.exists() || !file.isFile) return SpecialMediaInfo()
        val badges = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        val nameLower = file.name.lowercase()
        val isBurst = nameLower.contains("burst") || Regex("""_\d{3}_cover""").containsMatchIn(nameLower)
        if (isBurst) badges.add("连拍照片")

        var isMotion = false
        var isUltraHdr = false
        var eoiEnd = -1L
        var trailing = 0L

        if (!xmpRaw.isNullOrBlank()) {
            if (xmpRaw.contains("GCamera:MotionPhoto", true) || xmpRaw.contains("GCamera:MicroVideo", true) ||
                (xmpRaw.contains("Container:Directory", true) && xmpRaw.contains("video/mp4", true))
            ) isMotion = true
            if (xmpRaw.contains("hdrgm:Version", true) || xmpRaw.contains("GainMap", true)) isUltraHdr = true
        }

        if (format == MediaFormat.JPEG) {
            val foundEoi = findPrimaryJpegEoiEnd(file)
            if (foundEoi > 0L && foundEoi < file.length()) {
                eoiEnd = foundEoi
                trailing = file.length() - foundEoi
                if (trailing > 128L) {
                    val sample = readSlice(file, foundEoi, minOf(trailing, 512L).toInt())
                    val sampleAscii = String(sample, Charsets.ISO_8859_1)
                    if (sampleAscii.contains("ftyp")) isMotion = true
                    else if (sample.size >= 3 && sample[0] == 0xFF.toByte() && sample[1] == 0xD8.toByte()) isUltraHdr = true
                }
            }
        }

        if (isMotion) {
            badges.add("动态照片 (Motion Photo)")
            warnings.add("检测到动态照片尾部视频流（${trailing / 1024} KB），MetaGallery 将自动提取并在无损重写后原样拼回尾部视频数据。")
        }
        if (isUltraHdr) {
            badges.add("Ultra HDR / Gainmap")
            warnings.add("检测到 HDR Gainmap 附加数据，写入时将自动无损保留尾部 HDR 增益图。")
        }

        return SpecialMediaInfo(isMotion, isUltraHdr, false, isBurst, trailing > 0L, eoiEnd, trailing, badges, warnings)
    }

    fun findPrimaryJpegEoiEnd(file: File): Long {
        if (file.length() < 4) return -1L
        return try {
            RandomAccessFile(file, "r").use { raf ->
                if (raf.readUnsignedByte() != 0xFF || raf.readUnsignedByte() != 0xD8) return -1L
                while (raf.filePointer < raf.length()) {
                    var b = raf.readUnsignedByte()
                    while (b != 0xFF && raf.filePointer < raf.length()) b = raf.readUnsignedByte()
                    if (raf.filePointer >= raf.length()) return -1L
                    var marker = raf.readUnsignedByte()
                    while (marker == 0xFF && raf.filePointer < raf.length()) marker = raf.readUnsignedByte()
                    if (marker == 0xD9) return raf.filePointer
                    if (marker == 0xDA) {
                        val sosLen = raf.readUnsignedShort()
                        raf.seek(raf.filePointer + sosLen - 2)
                        val buf = ByteArray(65536)
                        var prevWasFF = false
                        while (true) {
                            val posBefore = raf.filePointer
                            val n = raf.read(buf)
                            if (n <= 0) return -1L
                            for (i in 0 until n) {
                                val cur = buf[i].toInt() and 0xFF
                                if (prevWasFF) {
                                    if (cur == 0xD9) return posBefore + i + 1
                                    prevWasFF = (cur == 0xFF)
                                } else prevWasFF = (cur == 0xFF)
                            }
                        }
                    } else if (marker == 0x01 || marker in 0xD0..0xD7 || marker == 0xD8) {
                        continue
                    } else {
                        if (raf.filePointer + 2 > raf.length()) return -1L
                        val segLen = raf.readUnsignedShort()
                        if (segLen < 2) return -1L
                        raf.seek(raf.filePointer + segLen - 2)
                    }
                }
                -1L
            }
        } catch (_: Exception) { -1L }
    }

    private fun readSlice(file: File, offset: Long, len: Int): ByteArray = try {
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(offset)
            val out = ByteArray(len)
            val n = raf.read(out)
            if (n <= 0) ByteArray(0) else out.copyOf(n)
        }
    } catch (_: Exception) { ByteArray(0) }
}
