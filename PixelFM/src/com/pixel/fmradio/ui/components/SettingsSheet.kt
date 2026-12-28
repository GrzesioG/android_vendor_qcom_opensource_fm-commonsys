package com.pixel.fmradio.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pixel.fmradio.R
import com.pixel.fmradio.data.FmUiState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsBottomSheet(
    uiState: FmUiState,
    onSelectCountry: (Int) -> Unit,
    onToggleRds: (Boolean) -> Unit,
    onToggleAutoAf: (Boolean) -> Unit,
    onToggleStereo: (Boolean) -> Unit,
    onToggleAutoFetchLogos: (Boolean) -> Unit,
    onSelectRecordDuration: (Int) -> Unit,
    onRestoreDefaults: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val bandEntries = remember { context.resources.getStringArray(R.array.regional_band_entries) }
    val recEntries = remember { context.resources.getStringArray(R.array.record_durations_entries) }

    var showBandDialog by remember { mutableStateOf(false) }
    var showRecDialog by remember { mutableStateOf(false) }
    var showResetConfirm by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "Settings",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(bottom = 4.dp),
            )

            SettingsClickRow(
                icon = Icons.Rounded.Public,
                title = "Regional band",
                subtitle = bandEntries.getOrElse(uiState.countryIndex) { "Europe" },
                onClick = { showBandDialog = true },
            )

            SettingsSwitchRow(
                icon = Icons.Rounded.Radio,
                title = "RDS / RBDS station info",
                subtitle = "Show station name, live radio text, and genre",
                checked = uiState.rdsEnabled,
                onCheckedChange = onToggleRds,
            )

            SettingsSwitchRow(
                icon = Icons.Rounded.SwapHoriz,
                title = "Alternative frequency (AF)",
                subtitle = "Automatically switch to stronger transmitter",
                checked = uiState.autoAfEnabled,
                onCheckedChange = onToggleAutoAf,
            )

            SettingsSwitchRow(
                icon = Icons.Rounded.GraphicEq,
                title = "Stereo audio",
                subtitle = "Disable to force mono in weak signal areas",
                checked = uiState.stereoModeEnabled,
                onCheckedChange = onToggleStereo,
            )

            SettingsSwitchRow(
                icon = Icons.Rounded.AutoAwesome,
                title = "Auto-fetch station logos",
                subtitle = "Match logos online by RDS PI code (with PS fallback)",
                checked = uiState.autoFetchLogos,
                onCheckedChange = onToggleAutoFetchLogos,
            )

            SettingsClickRow(
                icon = Icons.Rounded.Schedule,
                title = "Recording duration",
                subtitle = recEntries.getOrElse(uiState.recordDurationIndex) { "5 minutes" },
                onClick = { showRecDialog = true },
            )

            SettingsClickRow(
                icon = Icons.Rounded.RestartAlt,
                title = "Reset to defaults",
                subtitle = "Clear saved stations, logos, and preferences",
                isDestructive = true,
                onClick = { showResetConfirm = true },
            )
        }
    }

    if (showBandDialog) {
        AlertDialog(
            onDismissRequest = { showBandDialog = false },
            title = { Text("Select Regional Band") },
            text = {
                LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                    items(bandEntries.indices.toList()) { idx ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    onSelectCountry(idx)
                                    showBandDialog = false
                                }
                                .padding(horizontal = 8.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = idx == uiState.countryIndex,
                                onClick = {
                                    onSelectCountry(idx)
                                    showBandDialog = false
                                },
                            )
                            Text(
                                text = bandEntries[idx],
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.padding(start = 8.dp),
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showBandDialog = false }) { Text("Close") }
            },
        )
    }

    if (showRecDialog) {
        AlertDialog(
            onDismissRequest = { showRecDialog = false },
            title = { Text("Recording Duration") },
            text = {
                Column {
                    recEntries.forEachIndexed { idx, label ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    onSelectRecordDuration(idx)
                                    showRecDialog = false
                                }
                                .padding(horizontal = 8.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = idx == uiState.recordDurationIndex,
                                onClick = {
                                    onSelectRecordDuration(idx)
                                    showRecDialog = false
                                },
                            )
                            Text(
                                text = label,
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.padding(start = 8.dp),
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showRecDialog = false }) { Text("Close") }
            },
        )
    }

    if (showResetConfirm) {
        AlertDialog(
            onDismissRequest = { showResetConfirm = false },
            title = { Text("Reset Pixel FM?") },
            text = { Text("This clears all saved favorites, custom station logos, and settings.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onRestoreDefaults()
                        showResetConfirm = false
                        onDismiss()
                    }
                ) {
                    Text("Reset", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetConfirm = false }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun SettingsClickRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    isDestructive: Boolean = false,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (isDestructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                    color = if (isDestructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun SettingsSwitchRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable { onCheckedChange(!checked) },
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
            )
        }
    }
}

