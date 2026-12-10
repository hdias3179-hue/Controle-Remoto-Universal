package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.i18n.AppStringsProvider
import com.example.i18n.UiStrings
import com.example.model.ConnectionState
import com.example.model.RemoteCommand
import com.example.ui.theme.CharcoalElevated
import com.example.ui.theme.CharcoalHigh
import com.example.ui.theme.CrispWhite
import com.example.ui.theme.LavenderAccent
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.ObsidianBlack
import com.example.ui.theme.SerifBrandFontFamily
import com.example.ui.theme.StatusConnectedGreen
import com.example.ui.theme.StatusErrorCoral
import com.example.ui.theme.StatusWarningAmber
import com.example.ui.theme.VioletDeep
import com.example.ui.theme.VioletGlow
import com.example.ui.theme.VioletPrimary
import com.example.viewmodel.PairingDialogState

@Composable
fun AmbientVioletBackground(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width * 0.5f, size.height * 0.52f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        VioletPrimary.copy(alpha = 0.55f),
                        VioletDeep.copy(alpha = 0.25f),
                        Color.Transparent,
                    ),
                    center = center,
                    radius = size.maxDimension * 0.48f,
                ),
                radius = size.maxDimension * 0.48f,
                center = center,
            )
        }
        content()
    }
}

