package com.pixel.fmradio.ui

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.ImageSearch
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pixel.fmradio.data.FmUiState
import com.pixel.fmradio.data.RadioStation
import com.pixel.fmradio.data.StationLogoManager
import com.pixel.fmradio.ui.components.DirectFrequencyDialog
import com.pixel.fmradio.ui.components.ExpressiveTransportControls
import com.pixel.fmradio.ui.components.FavoritesQuickStrip
import com.pixel.fmradio.ui.components.InteractiveFrequencyDial
import com.pixel.fmradio.ui.components.QuickActionPills
import com.pixel.fmradio.ui.components.RdsDetailsCard
import com.pixel.fmradio.ui.components.SettingsBottomSheet
import com.pixel.fmradio.ui.components.StationLogoBottomSheet
import com.pixel.fmradio.ui.components.StationsBottomSheet
import com.pixel.fmradio.ui.theme.PixelFmTheme

class PixelFmActivity : ComponentActivity() {

    private val viewModel: PixelFmViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val currentLogoBitmap by viewModel.currentLogoBitmap.collectAsStateWithLifecycle()
            val artworkPalette by viewModel.artworkPalette.collectAsStateWithLifecycle()
            val logoSearchResults by viewModel.logoSearchResults.collectAsStateWithLifecycle()
            val isSearchingLogos by viewModel.isSearchingLogos.collectAsStateWithLifecycle()

            PixelFmTheme(artworkPalette = artworkPalette) {
                PixelFmScreen(
                    uiState = uiState,
                    currentLogoBitmap = currentLogoBitmap,
                    logoSearchResults = logoSearchResults,
                    isSearchingLogos = isSearchingLogos,
                    viewModel = viewModel,
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        viewModel.setUiActive(true)
    }

    override fun onStop() {
        viewModel.setUiActive(false)
        super.onStop()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PixelFmScreen(
    uiState: FmUiState,
    currentLogoBitmap: Bitmap?,
    logoSearchResults: List<com.pixel.fmradio.data.LogoSearchResult>,
    isSearchingLogos: Boolean,
    viewModel: PixelFmViewModel,
) {
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    var showStationsSheet by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var showDirectFreqDialog by remember { mutableStateOf(false) }
    var showSleepDialog by remember { mutableStateOf(false) }
    var logoTargetStation by remember { mutableStateOf<RadioStation?>(null) }

    // Request POST_NOTIFICATIONS on Android 13+ so PixelOS media notification appears
    val notificationPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { }

    val recordPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            viewModel.toggleRecording()
        }
    }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    LaunchedEffect(uiState.statusMessage, uiState.errorMessage) {
        val msg = uiState.errorMessage ?: uiState.statusMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearMessages()
        }
    }

