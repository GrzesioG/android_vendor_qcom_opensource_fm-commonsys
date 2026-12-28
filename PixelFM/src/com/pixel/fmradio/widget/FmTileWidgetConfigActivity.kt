package com.pixel.fmradio.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material3.Button
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pixel.fmradio.FMRadioService
import com.pixel.fmradio.FmSharedPreferences
import com.pixel.fmradio.data.RadioStation
import com.pixel.fmradio.data.StationLogoManager
import com.pixel.fmradio.data.StationRepository
import com.pixel.fmradio.ui.theme.PixelFmTheme

class FmTileWidgetConfigActivity : ComponentActivity() {

    private var appWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setResult(Activity.RESULT_CANCELED)

        appWidgetId = intent?.extras?.getInt(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID,
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID

        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }

        val initial = FmTileWidgetPrefs.getConfig(this, appWidgetId)

        setContent {
            PixelFmTheme {
                TileWidgetConfigScreen(
                    initialConfig = initial,
                    onCancel = { finish() },
                    onSave = { config ->
                        FmTileWidgetPrefs.saveConfig(this, appWidgetId, config)
                        val mgr = AppWidgetManager.getInstance(this)
                        FmWidgetManager.updateProviderIds(
                            this,
                            mgr,
                            FmTileWidgetProvider::class.java,
                            intArrayOf(appWidgetId),
                        )
                        val result = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                        setResult(Activity.RESULT_OK, result)
                        finish()
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun TileWidgetConfigScreen(
    initialConfig: TileWidgetConfig,
    onCancel: () -> Unit,
    onSave: (TileWidgetConfig) -> Unit,
) {
    val context = LocalContext.current
    var selectedShape by remember { mutableStateOf(initialConfig.shape) }
    var selectedColor by remember { mutableStateOf(initialConfig.colorPreset) }

    val snapshot = remember { FMRadioService.getWidgetSnapshot() }
    val previewFreqKhz = remember(snapshot) {
        snapshot?.freqKhz ?: FmSharedPreferences.getTunedFrequency().takeIf { it > 0 } ?: 103800
    }
    val station = remember(previewFreqKhz) {
        StationRepository.getInstance(context).getStation(previewFreqKhz)
    }
    val logoBitmap = remember(previewFreqKhz) {
        StationLogoManager.getInstance(context).getWidgetLogoBitmap(previewFreqKhz)
    }
    val presets = remember {
        val repo = StationRepository.getInstance(context)
        repo.getFavorites().ifEmpty { repo.getAllStations() }.take(2)
    }

    val stationName = remember(station, snapshot) {
        when {
            station != null && station.customName.isNotBlank() -> station.customName.trim()
            snapshot != null && snapshot.isFmOn -> snapshot.rdsPs.trim()
            else -> ":KISS :*"
        }
    }
    val isPlaying = snapshot?.isPlaying == true
    val isFavorite = station?.isFavorite == true

    val resolvedColors = remember(selectedColor, context) {
        FmTileShapeRenderer.resolveColors(context, selectedColor)
    }

    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Text(
                        text = "Customize Quick-Tune Tile",
                        style = MaterialTheme.typography.titleLarge,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onCancel) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Cancel",
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Transparent,
                ),
            )
        },
        bottomBar = {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 2.dp,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                ) {
                    Button(
                        onClick = { onSave(TileWidgetConfig(selectedShape, selectedColor)) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp),
                        shape = CircleShape,
                    ) {
                        Text(
                            text = "Apply widget style",
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            // Live 2x2 Tile Preview stage
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    TileLivePreview(
                        shape = selectedShape,
                        colors = resolvedColors,
                        freqText = RadioStation.formatFrequency(previewFreqKhz),
                        stationName = stationName,
                        logoBitmap = logoBitmap,
                        isPlaying = isPlaying,
                        isFavorite = isFavorite,
                        presets = presets,
                        tunedFreqKhz = previewFreqKhz,
                    )
                }
            }

            // Tile Shape Selector (Material Expressive 3)
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Tile shape",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )

                val shapes = ExpressiveTileShape.entries
                val rows = shapes.chunked(4)
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (row in rows) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            for (shapeOpt in row) {
                                val selected = shapeOpt == selectedShape
                                ShapeOptionCard(
                                    shape = shapeOpt,
                                    selected = selected,
                                    onClick = { selectedShape = shapeOpt },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            repeat(4 - row.size) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }

            // Background Color Selector
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Background color",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )

                val presetsList = TileColorPreset.entries
                val colorRows = presetsList.chunked(4)
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (row in colorRows) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            for (colorOpt in row) {
                                val optResolved = remember(colorOpt, context) {
                                    FmTileShapeRenderer.resolveColors(context, colorOpt)
                                }
                                ColorOptionChip(
                                    preset = colorOpt,
                                    bgArgb = optResolved.bgColor,
                                    fgArgb = optResolved.fgColor,
                                    selected = colorOpt == selectedColor,
                                    onClick = { selectedColor = colorOpt },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            repeat(4 - row.size) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun TileLivePreview(
    shape: ExpressiveTileShape,
    colors: ResolvedTileColors,
    freqText: String,
    stationName: String,
    logoBitmap: Bitmap?,
    isPlaying: Boolean,
    isFavorite: Boolean,
    presets: List<RadioStation>,
    tunedFreqKhz: Int,
) {
    val composeShape = if (shape == ExpressiveTileShape.CARD) {
        RoundedCornerShape(30.dp)
    } else {
        shape.polygon().toShape()
    }
    val bgColor = Color(colors.bgColor)
    val fgColor = Color(colors.fgColor)
    val mutedColor = Color(colors.mutedFgColor)
    val secBg = Color(colors.secondaryBtnBg)
    val secFg = Color(colors.secondaryBtnFg)
    val accBg = Color(colors.accentBtnBg)
    val accFg = Color(colors.accentBtnFg)

    Box(
        modifier = Modifier
            .size(188.dp)
            .clip(composeShape)
            .background(bgColor),
    ) {
        if (shape.useCenteredLayout) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(
                        start = shape.padLeftDp.dp,
                        top = shape.padTopDp.dp,
                        end = shape.padRightDp.dp,
                        bottom = shape.padBottomDp.dp,
                    ),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(secBg),
                    contentAlignment = Alignment.Center,
                ) {
                    if (logoBitmap != null) {
                        Image(
                            bitmap = logoBitmap.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Radio,
                            contentDescription = null,
                            tint = accBg,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))

                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = freqText,
                        color = fgColor,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                    Spacer(modifier = Modifier.width(3.dp))
                    Text(
                        text = "MHz",
                        color = mutedColor,
                        fontSize = 10.sp,
                        modifier = Modifier.padding(bottom = 2.dp),
                    )
                }

                if (stationName.isNotEmpty()) {
                    Text(
                        text = stationName,
                        color = mutedColor,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(if (isPlaying) CircleShape else RoundedCornerShape(12.dp))
                            .background(accBg),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            tint = accFg,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(secBg),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                            contentDescription = null,
                            tint = accBg,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(
                        start = shape.padLeftDp.dp,
                        top = shape.padTopDp.dp,
                        end = shape.padRightDp.dp,
                        bottom = shape.padBottomDp.dp,
                    ),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(secBg),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (logoBitmap != null) {
                            Image(
                                bitmap = logoBitmap.asImageBitmap(),
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Radio,
                                contentDescription = null,
                                tint = accBg,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(secBg),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                            contentDescription = null,
                            tint = accBg,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }

                Column {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            text = freqText,
                            color = fgColor,
                            fontSize = 25.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "MHz",
                            color = mutedColor,
                            fontSize = 11.sp,
                            modifier = Modifier.padding(bottom = 3.dp),
                        )
                    }
                    if (stationName.isNotEmpty()) {
                        Text(
                            text = stationName,
                            color = mutedColor,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (p in presets) {
                            val active = p.frequencyKhz == tunedFreqKhz
                            Surface(
                                shape = CircleShape,
                                color = if (active) Color(colors.activeChipBg) else secBg,
                            ) {
                                Text(
                                    text = RadioStation.formatFrequency(p.frequencyKhz),
                                    color = if (active) Color(colors.activeChipFg) else secFg,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(if (isPlaying) CircleShape else RoundedCornerShape(14.dp))
                            .background(accBg),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            tint = accFg,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ShapeOptionCard(
    shape: ExpressiveTileShape,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }
    val borderColor = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        Color.Transparent
    }
    val polyShape = if (shape == ExpressiveTileShape.CARD) {
        RoundedCornerShape(10.dp)
    } else {
        shape.polygon().toShape()
    }

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .background(containerColor)
            .border(1.5.dp, borderColor, RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(polyShape)
                .background(
                    if (selected) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.secondaryContainer
                ),
        )
        Text(
            text = shape.label,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
            else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ColorOptionChip(
    preset: TileColorPreset,
    bgArgb: Int,
    fgArgb: Int,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val borderColor = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    }

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(
                if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                else MaterialTheme.colorScheme.surfaceContainerLow
            )
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(Color(bgArgb))
                .border(2.dp, borderColor, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = "Selected",
                    tint = Color(fgArgb),
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        Text(
            text = preset.label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
