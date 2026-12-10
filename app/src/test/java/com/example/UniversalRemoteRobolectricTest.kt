package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.ir.IrController
import com.example.data.ir.IrHardwareInfo
import com.example.data.ir.IrTransmitResult
import com.example.data.local.AppDatabase
import com.example.data.local.TvRepository
import com.example.data.protocol.ProtocolConnectionEvent
import com.example.i18n.AppStringsProvider
import com.example.model.AppLanguage
import com.example.model.AppSettings
import com.example.model.ConnectionState
import com.example.model.RemoteCommand
import com.example.model.TvBrand
import com.example.model.TvDevice
import com.example.model.TvProtocolType
import com.example.ui.screens.ChannelScreen
import com.example.ui.screens.MyTvsScreen
import com.example.ui.screens.RemoteScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.UniversalRemoteTheme
import com.example.viewmodel.RemoteUiState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UniversalRemoteRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `app settings defaults soundEnabled to true and Portuguese language`() {
        val defaults = AppSettings()
        assertTrue(defaults.soundEnabled)
        assertTrue(defaults.hapticEnabled)
        assertEquals(AppLanguage.PT, defaults.language)
    }

    @Test
    fun `room repository saves renames sets primary and encrypts credentials`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = TvRepository(db.tvDeviceDao())
            val tv1 = TvDevice(
                id = "192.168.1.50_SAMSUNG_WS",
                name = "Sala TV",
                brand = TvBrand.SAMSUNG,
                ipAddress = "192.168.1.50",
                port = 8001,
                protocolType = TvProtocolType.SAMSUNG_WS,
            )
            val tv2 = TvDevice(
                id = "192.168.1.60_LG_WEBOS",
                name = "Quarto LG",
                brand = TvBrand.LG,
                ipAddress = "192.168.1.60",
                port = 3000,
                protocolType = TvProtocolType.LG_WEBOS,
            )

            repo.saveTv(tv1, plainCredential = "secret-token-1")
            repo.saveTv(tv2, plainCredential = "lg-client-key-2")
            repo.setPrimaryTv(tv2.id)
            repo.renameTv(tv1.id, "TV da Sala 4K")

            val all = repo.savedTvsFlow.first()
            assertEquals(2, all.size)
            assertEquals("lg-client-key-2", repo.getDecryptedCredential(tv2.id))
            assertTrue(all.first { it.id == tv2.id }.isPrimary)
            assertEquals("TV da Sala 4K", all.first { it.id == tv1.id }.name)

            repo.deleteTv(tv1.id)
            assertEquals(1, repo.savedTvsFlow.first().size)
        } finally {
            db.close()
        }
    }

    @Test
    fun `ir controller returns exact Portuguese guidance when device lacks IR hardware`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val ir = IrController(context)
        val result = ir.transmit(TvBrand.SAMSUNG, RemoteCommand.POWER)
        assertTrue(result is IrTransmitResult.NoHardware)
        assertEquals(
            "Seu dispositivo não possui emissor infravermelho. Utilize a conexão Wi-Fi ou um acessório IR compatível.",
            (result as IrTransmitResult.NoHardware).message
        )
    }

    @Test
    fun `remote screen defaults to D-Pad without touchpad and switches to keyboard`() {
        val strings = AppStringsProvider.get(AppLanguage.PT)
        val clickedCommands = mutableListOf<RemoteCommand>()
        var feedbackCount = 0
        val tv = TvDevice(
            id = "tv1",
            name = "LG OLED",
            brand = TvBrand.LG,
            ipAddress = "192.168.1.33",
            protocolType = TvProtocolType.LG_WEBOS,
            capabilities = TvRepository.defaultCapabilitiesFor(TvProtocolType.LG_WEBOS),
        )
        composeRule.setContent {
            UniversalRemoteTheme {
                RemoteScreen(
                    uiState = RemoteUiState(
                        activeTv = tv,
                        connectionEvent = ProtocolConnectionEvent(ConnectionState.CONNECTED),
                        irModeActive = true,
                        irInfo = IrHardwareInfo(false, "None"),
                    ),
                    strings = strings,
                    onCommand = { clickedCommands.add(it) },
                    onSendText = {},
                    onLaunchApp = {},
                    onButtonFeedback = { feedbackCount++ },
                    onOpenCast = {},
                    onOpenChannelTab = {},
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Controle Remoto").assertIsDisplayed()
        composeRule.onNodeWithTag("btn_power").assertIsDisplayed()
        composeRule.onNodeWithTag("dpad_ok").assertIsDisplayed()
        composeRule.onNodeWithTag("ir_no_hardware_banner").assertIsDisplayed()

        composeRule.onNodeWithTag("dpad_ok").performClick()
        assertTrue(clickedCommands.contains(RemoteCommand.OK))

        // Switch to Keyboard mode (tab 1) and verify text input + Voice dictation button
        composeRule.onNodeWithTag("remote_tab_1").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tv_keyboard_input").assertIsDisplayed()
        composeRule.onNodeWithTag("tv_keyboard_voice").assertIsDisplayed()
        assertTrue(feedbackCount > 0)

        // Verify Quick Timer, HDMI, and Routines chips
        composeRule.onNodeWithTag("remote_lazy_column").performScrollToNode(hasTestTag("quick_timer_button"))
        composeRule.onNodeWithTag("quick_timer_button").assertIsDisplayed()
        composeRule.onNodeWithTag("quick_hdmi_button").assertIsDisplayed()
        composeRule.onNodeWithTag("quick_routines_button").assertIsDisplayed()
    }

    @Test
    fun `channel screen shows HDMI inputs sleep timer routines IR status and streaming apps in Portuguese`() {
        val strings = AppStringsProvider.get(AppLanguage.PT)
        val receivedCommands = mutableListOf<RemoteCommand>()
        var timerMinutesSelected = 0
        composeRule.setContent {
            UniversalRemoteTheme {
                ChannelScreen(
                    uiState = RemoteUiState(irInfo = IrHardwareInfo(false, "None")),
                    strings = strings,
                    onCommand = { receivedCommands.add(it) },
                    onLaunchApp = {},
                    onRefreshApps = {},
                    onToggleIrMode = {},
                    onSelectIrBrand = {},
                    onOpenCast = {},
                    onStartSleepTimer = { timerMinutesSelected = it },
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("channel_lazy_column").performScrollToNode(hasText("HDMI 1"))
        composeRule.onNodeWithTag("hdmi_1_chip").performClick()
        assertTrue(receivedCommands.contains(RemoteCommand.HDMI_1))

        composeRule.onNodeWithTag("channel_lazy_column").performScrollToNode(hasText("30 min"))
        composeRule.onNodeWithTag("sleep_30_chip").performClick()
        assertEquals(30, timerMinutesSelected)

        composeRule.onNodeWithTag("channel_lazy_column").performScrollToNode(hasText("Modo Cinema"))
        composeRule.onNodeWithText("Modo Cinema").assertIsDisplayed()

        composeRule.onNodeWithTag("channel_lazy_column").performScrollToNode(hasText("Wi-Fi"))
        composeRule.onNodeWithTag("mode_wifi_chip").assertIsDisplayed()
        composeRule.onNodeWithTag("mode_ir_chip").assertIsDisplayed()

        composeRule.onNodeWithTag("channel_lazy_column").performScrollToNode(hasText("Netflix"))
        composeRule.onNodeWithText("Netflix").assertIsDisplayed()
    }

    @Test
    fun `cast screen renders add tv and saved device`() {
        val strings = AppStringsProvider.get(AppLanguage.PT)
        val tv = TvDevice(
            id = "tv1",
            name = "Samsung QLED Sala",
            brand = TvBrand.SAMSUNG,
            ipAddress = "192.168.1.50",
            isPrimary = true,
        )
        composeRule.setContent {
            UniversalRemoteTheme {
                MyTvsScreen(
                    uiState = RemoteUiState(irInfo = IrHardwareInfo(false, "None")),
                    savedTvs = listOf(tv),
                    strings = strings,
                    onAddTv = {},
                    onConnect = {},
                    onDisconnect = {},
                    onRename = { _, _ -> },
                    onSetPrimary = {},
                    onDelete = {},
                    onCheckConnection = { _, _ -> },
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("mytvs_add_button").assertIsDisplayed()
        composeRule.onNodeWithTag("home_search_tvs_button").assertIsDisplayed()
        composeRule.onNodeWithText("Samsung QLED Sala").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `settings screen renders theme toggles notification switch widget row and language chips`() {
        val strings = AppStringsProvider.get(AppLanguage.PT)
        var widgetPinnedTapped = false
        composeRule.setContent {
            UniversalRemoteTheme {
                SettingsScreen(
                    settings = AppSettings(),
                    logs = emptyList(),
                    strings = strings,
                    onSetTheme = {},
                    onSetHaptic = {},
                    onSetSound = {},
                    onSetAutoReconnect = {},
                    onSetLanguage = {},
                    onOpenMyTvs = {},
                    onPinWidget = { widgetPinnedTapped = true },
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_lazy_column").performScrollToNode(hasTestTag("theme_dark_chip"))
        composeRule.onNodeWithTag("theme_dark_chip").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_lazy_column").performScrollToNode(hasTestTag("switch_sound"))
        composeRule.onNodeWithTag("switch_sound").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_lazy_column").performScrollToNode(hasTestTag("switch_notification_remote"))
        composeRule.onNodeWithTag("switch_notification_remote").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_lazy_column").performScrollToNode(hasTestTag("lang_chip_pt"))
        composeRule.onNodeWithTag("lang_chip_pt").assertIsDisplayed()
        composeRule.onNodeWithTag("lang_chip_en").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_lazy_column").performScrollToNode(hasTestTag("pin_widget_row"))
        composeRule.onNodeWithTag("pin_widget_row").performClick()
        assertTrue(widgetPinnedTapped)
    }

    @Test
    fun `session controller manages sleep timer lifecycle cleanly`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val controller = com.example.data.session.RemoteSessionController.getInstance(context)
        controller.startSleepTimer(15)
        assertEquals(15 * 60, controller.sleepTimerRemainingSeconds.value)
        controller.cancelSleepTimer()
        assertEquals(null, controller.sleepTimerRemainingSeconds.value)
    }

    @Test
    fun `custom routines encode and decode cleanly for DataStore persistence`() {
        val custom = com.example.model.TvRoutine(
            id = "custom_1",
            name = "Noite de Série",
            subtitle = "HDMI 2 • Netflix • Timer 45m",
            iconKey = "star",
            steps = listOf(
                com.example.model.RoutineStep.SendCommand(RemoteCommand.HDMI_2),
                com.example.model.RoutineStep.LaunchApp(com.example.model.TvAppShortcut("netflix", "Netflix", "netflix")),
                com.example.model.RoutineStep.StartSleepTimer(45),
            ),
            isCustom = true,
        )
        val encoded = com.example.data.local.SettingsDataStore.encodeRoutines(listOf(custom))
        val decoded = com.example.data.local.SettingsDataStore.decodeRoutines(encoded)
        assertEquals(1, decoded.size)
        assertEquals("Noite de Série", decoded.first().name)
        assertEquals(3, decoded.first().steps.size)
    }
}
