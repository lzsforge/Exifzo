package org.fossify.gallery.metadata.database

import android.content.Context
import org.fossify.gallery.metadata.core.FieldUpdate
import org.fossify.gallery.metadata.core.MetadataEditPatch
import org.json.JSONArray
import org.json.JSONObject

class MetadataRepositories(context: Context) {
    private val db: MetadataDatabase by lazy { MetadataDatabase.getInstance(context) }

    val locations: FavoriteLocationDao get() = db.favoriteLocationDao()
    val devices: DeviceTemplateDao get() = db.deviceTemplateDao()
    val templates: MetadataTemplateDao get() = db.metadataTemplateDao()
    val history: EditHistoryDao get() = db.editHistoryDao()

    suspend fun ensureBuiltInDeviceTemplates() {
        if (devices.getAll().isNotEmpty()) return
        devices.insertAll(
            listOf(
                DeviceTemplateEntity(name = "Sony α7 IV + FE 24-70mm f/2.8 GM II", make = "SONY", model = "ILCE-7M4", lensMake = "SONY", lensModel = "FE 24-70mm F2.8 GM II", lensSpecification = "24-70mm f/2.8", isBuiltIn = true),
                DeviceTemplateEntity(name = "Fujifilm X-T5 + XF 23mm f/1.4 R LM WR", make = "FUJIFILM", model = "X-T5", lensMake = "FUJIFILM", lensModel = "XF23mmF1.4 R LM WR", lensSpecification = "23mm f/1.4", isBuiltIn = true),
                DeviceTemplateEntity(name = "Canon EOS R6 Mark II + RF 50mm f/1.8", make = "Canon", model = "Canon EOS R6m2", lensMake = "Canon", lensModel = "RF50mm F1.8 STM", lensSpecification = "50mm f/1.8", isBuiltIn = true),
                DeviceTemplateEntity(name = "Nikon Z8 + NIKKOR Z 24-120mm f/4 S", make = "NIKON CORPORATION", model = "NIKON Z 8", lensMake = "NIKON", lensModel = "NIKKOR Z 24-120mm f/4 S", lensSpecification = "24-120mm f/4", isBuiltIn = true),
                DeviceTemplateEntity(name = "Ricoh GR IIIx", make = "RICOH IMAGING COMPANY, LTD.", model = "RICOH GR IIIx", lensModel = "GR LENS 26.1mm F2.8", lensSpecification = "26.1mm f/2.8", isBuiltIn = true),
                DeviceTemplateEntity(name = "Apple iPhone 16 Pro", make = "Apple", model = "iPhone 16 Pro", lensMake = "Apple", lensModel = "iPhone 16 Pro back triple camera 6.765mm f/1.78", isBuiltIn = true),
                DeviceTemplateEntity(name = "Leica M6 + Summicron 35mm (胶片扫描)", make = "Leica", model = "M6", lensMake = "Leica", lensModel = "Summicron-M 35mm f/2 ASPH", note = "35mm 胶片扫描模板", isBuiltIn = true)
            )
        )
    }

    companion object {
        fun encodeTemplatePayload(
            make: String? = null, model: String? = null, lensMake: String? = null, lensModel: String? = null,
            artist: String? = null, copyright: String? = null, description: String? = null,
            keywords: List<String> = emptyList(), latitude: Double? = null, longitude: Double? = null,
            altitude: Double? = null, timezoneOffset: String? = null
        ): String = JSONObject().apply {
            make?.takeIf { it.isNotBlank() }?.let { put("make", it) }
            model?.takeIf { it.isNotBlank() }?.let { put("model", it) }
            lensMake?.takeIf { it.isNotBlank() }?.let { put("lensMake", it) }
            lensModel?.takeIf { it.isNotBlank() }?.let { put("lensModel", it) }
            artist?.takeIf { it.isNotBlank() }?.let { put("artist", it) }
            copyright?.takeIf { it.isNotBlank() }?.let { put("copyright", it) }
            description?.takeIf { it.isNotBlank() }?.let { put("description", it) }
            if (keywords.isNotEmpty()) put("keywords", JSONArray(keywords))
            if (latitude != null && longitude != null) {
                put("latitude", latitude); put("longitude", longitude)
                if (altitude != null) put("altitude", altitude)
            }
            timezoneOffset?.takeIf { it.isNotBlank() }?.let { put("timezoneOffset", it) }
        }.toString()

        fun decodeTemplateToPatch(entity: MetadataTemplateEntity): MetadataEditPatch {
            val o = try { JSONObject(entity.payloadJson) } catch (_: Exception) { JSONObject() }
            val kwArr = o.optJSONArray("keywords")
            val kwList = if (kwArr != null) (0 until kwArr.length()).mapNotNull { kwArr.optString(it).takeIf { s -> s.isNotBlank() } } else emptyList()
            val hasGps = o.has("latitude") && o.has("longitude")
            return MetadataEditPatch(
                make = o.optString("make").takeIf { it.isNotBlank() }?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                model = o.optString("model").takeIf { it.isNotBlank() }?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                lensMake = o.optString("lensMake").takeIf { it.isNotBlank() }?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                lensModel = o.optString("lensModel").takeIf { it.isNotBlank() }?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                artist = o.optString("artist").takeIf { it.isNotBlank() }?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                copyright = o.optString("copyright").takeIf { it.isNotBlank() }?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                imageDescription = o.optString("description").takeIf { it.isNotBlank() }?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged,
                xmpKeywords = if (kwList.isNotEmpty()) FieldUpdate.Set(kwList) else FieldUpdate.Unchanged,
                latitude = if (hasGps) FieldUpdate.Set(o.optDouble("latitude")) else FieldUpdate.Unchanged,
                longitude = if (hasGps) FieldUpdate.Set(o.optDouble("longitude")) else FieldUpdate.Unchanged,
                altitudeMeters = if (hasGps && o.has("altitude")) FieldUpdate.Set(o.optDouble("altitude")) else FieldUpdate.Unchanged,
                offsetTimeOriginal = o.optString("timezoneOffset").takeIf { it.isNotBlank() }?.let { FieldUpdate.Set(it) } ?: FieldUpdate.Unchanged
            )
        }
    }
}
