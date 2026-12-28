package com.pixel.fmradio.data

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.pixel.fmradio.widget.FmWidgetManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

class StationRepository private constructor(private val appContext: Context) {

    private val lock = Any()
    private val diskExecutor = Executors.newSingleThreadScheduledExecutor()
    private var pendingSaveTask: ScheduledFuture<*>? = null
    private var hasPendingSave: Boolean = false
    private val stationsFile = File(appContext.filesDir, "pixel_fm_stations.json")
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences("pixel_fm_settings", Context.MODE_PRIVATE)

    private val _stationsMap = MutableStateFlow<Map<Int, RadioStation>>(emptyMap())
    val stationsMapFlow: StateFlow<Map<Int, RadioStation>> = _stationsMap.asStateFlow()

    private val changeListeners = CopyOnWriteArrayList<Runnable>()

    init {
        loadFromDisk()
    }

    fun addChangeListener(listener: Runnable) {
        changeListeners.addIfAbsent(listener)
    }

    fun removeChangeListener(listener: Runnable) {
        changeListeners.remove(listener)
    }

    private fun notifyListeners() {
        for (listener in changeListeners) {
            listener.run()
        }
    }

    fun isAutoFetchLogos(): Boolean = prefs.getBoolean(KEY_AUTO_FETCH_LOGOS, true)

