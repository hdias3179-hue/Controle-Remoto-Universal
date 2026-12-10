package com.example.ui.screens

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.automirrored.rounded.Input
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Dialpad
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SettingsInputHdmi
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.i18n.UiStrings
import com.example.model.ConnectionState
import com.example.model.RemoteCommand
import com.example.model.TvAppShortcut
import com.example.model.TvRoutine
import com.example.ui.components.CircularDpadCluster
import com.example.ui.components.RemoteControlHeader
import com.example.ui.components.TactileRemoteButton
import com.example.ui.theme.CharcoalElevated
import com.example.ui.theme.CharcoalHigh
import com.example.ui.theme.CharcoalSurface
import com.example.ui.theme.CrispWhite
import com.example.ui.theme.DisneyTealBright
import com.example.ui.theme.DisneyTealDark
import com.example.ui.theme.NetflixDark
import com.example.ui.theme.NetflixRed
import com.example.ui.theme.ObsidianBlack
import com.example.ui.theme.PowerRed
import com.example.ui.theme.StatusWarningAmber
import com.example.ui.theme.VioletPrimary
import com.example.ui.theme.YoutubeRed
import com.example.ui.theme.YoutubeWhite
import com.example.viewmodel.RemoteUiState
import java.util.Locale

/**
 * Tela principal do Controle Remoto:
 * - Sem área de mouse/touchpad (painel direcional circular D-Pad como controle principal)
 * - Som e vibração ao pressionar qualquer botão
 * - Atalhos rápidos para Temporizador, HDMI, Rotinas e Ditado por Voz no teclado
 * - 100% localizada em português
 */
