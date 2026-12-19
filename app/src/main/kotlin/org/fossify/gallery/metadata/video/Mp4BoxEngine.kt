package org.fossify.gallery.metadata.video

import org.fossify.gallery.metadata.core.MediaTrackInfo
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

data class Mp4MetadataSnapshot(
    val mvhdCreateEpochMs: Long? = null,
    val mvhdModifyEpochMs: Long? = null,
    val durationMs: Long? = null,
    val quickTimeCreationDate: String? = null,
    val iso6709Location: Iso6709Location? = null,
    val make: String? = null,
    val model: String? = null,
    val software: String? = null,
    val title: String? = null,
    val artist: String? = null,
    val description: String? = null,
    val comment: String? = null,
    val tracks: List<MediaTrackInfo> = emptyList()
)

data class Mp4MetadataWriteSpec(
    val mvhdCreateEpochMs: Long? = null,
    val mvhdModifyEpochMs: Long? = null,
    val trackCreateEpochMs: Long? = null,
    val trackModifyEpochMs: Long? = null,
    val quickTimeCreationDateIso: String? = null,
    val clearQuickTimeCreationDate: Boolean = false,
    val setIso6709Location: Iso6709Location? = null,
    val clearLocation: Boolean = false,
    val make: String? = null,
    val clearMake: Boolean = false,
    val model: String? = null,
    val clearModel: Boolean = false,
    val software: String? = null,
    val clearSoftware: Boolean = false,
    val title: String? = null,
    val clearTitle: Boolean = false,
    val artist: String? = null,
    val clearArtist: Boolean = false,
    val description: String? = null,
    val clearDescription: Boolean = false
)

data class Mp4RewriteResult(
    val success: Boolean,
    val mdatVerified: Boolean = false,
    val stcoPatchedCount: Int = 0,
    val upgradedToCo64Count: Int = 0,
    val errorMessage: String? = null
)

/**
 * Pure-Kotlin lossless ISO BMFF / QuickTime container metadata reader & writer.
 * - Preserves `mdat` bit-for-bit without re-encoding video/audio streams.
 * - Automatically patches `stco`/`co64` chunk offsets when `moov` precedes `mdat` and upgrades `stco` -> `co64` > 4GB.
 */
object Mp4BoxEngine {

    const val MAC_TO_UNIX_EPOCH_SECONDS = 2082844800L

    private data class TopBox(val type: String, val offset: Long, val headerSize: Int, val totalSize: Long)
    private data class ChildBox(val type: String, val start: Int, val headerSize: Int, val totalSize: Int)

    fun macSecondsToEpochMs(macSeconds: Long): Long? {
        if (macSeconds <= 0L) return null
        val unixSec = macSeconds - MAC_TO_UNIX_EPOCH_SECONDS
        if (unixSec <= 0L) return null
        return unixSec * 1000L
    }

    fun epochMsToMacSeconds(epochMs: Long): Long =
        ((epochMs / 1000L) + MAC_TO_UNIX_EPOCH_SECONDS).coerceAtLeast(0L)

    fun readMetadata(file: File): Mp4MetadataSnapshot {
        if (!file.exists() || !file.isFile || file.length() < 8) return Mp4MetadataSnapshot()
        return try {
            RandomAccessFile(file, "r").use { raf ->
                val topBoxes = scanTopLevelBoxes(raf)
                val moovBox = topBoxes.firstOrNull { it.type == "moov" } ?: return Mp4MetadataSnapshot()
                if (moovBox.totalSize > 64L * 1024L * 1024L) return Mp4MetadataSnapshot()
                val moovBytes = ByteArray(moovBox.totalSize.toInt())
                raf.seek(moovBox.offset)
                raf.readFully(moovBytes)
                parseMoov(moovBytes, moovBox.headerSize)
            }
        } catch (_: Exception) {
            Mp4MetadataSnapshot()
        }
    }

