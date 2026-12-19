package org.fossify.gallery.metadata

import org.fossify.gallery.metadata.database.FavoriteLocationEntity
import org.fossify.gallery.metadata.gps.CoordinateConverter
import org.fossify.gallery.metadata.gps.LocationClusterer
import org.fossify.gallery.metadata.gps.LocationExportImport
import org.fossify.gallery.metadata.video.Iso6709Parser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GpsAndConverterTest {

    @Test
    fun wgs84Gcj02Bd09RoundTripUnderOneMeterAndOutsideChinaPassthrough() {
        // Beijing Tiananmen (inside China)
        val lat = 39.908722
        val lon = 116.397499

        val (gLat, gLon) = CoordinateConverter.wgs84ToGcj02(lat, lon)
        val (wLat1, wLon1) = CoordinateConverter.gcj02ToWgs84(gLat, gLon)
        val gcjErr = CoordinateConverter.distanceMeters(lat, lon, wLat1, wLon1)
        assertTrue("GCJ-02 round-trip error should be < 1m, was $gcjErr", gcjErr < 1.0)

        val (bLat, bLon) = CoordinateConverter.wgs84ToBd09(lat, lon)
        val (wLat2, wLon2) = CoordinateConverter.bd09ToWgs84(bLat, bLon)
        val bdErr = CoordinateConverter.distanceMeters(lat, lon, wLat2, wLon2)
        assertTrue("BD-09 round-trip error should be < 2m, was $bdErr", bdErr < 2.0)

        // Outside China (New York) passes through unchanged
        val nyLat = 40.7128
        val nyLon = -74.0060
        assertEquals(nyLat to nyLon, CoordinateConverter.wgs84ToGcj02(nyLat, nyLon))
        assertEquals(nyLat to nyLon, CoordinateConverter.gcj02ToWgs84(nyLat, nyLon))
    }

    @Test
    fun dmsFormattingAndClipboardUrlParsers() {
        val dms = CoordinateConverter.formatDms(39.9042, 116.4074)
        assertTrue(dms.contains("N") && dms.contains("E"))
        val parsedDms = CoordinateConverter.parseClipboardOrUrlToWgs84(dms)
        assertNotNull(parsedDms)
        assertTrue(CoordinateConverter.distanceMeters(39.9042, 116.4074, parsedDms!!.latitude, parsedDms.longitude) < 2.0)

        // Amap (GCJ-02 lon,lat)
        val amap = CoordinateConverter.parseClipboardOrUrlToWgs84("https://uri.amap.com/marker?position=116.4039,39.9151&name=Test")
        assertNotNull(amap)
        assertTrue(amap!!.sourceNote.contains("高德"))

        // Baidu (BD-09)
        val baidu = CoordinateConverter.parseClipboardOrUrlToWgs84("https://api.map.baidu.com/marker?location=39.9151,116.4039")
        assertNotNull(baidu)
        assertTrue(baidu!!.sourceNote.contains("百度"))

        // Tencent (GCJ-02)
        val qq = CoordinateConverter.parseClipboardOrUrlToWgs84("https://apis.map.qq.com/uri/v1/marker?marker=coord:39.9087,116.3975")
        assertNotNull(qq)
        assertTrue(qq!!.sourceNote.contains("腾讯"))

        // Google Maps (WGS-84)
        val google = CoordinateConverter.parseClipboardOrUrlToWgs84("https://www.google.com/maps/@35.658581,139.745433,17z")
        assertNotNull(google)
        assertEquals(35.658581, google!!.latitude, 1e-6)
        assertEquals(139.745433, google.longitude, 1e-6)

        // OpenStreetMap
        val osm = CoordinateConverter.parseClipboardOrUrlToWgs84("https://www.openstreetmap.org/#map=16/48.8584/2.2945")
        assertNotNull(osm)
        assertEquals(48.8584, osm!!.latitude, 1e-4)

        // geo: URI with altitude
        val geo = CoordinateConverter.parseClipboardOrUrlToWgs84("geo:30.2590,120.1489,18.5")
        assertNotNull(geo)
        assertEquals(18.5, geo!!.altitude!!, 1e-3)
    }

    @Test
    fun iso6709FormatAndParseRoundTrip() {
        val formatted = Iso6709Parser.format(31.2304, 121.4737, 12.5)
        assertTrue(formatted.endsWith("/"))
        val parsed = Iso6709Parser.parse(formatted)
        assertNotNull(parsed)
        assertEquals(31.2304, parsed!!.latitude, 1e-4)
        assertEquals(121.4737, parsed.longitude, 1e-4)
        assertEquals(12.5, parsed.altitude!!, 1e-2)
    }

    @Test
    fun locationExportImportAndClustering() {
        val list = listOf(
            FavoriteLocationEntity(name = "西湖断桥", groupName = "杭州", latitude = 30.2591, longitude = 120.1512, altitude = 15.0, note = "日落机位"),
            FavoriteLocationEntity(name = "外滩", groupName = "上海", latitude = 31.2400, longitude = 121.4900, note = "夜景")
        )

        val fromJson = LocationExportImport.importFromJson(LocationExportImport.exportToJson(list))
        assertEquals(2, fromJson.size)
        assertEquals("西湖断桥", fromJson[0].name)

        val fromCsv = LocationExportImport.importFromCsv(LocationExportImport.exportToCsv(list))
        assertEquals(2, fromCsv.size)
        assertEquals(31.2400, fromCsv[1].latitude, 1e-5)

        val fromGpx = LocationExportImport.importFromGpx(LocationExportImport.exportToGpx(list))
        assertEquals(2, fromGpx.size)
        assertEquals("外滩", fromGpx[1].name)

        // Clustering & favorite match
        val matched = LocationClusterer.findMatchingFavorite(30.2592, 120.1512, list)
        assertEquals("西湖断桥", matched?.name)

        val clusters = LocationClusterer.clusterPoints(
            listOf(30.2591 to 120.1512, 30.2592 to 120.1513, 31.2400 to 121.4900),
            radiusMeters = 200.0
        )
        assertEquals(2, clusters.size)
        assertEquals(2, clusters[0].count)
    }
}