@Composable
fun RemoteScreen(
    uiState: RemoteUiState,
    strings: UiStrings,
    onCommand: (RemoteCommand) -> Unit,
    onSendText: (String) -> Unit,
    onLaunchApp: (TvAppShortcut) -> Unit,
    onButtonFeedback: () -> Unit,
    onOpenCast: () -> Unit,
    onOpenChannelTab: () -> Unit,
    onStartSleepTimer: (Int) -> Unit = {},
    onCancelSleepTimer: () -> Unit = {},
    onRunRoutine: (TvRoutine) -> Unit = {},
    onShowMessage: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    // 0 = Direcional D-Pad (padrão), 1 = Teclado / Numérico
    var activeTopMode by remember { mutableIntStateOf(0) }
    var showTimerDialog by remember { mutableStateOf(false) }
    var showHdmiDialog by remember { mutableStateOf(false) }
    var showRoutinesDialog by remember { mutableStateOf(false) }

    val activeTv = uiState.activeTv
    val isConnected = uiState.connectionEvent.state == ConnectionState.CONNECTED
    val commandsEnabled = uiState.irModeActive || isConnected || activeTv != null
    val timerSec = uiState.sleepTimerRemainingSeconds

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("remote_lazy_column"),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // 1. Cabeçalho: Controle Remoto + Ícone Conectar
        item {
            RemoteControlHeader(
                strings = strings,
                connectionState = uiState.connectionEvent.state,
                activeTvName = if (uiState.irModeActive) {
                    "IR • ${uiState.irSelectedBrand.displayName}"
                } else {
                    activeTv?.name
                },
                onCastClick = {
                    onButtonFeedback()
                    onOpenCast()
                },
                modifier = Modifier.widthIn(max = 560.dp),
            )
        }

        // Badge ao vivo do Temporizador para Desligar (quando ativo)
        if (timerSec != null && timerSec > 0) {
            item {
                val mins = timerSec / 60
                val secs = timerSec % 60
                Surface(
                    onClick = { showTimerDialog = true },
                    modifier = Modifier
                        .widthIn(max = 560.dp)
                        .testTag("sleep_timer_badge"),
                    shape = RoundedCornerShape(20.dp),
                    color = VioletPrimary.copy(alpha = 0.24f),
                    border = BorderStroke(1.dp, VioletPrimary.copy(alpha = 0.7f)),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Bedtime,
                            contentDescription = null,
                            tint = CrispWhite,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = String.format(Locale.getDefault(), "Desligar TV em %02d:%02d", mins, secs),
                            style = MaterialTheme.typography.labelLarge,
                            color = CrispWhite,
                        )
                    }
                }
            }
        }

        // 2. Barra Superior: Ligar/Desligar (vermelho) | Seletor (Direcional / Teclado) | Início
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 560.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 62.dp, height = 46.dp)
                        .clip(RoundedCornerShape(23.dp))
                        .background(PowerRed)
                        .clickable { onCommand(RemoteCommand.POWER) }
                        .testTag("btn_power"),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PowerSettingsNew,
                        contentDescription = strings.btnPower,
                        tint = CrispWhite,
                        modifier = Modifier.size(22.dp),
                    )
                }

                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(25.dp))
                        .background(CharcoalElevated.copy(alpha = 0.92f))
                        .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(25.dp))
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ModeSelectorPillItem(
                        icon = Icons.Rounded.Add,
                        contentDescription = strings.tabRemote,
                        selected = activeTopMode == 0,
                        onClick = {
                            onButtonFeedback()
                            activeTopMode = 0
                        },
                        tag = "remote_tab_0",
                    )
                    ModeSelectorPillItem(
                        icon = Icons.Rounded.Dialpad,
                        contentDescription = strings.tabKeyboard,
                        selected = activeTopMode == 1,
                        onClick = {
                            onButtonFeedback()
                            activeTopMode = 1
                        },
                        tag = "remote_tab_1",
                    )
                }

                Box(
                    modifier = Modifier
                        .size(width = 62.dp, height = 46.dp)
                        .clip(RoundedCornerShape(23.dp))
                        .background(CharcoalElevated.copy(alpha = 0.92f))
                        .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(23.dp))
                        .clickable { onCommand(RemoteCommand.HOME) }
                        .testTag("btn_home"),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Home,
                        contentDescription = strings.btnHome,
                        tint = CrispWhite,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }

        if (uiState.irModeActive && !uiState.irInfo.hasEmitter) {
            item {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 560.dp),
                    shape = RoundedCornerShape(14.dp),
                    color = StatusWarningAmber.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, StatusWarningAmber.copy(alpha = 0.5f)),
                ) {
                    Text(
                        text = strings.irNoHardware,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier
                            .padding(10.dp)
                            .testTag("ir_no_hardware_banner"),
                    )
                }
            }
        }

        // 3. Área Interativa Central: Painel Direcional Circular (D-Pad) ou Teclado + Voz
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 560.dp),
                contentAlignment = Alignment.Center,
            ) {
                AnimatedContent(targetState = activeTopMode, label = "top_mode") { mode ->
                    if (mode == 0) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(26.dp))
                                .background(CharcoalElevated.copy(alpha = 0.72f))
                                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(26.dp))
                                .padding(vertical = 14.dp, horizontal = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularDpadCluster(
                                onCommand = onCommand,
                                enabled = commandsEnabled,
                                diameter = 204.dp,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                TactileRemoteButton(
                                    onClick = { onCommand(RemoteCommand.BACK) },
                                    icon = Icons.AutoMirrored.Rounded.ArrowBack,
                                    label = strings.btnBack,
                                    contentDescription = strings.btnBack,
                                    enabled = commandsEnabled,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("btn_back"),
                                )
                                TactileRemoteButton(
                                    onClick = { onCommand(RemoteCommand.MENU) },
                                    icon = Icons.Rounded.Menu,
                                    label = strings.btnMenu,
                                    contentDescription = strings.btnMenu,
                                    enabled = commandsEnabled,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("btn_menu"),
                                )
                                TactileRemoteButton(
                                    onClick = { onCommand(RemoteCommand.INPUT_SOURCE) },
                                    icon = Icons.AutoMirrored.Rounded.Input,
                                    label = strings.btnSource,
                                    contentDescription = strings.btnSource,
                                    enabled = commandsEnabled,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("btn_input"),
                                )
                            }
                        }
                    } else {
                        InlineKeyboardPanel(
                            supported = !uiState.irModeActive && (activeTv?.capabilities?.supportsKeyboard != false),
                            strings = strings,
                            onSendText = onSendText,
                            onCommand = onCommand,
                            onButtonFeedback = onButtonFeedback,
                            onVoiceUnavailable = { onShowMessage(strings.voiceUnavailable) },
                        )
                    }
                }
            }
        }

        // 4. Painel Inferior (Canal | Grade 3x2 | Volume + Mudo Branco | Apps + Ações Rápidas)
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 560.dp)
                    .clip(RoundedCornerShape(28.dp))
                    .background(CharcoalSurface.copy(alpha = 0.78f))
                    .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(28.dp))
                    .padding(horizontal = 14.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Seletor vertical de Canal
                    Column(
                        modifier = Modifier
                            .width(68.dp)
                            .height(176.dp)
                            .clip(RoundedCornerShape(34.dp))
                            .background(CharcoalElevated.copy(alpha = 0.85f))
                            .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(34.dp))
                            .padding(vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(50.dp)
                                .clip(CircleShape)
                                .clickable { onCommand(RemoteCommand.CHANNEL_UP) }
                                .testTag("btn_ch_up"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = "Canal +", tint = CrispWhite)
                        }
                        Text(
                            text = strings.btnChannelLabel,
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold, fontSize = 12.sp),
                            color = CrispWhite,
                        )
                        Box(
                            modifier = Modifier
                                .size(50.dp)
                                .clip(CircleShape)
                                .clickable { onCommand(RemoteCommand.CHANNEL_DOWN) }
                                .testTag("btn_ch_down"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Canal -", tint = CrispWhite)
                        }
                    }

                    // Grade central 3x2
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            DeckOvalButton(
                                icon = Icons.Rounded.SkipPrevious,
                                contentDescription = "Retroceder",
                                onClick = { onCommand(RemoteCommand.REWIND) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("btn_rewind"),
                            )
                            DeckOvalButton(
                                icon = Icons.Rounded.SkipNext,
                                contentDescription = "Avançar",
                                onClick = { onCommand(RemoteCommand.FAST_FORWARD) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("btn_ff"),
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            DeckOvalButton(
                                icon = Icons.Rounded.Pause,
                                contentDescription = "Reproduzir ou Pausar",
                                onClick = { onCommand(RemoteCommand.PLAY_PAUSE) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("btn_play"),
                            )
                            DeckOvalButton(
                                label = strings.btnChList,
                                contentDescription = strings.btnChList,
                                onClick = {
                                    onButtonFeedback()
                                    onOpenChannelTab()
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("btn_ch_list"),
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            DeckOvalButton(
                                icon = Icons.Rounded.Keyboard,
                                contentDescription = strings.tabKeyboard,
                                onClick = {
                                    onButtonFeedback()
                                    activeTopMode = if (activeTopMode == 1) 0 else 1
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("btn_keyboard_toggle"),
                            )
                            DeckOvalButton(
                                icon = Icons.Rounded.Settings,
                                contentDescription = strings.btnSettings,
                                onClick = { onCommand(RemoteCommand.SETTINGS) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("btn_settings"),
                            )
                        }
                    }

                    // Seletor vertical de Volume com botão Mudo branco circular
                    Column(
                        modifier = Modifier
                            .width(68.dp)
                            .height(176.dp)
                            .clip(RoundedCornerShape(34.dp))
                            .background(CharcoalElevated.copy(alpha = 0.85f))
                            .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(34.dp))
                            .padding(vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(50.dp)
                                .clip(CircleShape)
                                .clickable { onCommand(RemoteCommand.VOLUME_UP) }
                                .testTag("btn_vol_up"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.VolumeUp, contentDescription = "Volume +", tint = CrispWhite)
                        }
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(CrispWhite)
                                .clickable { onCommand(RemoteCommand.MUTE) }
                                .testTag("btn_mute"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.VolumeOff,
                                contentDescription = strings.btnMute,
                                tint = ObsidianBlack,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(50.dp)
                                .clip(CircleShape)
                                .clickable { onCommand(RemoteCommand.VOLUME_DOWN) }
                                .testTag("btn_vol_down"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.VolumeDown, contentDescription = "Volume -", tint = CrispWhite)
                        }
                    }
                }

                // Pílulas rápidas extras: Timer | HDMI | Rotinas
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    QuickUtilityChip(
                        icon = Icons.Rounded.Timer,
                        label = "Timer",
                        active = timerSec != null,
                        onClick = {
                            onButtonFeedback()
                            showTimerDialog = true
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("quick_timer_button"),
                    )
                    QuickUtilityChip(
                        icon = Icons.Rounded.SettingsInputHdmi,
                        label = "HDMI",
                        active = false,
                        onClick = {
                            onButtonFeedback()
                            showHdmiDialog = true
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("quick_hdmi_button"),
                    )
                    QuickUtilityChip(
                        icon = Icons.Rounded.AutoAwesome,
                        label = "Rotinas",
                        active = false,
                        onClick = {
                            onButtonFeedback()
                            showRoutinesDialog = true
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("quick_routines_button"),
                    )
                }

                // Pílulas rápidas: NETFLIX | YouTube | Disney+
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                            .clip(RoundedCornerShape(22.dp))
                            .background(NetflixDark)
                            .border(1.dp, Color.White.copy(alpha = 0.1f), RoundedCornerShape(22.dp))
                            .clickable { onLaunchApp(TvAppShortcut("netflix", "Netflix", "netflix")) }
                            .testTag("app_shortcut_netflix"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "NETFLIX",
                            color = NetflixRed,
                            fontWeight = FontWeight.Black,
                            fontSize = 13.sp,
                            letterSpacing = 0.5.sp,
                        )
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                            .clip(RoundedCornerShape(22.dp))
                            .background(YoutubeWhite)
                            .clickable { onLaunchApp(TvAppShortcut("youtube", "YouTube", "youtube")) }
                            .testTag("app_shortcut_youtube"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(width = 20.dp, height = 14.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(YoutubeRed),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = null,
                                    tint = CrispWhite,
                                    modifier = Modifier.size(12.dp),
                                )
                            }
                            Text(
                                text = "YouTube",
                                color = ObsidianBlack,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                            .clip(RoundedCornerShape(22.dp))
                            .background(Brush.horizontalGradient(listOf(DisneyTealDark, DisneyTealBright)))
                            .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(22.dp))
                            .clickable { onLaunchApp(TvAppShortcut("disney", "Disney+", "disney")) }
                            .testTag("app_shortcut_disney"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Disney+",
                            color = CrispWhite,
                            fontWeight = FontWeight.Bold,
                            fontStyle = FontStyle.Italic,
                            fontSize = 14.sp,
                        )
                    }
                }
            }
        }
    }

    if (showTimerDialog) {
        AlertDialog(
            onDismissRequest = { showTimerDialog = false },
            title = { Text(strings.sleepTimerTitle) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(15, 30, 45, 60).forEach { mins ->
                        Button(
                            onClick = {
                                onStartSleepTimer(mins)
                                showTimerDialog = false
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = VioletPrimary),
                        ) {
                            Text("$mins min")
                        }
                    }
                    if (timerSec != null) {
                        OutlinedButton(
                            onClick = {
                                onCancelSleepTimer()
                                showTimerDialog = false
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(strings.sleepTimerCancel)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showTimerDialog = false }) { Text(strings.cancel) }
            },
        )
    }

    if (showHdmiDialog) {
        AlertDialog(
            onDismissRequest = { showHdmiDialog = false },
            title = { Text(strings.hdmiInputsTitle) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        "HDMI 1" to RemoteCommand.HDMI_1,
                        "HDMI 2" to RemoteCommand.HDMI_2,
                        "HDMI 3" to RemoteCommand.HDMI_3,
                        "HDMI 4" to RemoteCommand.HDMI_4,
                        "TV Ao Vivo" to RemoteCommand.INPUT_TV,
                    ).forEach { (label, cmd) ->
                        Button(
                            onClick = {
                                onCommand(cmd)
                                showHdmiDialog = false
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = CharcoalHigh),
                        ) {
                            Text(label, color = CrispWhite)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showHdmiDialog = false }) { Text(strings.cancel) }
            },
        )
    }

    if (showRoutinesDialog) {
        AlertDialog(
            onDismissRequest = { showRoutinesDialog = false },
            title = { Text(strings.routinesTitle) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    uiState.routines.forEach { routine ->
                        Button(
                            onClick = {
                                onRunRoutine(routine)
                                showRoutinesDialog = false
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = CharcoalHigh),
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Text(routine.name, color = CrispWhite, fontWeight = FontWeight.Bold)
                                Text(routine.subtitle, color = CrispWhite.copy(alpha = 0.72f), fontSize = 11.sp)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showRoutinesDialog = false }) { Text(strings.cancel) }
            },
        )
    }
}

