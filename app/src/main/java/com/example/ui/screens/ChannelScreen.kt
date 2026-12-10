package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Input
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SettingsInputAntenna
import androidx.compose.material.icons.rounded.SettingsInputHdmi
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.i18n.UiStrings
import com.example.model.ConnectionState
import com.example.model.RemoteCommand
import com.example.model.TvAppShortcut
import com.example.model.TvBrand
import com.example.model.TvRoutine
import com.example.ui.components.RemoteControlHeader
import com.example.ui.components.TactileRemoteButton
import com.example.ui.theme.CharcoalElevated
import com.example.ui.theme.StatusConnectedGreen
import com.example.ui.theme.StatusWarningAmber
import com.example.ui.theme.VioletPrimary
import com.example.viewmodel.RemoteUiState
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ChannelScreen(
    uiState: RemoteUiState,
    strings: UiStrings,
    onCommand: (RemoteCommand) -> Unit,
    onLaunchApp: (TvAppShortcut) -> Unit,
    onRefreshApps: () -> Unit,
    onToggleIrMode: (Boolean) -> Unit,
    onSelectIrBrand: (TvBrand) -> Unit,
    onOpenCast: () -> Unit,
    onStartSleepTimer: (Int) -> Unit = {},
    onCancelSleepTimer: () -> Unit = {},
    onRunRoutine: (TvRoutine) -> Unit = {},
    onAddCustomRoutine: (String, RemoteCommand?, TvAppShortcut?, Int?) -> Unit = { _, _, _, _ -> },
    onDeleteCustomRoutine: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val activeTv = uiState.activeTv
    val isConnected = uiState.connectionEvent.state == ConnectionState.CONNECTED
    val appsSupported = !uiState.irModeActive && (activeTv?.capabilities?.supportsAppLaunch == true)
    val canRefresh = activeTv?.capabilities?.supportsDynamicAppList == true
    val timerSec = uiState.sleepTimerRemainingSeconds
    var showNewRoutineDialog by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("channel_lazy_column"),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        item {
            RemoteControlHeader(
                strings = strings,
                connectionState = uiState.connectionEvent.state,
                activeTvName = activeTv?.name,
                onCastClick = onOpenCast,
                modifier = Modifier.widthIn(max = 560.dp),
            )
        }

        // Canais & Entrada Rápida
        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 560.dp),
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = CharcoalElevated.copy(alpha = 0.85f)),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    TactileRemoteButton(
                        onClick = { onCommand(RemoteCommand.CHANNEL_UP) },
                        icon = Icons.Rounded.KeyboardArrowUp,
                        label = "Canal +",
                        contentDescription = "Canal +",
                        enabled = isConnected || uiState.irModeActive,
                        modifier = Modifier.weight(1f),
                    )
                    TactileRemoteButton(
                        onClick = { onCommand(RemoteCommand.CHANNEL_DOWN) },
                        icon = Icons.Rounded.KeyboardArrowDown,
                        label = "Canal -",
                        contentDescription = "Canal -",
                        enabled = isConnected || uiState.irModeActive,
                        modifier = Modifier.weight(1f),
                    )
                    TactileRemoteButton(
                        onClick = { onCommand(RemoteCommand.INPUT_SOURCE) },
                        icon = Icons.AutoMirrored.Rounded.Input,
                        label = strings.btnSource,
                        contentDescription = strings.btnSource,
                        enabled = isConnected || uiState.irModeActive,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        // Seletor Direto de Entradas HDMI / TV
        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 560.dp),
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = CharcoalElevated.copy(alpha = 0.85f)),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Rounded.SettingsInputHdmi, contentDescription = null, tint = VioletPrimary)
                        Text(strings.hdmiInputsTitle, style = MaterialTheme.typography.titleMedium)
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf(
                            Triple("HDMI 1", RemoteCommand.HDMI_1, "hdmi_1_chip"),
                            Triple("HDMI 2", RemoteCommand.HDMI_2, "hdmi_2_chip"),
                            Triple("HDMI 3", RemoteCommand.HDMI_3, "hdmi_3_chip"),
                            Triple("HDMI 4", RemoteCommand.HDMI_4, "hdmi_4_chip"),
                            Triple("TV", RemoteCommand.INPUT_TV, "input_tv_chip"),
                        ).forEach { (label, cmd, tag) ->
                            FilterChip(
                                selected = false,
                                onClick = { onCommand(cmd) },
                                label = { Text(label) },
                                modifier = Modifier.testTag(tag),
                            )
                        }
                    }
                }
            }
        }

        // Temporizador para Desligar (Sleep Timer)
        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 560.dp),
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = CharcoalElevated.copy(alpha = 0.85f)),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Rounded.Timer, contentDescription = null, tint = VioletPrimary)
                            Text(strings.sleepTimerTitle, style = MaterialTheme.typography.titleMedium)
                        }
                        if (timerSec != null && timerSec > 0) {
                            val mins = timerSec / 60
                            val secs = timerSec % 60
                            Text(
                                text = String.format(Locale.getDefault(), "%02d:%02d", mins, secs),
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = StatusConnectedGreen,
                            )
                        } else {
                            Text(
                                text = strings.sleepTimerOff,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf(15, 30, 45, 60).forEach { mins ->
                            FilterChip(
                                selected = timerSec != null && (timerSec + 59) / 60 == mins,
                                onClick = { onStartSleepTimer(mins) },
                                label = { Text("$mins min") },
                                modifier = Modifier.testTag("sleep_${mins}_chip"),
                            )
                        }
                        if (timerSec != null) {
                            FilterChip(
                                selected = false,
                                onClick = onCancelSleepTimer,
                                label = { Text(strings.sleepTimerCancel) },
                                modifier = Modifier.testTag("sleep_cancel_chip"),
                            )
                        }
                    }
                }
            }
        }

        // Rotinas de 1 Toque (Macros)
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 560.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = VioletPrimary)
                    Text(strings.routinesTitle, style = MaterialTheme.typography.titleLarge)
                }
                TextButton(
                    onClick = { showNewRoutineDialog = true },
                    modifier = Modifier.testTag("add_routine_button"),
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(strings.addRoutine)
                }
            }
        }

        items(uiState.routines, key = { it.id }) { routine ->
            val icon = when (routine.iconKey) {
                "movie" -> Icons.Rounded.Movie
                "game" -> Icons.Rounded.SportsEsports
                "music" -> Icons.Rounded.MusicNote
                "bedtime" -> Icons.Rounded.Bedtime
                else -> Icons.Rounded.AutoAwesome
            }
            Card(
                onClick = { onRunRoutine(routine) },
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 560.dp)
                    .testTag("routine_${routine.id}"),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = CharcoalElevated.copy(alpha = 0.85f)),
                border = BorderStroke(1.dp, VioletPrimary.copy(alpha = 0.42f)),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(icon, contentDescription = null, tint = VioletPrimary)
                        Column {
                            Text(
                                text = routine.name,
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            )
                            Text(
                                text = routine.subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (routine.isCustom) {
                            IconButton(onClick = { onDeleteCustomRoutine(routine.id) }) {
                                Icon(Icons.Rounded.Delete, contentDescription = strings.deleteTv, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Icon(Icons.Rounded.PlayArrow, contentDescription = routine.name, tint = VioletPrimary)
                    }
                }
            }
        }

        // Wi-Fi / Infravermelho (IR) Hardware Card
        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 560.dp),
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = CharcoalElevated.copy(alpha = 0.85f)),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SettingsInputAntenna,
                            contentDescription = null,
                            tint = if (uiState.irInfo.hasEmitter) StatusConnectedGreen else StatusWarningAmber,
                        )
                        Text(strings.irSectionTitle, style = MaterialTheme.typography.titleMedium)
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = !uiState.irModeActive,
                            onClick = { onToggleIrMode(false) },
                            label = { Text("Wi-Fi") },
                            leadingIcon = { Icon(Icons.Rounded.Wifi, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            modifier = Modifier.testTag("mode_wifi_chip"),
                        )
                        FilterChip(
                            selected = uiState.irModeActive,
                            onClick = { onToggleIrMode(true) },
                            label = { Text("IR") },
                            leadingIcon = { Icon(Icons.Rounded.SettingsInputAntenna, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            modifier = Modifier.testTag("mode_ir_chip"),
                        )
                    }

                    Text(
                        text = if (uiState.irInfo.hasEmitter) {
                            "${strings.irReady} (${uiState.irInfo.frequencyRangesSummary})"
                        } else {
                            strings.irNoHardware
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    if (uiState.irModeActive && uiState.irInfo.hasEmitter) {
                        var irBrandExpanded by remember { mutableStateOf(false) }
                        ExposedDropdownMenuBox(
                            expanded = irBrandExpanded,
                            onExpandedChange = { irBrandExpanded = !irBrandExpanded },
                        ) {
                            OutlinedTextField(
                                value = uiState.irSelectedBrand.displayName,
                                onValueChange = {},
                                readOnly = true,
                                label = { Text(strings.brandLabel) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .menuAnchor(),
                            )
                            ExposedDropdownMenu(
                                expanded = irBrandExpanded,
                                onDismissRequest = { irBrandExpanded = false },
                            ) {
                                listOf(
                                    TvBrand.SAMSUNG,
                                    TvBrand.LG,
                                    TvBrand.SONY,
                                    TvBrand.PHILIPS,
                                    TvBrand.TCL,
                                    TvBrand.HISENSE,
                                ).forEach { b ->
                                    DropdownMenuItem(
                                        text = { Text(b.displayName) },
                                        onClick = {
                                            onSelectIrBrand(b)
                                            irBrandExpanded = false
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // TV Apps Header
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 560.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(strings.appsTitle, style = MaterialTheme.typography.titleLarge)
                if (canRefresh && isConnected) {
                    TextButton(onClick = onRefreshApps, enabled = !uiState.isLoadingApps) {
                        if (uiState.isLoadingApps) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                        Spacer(Modifier.width(4.dp))
                        Text(strings.appsRefresh)
                    }
                }
            }
        }

        if (!appsSupported) {
            item {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 560.dp),
                    shape = RoundedCornerShape(16.dp),
                    color = StatusWarningAmber.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, StatusWarningAmber.copy(alpha = 0.55f)),
                ) {
                    Text(
                        text = strings.appsUnsupported,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            }
        }

        items(uiState.tvApps, key = { it.id }) { app ->
            val accent = when (app.id) {
                "netflix" -> Color(0xFFE50914)
                "youtube" -> Color(0xFFFF0000)
                "prime" -> Color(0xFF00A8E1)
                "disney" -> Color(0xFF137388)
                "spotify" -> Color(0xFF1DB954)
                else -> MaterialTheme.colorScheme.primary
            }

            Card(
                onClick = { if (appsSupported && isConnected) onLaunchApp(app) },
                enabled = appsSupported && isConnected,
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 560.dp)
                    .height(68.dp),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = CharcoalElevated.copy(alpha = 0.85f)),
                border = BorderStroke(1.dp, accent.copy(alpha = if (appsSupported && isConnected) 0.55f else 0.18f)),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(12.dp)
                                .clip(CircleShape)
                                .background(accent),
                        )
                        Text(
                            text = app.name,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = app.name,
                        tint = if (appsSupported && isConnected) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

    if (showNewRoutineDialog) {
        var rName by remember { mutableStateOf("") }
        var selectedHdmi by remember { mutableStateOf<RemoteCommand?>(RemoteCommand.HDMI_1) }
        var selectedApp by remember { mutableStateOf<TvAppShortcut?>(null) }
        var selectedTimer by remember { mutableStateOf<Int?>(null) }

        AlertDialog(
            onDismissRequest = { showNewRoutineDialog = false },
            title = { Text(strings.addRoutine) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = rName,
                        onValueChange = { rName = it },
                        label = { Text(strings.routineNameLabel) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text("Entrada:", style = MaterialTheme.typography.labelMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            "Nenhuma" to null,
                            "HDMI 1" to RemoteCommand.HDMI_1,
                            "HDMI 2" to RemoteCommand.HDMI_2,
                        ).forEach { (lbl, cmd) ->
                            FilterChip(
                                selected = selectedHdmi == cmd,
                                onClick = { selectedHdmi = cmd },
                                label = { Text(lbl) },
                            )
                        }
                    }
                    Text("App:", style = MaterialTheme.typography.labelMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            "Nenhum" to null,
                            "Netflix" to TvAppShortcut("netflix", "Netflix", "netflix"),
                            "YouTube" to TvAppShortcut("youtube", "YouTube", "youtube"),
                        ).forEach { (lbl, app) ->
                            FilterChip(
                                selected = selectedApp?.id == app?.id,
                                onClick = { selectedApp = app },
                                label = { Text(lbl) },
                            )
                        }
                    }
                    Text("Timer:", style = MaterialTheme.typography.labelMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(null to "Sem timer", 30 to "30 min", 60 to "60 min").forEach { (m, lbl) ->
                            FilterChip(
                                selected = selectedTimer == m,
                                onClick = { selectedTimer = m },
                                label = { Text(lbl) },
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onAddCustomRoutine(rName, selectedHdmi, selectedApp, selectedTimer)
                        showNewRoutineDialog = false
                    },
                    enabled = rName.isNotBlank() && (selectedHdmi != null || selectedApp != null || selectedTimer != null),
                ) {
                    Text(strings.confirmPairing)
                }
            },
            dismissButton = {
                TextButton(onClick = { showNewRoutineDialog = false }) { Text(strings.cancel) }
            },
        )
    }
}
