package com.pixel.fmradio.ui

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Bitmap
import android.net.Uri
import android.os.IBinder
import android.os.RemoteException
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pixel.fmradio.FMRadioService
import com.pixel.fmradio.FmSharedPreferences
import com.pixel.fmradio.IFMRadioService
import com.pixel.fmradio.IFMRadioServiceCallbacks
import com.pixel.fmradio.PresetStation
import com.pixel.fmradio.data.FmUiState
import com.pixel.fmradio.data.LogoSearchResult
import com.pixel.fmradio.data.RdsInfo
import com.pixel.fmradio.data.RadioStation
import com.pixel.fmradio.data.StationLogoManager
import com.pixel.fmradio.data.StationPaletteColors
import com.pixel.fmradio.data.StationRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class PixelFmViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val repository = StationRepository.getInstance(appContext)
    private val logoManager = StationLogoManager.getInstance(appContext)
    private val prefs = FmSharedPreferences(appContext)

    private val _uiState = MutableStateFlow(
        FmUiState(
            tunedFrequencyKhz = FmSharedPreferences.getTunedFrequency(),
            minFrequencyKhz = FmSharedPreferences.getLowerLimit(),
            maxFrequencyKhz = FmSharedPreferences.getUpperLimit(),
            stepSizeKhz = FmSharedPreferences.getFrequencyStepSize(),
            rdsEnabled = repository.isRdsEnabled(),
            autoAfEnabled = FmSharedPreferences.getAutoAFSwitch(),
            autoFetchLogos = repository.isAutoFetchLogos(),
            stereoModeEnabled = FmSharedPreferences.getAudioOutputMode(),
            countryIndex = FmSharedPreferences.getCountry(),
            recordDurationIndex = recordDurationToIndex(FmSharedPreferences.getRecordDuration()),
        )
    )
    val uiState: StateFlow<FmUiState> = _uiState.asStateFlow()

    private val _currentLogoBitmap = MutableStateFlow<Bitmap?>(null)
    val currentLogoBitmap: StateFlow<Bitmap?> = _currentLogoBitmap.asStateFlow()

    private val _artworkPalette = MutableStateFlow<StationPaletteColors?>(null)
    val artworkPalette: StateFlow<StationPaletteColors?> = _artworkPalette.asStateFlow()

    private val _logoSearchResults = MutableStateFlow<List<LogoSearchResult>>(emptyList())
    val logoSearchResults: StateFlow<List<LogoSearchResult>> = _logoSearchResults.asStateFlow()

    private val _isSearchingLogos = MutableStateFlow(false)
    val isSearchingLogos: StateFlow<Boolean> = _isSearchingLogos.asStateFlow()

    private var service: IFMRadioService? = null
    private var isBound = false
    private var statusPollJob: Job? = null

    private val logoUpdatedListener: (Int) -> Unit = { freqKhz ->
        if (freqKhz == _uiState.value.tunedFrequencyKhz) {
            refreshCurrentLogoBitmap(freqKhz)
        }
        notifyServiceMetadataChanged()
    }

    private val serviceCallbacks = object : IFMRadioServiceCallbacks.Stub() {
        override fun onEnabled() {
            viewModelScope.launch(Dispatchers.Main) {
                syncFromService()
            }
        }

        override fun onDisabled() {
            viewModelScope.launch(Dispatchers.Main) {
                _uiState.update {
                    it.copy(
                        isFmOn = false,
                        isPlaying = false,
                        isMuted = false,
                        isSearching = false,
                        isScanning = false,
                        isRecording = false,
                        isSleepTimerActive = false,
                        sleepTimerTargetMs = 0L,
                        rdsInfo = RdsInfo(),
                    )
                }
            }
        }

        override fun onRadioReset() {
            viewModelScope.launch(Dispatchers.Main) {
                syncFromService()
            }
        }

        override fun onTuneStatusChanged() {
            viewModelScope.launch(Dispatchers.Main) {
                val freq = FmSharedPreferences.getTunedFrequency()
                _uiState.update {
                    it.copy(
                        tunedFrequencyKhz = freq,
                        rdsInfo = RdsInfo(rdsSupported = it.rdsInfo.rdsSupported),
                        currentStation = repository.getStation(freq),
                    )
                }
                refreshCurrentLogoBitmap(freq)
                refreshRdsFromService()
            }
        }

        override fun onProgramServiceChanged() {
            viewModelScope.launch(Dispatchers.Main) {
                refreshRdsFromService()
            }
        }

        override fun onRadioTextChanged() {
            viewModelScope.launch(Dispatchers.Main) {
                refreshRdsFromService()
            }
        }

        override fun onAlternateFrequencyChanged() {
            viewModelScope.launch(Dispatchers.Main) {
                syncFromService()
            }
        }

        override fun onSignalStrengthChanged() {
            viewModelScope.launch(Dispatchers.IO) {
                val rssi = runCatching { service?.rssi ?: 0 }.getOrDefault(0)
                _uiState.update { it.copy(rssi = rssi) }
            }
        }

        override fun onSearchComplete() {
            viewModelScope.launch(Dispatchers.Main) {
                val scanned = runCatching {
                    @Suppress("UNCHECKED_CAST")
                    service?.scannedFrequencies as? List<Int>
                }.getOrNull()
                if (!scanned.isNullOrEmpty()) {
                    repository.mergeScannedStations(scanned)
                }
                _uiState.update {
                    it.copy(isSearching = false, isScanning = false)
                }
                syncFromService()
                refreshRdsFromService()
            }
        }

        override fun onSearchListComplete() {
            viewModelScope.launch(Dispatchers.Main) {
                _uiState.update { it.copy(isSearching = false, isScanning = false) }
                syncFromService()
            }
        }

        override fun onMute(bMuted: Boolean) {
            viewModelScope.launch(Dispatchers.Main) {
                _uiState.update {
                    it.copy(
                        isMuted = bMuted,
                        isPlaying = it.isFmOn && !bMuted,
                    )
                }
            }
        }

        override fun onAudioUpdate(bStereo: Boolean) {
            viewModelScope.launch(Dispatchers.Main) {
                _uiState.update { it.copy(isStereo = bStereo) }
            }
        }

        override fun onStationRDSSupported(bRDSSupported: Boolean) {
            viewModelScope.launch(Dispatchers.Main) {
                _uiState.update {
                    it.copy(rdsInfo = it.rdsInfo.copy(rdsSupported = bRDSSupported))
                }
            }
        }

        override fun onRecordingStopped() {
            viewModelScope.launch(Dispatchers.Main) {
                _uiState.update { it.copy(isRecording = false, recordingStartTimeMs = 0L) }
            }
        }

        override fun onExtenRadioTextChanged() {
            viewModelScope.launch(Dispatchers.Main) {
                refreshRdsFromService()
            }
        }

        override fun onRecordingStarted() {
            viewModelScope.launch(Dispatchers.Main) {
                val startTime = runCatching { service?.recordingStartTime ?: 0L }.getOrDefault(0L)
                _uiState.update { it.copy(isRecording = true, recordingStartTimeMs = startTime) }
            }
        }

        override fun onSeekNextStation() {
            seekUp()
        }

        override fun onA2DPConnectionstateChanged(state: Boolean) {
            viewModelScope.launch(Dispatchers.Main) {
                _uiState.update { it.copy(isA2dpConnected = state) }
            }
        }

        override fun onFmAudioPathStarted() {
            viewModelScope.launch(Dispatchers.Main) {
                syncFromService()
            }
        }

        override fun onFmAudioPathStopped() {
            viewModelScope.launch(Dispatchers.Main) {
                syncFromService()
            }
        }

        override fun onExtenCountryCodeChanged() {
            viewModelScope.launch(Dispatchers.Main) {
                refreshRdsFromService()
            }
        }

        override fun getSigThCb(val_: Int, status: Int) {}
        override fun getChDetThCb(val_: Int, status: Int) {}
        override fun DefDataRdCb(val_: Int, status: Int) {}
        override fun getBlendCb(val_: Int, status: Int) {}
        override fun setChDetThCb(status: Int) {}
        override fun DefDataWrtCb(status: Int) {}
        override fun setBlendCb(status: Int) {}
        override fun getStationParamCb(val_: Int, status: Int) {}
        override fun getStationDbgParamCb(val_: Int, status: Int) {}
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val svc = IFMRadioService.Stub.asInterface(binder)
            service = svc
            try {
                svc.registerCallbacks(serviceCallbacks)
            } catch (e: RemoteException) {
                Log.e(TAG, "Failed registering callbacks", e)
            }
            _uiState.update { it.copy(isServiceConnected = true) }
            syncFromService()
            refreshRdsFromService()
            if (isUiActive) {
                startStatusPolling()
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
            statusPollJob?.cancel()
            _uiState.update { it.copy(isServiceConnected = false) }
        }
    }

    private var isUiActive: Boolean = false

    fun setUiActive(active: Boolean) {
        isUiActive = active
        if (active) {
            syncFromService()
            refreshRdsFromService()
            if (service != null) {
                startStatusPolling()
            }
        } else {
            statusPollJob?.cancel()
            statusPollJob = null
        }
    }

    init {
        logoManager.addLogoUpdatedListener(logoUpdatedListener)

        viewModelScope.launch {
            repository.stationsMapFlow.collect { map ->
                val sorted = map.values.sortedBy { it.frequencyKhz }
                val favs = sorted.filter { it.isFavorite }
                val tuned = _uiState.value.tunedFrequencyKhz
                _uiState.update {
                    it.copy(
                        stations = sorted,
                        favorites = favs,
                        currentStation = map[tuned],
                    )
                }
            }
        }

        refreshCurrentLogoBitmap(_uiState.value.tunedFrequencyKhz)
        bindToRadioService()
    }

    private fun bindToRadioService() {
        val intent = Intent(appContext, FMRadioService::class.java)
        isBound = appContext.bindService(intent, connection, Context.BIND_AUTO_CREATE)
    }

    private fun startStatusPolling() {
        statusPollJob?.cancel()
        statusPollJob = viewModelScope.launch(Dispatchers.IO) {
            while (true) {
                delay(5000L)
                val svc = service ?: continue
                try {
                    val fmOn = svc.isFmOn
                    val antenna = svc.isAntennaAvailable
                    val headset = svc.isWiredHeadsetAvailable
                    val muted = svc.isMuted
                    val speaker = svc.isSpeakerEnabled
                    val a2dp = svc.isA2DPConnected
                    val recording = svc.isFmRecordingOn
                    val recStart = if (recording) svc.recordingStartTime else 0L
                    val sleepActive = svc.isSleepTimerActive
                    val freq = svc.tunedFrequency
                    _uiState.update { state ->
                        val nextFreq = if (freq > 0) freq else state.tunedFrequencyKhz
                        val sleepTarget = if (sleepActive) state.sleepTimerTargetMs else 0L
                        val nextPlaying = fmOn && !muted
                        val nextStation = repository.getStation(nextFreq)
                        if (state.isFmOn == fmOn &&
                            state.isPlaying == nextPlaying &&
                            state.isMuted == muted &&
                            state.isSpeakerOn == speaker &&
                            state.isA2dpConnected == a2dp &&
                            state.isAntennaAvailable == antenna &&
                            state.isWiredHeadsetAvailable == headset &&
                            state.isRecording == recording &&
                            state.recordingStartTimeMs == recStart &&
                            state.isSleepTimerActive == sleepActive &&
                            state.sleepTimerTargetMs == sleepTarget &&
                            state.tunedFrequencyKhz == nextFreq &&
                            state.currentStation == nextStation
                        ) {
                            state
                        } else {
                            state.copy(
                                isFmOn = fmOn,
                                isPlaying = nextPlaying,
                                isMuted = muted,
                                isSpeakerOn = speaker,
                                isA2dpConnected = a2dp,
                                isAntennaAvailable = antenna,
                                isWiredHeadsetAvailable = headset,
                                isRecording = recording,
                                recordingStartTimeMs = recStart,
                                isSleepTimerActive = sleepActive,
                                sleepTimerTargetMs = sleepTarget,
                                tunedFrequencyKhz = nextFreq,
                                currentStation = nextStation,
                            )
                        }
                    }
                } catch (_: RemoteException) {
                }
            }
        }
    }

    fun syncFromService() {
        val svc = service ?: return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val fmOn = svc.isFmOn
                val muted = svc.isMuted
                val speaker = svc.isSpeakerEnabled
                val a2dp = svc.isA2DPConnected
                val antenna = svc.isAntennaAvailable
                val headset = svc.isWiredHeadsetAvailable
                val recording = svc.isFmRecordingOn
                val recStart = if (recording) svc.recordingStartTime else 0L
                val sleepActive = svc.isSleepTimerActive
                val freq = svc.tunedFrequency.takeIf { it > 0 }
                    ?: FmSharedPreferences.getTunedFrequency()

                _uiState.update { state ->
                    state.copy(
                        isFmOn = fmOn,
                        isPlaying = fmOn && !muted,
                        isMuted = muted,
                        isSpeakerOn = speaker,
                        isA2dpConnected = a2dp,
                        isAntennaAvailable = antenna,
                        isWiredHeadsetAvailable = headset,
                        isRecording = recording,
                        recordingStartTimeMs = recStart,
                        isSleepTimerActive = sleepActive,
                        tunedFrequencyKhz = freq,
                        minFrequencyKhz = FmSharedPreferences.getLowerLimit(),
                        maxFrequencyKhz = FmSharedPreferences.getUpperLimit(),
                        stepSizeKhz = FmSharedPreferences.getFrequencyStepSize(),
                        currentStation = repository.getStation(freq),
                    )
                }
                refreshCurrentLogoBitmap(freq)
            } catch (e: RemoteException) {
                Log.e(TAG, "syncFromService failed", e)
            }
        }
    }

    private fun refreshRdsFromService() {
        val svc = service ?: return
        if (!repository.isRdsEnabled()) {
            _uiState.update { it.copy(rdsInfo = RdsInfo()) }
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                if (!svc.isFmOn) return@launch
                val ps = svc.programService.orEmpty().trim()
                val rt = svc.radioText.orEmpty().trim()
                val ert = svc.extenRadioText.orEmpty().trim()
                val pty = svc.programType.let { if (it in 0..31) it else 0 }
                val pi = svc.programID.let { if (it in 1..0xFFFF) it else 0 }
                val ecc = svc.extenCountryCode.let { if (it in 1..0xFF) it else 0 }
                val ptyLabel = if (pty > 0) PresetStation.parsePTY(pty).trim() else ""
                val callSign = if (pi in 1..0xFFFF) PresetStation.parsePI(pi).trim() else ""
                val tags = collectRtPlusTags()
                val freq = _uiState.value.tunedFrequencyKhz

                if (ps.isNotEmpty() || rt.isNotEmpty() || pi in 1..0xFFFF) {
                    repository.updateRdsMetadata(freq, ps, rt, pty, pi)
                }
                if (ps.isNotEmpty() || pi in 1..0xFFFF) {
                    logoManager.autoFetchLogoForRdsIfNeeded(freq, ps, pi, ecc)
                }

                _uiState.update { state ->
                    state.copy(
                        rdsInfo = state.rdsInfo.copy(
                            programService = ps.ifEmpty { state.rdsInfo.programService },
                            radioText = rt,
                            extendedRadioText = ert,
                            programType = pty,
                            programTypeLabel = ptyLabel,
                            programId = if (pi in 1..0xFFFF) pi else state.rdsInfo.programId,
                            callSign = callSign.ifEmpty { state.rdsInfo.callSign },
                            extendedCountryCode = if (ecc in 1..0xFF) ecc else state.rdsInfo.extendedCountryCode,
                            rtPlusTags = tags,
                        )
                    )
                }
            } catch (_: RemoteException) {
            }
        }
    }

    private fun collectRtPlusTags(): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        for (i in 0 until FmSharedPreferences.MAX_NUM_TAG_TYPES) {
            val tagSet = FmSharedPreferences.tagList[i] ?: continue
            if (tagSet.isNotEmpty()) {
                val label = if (i < FmSharedPreferences.TAG_NAMES.size) {
                    FmSharedPreferences.TAG_NAMES[i]
                } else {
                    "TAG_$i"
                }
                for (value in tagSet) {
                    out.add(label to value.toString())
                }
            }
        }
        return out
    }

    private fun refreshCurrentLogoBitmap(freqKhz: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            val bmp = logoManager.getLogoBitmap(freqKhz)
            val palette = bmp?.let { logoManager.extractPalette(it) }
            _currentLogoBitmap.value = bmp
            _artworkPalette.value = palette
        }
    }

    fun togglePower() {
        val svc = service ?: return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                if (svc.isFmOn) {
                    if (svc.isFmRecordingOn) svc.stopRecording()
                    svc.fmOff()
                    _uiState.update {
                        it.copy(
                            isFmOn = false,
                            isPlaying = false,
                            isMuted = false,
                            isSearching = false,
                            isScanning = false,
                            isRecording = false,
                            rdsInfo = RdsInfo(),
                        )
                    }
                } else {
                    if (!svc.isAntennaAvailable) {
                        _uiState.update {
                            it.copy(errorMessage = "Plug in wired headphones to use FM radio")
                        }
                        return@launch
                    }
                    // Start service explicitly so playback continues when activity closes
                    appContext.startService(Intent(appContext, FMRadioService::class.java))
                    val ok = svc.fmOn()
                    if (ok) {
                        val freq = FmSharedPreferences.getTunedFrequency()
                        svc.tune(freq)
                        _uiState.update {
                            it.copy(
                                isFmOn = true,
                                isPlaying = true,
                                isMuted = false,
                                tunedFrequencyKhz = freq,
                                errorMessage = null,
                            )
                        }
                        refreshCurrentLogoBitmap(freq)
                    } else {
                        val msg = if (svc.isCallActive) {
                            "FM radio cannot start during a phone call"
                        } else {
                            "Failed to start FM radio hardware"
                        }
                        _uiState.update { it.copy(errorMessage = msg) }
                    }
                }
            } catch (e: RemoteException) {
                Log.e(TAG, "togglePower error", e)
            }
        }
    }

    fun togglePlayPause() {
        val svc = service ?: return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                if (!svc.isFmOn) {
                    togglePower()
                    return@launch
                }
                if (svc.isMuted) {
                    svc.unMute()
                    _uiState.update { it.copy(isMuted = false, isPlaying = true) }
                } else {
                    svc.mute()
                    _uiState.update { it.copy(isMuted = true, isPlaying = false) }
                }
            } catch (e: RemoteException) {
                Log.e(TAG, "togglePlayPause error", e)
            }
        }
    }

    fun tuneFrequency(freqKhz: Int) {
        val min = _uiState.value.minFrequencyKhz
        val max = _uiState.value.maxFrequencyKhz
        val step = _uiState.value.stepSizeKhz.coerceAtLeast(50)
        val clamped = freqKhz.coerceIn(min, max)
        val snapped = min + (((clamped - min) + step / 2) / step) * step
        val targetFreq = snapped.coerceIn(min, max)

        FmSharedPreferences.setTunedFrequency(targetFreq)
        prefs.Save()
        _uiState.update {
            it.copy(
                tunedFrequencyKhz = targetFreq,
                rdsInfo = RdsInfo(),
                currentStation = repository.getStation(targetFreq),
            )
        }
        refreshCurrentLogoBitmap(targetFreq)

        val svc = service ?: return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                if (!svc.isFmOn) {
                    if (!svc.isAntennaAvailable) return@launch
                    appContext.startService(Intent(appContext, FMRadioService::class.java))
                    if (!svc.fmOn()) return@launch
                }
                svc.tune(targetFreq)
                _uiState.update { it.copy(isFmOn = true, isPlaying = !svc.isMuted) }
            } catch (e: RemoteException) {
                Log.e(TAG, "tuneFrequency error", e)
            }
        }
    }

    fun stepFrequency(steps: Int) {
        val current = _uiState.value.tunedFrequencyKhz
        val step = _uiState.value.stepSizeKhz
        val min = _uiState.value.minFrequencyKhz
        val max = _uiState.value.maxFrequencyKhz
        var next = current + steps * step
        if (next > max) next = min
        if (next < min) next = max
        tuneFrequency(next)
    }

    fun seekUp() {
        val svc = service ?: return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                if (!svc.isFmOn) {
                    if (!svc.isAntennaAvailable) return@launch
                    appContext.startService(Intent(appContext, FMRadioService::class.java))
                    if (!svc.fmOn()) return@launch
                }
                _uiState.update { it.copy(isSearching = true) }
                if (!svc.seek(true)) {
                    _uiState.update { it.copy(isSearching = false) }
                }
            } catch (_: RemoteException) {
                _uiState.update { it.copy(isSearching = false) }
            }
        }
    }

    fun seekDown() {
        val svc = service ?: return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                if (!svc.isFmOn) {
                    if (!svc.isAntennaAvailable) return@launch
                    appContext.startService(Intent(appContext, FMRadioService::class.java))
                    if (!svc.fmOn()) return@launch
                }
                _uiState.update { it.copy(isSearching = true) }
                if (!svc.seek(false)) {
                    _uiState.update { it.copy(isSearching = false) }
                }
            } catch (_: RemoteException) {
                _uiState.update { it.copy(isSearching = false) }
            }
        }
    }

    fun scanStations(pty: Int = 0) {
        val svc = service ?: return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                if (!svc.isFmOn) {
                    if (!svc.isAntennaAvailable) {
                        _uiState.update { it.copy(errorMessage = "Plug in headphones to scan FM stations") }
                        return@launch
                    }
                    appContext.startService(Intent(appContext, FMRadioService::class.java))
                    if (!svc.fmOn()) return@launch
                }
                _uiState.update { it.copy(isScanning = true, isSearching = true) }
                if (!svc.scan(pty)) {
                    _uiState.update { it.copy(isScanning = false, isSearching = false) }
                }
            } catch (_: RemoteException) {
                _uiState.update { it.copy(isScanning = false, isSearching = false) }
            }
        }
    }

    fun cancelSearch() {
        val svc = service ?: return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                svc.cancelSearch()
            } catch (_: RemoteException) {
            }
            _uiState.update { it.copy(isSearching = false, isScanning = false) }
        }
    }

    fun toggleSpeaker() {
        val svc = service ?: return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val target = !svc.isSpeakerEnabled
                svc.enableSpeaker(target)
                _uiState.update { it.copy(isSpeakerOn = target) }
            } catch (e: RemoteException) {
                Log.e(TAG, "toggleSpeaker error", e)
            }
        }
    }

    fun toggleFavorite(freqKhz: Int = _uiState.value.tunedFrequencyKhz) {
        val isFav = repository.toggleFavorite(freqKhz)
        _uiState.update {
            it.copy(
                currentStation = repository.getStation(_uiState.value.tunedFrequencyKhz),
                statusMessage = if (isFav) "Added to Favorites" else "Removed from Favorites",
            )
        }
        notifyServiceMetadataChanged()
    }

    fun renameStation(freqKhz: Int, newName: String) {
        repository.renameStation(freqKhz, newName)
        notifyServiceMetadataChanged()
    }

    fun deleteStation(freqKhz: Int) {
        repository.deleteStation(freqKhz)
        if (freqKhz == _uiState.value.tunedFrequencyKhz) {
            refreshCurrentLogoBitmap(freqKhz)
        }
        notifyServiceMetadataChanged()
    }

    fun uploadLogoFromUri(freqKhz: Int, uri: Uri) {
        viewModelScope.launch {
            val ok = logoManager.saveLogoFromUri(freqKhz, uri)
            _uiState.update {
                it.copy(
                    statusMessage = if (ok) "Station logo updated" else "Failed to load image"
                )
            }
            if (ok) {
                refreshCurrentLogoBitmap(freqKhz)
                notifyServiceMetadataChanged()
            }
        }
    }

    fun searchLogosOnInternet(query: String, freqKhz: Int = 0, pi: Int = 0, ecc: Int = 0) {
        viewModelScope.launch {
            _isSearchingLogos.value = true
            _logoSearchResults.value = if (pi in 1..0xFFFF || freqKhz > 0) {
                logoManager.searchLogosForStation(freqKhz, query, pi, ecc)
            } else {
                logoManager.searchLogosOnInternet(query)
            }
            _isSearchingLogos.value = false
        }
    }

    fun applySearchedLogo(freqKhz: Int, result: LogoSearchResult, query: String) {
        viewModelScope.launch {
            val ok = logoManager.saveLogoFromUrl(
                freqKhz = freqKhz,
                imageUrl = result.imageUrl,
                queryUsed = query,
                isCustom = true,
            )
            _uiState.update {
                it.copy(
                    statusMessage = if (ok) "Applied logo for ${result.name}" else "Failed to download logo"
                )
            }
            if (ok) {
                refreshCurrentLogoBitmap(freqKhz)
                notifyServiceMetadataChanged()
            }
        }
    }

    fun clearStationLogo(freqKhz: Int) {
        logoManager.clearLogo(freqKhz)
        if (freqKhz == _uiState.value.tunedFrequencyKhz) {
            refreshCurrentLogoBitmap(freqKhz)
        }
        _uiState.update { it.copy(statusMessage = "Station logo reset") }
        notifyServiceMetadataChanged()
    }

    fun toggleRecording() {
        val svc = service ?: return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                if (!svc.isFmOn) return@launch
                if (svc.isFmRecordingOn) {
                    svc.stopRecording()
                    _uiState.update {
                        it.copy(
                            isRecording = false,
                            recordingStartTimeMs = 0L,
                            statusMessage = "Recording saved",
                        )
                    }
                } else {
                    val started = svc.startRecording()
                    val startTime = if (started) svc.recordingStartTime else 0L
                    _uiState.update {
                        it.copy(
                            isRecording = started,
                            recordingStartTimeMs = startTime,
                            statusMessage = if (started) "Recording started" else "Unable to start recording",
                        )
                    }
                }
            } catch (e: RemoteException) {
                Log.e(TAG, "toggleRecording failed", e)
            }
        }
    }

    fun setSleepTimer(minutes: Int) {
        val svc = service ?: return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val durationMs = minutes * 60L * 1000L
                svc.delayedStop(durationMs, FMRadioService.STOP_SERVICE)
                _uiState.update {
                    it.copy(
                        isSleepTimerActive = true,
                        sleepTimerTargetMs = System.currentTimeMillis() + durationMs,
                        statusMessage = "Sleep timer set for $minutes min",
                    )
                }
            } catch (_: RemoteException) {
            }
        }
    }

    fun cancelSleepTimer() {
        val svc = service ?: return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                svc.cancelDelayedStop(FMRadioService.STOP_SERVICE)
                _uiState.update {
                    it.copy(
                        isSleepTimerActive = false,
                        sleepTimerTargetMs = 0L,
                        statusMessage = "Sleep timer cancelled",
                    )
                }
            } catch (_: RemoteException) {
            }
        }
    }

    fun setRegionalBand(countryIndex: Int) {
        FmSharedPreferences.setCountry(countryIndex)
        prefs.Save()
        val newMin = FmSharedPreferences.getLowerLimit()
        val newMax = FmSharedPreferences.getUpperLimit()
        val newStep = FmSharedPreferences.getFrequencyStepSize()
        val clampedFreq = _uiState.value.tunedFrequencyKhz.coerceIn(newMin, newMax)
        FmSharedPreferences.setTunedFrequency(clampedFreq)
        prefs.Save()

        _uiState.update {
            it.copy(
                countryIndex = countryIndex,
                minFrequencyKhz = newMin,
                maxFrequencyKhz = newMax,
                stepSizeKhz = newStep,
                tunedFrequencyKhz = clampedFreq,
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                service?.fmReconfigure()
                if (service?.isFmOn == true) {
                    service?.tune(clampedFreq)
                }
            }
        }
    }

    fun setStereoMode(stereo: Boolean) {
        FmSharedPreferences.setAudioOutputMode(stereo)
        prefs.Save()
        _uiState.update { it.copy(stereoModeEnabled = stereo) }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { service?.enableStereo(stereo) }
        }
    }

    fun setAutoAf(enabled: Boolean) {
        FmSharedPreferences.setAutoAFSwitch(enabled)
        prefs.Save()
        _uiState.update { it.copy(autoAfEnabled = enabled) }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { service?.enableAutoAF(enabled) }
        }
    }

    fun setRdsEnabled(enabled: Boolean) {
        repository.setRdsEnabled(enabled)
        _uiState.update {
            it.copy(
                rdsEnabled = enabled,
                rdsInfo = if (enabled) it.rdsInfo else RdsInfo(),
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                if (service?.isFmOn == true) {
                    service?.fmReconfigure()
                }
            }
        }
    }

    fun setAutoFetchLogos(enabled: Boolean) {
        repository.setAutoFetchLogos(enabled)
        _uiState.update { it.copy(autoFetchLogos = enabled) }
        if (enabled) {
            val ps = _uiState.value.rdsInfo.programService
            val pi = _uiState.value.rdsInfo.programId
            val ecc = _uiState.value.rdsInfo.extendedCountryCode
            val freq = _uiState.value.tunedFrequencyKhz
            if (ps.isNotBlank() || pi != 0) {
                logoManager.autoFetchLogoForRdsIfNeeded(freq, ps, pi, ecc)
            }
        }
    }

    fun setRecordDurationIndex(index: Int) {
        FmSharedPreferences.setRecordDuration(index)
        prefs.Save()
        _uiState.update { it.copy(recordDurationIndex = index) }
    }

    fun restoreDefaults() {
        FmSharedPreferences.SetDefaults()
        prefs.Save()
        repository.clearAll()
        repository.setRdsEnabled(true)
        repository.setAutoFetchLogos(true)
        val freq = FmSharedPreferences.getTunedFrequency()
        _uiState.update {
            it.copy(
                countryIndex = FmSharedPreferences.getCountry(),
                minFrequencyKhz = FmSharedPreferences.getLowerLimit(),
                maxFrequencyKhz = FmSharedPreferences.getUpperLimit(),
                stepSizeKhz = FmSharedPreferences.getFrequencyStepSize(),
                tunedFrequencyKhz = freq,
                rdsEnabled = true,
                autoAfEnabled = FmSharedPreferences.getAutoAFSwitch(),
                autoFetchLogos = true,
                stereoModeEnabled = FmSharedPreferences.getAudioOutputMode(),
                recordDurationIndex = recordDurationToIndex(FmSharedPreferences.getRecordDuration()),
                statusMessage = "Settings reset to defaults",
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                service?.restoreDefaults()
                service?.fmReconfigure()
            }
        }
    }

    fun clearMessages() {
        _uiState.update { it.copy(statusMessage = null, errorMessage = null) }
    }

    private fun notifyServiceMetadataChanged() {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { service?.notifyStationMetadataChanged() }
        }
    }

    private fun recordDurationToIndex(minutes: Int): Int = when (minutes) {
        5 -> 0
        15 -> 1
        30 -> 2
        else -> 3
    }

    override fun onCleared() {
        statusPollJob?.cancel()
        logoManager.removeLogoUpdatedListener(logoUpdatedListener)
        if (isBound) {
            runCatching {
                service?.unregisterCallbacks()
                appContext.unbindService(connection)
            }
            isBound = false
        }
        super.onCleared()
    }

    companion object {
        private const val TAG = "PixelFmViewModel"
    }
}

