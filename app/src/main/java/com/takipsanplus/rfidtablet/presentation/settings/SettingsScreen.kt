@file:OptIn(ExperimentalMaterial3Api::class)

package com.takipsanplus.rfidtablet.presentation.settings

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothSearching
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.window.Dialog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.takipsanplus.rfidtablet.R
import com.takipsanplus.rfidtablet.data.local.UserPreferences
import com.google.gson.JsonObject
import com.takipsanplus.rfidtablet.domain.operation.SupportEndpoint
import com.takipsanplus.rfidtablet.presentation.common.ServiceLocator
import com.takipsanplus.rfidtablet.data.network.BridgePlusConnectionController
import com.takipsanplus.rfidtablet.data.network.ConnectionType
import com.takipsanplus.rfidtablet.data.network.DeviceConnectionState
import com.takipsanplus.rfidtablet.data.network.BridgePlusConnectionController.DeviceReaderConfig
import com.takipsanplus.rfidtablet.presentation.common.AppLanguage
import com.takipsanplus.rfidtablet.presentation.common.PremiumScreenBackdrop
import com.takipsanplus.rfidtablet.presentation.common.localizedString
import com.takipsanplus.rfidtablet.presentation.theme.ExecutiveInk
import com.takipsanplus.rfidtablet.presentation.theme.ExecutiveMuted
import com.takipsanplus.rfidtablet.presentation.theme.LiveEmerald
import com.takipsanplus.rfidtablet.presentation.theme.PrimaryBlue

// ─────────────────────────────────────────────────────────────────────────────
// Private helpers
// ─────────────────────────────────────────────────────────────────────────────

private enum class ConnectionMode { WebSocket, Ble }

private fun JsonObject.safeString(key: String, fallback: String = ""): String =
    get(key)?.takeUnless { it.isJsonNull }?.takeIf { it.isJsonPrimitive }?.asString ?: fallback

@SuppressLint("MissingPermission")
private fun startBleScanSafe(scanner: BluetoothLeScanner?, callback: ScanCallback) {
    try { scanner?.startScan(callback) } catch (_: Exception) {}
}

@SuppressLint("MissingPermission")
private fun stopBleScanSafe(scanner: BluetoothLeScanner?, callback: ScanCallback) {
    try { scanner?.stopScan(callback) } catch (_: Exception) {}
}

// ─────────────────────────────────────────────────────────────────────────────
// Main screen
// ─────────────────────────────────────────────────────────────────────────────