    fun setAutoFetchLogos(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_FETCH_LOGOS, enabled).apply()
        notifyListeners()
    }

    fun isRdsEnabled(): Boolean = prefs.getBoolean(KEY_RDS_ENABLED, true)

    fun setRdsEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_RDS_ENABLED, enabled).apply()
        notifyListeners()
    }

    fun getStation(freqKhz: Int): RadioStation? = _stationsMap.value[freqKhz]

    fun getAllStations(): List<RadioStation> =
        _stationsMap.value.values.sortedBy { it.frequencyKhz }

    fun getFavorites(): List<RadioStation> =
        _stationsMap.value.values.filter { it.isFavorite }.sortedBy { it.frequencyKhz }

    fun isFavorite(freqKhz: Int): Boolean = _stationsMap.value[freqKhz]?.isFavorite == true

    fun toggleFavorite(freqKhz: Int): Boolean {
        var newState = false
        synchronized(lock) {
            val current = _stationsMap.value.toMutableMap()
            val existing = current[freqKhz] ?: RadioStation(frequencyKhz = freqKhz)
            newState = !existing.isFavorite
            current[freqKhz] = existing.copy(
                isFavorite = newState,
                lastUpdatedMs = System.currentTimeMillis(),
            )
            _stationsMap.value = current
            saveToDiskLocked(current)
        }
        notifyListeners()
        FmWidgetManager.updateAllWidgets(appContext)
        return newState
    }

    fun renameStation(freqKhz: Int, name: String) {
        synchronized(lock) {
            val current = _stationsMap.value.toMutableMap()
            val existing = current[freqKhz] ?: RadioStation(frequencyKhz = freqKhz)
            current[freqKhz] = existing.copy(
                customName = name.trim(),
                lastUpdatedMs = System.currentTimeMillis(),
            )
            _stationsMap.value = current
            saveToDiskLocked(current)
        }
        notifyListeners()
        FmWidgetManager.updateAllWidgets(appContext)
    }

    fun updateRdsMetadata(
        freqKhz: Int,
        ps: String?,
        rt: String?,
        pty: Int,
        pi: Int,
    ) {
        if (freqKhz <= 0) return
        val cleanPs = ps?.trim()?.takeIf { it.isNotEmpty() }
        val cleanRt = rt?.trim()?.takeIf { it.isNotEmpty() }
        val validPty = if (pty in 1..31) pty else 0
        val validPi = if (pi in 1..0xFFFF) pi else 0
        synchronized(lock) {
            val current = _stationsMap.value.toMutableMap()
            val existing = current[freqKhz]
            if (existing == null && cleanPs == null && cleanRt == null && validPi == 0) {
                return
            }
            val base = existing ?: RadioStation(frequencyKhz = freqKhz)
            val nextPs = cleanPs ?: base.rdsPs
            val nextRt = cleanRt ?: base.rdsRt
            val nextPty = if (validPty != 0) validPty else if (base.pty in 0..31) base.pty else 0
            val nextPi = if (validPi != 0) validPi else if (base.pi in 1..0xFFFF) base.pi else 0
            val durableChanged = existing == null ||
                nextPs != base.rdsPs ||
                nextPty != base.pty ||
                nextPi != base.pi
            val rtChanged = nextRt != base.rdsRt
            if (!durableChanged && !rtChanged) return

            val updated = base.copy(
                rdsPs = nextPs,
                rdsRt = nextRt,
                pty = nextPty,
                pi = nextPi,
                lastUpdatedMs = if (durableChanged) System.currentTimeMillis() else base.lastUpdatedMs,
            )
            current[freqKhz] = updated
            _stationsMap.value = current
            if (durableChanged) {
                scheduleDebouncedSaveLocked()
            }
        }
    }

    fun mergeScannedStations(frequencies: List<Int>) {
        if (frequencies.isEmpty()) return
        synchronized(lock) {
            val current = _stationsMap.value.toMutableMap()
            var changed = false
            for (freq in frequencies) {
                if (freq > 0 && !current.containsKey(freq)) {
                    current[freq] = RadioStation(
                        frequencyKhz = freq,
                        lastUpdatedMs = System.currentTimeMillis(),
                    )
                    changed = true
                }
            }
            if (changed) {
                _stationsMap.value = current
                saveToDiskLocked(current)
            }
        }
        notifyListeners()
        FmWidgetManager.updateAllWidgets(appContext)
    }

    fun deleteStation(freqKhz: Int) {
        synchronized(lock) {
            val current = _stationsMap.value.toMutableMap()
            val removed = current.remove(freqKhz)
            if (removed != null) {
                removed.logoPath?.let { path ->
                    runCatching { File(path).delete() }
                }
                _stationsMap.value = current
                saveToDiskLocked(current)
            }
        }
        notifyListeners()
        FmWidgetManager.updateAllWidgets(appContext)
    }

    fun clearNonFavorites() {
        synchronized(lock) {
            val current = _stationsMap.value.toMutableMap()
            val iterator = current.entries.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next()
                if (!entry.value.isFavorite) {
                    entry.value.logoPath?.let { path ->
                        runCatching { File(path).delete() }
                    }
                    iterator.remove()
                }
            }
            _stationsMap.value = current
            saveToDiskLocked(current)
        }
        notifyListeners()
    }

    fun clearAll() {
        synchronized(lock) {
            for (station in _stationsMap.value.values) {
                station.logoPath?.let { path ->
                    runCatching { File(path).delete() }
                }
            }
            _stationsMap.value = emptyMap()
            saveToDiskLocked(emptyMap())
        }
        notifyListeners()
    }

    fun setStationLogo(
        freqKhz: Int,
        logoPath: String?,
        isCustom: Boolean,
        queryUsed: String = "",
    ) {
        synchronized(lock) {
            val current = _stationsMap.value.toMutableMap()
            val existing = current[freqKhz] ?: RadioStation(frequencyKhz = freqKhz)
            current[freqKhz] = existing.copy(
                logoPath = logoPath,
                isCustomLogo = isCustom,
                lastLogoQuery = if (logoPath == null) "" else queryUsed.ifEmpty { existing.lastLogoQuery },
                lastUpdatedMs = System.currentTimeMillis(),
            )
            _stationsMap.value = current
            saveToDiskLocked(current)
        }
        notifyListeners()
    }

    private fun loadFromDisk() {
        synchronized(lock) {
            if (!stationsFile.exists()) return
            try {
                val jsonText = stationsFile.readText()
                val array = JSONArray(jsonText)
                val map = LinkedHashMap<Int, RadioStation>()
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    val freq = obj.optInt("frequencyKhz", 0)
                    if (freq <= 0) continue
                    val logoPath = obj.optString("logoPath", "").takeIf {
                        it.isNotEmpty() && File(it).exists()
                    }
                    val rawPty = obj.optInt("pty", 0)
                    val rawPi = obj.optInt("pi", 0)
                    map[freq] = RadioStation(
                        frequencyKhz = freq,
                        customName = obj.optString("customName", ""),
                        rdsPs = obj.optString("rdsPs", ""),
                        rdsRt = obj.optString("rdsRt", ""),
                        pty = if (rawPty in 0..31) rawPty else 0,
                        pi = if (rawPi in 1..0xFFFF) rawPi else 0,
                        isFavorite = obj.optBoolean("isFavorite", false),
                        logoPath = logoPath,
                        isCustomLogo = obj.optBoolean("isCustomLogo", false) && logoPath != null,
                        lastLogoQuery = obj.optString("lastLogoQuery", ""),
                        lastUpdatedMs = obj.optLong("lastUpdatedMs", 0L),
                    )
                }
                _stationsMap.value = map
            } catch (e: Exception) {
                Log.e(TAG, "Failed to load stations JSON", e)
            }
        }
    }

    fun flushPendingSaves() {
        val snapshot: List<RadioStation>
        synchronized(lock) {
            if (!hasPendingSave) return
            hasPendingSave = false
            pendingSaveTask?.cancel(false)
            pendingSaveTask = null
            snapshot = _stationsMap.value.values.sortedBy { it.frequencyKhz }
        }
        diskExecutor.execute {
            writeSnapshotToDisk(snapshot)
        }
    }

    private fun scheduleDebouncedSaveLocked() {
        hasPendingSave = true
        pendingSaveTask?.cancel(false)
        pendingSaveTask = diskExecutor.schedule({
            val snapshot: List<RadioStation>?
            synchronized(lock) {
                if (!hasPendingSave) {
                    snapshot = null
                } else {
                    hasPendingSave = false
                    pendingSaveTask = null
                    snapshot = _stationsMap.value.values.sortedBy { it.frequencyKhz }
                }
            }
            if (snapshot != null) {
                writeSnapshotToDisk(snapshot)
            }
        }, RDS_SAVE_DEBOUNCE_MS, TimeUnit.MILLISECONDS)
    }

    private fun saveToDiskLocked(map: Map<Int, RadioStation>) {
        hasPendingSave = false
        pendingSaveTask?.cancel(false)
        pendingSaveTask = null
        val snapshot = map.values.sortedBy { it.frequencyKhz }
        diskExecutor.execute {
            writeSnapshotToDisk(snapshot)
        }
    }

    private fun writeSnapshotToDisk(snapshot: List<RadioStation>) {
        synchronized(diskExecutor) {
            try {
                val array = JSONArray()
                for (station in snapshot) {
                    val obj = JSONObject()
                    obj.put("frequencyKhz", station.frequencyKhz)
                    obj.put("customName", station.customName)
                    obj.put("rdsPs", station.rdsPs)
                    obj.put("rdsRt", station.rdsRt)
                    obj.put("pty", station.pty)
                    obj.put("pi", station.pi)
                    obj.put("isFavorite", station.isFavorite)
                    obj.put("logoPath", station.logoPath ?: "")
                    obj.put("isCustomLogo", station.isCustomLogo)
                    obj.put("lastLogoQuery", station.lastLogoQuery)
                    obj.put("lastUpdatedMs", station.lastUpdatedMs)
                    array.put(obj)
                }
                val tmpFile = File(appContext.filesDir, "pixel_fm_stations.json.tmp")
                tmpFile.writeText(array.toString())
                if (!tmpFile.renameTo(stationsFile)) {
                    stationsFile.writeText(array.toString())
                    tmpFile.delete()
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to save stations JSON", e)
            }
        }
    }

    companion object {
        private const val TAG = "StationRepository"
        private const val KEY_AUTO_FETCH_LOGOS = "auto_fetch_logos"
        private const val KEY_RDS_ENABLED = "rds_enabled"
        private const val RDS_SAVE_DEBOUNCE_MS = 10_000L

        @Volatile
        private var instance: StationRepository? = null

        fun init(context: Context) {
            if (instance == null) {
                synchronized(this) {
                    if (instance == null) {
                        instance = StationRepository(context.applicationContext)
                    }
                }
            }
        }

        fun getInstance(context: Context): StationRepository {
            init(context)
            return instance!!
        }
    }
}