    val favoriteFreqs = remember(uiState.favorites) {
        uiState.favorites.map { it.frequencyKhz }.toSet()
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "Pixel FM",
                            style = MaterialTheme.typography.titleLarge,
                        )
                        LiveStatusBadge(
                            isFmOn = uiState.isFmOn,
                            isPlaying = uiState.isPlaying,
                            isAntennaAvailable = uiState.isAntennaAvailable,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = { showStationsSheet = true }) {
                        Icon(
                            imageVector = Icons.Rounded.QueueMusic,
                            contentDescription = "Stations & Favorites",
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { showSettingsSheet = true }) {
                        Icon(
                            imageVector = Icons.Rounded.Settings,
                            contentDescription = "Settings",
                        )
                    }
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                    containerColor = Color.Transparent,
                ),
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            AnimatedVisibility(visible = !uiState.isAntennaAvailable) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Headphones,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onTertiaryContainer,
                        )
                        Text(
                            text = "Plug in wired headphones to act as the FM antenna",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                        )
                    }
                }
            }

            AnimatedVisibility(visible = uiState.isSearching || uiState.isScanning) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                ) {
                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = if (uiState.isScanning) "Scanning FM band…" else "Seeking station…",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                            TextButton(onClick = { viewModel.cancelSearch() }) {
                                Text("Cancel")
                            }
                        }
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(CircleShape),
                        )
                    }
                }
            }

            // Hero Station Card (Pixel Expressive Artwork + Frequency + Favorite)
            StationHeroCard(
                uiState = uiState,
                logoBitmap = currentLogoBitmap,
                onEditLogoClick = {
                    logoTargetStation = uiState.currentStation
                        ?: RadioStation(
                            frequencyKhz = uiState.tunedFrequencyKhz,
                            rdsPs = uiState.rdsInfo.programService,
                        )
                },
                onFrequencyClick = { showDirectFreqDialog = true },
                onToggleFavorite = { viewModel.toggleFavorite(uiState.tunedFrequencyKhz) },
            )

            // Live RDS / RBDS Card
            RdsDetailsCard(
                isFmOn = uiState.isFmOn,
                rdsEnabled = uiState.rdsEnabled,
                rdsInfo = uiState.rdsInfo,
                isStereo = uiState.isStereo,
                rssi = uiState.rssi,
            )

            // Interactive Frequency Ruler / Dial
            InteractiveFrequencyDial(
                frequencyKhz = uiState.tunedFrequencyKhz,
                minFreqKhz = uiState.minFrequencyKhz,
                maxFreqKhz = uiState.maxFrequencyKhz,
                stepKhz = uiState.stepSizeKhz,
                favoriteFreqs = favoriteFreqs,
                onFrequencyPreview = { freq -> viewModel.tuneFrequency(freq) },
                onFrequencyCommit = { freq -> viewModel.tuneFrequency(freq) },
                onStep = { steps -> viewModel.stepFrequency(steps) },
            )

            // Expressive Morphing Playback Controls
            ExpressiveTransportControls(
                isFmOn = uiState.isFmOn,
                isPlaying = uiState.isPlaying,
                onSeekPrevious = { viewModel.seekDown() },
                onPlayPause = { viewModel.togglePlayPause() },
                onSeekNext = { viewModel.seekUp() },
            )

            // Quick Action Pills
            QuickActionPills(
                isFmOn = uiState.isFmOn,
                isFavorite = uiState.currentStation?.isFavorite == true,
                isSpeakerOn = uiState.isSpeakerOn,
                isA2dpConnected = uiState.isA2dpConnected,
                isRecording = uiState.isRecording,
                recordingStartTimeMs = uiState.recordingStartTimeMs,
                isSleepTimerActive = uiState.isSleepTimerActive,
                sleepTimerTargetMs = uiState.sleepTimerTargetMs,
                onToggleFavorite = { viewModel.toggleFavorite(uiState.tunedFrequencyKhz) },
                onToggleSpeaker = { viewModel.toggleSpeaker() },
                onTogglePower = { viewModel.togglePower() },
                onToggleRecording = {
                    val hasAudioPerm = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.RECORD_AUDIO,
                    ) == PackageManager.PERMISSION_GRANTED
                    if (hasAudioPerm || uiState.isRecording) {
                        viewModel.toggleRecording()
                    } else {
                        recordPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                },
                onOpenSleepTimer = { showSleepDialog = true },
            )

            // Favorites Quick-Tune Strip
            FavoritesQuickStrip(
                favorites = uiState.favorites,
                tunedFreqKhz = uiState.tunedFrequencyKhz,
                onSelectStation = { station -> viewModel.tuneFrequency(station.frequencyKhz) },
                onOpenAllStations = { showStationsSheet = true },
            )
        }
    }

    // Bottom Sheets & Dialogs
    logoTargetStation?.let { target ->
        val logoManager = remember { StationLogoManager.getInstance(context) }
        val targetBitmap by produceState<Bitmap?>(
            initialValue = currentLogoBitmap,
            key1 = target.frequencyKhz,
            key2 = uiState.currentStation?.logoPath,
            key3 = uiState.currentStation?.lastUpdatedMs,
        ) {
            value = logoManager.getLogoBitmap(target.frequencyKhz)
        }
        val latestStation = uiState.stations.find { it.frequencyKhz == target.frequencyKhz } ?: target
        val isTunedTarget = target.frequencyKhz == uiState.tunedFrequencyKhz
        val targetPi = if (latestStation.pi != 0) latestStation.pi else if (isTunedTarget) uiState.rdsInfo.programId else 0
        val targetEcc = if (isTunedTarget) uiState.rdsInfo.extendedCountryCode else 0

        StationLogoBottomSheet(
            stationFreqKhz = target.frequencyKhz,
            stationName = latestStation.displayName,
            rdsPs = latestStation.rdsPs.ifBlank {
                if (isTunedTarget) uiState.rdsInfo.programService else ""
            },
            rdsPi = targetPi,
            currentLogoBitmap = targetBitmap,
            hasSavedLogo = latestStation.logoPath != null || latestStation.isCustomLogo || latestStation.lastLogoQuery.isNotEmpty(),
            autoFetchEnabled = uiState.autoFetchLogos,
            searchResults = logoSearchResults,
            isSearching = isSearchingLogos,
            onToggleAutoFetch = { viewModel.setAutoFetchLogos(it) },
            onUploadUri = { uri -> viewModel.uploadLogoFromUri(target.frequencyKhz, uri) },
            onSearchQuery = { q -> viewModel.searchLogosOnInternet(q, target.frequencyKhz, targetPi, targetEcc) },
            onSelectSearchResult = { result, q ->
                viewModel.applySearchedLogo(target.frequencyKhz, result, q)
            },
            onResetLogo = { viewModel.clearStationLogo(target.frequencyKhz) },
            onDismiss = { logoTargetStation = null },
        )
    }

    if (showStationsSheet) {
        StationsBottomSheet(
            stations = uiState.stations,
            favorites = uiState.favorites,
            tunedFreqKhz = uiState.tunedFrequencyKhz,
            isScanning = uiState.isScanning,
            onTuneStation = { freq -> viewModel.tuneFrequency(freq) },
            onToggleFavorite = { freq -> viewModel.toggleFavorite(freq) },
            onRenameStation = { freq, name -> viewModel.renameStation(freq, name) },
            onEditLogo = { station -> logoTargetStation = station },
            onResetLogo = { freq -> viewModel.clearStationLogo(freq) },
            onDeleteStation = { freq -> viewModel.deleteStation(freq) },
            onScanAll = { viewModel.scanStations(0) },
            onScanByPty = { pty -> viewModel.scanStations(pty) },
            onCancelScan = { viewModel.cancelSearch() },
            onDismiss = { showStationsSheet = false },
        )
    }

    if (showSettingsSheet) {
        SettingsBottomSheet(
            uiState = uiState,
            onSelectCountry = { viewModel.setRegionalBand(it) },
            onToggleRds = { viewModel.setRdsEnabled(it) },
            onToggleAutoAf = { viewModel.setAutoAf(it) },
            onToggleStereo = { viewModel.setStereoMode(it) },
            onToggleAutoFetchLogos = { viewModel.setAutoFetchLogos(it) },
            onSelectRecordDuration = { viewModel.setRecordDurationIndex(it) },
            onRestoreDefaults = { viewModel.restoreDefaults() },
            onDismiss = { showSettingsSheet = false },
        )
    }

    if (showDirectFreqDialog) {
        DirectFrequencyDialog(
            currentFreqKhz = uiState.tunedFrequencyKhz,
            minFreqKhz = uiState.minFrequencyKhz,
            maxFreqKhz = uiState.maxFrequencyKhz,
            onDismiss = { showDirectFreqDialog = false },
            onConfirm = { freq -> viewModel.tuneFrequency(freq) },
        )
    }

    if (showSleepDialog) {
        AlertDialog(
            onDismissRequest = { showSleepDialog = false },
            title = { Text("Sleep Timer") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (mins in listOf(15, 30, 45, 60)) {
                        TextButton(
                            onClick = {
                                viewModel.setSleepTimer(mins)
                                showSleepDialog = false
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(if (mins == 60) "1 hour" else "$mins minutes")
                        }
                    }
                }
            },
            confirmButton = {
                if (uiState.isSleepTimerActive) {
                    TextButton(
                        onClick = {
                            viewModel.cancelSleepTimer()
                            showSleepDialog = false
                        }
                    ) {
                        Text("Turn off timer", color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { showSleepDialog = false }) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
private fun LiveStatusBadge(
    isFmOn: Boolean,
    isPlaying: Boolean,
    isAntennaAvailable: Boolean,
) {
    val bgColor by animateColorAsState(
        targetValue = when {
            !isAntennaAvailable -> MaterialTheme.colorScheme.errorContainer
            isPlaying -> MaterialTheme.colorScheme.primaryContainer
            isFmOn -> MaterialTheme.colorScheme.secondaryContainer
            else -> MaterialTheme.colorScheme.surfaceContainerHighest
        },
        animationSpec = tween(250),
        label = "statusBg",
    )
    val contentColor = when {
        !isAntennaAvailable -> MaterialTheme.colorScheme.onErrorContainer
        isPlaying -> MaterialTheme.colorScheme.onPrimaryContainer
        isFmOn -> MaterialTheme.colorScheme.onSecondaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val label = when {
        !isAntennaAvailable -> "NO ANTENNA"
        isPlaying -> "LIVE"
        isFmOn -> "PAUSED"
        else -> "OFF"
    }

    Surface(
        shape = CircleShape,
        color = bgColor,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = contentColor,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
        )
    }
}

@Composable
private fun StationHeroCard(
    uiState: FmUiState,
    logoBitmap: Bitmap?,
    onEditLogoClick: () -> Unit,
    onFrequencyClick: () -> Unit,
    onToggleFavorite: () -> Unit,
) {
    val station = uiState.currentStation
    val isFavorite = station?.isFavorite == true
    val freqText = RadioStation.formatFrequency(uiState.tunedFrequencyKhz)
    val stationTitle = when {
        station != null && station.customName.isNotBlank() -> station.customName.trim()
        uiState.isFmOn && uiState.rdsEnabled -> uiState.rdsInfo.programService.trim()
        else -> ""
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(30.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        tonalElevation = 4.dp,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.linearGradient(
                        listOf(
                            MaterialTheme.colorScheme.primaryContainer,
                            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                        )
                    )
                )
                .padding(20.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                // Tappable Station Logo Square
                Box(
                    modifier = Modifier
                        .size(104.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.45f))
                        .clickable(onClick = onEditLogoClick),
                    contentAlignment = Alignment.Center,
                ) {
                    if (logoBitmap != null) {
                        Image(
                            bitmap = logoBitmap.asImageBitmap(),
                            contentDescription = "Station logo",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Radio,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(36.dp),
                            )
                            Text(
                                text = "Add logo",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                            )
                        }
                    }

                    // Small edit badge
                    Surface(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(6.dp)
                            .size(28.dp),
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.ImageSearch,
                                contentDescription = "Change station logo",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }

                // Frequency & Station Title
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(onClick = onFrequencyClick)
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = freqText,
                            style = com.pixel.fmradio.ui.theme.HeroFrequencyTextStyle,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            maxLines = 1,
                        )
                        Text(
                            text = "MHz",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f),
                            modifier = Modifier.padding(bottom = 10.dp),
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stationTitle,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )

                        IconButton(
                            onClick = onToggleFavorite,
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(
                                imageVector = if (isFavorite) {
                                    Icons.Rounded.Favorite
                                } else {
                                    Icons.Rounded.FavoriteBorder
                                },
                                contentDescription = "Toggle favorite",
                                tint = if (isFavorite) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f)
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

