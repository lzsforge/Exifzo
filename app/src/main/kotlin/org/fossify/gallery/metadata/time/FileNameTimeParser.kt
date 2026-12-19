package org.fossify.gallery.metadata.time

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset

data class ParsedFileNameTime(
    val epochMs: Long,
    val matchedPatternName: String,
    val matchedText: String,
    val isDateOnly: Boolean,
    val isUtc: Boolean = false
)

object FileNameTimeParser {

    private val PXL_UTC_REGEX = Regex("""(?i)\bPXL_(\d{4})(\d{2})(\d{2})_(\d{2})(\d{2})(\d{2})(\d{3})?""")
    private val FULL_14_REGEX = Regex("""(?<!\d)((?:19|20)\d{2})[-_.]?(\d{2})[-_.]?(\d{2})[-_ T.](\d{2})[-_.:]?(\d{2})[-_.:]?(\d{2})(?!\d)""")
    private val COMPACT_14_REGEX = Regex("""(?<!\d)((?:19|20)\d{2})(\d{2})(\d{2})(\d{2})(\d{2})(\d{2})(?!\d)""")
    private val UNIX_MS_REGEX = Regex("""(?<!\d)(1[3-9]\d{11})(?!\d)""")
    private val UNIX_SEC_REGEX = Regex("""(?<!\d)(1[3-9]\d{8})(?!\d)""")
    private val DATE_ONLY_REGEX = Regex("""(?<!\d)((?:19|20)\d{2})[-_.]?(\d{2})[-_.]?(\d{2})(?!\d)""")

    fun parse(
        fileName: String,
        defaultOffsetSeconds: Int = TimeSyncEngine.defaultLocalOffsetSeconds(),
        customRegex: String? = null
    ): ParsedFileNameTime? {
        val base = fileName.substringBeforeLast('.')

        if (!customRegex.isNullOrBlank()) {
            try {
                Regex(customRegex).find(base)?.let { m ->
                    if (m.groupValues.size >= 7) {
                        val ms = buildEpoch(
                            m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt(),
                            m.groupValues[4].toInt(), m.groupValues[5].toInt(), m.groupValues[6].toInt(),
                            0, defaultOffsetSeconds
                        )
                        if (ms != null) return ParsedFileNameTime(ms, "自定义正则", m.value, isDateOnly = false)
                    }
                }
            } catch (_: Exception) {}
        }

        PXL_UTC_REGEX.find(base)?.let { m ->
            val milli = m.groupValues[7].takeIf { it.isNotEmpty() }?.toIntOrNull() ?: 0
            val ms = buildEpoch(
                m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt(),
                m.groupValues[4].toInt(), m.groupValues[5].toInt(), m.groupValues[6].toInt(),
                milli, 0
            )
            if (ms != null) return ParsedFileNameTime(ms, "Pixel UTC 文件名 (PXL_)", m.value, isDateOnly = false, isUtc = true)
        }

        FULL_14_REGEX.find(base)?.let { m ->
            val ms = buildEpoch(
                m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt(),
                m.groupValues[4].toInt(), m.groupValues[5].toInt(), m.groupValues[6].toInt(),
                0, defaultOffsetSeconds
            )
            if (ms != null) return ParsedFileNameTime(ms, "标准日期时间文件名", m.value, isDateOnly = false)
        }

        COMPACT_14_REGEX.find(base)?.let { m ->
            val ms = buildEpoch(
                m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt(),
                m.groupValues[4].toInt(), m.groupValues[5].toInt(), m.groupValues[6].toInt(),
                0, defaultOffsetSeconds
            )
            if (ms != null) return ParsedFileNameTime(ms, "14 位紧凑时间戳", m.value, isDateOnly = false)
        }

        UNIX_MS_REGEX.find(base)?.let { m ->
            val ms = m.groupValues[1].toLongOrNull()
            if (ms != null && ms in 946_684_800_000L..4_102_444_800_000L) {
                return ParsedFileNameTime(ms, "13 位毫秒时间戳 (微信/导出)", m.value, isDateOnly = false, isUtc = true)
            }
        }

        UNIX_SEC_REGEX.find(base)?.let { m ->
            val sec = m.groupValues[1].toLongOrNull()
            if (sec != null && sec in 946_684_800L..4_102_444_800L) {
                return ParsedFileNameTime(sec * 1000L, "10 位秒级时间戳", m.value, isDateOnly = false, isUtc = true)
            }
        }

        DATE_ONLY_REGEX.find(base)?.let { m ->
            val ms = try {
                LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
                    .atTime(12, 0, 0).toInstant(ZoneOffset.ofTotalSeconds(defaultOffsetSeconds)).toEpochMilli()
            } catch (_: Exception) { null }
            if (ms != null) return ParsedFileNameTime(ms, "仅日期文件名（如 WhatsApp）", m.value, isDateOnly = true)
        }

        return null
    }

    private fun buildEpoch(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int, millis: Int, offsetSeconds: Int): Long? {
        if (year !in 1971..2100 || month !in 1..12 || day !in 1..31 || hour !in 0..23 || minute !in 0..59 || second !in 0..59) return null
        return try {
            LocalDateTime.of(year, month, day, hour, minute, second, millis * 1_000_000)
                .toInstant(ZoneOffset.ofTotalSeconds(offsetSeconds)).toEpochMilli()
        } catch (_: Exception) { null }
    }
}
