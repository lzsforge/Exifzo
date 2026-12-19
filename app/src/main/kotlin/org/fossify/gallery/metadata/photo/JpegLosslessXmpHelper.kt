package org.fossify.gallery.metadata.photo

import org.fossify.gallery.metadata.core.SpecialMediaDetector
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.security.MessageDigest

data class ParsedXmpFields(
    val createDate: String? = null,
    val modifyDate: String? = null,
    val title: String? = null,
    val description: String? = null,
    val keywords: List<String> = emptyList(),
    val rating: Int? = null,
    val label: String? = null,
    val rawXml: String? = null
)

object JpegLosslessXmpHelper {

    private const val XMP_NAMESPACE_PREFIX = "http://ns.adobe.com/xap/1.0/\u0000"

    fun computeJpegScanDataSha256(file: File): String? {
        if (!file.exists() || file.length() < 4) return null
        return try {
            RandomAccessFile(file, "r").use { raf ->
                if (raf.readUnsignedByte() != 0xFF || raf.readUnsignedByte() != 0xD8) return null
                var sosStart = -1L
                while (raf.filePointer < raf.length()) {
                    var b = raf.readUnsignedByte()
                    while (b != 0xFF && raf.filePointer < raf.length()) b = raf.readUnsignedByte()
                    if (raf.filePointer >= raf.length()) break
                    var marker = raf.readUnsignedByte()
                    while (marker == 0xFF && raf.filePointer < raf.length()) marker = raf.readUnsignedByte()
                    if (marker == 0xDA) { sosStart = raf.filePointer - 2; break }
                    else if (marker == 0xD9) return null
                    else if (marker == 0x01 || marker in 0xD0..0xD7 || marker == 0xD8) continue
                    else {
                        val len = raf.readUnsignedShort()
                        if (len < 2) return null
                        raf.seek(raf.filePointer + len - 2)
                    }
                }
                if (sosStart < 0L) return null
                val eoiEnd = SpecialMediaDetector.findPrimaryJpegEoiEnd(file)
                if (eoiEnd <= sosStart) return null
                val md = MessageDigest.getInstance("SHA-256")
                raf.seek(sosStart)
                var remaining = eoiEnd - sosStart
                val buf = ByteArray(65536)
                while (remaining > 0) {
                    val n = raf.read(buf, 0, minOf(remaining, buf.size.toLong()).toInt())
                    if (n <= 0) break
                    md.update(buf, 0, n)
                    remaining -= n
                }
                md.digest().joinToString("") { "%02x".format(it) }
            }
        } catch (_: Exception) { null }
    }

    fun extractTrailingBytesAfterEoi(file: File): ByteArray? {
        val eoiEnd = SpecialMediaDetector.findPrimaryJpegEoiEnd(file)
        if (eoiEnd <= 0L || eoiEnd >= file.length()) return null
        val trailingLen = (file.length() - eoiEnd).toInt()
        if (trailingLen <= 0) return null
        return try {
            RandomAccessFile(file, "r").use { raf ->
                raf.seek(eoiEnd)
                val out = ByteArray(trailingLen)
                raf.readFully(out)
                out
            }
        } catch (_: Exception) { null }
    }

    fun restoreTrailingBytesIfStripped(file: File, originalTrailing: ByteArray?) {
        if (originalTrailing == null || originalTrailing.isEmpty()) return
        val currentEoi = SpecialMediaDetector.findPrimaryJpegEoiEnd(file)
        if (currentEoi <= 0L) return
        if (file.length() - currentEoi == originalTrailing.size.toLong()) return
        RandomAccessFile(file, "rw").use { raf ->
            raf.setLength(currentEoi)
            raf.seek(currentEoi)
            raf.write(originalTrailing)
        }
    }

    fun readEmbeddedJpegXmp(file: File): String? {
        return try {
            RandomAccessFile(file, "r").use { raf ->
                if (raf.length() < 4 || raf.readUnsignedByte() != 0xFF || raf.readUnsignedByte() != 0xD8) return null
                val prefixBytes = XMP_NAMESPACE_PREFIX.toByteArray(Charsets.US_ASCII)
                while (raf.filePointer < raf.length()) {
                    var b = raf.readUnsignedByte()
                    while (b != 0xFF && raf.filePointer < raf.length()) b = raf.readUnsignedByte()
                    if (raf.filePointer >= raf.length()) break
                    var marker = raf.readUnsignedByte()
                    while (marker == 0xFF && raf.filePointer < raf.length()) marker = raf.readUnsignedByte()
                    if (marker == 0xDA || marker == 0xD9) break
                    if (marker == 0x01 || marker in 0xD0..0xD7 || marker == 0xD8) continue
                    val len = raf.readUnsignedShort()
                    if (len < 2) break
                    val payloadLen = len - 2
                    if (marker == 0xE1 && payloadLen > prefixBytes.size) {
                        val payload = ByteArray(payloadLen)
                        raf.readFully(payload)
                        if (payload.copyOfRange(0, prefixBytes.size).contentEquals(prefixBytes)) {
                            return String(payload, prefixBytes.size, payloadLen - prefixBytes.size, Charsets.UTF_8)
                        }
                    } else raf.seek(raf.filePointer + payloadLen)
                }
                null
            }
        } catch (_: Exception) { null }
    }

