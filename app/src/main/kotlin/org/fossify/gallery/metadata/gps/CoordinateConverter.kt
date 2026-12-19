package org.fossify.gallery.metadata.gps

import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

enum class CoordinateSystem(val labelZh: String) {
    WGS84("WGS-84 (国际标准/GPS/EXIF)"),
    GCJ02("GCJ-02 (高德/腾讯/火星坐标)"),
    BD09("BD-09 (百度地图坐标)")
}

data class GeoPoint(
    val latitude: Double,
    val longitude: Double,
    val altitude: Double? = null,
    val sourceNote: String = ""
)

/**
 * Pure-Kotlin coordinate converter & clipboard/map-URL parser:
 * - High-precision WGS-84 <-> GCJ-02 <-> BD-09 conversion (with iterative inverse achieving < 0.5m round-trip error).
 * - Automatic outside-China bounding check (coordinates outside China pass through unchanged).
 * - DMS <-> Decimal formatting, Haversine distance (meters).
 * - Parses Amap (`amap.com`/`uri.amap.com`), Baidu (`map.baidu.com`), Tencent (`apis.map.qq.com`),
 *   Google Maps (`google.com/maps/@lat,lon`), OpenStreetMap (`#map=z/lat/lon`), `geo:lat,lon`,
 *   plain `lat, lon`, and DMS strings, auto-converting GCJ-02/BD-09 to EXIF-standard WGS-84.
 */
object CoordinateConverter {

    private const val A = 6378245.0
    private const val EE = 0.00669342162296594323
    private const val X_PI = PI * 3000.0 / 180.0

    fun isOutOfChina(lat: Double, lon: Double): Boolean {
        return lon < 72.004 || lon > 137.8347 || lat < 0.8293 || lat > 55.8271
    }

    fun wgs84ToGcj02(lat: Double, lon: Double): Pair<Double, Double> {
        if (isOutOfChina(lat, lon)) return lat to lon
        val (dLat, dLon) = deltaGcj(lat, lon)
        return (lat + dLat) to (lon + dLon)
    }

    /** Iterative inverse GCJ-02 -> WGS-84 (< 0.1m error in 6 iterations). */
    fun gcj02ToWgs84(gcjLat: Double, gcjLon: Double): Pair<Double, Double> {
        if (isOutOfChina(gcjLat, gcjLon)) return gcjLat to gcjLon
        var wLat = gcjLat
        var wLon = gcjLon
        repeat(6) {
            val (gLat, gLon) = wgs84ToGcj02(wLat, wLon)
            wLat -= (gLat - gcjLat)
            wLon -= (gLon - gcjLon)
        }
        return wLat to wLon
    }

    fun gcj02ToBd09(gcjLat: Double, gcjLon: Double): Pair<Double, Double> {
        val z = sqrt(gcjLon * gcjLon + gcjLat * gcjLat) + 0.00002 * sin(gcjLat * X_PI)
        val theta = atan2(gcjLat, gcjLon) + 0.000003 * cos(gcjLon * X_PI)
        val bdLon = z * cos(theta) + 0.0065
        val bdLat = z * sin(theta) + 0.006
        return bdLat to bdLon
    }

    fun bd09ToGcj02(bdLat: Double, bdLon: Double): Pair<Double, Double> {
        val x = bdLon - 0.0065
        val y = bdLat - 0.006
        val z = sqrt(x * x + y * y) - 0.00002 * sin(y * X_PI)
        val theta = atan2(y, x) - 0.000003 * cos(x * X_PI)
        val gcjLon = z * cos(theta)
        val gcjLat = z * sin(theta)
        return gcjLat to gcjLon
    }

    fun wgs84ToBd09(lat: Double, lon: Double): Pair<Double, Double> {
        val (gLat, gLon) = wgs84ToGcj02(lat, lon)
        return gcj02ToBd09(gLat, gLon)
    }

    fun bd09ToWgs84(bdLat: Double, bdLon: Double): Pair<Double, Double> {
        val (gLat, gLon) = bd09ToGcj02(bdLat, bdLon)
        return gcj02ToWgs84(gLat, gLon)
    }

    fun toWgs84(lat: Double, lon: Double, from: CoordinateSystem): Pair<Double, Double> = when (from) {
        CoordinateSystem.WGS84 -> lat to lon
        CoordinateSystem.GCJ02 -> gcj02ToWgs84(lat, lon)
        CoordinateSystem.BD09 -> bd09ToWgs84(lat, lon)
    }

    fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
            sin(dLon / 2) * sin(dLon / 2)
        val c = 2 * atan2(sqrt(a), sqrt((1.0 - a).coerceAtLeast(0.0)))
        return r * c
    }

    fun formatDecimal(lat: Double, lon: Double): String =
        String.format(Locale.US, "%.6f, %.6f", lat, lon)

    fun formatDms(lat: Double, lon: Double): String {
        fun single(v: Double, pos: Char, neg: Char): String {
            val hemi = if (v >= 0) pos else neg
            val a = abs(v)
            val d = floor(a).toInt()
            val mFull = (a - d) * 60.0
            val m = floor(mFull).toInt()
            val s = (mFull - m) * 60.0
            return String.format(Locale.US, "%d°%02d'%05.2f\"%c", d, m, s, hemi)
        }
        return "${single(lat, 'N', 'S')} ${single(lon, 'E', 'W')}"
    }

    /** Parses clipboard coordinates or popular Chinese/international map links and normalizes to WGS-84. */
    fun parseClipboardOrUrlToWgs84(raw: String): GeoPoint? {
        val text = raw.trim()
        if (text.isEmpty()) return null

        // 1. Amap (高德: position=lon,lat or location=lon,lat in GCJ-02)
        if (text.contains("amap.com", ignoreCase = true) || text.contains("gaode.com", ignoreCase = true)) {
            Regex("""(?:position|location|marker)=([+-]?\d+\.\d+),([+-]?\d+\.\d+)""").find(text)?.let { m ->
                val lon = m.groupValues[1].toDoubleOrNull()
                val lat = m.groupValues[2].toDoubleOrNull()
                if (lat != null && lon != null && isValid(lat, lon)) {
                    val (wLat, wLon) = gcj02ToWgs84(lat, lon)
                    return GeoPoint(wLat, wLon, sourceNote = "高德地图链接 (GCJ-02 → WGS-84)")
                }
            }
        }

        // 2. Baidu Maps (location=lat,lon or coord=lat,lon in BD-09)
        if (text.contains("baidu.com", ignoreCase = true)) {
            Regex("""(?:location|coord|center)=([+-]?\d+\.\d+),([+-]?\d+\.\d+)""").find(text)?.let { m ->
                val a = m.groupValues[1].toDoubleOrNull()
                val b = m.groupValues[2].toDoubleOrNull()
                if (a != null && b != null) {
                    val (lat, lon) = if (abs(a) <= 90.0) a to b else b to a
                    if (isValid(lat, lon)) {
                        val (wLat, wLon) = bd09ToWgs84(lat, lon)
                        return GeoPoint(wLat, wLon, sourceNote = "百度地图链接 (BD-09 → WGS-84)")
                    }
                }
            }
        }

        // 3. Tencent Maps (marker=coord:lat,lon in GCJ-02)
        if (text.contains("map.qq.com", ignoreCase = true)) {
            Regex("""coord:([+-]?\d+\.\d+),([+-]?\d+\.\d+)""").find(text)?.let { m ->
                val lat = m.groupValues[1].toDoubleOrNull()
                val lon = m.groupValues[2].toDoubleOrNull()
                if (lat != null && lon != null && isValid(lat, lon)) {
                    val (wLat, wLon) = gcj02ToWgs84(lat, lon)
                    return GeoPoint(wLat, wLon, sourceNote = "腾讯地图链接 (GCJ-02 → WGS-84)")
                }
            }
        }

        // 4. Google Maps (@lat,lon or q=lat,lon in WGS-84)
        if (text.contains("google.", ignoreCase = true) && text.contains("maps", ignoreCase = true)) {
            Regex("""(?:@|q=|ll=)([+-]?\d+\.\d+),([+-]?\d+\.\d+)""").find(text)?.let { m ->
                val lat = m.groupValues[1].toDoubleOrNull()
                val lon = m.groupValues[2].toDoubleOrNull()
                if (lat != null && lon != null && isValid(lat, lon)) {
                    return GeoPoint(lat, lon, sourceNote = "Google Maps 链接 (WGS-84)")
                }
            }
        }

        // 5. OpenStreetMap (#map=zoom/lat/lon)
        if (text.contains("openstreetmap.org", ignoreCase = true)) {
            Regex("""#map=\d+/([+-]?\d+\.\d+)/([+-]?\d+\.\d+)""").find(text)?.let { m ->
                val lat = m.groupValues[1].toDoubleOrNull()
                val lon = m.groupValues[2].toDoubleOrNull()
                if (lat != null && lon != null && isValid(lat, lon)) {
                    return GeoPoint(lat, lon, sourceNote = "OpenStreetMap 链接 (WGS-84)")
                }
            }
        }

        // 6. geo: URI (geo:lat,lon[,alt])
        Regex("""(?i)geo:([+-]?\d+(?:\.\d+)?),([+-]?\d+(?:\.\d+)?)(?:,([+-]?\d+(?:\.\d+)?))?""").find(text)?.let { m ->
            val lat = m.groupValues[1].toDoubleOrNull()
            val lon = m.groupValues[2].toDoubleOrNull()
            val alt = m.groupValues[3].takeIf { it.isNotBlank() }?.toDoubleOrNull()
            if (lat != null && lon != null && isValid(lat, lon)) {
                return GeoPoint(lat, lon, alt, sourceNote = "geo: URI (WGS-84)")
            }
        }

        // 7. DMS format: 39°54'15.12"N 116°24'26.64"E
        val dmsRegex = Regex("""(\d+)[°度]\s*(\d+)['′分]\s*(\d+(?:\.\d+)?)["″秒]?\s*([NSns])\s*[,，\s]+\s*(\d+)[°度]\s*(\d+)['′分]\s*(\d+(?:\.\d+)?)["″秒]?\s*([EWew])""")
        dmsRegex.find(text)?.let { m ->
            val latAbs = m.groupValues[1].toDouble() + m.groupValues[2].toDouble() / 60.0 + m.groupValues[3].toDouble() / 3600.0
            val lat = if (m.groupValues[4].equals("S", true)) -latAbs else latAbs
            val lonAbs = m.groupValues[5].toDouble() + m.groupValues[6].toDouble() / 60.0 + m.groupValues[7].toDouble() / 3600.0
            val lon = if (m.groupValues[8].equals("W", true)) -lonAbs else lonAbs
            if (isValid(lat, lon)) {
                return GeoPoint(lat, lon, sourceNote = "度分秒 DMS 坐标 (WGS-84)")
            }
        }

        // 8. Plain decimal pair: lat, lon
        Regex("""([+-]?\d{1,3}\.\d+)\s*[,，\s/]+\s*([+-]?\d{1,3}\.\d+)""").find(text)?.let { m ->
            val lat = m.groupValues[1].toDoubleOrNull()
            val lon = m.groupValues[2].toDoubleOrNull()
            if (lat != null && lon != null && isValid(lat, lon)) {
                return GeoPoint(lat, lon, sourceNote = "十进制度坐标 (WGS-84)")
            }
        }

        return null
    }

    private fun isValid(lat: Double, lon: Double): Boolean = lat in -90.0..90.0 && lon in -180.0..180.0

    private fun deltaGcj(lat: Double, lon: Double): Pair<Double, Double> {
        var dLat = transformLat(lon - 105.0, lat - 35.0)
        var dLon = transformLon(lon - 105.0, lat - 35.0)
        val radLat = lat / 180.0 * PI
        var magic = sin(radLat)
        magic = 1.0 - EE * magic * magic
        val sqrtMagic = sqrt(magic)
        dLat = (dLat * 180.0) / ((A * (1.0 - EE)) / (magic * sqrtMagic) * PI)
        dLon = (dLon * 180.0) / (A / sqrtMagic * cos(radLat) * PI)
        return dLat to dLon
    }

    private fun transformLat(x: Double, y: Double): Double {
        var ret = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * sqrt(abs(x))
        ret += (20.0 * sin(6.0 * x * PI) + 20.0 * sin(2.0 * x * PI)) * 2.0 / 3.0
        ret += (20.0 * sin(y * PI) + 40.0 * sin(y / 3.0 * PI)) * 2.0 / 3.0
        ret += (160.0 * sin(y / 12.0 * PI) + 320.0 * sin(y * PI / 30.0)) * 2.0 / 3.0
        return ret
    }

    private fun transformLon(x: Double, y: Double): Double {
        var ret = 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * sqrt(abs(x))
        ret += (20.0 * sin(6.0 * x * PI) + 20.0 * sin(2.0 * x * PI)) * 2.0 / 3.0
        ret += (20.0 * sin(x * PI) + 40.0 * sin(x / 3.0 * PI)) * 2.0 / 3.0
        ret += (150.0 * sin(x / 12.0 * PI) + 300.0 * sin(x / 30.0 * PI)) * 2.0 / 3.0
        return ret
    }
}