@SuppressLint("MissingPermission")
@Composable
fun SettingsScreen(
    language: AppLanguage,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val userPrefs = remember { UserPreferences(context.applicationContext) }
    val supportRepository = remember { ServiceLocator.provideSupportRepository() }
    var remoteSettings by remember { mutableStateOf<JsonObject?>(null) }
    var remoteSettingsError by remember { mutableStateOf<String?>(null) }
    var deviceSettingsError by remember { mutableStateOf<String?>(null) }
    val remoteSaveErrorText = localizedString(R.string.settings_remote_save_error, language)
    val remoteLoadErrorText = localizedString(R.string.settings_remote_load_error, language)
    val readerSaveErrorText = localizedString(R.string.settings_reader_save_error, language)

    val storedReaderSettings = remember {
        userPrefs.getReaderSettings(
            default = UserPreferences.ReaderSettings(
                ant1 = 0, ant2 = 0, ant3 = 0, ant4 = 0,
                packetCloseTimeout = 5,
                weightEnabled = true,
                barcodeEnabled = false
            )
        )
    }

    val connectionState by BridgePlusConnectionController.state.collectAsState()
    val readerCapabilities by BridgePlusConnectionController.capabilities.collectAsState()

    // ── Connection UI state ───────────────────────────────────────────────────
    var connectionMode by remember { mutableStateOf(ConnectionMode.WebSocket) }
    var ipInput by remember { mutableStateOf(userPrefs.getSelectedDeviceIp().orEmpty()) }

    // BLE scan state
    val bleDevices = remember { mutableStateMapOf<String, ScanResult>() }
    var isScanning by remember { mutableStateOf(false) }
    var isPreparingBle by remember { mutableStateOf(false) }

    val coroutineScope = rememberCoroutineScope()

    val btAdapter = remember(context) {
        context.getSystemService(BluetoothManager::class.java)?.adapter
    }
    val bleScanner = remember(btAdapter) { btAdapter?.bluetoothLeScanner }

    val scanCallback = remember {
        object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                bleDevices[result.device.address] = result
            }
            override fun onScanFailed(errorCode: Int) {
                isScanning = false
            }
        }
    }

    val blePermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { perms ->
        if (perms.values.all { it }) {
            bleDevices.clear()
            isPreparingBle = true
            coroutineScope.launch {
                BridgePlusConnectionController.prepareForBle()
                delay(800) // cihazın BLE moduna geçmesi için
                startBleScanSafe(bleScanner, scanCallback)
                isScanning = true
                isPreparingBle = false
            }
        }
    }

    // Stop scan when the screen leaves composition or mode changes
    DisposableEffect(Unit) {
        onDispose { stopBleScanSafe(bleScanner, scanCallback) }
    }
    LaunchedEffect(connectionMode) {
        if (connectionMode != ConnectionMode.Ble && isScanning) {
            stopBleScanSafe(bleScanner, scanCallback)
            isScanning = false
        }
    }

    // ── Reader settings state ────────────────────────────────────────────────
    var settingsSaved by remember { mutableStateOf(false) }
    var isSavingSettings by remember { mutableStateOf(false) }
    var ant1 by remember { mutableIntStateOf(storedReaderSettings.ant1) }
    var ant2 by remember { mutableIntStateOf(storedReaderSettings.ant2) }
    var ant3 by remember { mutableIntStateOf(storedReaderSettings.ant3) }
    var ant4 by remember { mutableIntStateOf(storedReaderSettings.ant4) }
    var packCloseTimeout by remember { mutableIntStateOf(storedReaderSettings.packetCloseTimeout) }
    var weightEnabled by remember { mutableStateOf(storedReaderSettings.weightEnabled) }
    var barcodeEnabled by remember { mutableStateOf(storedReaderSettings.barcodeEnabled) }
    var autoSizeName by remember { mutableStateOf(false) }
    var autoModelName by remember { mutableStateOf(false) }
    var autoColorName by remember { mutableStateOf(false) }
    var inditexSizeMode by remember { mutableStateOf(false) }
    var estimatedPopulation by remember { mutableStateOf("0") }
    var readerConfig by remember { mutableStateOf<DeviceReaderConfig?>(null) }
    var region by remember { mutableStateOf("EU") }
    var session by remember { mutableIntStateOf(1) }
    var reportRssi by remember { mutableStateOf(true) }
    var readTid by remember { mutableStateOf(false) }
    var searchMode by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        val token = userPrefs.getSessionToken()
        val deviceId = userPrefs.getSelectedDeviceId()
        if (token != null && deviceId != null) {
            supportRepository.execute(token, SupportEndpoint.DEVICE_SETTINGS, mapOf("deviceID" to deviceId.toString()))
                .onSuccess {
                    remoteSettings = it.get("data")?.takeIf { data -> data.isJsonObject }?.asJsonObject
                    remoteSettings?.let { settings ->
                        packCloseTimeout = settings.safeString("package_timeout", "5").toIntOrNull() ?: 5
                        weightEnabled = settings.safeString("mobile_weight") == "1"
                        barcodeEnabled = settings.safeString("shuCodeStatus") == "1"
                        autoSizeName = settings.safeString("auto_size_name") == "1"
                        autoModelName = settings.safeString("auto_model_name") == "1"
                        autoColorName = settings.safeString("auto_color_name") == "1"
                        inditexSizeMode = settings.safeString("inditex_size_mode").equals("true", ignoreCase = true) ||
                            settings.safeString("inditex_size_mode") == "1"
                        estimatedPopulation = settings.safeString("estimated_population", "0")
                    }
                }
                .onFailure { remoteSettingsError = it.message }
        }
    }

    // WebSocket bağlantısı kurulduğunda cihazın mevcut config'ini oku → UI'ı güncelle
    LaunchedEffect(connectionState) {
        val cs = connectionState
        if (cs is DeviceConnectionState.Connected && cs.connectionType == ConnectionType.WebSocket) {
            val config = BridgePlusConnectionController.readReaderConfig(cs.deviceIp)
            if (config != null) {
                readerConfig = config
                ant1 = config.ant1
                ant2 = config.ant2
                ant3 = config.ant3
                ant4 = config.ant4
                region = config.region
                session = config.session
                reportRssi = config.reportRssi
                readTid = config.readTid
                searchMode = config.searchMode
            }
        } else if (cs !is DeviceConnectionState.Connected) {
            readerConfig = null
        }
    }

    val scroll = rememberScrollState()

    Box(modifier = Modifier.fillMaxSize()) {
        PremiumScreenBackdrop(Modifier.fillMaxSize())

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scroll)
                .padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(Modifier.widthIn(max = 1120.dp)) {
                SettingsHeroHeader(language = language, onBack = onBack)
            }
            Spacer(modifier = Modifier.height(18.dp))

            // ── Device connection section ─────────────────────────────────────
            SettingsGlassSection(modifier = Modifier.widthIn(max = 1120.dp)) {
                SectionTitleRow(
                    icon = Icons.Filled.Wifi,
                    title = localizedString(R.string.connection_title, language),
                    trailing = {
                        DeviceStatusPill(
                            language = language,
                            state = connectionState,
                            compact = true
                        )
                    }
                )
                Spacer(modifier = Modifier.height(14.dp))

                ConnectionModeTabRow(
                    mode = connectionMode,
                    language = language,
                    onModeChanged = { connectionMode = it }
                )

                Spacer(modifier = Modifier.height(14.dp))

                when (connectionMode) {
                    ConnectionMode.WebSocket -> WebSocketTab(
                        language = language,
                        ipInput = ipInput,
                        onIpChanged = { ipInput = it },
                        connectionState = connectionState,
                        onConnectClick = {
                            val ip = ipInput.trim()
                            userPrefs.saveSelectedDeviceIp(ip)
                            BridgePlusConnectionController.connect(ip)
                        },
                        onDisconnectClick = { BridgePlusConnectionController.disconnect() }
                    )
                    ConnectionMode.Ble -> BleTab(
                        language = language,
                        bleDevices = bleDevices.values.toList(),
                        isScanning = isScanning,
                        isPreparing = isPreparingBle,
                        connectionState = connectionState,
                        onScanClick = {
                            val neededPerms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                arrayOf(
                                    Manifest.permission.BLUETOOTH_SCAN,
                                    Manifest.permission.BLUETOOTH_CONNECT
                                )
                            } else {
                                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
                            }
                            val allGranted = neededPerms.all { perm ->
                                ContextCompat.checkSelfPermission(context, perm) ==
                                    PackageManager.PERMISSION_GRANTED
                            }
                            if (allGranted) {
                                bleDevices.clear()
                                isPreparingBle = true
                                coroutineScope.launch {
                                    // Cihazı BLE moduna geçir, ardından tara
                                    // ipInput: kullanıcının WebSocket alanında gördüğü IP
                                    BridgePlusConnectionController.prepareForBle()
                                    delay(800) // cihazın BLE moduna geçmesi için
                                    startBleScanSafe(bleScanner, scanCallback)
                                    isScanning = true
                                    isPreparingBle = false
                                }
                            } else {
                                blePermLauncher.launch(neededPerms)
                            }
                        },
                        onStopScanClick = {
                            stopBleScanSafe(bleScanner, scanCallback)
                            isScanning = false
                        },
                        onDeviceConnectClick = { result ->
                            BridgePlusConnectionController.connectBle(result.device, context)
                        },
                        onDisconnectClick = { BridgePlusConnectionController.disconnect() }
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // ── Reader settings section ───────────────────────────────────────
            SettingsGlassSection(modifier = Modifier.widthIn(max = 1120.dp)) {
                SectionTitleRow(
                    icon = Icons.Filled.Tune,
                    title = localizedString(R.string.reader_settings_title, language)
                )
                Spacer(modifier = Modifier.height(14.dp))

                AntennaPowerSelectorRow(
                    language = language,
                    activePorts = readerConfig?.activePorts ?: setOf(1, 2, 3, 4),
                    powerRange = (readerCapabilities?.minPower ?: 0)..(readerCapabilities?.maxPower ?: 30),
                    ant1 = ant1, ant2 = ant2, ant3 = ant3, ant4 = ant4,
                    onAnt1Changed = { ant1 = it },
                    onAnt2Changed = { ant2 = it },
                    onAnt3Changed = { ant3 = it },
                    onAnt4Changed = { ant4 = it }
                )

                if (readerConfig != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = localizedString(R.string.settings_active_antennas, language, readerConfig!!.activePorts.size),
                        color = ExecutiveMuted,
                        style = MaterialTheme.typography.bodySmall
                    )
                }

                if (connectionState is DeviceConnectionState.Connected &&
                    (connectionState as DeviceConnectionState.Connected).connectionType == ConnectionType.WebSocket &&
                    readerConfig != null) {
                    Spacer(modifier = Modifier.height(20.dp))
                    Text(
                        text = localizedString(R.string.settings_advanced_reader, language),
                        color = ExecutiveInk,
                        fontWeight = FontWeight.SemiBold,
                        style = MaterialTheme.typography.titleMedium
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = localizedString(R.string.settings_advanced_reader_help, language),
                        color = ExecutiveMuted,
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(Modifier.weight(1f)) {
                            SettingsChoiceField(
                                language = language,
                                title = localizedString(R.string.settings_region, language),
                                value = region,
                                options = listOf("EU", "FCC", "CHN"),
                                selected = region,
                                onSelected = { region = it }
                            )
                        }
                        Box(Modifier.weight(1f)) {
                            SettingsChoiceField(
                                language = language,
                                title = localizedString(R.string.settings_session, language),
                                value = session.toString(),
                                options = (0..3).map(Int::toString),
                                selected = session.toString(),
                                onSelected = { session = it.toInt() }
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    SettingsChoiceField(
                        language = language,
                        title = localizedString(R.string.settings_search_mode, language),
                        value = searchMode ?: localizedString(R.string.settings_device_default, language),
                        options = listOf("") + if ((connectionState as DeviceConnectionState.Connected).deviceName.contains("Tunnel", ignoreCase = true))
                            listOf("SingleTarget", "DualTarget", "TagFocus", "SingleTargetReset", "DualTargetBtoASelect", "ReaderSelected")
                        else listOf("A", "B", "Dual"),
                        selected = searchMode.orEmpty(),
                        optionLabel = { it.ifBlank { localizedString(R.string.settings_device_default, language) } },
                        onSelected = { searchMode = it.ifBlank { null } }
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(Modifier.weight(1f)) {
                            SettingsToggleRow(
                                label = localizedString(R.string.settings_report_rssi, language),
                                checked = reportRssi,
                                onCheckedChange = { reportRssi = it }
                            )
                        }
                        Box(Modifier.weight(1f)) {
                            SettingsToggleRow(
                                label = localizedString(R.string.settings_read_tid, language),
                                checked = readTid,
                                onCheckedChange = { readTid = it }
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                Text(
                    text = localizedString(R.string.settings_operation_preferences, language),
                    color = ExecutiveInk,
                    fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(modifier = Modifier.height(10.dp))

                PacketCloseTimeSelector(
                    language = language,
                    value = packCloseTimeout,
                    onValueChange = { packCloseTimeout = it }
                )

                Spacer(modifier = Modifier.height(12.dp))

                val isWide = LocalConfiguration.current.smallestScreenWidthDp >= 600

                if (isWide) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            SettingsToggleRow(
                                label = localizedString(R.string.weight_enabled, language),
                                checked = weightEnabled,
                                onCheckedChange = { weightEnabled = it }
                            )
                        }
                        Box(modifier = Modifier.weight(1f)) {
                            SettingsToggleRow(
                                label = localizedString(R.string.barcode_enabled, language),
                                checked = barcodeEnabled,
                                onCheckedChange = { barcodeEnabled = it }
                            )
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        SettingsToggleRow(
                            label = localizedString(R.string.weight_enabled, language),
                            checked = weightEnabled,
                            onCheckedChange = { weightEnabled = it }
                        )
                        SettingsToggleRow(
                            label = localizedString(R.string.barcode_enabled, language),
                            checked = barcodeEnabled,
                            onCheckedChange = { barcodeEnabled = it }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                OutlinedTextField(
                    value = estimatedPopulation,
                    onValueChange = { input ->
                        if (input.length <= 6 && input.all(Char::isDigit)) estimatedPopulation = input
                    },
                    label = { Text(localizedString(R.string.settings_estimated_population, language)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    isError = estimatedPopulation.isBlank(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = PrimaryBlue,
                        unfocusedBorderColor = SettingsCardBorder
                    )
                )
                Spacer(modifier = Modifier.height(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(Modifier.weight(1f)) {
                            SettingsToggleRow(localizedString(R.string.settings_auto_size, language), autoSizeName) { autoSizeName = it }
                        }
                        Box(Modifier.weight(1f)) {
                            SettingsToggleRow(localizedString(R.string.settings_auto_model, language), autoModelName) { autoModelName = it }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(Modifier.weight(1f)) {
                            SettingsToggleRow(localizedString(R.string.settings_auto_color, language), autoColorName) { autoColorName = it }
                        }
                        Box(Modifier.weight(1f)) {
                            SettingsToggleRow(localizedString(R.string.settings_inditex_size_mode, language), inditexSizeMode) { inditexSizeMode = it }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))

                // Kaydetme onayı: 2 saniye göster
                LaunchedEffect(settingsSaved) {
                    if (settingsSaved) {
                        kotlinx.coroutines.delay(2000)
                        settingsSaved = false
                    }
                }

                Button(
                    onClick = {
                        remoteSettingsError = null
                        deviceSettingsError = null
                        val token = userPrefs.getSessionToken()
                        val deviceId = userPrefs.getSelectedDeviceId()
                        val current = remoteSettings
                        if (token != null && deviceId != null && current != null) {
                            val requestedAntennas = listOf(ant1, ant2, ant3, ant4)
                            val requestedTimeout = packCloseTimeout
                            val requestedWeight = weightEnabled
                            val requestedBarcode = barcodeEnabled
                            val requestedRegion = region
                            val requestedSession = session
                            val requestedReportRssi = reportRssi
                            val requestedReadTid = readTid
                            val requestedSearchMode = searchMode
                            val requestedAutoSize = autoSizeName
                            val requestedAutoModel = autoModelName
                            val requestedAutoColor = autoColorName
                            val requestedInditexSize = inditexSizeMode
                            val requestedPopulation = estimatedPopulation
                            val connectedReader = connectionState as? DeviceConnectionState.Connected
                            isSavingSettings = true
                            coroutineScope.launch {
                                val parameters = mapOf(
                                    "deviceID" to deviceId.toString(),
                                    "duration" to requestedTimeout.toString(),
                                    // setSettings wraps power into {read,write}; sending the existing
                                    // antennas JSON recursively grows the URL until HTTP 414.
                                    "power" to requestedAntennas.first().toString(),
                                    "mobile_weight" to if (requestedWeight) "1" else "0",
                                    "shuCodeStatus" to if (requestedBarcode) "1" else "0",
                                    "auto_size_name" to if (requestedAutoSize) "1" else "0",
                                    "auto_model_name" to if (requestedAutoModel) "1" else "0",
                                    "auto_color_name" to if (requestedAutoColor) "1" else "0",
                                    "inditex_size_mode" to requestedInditexSize.toString(),
                                    "estimated_population" to requestedPopulation,
                                    "common_power" to current.safeString("common_power", "0"),
                                    "reader" to current.safeString("reader"),
                                    "session" to requestedSession.toString(),
                                    "search_mode" to (requestedSearchMode ?: current.safeString("search_mode"))
                                )
                                try {
                                    val remoteResult = supportRepository.execute(
                                        token, SupportEndpoint.SAVE_DEVICE_SETTINGS, parameters
                                    )
                                    if (remoteResult.isFailure) {
                                        remoteSettingsError = remoteResult.exceptionOrNull()?.message ?: remoteSaveErrorText
                                        return@launch
                                    }
                                    if (connectedReader?.connectionType == ConnectionType.WebSocket) {
                                        val deviceResult = BridgePlusConnectionController.applyReaderConfig(
                                            ip = connectedReader.deviceIp,
                                            ant1 = requestedAntennas[0], ant2 = requestedAntennas[1],
                                            ant3 = requestedAntennas[2], ant4 = requestedAntennas[3],
                                            region = requestedRegion, session = requestedSession,
                                            reportRssi = requestedReportRssi, readTid = requestedReadTid,
                                            searchMode = requestedSearchMode
                                        )
                                        if (deviceResult.isFailure) {
                                            deviceSettingsError = deviceResult.exceptionOrNull()?.message ?: readerSaveErrorText
                                            BridgePlusConnectionController.readReaderConfig(connectedReader.deviceIp)?.let { actual ->
                                                ant1 = actual.ant1; ant2 = actual.ant2
                                                ant3 = actual.ant3; ant4 = actual.ant4
                                            }
                                            return@launch
                                        }
                                    }
                                    userPrefs.saveReaderSettings(
                                        ant1 = requestedAntennas[0], ant2 = requestedAntennas[1],
                                        ant3 = requestedAntennas[2], ant4 = requestedAntennas[3],
                                        packetCloseTimeout = requestedTimeout,
                                        weightEnabled = requestedWeight,
                                        barcodeEnabled = requestedBarcode
                                    )
                                    settingsSaved = true
                                } finally {
                                    isSavingSettings = false
                                }
                            }
                        } else {
                            remoteSettingsError = remoteLoadErrorText
                        }
                    },
                    enabled = !isSavingSettings && estimatedPopulation.isNotBlank(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = PrimaryBlue),
                    elevation = ButtonDefaults.buttonElevation(
                        defaultElevation = 0.dp,
                        pressedElevation = 0.dp
                    )
                ) {
                    if (isSavingSettings) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            color = Color.White,
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            Icons.Filled.Save,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = if (settingsSaved)
                            localizedString(R.string.settings_saved, language)
                        else
                            localizedString(R.string.settings_save, language),
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleMedium
                    )
                }
                remoteSettingsError?.let { message ->
                    Text(text = message, color = Color(0xFFDC2626), style = MaterialTheme.typography.bodySmall)
                }
                deviceSettingsError?.let { message ->
                    Text(text = message, color = Color(0xFFDC2626), style = MaterialTheme.typography.bodySmall)
                }
            }

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Connection sub-composables
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun ConnectionModeTabRow(
    mode: ConnectionMode,
    language: AppLanguage,
    onModeChanged: (ConnectionMode) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFFF1F5F9))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        ConnectionModeTab(
            label = localizedString(R.string.connection_mode_websocket, language),
            icon = Icons.Filled.Wifi,
            selected = mode == ConnectionMode.WebSocket,
            modifier = Modifier.weight(1f),
            onClick = { onModeChanged(ConnectionMode.WebSocket) }
        )
        ConnectionModeTab(
            label = localizedString(R.string.connection_mode_ble, language),
            icon = Icons.Filled.Bluetooth,
            selected = mode == ConnectionMode.Ble,
            modifier = Modifier.weight(1f),
            onClick = { onModeChanged(ConnectionMode.Ble) }
        )
    }
}

@Composable
private fun ConnectionModeTab(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) Color.White else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 8.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) PrimaryBlue else ExecutiveMuted,
            modifier = Modifier.size(16.dp)
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) PrimaryBlue else ExecutiveMuted,
            maxLines = 1
        )
    }
}

@Composable
private fun WebSocketTab(
    language: AppLanguage,
    ipInput: String,
    onIpChanged: (String) -> Unit,
    connectionState: DeviceConnectionState,
    onConnectClick: () -> Unit,
    onDisconnectClick: () -> Unit
) {
    val isConnected = connectionState is DeviceConnectionState.Connected
    val isConnecting = connectionState is DeviceConnectionState.Connecting

    OutlinedTextField(
        value = ipInput,
        onValueChange = onIpChanged,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(localizedString(R.string.device_ip_label, language)) },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        enabled = !isConnected && !isConnecting,
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = PrimaryBlue,
            unfocusedBorderColor = SettingsCardBorder,
            focusedLabelColor = PrimaryBlue
        )
    )

    Spacer(Modifier.height(12.dp))

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (isConnected) {
            Button(
                onClick = onDisconnectClick,
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFFEFF4FF),
                    contentColor = PrimaryBlue
                ),
                elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp)
            ) {
                Icon(
                    Icons.Filled.WifiOff,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = localizedString(R.string.bluetooth_disconnect, language),
                    fontWeight = FontWeight.SemiBold
                )
            }
        } else {
            Button(
                onClick = onConnectClick,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = PrimaryBlue),
                elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp),
                enabled = ipInput.isNotBlank() && !isConnecting
            ) {
                Text(
                    text = if (isConnecting) localizedString(R.string.bluetooth_connecting, language)
                           else localizedString(R.string.bluetooth_connect, language),
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold
                )
            }
            if (isConnecting) {
                CircularProgressIndicator(
                    modifier = Modifier.size(28.dp),
                    color = PrimaryBlue,
                    strokeWidth = 3.dp
                )
            }
        }
    }
}

