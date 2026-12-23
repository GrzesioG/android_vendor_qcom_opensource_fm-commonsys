package com.pixel.fmradio.data

import java.util.Locale

data class RadioStation(
    val frequencyKhz: Int,
    val customName: String = "",
    val rdsPs: String = "",
    val rdsRt: String = "",
    val pty: Int = 0,
    val pi: Int = 0,
    val isFavorite: Boolean = false,
    val logoPath: String? = null,
    val isCustomLogo: Boolean = false,
    val lastLogoQuery: String = "",
    val lastUpdatedMs: Long = 0L,
) {
    val frequencyMhzText: String
        get() = formatFrequency(frequencyKhz)

    val displayName: String
        get() = customName.trim().ifEmpty {
            rdsPs.trim().ifEmpty { "${formatFrequency(frequencyKhz)} FM" }
        }

    companion object {
        fun formatFrequency(freqKhz: Int): String {
            val mhz = freqKhz / 1000.0
            return if (freqKhz % 100 == 0) {
                String.format(Locale.US, "%.1f", mhz)
            } else {
                String.format(Locale.US, "%.2f", mhz).trimEnd('0').let {
                    if (it.endsWith('.')) "${it}0" else it
                }
            }
        }
    }
}

data class LogoSearchResult(
    val name: String,
    val country: String,
    val tags: String,
    val imageUrl: String,
    val homepage: String,
    val votes: Int = 0,
)

data class StationPaletteColors(
    val primaryColor: Int,
    val secondaryColor: Int,
    val surfaceTintColor: Int,
)

data class RdsInfo(
    val programService: String = "",
    val radioText: String = "",
    val extendedRadioText: String = "",
    val programType: Int = 0,
    val programTypeLabel: String = "",
    val programId: Int = 0,
    val callSign: String = "",
    val extendedCountryCode: Int = 0,
    val rdsSupported: Boolean = false,
    val rtPlusTags: List<Pair<String, String>> = emptyList(),
)

data class FmUiState(
    val isServiceConnected: Boolean = false,
    val isFmOn: Boolean = false,
    val isPlaying: Boolean = false,
    val isMuted: Boolean = false,
    val isSpeakerOn: Boolean = false,
    val isA2dpConnected: Boolean = false,
    val isAntennaAvailable: Boolean = true,
    val isWiredHeadsetAvailable: Boolean = false,
    val isStereo: Boolean = false,
    val isSearching: Boolean = false,
    val isScanning: Boolean = false,
    val isRecording: Boolean = false,
    val recordingStartTimeMs: Long = 0L,
    val isSleepTimerActive: Boolean = false,
    val sleepTimerTargetMs: Long = 0L,
    val tunedFrequencyKhz: Int = 98100,
    val minFrequencyKhz: Int = 87500,
    val maxFrequencyKhz: Int = 108000,
    val stepSizeKhz: Int = 100,
    val rssi: Int = 0,
    val rdsInfo: RdsInfo = RdsInfo(),
    val rdsEnabled: Boolean = true,
    val autoAfEnabled: Boolean = true,
    val autoFetchLogos: Boolean = true,
    val stereoModeEnabled: Boolean = true,
    val countryIndex: Int = 0,
    val recordDurationIndex: Int = 0,
    val stations: List<RadioStation> = emptyList(),
    val favorites: List<RadioStation> = emptyList(),
    val currentStation: RadioStation? = null,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
)

