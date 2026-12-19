package org.fossify.gallery.metadata.core

import java.io.File
import java.io.FileInputStream
import java.util.Locale

enum class MediaFormat(val displayName: String, val isVideo: Boolean) {
    JPEG("JPEG", false),
    PNG("PNG", false),
    WEBP("WebP", false),
    HEIF("HEIC / HEIF", false),
    DNG("DNG (RAW)", false),
    RAW_OTHER("RAW", false),
    GIF("GIF", false),
    AVIF("AVIF", false),
    JXL("JPEG XL", false),
    MP4("MP4 / M4V", true),
    MOV("QuickTime MOV", true),
    THREE_GP("3GP", true),
    MKV("MKV", true),
    WEBM("WebM", true),
    UNKNOWN("未知格式", false)
}

enum class WriteSupportLevel(val labelZh: String) {
    LOSSLESS_INPLACE("原生无损写入"),
    SIDECAR_XMP("只读原文件 + 伴随 .xmp 写入"),
    READ_ONLY("仅支持读取")
}

data class MetadataCapability(
    val format: MediaFormat,
    val supportLevel: WriteSupportLevel,
    val supportsExifWrite: Boolean,
    val supportsXmpEmbedded: Boolean,
    val supportsQuickTimeAtoms: Boolean,
    val supportsSidecarXmp: Boolean,
    val notesZh: String
)

object MetadataCapabilityRegistry {

    fun detectFormat(file: File): MediaFormat {
        val ext = file.extension.lowercase(Locale.ROOT)
        val header = readMagicBytes(file, 16)
        if (header.size >= 3 && header[0] == 0xFF.toByte() && header[1] == 0xD8.toByte() && header[2] == 0xFF.toByte()) return MediaFormat.JPEG
        if (header.size >= 8 && header[0] == 0x89.toByte() && header[1] == 0x50.toByte() && header[2] == 0x4E.toByte() && header[3] == 0x47.toByte()) return MediaFormat.PNG
        if (header.size >= 12 &&
            header[0] == 'R'.code.toByte() && header[1] == 'I'.code.toByte() && header[2] == 'F'.code.toByte() && header[3] == 'F'.code.toByte() &&
            header[8] == 'W'.code.toByte() && header[9] == 'E'.code.toByte() && header[10] == 'B'.code.toByte() && header[11] == 'P'.code.toByte()
        ) return MediaFormat.WEBP
        if (header.size >= 12 && header[4] == 'f'.code.toByte() && header[5] == 't'.code.toByte() && header[6] == 'y'.code.toByte() && header[7] == 'p'.code.toByte()) {
            val brand = String(header, 8, 4, Charsets.US_ASCII).lowercase(Locale.ROOT)
            return when {
                brand.startsWith("heic") || brand.startsWith("heix") || brand.startsWith("mif1") || brand.startsWith("msf1") -> MediaFormat.HEIF
                brand.startsWith("avif") || brand.startsWith("avis") -> MediaFormat.AVIF
                brand.startsWith("qt") -> MediaFormat.MOV
                brand.startsWith("3gp") || brand.startsWith("3g2") -> MediaFormat.THREE_GP
                else -> if (ext == "mov") MediaFormat.MOV else MediaFormat.MP4
            }
        }
        if (header.size >= 4 && header[0] == 0x1A.toByte() && header[1] == 0x45.toByte() && header[2] == 0xDF.toByte() && header[3] == 0xA3.toByte()) {
            return if (ext == "webm") MediaFormat.WEBM else MediaFormat.MKV
        }
        return when (ext) {
            "jpg", "jpeg", "jpe" -> MediaFormat.JPEG
            "png" -> MediaFormat.PNG
            "webp" -> MediaFormat.WEBP
            "heic", "heif" -> MediaFormat.HEIF
            "dng" -> MediaFormat.DNG
            "cr2", "cr3", "nef", "arw", "orf", "rw2", "raf", "pef", "srw" -> MediaFormat.RAW_OTHER
            "gif" -> MediaFormat.GIF
            "avif" -> MediaFormat.AVIF
            "jxl" -> MediaFormat.JXL
            "mp4", "m4v" -> MediaFormat.MP4
            "mov" -> MediaFormat.MOV
            "3gp", "3g2" -> MediaFormat.THREE_GP
            "mkv" -> MediaFormat.MKV
            "webm" -> MediaFormat.WEBM
            else -> MediaFormat.UNKNOWN
        }
    }

    fun capabilityOf(format: MediaFormat): MetadataCapability = when (format) {
        MediaFormat.JPEG -> MetadataCapability(
            format, WriteSupportLevel.LOSSLESS_INPLACE, true, true, false, true,
            "JPEG 支持无损 EXIF + APP1 XMP 内嵌重写，不重新编码像素，自动校验扫描流 SHA-256 并保留动态照片/Ultra HDR 尾部数据。"
        )
        MediaFormat.PNG -> MetadataCapability(
            format, WriteSupportLevel.LOSSLESS_INPLACE, true, false, false, true,
            "PNG 支持无损写入 EXIF 块；扩展 XMP 同步保存至伴随 .xmp。"
        )
        MediaFormat.WEBP -> MetadataCapability(
            format, WriteSupportLevel.LOSSLESS_INPLACE, true, false, false, true,
            "WebP 支持无损写入 EXIF 块；扩展 XMP 同步保存至伴随 .xmp。"
        )
        MediaFormat.HEIF -> MetadataCapability(
            format, WriteSupportLevel.SIDECAR_XMP, false, false, false, true,
            "HEIC/HEIF 为保护原始 HEVC 像素与 Gainmap 无损，默认读取全部 EXIF/XMP 并将修改写入标准伴随 .xmp 文件，同时同步文件 mtime 与 MediaStore。"
        )
        MediaFormat.DNG, MediaFormat.RAW_OTHER -> MetadataCapability(
            format, WriteSupportLevel.SIDECAR_XMP, false, false, false, true,
            "RAW/DNG 遵循专业后期安全原则：不改写原始传感器二进制数据，所有编辑保存至标准伴随 .xmp 文件（兼容 Lightroom/Darktable）。"
        )
        MediaFormat.MP4, MediaFormat.MOV, MediaFormat.THREE_GP -> MetadataCapability(
            format, WriteSupportLevel.LOSSLESS_INPLACE, false, false, true, true,
            "MP4/MOV/3GP 采用纯本地 ISO BMFF 容器头原子级无损重写：保留 mdat 音视频流一字不改，自动修正 stco/co64 偏移并支持 >4GB 大视频。"
        )
        MediaFormat.MKV, MediaFormat.WEBM -> MetadataCapability(
            format, WriteSupportLevel.SIDECAR_XMP, false, false, false, true,
            "MKV/WebM 支持读取时长、编码与轨道信息，编辑安全写入伴随 .xmp 并同步文件 mtime 与媒体库。"
        )
        else -> MetadataCapability(
            format, WriteSupportLevel.SIDECAR_XMP, false, false, false, true,
            "该格式采用只读原文件 + 标准伴随 .xmp 模式，避免损坏特殊编码数据。"
        )
    }

    private fun readMagicBytes(file: File, count: Int): ByteArray = try {
        val buf = ByteArray(count)
        FileInputStream(file).use { fis ->
            val n = fis.read(buf)
            if (n <= 0) ByteArray(0) else buf.copyOf(n)
        }
    } catch (_: Exception) { ByteArray(0) }
}