@Composable
fun RemoteControlHeader(
    strings: UiStrings,
    connectionState: ConnectionState,
    activeTvName: String?,
    onCastClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column {
            Text(
                text = buildAnnotatedString {
                    withStyle(
                        SpanStyle(
                            color = MaterialTheme.colorScheme.onBackground,
                            fontFamily = SerifBrandFontFamily,
                            fontStyle = FontStyle.Italic,
                            fontWeight = FontWeight.Bold,
                        )
                    ) {
                        append(strings.headerFirstWord)
                    }
                    withStyle(
                        SpanStyle(
                            color = LavenderAccent,
                            fontFamily = SerifBrandFontFamily,
                            fontStyle = FontStyle.Italic,
                            fontWeight = FontWeight.Bold,
                        )
                    ) {
                        append(strings.headerSecondWord)
                    }
                },
                fontSize = 24.sp,
            )
            if (!activeTvName.isNullOrBlank()) {
                val dotColor = when (connectionState) {
                    ConnectionState.CONNECTED -> StatusConnectedGreen
                    ConnectionState.CONNECTING, ConnectionState.AWAITING_PAIRING -> StatusWarningAmber
                    ConnectionState.FAILED, ConnectionState.INCOMPATIBLE -> StatusErrorCoral
                    ConnectionState.DISCONNECTED -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(dotColor),
                    )
                    Text(
                        text = activeTvName,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        IconButton(
            onClick = onCastClick,
            modifier = Modifier.testTag("header_cast_button"),
        ) {
            Icon(
                imageVector = if (connectionState == ConnectionState.CONNECTED) {
                    Icons.Rounded.CastConnected
                } else {
                    Icons.Rounded.Cast
                },
                contentDescription = strings.connect,
                tint = if (connectionState == ConnectionState.CONNECTED) {
                    StatusConnectedGreen
                } else {
                    MaterialTheme.colorScheme.onBackground
                },
                modifier = Modifier.size(26.dp),
            )
        }
    }
}

@Composable
fun FloatingPurpleBottomNav(
    selectedIndex: Int,
    labels: List<String>,
    icons: List<ImageVector>,
    routes: List<String>,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 18.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .shadow(
                    elevation = 16.dp,
                    shape = RoundedCornerShape(34.dp),
                    ambientColor = VioletPrimary,
                    spotColor = VioletPrimary,
                )
                .clip(RoundedCornerShape(34.dp))
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(VioletDeep, VioletPrimary, Color(0xFF7B3FF7))
                    )
                )
                .padding(horizontal = 8.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            labels.forEachIndexed { idx, label ->
                val isSelected = idx == selectedIndex
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                        .clip(RoundedCornerShape(26.dp))
                        .background(if (isSelected) CrispWhite else Color.Transparent)
                        .clickable { onSelect(idx) }
                        .testTag("nav_${routes[idx]}"),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            imageVector = icons[idx],
                            contentDescription = label,
                            tint = if (isSelected) VioletDeep else CrispWhite,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = MaterialTheme.typography.labelLarge.fontFamily,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                fontSize = 11.sp,
                            ),
                            color = if (isSelected) VioletDeep else CrispWhite.copy(alpha = 0.92f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ConnectionStatusPill(
    state: ConnectionState,
    strings: UiStrings,
    modifier: Modifier = Modifier,
) {
    val dotColor = when (state) {
        ConnectionState.CONNECTED -> StatusConnectedGreen
        ConnectionState.CONNECTING, ConnectionState.AWAITING_PAIRING -> StatusWarningAmber
        ConnectionState.FAILED, ConnectionState.INCOMPATIBLE -> StatusErrorCoral
        ConnectionState.DISCONNECTED -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    val infiniteTransition = rememberInfiniteTransition(label = "pulse")
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 0.4f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(900),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pulse_alpha",
    )

    val effectiveAlpha = if (state == ConnectionState.CONNECTING || state == ConnectionState.AWAITING_PAIRING) {
        pulseAlpha
    } else {
        1f
    }

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = CharcoalElevated.copy(alpha = 0.9f),
        border = BorderStroke(1.dp, dotColor.copy(alpha = 0.45f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(dotColor.copy(alpha = effectiveAlpha)),
            )
            Text(
                text = AppStringsProvider.connectionLabel(state, strings),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun TactileRemoteButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    label: String? = null,
    contentDescription: String,
    accentColor: Color = VioletPrimary,
    isAccentFilled: Boolean = false,
    enabled: Boolean = true,
    shape: Shape = RoundedCornerShape(22.dp),
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed && enabled) 0.92f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "btn_scale",
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            !enabled -> Color.White.copy(alpha = 0.08f)
            isPressed -> VioletGlow
            isAccentFilled -> accentColor.copy(alpha = 0.85f)
            else -> Color.White.copy(alpha = 0.16f)
        },
        label = "btn_border",
    )

    val containerBrush = if (isAccentFilled) {
        Brush.verticalGradient(listOf(accentColor, accentColor.copy(alpha = 0.82f)))
    } else {
        Brush.verticalGradient(listOf(CharcoalHigh.copy(alpha = 0.9f), CharcoalElevated.copy(alpha = 0.9f)))
    }

    val contentColor = when {
        !enabled -> Color.White.copy(alpha = 0.45f)
        isAccentFilled -> CrispWhite
        isPressed -> LavenderAccent
        else -> CrispWhite
    }

    Box(
        modifier = modifier
            .scale(scale)
            .minimumInteractiveComponentSize()
            .clip(shape)
            .background(containerBrush)
            .border(1.dp, borderColor, shape)
            .clickable(
                interactionSource = interactionSource,
                indication = androidx.compose.material3.ripple(color = accentColor),
                enabled = enabled,
                onClickLabel = contentDescription,
                onClick = onClick,
            )
            .padding(horizontal = 10.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = if (label == null) contentDescription else null,
                    tint = contentColor,
                    modifier = Modifier.size(21.dp),
                )
            }
            if (label != null) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    color = contentColor,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
fun CircularDpadCluster(
    onCommand: (RemoteCommand) -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    diameter: Dp = 216.dp,
) {
    Box(
        modifier = modifier
            .size(diameter)
            .shadow(16.dp, CircleShape, ambientColor = VioletPrimary.copy(alpha = 0.35f), spotColor = VioletPrimary.copy(alpha = 0.45f))
            .clip(CircleShape)
            .background(
                Brush.radialGradient(
                    colors = listOf(
                        CharcoalHigh,
                        CharcoalElevated,
                        ObsidianBlack,
                    )
                )
            )
            .border(1.3.dp, Color.White.copy(alpha = 0.18f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        DpadDirectionButton(
            icon = Icons.Rounded.KeyboardArrowUp,
            contentDescription = "Cima",
            enabled = enabled,
            onClick = { onCommand(RemoteCommand.UP) },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 10.dp)
                .testTag("dpad_up"),
        )
        DpadDirectionButton(
            icon = Icons.Rounded.KeyboardArrowDown,
            contentDescription = "Baixo",
            enabled = enabled,
            onClick = { onCommand(RemoteCommand.DOWN) },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 10.dp)
                .testTag("dpad_down"),
        )
        DpadDirectionButton(
            icon = Icons.Rounded.KeyboardArrowLeft,
            contentDescription = "Esquerda",
            enabled = enabled,
            onClick = { onCommand(RemoteCommand.LEFT) },
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = 10.dp)
                .testTag("dpad_left"),
        )
        DpadDirectionButton(
            icon = Icons.Rounded.KeyboardArrowRight,
            contentDescription = "Direita",
            enabled = enabled,
            onClick = { onCommand(RemoteCommand.RIGHT) },
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 10.dp)
                .testTag("dpad_right"),
        )

        TactileRemoteButton(
            onClick = { onCommand(RemoteCommand.OK) },
            label = "OK",
            contentDescription = "OK",
            accentColor = VioletPrimary,
            isAccentFilled = true,
            enabled = enabled,
            shape = CircleShape,
            modifier = Modifier
                .size(80.dp)
                .testTag("dpad_ok"),
        )
    }
}

@Composable
private fun DpadDirectionButton(
    icon: ImageVector,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed && enabled) 0.86f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "dpad_scale",
    )
    val tint = when {
        !enabled -> Color.White.copy(alpha = 0.4f)
        isPressed -> LavenderAccent
        else -> CrispWhite
    }

    Box(
        modifier = modifier
            .size(54.dp)
            .scale(scale)
            .clip(CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = androidx.compose.material3.ripple(color = VioletPrimary),
                enabled = enabled,
                onClickLabel = contentDescription,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(32.dp),
        )
    }
}

@Composable
fun PairingDialog(
    state: PairingDialogState,
    strings: UiStrings,
    onSubmitCode: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var code by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = strings.awaitingPairing,
                style = MaterialTheme.typography.titleLarge,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "${state.device.name} (${state.device.ipAddress})",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = state.hint.ifBlank { strings.pairingHintDefault },
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (state.requiresPinOrPsk) {
                    OutlinedTextField(
                        value = code,
                        onValueChange = { code = it },
                        label = { Text(strings.pairingCodeLabel) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("pairing_code_input"),
                    )
                }
            }
        },
        confirmButton = {
            if (state.requiresPinOrPsk) {
                Button(
                    onClick = { onSubmitCode(code) },
                    enabled = code.isNotBlank(),
                    modifier = Modifier.testTag("pairing_confirm_button"),
                ) {
                    Text(strings.confirmPairing)
                }
            } else {
                Button(
                    onClick = { onSubmitCode("") },
                    modifier = Modifier.testTag("pairing_retry_button"),
                ) {
                    Text(strings.retryConnect)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(strings.cancel)
            }
        },
    )
}
