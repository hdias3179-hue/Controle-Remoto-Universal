package com.example.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PrivacyTip
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.Vibration
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.i18n.UiStrings
import com.example.model.AppLanguage
import com.example.model.AppSettings
import com.example.model.AppThemeMode
import com.example.model.DiagnosticLog
import com.example.ui.theme.MonoFontFamily
import com.example.widget.RemoteNotificationHelper

@Composable
fun SettingsScreen(
    settings: AppSettings,
    logs: List<DiagnosticLog>,
    strings: UiStrings,
    onSetTheme: (AppThemeMode) -> Unit,
    onSetHaptic: (Boolean) -> Unit,
    onSetSound: (Boolean) -> Unit,
    onSetAutoReconnect: (Boolean) -> Unit,
    onSetLanguage: (AppLanguage) -> Unit,
    onOpenMyTvs: () -> Unit,
    onSetNotificationRemote: (Boolean) -> Unit = {},
    onPinWidget: () -> Unit = {},
    onNotificationDenied: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var showHelpDialog by remember { mutableStateOf(false) }
    var showAboutDialog by remember { mutableStateOf(false) }
    var showPrivacyDialog by remember { mutableStateOf(false) }
    var showLogsDialog by remember { mutableStateOf(false) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            onSetNotificationRemote(true)
        } else {
            onSetNotificationRemote(false)
            onNotificationDenied()
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("settings_lazy_column"),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        item {
            Text(
                text = strings.settingsTitle,
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 680.dp),
            )
        }

        // Theme Picker Card
        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 680.dp),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.Rounded.Palette, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text(strings.themeSetting, style = MaterialTheme.typography.titleMedium)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = settings.themeMode == AppThemeMode.DARK,
                            onClick = { onSetTheme(AppThemeMode.DARK) },
                            label = { Text(strings.themeDark) },
                            modifier = Modifier.testTag("theme_dark_chip"),
                        )
                        FilterChip(
                            selected = settings.themeMode == AppThemeMode.LIGHT,
                            onClick = { onSetTheme(AppThemeMode.LIGHT) },
                            label = { Text(strings.themeLight) },
                            modifier = Modifier.testTag("theme_light_chip"),
                        )
                        FilterChip(
                            selected = settings.themeMode == AppThemeMode.SYSTEM,
                            onClick = { onSetTheme(AppThemeMode.SYSTEM) },
                            label = { Text(strings.themeSystem) },
                        )
                    }
                }
            }
        }

        // Toggles Card
        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 680.dp),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            ) {
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    SettingsSwitchRow(
                        icon = Icons.Rounded.Vibration,
                        title = strings.hapticSetting,
                        checked = settings.hapticEnabled,
                        onCheckedChange = onSetHaptic,
                        tag = "switch_haptic",
                    )
                    SettingsSwitchRow(
                        icon = Icons.Rounded.VolumeUp,
                        title = strings.soundSetting,
                        checked = settings.soundEnabled,
                        onCheckedChange = onSetSound,
                        tag = "switch_sound",
                    )
                    SettingsSwitchRow(
                        icon = Icons.Rounded.Sync,
                        title = strings.autoReconnectSetting,
                        checked = settings.autoReconnect,
                        onCheckedChange = onSetAutoReconnect,
                        tag = "switch_auto_reconnect",
                    )
                    SettingsSwitchRow(
                        icon = Icons.Rounded.NotificationsActive,
                        title = strings.notificationRemoteSetting,
                        checked = settings.notificationRemoteEnabled,
                        onCheckedChange = { wantEnable ->
                            if (!wantEnable) {
                                onSetNotificationRemote(false)
                            } else if (RemoteNotificationHelper.hasNotificationPermission(context)) {
                                onSetNotificationRemote(true)
                            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                onSetNotificationRemote(true)
                            }
                        },
                        tag = "switch_notification_remote",
                    )
                }
            }
        }

        // Language Card
        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 680.dp),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.Rounded.Language, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text(strings.languageSetting, style = MaterialTheme.typography.titleMedium)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AppLanguage.entries.forEach { lang ->
                            FilterChip(
                                selected = settings.language == lang,
                                onClick = { onSetLanguage(lang) },
                                label = { Text(lang.displayName) },
                                modifier = Modifier.testTag("lang_chip_${lang.code}"),
                            )
                        }
                    }
                }
            }
        }

        // Navigation & Information Rows
        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 680.dp),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            ) {
                Column {
                    SettingsActionRow(
                        icon = Icons.Rounded.Widgets,
                        title = strings.pinWidgetSetting,
                        onClick = onPinWidget,
                        modifier = Modifier.testTag("pin_widget_row"),
                    )
                    SettingsActionRow(Icons.Rounded.Tv, strings.manageTvsSetting, onClick = onOpenMyTvs)
                    SettingsActionRow(Icons.AutoMirrored.Rounded.HelpOutline, strings.helpSetting, onClick = { showHelpDialog = true })
                    SettingsActionRow(Icons.Rounded.BugReport, "${strings.diagnosticLogs} (${logs.size})", onClick = { showLogsDialog = true })
                    SettingsActionRow(Icons.Rounded.Info, strings.aboutSetting, onClick = { showAboutDialog = true })
                    SettingsActionRow(Icons.Rounded.PrivacyTip, strings.privacySetting, onClick = { showPrivacyDialog = true })
                }
            }
        }
    }

    if (showHelpDialog) {
        AlertDialog(
            onDismissRequest = { showHelpDialog = false },
            title = { Text(strings.protocolGuideTitle) },
            text = {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        Text(
                            "• Samsung Smart TV (Tizen 2016+): WebSocket 8001/8002. Aceite o aviso na tela da TV na primeira conexão.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    item {
                        Text(
                            "• LG Smart TV (webOS): SSAP 3000/3001 + PointerInputSocket. Ative 'LG Connect Apps' na TV e aceite o pareamento.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    item {
                        Text(
                            "• Android TV / Google TV / TCL Google TV: Remote Protocol v2 TLS (6466/6467). Digite o código hexadecimal de 6 dígitos exibido na TV.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    item {
                        Text(
                            "• Roku TV / TCL Roku: ECP HTTP (8060). Ative 'Controle por apps móveis' em Configurações > Sistema.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    item {
                        Text(
                            "• Sony BRAVIA: IP Control / IRCC (80). Ative Chave Pré-Compartilhada (PSK) em Rede > Controle de IP.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    item {
                        Text(
                            "• Philips: JointSpace API v6 (1925/1926). Modelos Android mais novos requerem pareamento HTTPS Digest.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    item {
                        Text(
                            "• Hisense: Modelos Roku/Google TV conectam diretamente; VIDAA 2021+ requer certificado cliente RemoteNOW via MQTT TLS (36669).",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showHelpDialog = false }) { Text("OK") }
            },
        )
    }

    if (showAboutDialog) {
        AlertDialog(
            onDismissRequest = { showAboutDialog = false },
            title = { Text(strings.aboutSetting) },
            text = { Text(strings.aboutText, style = MaterialTheme.typography.bodyMedium) },
            confirmButton = { TextButton(onClick = { showAboutDialog = false }) { Text("OK") } },
        )
    }

    if (showPrivacyDialog) {
        AlertDialog(
            onDismissRequest = { showPrivacyDialog = false },
            title = { Text(strings.privacySetting) },
            text = { Text(strings.privacyText, style = MaterialTheme.typography.bodyMedium) },
            confirmButton = { TextButton(onClick = { showPrivacyDialog = false }) { Text("OK") } },
        )
    }

    if (showLogsDialog) {
        AlertDialog(
            onDismissRequest = { showLogsDialog = false },
            title = { Text(strings.diagnosticLogs) },
            text = {
                if (logs.isEmpty()) {
                    Text(strings.noLogsYet)
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(logs.take(40), key = { it.id }) { log ->
                            Text(
                                text = "[${log.level.name}] ${log.tag}: ${log.message}",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                            )
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showLogsDialog = false }) { Text("OK") } },
        )
    }
}

@Composable
private fun SettingsSwitchRow(
    icon: ImageVector,
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    tag: String,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Text(title, style = MaterialTheme.typography.bodyLarge)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(tag),
        )
    }
}

@Composable
private fun SettingsActionRow(
    icon: ImageVector,
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
        )
    }
}
