package org.fossify.gallery.metadata.video

import java.util.Locale
import kotlin.math.abs

data class Iso6709Location(val latitude: Double, val longitude: Double, val altitude: Double? = null)

object Iso6709Parser {
    private val ISO_REGEX = Regex("""^\s*([+-]\d+(?:\.\d+)?)([+-]\d+(?:\.\d+)?)([+-]\d+(?:\.\d+)?)?\s*/?\s*$""")

    fun parse(raw: String?): Iso6709Location? {
        if (raw.isNullOrBlank()) return null
        val m = ISO_REGEX.matchEntire(raw.trim().trimEnd('\u0000')) ?: return null
        val lat = m.groupValues[1].toDoubleOrNull() ?: return null
        val lon = m.groupValues[2].toDoubleOrNull() ?: return null
        val alt = m.groupValues[3].takeIf { it.isNotBlank() }?.toDoubleOrNull()
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        return Iso6709Location(lat, lon, alt)
    }

    fun format(latitude: Double, longitude: Double, altitude: Double? = null): String {
        val latStr = String.format(Locale.US, "%s%07.4f", if (latitude >= 0) "+" else "-", abs(latitude))
        val lonStr = String.format(Locale.US, "%s%08.4f", if (longitude >= 0) "+" else "-", abs(longitude))
        return if (altitude != null) {
            val altStr = String.format(Locale.US, "%s%06.2f", if (altitude >= 0) "+" else "-", abs(altitude))
            "$latStr$lonStr$altStr/"
        } else "$latStr$lonStr/"
    }
}
