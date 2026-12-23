package com.pixel.fmradio.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.net.Uri
import android.util.Log
import android.util.LruCache
import androidx.palette.graphics.Palette
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.min

class StationLogoManager private constructor(private val appContext: Context) {

    private val logosDir = File(appContext.filesDir, "station_logos").apply { mkdirs() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val autoFetchJobs = ConcurrentHashMap<Int, Job>()
    private val logoListeners = CopyOnWriteArrayList<(Int) -> Unit>()

    private val bitmapCache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    private val remotePreviewCache = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun addLogoUpdatedListener(listener: (Int) -> Unit) {
        logoListeners.addIfAbsent(listener)
    }

    fun removeLogoUpdatedListener(listener: (Int) -> Unit) {
        logoListeners.remove(listener)
    }

    private fun notifyLogoUpdated(freqKhz: Int) {
        for (listener in logoListeners) {
            listener(freqKhz)
        }
    }

    fun getLogoBitmap(freqKhz: Int): Bitmap? {
        val repo = StationRepository.getInstance(appContext)
        val path = repo.getStation(freqKhz)?.logoPath ?: return null
        val file = File(path)
        if (!file.exists()) return null
        val cacheKey = "${freqKhz}_${file.lastModified()}"
        bitmapCache.get(cacheKey)?.let { return it }
        return try {
            val bmp = BitmapFactory.decodeFile(path)
            if (bmp != null) {
                bitmapCache.put(cacheKey, bmp)
            }
            bmp
        } catch (e: Exception) {
            Log.w(TAG, "Failed to decode logo for $freqKhz", e)
            null
        }
    }

    fun clearLogo(freqKhz: Int) {
        val repo = StationRepository.getInstance(appContext)
        val existingPath = repo.getStation(freqKhz)?.logoPath
        if (!existingPath.isNullOrEmpty()) {
            runCatching { File(existingPath).delete() }
        }
        val defaultFile = logoFileFor(freqKhz)
        if (defaultFile.exists()) {
            runCatching { defaultFile.delete() }
        }
        repo.setStationLogo(freqKhz, null, isCustom = false, queryUsed = "")
        notifyLogoUpdated(freqKhz)
    }

    suspend fun saveLogoFromUri(freqKhz: Int, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        try {
            val rawBitmap = appContext.contentResolver.openInputStream(uri)?.use { stream ->
                decodeScaledBitmap(stream, MAX_LOGO_SIZE_PX)
            } ?: return@withContext false

            saveProcessedBitmap(freqKhz, rawBitmap, isCustom = true, queryUsed = "")
        } catch (e: Exception) {
            Log.e(TAG, "Failed saving uploaded logo from URI", e)
            false
        }
    }

    suspend fun saveLogoFromUrl(
        freqKhz: Int,
        imageUrl: String,
        queryUsed: String,
        isCustom: Boolean,
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            val bitmap = downloadBitmap(imageUrl) ?: return@withContext false
            saveProcessedBitmap(freqKhz, bitmap, isCustom = isCustom, queryUsed = queryUsed)
        } catch (e: Exception) {
            Log.e(TAG, "Failed downloading logo from $imageUrl", e)
            false
        }
    }

    private fun saveProcessedBitmap(
        freqKhz: Int,
        source: Bitmap,
        isCustom: Boolean,
        queryUsed: String,
    ): Boolean {
        val normalized = normalizeSquareBitmap(source, MAX_LOGO_SIZE_PX)
        val targetFile = logoFileFor(freqKhz)
        val tmpFile = File(logosDir, "logo_${freqKhz}.tmp.png")
        FileOutputStream(tmpFile).use { out ->
            normalized.compress(Bitmap.CompressFormat.PNG, 95, out)
        }
        if (targetFile.exists()) {
            targetFile.delete()
        }
        if (!tmpFile.renameTo(targetFile)) {
            tmpFile.copyTo(targetFile, overwrite = true)
            tmpFile.delete()
        }
        val cacheKey = "${freqKhz}_${targetFile.lastModified()}"
        bitmapCache.put(cacheKey, normalized)
        StationRepository.getInstance(appContext).setStationLogo(
            freqKhz = freqKhz,
            logoPath = targetFile.absolutePath,
            isCustom = isCustom,
            queryUsed = queryUsed,
        )
        notifyLogoUpdated(freqKhz)
        return true
    }