    fun rewriteMetadataLossless(
        sourceFile: File,
        destFile: File,
        spec: Mp4MetadataWriteSpec
    ): Mp4RewriteResult {
        if (!sourceFile.exists() || !sourceFile.isFile) {
            return Mp4RewriteResult(false, errorMessage = "源视频文件不存在")
        }
        val tempFile = File(destFile.parentFile, ".tmp_mp4_${System.currentTimeMillis()}_${destFile.name}")
        return try {
            var stcoPatched = 0
            var co64Upgraded = 0
            var preMdatHash: String? = null
            var postMdatHash: String? = null

            RandomAccessFile(sourceFile, "r").use { raf ->
                val topBoxes = scanTopLevelBoxes(raf)
                val moovBox = topBoxes.firstOrNull { it.type == "moov" }
                    ?: return Mp4RewriteResult(false, errorMessage = "未找到 MP4/MOV moov 容器头，暂不支持原位写入")
                if (moovBox.totalSize > 64L * 1024L * 1024L) {
                    return Mp4RewriteResult(false, errorMessage = "moov 头超过 64MB 安全阈值，已取消原位重写")
                }

                preMdatHash = computeMdatSha256(raf, topBoxes)
                val origMoov = ByteArray(moovBox.totalSize.toInt())
                raf.seek(moovBox.offset)
                raf.readFully(origMoov)

                var newMoov = rebuildMoov(origMoov, moovBox.headerSize, spec)
                val mdatAfterMoov = topBoxes.any { it.type == "mdat" && it.offset > moovBox.offset }
                if (mdatAfterMoov) {
                    val delta = newMoov.size.toLong() - moovBox.totalSize
                    if (delta != 0L) {
                        val firstPass = patchChunkOffsetsInMoov(newMoov, delta)
                        val extraGrowth = firstPass.moovBytes.size - newMoov.size
                        if (extraGrowth != 0) {
                            val secondPass = patchChunkOffsetsInMoov(newMoov, delta + extraGrowth.toLong())
                            newMoov = secondPass.moovBytes
                            stcoPatched = secondPass.stcoCount
                            co64Upgraded = secondPass.co64UpgradedCount
                        } else {
                            newMoov = firstPass.moovBytes
                            stcoPatched = firstPass.stcoCount
                            co64Upgraded = firstPass.co64UpgradedCount
                        }
                    }
                }

                FileOutputStream(tempFile).use { fos ->
                    val buf = ByteArray(1024 * 1024)
                    for (box in topBoxes) {
                        if (box === moovBox) {
                            fos.write(newMoov)
                        } else {
                            raf.seek(box.offset)
                            var remaining = box.totalSize
                            while (remaining > 0L) {
                                val n = raf.read(buf, 0, minOf(remaining, buf.size.toLong()).toInt())
                                if (n <= 0) break
                                fos.write(buf, 0, n)
                                remaining -= n
                            }
                        }
                    }
                    fos.fd.sync()
                }
            }

            RandomAccessFile(tempFile, "r").use { rafOut ->
                postMdatHash = computeMdatSha256(rafOut, scanTopLevelBoxes(rafOut))
            }
            if (preMdatHash != null && postMdatHash != preMdatHash) {
                tempFile.delete()
                return Mp4RewriteResult(false, mdatVerified = false, errorMessage = "无损校验失败：视频流 mdat 哈希前后不一致，已自动回滚保护原视频")
            }

            if (!tempFile.renameTo(destFile)) {
                tempFile.copyTo(destFile, overwrite = true)
                tempFile.delete()
            }

            Mp4RewriteResult(
                success = true,
                mdatVerified = preMdatHash != null && postMdatHash == preMdatHash,
                stcoPatchedCount = stcoPatched,
                upgradedToCo64Count = co64Upgraded
            )
        } catch (e: Exception) {
            tempFile.delete()
            Mp4RewriteResult(false, errorMessage = "MP4/MOV 无损写入失败：${e.message}")
        }
    }

    private fun scanTopLevelBoxes(raf: RandomAccessFile): List<TopBox> {
        val list = mutableListOf<TopBox>()
        val len = raf.length()
        var pos = 0L
        val hdr = ByteArray(16)
        while (pos + 8 <= len) {
            raf.seek(pos)
            raf.readFully(hdr, 0, 8)
            val size32 = readUInt32BE(hdr, 0)
            val type = String(hdr, 4, 4, Charsets.ISO_8859_1)
            val headerSize: Int
            val totalSize: Long
            when (size32) {
                0L -> { headerSize = 8; totalSize = len - pos }
                1L -> {
                    if (pos + 16 > len) break
                    raf.readFully(hdr, 8, 8)
                    headerSize = 16; totalSize = readInt64BE(hdr, 8)
                }
                else -> { headerSize = 8; totalSize = size32 }
            }
            if (totalSize < headerSize || pos + totalSize > len) break
            list.add(TopBox(type, pos, headerSize, totalSize))
            pos += totalSize
        }
        return list
    }

