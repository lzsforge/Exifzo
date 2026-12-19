package org.fossify.gallery.metadata.gps

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.LruCache
import android.view.MotionEvent
import android.view.View
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sinh
import kotlin.math.tan

/**
 * Pure-native Android Canvas map picker (zero WebView, zero GMS, zero third-party map SDK):
 * - Works 100% offline with a crisp coordinate graticule grid and center crosshair.
 * - When the user explicitly enables [onlineTilesEnabled], fetches standard OpenStreetMap
 *   raster tiles (cached locally under cacheDir/osm_tiles) with an honest User-Agent.
 */
class OfflineTileMapView(context: Context) : View(context) {

    var centerLat: Double = 39.9042
        private set
    var centerLon: Double = 116.4074
        private set
    var zoom: Int = 12
        private set

    var onlineTilesEnabled: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    var onCenterChanged: ((lat: Double, lon: Double) -> Unit)? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val tileMemCache = LruCache<String, Bitmap>(64)
    private val inFlight = HashSet<String>()
    private val tileDiskDir = File(context.cacheDir, "osm_tiles").apply { if (!exists()) mkdirs() }

    private val bgPaint = Paint().apply { color = Color.parseColor("#E8EEF2"); style = Paint.Style.FILL }
    private val gridPaint = Paint().apply { color = Color.parseColor("#B0C4D4"); strokeWidth = 1.5f; isAntiAlias = true }
    private val labelPaint = Paint().apply { color = Color.parseColor("#37474F"); textSize = 26f; isAntiAlias = true }
    private val pinPaint = Paint().apply { color = Color.parseColor("#D32F2F"); style = Paint.Style.FILL; isAntiAlias = true }
    private val pinRingPaint = Paint().apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 4f; isAntiAlias = true }

    private var lastTouchX = 0f
    private var lastTouchY = 0f

    fun setCenter(lat: Double, lon: Double, newZoom: Int = zoom) {
        centerLat = lat.coerceIn(-85.0, 85.0)
        centerLon = lon.coerceIn(-180.0, 180.0)
        zoom = newZoom.coerceIn(2, 18)
        onCenterChanged?.invoke(centerLat, centerLon)
        invalidate()
    }

    fun zoomIn() = setCenter(centerLat, centerLon, zoom + 1)
    fun zoomOut() = setCenter(centerLat, centerLon, zoom - 1)

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        scope.cancel()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastTouchX = event.x
                lastTouchY = event.y
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - lastTouchX
                val dy = event.y - lastTouchY
                lastTouchX = event.x
                lastTouchY = event.y
                val worldSize = 256.0 * 2.0.pow(zoom)
                val cx = lonToWorldX(centerLon, zoom) - dx
                val cy = latToWorldY(centerLat, zoom) - dy
                centerLon = worldXToLon(cx.coerceIn(0.0, worldSize), zoom)
                centerLat = worldYToLat(cy.coerceIn(0.0, worldSize), zoom).coerceIn(-85.0, 85.0)
                onCenterChanged?.invoke(centerLat, centerLon)
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        canvas.drawRect(0f, 0f, w, h, bgPaint)

        val centerWorldX = lonToWorldX(centerLon, zoom)
        val centerWorldY = latToWorldY(centerLat, zoom)
        val topLeftX = centerWorldX - w / 2.0
        val topLeftY = centerWorldY - h / 2.0

        val tileSize = 256
        val maxTile = (1 shl zoom) - 1
        val startTileX = floor(topLeftX / tileSize).toInt()
        val endTileX = floor((topLeftX + w) / tileSize).toInt()
        val startTileY = floor(topLeftY / tileSize).toInt()
        val endTileY = floor((topLeftY + h) / tileSize).toInt()

        for (tx in startTileX..endTileX) {
            for (ty in startTileY..endTileY) {
                if (ty < 0 || ty > maxTile) continue
                val wrappedX = ((tx % (maxTile + 1)) + (maxTile + 1)) % (maxTile + 1)
                val drawX = (tx * tileSize - topLeftX).toFloat()
                val drawY = (ty * tileSize - topLeftY).toFloat()

                val bmp = if (onlineTilesEnabled) getOrFetchTile(zoom, wrappedX, ty) else null
                if (bmp != null) {
                    canvas.drawBitmap(bmp, drawX, drawY, null)
                } else {
                    canvas.drawRect(drawX, drawY, drawX + tileSize, drawY + tileSize, gridPaint.apply { style = Paint.Style.STROKE })
                }
            }
        }

        // Offline hint badge
        val modeLabel = if (onlineTilesEnabled) "OSM 在线瓦片 · Z$zoom" else "离线经纬网格 · Z$zoom (拖动定位)"
        canvas.drawText(modeLabel, 24f, 44f, labelPaint)
        canvas.drawText(
            String.format(Locale.US, "%.5f, %.5f", centerLat, centerLon),
            24f, h - 24f, labelPaint
        )

        // Center crosshair + red pin
        val cx = w / 2f
        val cy = h / 2f
        canvas.drawLine(cx - 28f, cy, cx + 28f, cy, pinPaint)
        canvas.drawLine(cx, cy - 28f, cx, cy + 28f, pinPaint)
        canvas.drawCircle(cx, cy, 12f, pinPaint)
        canvas.drawCircle(cx, cy, 12f, pinRingPaint)
    }

    private fun getOrFetchTile(z: Int, x: Int, y: Int): Bitmap? {
        val key = "${z}_${x}_${y}"
        tileMemCache.get(key)?.let { return it }
        val disk = File(tileDiskDir, "$key.png")
        if (disk.exists()) {
            val bmp = try { BitmapFactory.decodeFile(disk.absolutePath) } catch (_: Exception) { null }
            if (bmp != null) {
                tileMemCache.put(key, bmp)
                return bmp
            }
        }
        synchronized(inFlight) {
            if (inFlight.contains(key)) return null
            inFlight.add(key)
        }
        scope.launch {
            try {
                val url = URL("https://tile.openstreetmap.org/$z/$x/$y.png")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 6000
                    readTimeout = 6000
                    setRequestProperty("User-Agent", "MetaGallery/1.0 (Android local gallery)")
                }
                if (conn.responseCode == 200) {
                    val bytes = conn.inputStream.use { it.readBytes() }
                    FileOutputStream(disk).use { it.write(bytes) }
                    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    if (bmp != null) {
                        tileMemCache.put(key, bmp)
                        postInvalidate()
                    }
                }
                conn.disconnect()
            } catch (_: Exception) {
            } finally {
                synchronized(inFlight) { inFlight.remove(key) }
            }
        }
        return null
    }

    private fun lonToWorldX(lon: Double, z: Int): Double = ((lon + 180.0) / 360.0) * 256.0 * 2.0.pow(z)
    private fun latToWorldY(lat: Double, z: Int): Double {
        val rad = Math.toRadians(lat)
        return (1.0 - ln(tan(rad) + 1.0 / cos(rad)) / PI) / 2.0 * 256.0 * 2.0.pow(z)
    }
    private fun worldXToLon(x: Double, z: Int): Double = (x / (256.0 * 2.0.pow(z))) * 360.0 - 180.0
    private fun worldYToLat(y: Double, z: Int): Double {
        val n = PI - 2.0 * PI * y / (256.0 * 2.0.pow(z))
        return Math.toDegrees(atan(sinh(n)))
    }
}