    fun autoFetchLogoForRdsIfNeeded(freqKhz: Int, rawPs: String?) {
        if (freqKhz <= 0 || rawPs.isNullOrBlank()) return
        val repo = StationRepository.getInstance(appContext)
        if (!repo.isAutoFetchLogos()) return

        val cleanedPs = normalizeRdsQuery(rawPs)
        if (cleanedPs.isEmpty()) return

        val existing = repo.getStation(freqKhz)
        if (existing != null) {
            if (existing.isCustomLogo && existing.logoPath != null) return
            if (existing.logoPath != null &&
                existing.lastLogoQuery.equals(cleanedPs, ignoreCase = true)
            ) {
                return
            }
        }

        autoFetchJobs[freqKhz]?.cancel()
        autoFetchJobs[freqKhz] = scope.launch {
            delay(AUTO_FETCH_DEBOUNCE_MS)
            val current = repo.getStation(freqKhz)
            if (current?.isCustomLogo == true && current.logoPath != null) return@launch
            if (!repo.isAutoFetchLogos()) return@launch

            val results = searchLogosOnInternet(cleanedPs)
            val best = pickBestLogoCandidate(cleanedPs, results) ?: return@launch
            val saved = saveLogoFromUrl(
                freqKhz = freqKhz,
                imageUrl = best.imageUrl,
                queryUsed = cleanedPs,
                isCustom = false,
            )
            if (saved) {
                Log.i(TAG, "Auto-updated logo for $freqKhz ($cleanedPs) from ${best.name}")
            }
        }
    }

    suspend fun searchLogosOnInternet(rawQuery: String): List<LogoSearchResult> =
        withContext(Dispatchers.IO) {
            val query = rawQuery.trim()
            if (query.isEmpty()) return@withContext emptyList()

            val encoded = URLEncoder.encode(query, "UTF-8").replace("+", "%20")
            val results = ArrayList<LogoSearchResult>()
            val seenUrls = HashSet<String>()

            for (host in RADIO_BROWSER_HOSTS) {
                try {
                    val endpoint =
                        "https://$host/json/stations/search?name=$encoded&limit=25&hidebroken=true&order=votes&reverse=true"
                    val jsonBody = httpGetString(endpoint) ?: continue
                    val arr = JSONArray(jsonBody)
                    for (i in 0 until arr.length()) {
                        val obj = arr.getJSONObject(i)
                        val name = obj.optString("name", "").trim()
                        val country = obj.optString("country", "").trim()
                        val tags = obj.optString("tags", "").trim()
                        val homepage = obj.optString("homepage", "").trim()
                        val votes = obj.optInt("votes", 0)
                        val favicon = obj.optString("favicon", "").trim()

                        val candidateUrl = when {
                            isValidHttpUrl(favicon) -> favicon
                            isValidHttpUrl(homepage) -> buildFaviconFallbackUrl(homepage)
                            else -> null
                        }

                        if (!candidateUrl.isNullOrEmpty() && seenUrls.add(candidateUrl)) {
                            results.add(
                                LogoSearchResult(
                                    name = name.ifEmpty { query },
                                    country = country,
                                    tags = tags,
                                    imageUrl = candidateUrl,
                                    homepage = homepage,
                                    votes = votes,
                                )
                            )
                        }
                    }
                    if (results.isNotEmpty()) break
                } catch (e: Exception) {
                    Log.w(TAG, "RadioBrowser query failed on $host: ${e.message}")
                }
            }
            results
        }

    suspend fun loadRemoteThumbnail(url: String): Bitmap? = withContext(Dispatchers.IO) {
        remotePreviewCache.get(url)?.let { return@withContext it }
        val bmp = downloadBitmap(url) ?: return@withContext null
        remotePreviewCache.put(url, bmp)
        bmp
    }

    fun extractPalette(bitmap: Bitmap): StationPaletteColors? {
        return try {
            val palette = Palette.from(bitmap).generate()
            val primary = palette.getVibrantColor(
                palette.getDominantColor(Color.parseColor("#386A20"))
            )
            val secondary = palette.getMutedColor(primary)
            val tint = palette.getDarkVibrantColor(
                palette.getDarkMutedColor(primary)
            )
            StationPaletteColors(
                primaryColor = primary,
                secondaryColor = secondary,
                surfaceTintColor = tint,
            )
        } catch (e: Exception) {
            null
        }
    }

    fun getNotificationBackgroundBitmap(freqKhz: Int): Bitmap {
        val logo = getLogoBitmap(freqKhz)
        if (logo != null && !logo.isRecycled) {
            return buildStationBackgroundBitmap(logo)
        }
        return generateDefaultNotificationBackground()
    }

