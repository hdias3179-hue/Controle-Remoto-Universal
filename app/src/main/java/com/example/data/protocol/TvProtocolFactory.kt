package com.example.data.protocol

import android.content.Context
import com.example.model.ConnectionState
import com.example.model.ProtocolCapabilities
import com.example.model.RemoteCommand
import com.example.model.TvAppShortcut
import com.example.model.TvDevice
import com.example.model.TvProtocolType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object TvProtocolFactory {
    fun create(
        device: TvDevice,
        context: Context? = null,
        onLog: (String) -> Unit,
    ): TvProtocolAdapter {
        return when (device.protocolType) {
            TvProtocolType.SAMSUNG_WS -> SamsungTvAdapter(device, onLog)
            TvProtocolType.LG_WEBOS -> LgWebOsAdapter(device, onLog)
            TvProtocolType.ROKU_ECP -> RokuEcpAdapter(device, onLog)
            TvProtocolType.ANDROID_TV_V2 -> AndroidTvRemoteV2Adapter(device, context, onLog)
            TvProtocolType.SONY_BRAVIA -> SonyBraviaAdapter(device, onLog)
            TvProtocolType.PHILIPS_JOINTSPACE -> PhilipsJointSpaceAdapter(device, onLog)
            TvProtocolType.HISENSE_VIDAA -> HisenseVidaaAdapter(device, onLog)
            TvProtocolType.INFRARED, TvProtocolType.UNSUPPORTED -> UnsupportedProtocolAdapter(device)
        }
    }
}

private class UnsupportedProtocolAdapter(override val device: TvDevice) : TvProtocolAdapter {
    private val _state = MutableStateFlow(
        ProtocolConnectionEvent(
            ConnectionState.INCOMPATIBLE,
            "Protocol ${device.protocolType.label} requires IR hardware or unsupported firmware"
        )
    )
    override val connectionState: StateFlow<ProtocolConnectionEvent> = _state.asStateFlow()
    override val capabilities = ProtocolCapabilities(
        supportsPowerOff = false,
        supportsVolume = false,
        supportsChannel = false,
        supportsDpad = false,
        supportsPlayback = false,
        supportsInputSource = false,
    )

    override suspend fun connect(savedCredential: String) = _state.value
    override suspend fun submitPairingInput(input: String) = _state.value
    override suspend fun disconnect() = Unit
    override suspend fun checkReachable() = false
    override suspend fun sendCommand(command: RemoteCommand) =
        CommandResult.Unsupported("Model not compatible with Wi-Fi remote commands")
    override suspend fun sendText(text: String) = CommandResult.Unsupported("Unsupported")
    override suspend fun sendTouchpadDelta(dx: Float, dy: Float) = CommandResult.Unsupported("Unsupported")
    override suspend fun sendTouchpadClick() = CommandResult.Unsupported("Unsupported")
    override suspend fun launchApp(shortcut: TvAppShortcut) = CommandResult.Unsupported("Unsupported")
    override suspend fun fetchInstalledApps(): List<TvAppShortcut> = emptyList()
}
