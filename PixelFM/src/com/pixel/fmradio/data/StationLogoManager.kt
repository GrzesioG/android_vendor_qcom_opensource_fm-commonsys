package com.pixel.fmradio.data

import android.app.Activity
import android.app.Application
import android.app.Presentation
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.util.DisplayMetrics
import android.util.Log
import android.util.LruCache
import android.util.Xml
import android.view.View
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.core.graphics.ColorUtils
import androidx.palette.graphics.Palette
import com.pixel.fmradio.FmSharedPreferences
import com.pixel.fmradio.PresetStation
import com.pixel.fmradio.widget.FmWidgetManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.StringReader
import java.lang.ref.WeakReference
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.min

class StationLogoManager private constructor(private val appContext: Context) {

    private val logosDir = File(appContext.filesDir, "station_logos").apply { mkdirs() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val autoFetchJobs = ConcurrentHashMap<Int, Job>()
    private val ituIndexCache = ConcurrentHashMap<String, Pair<Long, List<String>>>()
    private val svgRenderMutex = Mutex()
    private val logoListeners = CopyOnWriteArrayList<(Int) -> Unit>()
    @Volatile
    private var resumedActivityRef: WeakReference<Activity>? = null
    @Volatile
    private var slowWholeDocEnabled = false

    init {
        val app = appContext as? Application
        app?.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
            override fun onActivityStarted(activity: Activity) {
                resumedActivityRef = WeakReference(activity)
            }
            override fun onActivityResumed(activity: Activity) {
                resumedActivityRef = WeakReference(activity)
            }
            override fun onActivityPaused(activity: Activity) {
                if (resumedActivityRef?.get() === activity) {
                    resumedActivityRef = null
                }
            }
            override fun onActivityStopped(activity: Activity) {
                if (resumedActivityRef?.get() === activity) {
                    resumedActivityRef = null
                }
            }
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {
                if (resumedActivityRef?.get() === activity) {
                    resumedActivityRef = null
                }
            }
        })
    }

    private val bitmapCache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    private val remotePreviewCache = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    private val notifArtworkCache = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    private val widgetLogoCache = object : LruCache<String, Bitmap>(4 * 1024 * 1024) {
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
        val pm = appContext.getSystemService(android.os.PowerManager::class.java)
        if (pm == null || pm.isInteractive) {
            FmWidgetManager.updateAllWidgets(appContext)
        }
    }

    fun getWidgetLogoBitmap(freqKhz: Int): Bitmap? {
        val repo = StationRepository.getInstance(appContext)
        val path = repo.getStation(freqKhz)?.logoPath ?: return null
        val file = File(path)
        if (!file.exists()) return null
        val cacheKey = "widget_${freqKhz}_${file.lastModified()}_${file.length()}"
        widgetLogoCache.get(cacheKey)?.takeIf { !it.isRecycled }?.let { return it }
        val full = getLogoBitmap(freqKhz)?.takeIf { !it.isRecycled } ?: return null
        val size = 160
        val scaled = if (full.width <= size && full.height <= size) {
            full
        } else {
            Bitmap.createScaledBitmap(full, size, size, true)
        }
        widgetLogoCache.put(cacheKey, scaled)
        return scaled
    }

    fun getLogoBitmap(freqKhz: Int): Bitmap? {
        val repo = StationRepository.getInstance(appContext)
        val path = repo.getStation(freqKhz)?.logoPath ?: return null
        val file = File(path)
        if (!file.exists()) return null
        val cacheKey = "${freqKhz}_${file.lastModified()}_${file.length()}"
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
        autoFetchJobs.remove(freqKhz)?.cancel()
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

    private fun hasAppliedLogo(station: RadioStation?): Boolean {
        val path = station?.logoPath ?: return false
        return path.isNotBlank() && File(path).exists()
    }

    suspend fun saveLogoFromUri(freqKhz: Int, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        autoFetchJobs.remove(freqKhz)?.cancel()
        try {
            val bytes = appContext.contentResolver.openInputStream(uri)?.use { stream ->
                stream.readBytes()
            } ?: return@withContext false
            val rawBitmap = decodeImageBytes(bytes, MAX_LOGO_SIZE_PX) ?: return@withContext false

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
        if (isCustom) {
            autoFetchJobs.remove(freqKhz)?.cancel()
        } else {
            val existing = StationRepository.getInstance(appContext).getStation(freqKhz)
            if (hasAppliedLogo(existing) || existing?.isCustomLogo == true) {
                return@withContext false
            }
        }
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
        val repo = StationRepository.getInstance(appContext)
        if (!isCustom) {
            val existing = repo.getStation(freqKhz)
            if (hasAppliedLogo(existing) || existing?.isCustomLogo == true) {
                return false
            }
        }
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
        val cacheKey = "${freqKhz}_${targetFile.lastModified()}_${targetFile.length()}"
        bitmapCache.put(cacheKey, normalized)
        repo.setStationLogo(
            freqKhz = freqKhz,
            logoPath = targetFile.absolutePath,
            isCustom = isCustom,
            queryUsed = queryUsed,
        )
        notifyLogoUpdated(freqKhz)
        return true
    }

    fun autoFetchLogoForRdsIfNeeded(
        freqKhz: Int,
        rawPs: String?,
        pi: Int = 0,
        ecc: Int = 0,
    ) {
        if (freqKhz <= 0) return
        val repo = StationRepository.getInstance(appContext)
        if (!repo.isAutoFetchLogos()) return

        // Do not search or update if a logo is already applied or user selected a personalized logo
        val existing = repo.getStation(freqKhz)
        if (hasAppliedLogo(existing) || existing?.isCustomLogo == true) {
            autoFetchJobs.remove(freqKhz)?.cancel()
            return
        }

        val cleanedPs = normalizeRdsQuery(rawPs.orEmpty())
        val validPi = pi in 1..0xFFFF
        if (!validPi && cleanedPs.isEmpty()) return

        val piHex = if (validPi) formatPiHex(pi) else ""
        val psKey = sanitizeAlnumUpper(rawPs.orEmpty())
        val fallbackKey = when {
            validPi && psKey.isNotEmpty() -> "PI:${piHex}_$psKey"
            validPi -> "PI:$piHex"
            else -> "PS:$cleanedPs"
        }

        val countryIdx = FmSharedPreferences.getCountry()
        autoFetchJobs[freqKhz]?.cancel()
        autoFetchJobs[freqKhz] = scope.launch {
            delay(AUTO_FETCH_DEBOUNCE_MS)
            val current = repo.getStation(freqKhz)
            if (hasAppliedLogo(current) || current?.isCustomLogo == true) return@launch
            if (!repo.isAutoFetchLogos()) return@launch

            val effectivePs = cleanedPs.ifEmpty { normalizeRdsQuery(current?.rdsPs.orEmpty()) }
            val effectiveRawPs = rawPs?.takeIf { it.isNotBlank() } ?: current?.rdsPs.orEmpty()
            val effectivePi = if (validPi) pi else (current?.pi ?: 0)
            val effectiveEcc = if (ecc != 0) ecc else 0

            // Primary: RDS PI Code Matching (FM-DX PI repository + RadioDNS Hybrid Radio)
            if (effectivePi in 1..0xFFFF) {
                val piResults = searchLogosByPiCode(
                    freqKhz = freqKhz,
                    pi = effectivePi,
                    ecc = effectiveEcc,
                    rawPs = effectiveRawPs,
                    countryIndex = countryIdx,
                )
                val bestPi = pickBestPiCandidate(effectivePs, piResults)
                if (bestPi != null) {
                    val latest = repo.getStation(freqKhz)
                    if (hasAppliedLogo(latest) || latest?.isCustomLogo == true) return@launch
                    val effectivePiHex = formatPiHex(effectivePi)
                    val storedMarker = if (piResults.size <= 1) {
                        "PI:${effectivePiHex}|SINGLE"
                    } else {
                        "PI:${effectivePiHex}|${bestPi.imageUrl}"
                    }
                    val saved = saveLogoFromUrl(
                        freqKhz = freqKhz,
                        imageUrl = bestPi.imageUrl,
                        queryUsed = storedMarker,
                        isCustom = false,
                    )
                    if (saved) {
                        Log.i(TAG, "Auto-updated logo via RDS PI $effectivePiHex for $freqKhz (${bestPi.country})")
                        return@launch
                    }
                }
            }

            // Secondary fallback: RDS PS name / US RBDS callsign via Radio-Browser
            val fallbackQuery = effectivePs.ifEmpty {
                if (effectivePi in 1..0xFFFF) PresetStation.parsePI(effectivePi).trim() else ""
            }
            if (fallbackQuery.isEmpty()) return@launch
            val beforeFallback = repo.getStation(freqKhz)
            if (hasAppliedLogo(beforeFallback) || beforeFallback?.isCustomLogo == true) return@launch

            val results = searchRadioBrowser(fallbackQuery)
            val best = pickBestLogoCandidate(fallbackQuery, results) ?: return@launch
            val latest = repo.getStation(freqKhz)
            if (hasAppliedLogo(latest) || latest?.isCustomLogo == true) return@launch
            val saved = saveLogoFromUrl(
                freqKhz = freqKhz,
                imageUrl = best.imageUrl,
                queryUsed = if (validPi) fallbackKey else "PS:$fallbackQuery",
                isCustom = false,
            )
            if (saved) {
                Log.i(TAG, "Auto-updated logo via fallback name for $freqKhz ($fallbackQuery) from ${best.name}")
            }
        }
    }

    suspend fun searchLogosForStation(
        freqKhz: Int,
        rawQuery: String,
        pi: Int,
        ecc: Int = 0,
    ): List<LogoSearchResult> = withContext(Dispatchers.IO) {
        val trimmed = rawQuery.trim()
        val results = ArrayList<LogoSearchResult>()
        val seenUrls = HashSet<String>()

        // Allow typing a 4-hex PI code directly in the search box (e.g. "3F44")
        val typedPi = parseHexPiOrNull(trimmed)
        val effectivePi = typedPi ?: pi
        val nameQuery = if (typedPi != null) "" else trimmed

        if (effectivePi in 1..0xFFFF) {
            val piMatches = searchLogosByPiCode(
                freqKhz = freqKhz,
                pi = effectivePi,
                ecc = ecc,
                rawPs = nameQuery,
                countryIndex = FmSharedPreferences.getCountry(),
            )
            for (item in piMatches) {
                if (seenUrls.add(item.imageUrl)) {
                    results.add(item)
                }
            }
        }

        val browserQuery = nameQuery.ifEmpty {
            if (effectivePi in 1..0xFFFF) PresetStation.parsePI(effectivePi).trim() else ""
        }
        if (browserQuery.isNotEmpty()) {
            val textMatches = searchRadioBrowser(browserQuery)
            for (item in textMatches) {
                if (seenUrls.add(item.imageUrl)) {
                    results.add(item)
                }
            }
        }
        results
    }

    suspend fun searchLogosOnInternet(rawQuery: String): List<LogoSearchResult> =
        withContext(Dispatchers.IO) {
            val query = rawQuery.trim()
            if (query.isEmpty()) return@withContext emptyList()
            val typedPi = parseHexPiOrNull(query)
            if (typedPi != null) {
                return@withContext searchLogosByPiCode(
                    freqKhz = 0,
                    pi = typedPi,
                    ecc = 0,
                    rawPs = "",
                    countryIndex = FmSharedPreferences.getCountry(),
                )
            }
            searchRadioBrowser(query)
        }

    private fun searchRadioBrowser(query: String): List<LogoSearchResult> {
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
        return results
    }

    private fun searchLogosByPiCode(
        freqKhz: Int,
        pi: Int,
        ecc: Int,
        rawPs: String,
        countryIndex: Int,
    ): List<LogoSearchResult> {
        if (pi !in 1..0xFFFF) return emptyList()
        val piHexUpper = formatPiHex(pi)
        val piHexLower = piHexUpper.lowercase(Locale.US)
        val psAlnum = sanitizeAlnumUpper(rawPs)
        val displayLabel = normalizeRdsQuery(rawPs).ifEmpty { "PI $piHexUpper" }

        val ctx = resolveCountryContext(pi, ecc, countryIndex)
        val results = ArrayList<LogoSearchResult>()
        val seenUrls = HashSet<String>()

        // 1. RadioDNS Hybrid Radio lookup (<freq5>.<pi>.<gcc>.fm.radiodns.org -> SI.xml)
        if (freqKhz > 0) {
            val freq5 = String.format(Locale.US, "%05d", freqKhz / 10)
            for (gcc in ctx.gccCandidates) {
                val fqdn = "$freq5.$piHexLower.$gcc.fm.radiodns.org"
                val dnsMatches = queryRadioDnsLogos(fqdn, piHexUpper, displayLabel)
                for (item in dnsMatches) {
                    if (seenUrls.add(item.imageUrl)) {
                        results.add(item)
                    }
                }
                if (dnsMatches.isNotEmpty()) break
            }
        }

        // 2. FM-DX Global PI Logo Repository (https://tef.noobish.eu/logos/<ITU>/<PI>[_<PS>].{png,svg,webp,jpg})
        for (itu in ctx.ituCandidates) {
            val ituMatches = findTefPiLogosForItu(
                itu = itu,
                piHexUpper = piHexUpper,
                psAlnum = psAlnum,
                displayLabel = displayLabel,
            )
            var foundForItu = false
            for (item in ituMatches) {
                if (seenUrls.add(item.imageUrl)) {
                    results.add(item)
                    foundForItu = true
                }
            }
            if (foundForItu) break
        }

        return results
    }

    private fun findTefPiLogosForItu(
        itu: String,
        piHexUpper: String,
        psAlnum: String,
        displayLabel: String,
    ): List<LogoSearchResult> {
        val baseUrl = "https://tef.noobish.eu/logos/$itu/"
        val indexFiles = getItuLogoIndex(itu)
        if (indexFiles.isNotEmpty()) {
            val scored = ArrayList<LogoSearchResult>()
            for (fileName in indexFiles) {
                val dotIdx = fileName.lastIndexOf('.')
                if (dotIdx <= 0) continue
                val stem = fileName.substring(0, dotIdx)
                val ext = fileName.substring(dotIdx + 1).lowercase(Locale.US)
                val matchesExactPi = stem.equals(piHexUpper, ignoreCase = true)
                val matchesPrefixedPi = stem.startsWith("${piHexUpper}_", ignoreCase = true)
                if (!matchesExactPi && !matchesPrefixedPi) continue

                val suffix = if (matchesPrefixedPi) sanitizeAlnumUpper(stem.substring(piHexUpper.length + 1)) else ""
                var score = when {
                    psAlnum.isNotEmpty() && suffix == psAlnum -> 35000
                    psAlnum.length >= 3 && suffix.isNotEmpty() &&
                        (suffix.contains(psAlnum) || psAlnum.contains(suffix)) -> 28000
                    matchesExactPi -> 24000
                    else -> 16000
                }
                if (ext != "svg") {
                    score += 200
                }
                val encodedFile = URLEncoder.encode(fileName, "UTF-8").replace("+", "%20")
                val label = if (suffix.isNotEmpty() && displayLabel.startsWith("PI ")) suffix else displayLabel
                scored.add(
                    LogoSearchResult(
                        name = label,
                        country = "RDS PI $piHexUpper • $itu",
                        tags = if (ext == "svg") "PI:$piHexUpper • SVG" else "PI:$piHexUpper",
                        imageUrl = "$baseUrl$encodedFile",
                        homepage = baseUrl,
                        votes = score,
                    )
                )
            }
            if (scored.isNotEmpty()) {
                return scored.sortedByDescending { it.votes }
            }
        }

        // Direct URL probe fallback if directory listing could not be fetched
        val directCandidates = ArrayList<Pair<String, Int>>()
        if (psAlnum.isNotEmpty()) {
            directCandidates.add("${baseUrl}${piHexUpper}_${psAlnum}.png" to 35200)
            directCandidates.add("${baseUrl}${piHexUpper}_${psAlnum}.svg" to 35000)
        }
        directCandidates.add("${baseUrl}${piHexUpper}.png" to 24200)
        directCandidates.add("${baseUrl}${piHexUpper}.svg" to 24000)

        val fallbackHits = ArrayList<LogoSearchResult>()
        for ((url, score) in directCandidates) {
            if (checkImageUrlExists(url)) {
                fallbackHits.add(
                    LogoSearchResult(
                        name = displayLabel,
                        country = "RDS PI $piHexUpper • $itu",
                        tags = if (url.endsWith(".svg", ignoreCase = true)) "PI:$piHexUpper • SVG" else "PI:$piHexUpper",
                        imageUrl = url,
                        homepage = baseUrl,
                        votes = score,
                    )
                )
            }
        }
        return fallbackHits
    }

    private fun getItuLogoIndex(itu: String): List<String> {
        val now = System.currentTimeMillis()
        ituIndexCache[itu]?.let { (cachedAt, files) ->
            if (now - cachedAt < ITU_INDEX_CACHE_MS) {
                return files
            }
        }
        val html = httpGetText("https://tef.noobish.eu/logos/$itu/", accept = "text/html") ?: return emptyList()
        val files = ArrayList<String>()
        val seen = HashSet<String>()
        val matcher = HREF_PATTERN.matcher(html)
        while (matcher.find()) {
            val rawHref = matcher.group(1)?.trim() ?: continue
            if (rawHref.isEmpty() || rawHref.startsWith("?") || rawHref.startsWith("#") ||
                rawHref.endsWith("/") || rawHref.contains("://") || rawHref == ".."
            ) {
                continue
            }
            val rawName = rawHref.substringAfterLast('/')
            val decodedName = try {
                URLDecoder.decode(rawName, "UTF-8")
            } catch (_: Exception) {
                rawName
            }
            val ext = decodedName.substringAfterLast('.', "").lowercase(Locale.US)
            if (ext in SUPPORTED_LOGO_EXTS && seen.add(decodedName)) {
                files.add(decodedName)
            }
        }
        if (files.isNotEmpty()) {
            ituIndexCache[itu] = now to files
        }
        return files
    }

    private fun queryRadioDnsLogos(
        fqdn: String,
        piHexUpper: String,
        fallbackName: String,
    ): List<LogoSearchResult> {
        try {
            val cname = resolveDnsRecord(fqdn, 5) ?: return emptyList() // type 5 = CNAME
            val cleanCname = cname.trim().trimEnd('.')
            if (cleanCname.isEmpty()) return emptyList()

            val srvData = resolveDnsRecord("_radioepg._tcp.$cleanCname", 33) // type 33 = SRV
            val (host, port) = if (srvData != null) {
                val parts = srvData.trim().split(Regex("\\s+"))
                if (parts.size >= 4) {
                    val parsedPort = parts[2].toIntOrNull() ?: 80
                    val parsedHost = parts[3].trimEnd('.')
                    parsedHost to parsedPort
                } else {
                    cleanCname to 80
                }
            } else {
                cleanCname to 80
            }

            val scheme = if (port == 443) "https" else "http"
            val portSuffix = if ((scheme == "http" && port == 80) || (scheme == "https" && port == 443)) "" else ":$port"
            val siUrl = "$scheme://$host$portSuffix/radiodns/spi/3.1/SI.xml"
            val xmlText = httpGetText(siUrl, accept = "application/xml, text/xml")
                ?: (if (scheme == "http") httpGetText("https://$host/radiodns/spi/3.1/SI.xml", accept = "application/xml, text/xml") else null)
                ?: return emptyList()

            return parseRadioDnsSiXml(xmlText, piHexUpper, fallbackName, siUrl)
        } catch (e: Exception) {
            Log.d(TAG, "RadioDNS lookup skipped for $fqdn: ${e.message}")
            return emptyList()
        }
    }

    private fun resolveDnsRecord(name: String, type: Int): String? {
        for (resolver in DOH_ENDPOINTS) {
            try {
                val encoded = URLEncoder.encode(name, "UTF-8")
                val url = "$resolver?name=$encoded&type=$type"
                val jsonText = httpGetText(url, accept = "application/dns-json") ?: continue
                val root = JSONObject(jsonText)
                if (root.optInt("Status", -1) != 0) continue
                val answers = root.optJSONArray("Answer") ?: continue
                for (i in 0 until answers.length()) {
                    val ans = answers.getJSONObject(i)
                    if (ans.optInt("type", -1) == type) {
                        val data = ans.optString("data", "").trim()
                        if (data.isNotEmpty()) return data
                    }
                }
            } catch (_: Exception) {
            }
        }
        return null
    }

    private fun parseRadioDnsSiXml(
        xmlText: String,
        piHexUpper: String,
        fallbackName: String,
        siUrl: String,
    ): List<LogoSearchResult> {
        data class MultimediaCandidate(
            val url: String,
            val width: Int,
            val height: Int,
            val name: String,
        )

        val candidates = ArrayList<MultimediaCandidate>()
        try {
            val parser = Xml.newPullParser()
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            parser.setInput(StringReader(xmlText))

            var currentServiceName = ""
            var inServiceOrProvider = false
            var eventType = parser.eventType
            while (eventType != XmlPullParser.END_DOCUMENT) {
                when (eventType) {
                    XmlPullParser.START_TAG -> {
                        val tag = parser.name?.substringAfter(':') ?: ""
                        when (tag) {
                            "service", "serviceProvider" -> {
                                inServiceOrProvider = true
                                currentServiceName = ""
                            }
                            "shortName", "mediumName", "longName" -> {
                                if (inServiceOrProvider) {
                                    val text = runCatching { parser.nextText().trim() }.getOrDefault("")
                                    if (text.isNotEmpty() &&
                                        (tag == "mediumName" || currentServiceName.isEmpty())
                                    ) {
                                        currentServiceName = text
                                    }
                                }
                            }
                            "multimedia" -> {
                                val rawUrl = parser.getAttributeValue(null, "url")?.trim().orEmpty()
                                val mime = parser.getAttributeValue(null, "mimeValue")?.trim()?.lowercase(Locale.US).orEmpty()
                                val w = parser.getAttributeValue(null, "width")?.toIntOrNull() ?: 0
                                val h = parser.getAttributeValue(null, "height")?.toIntOrNull() ?: 0
                                val resolvedUrl = resolveRelativeUrl(siUrl, rawUrl)
                                if (resolvedUrl != null && isRasterLogoUrl(resolvedUrl, mime)) {
                                    candidates.add(
                                        MultimediaCandidate(
                                            url = resolvedUrl,
                                            width = w,
                                            height = h,
                                            name = currentServiceName.ifEmpty { fallbackName },
                                        )
                                    )
                                }
                            }
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        val tag = parser.name?.substringAfter(':') ?: ""
                        if (tag == "service" || tag == "serviceProvider") {
                            inServiceOrProvider = false
                        }
                    }
                }
                eventType = parser.next()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed parsing RadioDNS SI.xml: ${e.message}")
            return emptyList()
        }

        val sorted = candidates
            .distinctBy { it.url }
            .sortedByDescending { c ->
                val isSquare = c.width > 0 && c.height > 0 && abs(c.width - c.height) <= (maxOf(c.width, c.height) / 4)
                val areaScore = min(c.width * c.height, 600 * 600)
                (if (isSquare) 1_000_000 else 0) + areaScore
            }

        return sorted.mapIndexed { idx, c ->
            LogoSearchResult(
                name = c.name,
                country = "RDS PI $piHexUpper • RadioDNS",
                tags = if (c.width > 0 && c.height > 0) "${c.width}x${c.height}" else "PI:$piHexUpper",
                imageUrl = c.url,
                homepage = siUrl,
                votes = 30000 - idx,
            )
        }
    }

    private fun resolveRelativeUrl(baseUrl: String, maybeRelative: String): String? {
        if (maybeRelative.isBlank()) return null
        return try {
            val resolved = URI(baseUrl).resolve(maybeRelative).toString()
            if (isValidHttpUrl(resolved)) resolved else null
        } catch (_: Exception) {
            if (isValidHttpUrl(maybeRelative)) maybeRelative else null
        }
    }

    private fun isRasterLogoUrl(url: String, mime: String): Boolean {
        val lower = url.lowercase(Locale.US).substringBefore('?')
        if (mime.startsWith("image/")) return true
        return lower.endsWith(".png") || lower.endsWith(".jpg") ||
            lower.endsWith(".jpeg") || lower.endsWith(".webp") || lower.endsWith(".svg")
    }

    private fun checkImageUrlExists(urlStr: String): Boolean {
        if (!isValidHttpUrl(urlStr)) return false
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 4500
                readTimeout = 4500
                requestMethod = "HEAD"
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", USER_AGENT)
            }
            val code = conn.responseCode
            val contentType = conn.contentType?.lowercase(Locale.US).orEmpty()
            code in 200..299 && (contentType.isEmpty() || contentType.startsWith("image/"))
        } catch (_: Exception) {
            false
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun loadRemoteThumbnail(url: String): Bitmap? = withContext(Dispatchers.IO) {
        remotePreviewCache.get(url)?.let { return@withContext it }
        val bmp = downloadBitmap(url) ?: return@withContext null
        remotePreviewCache.put(url, bmp)
        bmp
    }

    fun extractPalette(bitmap: Bitmap): StationPaletteColors? {
        return try {
            val palette = Palette.from(bitmap)
                .maximumColorCount(16)
                .clearFilters()
                .generate()
            val chromaticSwatches = palette.swatches
                .filter { it.population > 0 }
                .sortedByDescending { swatch ->
                    val hsl = swatch.hsl
                    val satWeight = if (hsl[1] >= 0.25f && hsl[2] in 0.12f..0.88f) 3.0f else 0.4f
                    swatch.population * satWeight
                }
            val topChromatic = chromaticSwatches.firstOrNull()?.rgb
            val primary = listOfNotNull(
                palette.vibrantSwatch?.rgb,
                topChromatic,
                palette.dominantSwatch?.rgb,
            ).firstOrNull { it != Color.BLACK && it != Color.WHITE }
                ?: topChromatic
                ?: palette.getDominantColor(Color.parseColor("#386A20"))
            val secondary = chromaticSwatches.firstOrNull { it.rgb != primary }?.rgb
                ?: palette.getMutedColor(primary)
            val tint = palette.darkVibrantSwatch?.rgb
                ?: ColorUtils.blendARGB(primary, Color.BLACK, 0.40f)
            StationPaletteColors(
                primaryColor = primary,
                secondaryColor = secondary,
                surfaceTintColor = tint,
            )
        } catch (_: Exception) {
            null
        }
    }

    fun getNotificationAccentColor(freqKhz: Int): Int? {
        val logo = getLogoBitmap(freqKhz) ?: return null
        if (logo.isRecycled) return null
        return extractPalette(trimTransparentPadding(logo))?.primaryColor
    }

    fun getNotificationLogoBitmap(freqKhz: Int): Bitmap? {
        val repo = StationRepository.getInstance(appContext)
        val path = repo.getStation(freqKhz)?.logoPath ?: return null
        val file = File(path)
        if (!file.exists()) return null
        val cacheKey = "notif_${freqKhz}_${file.lastModified()}_${file.length()}"
        notifArtworkCache.get(cacheKey)?.takeIf { !it.isRecycled }?.let { return it }
        val logo = getLogoBitmap(freqKhz)?.takeIf { !it.isRecycled } ?: return null
        val composed = buildStationBackgroundBitmap(logo)
        notifArtworkCache.put(cacheKey, composed)
        return composed
    }

    fun getNotificationBackgroundBitmap(freqKhz: Int): Bitmap {
        getNotificationLogoBitmap(freqKhz)?.let { return it }
        return generateDefaultNotificationBackground()
    }

    private fun buildStationBackgroundBitmap(logo: Bitmap): Bitmap {
        val width = NOTIF_BG_WIDTH_PX
        val height = NOTIF_BG_HEIGHT_PX
        val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        val source = trimTransparentPadding(logo)
        val extracted = extractPalette(source)
        val brandPrimary = extracted?.primaryColor ?: Color.parseColor("#1E3A8A")
        val brandSecondary = extracted?.secondaryColor ?: brandPrimary
        val brandTint = extracted?.surfaceTintColor ?: ColorUtils.blendARGB(brandPrimary, Color.BLACK, 0.40f)
        val isTransparent = hasAnyTransparentPixels(source)

        // 1. Rich logo-matched gradient backdrop
        val leftDeep = ColorUtils.blendARGB(brandTint, Color.BLACK, 0.35f)
        val rightAccent = ColorUtils.blendARGB(brandSecondary, brandPrimary, 0.35f)
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, width.toFloat(), height.toFloat(),
                intArrayOf(leftDeep, brandPrimary, rightAccent),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        // 2. Soft blurred color wash sampled directly from the station artwork
        val blurWash = Bitmap.createScaledBitmap(source, 48, 24, true)
        val washPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            alpha = 95
        }
        canvas.drawBitmap(blurWash, null, RectF(0f, 0f, width.toFloat(), height.toFloat()), washPaint)
        if (blurWash !== source) {
            blurWash.recycle()
        }

        // 3. Radial glow behind the showcase card + left-side scrim for crisp title contrast
        val centerX = width * 0.60f
        val centerY = height * 0.50f
        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                centerX, centerY, height * 0.72f,
                ColorUtils.setAlphaComponent(brandPrimary, 120),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), glowPaint)

        val leftScrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, width * 0.56f, 0f,
                ColorUtils.setAlphaComponent(leftDeep, 165),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), leftScrimPaint)

        // 4. Framed, uncropped station logo card inside the safe collapsed+expanded zone
        val srcRatio = (source.width.toFloat() / source.height.toFloat().coerceAtLeast(1f))
            .coerceIn(0.6f, 1.8f)
        val maxCardW = 300f
        val maxCardH = 260f
        val cardW: Float
        val cardH: Float
        if (srcRatio >= 1f) {
            val candidateW = maxCardH * srcRatio
            if (candidateW <= maxCardW) {
                cardW = candidateW
                cardH = maxCardH
            } else {
                cardW = maxCardW
                cardH = (maxCardW / srcRatio).coerceAtLeast(160f)
            }
        } else {
            cardH = maxCardH
            cardW = (maxCardH * srcRatio).coerceAtLeast(160f)
        }
        val cardRect = RectF(
            centerX - cardW / 2f,
            centerY - cardH / 2f,
            centerX + cardW / 2f,
            centerY + cardH / 2f,
        )
        val cornerRadius = 34f

        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(95, 0, 0, 0)
            setShadowLayer(24f, 0f, 10f, Color.argb(120, 0, 0, 0))
        }
        canvas.drawRoundRect(cardRect, cornerRadius, cornerRadius, shadowPaint)

        val cardPath = Path().apply {
            addRoundRect(cardRect, cornerRadius, cornerRadius, Path.Direction.CW)
        }
        val saveCount = canvas.save()
        canvas.clipPath(cardPath)
        val inset = if (isTransparent) {
            val avgLuminance = calculateAverageOpaqueLuminance(source)
            val cardBgColor = if (avgLuminance < 0.62) {
                ColorUtils.blendARGB(Color.WHITE, brandPrimary, 0.08f)
            } else {
                ColorUtils.blendARGB(brandTint, Color.BLACK, 0.45f)
            }
            canvas.drawColor(cardBgColor)
            22f
        } else {
            canvas.drawColor(brandTint)
            0f
        }
        val drawRect = fitCenterRect(
            centerX = centerX,
            centerY = centerY,
            maxW = (cardRect.width() - inset * 2f).coerceAtLeast(1f),
            maxH = (cardRect.height() - inset * 2f).coerceAtLeast(1f),
            srcWidth = source.width,
            srcHeight = source.height,
        )
        canvas.drawBitmap(source, null, drawRect, paint)
        canvas.restoreToCount(saveCount)

        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            color = Color.argb(42, 255, 255, 255)
        }
        canvas.drawRoundRect(cardRect, cornerRadius, cornerRadius, borderPaint)

        return output
    }

    private fun fitCenterRect(
        centerX: Float,
        centerY: Float,
        maxW: Float,
        maxH: Float,
        srcWidth: Int,
        srcHeight: Int,
    ): RectF {
        val ratio = srcWidth.toFloat() / srcHeight.toFloat().coerceAtLeast(1f)
        val drawW: Float
        val drawH: Float
        if (ratio >= maxW / maxH) {
            drawW = maxW
            drawH = maxW / ratio
        } else {
            drawH = maxH
            drawW = maxH * ratio
        }
        return RectF(
            centerX - drawW / 2f,
            centerY - drawH / 2f,
            centerX + drawW / 2f,
            centerY + drawH / 2f,
        )
    }

    private fun calculateAverageOpaqueLuminance(bitmap: Bitmap): Double {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return 0.5
        val stepX = maxOf(1, w / 24)
        val stepY = maxOf(1, h / 24)
        var sum = 0.0
        var count = 0
        for (y in 0 until h step stepY) {
            for (x in 0 until w step stepX) {
                val px = bitmap.getPixel(x, y)
                if (Color.alpha(px) > 180) {
                    sum += ColorUtils.calculateLuminance(px)
                    count++
                }
            }
        }
        return if (count > 0) sum / count else 0.5
    }

    private fun trimTransparentPadding(bitmap: Bitmap): Bitmap {
        if (!bitmap.hasAlpha()) return bitmap
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 4 || h <= 4) return bitmap
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        var minX = w
        var minY = h
        var maxX = -1
        var maxY = -1
        for (y in 0 until h) {
            val rowOffset = y * w
            for (x in 0 until w) {
                if ((pixels[rowOffset + x] ushr 24) > 12) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        if (maxX < minX || maxY < minY) return bitmap
        val trimW = maxX - minX + 1
        val trimH = maxY - minY + 1
        if (trimW < 16 || trimH < 16) return bitmap
        if (minX <= 2 && minY <= 2 && maxX >= w - 3 && maxY >= h - 3) return bitmap
        return Bitmap.createBitmap(bitmap, minX, minY, trimW, trimH)
    }

    private fun hasAnyTransparentPixels(bitmap: Bitmap): Boolean {
        if (!bitmap.hasAlpha()) return false
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return false
        val stepX = maxOf(1, w / 8)
        val stepY = maxOf(1, h / 8)
        for (y in 0 until h step stepY) {
            for (x in 0 until w step stepX) {
                if (Color.alpha(bitmap.getPixel(x, y)) < 245) {
                    return true
                }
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

    private fun pickBestPiCandidate(
        cleanedPs: String,
        results: List<LogoSearchResult>,
    ): LogoSearchResult? {
        if (results.isEmpty()) return null
        val psAlnum = sanitizeAlnumUpper(cleanedPs)
        return results
            .filter { isValidHttpUrl(it.imageUrl) }
            .maxByOrNull { item ->
                var score = item.votes
                if (psAlnum.isNotEmpty() && item.imageUrl.contains("_$psAlnum.", ignoreCase = true)) {
                    score += 50000
                }
                score
            }
    }

    private data class PiCountryContext(
        val ituCandidates: List<String>,
        val gccCandidates: List<String>,
    )

    private fun resolveCountryContext(pi: Int, ecc: Int, countryIndex: Int): PiCountryContext {
        val piNibble = (pi ushr 12) and 0xF
        val nibbleHex = Integer.toHexString(piNibble).lowercase(Locale.US)
        val itus = LinkedHashSet<String>()
        val gccs = LinkedHashSet<String>()

        if (ecc in 1..0xFF) {
            val eccHex = String.format(Locale.US, "%02x", ecc)
            gccs.add("$nibbleHex$eccHex")
            ETSI_ECC_PI_TO_ITU[eccHex to piNibble]?.let { itus.add(it) }
        }

        COUNTRY_INDEX_TO_ITU_ECC[countryIndex]?.let { (itu, defaultEcc) ->
            itus.add(itu)
            if (defaultEcc.isNotEmpty()) {
                gccs.add("$nibbleHex$defaultEcc")
            }
        }

        val isGenericEuropeOrUser = countryIndex == FmSharedPreferences.REGIONAL_BAND_EUROPE ||
            countryIndex == FmSharedPreferences.REGIONAL_BAND_USER_DEFINED ||
            countryIndex !in COUNTRY_INDEX_TO_ITU_ECC

        // Locale fallback when band is generic (avoid letting en-US override European 50us band)
        if (isGenericEuropeOrUser) {
            val localeCountry = Locale.getDefault().country.uppercase(Locale.US)
            val skipRegion2Locale = countryIndex == FmSharedPreferences.REGIONAL_BAND_EUROPE &&
                localeCountry in setOf("US", "CA", "AU", "NZ")
            if (!skipRegion2Locale) {
                LOCALE_TO_ITU_ECC[localeCountry]?.let { (itu, localeEcc) ->
                    itus.add(itu)
                    gccs.add("$nibbleHex$localeEcc")
                }
            }
            // Also include ETSI PI-nibble regional candidates and their default GCCs
            PI_NIBBLE_DEFAULT_ITUS[piNibble]?.forEach { candidateItu ->
                itus.add(candidateItu)
                ITU_TO_DEFAULT_ECC[candidateItu]?.let { defaultEcc ->
                    gccs.add("$nibbleHex$defaultEcc")
                }
            }
        }
        return PiCountryContext(itus.toList(), gccs.toList())
    }

    private fun formatPiHex(pi: Int): String =
        String.format(Locale.US, "%04X", pi and 0xFFFF)

    private fun parseHexPiOrNull(raw: String): Int? {
        val cleaned = raw.trim().removePrefix("0x").removePrefix("0X")
        if (cleaned.length != 4 || !cleaned.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
            return null
        }
        return cleaned.toIntOrNull(16)?.takeIf { it in 1..0xFFFF }
    }

    private fun sanitizeAlnumUpper(raw: String): String =
        raw.uppercase(Locale.US).filter { it in 'A'..'Z' || it in '0'..'9' }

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

    private fun httpGetString(endpoint: String): String? =
        httpGetText(endpoint, accept = "application/json")

    private fun httpGetText(endpoint: String, accept: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 7000
                requestMethod = "GET"
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", accept)
            }
            if (conn.responseCode in 200..299) {
                conn.inputStream.bufferedReader().use { it.readText() }
            } else {
                null
            }
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private suspend fun downloadBitmap(urlStr: String): Bitmap? {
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
            val contentType = conn.contentType?.lowercase(Locale.US).orEmpty()
            val bytes = conn.inputStream.use { it.readBytes() }
            if (bytes.isEmpty()) return null
            val isSvg = urlStr.substringBefore('?').endsWith(".svg", ignoreCase = true) ||
                contentType.contains("svg") ||
                looksLikeSvg(bytes)
            if (isSvg) {
                renderSvgBytesToBitmap(bytes, MAX_LOGO_SIZE_PX)
            } else {
                decodeRasterBytes(bytes, MAX_LOGO_SIZE_PX, minDimension = 24)
            }
        } catch (e: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private suspend fun decodeImageBytes(bytes: ByteArray, maxDim: Int): Bitmap? {
        if (bytes.isEmpty()) return null
        return if (looksLikeSvg(bytes)) {
            renderSvgBytesToBitmap(bytes, maxDim)
        } else {
            decodeRasterBytes(bytes, maxDim, minDimension = 1)
        }
    }

    private fun decodeRasterBytes(bytes: ByteArray, maxDim: Int, minDimension: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth < minDimension || bounds.outHeight < minDimension) return null
        val opts = BitmapFactory.Options().apply {
            inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxDim)
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    private fun looksLikeSvg(bytes: ByteArray): Boolean {
        val headerLen = min(bytes.size, 512)
        val prefix = String(bytes, 0, headerLen, StandardCharsets.UTF_8).lowercase(Locale.US)
        return prefix.contains("<svg")
    }

    private fun injectMissingSvgViewBox(svgText: String): String {
        val svgStart = SVG_OPEN_TAG_REGEX.find(svgText) ?: return svgText
        val tag = svgStart.value
        if (tag.contains("viewBox", ignoreCase = true)) return svgText
        val widthMatch = SVG_WIDTH_ATTR_REGEX.find(tag) ?: return svgText
        val heightMatch = SVG_HEIGHT_ATTR_REGEX.find(tag) ?: return svgText
        val w = widthMatch.groupValues[1].toDoubleOrNull()?.takeIf { it > 0.0 } ?: return svgText
        val h = heightMatch.groupValues[1].toDoubleOrNull()?.takeIf { it > 0.0 } ?: return svgText
        val patchedTag = tag.replaceFirst("<svg", "<svg viewBox=\"0 0 $w $h\"", ignoreCase = true)
        return svgText.substring(0, svgStart.range.first) + patchedTag + svgText.substring(svgStart.range.last + 1)
    }

    private suspend fun renderSvgBytesToBitmap(bytes: ByteArray, sizePx: Int): Bitmap? {
        val rawText = String(bytes, StandardCharsets.UTF_8)
        val svgStartIdx = rawText.indexOf("<svg", ignoreCase = true)
        if (svgStartIdx < 0) return null
        val cleanSvg = injectMissingSvgViewBox(rawText.substring(svgStartIdx))
        val html = """
            <!DOCTYPE html>
            <html>
            <head>
            <meta name="viewport" content="width=device-width,initial-scale=1.0,user-scalable=no">
            <style>
              html, body {
                margin: 0;
                padding: 0;
                width: 100%;
                height: 100%;
                background: transparent;
                overflow: hidden;
                display: flex;
                align-items: center;
                justify-content: center;
              }
              svg {
                width: 92vw;
                height: 92vh;
                max-width: 92vw;
                max-height: 92vh;
                display: block;
              }
            </style>
            </head>
            <body>$cleanSvg</body>
            </html>
        """.trimIndent()

        return svgRenderMutex.withLock {
            withTimeoutOrNull(8500L) {
                withContext(Dispatchers.Main.immediate) {
                    if (!slowWholeDocEnabled) {
                        slowWholeDocEnabled = true
                        runCatching { WebView.enableSlowWholeDocumentDraw() }
                    }
                    suspendCancellableCoroutine { cont ->
                        var webView: WebView? = null
                        var presentation: Presentation? = null
                        var virtualDisplay: VirtualDisplay? = null
                        var imageReader: ImageReader? = null
                        var finished = false

                        fun cleanupViews() {
                            val wv = webView
                            webView = null
                            if (wv != null) {
                                runCatching {
                                    wv.stopLoading()
                                    (wv.parent as? ViewGroup)?.removeView(wv)
                                    wv.destroy()
                                }
                            }
                            runCatching { presentation?.dismiss() }
                            presentation = null
                            runCatching { virtualDisplay?.release() }
                            virtualDisplay = null
                            runCatching { imageReader?.close() }
                            imageReader = null
                        }

                        fun complete(result: Bitmap?) {
                            if (finished) return
                            finished = true
                            cleanupViews()
                            if (result == null) {
                                Log.w(TAG, "SVG rasterization returned empty/null bitmap")
                            }
                            if (cont.isActive) {
                                cont.resume(result)
                            }
                        }

                        cont.invokeOnCancellation {
                            val hasResources = webView != null || presentation != null || virtualDisplay != null
                            if (hasResources) {
                                if (Looper.myLooper() == Looper.getMainLooper()) {
                                    cleanupViews()
                                } else {
                                    webView?.post { cleanupViews() }
                                }
                            }
                        }

                        try {
                            val activeActivity = resumedActivityRef?.get()?.takeIf {
                                !it.isFinishing && !it.isDestroyed
                            }
                            val decor = activeActivity?.window?.decorView as? ViewGroup

                            val webContext: Context = if (decor != null) {
                                activeActivity
                            } else {
                                val dm = appContext.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
                                val reader = ImageReader.newInstance(sizePx, sizePx, PixelFormat.RGBA_8888, 2)
                                val vd = dm.createVirtualDisplay(
                                    "PixelFmSvgRenderer",
                                    sizePx,
                                    sizePx,
                                    DisplayMetrics.DENSITY_DEFAULT,
                                    reader.surface,
                                    DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY,
                                )
                                imageReader = reader
                                virtualDisplay = vd
                                appContext.createDisplayContext(vd.display)
                            }

                            val wv = WebView(webContext).apply {
                                setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                                setBackgroundColor(Color.TRANSPARENT)
                                isClickable = false
                                isFocusable = false
                                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                                settings.javaScriptEnabled = false
                                settings.blockNetworkLoads = true
                                settings.loadsImagesAutomatically = true
                                settings.allowFileAccess = false
                                settings.allowContentAccess = false
                            }
                            webView = wv

                            if (decor != null) {
                                wv.translationX = -10000f
                                wv.translationY = -10000f
                                decor.addView(wv, FrameLayout.LayoutParams(sizePx, sizePx))
                            } else {
                                val pres = Presentation(webContext, virtualDisplay!!.display)
                                val container = FrameLayout(webContext)
                                container.addView(wv, FrameLayout.LayoutParams(sizePx, sizePx))
                                pres.setContentView(container)
                                pres.show()
                                presentation = pres
                            }

                            fun captureWithRetry(attempt: Int) {
                                if (finished) return
                                val currentWv = webView ?: return
                                if (currentWv.width != sizePx || currentWv.height != sizePx) {
                                    currentWv.measure(
                                        View.MeasureSpec.makeMeasureSpec(sizePx, View.MeasureSpec.EXACTLY),
                                        View.MeasureSpec.makeMeasureSpec(sizePx, View.MeasureSpec.EXACTLY),
                                    )
                                    currentWv.layout(0, 0, sizePx, sizePx)
                                }
                                val out = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
                                val canvas = Canvas(out)
                                currentWv.draw(canvas)
                                if (hasVisiblePixels(out)) {
                                    complete(out)
                                } else {
                                    out.recycle()
                                    if (attempt >= 5) {
                                        complete(null)
                                    } else {
                                        currentWv.postDelayed({ captureWithRetry(attempt + 1) }, 180L)
                                    }
                                }
                            }

                            wv.webViewClient = object : WebViewClient() {
                                override fun shouldInterceptRequest(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                ): WebResourceResponse? {
                                    val reqUrl = request?.url?.toString().orEmpty()
                                    return if (reqUrl.startsWith("https://localhost/", ignoreCase = true) ||
                                        reqUrl.startsWith("data:", ignoreCase = true)
                                    ) {
                                        null
                                    } else {
                                        WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                                    }
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    val currentWv = webView ?: return
                                    currentWv.postVisualStateCallback(
                                        1L,
                                        object : WebView.VisualStateCallback() {
                                            override fun onComplete(requestId: Long) {
                                                currentWv.postDelayed({ captureWithRetry(0) }, 60L)
                                            }
                                        },
                                    )
                                    currentWv.postDelayed({
                                        if (!finished) captureWithRetry(1)
                                    }, 350L)
                                }
                            }
                            wv.loadDataWithBaseURL("https://localhost/", html, "text/html", "UTF-8", null)
                        } catch (e: Exception) {
                            Log.w(TAG, "WebView SVG rasterization failed: ${e.message}")
                            complete(null)
                        }
                    }
                }
            }
        }
    }

    private fun hasVisiblePixels(bitmap: Bitmap): Boolean {
        val w = bitmap.width
        val h = bitmap.height
        val step = 12
        for (y in 0 until h step step) {
            for (x in 0 until w step step) {
                if (Color.alpha(bitmap.getPixel(x, y)) > 8) return true
            }
        }
        return false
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
        private const val NOTIF_BG_WIDTH_PX = 1050
        private const val NOTIF_BG_HEIGHT_PX = 500
        private const val AUTO_FETCH_DEBOUNCE_MS = 1200L
        private const val ITU_INDEX_CACHE_MS = 30 * 60 * 1000L

        private val SUPPORTED_LOGO_EXTS = setOf("png", "svg", "webp", "jpg", "jpeg")
        private val HREF_PATTERN = java.util.regex.Pattern.compile(
            """<a\s+[^>]*href\s*=\s*["']([^"'?#]+)["']""",
            java.util.regex.Pattern.CASE_INSENSITIVE,
        )
        private val SVG_OPEN_TAG_REGEX = Regex("""<svg\b[^>]*>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val SVG_WIDTH_ATTR_REGEX = Regex("""\bwidth\s*=\s*["']\s*([0-9]+(?:\.[0-9]+)?)(?:px)?\s*["']""", RegexOption.IGNORE_CASE)
        private val SVG_HEIGHT_ATTR_REGEX = Regex("""\bheight\s*=\s*["']\s*([0-9]+(?:\.[0-9]+)?)(?:px)?\s*["']""", RegexOption.IGNORE_CASE)

        private val ITU_TO_DEFAULT_ECC = mapOf(
            "POL" to "e2",
            "D" to "e0",
            "AUT" to "e0",
            "SUI" to "e1",
            "CZE" to "e2",
            "SVK" to "e2",
            "F" to "e1",
            "G" to "e1",
            "IRL" to "e3",
            "I" to "e0",
            "E" to "e2",
            "POR" to "e4",
            "HOL" to "e3",
            "BEL" to "e0",
            "DNK" to "e1",
            "NOR" to "e2",
            "S" to "e3",
            "FIN" to "e1",
            "GRC" to "e1",
            "HNG" to "e0",
            "ROU" to "e1",
            "BUL" to "e1",
            "HRV" to "e3",
            "SVN" to "e4",
            "SRB" to "e2",
            "UKR" to "e4",
            "RUS" to "e0",
            "TUR" to "e3",
        )

        private val DOH_ENDPOINTS = listOf(
            "https://dns.google/resolve",
            "https://cloudflare-dns.com/dns-query",
        )

        private val RADIO_BROWSER_HOSTS = listOf(
            "de1.api.radio-browser.info",
            "fr1.api.radio-browser.info",
            "nl1.api.radio-browser.info",
            "at1.api.radio-browser.info",
        )

        private val COUNTRY_INDEX_TO_ITU_ECC = mapOf(
            FmSharedPreferences.REGIONAL_BAND_NORTH_AMERICA to ("USA" to "a0"),
            FmSharedPreferences.REGIONAL_BAND_AUSTRALIA to ("AUS" to "f0"),
            FmSharedPreferences.REGIONAL_BAND_AUSTRIA to ("AUT" to "e0"),
            FmSharedPreferences.REGIONAL_BAND_BELGIUM to ("BEL" to "e0"),
            FmSharedPreferences.REGIONAL_BAND_BRAZIL to ("B" to "a2"),
            FmSharedPreferences.REGIONAL_BAND_CZECH to ("CZE" to "e2"),
            FmSharedPreferences.REGIONAL_BAND_DENMARK to ("DNK" to "e1"),
            FmSharedPreferences.REGIONAL_BAND_FINLAND to ("FIN" to "e1"),
            FmSharedPreferences.REGIONAL_BAND_FRANCE to ("F" to "e1"),
            FmSharedPreferences.REGIONAL_BAND_GERMANY to ("D" to "e0"),
            FmSharedPreferences.REGIONAL_BAND_GREECE to ("GRC" to "e1"),
            FmSharedPreferences.REGIONAL_BAND_INDIA to ("IND" to "f2"),
            FmSharedPreferences.REGIONAL_BAND_IRELAND to ("IRL" to "e3"),
            FmSharedPreferences.REGIONAL_BAND_ITALY to ("I" to "e0"),
            FmSharedPreferences.REGIONAL_BAND_KOREA to ("KOR" to "f1"),
            FmSharedPreferences.REGIONAL_BAND_MEXICO to ("MEX" to "a5"),
            FmSharedPreferences.REGIONAL_BAND_NETHERLANDS to ("HOL" to "e3"),
            FmSharedPreferences.REGIONAL_BAND_NEWZEALAND to ("NZL" to "f9"),
            FmSharedPreferences.REGIONAL_BAND_NORWAY to ("NOR" to "e2"),
            FmSharedPreferences.REGIONAL_BAND_POLAND to ("POL" to "e2"),
            FmSharedPreferences.REGIONAL_BAND_PORTUGAL to ("POR" to "e4"),
            FmSharedPreferences.REGIONAL_BAND_RUSSIA to ("RUS" to "e0"),
            FmSharedPreferences.REGIONAL_BAND_SLOVAKIA to ("SVK" to "e2"),
            FmSharedPreferences.REGIONAL_BAND_SPAIN to ("E" to "e2"),
            FmSharedPreferences.REGIONAL_BAND_SWITZERLAND to ("SUI" to "e1"),
            FmSharedPreferences.REGIONAL_BAND_SWEDEN to ("S" to "e3"),
            FmSharedPreferences.REGIONAL_BAND_TURKEY to ("TUR" to "e3"),
            FmSharedPreferences.REGIONAL_BAND_UNITEDKINGDOM to ("G" to "e1"),
            FmSharedPreferences.REGIONAL_BAND_UNITED_STATES to ("USA" to "a0"),
        )

        private val LOCALE_TO_ITU_ECC = mapOf(
            "PL" to ("POL" to "e2"),
            "DE" to ("D" to "e0"),
            "AT" to ("AUT" to "e0"),
            "CH" to ("SUI" to "e1"),
            "CZ" to ("CZE" to "e2"),
            "SK" to ("SVK" to "e2"),
            "FR" to ("F" to "e1"),
            "GB" to ("G" to "e1"),
            "UK" to ("G" to "e1"),
            "IE" to ("IRL" to "e3"),
            "IT" to ("I" to "e0"),
            "ES" to ("E" to "e2"),
            "PT" to ("POR" to "e4"),
            "NL" to ("HOL" to "e3"),
            "BE" to ("BEL" to "e0"),
            "DK" to ("DNK" to "e1"),
            "NO" to ("NOR" to "e2"),
            "SE" to ("S" to "e3"),
            "FI" to ("FIN" to "e1"),
            "GR" to ("GRC" to "e1"),
            "HU" to ("HNG" to "e0"),
            "RO" to ("ROU" to "e1"),
            "BG" to ("BUL" to "e1"),
            "HR" to ("HRV" to "e3"),
            "SI" to ("SVN" to "e4"),
            "RS" to ("SRB" to "e2"),
            "UA" to ("UKR" to "e4"),
            "RU" to ("RUS" to "e0"),
            "TR" to ("TUR" to "e3"),
            "AU" to ("AUS" to "f0"),
            "NZ" to ("NZL" to "f9"),
            "US" to ("USA" to "a0"),
            "CA" to ("CAN" to "a1"),
        )

        private val ETSI_ECC_PI_TO_ITU = mapOf(
            // E0
            ("e0" to 0x1) to "D", ("e0" to 0xD) to "D", ("e0" to 0x2) to "ALG",
            ("e0" to 0x3) to "AND", ("e0" to 0x4) to "ISR", ("e0" to 0x5) to "I",
            ("e0" to 0x6) to "BEL", ("e0" to 0x7) to "RUS", ("e0" to 0x9) to "ALB",
            ("e0" to 0xA) to "AUT", ("e0" to 0xB) to "HNG", ("e0" to 0xC) to "MLT",
            ("e0" to 0xF) to "EGY",
            // E1
            ("e1" to 0x1) to "GRC", ("e1" to 0x2) to "CYP", ("e1" to 0x3) to "SMR",
            ("e1" to 0x4) to "SUI", ("e1" to 0x5) to "JOR", ("e1" to 0x6) to "FIN",
            ("e1" to 0x7) to "LUX", ("e1" to 0x8) to "BUL", ("e1" to 0x9) to "DNK",
            ("e1" to 0xC) to "G", ("e1" to 0xD) to "LBY", ("e1" to 0xE) to "ROU",
            ("e1" to 0xF) to "F",
            // E2
            ("e2" to 0x1) to "MRC", ("e2" to 0x2) to "CZE", ("e2" to 0x3) to "POL",
            ("e2" to 0x4) to "CVA", ("e2" to 0x5) to "SVK", ("e2" to 0x7) to "TUN",
            ("e2" to 0x8) to "POR", ("e2" to 0x9) to "LIE", ("e2" to 0xA) to "ISL",
            ("e2" to 0xB) to "MCO", ("e2" to 0xC) to "LTU", ("e2" to 0xD) to "SRB",
            ("e2" to 0xE) to "E", ("e2" to 0xF) to "NOR",
            // E3
            ("e3" to 0x1) to "MNE", ("e3" to 0x2) to "IRL", ("e3" to 0x3) to "TUR",
            ("e3" to 0x8) to "HOL", ("e3" to 0x9) to "LVA", ("e3" to 0xA) to "LBN",
            ("e3" to 0xB) to "AZE", ("e3" to 0xC) to "HRV", ("e3" to 0xE) to "S",
            ("e3" to 0xF) to "BLR",
            // E4
            ("e4" to 0x1) to "MDA", ("e4" to 0x2) to "EST", ("e4" to 0x3) to "MKD",
            ("e4" to 0x6) to "UKR", ("e4" to 0x8) to "POR", ("e4" to 0x9) to "SVN",
            ("e4" to 0xA) to "ARM", ("e4" to 0xC) to "GEO", ("e4" to 0xF) to "BIH",
        )

        private val PI_NIBBLE_DEFAULT_ITUS = mapOf(
            0x3 to listOf("POL", "TUR"),
            0x2 to listOf("CZE", "IRL"),
            0x5 to listOf("I", "SVK"),
            0xC to listOf("G", "HRV"),
            0xD to listOf("D", "SRB"),
            0xF to listOf("F", "NOR"),
            0xE to listOf("E", "S"),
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

