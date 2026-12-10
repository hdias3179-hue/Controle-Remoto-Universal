package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AddLink
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.i18n.UiStrings
import com.example.model.DiscoveredTv
import com.example.model.TvBrand
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.StatusConnectedGreen
import com.example.ui.theme.StatusErrorCoral
import com.example.ui.theme.StatusWarningAmber
import com.example.viewmodel.RemoteUiState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiscoveryScreen(
    uiState: RemoteUiState,
    strings: UiStrings,
    onStartDiscovery: () -> Unit,
    onConnectDiscovered: (DiscoveredTv) -> Unit,
    onManualAdd: (ip: String, name: String, brand: TvBrand, mac: String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        // Even if denied, SSDP/manual IP probing can run over INTERNET permission
        onStartDiscovery()
    }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.NEARBY_WIFI_DEVICES
            ) == PackageManager.PERMISSION_GRANTED
            if (granted) {
                onStartDiscovery()
            } else {
                permissionLauncher.launch(Manifest.permission.NEARBY_WIFI_DEVICES)
            }
        } else {
            onStartDiscovery()
        }
    }

    var manualIp by remember { mutableStateOf("") }
    var manualName by remember { mutableStateOf("") }
    var manualMac by remember { mutableStateOf("") }
    var selectedBrand by remember { mutableStateOf(TvBrand.SAMSUNG) }
    var brandMenuExpanded by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 680.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("discovery_back_button")) {
                        Icon(
                            Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = strings.btnBack,
                            tint = MaterialTheme.colorScheme.onBackground,
                        )
                    }
                    Text(
                        text = strings.searchTvs,
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                }
                IconButton(
                    onClick = onStartDiscovery,
                    enabled = !uiState.isSearching,
                    modifier = Modifier.testTag("discovery_refresh_button"),
                ) {
                    Icon(
                        Icons.Rounded.Refresh,
                        contentDescription = strings.searchTvs,
                        tint = MaterialTheme.colorScheme.onBackground,
                    )
                }
            }
        }

        if (!uiState.isWifiConnected) {
            item {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 680.dp),
                    shape = RoundedCornerShape(16.dp),
                    color = StatusWarningAmber.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, StatusWarningAmber.copy(alpha = 0.6f)),
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.WifiOff, contentDescription = null, tint = StatusWarningAmber)
                        Text(strings.wifiRequiredWarning, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }

        // Radar Searching Card
        if (uiState.isSearching) {
            item {
                val transition = rememberInfiniteTransition(label = "radar")
                val scale by transition.animateFloat(
                    initialValue = 0.85f,
                    targetValue = 1.35f,
                    animationSpec = infiniteRepeatable(tween(1200), RepeatMode.Restart),
                    label = "radar_scale",
                )
                val alpha by transition.animateFloat(
                    initialValue = 0.65f,
                    targetValue = 0f,
                    animationSpec = infiniteRepeatable(tween(1200), RepeatMode.Restart),
                    label = "radar_alpha",
                )

                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 680.dp)
                        .testTag("discovery_searching_card"),
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(84.dp)) {
                            Box(
                                modifier = Modifier
                                    .size(74.dp)
                                    .scale(scale)
                                    .alpha(alpha)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                            )
                            Box(
                                modifier = Modifier
                                    .size(54.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primaryContainer),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Radar,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(28.dp),
                                )
                            }
                        }
                        Text(
                            text = strings.searchingNearby,
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = "SSDP • UPnP • mDNS (_androidtvremote2 / _googlecast)",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        // Discovered TVs
        if (uiState.discoveredTvs.isNotEmpty()) {
            items(uiState.discoveredTvs, key = { it.uniqueKey }) { discovered ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 680.dp),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Tv,
                            contentDescription = null,
                            tint = if (discovered.isCompatible) MaterialTheme.colorScheme.primary else StatusErrorCoral,
                            modifier = Modifier.size(32.dp),
                        )
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                text = discovered.name,
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            )
                            Text(
                                text = listOf(discovered.brand.displayName, discovered.modelName)
                                    .filter { it.isNotBlank() }
                                    .joinToString(" • "),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = "${discovered.ipAddress}:${discovered.port} • ${discovered.discoverySource}",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = if (discovered.isCompatible) strings.disconnected else strings.incompatibleModel,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (discovered.isCompatible) StatusConnectedGreen else StatusErrorCoral,
                            )
                        }
                        Button(
                            onClick = { onConnectDiscovered(discovered) },
                            enabled = discovered.isCompatible,
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Text(strings.connect)
                        }
                    }
                }
            }
        } else if (!uiState.isSearching && uiState.searchCompletedOnce) {
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 680.dp)
                        .testTag("discovery_empty_card"),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(strings.noTvFound, style = MaterialTheme.typography.titleMedium)
                        Text(
                            strings.noTvFoundHint,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedButton(onClick = onStartDiscovery) {
                            Text(strings.searchTvs)
                        }
                    }
                }
            }
        }

        // Manual IP / Brand Addition with Real TCP Probe
        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 680.dp),
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Rounded.AddLink, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text(strings.manualAddTitle, style = MaterialTheme.typography.titleLarge)
                    }

                    ExposedDropdownMenuBox(
                        expanded = brandMenuExpanded,
                        onExpandedChange = { brandMenuExpanded = !brandMenuExpanded },
                    ) {
                        OutlinedTextField(
                            value = selectedBrand.displayName,
                            onValueChange = {},
                            readOnly = true,
                            label = { Text(strings.brandLabel) },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = brandMenuExpanded) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .menuAnchor()
                                .testTag("manual_brand_dropdown"),
                        )
                        ExposedDropdownMenu(
                            expanded = brandMenuExpanded,
                            onDismissRequest = { brandMenuExpanded = false },
                        ) {
                            TvBrand.entries.filter { it != TvBrand.INFRARED_GENERIC }.forEach { brand ->
                                DropdownMenuItem(
                                    text = { Text(brand.displayName) },
                                    onClick = {
                                        selectedBrand = brand
                                        brandMenuExpanded = false
                                    },
                                )
                            }
                        }
                    }

                    OutlinedTextField(
                        value = manualIp,
                        onValueChange = { manualIp = it },
                        label = { Text(strings.ipAddressLabel) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("manual_ip_input"),
                    )

                    OutlinedTextField(
                        value = manualName,
                        onValueChange = { manualName = it },
                        label = { Text(strings.tvNameLabel) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    OutlinedTextField(
                        value = manualMac,
                        onValueChange = { manualMac = it },
                        label = { Text(strings.macOptionalLabel) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    if (uiState.manualProbeError != null) {
                        Text(
                            text = "${strings.manualNotReachable} (${uiState.manualProbeError})",
                            style = MaterialTheme.typography.bodyMedium,
                            color = StatusErrorCoral,
                        )
                    }

                    Button(
                        onClick = { onManualAdd(manualIp, manualName, selectedBrand, manualMac) },
                        enabled = manualIp.isNotBlank() && !uiState.manualProbeInProgress,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .testTag("manual_verify_button"),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        if (uiState.manualProbeInProgress) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                color = MaterialTheme.colorScheme.onPrimary,
                                strokeWidth = 2.dp,
                            )
                        } else {
                            Text(strings.verifyAndAdd)
                        }
                    }
                }
            }
        }
    }
}
