package com.example.data.session

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.SoundEffectConstants
import androidx.room.Room
import com.example.data.ir.IrController
import com.example.data.ir.IrHardwareInfo
import com.example.data.ir.IrTransmitResult
import com.example.data.local.AppDatabase
import com.example.data.local.TvRepository
import com.example.data.protocol.CommandResult
import com.example.data.protocol.ProtocolConnectionEvent
import com.example.data.protocol.TvProtocolAdapter
import com.example.data.protocol.TvProtocolFactory
import com.example.model.AppSettings
import com.example.model.ConnectionState
import com.example.model.RemoteCommand
import com.example.model.TvAppShortcut
import com.example.model.TvBrand
import com.example.model.TvDevice
import com.example.model.TvProtocolType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Shared application-level controller holding the live Smart TV protocol connection,
 * IR controller fallback, tactile/audio feedback, and Sleep Timer state so that
 * ViewModel, Notification mini-remote, and Home Screen Widget can dispatch real commands
 * even if invoked while the app UI is in the background.
 */
class RemoteSessionController private constructor(private val appContext: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val irController = IrController(appContext)
    private val database: AppDatabase by lazy {
        Room.databaseBuilder(appContext, AppDatabase::class.java, "universal_remote.db").build()
    }
    private val repository: TvRepository by lazy { TvRepository(database.tvDeviceDao()) }

    var activeAdapter: TvProtocolAdapter? = null
        private set

    private val _activeTv = MutableStateFlow<TvDevice?>(null)
    val activeTv: StateFlow<TvDevice?> = _activeTv.asStateFlow()

    private val _connectionEvent = MutableStateFlow(ProtocolConnectionEvent(ConnectionState.DISCONNECTED))
    val connectionEvent: StateFlow<ProtocolConnectionEvent> = _connectionEvent.asStateFlow()

    private val _irModeActive = MutableStateFlow(false)
    val irModeActive: StateFlow<Boolean> = _irModeActive.asStateFlow()

    private val _irSelectedBrand = MutableStateFlow(TvBrand.SAMSUNG)
    val irSelectedBrand: StateFlow<TvBrand> = _irSelectedBrand.asStateFlow()

    private val _sleepTimerRemainingSeconds = MutableStateFlow<Int?>(null)
    val sleepTimerRemainingSeconds: StateFlow<Int?> = _sleepTimerRemainingSeconds.asStateFlow()

    private var adapterStateJob: Job? = null
    private var sleepTimerJob: Job? = null
    var cachedSettings: AppSettings = AppSettings()

    fun getIrHardwareInfo(): IrHardwareInfo = irController.getHardwareInfo()

    fun setActiveTv(device: TvDevice?) {
        _activeTv.value = device
    }

    fun setIrMode(enabled: Boolean) {
        _irModeActive.value = enabled
    }

    fun setIrBrand(brand: TvBrand) {
        _irSelectedBrand.value = brand
    }

    suspend fun attachAdapter(device: TvDevice, adapter: TvProtocolAdapter, savedCredential: String): ProtocolConnectionEvent {
        adapterStateJob?.cancel()
        activeAdapter?.disconnect()
        activeAdapter = adapter
        _irModeActive.value = false
        _activeTv.value = device.copy(connectionState = ConnectionState.CONNECTING)
        _connectionEvent.value = ProtocolConnectionEvent(ConnectionState.CONNECTING, "Conectando a ${device.ipAddress}...")

        adapterStateJob = scope.launch {
            adapter.connectionState.collect { event ->
                _connectionEvent.value = event
                _activeTv.update { current ->
                    current?.copy(connectionState = event.state, statusDetail = event.detail)
                }
            }
        }
        return adapter.connect(savedCredential)
    }

    suspend fun disconnectActive() {
        adapterStateJob?.cancel()
        activeAdapter?.disconnect()
        _connectionEvent.value = ProtocolConnectionEvent(ConnectionState.DISCONNECTED)
        _activeTv.update { it?.copy(connectionState = ConnectionState.DISCONNECTED) }
    }

    private suspend fun ensureAdapterForBackgroundDispatch(): TvProtocolAdapter? {
        val current = activeAdapter
        if (current != null && _connectionEvent.value.state == ConnectionState.CONNECTED) {
            return current
        }
        val targetDevice = _activeTv.value ?: run {
            val saved = repository.savedTvsFlow.first()
            saved.firstOrNull { it.isPrimary } ?: saved.firstOrNull()
        } ?: return null

        if (targetDevice.protocolType == TvProtocolType.INFRARED) return null
        val adapter = TvProtocolFactory.create(targetDevice, appContext) {}
        val cred = repository.getDecryptedCredential(targetDevice.id)
        val result = attachAdapter(targetDevice, adapter, cred)
        return if (result.state == ConnectionState.CONNECTED) adapter else null
    }

    suspend fun dispatchCommand(command: RemoteCommand, triggerFeedback: Boolean = true): CommandResult {
        if (triggerFeedback) triggerTactileAndSound()

        if (_irModeActive.value) {
            return when (val res = irController.transmit(_irSelectedBrand.value, command)) {
                is IrTransmitResult.Success -> CommandResult.Success
                is IrTransmitResult.NoHardware -> CommandResult.Failure(res.message)
                is IrTransmitResult.UnsupportedCommand -> CommandResult.Unsupported(res.message)
            }
        }

        val adapter = activeAdapter ?: ensureAdapterForBackgroundDispatch()
            ?: return CommandResult.Failure("TV desconectada")
        return adapter.sendCommand(command)
    }

    suspend fun dispatchText(text: String): CommandResult {
        triggerTactileAndSound()
        val adapter = activeAdapter
        if (adapter == null || _connectionEvent.value.state != ConnectionState.CONNECTED) {
            return CommandResult.Failure("TV desconectada")
        }
        return adapter.sendText(text)
    }

    suspend fun dispatchLaunchApp(shortcut: TvAppShortcut): CommandResult {
        triggerTactileAndSound()
        val adapter = activeAdapter
        if (adapter == null || _connectionEvent.value.state != ConnectionState.CONNECTED) {
            return CommandResult.Failure("TV desconectada")
        }
        if (!adapter.capabilities.supportsAppLaunch) {
            return CommandResult.Unsupported("Modelo não compatível com abertura de apps")
        }
        return adapter.launchApp(shortcut)
    }

    fun startSleepTimer(minutes: Int, onExpired: () -> Unit = {}) {
        sleepTimerJob?.cancel()
        if (minutes <= 0) {
            _sleepTimerRemainingSeconds.value = null
            return
        }
        val totalSeconds = minutes * 60
        _sleepTimerRemainingSeconds.value = totalSeconds
        sleepTimerJob = scope.launch {
            var remaining = totalSeconds
            while (remaining > 0) {
                delay(1000L)
                remaining -= 1
                _sleepTimerRemainingSeconds.value = remaining
            }
            _sleepTimerRemainingSeconds.value = null
            dispatchCommand(RemoteCommand.POWER, triggerFeedback = false)
            onExpired()
        }
    }

    fun cancelSleepTimer() {
        sleepTimerJob?.cancel()
        _sleepTimerRemainingSeconds.value = null
    }

    fun triggerTactileAndSound() {
        val current = cachedSettings
        if (current.hapticEnabled) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val vm = appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                    vm?.defaultVibrator?.vibrate(VibrationEffect.createOneShot(18, VibrationEffect.DEFAULT_AMPLITUDE))
                } else {
                    @Suppress("DEPRECATION")
                    val v = appContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        v?.vibrate(VibrationEffect.createOneShot(18, VibrationEffect.DEFAULT_AMPLITUDE))
                    } else {
                        @Suppress("DEPRECATION")
                        v?.vibrate(18)
                    }
                }
            } catch (_: Throwable) {
            }
        }
        if (current.soundEnabled) {
            try {
                val am = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                am?.playSoundEffect(SoundEffectConstants.CLICK, 1.0f)
            } catch (_: Throwable) {
            }
            try {
                val tone = ToneGenerator(AudioManager.STREAM_MUSIC, 40)
                tone.startTone(ToneGenerator.TONE_PROP_BEEP, 28)
                scope.launch {
                    delay(60L)
                    try {
                        tone.release()
                    } catch (_: Throwable) {
                    }
                }
            } catch (_: Throwable) {
            }
        }
    }

    companion object {
        @Volatile
        private var instance: RemoteSessionController? = null

        fun getInstance(context: Context): RemoteSessionController {
            return instance ?: synchronized(this) {
                instance ?: RemoteSessionController(context.applicationContext).also { instance = it }
            }
        }
    }
}
