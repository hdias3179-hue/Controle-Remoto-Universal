package com.example.model

enum class TvBrand(
    val displayName: String,
    val defaultPort: Int,
    val defaultProtocol: TvProtocolType,
) {
    SAMSUNG("Samsung Smart TV", 8001, TvProtocolType.SAMSUNG_WS),
    LG("LG Smart TV", 3000, TvProtocolType.LG_WEBOS),
    ANDROID_TV("Android TV", 6466, TvProtocolType.ANDROID_TV_V2),
    GOOGLE_TV("Google TV", 6466, TvProtocolType.ANDROID_TV_V2),
    SONY("Sony Smart TV", 80, TvProtocolType.SONY_BRAVIA),
    TCL("TCL Smart TV", 6466, TvProtocolType.ANDROID_TV_V2),
    PHILIPS("Philips Smart TV", 1925, TvProtocolType.PHILIPS_JOINTSPACE),
    ROKU("Roku TV", 8060, TvProtocolType.ROKU_ECP),
    HISENSE("Hisense Smart TV", 36669, TvProtocolType.HISENSE_VIDAA),
    INFRARED_GENERIC("TV Infravermelho (IR)", 0, TvProtocolType.INFRARED),
}

enum class TvProtocolType(val label: String) {
    SAMSUNG_WS("Samsung Tizen WebSocket (8001/8002)"),
    LG_WEBOS("LG webOS SSAP (3000/3001)"),
    ROKU_ECP("Roku External Control Protocol (8060)"),
    ANDROID_TV_V2("Android TV Remote v2 TLS (6466/6467)"),
    SONY_BRAVIA("Sony BRAVIA IP Control / IRCC (80)"),
    PHILIPS_JOINTSPACE("Philips JointSpace API (1925/1926)"),
    HISENSE_VIDAA("Hisense VIDAA Remote / MQTT"),
    INFRARED("Infravermelho (ConsumerIrManager)"),
    UNSUPPORTED("Protocolo não compatível"),
}

enum class ConnectionState {
    DISCONNECTED,
    CONNECTING,
    AWAITING_PAIRING,
    CONNECTED,
    FAILED,
    INCOMPATIBLE,
}

enum class RemoteCommand {
    POWER,
    VOLUME_UP,
    VOLUME_DOWN,
    MUTE,
    CHANNEL_UP,
    CHANNEL_DOWN,
    HOME,
    BACK,
    MENU,
    SETTINGS,
    OK,
    UP,
    DOWN,
    LEFT,
    RIGHT,
    PLAY,
    PAUSE,
    PLAY_PAUSE,
    FAST_FORWARD,
    REWIND,
    INPUT_SOURCE,
    HDMI_1,
    HDMI_2,
    HDMI_3,
    HDMI_4,
    INPUT_TV,
    BACKSPACE,
    ENTER,
}

data class TvAppShortcut(
    val id: String,
    val name: String,
    val packageOrAppId: String,
    val isDynamic: Boolean = false,
)

data class ProtocolCapabilities(
    val supportsPowerOff: Boolean = true,
    val supportsWakeOnLan: Boolean = false,
    val supportsVolume: Boolean = true,
    val supportsChannel: Boolean = true,
    val supportsDpad: Boolean = true,
    val supportsPlayback: Boolean = true,
    val supportsTouchpad: Boolean = false,
    val supportsKeyboard: Boolean = false,
    val supportsAppLaunch: Boolean = false,
    val supportsDynamicAppList: Boolean = false,
    val supportsInputSource: Boolean = true,
    val requiresPairingPin: Boolean = false,
    val requiresPreSharedKey: Boolean = false,
)

data class TvDevice(
    val id: String,
    val name: String,
    val brand: TvBrand,
    val modelName: String = "",
    val ipAddress: String,
    val macAddress: String = "",
    val port: Int = brand.defaultPort,
    val protocolType: TvProtocolType = brand.defaultProtocol,
    val isPrimary: Boolean = false,
    val hasSavedCredential: Boolean = false,
    val lastConnectedAt: Long = 0L,
    val connectionState: ConnectionState = ConnectionState.DISCONNECTED,
    val statusDetail: String = "",
    val capabilities: ProtocolCapabilities = ProtocolCapabilities(),
)

data class DiscoveredTv(
    val uniqueKey: String,
    val name: String,
    val brand: TvBrand,
    val modelName: String,
    val ipAddress: String,
    val macAddress: String = "",
    val port: Int,
    val protocolType: TvProtocolType,
    val isCompatible: Boolean,
    val compatibilityReason: String = "",
    val discoverySource: String,
)

data class DiagnosticLog(
    val id: Long = System.nanoTime(),
    val timestampMs: Long = System.currentTimeMillis(),
    val level: LogLevel,
    val tag: String,
    val message: String,
)

enum class LogLevel {
    INFO,
    WARN,
    ERROR,
}

enum class AppThemeMode {
    DARK,
    LIGHT,
    SYSTEM,
}

enum class AppLanguage(val code: String, val displayName: String) {
    PT("pt", "Português"),
    EN("en", "English"),
    ES("es", "Español"),
}

sealed class RoutineStep {
    data class SendCommand(val command: RemoteCommand, val repeat: Int = 1) : RoutineStep()
    data class LaunchApp(val shortcut: TvAppShortcut) : RoutineStep()
    data class StartSleepTimer(val minutes: Int) : RoutineStep()
}

data class TvRoutine(
    val id: String,
    val name: String,
    val subtitle: String,
    val iconKey: String,
    val steps: List<RoutineStep>,
    val isCustom: Boolean = false,
)

data class AppSettings(
    val themeMode: AppThemeMode = AppThemeMode.DARK,
    val hapticEnabled: Boolean = true,
    val soundEnabled: Boolean = true,
    val autoReconnect: Boolean = true,
    val notificationRemoteEnabled: Boolean = false,
    val language: AppLanguage = AppLanguage.PT,
)