    private fun buildStationBackgroundBitmap(logo: Bitmap): Bitmap {
        val width = NOTIF_BG_WIDTH_PX
        val height = NOTIF_BG_HEIGHT_PX
        val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        if (hasTransparentEdgePixels(logo)) {
            // Transparent PNG logo: paint a matching Palette ambient gradient backdrop behind it
            val extracted = extractPalette(logo)
            val topColor = extracted?.surfaceTintColor ?: Color.parseColor("#14284B")
            val bottomColor = extracted?.primaryColor ?: Color.parseColor("#1E3A8A")
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, 0f, width.toFloat(), height.toFloat(),
                    topColor, bottomColor, Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

            val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    width * 0.5f, height * 0.5f, width * 0.45f,
                    Color.argb(65, 255, 255, 255), Color.TRANSPARENT, Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), glowPaint)

            val maxDrawHeight = height * 0.78f
            val maxDrawWidth = width * 0.72f
            val scale = min(
                maxDrawWidth / logo.width.coerceAtLeast(1).toFloat(),
                maxDrawHeight / logo.height.coerceAtLeast(1).toFloat(),
            )
            val drawW = logo.width * scale
            val drawH = logo.height * scale
            val left = (width - drawW) / 2f
            val top = (height - drawH) / 2f
            canvas.drawBitmap(logo, null, RectF(left, top, left + drawW, top + drawH), paint)
        } else {
            // Opaque station image: center-crop full-bleed as the Pixel media notification background
            val srcW = logo.width.coerceAtLeast(1)
            val srcH = logo.height.coerceAtLeast(1)
            val scale = maxOf(width.toFloat() / srcW, height.toFloat() / srcH)
            val cropW = (width / scale).toInt().coerceIn(1, srcW)
            val cropH = (height / scale).toInt().coerceIn(1, srcH)
            val srcLeft = ((srcW - cropW) / 2).coerceAtLeast(0)
            val srcTop = ((srcH - cropH) / 2).coerceAtLeast(0)
            val srcRect = Rect(srcLeft, srcTop, srcLeft + cropW, srcTop + cropH)
            val dstRect = Rect(0, 0, width, height)
            canvas.drawBitmap(logo, srcRect, dstRect, paint)
        }

        return output
    }

    private fun hasTransparentEdgePixels(bitmap: Bitmap): Boolean {
        if (!bitmap.hasAlpha()) return false
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return false
        val sampleCoords = listOf(
            0 to 0,
            (w - 1) to 0,
            0 to (h - 1),
            (w - 1) to (h - 1),
            (w / 2) to 0,
            0 to (h / 2),
        )
        for ((x, y) in sampleCoords) {
            if (Color.alpha(bitmap.getPixel(x, y)) < 245) {
                return true
            }
        }
        return false
    }

    fun generateDefaultNotificationBackground(): Bitmap {
        val width = NOTIF_BG_WIDTH_PX
        val height = NOTIF_BG_HEIGHT_PX
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        // Smooth Pixel-style atmospheric gradient background (no text or thumbnail icon)
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, width.toFloat(), height.toFloat(),
                intArrayOf(
                    Color.parseColor("#0F2942"),
                    Color.parseColor("#1A3F6E"),
                    Color.parseColor("#2A3B8F"),
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        // Soft ambient radial highlights
        val topGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                width * 0.22f, height * 0.18f, width * 0.55f,
                Color.argb(95, 56, 189, 248), Color.TRANSPARENT, Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), topGlow)

        val bottomGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                width * 0.85f, height * 0.88f, width * 0.5f,
                Color.argb(90, 99, 102, 241), Color.TRANSPARENT, Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bottomGlow)

        // Subtle layered translucent wave ribbons for organic depth
        val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.argb(24, 255, 255, 255)
        }
        val wave1 = Path().apply {
            moveTo(0f, height * 0.72f)
            cubicTo(
                width * 0.28f, height * 0.48f,
                width * 0.65f, height * 0.92f,
                width.toFloat(), height * 0.60f,
            )
            lineTo(width.toFloat(), height.toFloat())
            lineTo(0f, height.toFloat())
            close()
        }
        canvas.drawPath(wave1, wavePaint)

        val wave2 = Path().apply {
            moveTo(0f, height * 0.84f)
            cubicTo(
                width * 0.35f, height * 0.98f,
                width * 0.70f, height * 0.62f,
                width.toFloat(), height * 0.80f,
            )
            lineTo(width.toFloat(), height.toFloat())
            lineTo(0f, height.toFloat())
            close()
        }
        canvas.drawPath(wave2, wavePaint)

        return bitmap
    }

    private fun logoFileFor(freqKhz: Int): File = File(logosDir, "logo_$freqKhz.png")

    private fun normalizeRdsQuery(rawPs: String): String {
        val trimmed = rawPs.trim().replace(Regex("\\s+"), " ")
        if (trimmed.length < 2) return ""
        // Skip pure numeric strings or bare frequency labels like "98.1" or "102.5 FM"
        val alphaChars = trimmed.count { it.isLetter() }
        if (alphaChars < 2) return ""
        if (trimmed.equals("FM", ignoreCase = true) ||
            trimmed.equals("RADIO", ignoreCase = true) ||
            trimmed.equals("RDS", ignoreCase = true)
        ) {
            return ""
        }
        return trimmed
    }

    private fun pickBestLogoCandidate(
        query: String,
        results: List<LogoSearchResult>,
    ): LogoSearchResult? {
        if (results.isEmpty()) return null
        val lowerQuery = query.lowercase(Locale.US)
        return results
            .filter { isValidHttpUrl(it.imageUrl) }
            .maxByOrNull { item ->
                val nameLower = item.name.lowercase(Locale.US)
                var score = min(item.votes, 5000)
                if (nameLower == lowerQuery) score += 10000
                else if (nameLower.startsWith(lowerQuery)) score += 5000
                else if (nameLower.contains(lowerQuery)) score += 2000
                if (!item.imageUrl.contains("google.com/s2/favicons")) score += 500
                score
            }
    }

    private fun isValidHttpUrl(url: String): Boolean {
        if (url.isBlank()) return false
        return url.startsWith("https://", ignoreCase = true) ||
            url.startsWith("http://", ignoreCase = true)
    }

    private fun buildFaviconFallbackUrl(homepage: String): String? {
        return try {
            val host = URI(homepage).host ?: return null
            "https://www.google.com/s2/favicons?domain=$host&sz=256"
        } catch (e: Exception) {
            null
        }
    }

    private fun httpGetString(endpoint: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                connectTimeout = 6000
                readTimeout = 8000
                requestMethod = "GET"
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "application/json")
            }
            if (conn.responseCode in 200..299) {
                conn.inputStream.bufferedReader().use { it.readText() }
            } else {
                null
            }
        } finally {
            conn?.disconnect()
        }
    }

    private fun downloadBitmap(urlStr: String): Bitmap? {
        if (!isValidHttpUrl(urlStr)) return null
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 6000
                readTimeout = 8000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", USER_AGENT)
            }
            if (conn.responseCode !in 200..299) return null
            val bytes = conn.inputStream.use { it.readBytes() }
            if (bytes.isEmpty()) return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth < 24 || bounds.outHeight < 24) return null

            val opts = BitmapFactory.Options().apply {
                inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, MAX_LOGO_SIZE_PX)
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        } catch (e: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun decodeScaledBitmap(stream: InputStream, maxDim: Int): Bitmap? {
        val bytes = stream.readBytes()
        if (bytes.isEmpty()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val opts = BitmapFactory.Options().apply {
            inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxDim)
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    private fun calculateInSampleSize(width: Int, height: Int, maxDim: Int): Int {
        var inSampleSize = 1
        while ((width / inSampleSize) > maxDim * 2 || (height / inSampleSize) > maxDim * 2) {
            inSampleSize *= 2
        }
        return inSampleSize
    }

    private fun normalizeSquareBitmap(src: Bitmap, targetSize: Int): Bitmap {
        val size = targetSize
        val output = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val srcRatio = src.width.toFloat() / src.height.toFloat().coerceAtLeast(1f)
        val drawWidth: Float
        val drawHeight: Float
        if (srcRatio >= 1f) {
            drawWidth = size.toFloat()
            drawHeight = size.toFloat() / srcRatio
        } else {
            drawHeight = size.toFloat()
            drawWidth = size.toFloat() * srcRatio
        }
        val left = (size - drawWidth) / 2f
        val top = (size - drawHeight) / 2f
        val dst = RectF(left, top, left + drawWidth, top + drawHeight)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(src, null, dst, paint)
        return output
    }

    companion object {
        private const val TAG = "StationLogoManager"
        private const val USER_AGENT = "PixelFM/1.0 (Android)"
        private const val MAX_LOGO_SIZE_PX = 512
        private const val NOTIF_BG_WIDTH_PX = 1024
        private const val NOTIF_BG_HEIGHT_PX = 576
        private const val AUTO_FETCH_DEBOUNCE_MS = 1200L

        private val RADIO_BROWSER_HOSTS = listOf(
            "de1.api.radio-browser.info",
            "fr1.api.radio-browser.info",
            "nl1.api.radio-browser.info",
            "at1.api.radio-browser.info",
        )

        @Volatile
        private var instance: StationLogoManager? = null

        fun init(context: Context) {
            if (instance == null) {
                synchronized(this) {
                    if (instance == null) {
                        instance = StationLogoManager(context.applicationContext)
                    }
                }
            }
        }

        fun getInstance(context: Context): StationLogoManager {
            init(context)
            return instance!!
        }
    }
}

