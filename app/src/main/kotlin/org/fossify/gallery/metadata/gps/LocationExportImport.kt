package org.fossify.gallery.metadata.gps

import org.fossify.gallery.metadata.database.FavoriteLocationEntity
import org.json.JSONArray
import org.json.JSONObject

object LocationExportImport {

    fun exportToJson(locations: List<FavoriteLocationEntity>): String {
        val arr = JSONArray()
        locations.forEach { loc ->
            arr.put(JSONObject().apply {
                put("name", loc.name)
                put("alias", loc.alias)
                put("groupName", loc.groupName)
                put("latitude", loc.latitude)
                put("longitude", loc.longitude)
                loc.altitude?.let { put("altitude", it) }
                put("address", loc.address)
                put("note", loc.note)
                put("matchRadiusMeters", loc.matchRadiusMeters)
                put("isPinned", loc.isPinned)
            })
        }
        return arr.toString(2)
    }

    fun importFromJson(json: String): List<FavoriteLocationEntity> {
        val arr = JSONArray(json)
        val out = mutableListOf<FavoriteLocationEntity>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val lat = o.optDouble("latitude", Double.NaN)
            val lon = o.optDouble("longitude", Double.NaN)
            if (lat.isNaN() || lon.isNaN()) continue
            out.add(
                FavoriteLocationEntity(
                    name = o.optString("name", "未命名地点"),
                    alias = o.optString("alias", ""),
                    groupName = o.optString("groupName", "常用"),
                    latitude = lat,
                    longitude = lon,
                    altitude = if (o.has("altitude") && !o.isNull("altitude")) o.optDouble("altitude") else null,
                    address = o.optString("address", ""),
                    note = o.optString("note", ""),
                    matchRadiusMeters = o.optInt("matchRadiusMeters", 50),
                    isPinned = o.optBoolean("isPinned", false)
                )
            )
        }
        return out
    }

    fun exportToCsv(locations: List<FavoriteLocationEntity>): String {
        val sb = StringBuilder("name,groupName,latitude,longitude,altitude,address,note\n")
        fun esc(s: String): String = "\"${s.replace("\"", "\"\"")}\""
        locations.forEach { loc ->
            sb.append("${esc(loc.name)},${esc(loc.groupName)},${loc.latitude},${loc.longitude},${loc.altitude ?: ""},${esc(loc.address)},${esc(loc.note)}\n")
        }
        return sb.toString()
    }

    fun importFromCsv(csv: String): List<FavoriteLocationEntity> {
        val lines = csv.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.size <= 1) return emptyList()
        val out = mutableListOf<FavoriteLocationEntity>()
        for (line in lines.drop(1)) {
            val cols = parseCsvLine(line)
            if (cols.size < 4) continue
            val lat = cols[2].toDoubleOrNull() ?: continue
            val lon = cols[3].toDoubleOrNull() ?: continue
            out.add(
                FavoriteLocationEntity(
                    name = cols[0].ifBlank { "导入地点" },
                    groupName = cols.getOrElse(1) { "常用" }.ifBlank { "常用" },
                    latitude = lat,
                    longitude = lon,
                    altitude = cols.getOrNull(4)?.toDoubleOrNull(),
                    address = cols.getOrElse(5) { "" },
                    note = cols.getOrElse(6) { "" }
                )
            )
        }
        return out
    }

    fun exportToGpx(locations: List<FavoriteLocationEntity>): String {
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        sb.append("<gpx version=\"1.1\" creator=\"MetaGallery\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
        locations.forEach { loc ->
            sb.append("  <wpt lat=\"${loc.latitude}\" lon=\"${loc.longitude}\">\n")
            loc.altitude?.let { sb.append("    <ele>$it</ele>\n") }
            sb.append("    <name>${escapeXml(loc.name)}</name>\n")
            if (loc.note.isNotBlank()) sb.append("    <desc>${escapeXml(loc.note)}</desc>\n")
            sb.append("  </wpt>\n")
        }
        sb.append("</gpx>\n")
        return sb.toString()
    }

    fun importFromGpx(gpx: String): List<FavoriteLocationEntity> {
        val out = mutableListOf<FavoriteLocationEntity>()
        val wptRegex = Regex("""<wpt\s+lat="([^"]+)"\s+lon="([^"]+)"[^>]*>(.*?)</wpt>""", RegexOption.DOT_MATCHES_ALL)
        wptRegex.findAll(gpx).forEach { m ->
            val lat = m.groupValues[1].toDoubleOrNull() ?: return@forEach
            val lon = m.groupValues[2].toDoubleOrNull() ?: return@forEach
            val body = m.groupValues[3]
            val name = Regex("""<name>(.*?)</name>""").find(body)?.groupValues?.get(1)?.trim() ?: "GPX 航点"
            val ele = Regex("""<ele>(.*?)</ele>""").find(body)?.groupValues?.get(1)?.trim()?.toDoubleOrNull()
            val desc = Regex("""<desc>(.*?)</desc>""").find(body)?.groupValues?.get(1)?.trim() ?: ""
            out.add(FavoriteLocationEntity(name = name, latitude = lat, longitude = lon, altitude = ele, note = desc))
        }
        return out
    }

    private fun parseCsvLine(line: String): List<String> {
        val result = mutableListOf<String>()
        val cur = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                ch == '"' && inQuotes && i + 1 < line.length && line[i + 1] == '"' -> { cur.append('"'); i++ }
                ch == '"' -> inQuotes = !inQuotes
                ch == ',' && !inQuotes -> { result.add(cur.toString()); cur.clear() }
                else -> cur.append(ch)
            }
            i++
        }
        result.add(cur.toString())
        return result
    }

    private fun escapeXml(s: String): String = s
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
}