@SuppressLint("MissingPermission")
@Composable
private fun BleTab(
    language: AppLanguage,
    bleDevices: List<ScanResult>,
    isScanning: Boolean,
    isPreparing: Boolean,
    connectionState: DeviceConnectionState,
    onScanClick: () -> Unit,
    onStopScanClick: () -> Unit,
    onDeviceConnectClick: (ScanResult) -> Unit,
    onDisconnectClick: () -> Unit
) {
    // ── Hazırlanıyor / Tarama / Başlat satırı ────────────────────────────────
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (isPreparing) {
            CircularProgressIndicator(
                modifier = Modifier.size(22.dp),
                color = PrimaryBlue,
                strokeWidth = 2.5.dp
            )
            Text(
                text = localizedString(R.string.ble_preparing, language),
                style = MaterialTheme.typography.bodyMedium,
                color = PrimaryBlue,
                modifier = Modifier.weight(1f)
            )
        } else if (isScanning) {
            CircularProgressIndicator(
                modifier = Modifier.size(22.dp),
                color = PrimaryBlue,
                strokeWidth = 2.5.dp
            )
            Text(
                text = localizedString(R.string.ble_scanning, language),
                style = MaterialTheme.typography.bodyMedium,
                color = PrimaryBlue,
                modifier = Modifier.weight(1f)
            )
            Button(
                onClick = onStopScanClick,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFFFFE4E6),
                    contentColor = Color(0xFFBE123C)
                ),
                elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp)
            ) {
                Text(
                    text = localizedString(R.string.stop_action, language),
                    fontWeight = FontWeight.SemiBold
                )
            }
        } else {
            Button(
                onClick = onScanClick,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = PrimaryBlue),
                elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp)
            ) {
                Icon(
                    Icons.Filled.BluetoothSearching,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = localizedString(R.string.ble_scan, language),
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }

    // ── Disconnect (when BLE is connected) ───────────────────────────────────
    if (connectionState is DeviceConnectionState.Connected) {
        Spacer(Modifier.height(10.dp))
        Button(
            onClick = onDisconnectClick,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = Color(0xFFEFF4FF),
                contentColor = PrimaryBlue
            ),
            elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp)
        ) {
            Icon(
                Icons.Filled.WifiOff,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = localizedString(R.string.bluetooth_disconnect, language),
                fontWeight = FontWeight.SemiBold
            )
        }
    }

    // ── Device list ───────────────────────────────────────────────────────────
    Spacer(Modifier.height(10.dp))
    if (bleDevices.isEmpty()) {
        if (!isScanning) {
            Text(
                text = localizedString(R.string.ble_no_devices, language),
                style = MaterialTheme.typography.bodyMedium,
                color = ExecutiveMuted
            )
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            bleDevices.forEach { result ->
                BleDeviceRow(
                    result = result,
                    language = language,
                    onClick = { onDeviceConnectClick(result) }
                )
            }
        }
    }
}

