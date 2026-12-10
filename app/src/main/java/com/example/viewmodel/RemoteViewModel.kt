package com.example.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import com.example.data.discovery.TvDiscoveryManager
import com.example.data.ir.IrHardwareInfo
import com.example.data.local.AppDatabase
import com.example.data.local.SettingsDataStore
import com.example.data.local.TvRepository
import com.example.data.protocol.CommandResult
import com.example.data.protocol.ProtocolConnectionEvent
import com.example.data.protocol.TvProtocolAdapter
import com.example.data.protocol.TvProtocolFactory
import com.example.data.session.RemoteSessionController
import com.example.model.AppLanguage
import com.example.model.AppSettings
import com.example.model.AppThemeMode
import com.example.model.ConnectionState
import com.example.model.DiagnosticLog
import com.example.model.DiscoveredTv
import com.example.model.LogLevel
import com.example.model.RemoteCommand
import com.example.model.RoutineStep
import com.example.model.TvAppShortcut
import com.example.model.TvBrand
import com.example.model.TvDevice
import com.example.model.TvProtocolType
import com.example.model.TvRoutine
import com.example.widget.RemoteHomeWidgetProvider
import com.example.widget.RemoteNotificationHelper
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PairingDialogState(
    val device: TvDevice,
    val hint: String,
    val requiresPinOrPsk: Boolean,
)

data class RemoteUiState(
    val activeTv: TvDevice? = null,
    val connectionEvent: ProtocolConnectionEvent = ProtocolConnectionEvent(ConnectionState.DISCONNECTED),
    val isSearching: Boolean = false,
    val searchCompletedOnce: Boolean = false,
    val isWifiConnected: Boolean = true,
    val discoveredTvs: List<DiscoveredTv> = emptyList(),
    val manualProbeInProgress: Boolean = false,
    val manualProbeError: String? = null,
    val pairingDialog: PairingDialogState? = null,
    val tvApps: List<TvAppShortcut> = DEFAULT_SHORTCUTS,
    val isLoadingApps: Boolean = false,
    val feedbackBanner: String? = null,
    val irInfo: IrHardwareInfo = IrHardwareInfo(false, ""),
    val irModeActive: Boolean = false,
    val irSelectedBrand: TvBrand = TvBrand.SAMSUNG,
    val sleepTimerRemainingSeconds: Int? = null,
    val routines: List<TvRoutine> = DEFAULT_ROUTINES,
    val logs: List<DiagnosticLog> = emptyList(),
) {
    companion object {
        val DEFAULT_SHORTCUTS = listOf(
            TvAppShortcut("netflix", "Netflix", "netflix"),
            TvAppShortcut("youtube", "YouTube", "youtube"),
            TvAppShortcut("prime", "Prime Video", "prime"),
            TvAppShortcut("disney", "Disney+", "disney"),
            TvAppShortcut("spotify", "Spotify", "spotify"),
        )

        val DEFAULT_ROUTINES = listOf(
            TvRoutine(
                id = "cinema",
                name = "Modo Cinema",
                subtitle = "Abre Netflix e ajusta volume",
                iconKey = "movie",
                steps = listOf(
                    RoutineStep.LaunchApp(TvAppShortcut("netflix", "Netflix", "netflix")),
                    RoutineStep.SendCommand(RemoteCommand.VOLUME_DOWN, repeat = 2),
                ),
            ),
            TvRoutine(
                id = "gaming",
                name = "Hora do Jogo",
                subtitle = "Muda para HDMI 1 e sobe volume",
                iconKey = "game",
                steps = listOf(
                    RoutineStep.SendCommand(RemoteCommand.HDMI_1),
                    RoutineStep.SendCommand(RemoteCommand.VOLUME_UP, repeat = 2),
                ),
            ),
            TvRoutine(
                id = "music",
                name = "Música na TV",
                subtitle = "Abre Spotify e aumenta o som",
                iconKey = "music",
                steps = listOf(
                    RoutineStep.LaunchApp(TvAppShortcut("spotify", "Spotify", "spotify")),
                    RoutineStep.SendCommand(RemoteCommand.VOLUME_UP, repeat = 2),
                ),
            ),
            TvRoutine(
                id = "sleep_quick",
                name = "Dormir Rápido",
                subtitle = "Ativa Mudo + Timer 30 min",
                iconKey = "bedtime",
                steps = listOf(
                    RoutineStep.SendCommand(RemoteCommand.MUTE),
                    RoutineStep.StartSleepTimer(30),
                ),
            ),
        )
    }
}

