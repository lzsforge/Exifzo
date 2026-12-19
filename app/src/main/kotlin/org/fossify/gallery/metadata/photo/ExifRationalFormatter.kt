package org.fossify.gallery.metadata.photo

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

object ExifRationalFormatter {

    fun formatShutterSpeed(seconds: Double): String {
        if (seconds <= 0.0) return "—"
        return if (seconds < 0.5) {
            "1/${(1.0 / seconds).roundToLong().coerceAtLeast(1L)} s"
        } else {
            val rounded = (seconds * 10.0).roundToLong() / 10.0
            if (abs(rounded - rounded.toLong()) < 1e-6) "${rounded.toLong()} s"
            else String.format(Locale.US, "%.1f s", rounded)
        }
    }

    fun parseShutterSpeed(input: String): Double? {
        val cleaned = input.trim().lowercase(Locale.ROOT).removeSuffix("sec").removeSuffix("s").trim()
        if (cleaned.isEmpty()) return null
        if (cleaned.contains("/")) {
            val parts = cleaned.split("/")
            if (parts.size == 2) {
                val n = parts[0].trim().toDoubleOrNull() ?: return null
                val d = parts[1].trim().toDoubleOrNull() ?: return null
                if (d == 0.0 || n <= 0.0) return null
                return n / d
            }
            return null
        }
        return cleaned.toDoubleOrNull()?.takeIf { it > 0.0 }
    }

    fun formatAperture(fNumber: Double): String {
        if (fNumber <= 0.0) return "—"
        return if (abs(fNumber - fNumber.toLong()) < 0.05) "f/${fNumber.toLong()}" else String.format(Locale.US, "f/%.1f", fNumber)
    }

    fun parseAperture(input: String): Double? =
        input.trim().lowercase(Locale.ROOT).removePrefix("f/").removePrefix("f").trim().toDoubleOrNull()?.takeIf { it > 0.0 }

    fun formatFocalLength(mm: Double): String {
        if (mm <= 0.0) return "—"
        return if (abs(mm - mm.toLong()) < 0.05) "${mm.toLong()} mm" else String.format(Locale.US, "%.1f mm", mm)
    }

    fun parseFocalLength(input: String): Double? =
        input.trim().lowercase(Locale.ROOT).removeSuffix("mm").trim().toDoubleOrNull()?.takeIf { it > 0.0 }

    fun formatEvBias(ev: Double): String = String.format(Locale.US, "%s%.1f EV", if (ev > 0) "+" else "", ev)

    fun parseEvBias(input: String): Double? =
        input.trim().lowercase(Locale.ROOT).removeSuffix("ev").trim().toDoubleOrNull()

    fun toExifRational(value: Double, scale: Long = 1000L): String {
        val num = (value * scale).roundToLong()
        val g = gcd(abs(num), scale)
        return "${num / g}/${scale / g}"
    }

    fun toExifSignedRational(value: Double, scale: Long = 100L): String {
        val num = (value * scale).roundToLong()
        val g = gcd(abs(num), scale)
        return "${num / g}/${scale / g}"
    }

    fun parseExifRational(raw: String?): Double? {
        if (raw.isNullOrBlank()) return null
        val t = raw.trim()
        if (t.contains("/")) {
            val parts = t.split("/")
            if (parts.size == 2) {
                val n = parts[0].trim().toDoubleOrNull() ?: return null
                val d = parts[1].trim().toDoubleOrNull() ?: return null
                if (d == 0.0) return null
                return n / d
            }
        }
        return t.toDoubleOrNull()
    }

    private fun gcd(a: Long, b: Long): Long {
        var x = a; var y = b
        while (y != 0L) { val tmp = x % y; x = y; y = tmp }
        return x.coerceAtLeast(1L)
    }
}