@Composable
private fun QuickUtilityChip(
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .height(38.dp)
            .clip(RoundedCornerShape(19.dp))
            .background(if (active) VioletPrimary.copy(alpha = 0.35f) else CharcoalHigh.copy(alpha = 0.7f))
            .border(
                1.dp,
                if (active) VioletPrimary else Color.White.copy(alpha = 0.14f),
                RoundedCornerShape(19.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = CrispWhite, modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(5.dp))
        Text(
            text = label,
            color = CrispWhite,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

@Composable
private fun ModeSelectorPillItem(
    icon: ImageVector,
    contentDescription: String,
    selected: Boolean,
    onClick: () -> Unit,
    tag: String,
) {
    Box(
        modifier = Modifier
            .size(width = 56.dp, height = 38.dp)
            .clip(RoundedCornerShape(19.dp))
            .background(if (selected) VioletPrimary else Color.Transparent)
            .clickable(onClick = onClick)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (selected) CrispWhite else CrispWhite.copy(alpha = 0.72f),
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun DeckOvalButton(
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    label: String? = null,
) {
    Box(
        modifier = modifier
            .height(52.dp)
            .clip(RoundedCornerShape(26.dp))
            .background(CharcoalHigh.copy(alpha = 0.75f))
            .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(26.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = CrispWhite,
                modifier = Modifier.size(22.dp),
            )
        } else if (label != null) {
            Text(
                text = label,
                color = CrispWhite,
                fontWeight = FontWeight.Bold,
                fontSize = 10.sp,
                lineHeight = 12.sp,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun InlineKeyboardPanel(
    supported: Boolean,
    strings: UiStrings,
    onSendText: (String) -> Unit,
    onCommand: (RemoteCommand) -> Unit,
    onButtonFeedback: () -> Unit,
    onVoiceUnavailable: () -> Unit,
) {
    var inputText by remember { mutableStateOf("") }
    var uppercase by remember { mutableStateOf(false) }

    val voiceLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val matches = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            val spoken = matches?.firstOrNull()?.trim().orEmpty()
            if (spoken.isNotBlank()) {
                inputText = spoken
                onSendText(spoken)
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(26.dp))
            .background(CharcoalElevated.copy(alpha = 0.85f))
            .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(26.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (!supported) {
            Text(
                text = strings.keyboardUnsupported,
                style = MaterialTheme.typography.bodyMedium,
                color = StatusWarningAmber,
            )
        }
        OutlinedTextField(
            value = inputText,
            onValueChange = { inputText = it },
            placeholder = { Text(strings.keyboardPlaceholder) },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("tv_keyboard_input"),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    onSendText(inputText)
                    inputText = ""
                },
                enabled = inputText.isNotBlank(),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("tv_keyboard_send"),
                colors = ButtonDefaults.buttonColors(containerColor = VioletPrimary),
            ) {
                Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(strings.keyboardSend)
            }
            Button(
                onClick = {
                    onButtonFeedback()
                    try {
                        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR")
                            putExtra(RecognizerIntent.EXTRA_PROMPT, strings.voicePrompt)
                        }
                        voiceLauncher.launch(intent)
                    } catch (_: Throwable) {
                        onVoiceUnavailable()
                    }
                },
                modifier = Modifier
                    .height(48.dp)
                    .testTag("tv_keyboard_voice"),
                colors = ButtonDefaults.buttonColors(containerColor = CharcoalHigh),
            ) {
                Icon(Icons.Rounded.Mic, contentDescription = strings.voiceDictate, modifier = Modifier.size(18.dp))
            }
            OutlinedButton(
                onClick = { onCommand(RemoteCommand.BACKSPACE) },
                modifier = Modifier.height(48.dp),
            ) {
                Icon(Icons.AutoMirrored.Rounded.Backspace, contentDescription = strings.keyboardDelete)
            }
            OutlinedButton(
                onClick = {
                    onButtonFeedback()
                    uppercase = !uppercase
                },
                modifier = Modifier.height(48.dp),
            ) {
                Text(if (uppercase) "ABC" else "abc")
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            "1234567890".forEach { ch ->
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(38.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(CharcoalHigh)
                        .clickable { onSendText(ch.toString()) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(ch.toString(), color = CrispWhite, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