@SuppressLint("MissingPermission")
@Composable
private fun BleDeviceRow(
    result: ScanResult,
    language: AppLanguage,
    onClick: () -> Unit
) {
    val name = result.device.name?.takeIf { it.isNotBlank() } ?: result.device.address
    val address = result.device.address

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFFF8FAFC))
            .border(1.dp, SettingsCardBorder, RoundedCornerShape(10.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            Icons.Filled.Bluetooth,
            contentDescription = null,
            tint = PrimaryBlue,
            modifier = Modifier.size(20.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = ExecutiveInk,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = address,
                style = MaterialTheme.typography.bodySmall,
                color = ExecutiveMuted,
                maxLines = 1
            )
        }
        Button(
            onClick = onClick,
            shape = RoundedCornerShape(10.dp),
            colors = ButtonDefaults.buttonColors(containerColor = PrimaryBlue),
            elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp),
            modifier = Modifier.heightIn(min = 36.dp)
        ) {
            Text(
                text = localizedString(R.string.bluetooth_connect, language),
                color = Color.White,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Shared layout composables
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun SettingsHeroHeader(language: AppLanguage, onBack: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(Brush.horizontalGradient(listOf(Color(0xFF0B2445), Color(0xFF1659B6))))
            .padding(horizontal = 22.dp, vertical = 24.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onBack, modifier = Modifier
            .clip(CircleShape).background(Color.White.copy(alpha = 0.12f))) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = null, tint = Color.White)
        }
        Spacer(Modifier.width(18.dp))
        Column {
            Text(
                text = localizedString(R.string.settings_title, language),
                style = MaterialTheme.typography.headlineMedium.copy(
                    fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp
                ), color = Color.White
            )
            Text(
                text = localizedString(R.string.settings_subtitle, language),
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.78f)
            )
        }
    }
}