    fun writeEmbeddedJpegXmpLossless(jpegFile: File, xmpXml: String): Boolean {
        val xmpPayload = XMP_NAMESPACE_PREFIX.toByteArray(Charsets.US_ASCII) + xmpXml.toByteArray(Charsets.UTF_8)
        if (xmpPayload.size + 2 > 65535) return false

        val tempFile = File(jpegFile.parentFile, ".tmp_xmp_${System.currentTimeMillis()}_${jpegFile.name}")
        return try {
            val prefixBytes = XMP_NAMESPACE_PREFIX.toByteArray(Charsets.US_ASCII)
            RandomAccessFile(jpegFile, "r").use { raf ->
                if (raf.readUnsignedByte() != 0xFF || raf.readUnsignedByte() != 0xD8) return false
                FileOutputStream(tempFile).use { fos ->
                    fos.write(0xFF); fos.write(0xD8)
                    var inserted = false
                    fun emitXmpSegment() {
                        if (inserted) return
                        val segLen = xmpPayload.size + 2
                        fos.write(0xFF); fos.write(0xE1)
                        fos.write((segLen shr 8) and 0xFF); fos.write(segLen and 0xFF)
                        fos.write(xmpPayload)
                        inserted = true
                    }

                    while (raf.filePointer < raf.length()) {
                        val b = raf.readUnsignedByte()
                        if (b != 0xFF) { fos.write(b); continue }
                        var marker = raf.readUnsignedByte()
                        while (marker == 0xFF && raf.filePointer < raf.length()) marker = raf.readUnsignedByte()

                        if (marker == 0xDA || marker == 0xD9) {
                            emitXmpSegment()
                            fos.write(0xFF); fos.write(marker)
                            val buf = ByteArray(65536)
                            while (true) {
                                val n = raf.read(buf)
                                if (n <= 0) break
                                fos.write(buf, 0, n)
                            }
                            break
                        } else if (marker == 0x01 || marker in 0xD0..0xD7 || marker == 0xD8) {
                            fos.write(0xFF); fos.write(marker)
                        } else {
                            val segLen = raf.readUnsignedShort()
                            val payload = ByteArray((segLen - 2).coerceAtLeast(0))
                            raf.readFully(payload)
                            val isExistingXmp = marker == 0xE1 && payload.size >= prefixBytes.size &&
                                payload.copyOfRange(0, prefixBytes.size).contentEquals(prefixBytes)
                            if (isExistingXmp) emitXmpSegment()
                            else {
                                fos.write(0xFF); fos.write(marker)
                                fos.write((segLen shr 8) and 0xFF); fos.write(segLen and 0xFF)
                                fos.write(payload)
                            }
                        }
                    }
                    fos.fd.sync()
                }
            }
            if (!tempFile.renameTo(jpegFile)) { tempFile.copyTo(jpegFile, overwrite = true); tempFile.delete() }
            true
        } catch (_: Exception) {
            tempFile.delete()
            false
        }
    }

    fun sidecarFileFor(mediaFile: File): File = File(mediaFile.parentFile, "${mediaFile.nameWithoutExtension}.xmp")

    fun readSidecarXmp(mediaFile: File): String? {
        val f1 = sidecarFileFor(mediaFile)
        val f2 = File(mediaFile.parentFile, "${mediaFile.name}.xmp")
        val target = when { f1.exists() && f1.isFile -> f1; f2.exists() && f2.isFile -> f2; else -> return null }
        return try { target.readText(Charsets.UTF_8) } catch (_: Exception) { null }
    }

    fun writeSidecarXmp(mediaFile: File, xmpXml: String): File {
        val sidecar = sidecarFileFor(mediaFile)
        val tmp = File(sidecar.parentFile, ".tmp_${sidecar.name}")
        tmp.writeText(xmpXml, Charsets.UTF_8)
        if (!tmp.renameTo(sidecar)) { tmp.copyTo(sidecar, overwrite = true); tmp.delete() }
        return sidecar
    }