    private fun computeMdatSha256(raf: RandomAccessFile, boxes: List<TopBox>): String? {
        val mdats = boxes.filter { it.type == "mdat" }
        if (mdats.isEmpty()) return null
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(256 * 1024)
        for (m in mdats) {
            raf.seek(m.offset + m.headerSize)
            var rem = m.totalSize - m.headerSize
            while (rem > 0L) {
                val n = raf.read(buf, 0, minOf(rem, buf.size.toLong()).toInt())
                if (n <= 0) break
                md.update(buf, 0, n)
                rem -= n
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun listChildren(buf: ByteArray, start: Int, end: Int): List<ChildBox> {
        val out = mutableListOf<ChildBox>()
        var pos = start
        while (pos + 8 <= end) {
            val size32 = readUInt32BE(buf, pos)
            val type = String(buf, pos + 4, 4, Charsets.ISO_8859_1)
            val hdrSize: Int
            val total: Long
            when (size32) {
                0L -> { hdrSize = 8; total = (end - pos).toLong() }
                1L -> {
                    if (pos + 16 > end) break
                    hdrSize = 16; total = readInt64BE(buf, pos + 8)
                }
                else -> { hdrSize = 8; total = size32 }
            }
            if (total < hdrSize || pos + total > end) break
            out.add(ChildBox(type, pos, hdrSize, total.toInt()))
            pos += total.toInt()
        }
        return out
    }

    private fun parseMoov(moov: ByteArray, moovHdr: Int): Mp4MetadataSnapshot {
        val children = listChildren(moov, moovHdr, moov.size)
        var mvhdCreate: Long? = null
        var mvhdModify: Long? = null
        var durationMs: Long? = null
        var qtCreation: String? = null
        var isoLoc: Iso6709Location? = null
        var make: String? = null
        var model: String? = null
        var software: String? = null
        var title: String? = null
        var artist: String? = null
        var description: String? = null
        var comment: String? = null
        val tracks = mutableListOf<MediaTrackInfo>()

        fun applyMetaMap(kv: Map<String, String>) {
            kv["com.apple.quicktime.creationdate"]?.let { qtCreation = it }
            kv["com.apple.quicktime.location.ISO6709"]?.let { Iso6709Parser.parse(it)?.let { loc -> isoLoc = loc } }
            kv["com.apple.quicktime.make"]?.let { make = it }
            kv["com.apple.quicktime.model"]?.let { model = it }
            kv["com.apple.quicktime.software"]?.let { software = it }
            kv["com.apple.quicktime.title"]?.let { title = it }
            kv["com.apple.quicktime.author"]?.let { artist = it }
            kv["com.apple.quicktime.description"]?.let { description = it }
        }

        for (c in children) {
            when (c.type) {
                "mvhd" -> {
                    val p = c.start + c.headerSize
                    if (p + 20 <= c.start + c.totalSize) {
                        val ver = moov[p].toInt() and 0xFF
                        if (ver == 0 && p + 24 <= c.start + c.totalSize) {
                            mvhdCreate = macSecondsToEpochMs(readUInt32BE(moov, p + 4))
                            mvhdModify = macSecondsToEpochMs(readUInt32BE(moov, p + 8))
                            val ts = readUInt32BE(moov, p + 12)
                            val dur = readUInt32BE(moov, p + 16)
                            if (ts > 0) durationMs = (dur * 1000L) / ts
                        } else if (ver == 1 && p + 36 <= c.start + c.totalSize) {
                            mvhdCreate = macSecondsToEpochMs(readInt64BE(moov, p + 4))
                            mvhdModify = macSecondsToEpochMs(readInt64BE(moov, p + 12))
                            val ts = readUInt32BE(moov, p + 20)
                            val dur = readInt64BE(moov, p + 24)
                            if (ts > 0) durationMs = (dur * 1000L) / ts
                        }
                    }
                }
                "trak" -> parseTrack(moov, c)?.let { tracks.add(it) }
                "udta" -> {
                    for (uc in listChildren(moov, c.start + c.headerSize, c.start + c.totalSize)) {
                        when (uc.type) {
                            "\u00A9xyz" -> Iso6709Parser.parse(readQuickTimeUserDataString(moov, uc))?.let { isoLoc = it }
                            "\u00A9day" -> qtCreation = qtCreation ?: readQuickTimeUserDataString(moov, uc)
                            "\u00A9nam" -> title = title ?: readQuickTimeUserDataString(moov, uc)
                            "\u00A9ART" -> artist = artist ?: readQuickTimeUserDataString(moov, uc)
                            "\u00A9cmt" -> comment = comment ?: readQuickTimeUserDataString(moov, uc)
                            "\u00A9too" -> software = software ?: readQuickTimeUserDataString(moov, uc)
                            "meta" -> applyMetaMap(parseMetaBox(moov, uc))
                        }
                    }
                }
                "meta" -> applyMetaMap(parseMetaBox(moov, c))
            }
        }

        return Mp4MetadataSnapshot(
            mvhdCreateEpochMs = mvhdCreate, mvhdModifyEpochMs = mvhdModify, durationMs = durationMs,
            quickTimeCreationDate = qtCreation, iso6709Location = isoLoc,
            make = make, model = model, software = software,
            title = title, artist = artist, description = description, comment = comment, tracks = tracks
        )
    }

    private fun parseTrack(moov: ByteArray, trak: ChildBox): MediaTrackInfo? {
        val children = listChildren(moov, trak.start + trak.headerSize, trak.start + trak.totalSize)
        var trackId = 0
        var createMs: Long? = null
        var modifyMs: Long? = null
        var durMs: Long? = null
        var handlerType = "track"

        for (c in children) {
            if (c.type == "tkhd") {
                val p = c.start + c.headerSize
                if (p + 24 <= c.start + c.totalSize) {
                    val ver = moov[p].toInt() and 0xFF
                    if (ver == 0) {
                        createMs = macSecondsToEpochMs(readUInt32BE(moov, p + 4))
                        modifyMs = macSecondsToEpochMs(readUInt32BE(moov, p + 8))
                        trackId = readUInt32BE(moov, p + 12).toInt()
                    } else if (ver == 1 && p + 32 <= c.start + c.totalSize) {
                        createMs = macSecondsToEpochMs(readInt64BE(moov, p + 4))
                        modifyMs = macSecondsToEpochMs(readInt64BE(moov, p + 12))
                        trackId = readUInt32BE(moov, p + 20).toInt()
                    }
                }
            } else if (c.type == "mdia") {
                for (mk in listChildren(moov, c.start + c.headerSize, c.start + c.totalSize)) {
                    if (mk.type == "mdhd") {
                        val p = mk.start + mk.headerSize
                        if (p + 20 <= mk.start + mk.totalSize) {
                            val ver = moov[p].toInt() and 0xFF
                            if (ver == 0) {
                                val ts = readUInt32BE(moov, p + 12)
                                val d = readUInt32BE(moov, p + 16)
                                if (ts > 0) durMs = (d * 1000L) / ts
                            } else if (ver == 1 && p + 32 <= mk.start + mk.totalSize) {
                                val ts = readUInt32BE(moov, p + 20)
                                val d = readInt64BE(moov, p + 24)
                                if (ts > 0) durMs = (d * 1000L) / ts
                            }
                        }
                    } else if (mk.type == "hdlr") {
                        val p = mk.start + mk.headerSize
                        if (p + 12 <= mk.start + mk.totalSize) {
                            handlerType = when (String(moov, p + 8, 4, Charsets.ISO_8859_1)) {
                                "vide" -> "video"
                                "soun" -> "audio"
                                "meta" -> "metadata"
                                "sbtl", "text" -> "subtitle"
                                else -> String(moov, p + 8, 4, Charsets.ISO_8859_1)
                            }
                        }
                    }
                }
            }
        }
        return if (trackId > 0) MediaTrackInfo(trackId, handlerType, null, durMs, createMs, modifyMs) else null
    }

    private fun readQuickTimeUserDataString(buf: ByteArray, box: ChildBox): String? {
        val p = box.start + box.headerSize
        val end = box.start + box.totalSize
        if (p + 4 > end) return null
        val strLen = ((buf[p].toInt() and 0xFF) shl 8) or (buf[p + 1].toInt() and 0xFF)
        if (strLen > 0 && p + 4 + strLen <= end) {
            return String(buf, p + 4, strLen, Charsets.UTF_8).trim()
        }
        return String(buf, p, end - p, Charsets.UTF_8).trim().trimEnd('\u0000')
    }

    private fun parseMetaBox(buf: ByteArray, metaBox: ChildBox): Map<String, String> {
        val result = linkedMapOf<String, String>()
        val payloadStart = metaBox.start + metaBox.headerSize
        val end = metaBox.start + metaBox.totalSize
        if (payloadStart + 8 > end) return result

        val directChildren = listChildren(buf, payloadStart, end)
        val children = if (directChildren.any { it.type in listOf("hdlr", "keys", "ilst") }) {
            directChildren
        } else if (payloadStart + 4 < end) {
            listChildren(buf, payloadStart + 4, end)
        } else emptyList()

        val keysBox = children.firstOrNull { it.type == "keys" }
        val ilstBox = children.firstOrNull { it.type == "ilst" } ?: return result

        val keyList = mutableListOf<String>()
        if (keysBox != null) {
            val kp = keysBox.start + keysBox.headerSize
            val kend = keysBox.start + keysBox.totalSize
            if (kp + 8 <= kend) {
                val count = readUInt32BE(buf, kp + 4).toInt()
                var pos = kp + 8
                for (i in 0 until count) {
                    if (pos + 8 > kend) break
                    val kSize = readUInt32BE(buf, pos).toInt()
                    if (kSize < 8 || pos + kSize > kend) break
                    keyList.add(String(buf, pos + 8, kSize - 8, Charsets.UTF_8))
                    pos += kSize
                }
            }
        }

        for (item in listChildren(buf, ilstBox.start + ilstBox.headerSize, ilstBox.start + ilstBox.totalSize)) {
            val itemKey = if (keyList.isNotEmpty()) {
                val idx = readUInt32BE(item.type.toByteArray(Charsets.ISO_8859_1), 0).toInt()
                keyList.getOrNull(idx - 1) ?: item.type
            } else {
                when (item.type) {
                    "\u00A9day" -> "com.apple.quicktime.creationdate"
                    "\u00A9nam" -> "com.apple.quicktime.title"
                    "\u00A9ART" -> "com.apple.quicktime.author"
                    "\u00A9too" -> "com.apple.quicktime.software"
                    "desc" -> "com.apple.quicktime.description"
                    else -> item.type
                }
            }
            val dataBox = listChildren(buf, item.start + item.headerSize, item.start + item.totalSize)
                .firstOrNull { it.type == "data" } ?: continue
            val dp = dataBox.start + dataBox.headerSize + 8
            val dend = dataBox.start + dataBox.totalSize
            if (dp < dend) {
                result[itemKey] = String(buf, dp, dend - dp, Charsets.UTF_8).trim().trimEnd('\u0000')
            }
        }
        return result
    }

    private fun rebuildMoov(origMoov: ByteArray, moovHdr: Int, spec: Mp4MetadataWriteSpec): ByteArray {
        val children = listChildren(origMoov, moovHdr, origMoov.size)
        val existingMetaBox = children.firstOrNull { it.type == "meta" }
        val existingMetaMap = if (existingMetaBox != null) parseMetaBox(origMoov, existingMetaBox).toMutableMap() else linkedMapOf()

        if (spec.clearQuickTimeCreationDate) existingMetaMap.remove("com.apple.quicktime.creationdate")
        else spec.quickTimeCreationDateIso?.let { existingMetaMap["com.apple.quicktime.creationdate"] = it }

        if (spec.clearLocation) existingMetaMap.remove("com.apple.quicktime.location.ISO6709")
        else spec.setIso6709Location?.let {
            existingMetaMap["com.apple.quicktime.location.ISO6709"] = Iso6709Parser.format(it.latitude, it.longitude, it.altitude)
        }

        if (spec.clearMake) existingMetaMap.remove("com.apple.quicktime.make") else spec.make?.let { existingMetaMap["com.apple.quicktime.make"] = it }
        if (spec.clearModel) existingMetaMap.remove("com.apple.quicktime.model") else spec.model?.let { existingMetaMap["com.apple.quicktime.model"] = it }
        if (spec.clearSoftware) existingMetaMap.remove("com.apple.quicktime.software") else spec.software?.let { existingMetaMap["com.apple.quicktime.software"] = it }
        if (spec.clearTitle) existingMetaMap.remove("com.apple.quicktime.title") else spec.title?.let { existingMetaMap["com.apple.quicktime.title"] = it }
        if (spec.clearArtist) existingMetaMap.remove("com.apple.quicktime.author") else spec.artist?.let { existingMetaMap["com.apple.quicktime.author"] = it }
        if (spec.clearDescription) existingMetaMap.remove("com.apple.quicktime.description") else spec.description?.let { existingMetaMap["com.apple.quicktime.description"] = it }

        val outPayload = ByteArrayOutputStream()
        var wroteUdta = false
        var wroteMeta = false

        for (c in children) {
            when (c.type) {
                "mvhd" -> {
                    val copy = origMoov.copyOfRange(c.start, c.start + c.totalSize)
                    patchTimestamps(copy, c.headerSize, spec.mvhdCreateEpochMs, spec.mvhdModifyEpochMs)
                    outPayload.write(copy)
                }
                "trak" -> {
                    val copy = origMoov.copyOfRange(c.start, c.start + c.totalSize)
                    patchTrackTimestampsInPlace(copy, c.headerSize, spec.trackCreateEpochMs, spec.trackModifyEpochMs)
                    outPayload.write(copy)
                }
                "udta" -> {
                    wroteUdta = true
                    outPayload.write(rebuildUdta(origMoov.copyOfRange(c.start, c.start + c.totalSize), c.headerSize, spec))
                }
                "meta" -> {
                    wroteMeta = true
                    if (existingMetaMap.isNotEmpty()) outPayload.write(buildQuickTimeMetaBox(existingMetaMap))
                }
                else -> outPayload.write(origMoov, c.start, c.totalSize)
            }
        }

        if (!wroteUdta && (spec.setIso6709Location != null || spec.quickTimeCreationDateIso != null)) {
            outPayload.write(rebuildUdta(wrapBox("udta", ByteArray(0)), 8, spec))
        }
        if (!wroteMeta && existingMetaMap.isNotEmpty()) {
            outPayload.write(buildQuickTimeMetaBox(existingMetaMap))
        }
        return wrapBox("moov", outPayload.toByteArray())
    }

    private fun rebuildUdta(origUdta: ByteArray, hdrSize: Int, spec: Mp4MetadataWriteSpec): ByteArray {
        val out = ByteArrayOutputStream()
        for (c in listChildren(origUdta, hdrSize, origUdta.size)) {
            if (c.type == "\u00A9xyz" && (spec.clearLocation || spec.setIso6709Location != null)) continue
            if (c.type == "\u00A9day" && (spec.clearQuickTimeCreationDate || spec.quickTimeCreationDateIso != null)) continue
            out.write(origUdta, c.start, c.totalSize)
        }
        spec.setIso6709Location?.let { loc ->
            out.write(buildQuickTimeUserDataStringBox("\u00A9xyz", Iso6709Parser.format(loc.latitude, loc.longitude, loc.altitude)))
        }
        spec.quickTimeCreationDateIso?.let { iso ->
            out.write(buildQuickTimeUserDataStringBox("\u00A9day", iso))
        }
        return wrapBox("udta", out.toByteArray())
    }

    private fun buildQuickTimeUserDataStringBox(fourCC: String, text: String): ByteArray {
        val strBytes = text.toByteArray(Charsets.UTF_8)
        val payload = ByteArray(4 + strBytes.size)
        payload[0] = ((strBytes.size shr 8) and 0xFF).toByte()
        payload[1] = (strBytes.size and 0xFF).toByte()
        payload[2] = 0x15
        payload[3] = 0xC7.toByte()
        System.arraycopy(strBytes, 0, payload, 4, strBytes.size)
        return wrapBox(fourCC, payload)
    }

    private fun buildQuickTimeMetaBox(entries: Map<String, String>): ByteArray {
        val hdlrPayload = ByteArrayOutputStream().apply {
            write(ByteArray(4)); write(ByteArray(4))
            write("mdta".toByteArray(Charsets.US_ASCII))
            write(ByteArray(12)); write(0)
        }.toByteArray()
        val hdlrBox = wrapBox("hdlr", hdlrPayload)

        val keysList = entries.entries.toList()
        val keysPayload = ByteArrayOutputStream().apply {
            write(ByteArray(4))
            writeUInt32BE(this, keysList.size.toLong())
            for ((k, _) in keysList) {
                val kb = k.toByteArray(Charsets.UTF_8)
                writeUInt32BE(this, (8 + kb.size).toLong())
                write("mdta".toByteArray(Charsets.US_ASCII))
                write(kb)
            }
        }.toByteArray()
        val keysBox = wrapBox("keys", keysPayload)

        val ilstPayload = ByteArrayOutputStream().apply {
            keysList.forEachIndexed { index, (_, v) ->
                val vb = v.toByteArray(Charsets.UTF_8)
                val dataPayload = ByteArrayOutputStream().apply {
                    writeUInt32BE(this, 1L); writeUInt32BE(this, 0L); write(vb)
                }.toByteArray()
                val dataBox = wrapBox("data", dataPayload)
                val idxBytes = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(index + 1).array()
                writeUInt32BE(this, (8 + dataBox.size).toLong())
                write(idxBytes)
                write(dataBox)
            }
        }.toByteArray()
        val ilstBox = wrapBox("ilst", ilstPayload)

        val metaPayload = ByteArrayOutputStream().apply {
            write(ByteArray(4)); write(hdlrBox); write(keysBox); write(ilstBox)
        }.toByteArray()
        return wrapBox("meta", metaPayload)
    }

    private fun patchTimestamps(box: ByteArray, hdrSize: Int, createMs: Long?, modifyMs: Long?) {
        if (createMs == null && modifyMs == null) return
        val p = hdrSize
        if (p + 12 > box.size) return
        val ver = box[p].toInt() and 0xFF
        if (ver == 0 && p + 12 <= box.size) {
            createMs?.let { writeUInt32BE(box, p + 4, epochMsToMacSeconds(it)) }
            modifyMs?.let { writeUInt32BE(box, p + 8, epochMsToMacSeconds(it)) }
        } else if (ver == 1 && p + 20 <= box.size) {
            createMs?.let { writeInt64BE(box, p + 4, epochMsToMacSeconds(it)) }
            modifyMs?.let { writeInt64BE(box, p + 12, epochMsToMacSeconds(it)) }
        }
    }

    private fun patchTrackTimestampsInPlace(trak: ByteArray, hdrSize: Int, createMs: Long?, modifyMs: Long?) {
        if (createMs == null && modifyMs == null) return
        for (c in listChildren(trak, hdrSize, trak.size)) {
            if (c.type == "tkhd") {
                val slice = trak.copyOfRange(c.start, c.start + c.totalSize)
                patchTimestamps(slice, c.headerSize, createMs, modifyMs)
                System.arraycopy(slice, 0, trak, c.start, slice.size)
            } else if (c.type == "mdia") {
                for (mk in listChildren(trak, c.start + c.headerSize, c.start + c.totalSize)) {
                    if (mk.type == "mdhd") {
                        val slice = trak.copyOfRange(mk.start, mk.start + mk.totalSize)
                        patchTimestamps(slice, mk.headerSize, createMs, modifyMs)
                        System.arraycopy(slice, 0, trak, mk.start, slice.size)
                    }
                }
            }
        }
    }

    private data class OffsetPatchResult(val moovBytes: ByteArray, val stcoCount: Int, val co64UpgradedCount: Int)

    private fun patchChunkOffsetsInMoov(moov: ByteArray, delta: Long): OffsetPatchResult {
        var stcoCount = 0
        var co64Upgraded = 0
        val containerTypes = setOf("moov", "trak", "mdia", "minf", "stbl", "edts", "dinf")

        fun rewriteContainer(boxBytes: ByteArray, type: String, hdrSize: Int): ByteArray {
            if (type == "stco") {
                val p = hdrSize
                if (p + 8 > boxBytes.size) return boxBytes
                val entryCount = readUInt32BE(boxBytes, p + 4).toInt()
                val newOffsets = LongArray(entryCount)
                var needsCo64 = false
                for (i in 0 until entryCount) {
                    val off = readUInt32BE(boxBytes, p + 8 + i * 4) + delta
                    newOffsets[i] = off
                    if (off > 0xFFFFFFFFL) needsCo64 = true
                }
                stcoCount++
                return if (needsCo64) {
                    co64Upgraded++
                    val payload = ByteArrayOutputStream().apply {
                        write(boxBytes, p, 4)
                        writeUInt32BE(this, entryCount.toLong())
                        newOffsets.forEach { writeInt64BE(this, it) }
                    }.toByteArray()
                    wrapBox("co64", payload)
                } else {
                    val copy = boxBytes.copyOf()
                    for (i in 0 until entryCount) writeUInt32BE(copy, p + 8 + i * 4, newOffsets[i])
                    copy
                }
            }
            if (type == "co64") {
                val p = hdrSize
                if (p + 8 > boxBytes.size) return boxBytes
                val entryCount = readUInt32BE(boxBytes, p + 4).toInt()
                val copy = boxBytes.copyOf()
                for (i in 0 until entryCount) {
                    val off = readInt64BE(copy, p + 8 + i * 8) + delta
                    writeInt64BE(copy, p + 8 + i * 8, off)
                }
                stcoCount++
                return copy
            }
            if (type !in containerTypes) return boxBytes
            val out = ByteArrayOutputStream()
            for (k in listChildren(boxBytes, hdrSize, boxBytes.size)) {
                out.write(rewriteContainer(boxBytes.copyOfRange(k.start, k.start + k.totalSize), k.type, k.headerSize))
            }
            return wrapBox(type, out.toByteArray())
        }

        val moovHdr = if (readUInt32BE(moov, 0) == 1L) 16 else 8
        return OffsetPatchResult(rewriteContainer(moov, "moov", moovHdr), stcoCount, co64Upgraded)
    }

    private fun wrapBox(type: String, payload: ByteArray): ByteArray {
        val total = 8 + payload.size
        val out = ByteArray(total)
        writeUInt32BE(out, 0, total.toLong())
        val tBytes = type.toByteArray(Charsets.ISO_8859_1)
        System.arraycopy(tBytes, 0, out, 4, minOf(4, tBytes.size))
        System.arraycopy(payload, 0, out, 8, payload.size)
        return out
    }

    private fun readUInt32BE(b: ByteArray, o: Int): Long =
        ((b[o].toLong() and 0xFF) shl 24) or ((b[o + 1].toLong() and 0xFF) shl 16) or
            ((b[o + 2].toLong() and 0xFF) shl 8) or (b[o + 3].toLong() and 0xFF)

    private fun readInt64BE(b: ByteArray, o: Int): Long =
        (readUInt32BE(b, o) shl 32) or readUInt32BE(b, o + 4)

    private fun writeUInt32BE(b: ByteArray, o: Int, v: Long) {
        b[o] = ((v ushr 24) and 0xFF).toByte()
        b[o + 1] = ((v ushr 16) and 0xFF).toByte()
        b[o + 2] = ((v ushr 8) and 0xFF).toByte()
        b[o + 3] = (v and 0xFF).toByte()
    }

    private fun writeInt64BE(b: ByteArray, o: Int, v: Long) {
        writeUInt32BE(b, o, v ushr 32)
        writeUInt32BE(b, o + 4, v and 0xFFFFFFFFL)
    }

    private fun writeUInt32BE(out: ByteArrayOutputStream, v: Long) {
        out.write(((v ushr 24) and 0xFF).toInt())
        out.write(((v ushr 16) and 0xFF).toInt())
        out.write(((v ushr 8) and 0xFF).toInt())
        out.write((v and 0xFF).toInt())
    }

    private fun writeInt64BE(out: ByteArrayOutputStream, v: Long) {
        writeUInt32BE(out, v ushr 32)
        writeUInt32BE(out, v and 0xFFFFFFFFL)
    }
}