private val SettingsCardBorder = Color(0xFFE2E8F0)
private val SettingsCardSurface = Color(0xFFFCFCFD)

@Composable
private fun SettingsGlassSection(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(Brush.linearGradient(listOf(Color(0xFFF3F8FF), SettingsCardSurface, Color.White)))
            .border(1.dp, SettingsCardBorder, RoundedCornerShape(20.dp))
            .padding(horizontal = 20.dp, vertical = 18.dp)
    ) {
        content()
    }
}

@Composable
private fun SectionTitleRow(
    icon: ImageVector,
    title: String,
    trailing: @Composable (() -> Unit)? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(PrimaryBlue.copy(alpha = 0.08f))
                    .border(1.dp, PrimaryBlue.copy(alpha = 0.12f), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = PrimaryBlue,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(modifier = Modifier.width(14.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = ExecutiveInk,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }
        if (trailing != null) {
            Spacer(modifier = Modifier.width(10.dp))
            trailing()
        }
    }
}

@Composable
private fun DeviceStatusPill(
    language: AppLanguage,
    state: DeviceConnectionState,
    compact: Boolean = false
) {
    val (bg, fg, dot, label) = when (state) {
        is DeviceConnectionState.Connected -> {
            val typeLabel = when (state.connectionType) {
                ConnectionType.WebSocket -> "WebSocket"
                ConnectionType.Ble -> "Bluetooth LE"
            }
            Quadruple(
                LiveEmerald.copy(alpha = 0.12f),
                LiveEmerald,
                LiveEmerald,
                "$typeLabel · ${state.deviceName}"
            )
        }
        DeviceConnectionState.Connecting -> Quadruple(
            PrimaryBlue.copy(alpha = 0.1f),
            PrimaryBlue,
            PrimaryBlue,
            localizedString(R.string.bluetooth_connecting, language)
        )
        is DeviceConnectionState.Error -> Quadruple(
            Color(0xFFFFE4E6),
            Color(0xFFBE123C),
            Color(0xFFBE123C),
            state.message.ifBlank { localizedString(R.string.bluetooth_connect_failed, language) }
        )
        DeviceConnectionState.Disconnected -> Quadruple(
            Color(0xFFF1F5F9),
            ExecutiveMuted,
            ExecutiveMuted.copy(alpha = 0.5f),
            localizedString(R.string.bluetooth_disconnected, language)
        )
    }

    val rowModifier = Modifier
        .then(if (compact) Modifier.widthIn(max = 220.dp) else Modifier.fillMaxWidth())
        .clip(RoundedCornerShape(100.dp))
        .background(bg)
        .border(1.dp, fg.copy(alpha = 0.25f), RoundedCornerShape(100.dp))
        .padding(
            horizontal = if (compact) 10.dp else 14.dp,
            vertical = if (compact) 8.dp else 10.dp
        )

    Row(modifier = rowModifier, verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(dot)
        )
        Spacer(modifier = Modifier.width(if (compact) 8.dp else 10.dp))
        Text(
            text = label,
            style = if (compact) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .defaultMinSize(minWidth = 0.dp)
        )
        if (state is DeviceConnectionState.Connected) {
            Spacer(modifier = Modifier.width(6.dp))
            Icon(
                imageVector = when (state.connectionType) {
                    ConnectionType.Ble -> Icons.Filled.Bluetooth
                    ConnectionType.WebSocket -> Icons.Filled.Wifi
                },
                contentDescription = null,
                tint = fg.copy(alpha = 0.85f),
                modifier = Modifier.size(if (compact) 18.dp else 20.dp)
            )
        }
    }
}