    fun parseXmpXml(xml: String?): ParsedXmpFields {
        if (xml.isNullOrBlank()) return ParsedXmpFields()
        fun extractAttrOrTag(tag: String): String? {
            Regex("""$tag="([^"]*)"""").find(xml)?.groupValues?.get(1)?.let { return unescapeXml(it) }
            Regex("""<$tag[^>]*>([^<]+)</$tag>""").find(xml)?.groupValues?.get(1)?.let { return unescapeXml(it.trim()) }
            return null
        }
        fun extractAltText(containerTag: String): String? {
            val block = Regex("""<$containerTag[^>]*>(.*?)</$containerTag>""", RegexOption.DOT_MATCHES_ALL)
                .find(xml)?.groupValues?.get(1) ?: return extractAttrOrTag(containerTag)
            return Regex("""<rdf:li[^>]*>(.*?)</rdf:li>""", RegexOption.DOT_MATCHES_ALL)
                .find(block)?.groupValues?.get(1)?.let { unescapeXml(it.trim()) }
        }
        val keywords = mutableListOf<String>()
        Regex("""<dc:subject[^>]*>(.*?)</dc:subject>""", RegexOption.DOT_MATCHES_ALL).find(xml)?.groupValues?.get(1)?.let { subjBlock ->
            Regex("""<rdf:li[^>]*>(.*?)</rdf:li>""", RegexOption.DOT_MATCHES_ALL).findAll(subjBlock).forEach { m ->
                val v = unescapeXml(m.groupValues[1].trim())
                if (v.isNotBlank()) keywords.add(v)
            }
        }
        return ParsedXmpFields(
            createDate = extractAttrOrTag("xmp:CreateDate") ?: extractAttrOrTag("photoshop:DateCreated"),
            modifyDate = extractAttrOrTag("xmp:ModifyDate"),
            title = extractAltText("dc:title"),
            description = extractAltText("dc:description"),
            keywords = keywords,
            rating = extractAttrOrTag("xmp:Rating")?.toIntOrNull(),
            label = extractAttrOrTag("xmp:Label"),
            rawXml = xml
        )
    }

    fun buildXmpPacket(
        createDate: String? = null, title: String? = null, description: String? = null,
        keywords: List<String> = emptyList(), rating: Int? = null, label: String? = null,
        latitude: Double? = null, longitude: Double? = null,
        make: String? = null, model: String? = null, artist: String? = null, copyright: String? = null
    ): String {
        val sb = StringBuilder()
        sb.append("""<?xpacket begin="" id="W5M0MpCehiHzreSzNTczkc9d"?>""")
        sb.append("\n<x:xmpmeta xmlns:x=\"adobe:ns:meta/\">\n <rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\">\n")
        sb.append("  <rdf:Description rdf:about=\"\" xmlns:xmp=\"http://ns.adobe.com/xap/1.0/\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\" xmlns:exif=\"http://ns.adobe.com/exif/1.0/\" xmlns:tiff=\"http://ns.adobe.com/tiff/1.0/\"")
        createDate?.takeIf { it.isNotBlank() }?.let { sb.append(" xmp:CreateDate=\"${escapeXml(it)}\"") }
        rating?.let { sb.append(" xmp:Rating=\"$it\"") }
        label?.takeIf { it.isNotBlank() }?.let { sb.append(" xmp:Label=\"${escapeXml(it)}\"") }
        make?.takeIf { it.isNotBlank() }?.let { sb.append(" tiff:Make=\"${escapeXml(it)}\"") }
        model?.takeIf { it.isNotBlank() }?.let { sb.append(" tiff:Model=\"${escapeXml(it)}\"") }
        if (latitude != null && longitude != null) sb.append(" exif:GPSLatitude=\"$latitude\" exif:GPSLongitude=\"$longitude\"")
        sb.append(">\n")
        if (!title.isNullOrBlank()) sb.append("   <dc:title><rdf:Alt><rdf:li xml:lang=\"x-default\">${escapeXml(title)}</rdf:li></rdf:Alt></dc:title>\n")
        if (!description.isNullOrBlank()) sb.append("   <dc:description><rdf:Alt><rdf:li xml:lang=\"x-default\">${escapeXml(description)}</rdf:li></rdf:Alt></dc:description>\n")
        if (!artist.isNullOrBlank()) sb.append("   <dc:creator><rdf:Seq><rdf:li>${escapeXml(artist)}</rdf:li></rdf:Seq></dc:creator>\n")
        if (!copyright.isNullOrBlank()) sb.append("   <dc:rights><rdf:Alt><rdf:li xml:lang=\"x-default\">${escapeXml(copyright)}</rdf:li></rdf:Alt></dc:rights>\n")
        if (keywords.isNotEmpty()) {
            sb.append("   <dc:subject><rdf:Bag>")
            keywords.forEach { k -> sb.append("<rdf:li>${escapeXml(k)}</rdf:li>") }
            sb.append("</rdf:Bag></dc:subject>\n")
        }
        sb.append("  </rdf:Description>\n </rdf:RDF>\n</x:xmpmeta>\n<?xpacket end=\"w\"?>")
        return sb.toString()
    }

    private fun escapeXml(s: String): String = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;")
    private fun unescapeXml(s: String): String = s.replace("&apos;", "'").replace("&quot;", "\"").replace("&gt;", ">").replace("&lt;", "<").replace("&amp;", "&")
}
