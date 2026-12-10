package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.i18n.UiStrings
import com.example.model.ConnectionState
import com.example.model.TvDevice
import com.example.ui.components.ConnectionStatusPill
import com.example.ui.components.RemoteControlHeader
import com.example.ui.theme.CharcoalElevated
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.StatusConnectedGreen
import com.example.ui.theme.StatusErrorCoral
import com.example.viewmodel.RemoteUiState

/**
 * Cast & My TVs Hub: combines the brand showcase, "Adicionar TV" / "Procurar TVs" CTAs,
 * connection status indicator, and full saved TV management in the matching violet-obsidian aesthetic.
 */
@Composable
fun MyTvsScreen(
    uiState: RemoteUiState,
    savedTvs: List<TvDevice>,
    strings: UiStrings,
    onAddTv: () -> Unit,
    onConnect: (TvDevice) -> Unit,
    onDisconnect: () -> Unit,
    onRename: (String, String) -> Unit,
    onSetPrimary: (String) -> Unit,
    onDelete: (String) -> Unit,
    onCheckConnection: (TvDevice, (Boolean) -> Unit) -> Unit,
    modifier: Modifier = Modifier,
) {
    var renameTarget by remember { mutableStateOf<TvDevice?>(null) }
    var renameText by remember { mutableStateOf("") }
    var infoTarget by remember { mutableStateOf<TvDevice?>(null) }
    var probeStatusMap by remember { mutableStateOf<Map<String, Boolean>>(emptyMap()) }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        item {
            RemoteControlHeader(
                strings = strings,
                connectionState = uiState.connectionEvent.state,
                activeTvName = uiState.activeTv?.name,
                onCastClick = onAddTv,
                modifier = Modifier.widthIn(max = 560.dp),
            )
        }

        // Hero Cast Card with Smart TV art + Add TV / Search TVs CTAs
        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 560.dp),
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = CharcoalElevated.copy(alpha = 0.85f)),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
            ) {
                Column {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(150.dp)
                            .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)),
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.img_smart_tv_hero_1796921811631),
                            contentDescription = "Smart TV",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.verticalGradient(
                                        listOf(Color.Transparent, CharcoalElevated.copy(alpha = 0.94f))
                                    )
                                ),
                        )
                        Column(
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            ConnectionStatusPill(state = uiState.connectionEvent.state, strings = strings)
                            Text(
                                text = strings.tagline,
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            onClick = onAddTv,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("mytvs_add_button"),
                            shape = RoundedCornerShape(16.dp),
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(6.dp))
                            Text(strings.addTv, maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = onAddTv,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("home_search_tvs_button"),
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)),
                        ) {
                            Icon(Icons.Rounded.Radar, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(6.dp))
                            Text(strings.searchTvs, maxLines = 1)
                        }
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 560.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(strings.myTvsTitle, style = MaterialTheme.typography.titleLarge)
                Text(
                    text = "${savedTvs.size}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary,
                )
            }
        }

        if (savedTvs.isEmpty()) {
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 560.dp),
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(containerColor = CharcoalElevated.copy(alpha = 0.78f)),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(Icons.Rounded.Tv, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(40.dp))
                        Text(strings.noSavedTvs, style = MaterialTheme.typography.titleMedium)
                        Text(strings.noSavedTvsHint, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        } else {
            items(savedTvs, key = { it.id }) { tv ->
                val isConnected = uiState.activeTv?.id == tv.id && uiState.connectionEvent.state == ConnectionState.CONNECTED
                val probeState = probeStatusMap[tv.id]

                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 560.dp),
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(containerColor = CharcoalElevated.copy(alpha = 0.85f)),
                    border = BorderStroke(
                        1.dp,
                        if (isConnected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.12f)
                    ),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(tv.name, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold))
                                    if (tv.isPrimary) {
                                        Surface(shape = RoundedCornerShape(6.dp), color = MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)) {
                                            Text(
                                                strings.primaryBadge,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = "${tv.brand.displayName} • ${tv.protocolType.label}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = "${tv.ipAddress}:${tv.port}",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                                    color = MaterialTheme.colorScheme.secondary,
                                )
                            }

                            Row {
                                IconButton(onClick = { onSetPrimary(tv.id) }) {
                                    Icon(
                                        imageVector = if (tv.isPrimary) Icons.Rounded.Star else Icons.Rounded.StarOutline,
                                        contentDescription = strings.setPrimary,
                                        tint = if (tv.isPrimary) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                IconButton(onClick = {
                                    renameTarget = tv
                                    renameText = tv.name
                                }) {
                                    Icon(Icons.Rounded.Edit, contentDescription = strings.renameTv)
                                }
                                IconButton(onClick = { infoTarget = tv }) {
                                    Icon(Icons.Rounded.Info, contentDescription = strings.deviceInfo)
                                }
                                IconButton(onClick = { onDelete(tv.id) }) {
                                    Icon(Icons.Rounded.DeleteOutline, contentDescription = strings.deleteTv, tint = StatusErrorCoral)
                                }
                            }
                        }

                        if (probeState != null) {
                            Text(
                                text = if (probeState) strings.reachableOk else strings.unreachableErr,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (probeState) StatusConnectedGreen else StatusErrorCoral,
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            OutlinedButton(
                                onClick = {
                                    onCheckConnection(tv) { reachable ->
                                        probeStatusMap = probeStatusMap + (tv.id to reachable)
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(14.dp),
                            ) {
                                Icon(Icons.Rounded.NetworkCheck, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.size(6.dp))
                                Text(strings.checkConnection, maxLines = 1)
                            }
                            if (isConnected) {
                                FilledTonalButton(
                                    onClick = onDisconnect,
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(14.dp),
                                ) {
                                    Text(strings.disconnect, maxLines = 1)
                                }
                            } else {
                                Button(
                                    onClick = { onConnect(tv) },
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(14.dp),
                                ) {
                                    Text(strings.reconnect, maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    renameTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text(strings.renameTv) },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onRename(target.id, renameText)
                        renameTarget = null
                    },
                    enabled = renameText.isNotBlank(),
                ) {
                    Text(strings.confirmPairing)
                }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text(strings.cancel) }
            },
        )
    }

    infoTarget?.let { info ->
        AlertDialog(
            onDismissRequest = { infoTarget = null },
            title = { Text(info.name) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("${strings.brandLabel}: ${info.brand.displayName}", style = MaterialTheme.typography.bodyMedium)
                    if (info.modelName.isNotBlank()) {
                        Text("${strings.infoModelLabel}: ${info.modelName}", style = MaterialTheme.typography.bodyMedium)
                    }
                    Text("IP: ${info.ipAddress}:${info.port}", style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily))
                    if (info.macAddress.isNotBlank()) {
                        Text("MAC: ${info.macAddress}", style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily))
                    }
                    Text("${strings.infoProtocolLabel}: ${info.protocolType.label}", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "${strings.infoSavedTokenLabel}: ${if (info.hasSavedCredential) strings.infoEncryptedValue else strings.infoNoneValue}",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        "${strings.tabKeyboard}: ${if (info.capabilities.supportsKeyboard) "Sim" else "Não"} | ${strings.tabApps}: ${if (info.capabilities.supportsAppLaunch) "Sim" else "Não"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { infoTarget = null }) { Text("OK") }
            },
        )
    }
}