private data class Quadruple<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

// ─────────────────────────────────────────────────────────────────────────────
// Reader settings composables
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun AntennaPowerSelectorRow(
    language: AppLanguage,
    activePorts: Set<Int>,
    powerRange: IntRange,
    ant1: Int, ant2: Int, ant3: Int, ant4: Int,
    onAnt1Changed: (Int) -> Unit,
    onAnt2Changed: (Int) -> Unit,
    onAnt3Changed: (Int) -> Unit,
    onAnt4Changed: (Int) -> Unit
) {
    val values = listOf(ant1, ant2, ant3, ant4)
    val handlers = listOf(onAnt1Changed, onAnt2Changed, onAnt3Changed, onAnt4Changed)
    val titles = listOf(R.string.antenna_1, R.string.antenna_2, R.string.antenna_3, R.string.antenna_4)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        activePorts.sorted().filter { it in 1..4 }.chunked(2).forEach { ports ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ports.forEach { port ->
                    Box(Modifier.weight(1f)) {
                        AntennaPowerSelector(language, titles[port - 1], values[port - 1], powerRange, handlers[port - 1])
                    }
                }
            }
        }
    }
}

@Composable
private fun AntennaPowerSelector(
    language: AppLanguage,
    titleResId: Int,
    value: Int,
    powerRange: IntRange,
    onValueChange: (Int) -> Unit
) {
    SettingsChoiceField(
        language = language,
        title = localizedString(titleResId, language),
        value = localizedString(R.string.settings_power_value, language, value),
        options = powerRange.map(Int::toString),
        selected = value.toString(),
        optionLabel = { localizedString(R.string.settings_power_value, language, it.toInt()) },
        onSelected = { onValueChange(it.toInt()) }
    )
}