class RemoteViewModel(application: Application) : AndroidViewModel(application) {

    private val database: AppDatabase by lazy {
        Room.databaseBuilder(application, AppDatabase::class.java, "universal_remote.db").build()
    }
    private val repository: TvRepository by lazy { TvRepository(database.tvDeviceDao()) }
    private val settingsStore: SettingsDataStore by lazy { SettingsDataStore(application) }
    private val discoveryManager: TvDiscoveryManager by lazy { TvDiscoveryManager(application) }
    private val sessionController: RemoteSessionController by lazy { RemoteSessionController.getInstance(application) }

    val savedTvs: StateFlow<List<TvDevice>> = repository.savedTvsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList(),
    )

    val settings: StateFlow<AppSettings> = settingsStore.settingsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = AppSettings(),
    )

    private val _uiState = MutableStateFlow(RemoteUiState())
    val uiState: StateFlow<RemoteUiState> = _uiState.asStateFlow()

    private var discoveryJob: Job? = null
    private var autoReconnectAttempted = false

    init {
        observeSessionController()
        observeSettingsSync()
        refreshHardwareStatus()
        attemptInitialAutoReconnect()
    }

    private fun observeSessionController() {
        viewModelScope.launch {
            sessionController.activeTv.collect { tv ->
                _uiState.update { it.copy(activeTv = tv) }
                refreshExternalControls()
            }
        }
        viewModelScope.launch {
            sessionController.connectionEvent.collect { event ->
                _uiState.update { it.copy(connectionEvent = event) }
                refreshExternalControls()
            }
        }
        viewModelScope.launch {
            sessionController.irModeActive.collect { irActive ->
                _uiState.update { it.copy(irModeActive = irActive) }
                refreshExternalControls()
            }
        }
        viewModelScope.launch {
            sessionController.irSelectedBrand.collect { brand ->
                _uiState.update { it.copy(irSelectedBrand = brand) }
            }
        }
        viewModelScope.launch {
            sessionController.sleepTimerRemainingSeconds.collect { remaining ->
                _uiState.update { it.copy(sleepTimerRemainingSeconds = remaining) }
            }
        }
    }

    private fun observeSettingsSync() {
        viewModelScope.launch {
            settingsStore.settingsFlow.collect { s ->
                sessionController.cachedSettings = s
                refreshExternalControls(s)
            }
        }
    }

    private fun refreshExternalControls(currentSettings: AppSettings = settings.value) {
        val ctx = getApplication<Application>()
        RemoteHomeWidgetProvider.refreshAllWidgets(ctx)
        if (currentSettings.notificationRemoteEnabled) {
            RemoteNotificationHelper.showOrUpdate(
                context = ctx,
                tvName = sessionController.activeTv.value?.name,
                connectionState = sessionController.connectionEvent.value.state,
                irModeActive = sessionController.irModeActive.value,
            )
        } else {
            RemoteNotificationHelper.cancel(ctx)
        }
    }

    fun refreshHardwareStatus() {
        val ir = sessionController.getIrHardwareInfo()
        val wifi = discoveryManager.isWifiConnected()
        _uiState.update { it.copy(irInfo = ir, isWifiConnected = wifi) }
    }

    private fun attemptInitialAutoReconnect() {
        viewModelScope.launch {
            if (autoReconnectAttempted) return@launch
            autoReconnectAttempted = true
            val currentSettings = settingsStore.settingsFlow.first()
            val list = repository.savedTvsFlow.first()
            val primary = list.firstOrNull { it.isPrimary } ?: list.firstOrNull()
            if (primary != null) {
                sessionController.setActiveTv(primary)
                if (currentSettings.autoReconnect && primary.protocolType != TvProtocolType.INFRARED) {
                    connectToSavedTv(primary)
                }
            }
        }
    }

    fun startDiscovery() {
        discoveryJob?.cancel()
        val wifi = discoveryManager.isWifiConnected()
        _uiState.update {
            it.copy(
                isWifiConnected = wifi,
                isSearching = true,
                searchCompletedOnce = false,
                discoveredTvs = emptyList(),
                manualProbeError = null,
            )
        }
        addLog(LogLevel.INFO, "Discovery", "Iniciando busca SSDP + mDNS (Wi-Fi=$wifi)")

        discoveryJob = viewModelScope.launch {
            discoveryManager.discoverTvs { logMsg ->
                addLog(LogLevel.INFO, "Discovery", logMsg)
            }.collect { found ->
                _uiState.update { state ->
                    val updated = (state.discoveredTvs + found).distinctBy { it.uniqueKey }
                    state.copy(discoveredTvs = updated)
                }
            }
            _uiState.update { it.copy(isSearching = false, searchCompletedOnce = true) }
            addLog(LogLevel.INFO, "Discovery", "Busca concluída; encontrados ${_uiState.value.discoveredTvs.size} dispositivos")
        }
    }

    fun stopDiscovery() {
        discoveryJob?.cancel()
        _uiState.update { it.copy(isSearching = false) }
    }

    fun connectDiscoveredTv(discovered: DiscoveredTv, onConnectedNavigate: (() -> Unit)? = null) {
        if (!discovered.isCompatible) {
            _uiState.update {
                it.copy(
                    connectionEvent = ProtocolConnectionEvent(
                        ConnectionState.INCOMPATIBLE,
                        discovered.compatibilityReason
                    ),
                    feedbackBanner = discovered.compatibilityReason.ifBlank { "Modelo não compatível" }
                )
            }
            return
        }

        val device = TvDevice(
            id = "${discovered.ipAddress}_${discovered.protocolType.name}",
            name = discovered.name,
            brand = discovered.brand,
            modelName = discovered.modelName,
            ipAddress = discovered.ipAddress,
            macAddress = discovered.macAddress,
            port = discovered.port,
            protocolType = discovered.protocolType,
            isPrimary = savedTvs.value.isEmpty(),
            capabilities = TvRepository.defaultCapabilitiesFor(discovered.protocolType),
        )
        viewModelScope.launch {
            repository.saveTv(device)
            connectToSavedTv(device, onConnectedNavigate)
        }
    }

    fun addAndConnectManualTv(
        ip: String,
        customName: String,
        brand: TvBrand,
        macAddress: String,
        onConnectedNavigate: (() -> Unit)? = null,
    ) {
        val cleanIp = ip.trim()
        if (cleanIp.isBlank()) return
        viewModelScope.launch {
            _uiState.update { it.copy(manualProbeInProgress = true, manualProbeError = null) }
            val probed = discoveryManager.probeManualIp(cleanIp, brand)
            if (probed == null) {
                addLog(LogLevel.WARN, "ManualAdd", "Nenhuma porta de TV respondeu em $cleanIp")
                _uiState.update {
                    it.copy(
                        manualProbeInProgress = false,
                        manualProbeError = "Nenhuma porta compatível respondeu em $cleanIp"
                    )
                }
                return@launch
            }
            val finalDevice = TvDevice(
                id = "${cleanIp}_${probed.protocolType.name}",
                name = customName.trim().ifBlank { probed.name },
                brand = brand,
                modelName = probed.modelName,
                ipAddress = cleanIp,
                macAddress = macAddress.trim(),
                port = probed.port,
                protocolType = probed.protocolType,
                isPrimary = savedTvs.value.isEmpty(),
                capabilities = TvRepository.defaultCapabilitiesFor(probed.protocolType),
            )
            repository.saveTv(finalDevice)
            _uiState.update { it.copy(manualProbeInProgress = false) }
            connectToSavedTv(finalDevice, onConnectedNavigate)
        }
    }

    fun connectToSavedTv(device: TvDevice, onConnectedNavigate: (() -> Unit)? = null) {
        viewModelScope.launch {
            val adapter = TvProtocolFactory.create(device, getApplication()) { msg ->
                addLog(LogLevel.INFO, device.brand.displayName, msg)
            }
            val savedCred = repository.getDecryptedCredential(device.id)
            val result = sessionController.attachAdapter(device, adapter, savedCred)
            handleConnectionResult(device, adapter, result, onConnectedNavigate)
        }
    }

    private suspend fun handleConnectionResult(
        device: TvDevice,
        adapter: TvProtocolAdapter,
        result: ProtocolConnectionEvent,
        onConnectedNavigate: (() -> Unit)?,
    ) {
        when (result.state) {
            ConnectionState.CONNECTED -> {
                if (!result.newCredential.isNullOrBlank()) {
                    repository.saveCredential(device.id, result.newCredential)
                } else {
                    repository.updateLastConnected(device.id)
                }
                val updated = device.copy(
                    connectionState = ConnectionState.CONNECTED,
                    statusDetail = result.detail,
                    capabilities = adapter.capabilities,
                )
                sessionController.setActiveTv(updated)
                _uiState.update { it.copy(pairingDialog = null, activeTv = updated) }
                addLog(LogLevel.INFO, "Connection", "Conectado a ${device.name} (${device.ipAddress})")
                refreshTvApps()
                onConnectedNavigate?.invoke()
            }
            ConnectionState.AWAITING_PAIRING -> {
                _uiState.update {
                    it.copy(
                        pairingDialog = PairingDialogState(
                            device = device,
                            hint = result.pairingPromptHint ?: result.detail,
                            requiresPinOrPsk = adapter.capabilities.requiresPairingPin || adapter.capabilities.requiresPreSharedKey,
                        )
                    )
                }
            }
            ConnectionState.FAILED, ConnectionState.INCOMPATIBLE -> {
                addLog(LogLevel.ERROR, "Connection", "${device.name}: ${result.detail}")
                _uiState.update { it.copy(feedbackBanner = result.detail) }
            }
            else -> Unit
        }
    }

    fun submitPairingCode(code: String, onConnectedNavigate: (() -> Unit)? = null) {
        val adapter = sessionController.activeAdapter ?: return
        val device = _uiState.value.activeTv ?: return
        viewModelScope.launch {
            val result = adapter.submitPairingInput(code)
            handleConnectionResult(device, adapter, result, onConnectedNavigate)
        }
    }

    fun dismissPairingDialog() {
        _uiState.update { it.copy(pairingDialog = null) }
    }

    fun disconnectActiveTv() {
        viewModelScope.launch {
            sessionController.disconnectActive()
        }
    }

    fun sendRemoteCommand(command: RemoteCommand) {
        viewModelScope.launch {
            when (val res = sessionController.dispatchCommand(command, triggerFeedback = true)) {
                is CommandResult.Success -> Unit
                is CommandResult.Unsupported -> _uiState.update { it.copy(feedbackBanner = res.reason) }
                is CommandResult.Failure -> {
                    addLog(LogLevel.WARN, "Command", "$command falhou: ${res.reason}")
                    _uiState.update { it.copy(feedbackBanner = res.reason) }
                }
            }
        }
    }

    fun sendKeyboardText(text: String) {
        if (text.isBlank()) return
        viewModelScope.launch {
            when (val res = sessionController.dispatchText(text)) {
                is CommandResult.Success -> addLog(LogLevel.INFO, "Keyboard", "Texto enviado (${text.length} chars)")
                is CommandResult.Unsupported -> _uiState.update { it.copy(feedbackBanner = res.reason) }
                is CommandResult.Failure -> _uiState.update { it.copy(feedbackBanner = res.reason) }
            }
        }
    }

    fun launchTvApp(shortcut: TvAppShortcut) {
        viewModelScope.launch {
            when (val res = sessionController.dispatchLaunchApp(shortcut)) {
                is CommandResult.Success -> addLog(LogLevel.INFO, "Apps", "App aberto: ${shortcut.name}")
                is CommandResult.Unsupported -> _uiState.update { it.copy(feedbackBanner = res.reason) }
                is CommandResult.Failure -> _uiState.update { it.copy(feedbackBanner = res.reason) }
            }
        }
    }

    fun refreshTvApps() {
        val adapter = sessionController.activeAdapter ?: return
        if (!adapter.capabilities.supportsDynamicAppList) {
            _uiState.update { it.copy(tvApps = RemoteUiState.DEFAULT_SHORTCUTS) }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingApps = true) }
            val dynamicApps = adapter.fetchInstalledApps()
            _uiState.update {
                it.copy(
                    isLoadingApps = false,
                    tvApps = if (dynamicApps.isNotEmpty()) dynamicApps else RemoteUiState.DEFAULT_SHORTCUTS,
                )
            }
        }
    }

    fun startSleepTimer(minutes: Int) {
        triggerButtonFeedback()
        sessionController.startSleepTimer(minutes) {
            addLog(LogLevel.INFO, "SleepTimer", "Temporizador finalizado — comando Desligar enviado")
            _uiState.update { it.copy(feedbackBanner = "Temporizador concluído: comando Desligar enviado à TV.") }
        }
        addLog(LogLevel.INFO, "SleepTimer", "Temporizador iniciado para $minutes min")
    }

    fun cancelSleepTimer() {
        triggerButtonFeedback()
        sessionController.cancelSleepTimer()
        addLog(LogLevel.INFO, "SleepTimer", "Temporizador cancelado")
    }

    fun runRoutine(routine: TvRoutine) {
        triggerButtonFeedback()
        viewModelScope.launch {
            addLog(LogLevel.INFO, "Rotina", "Executando rotina: ${routine.name}")
            for (step in routine.steps) {
                when (step) {
                    is RoutineStep.LaunchApp -> {
                        val res = sessionController.dispatchLaunchApp(step.shortcut)
                        if (res is CommandResult.Failure || res is CommandResult.Unsupported) {
                            val msg = if (res is CommandResult.Failure) res.reason else (res as CommandResult.Unsupported).reason
                            _uiState.update { it.copy(feedbackBanner = "${routine.name}: $msg") }
                            return@launch
                        }
                        delay(350L)
                    }
                    is RoutineStep.SendCommand -> {
                        repeat(step.repeat.coerceAtLeast(1)) {
                            val res = sessionController.dispatchCommand(step.command, triggerFeedback = false)
                            if (res is CommandResult.Failure) {
                                _uiState.update { it.copy(feedbackBanner = "${routine.name}: ${res.reason}") }
                                return@launch
                            }
                            delay(250L)
                        }
                    }
                    is RoutineStep.StartSleepTimer -> {
                        sessionController.startSleepTimer(step.minutes) {
                            _uiState.update { it.copy(feedbackBanner = "Temporizador concluído: comando Desligar enviado à TV.") }
                        }
                    }
                }
            }
            _uiState.update { it.copy(feedbackBanner = "Rotina '${routine.name}' executada.") }
        }
    }

    fun addCustomRoutine(name: String, targetHdmi: RemoteCommand?, launchApp: TvAppShortcut?, timerMinutes: Int?) {
        val cleanName = name.trim()
        if (cleanName.isBlank()) return
        val steps = buildList {
            if (targetHdmi != null) add(RoutineStep.SendCommand(targetHdmi))
            if (launchApp != null) add(RoutineStep.LaunchApp(launchApp))
            if (timerMinutes != null && timerMinutes > 0) add(RoutineStep.StartSleepTimer(timerMinutes))
        }
        if (steps.isEmpty()) return
        val subtitleParts = buildList {
            if (targetHdmi != null) add(targetHdmi.name.replace("_", " "))
            if (launchApp != null) add(launchApp.name)
            if (timerMinutes != null && timerMinutes > 0) add("Timer ${timerMinutes}m")
        }
        val custom = TvRoutine(
            id = "custom_${System.nanoTime()}",
            name = cleanName,
            subtitle = subtitleParts.joinToString(" • "),
            iconKey = "star",
            steps = steps,
            isCustom = true,
        )
        val updated = _uiState.value.routines + custom
        _uiState.update { it.copy(routines = updated) }
        viewModelScope.launch { settingsStore.saveCustomRoutines(updated) }
    }

    fun deleteCustomRoutine(routineId: String) {
        val updated = _uiState.value.routines.filterNot { it.id == routineId && it.isCustom }
        _uiState.update { it.copy(routines = updated) }
        viewModelScope.launch { settingsStore.saveCustomRoutines(updated) }
    }

    fun toggleIrMode(enabled: Boolean) {
        refreshHardwareStatus()
        sessionController.setIrMode(enabled)
        _uiState.update { it.copy(irModeActive = enabled, feedbackBanner = null) }
    }

    fun selectIrBrand(brand: TvBrand) {
        sessionController.setIrBrand(brand)
        _uiState.update { it.copy(irSelectedBrand = brand) }
    }

    fun renameTv(tvId: String, newName: String) {
        if (newName.isBlank()) return
        viewModelScope.launch {
            repository.renameTv(tvId, newName)
            if (sessionController.activeTv.value?.id == tvId) {
                sessionController.setActiveTv(sessionController.activeTv.value?.copy(name = newName.trim()))
            }
        }
    }

    fun setPrimaryTv(tvId: String) {
        viewModelScope.launch {
            repository.setPrimaryTv(tvId)
        }
    }

    fun deleteTv(tvId: String) {
        viewModelScope.launch {
            if (sessionController.activeTv.value?.id == tvId) {
                sessionController.disconnectActive()
                sessionController.setActiveTv(null)
            }
            repository.deleteTv(tvId)
        }
    }

    fun checkTvConnection(device: TvDevice, onResult: (Boolean) -> Unit) {
        viewModelScope.launch {
            val adapter = TvProtocolFactory.create(device, getApplication()) { msg -> addLog(LogLevel.INFO, "Probe", msg) }
            val reachable = adapter.checkReachable()
            addLog(LogLevel.INFO, "Probe", "${device.name} (${device.ipAddress}:${device.port}) reachable=$reachable")
            onResult(reachable)
        }
    }

    fun clearBanner() {
        _uiState.update { it.copy(feedbackBanner = null) }
    }

    fun showBanner(message: String) {
        _uiState.update { it.copy(feedbackBanner = message) }
    }

    fun setThemeMode(mode: AppThemeMode) {
        viewModelScope.launch { settingsStore.setThemeMode(mode) }
    }

    fun setHapticEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsStore.setHapticEnabled(enabled) }
    }

    fun setSoundEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsStore.setSoundEnabled(enabled) }
    }

    fun setAutoReconnect(enabled: Boolean) {
        viewModelScope.launch { settingsStore.setAutoReconnect(enabled) }
    }

    fun setNotificationRemoteEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsStore.setNotificationRemoteEnabled(enabled)
            val ctx = getApplication<Application>()
            if (enabled) {
                RemoteNotificationHelper.showOrUpdate(
                    context = ctx,
                    tvName = sessionController.activeTv.value?.name,
                    connectionState = sessionController.connectionEvent.value.state,
                    irModeActive = sessionController.irModeActive.value,
                )
            } else {
                RemoteNotificationHelper.cancel(ctx)
            }
        }
    }

    fun requestPinHomeWidget(manualHint: String) {
        triggerButtonFeedback()
        val pinned = RemoteHomeWidgetProvider.requestPinWidget(getApplication())
        if (!pinned) {
            _uiState.update { it.copy(feedbackBanner = manualHint) }
        }
    }

    fun setLanguage(language: AppLanguage) {
        viewModelScope.launch { settingsStore.setLanguage(language) }
    }

    fun triggerButtonFeedback() {
        sessionController.triggerTactileAndSound()
    }

    private fun addLog(level: LogLevel, tag: String, message: String) {
        _uiState.update { state ->
            val updated = (listOf(DiagnosticLog(level = level, tag = tag, message = message)) + state.logs).take(150)
            state.copy(logs = updated)
        }
    }

    override fun onCleared() {
        super.onCleared()
        discoveryJob?.cancel()
    }
}