@Composable
private fun PacketCloseTimeSelector(
    language: AppLanguage,
    value: Int,
    onValueChange: (Int) -> Unit
) {
    SettingsChoiceField(
        language = language,
        title = localizedString(R.string.packet_close_time, language),
        value = localizedString(R.string.settings_seconds_value, language, value),
        options = (1..10).map(Int::toString),
        selected = value.toString(),
        optionLabel = { localizedString(R.string.settings_seconds_value, language, it.toInt()) },
        onSelected = { onValueChange(it.toInt()) }
    )
}

@Composable
private fun SettingsChoiceField(
    language: AppLanguage,
    title: String,
    value: String,
    options: List<String>,
    selected: String,
    optionLabel: @Composable (String) -> String = { it },
    onSelected: (String) -> Unit
) {
    var open by remember { mutableStateOf(false) }
    Column {
        Text(title, color = ExecutiveMuted, style = MaterialTheme.typography.labelMedium)
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(Color.White)
                .border(1.dp, SettingsCardBorder, RoundedCornerShape(14.dp))
                .clickable { open = true }
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(value, modifier = Modifier.weight(1f), color = ExecutiveInk,
                fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodyLarge)
            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null,
                tint = PrimaryBlue, modifier = Modifier.size(22.dp))
        }
    }
    if (open) {
        Dialog(onDismissRequest = { open = false }) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = Color(0xFFF8FBFF),
                shadowElevation = 16.dp,
                modifier = Modifier.widthIn(max = 560.dp)
            ) {
                Column(Modifier.padding(24.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(title, modifier = Modifier.weight(1f), color = ExecutiveInk,
                            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        IconButton(onClick = { open = false }) {
                            Icon(Icons.Filled.Close,
                                contentDescription = localizedString(R.string.settings_close_picker, language),
                                tint = ExecutiveMuted)
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    val columns = when {
                        options.any { it.length > 12 } -> 2
                        options.size < 5 -> options.size.coerceAtLeast(1)
                        else -> 5
                    }
                    options.chunked(columns).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { option ->
                                val isSelected = option == selected
                                Box(
                                    modifier = Modifier.weight(1f)
                                        .padding(bottom = 8.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(if (isSelected) PrimaryBlue else Color.White)
                                        .border(1.dp, if (isSelected) PrimaryBlue else SettingsCardBorder,
                                            RoundedCornerShape(12.dp))
                                        .clickable { onSelected(option); open = false }
                                        .heightIn(min = 48.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(optionLabel(option),
                                        color = if (isSelected) Color.White else ExecutiveInk,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 2)
                                }
                            }
                            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFFF8FAFC))
            .border(1.dp, SettingsCardBorder, RoundedCornerShape(14.dp))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Medium,
            color = ExecutiveInk
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = PrimaryBlue,
                uncheckedThumbColor = Color.White,
                uncheckedTrackColor = ExecutiveMuted.copy(alpha = 0.35f)
            )
        )
    }
}
