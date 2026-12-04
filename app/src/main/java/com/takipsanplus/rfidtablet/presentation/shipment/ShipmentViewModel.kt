package com.takipsanplus.rfidtablet.presentation.shipment

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.takipsanplus.rfidtablet.data.network.BridgePlusConnectionController
import com.takipsanplus.rfidtablet.data.network.DeviceConnectionState
import com.takipsanplus.rfidtablet.data.local.UserPreferences
import com.takipsanplus.rfidtablet.data.model.ShipmentPackageUi
import com.takipsanplus.rfidtablet.data.model.ShipmentSummaryUi
import com.takipsanplus.rfidtablet.domain.operation.OperationProfile
import com.takipsanplus.rfidtablet.domain.operation.ZaraPackageAdapter
import com.takipsanplus.rfidtablet.domain.operation.NewConsignmentInput
import com.takipsanplus.rfidtablet.domain.operation.NewPackageInput
import com.takipsanplus.rfidtablet.domain.operation.ImportRowsParser
import com.takipsanplus.rfidtablet.domain.operation.InditexTagClassifier
import com.takipsanplus.rfidtablet.domain.operation.PackageEditField
import com.takipsanplus.rfidtablet.domain.operation.SupportEndpoint
import com.takipsanplus.rfidtablet.data.repository.SupportRepository
import com.takipsanplus.rfidtablet.data.model.consignment.AddConsignmentZaraRequestModel
import com.takipsanplus.rfidtablet.data.model.consignment.ConsignmentData
import com.takipsanplus.rfidtablet.data.model.consignment.ZaraDataList
import com.takipsanplus.rfidtablet.data.model.consignment.consignmentKey
import com.takipsanplus.rfidtablet.data.model.consignment.toShipmentSummaryUi
import com.takipsanplus.rfidtablet.data.model.packages.CombineDataList
import com.takipsanplus.rfidtablet.data.model.packages.CombinePackageRequestModel
import com.takipsanplus.rfidtablet.data.model.packages.DeletePackageData
import com.takipsanplus.rfidtablet.data.model.packages.DeletePackageDataList
import com.takipsanplus.rfidtablet.data.model.packages.DeletePackageRequestModel
import com.takipsanplus.rfidtablet.data.model.packages.AddPackageZaraResult
import com.takipsanplus.rfidtablet.data.model.packages.toShipmentPackageUi
import com.takipsanplus.rfidtablet.data.repository.ConsignmentRepository
import com.takipsanplus.rfidtablet.data.repository.PackagesRepository
import com.takipsanplus.rfidtablet.data.repository.OperationRepository
import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class ShipmentViewModel(
    private val userPreferences: UserPreferences,
    private val consignmentRepository: ConsignmentRepository,
    private val packagesRepository: PackagesRepository,
    private val operationRepository: OperationRepository,
    private val supportRepository: SupportRepository
) : ViewModel() {

    private companion object {
        private const val TAG_QR = "ShipmentQR"
    }

    private val _state = MutableStateFlow(ShipmentUiState())
    val state: StateFlow<ShipmentUiState> = _state.asStateFlow()

    private var shipmentStore: MutableMap<String, ShipmentSummaryUi> = linkedMapOf()
    private var packageStore: MutableMap<String, MutableList<ShipmentPackageUi>> = linkedMapOf()
    private var consigneeProfiles: Map<Int, OperationProfile> = emptyMap()
    private var knownEanCodes: Set<String> = emptySet()

    private val windowBuffer = LinkedHashSet<String>()
    private val alarmBuffer = LinkedHashSet<String>()
    /** Son EPC sonrası paket kapatma süresi (idle) için zamanlayıcı; flush ayrı coroutine'te. */
    private var packetIdleJob: Job? = null
    private val flushMutex = Mutex()

    /** Barcode/QR text applied to package API for the current EPC session (after QR confirm). */
    private var sessionBarcodeForPackages: String = ""

    /** Sunucuda veya bu oturumda zaten kayıtlı EPC anahtarları (trim + uppercase); tekrar gönderilmez. */
    private val committedEpcKeysByShipment = ConcurrentHashMap<String, MutableSet<String>>()
    private val uncertainEpcsByShipment = ConcurrentHashMap<String, MutableSet<String>>(
        userPreferences.getUncertainReads().mapValues { it.value.toMutableSet() }
    )
    private val epcRegistryLock = Any()
    private val findPackageMutex = Mutex()
    private var pendingCreatedShipmentName: String? = null
    private var shipmentIdsBeforeCreation: Set<String> = emptySet()

    init {
        viewModelScope.launch {
            BridgePlusConnectionController.scanStartFailures.collect { error ->
                if (_state.value.isScanning) {
                    stopScanningInternal(sendStopCommand = false)
                    _state.update { it.copy(shipmentError = "scan_start_failed|$error") }
                }
            }
        }
        viewModelScope.launch {
            BridgePlusConnectionController.state.collect { connection ->
                if (connection is DeviceConnectionState.Connected || !_state.value.isScanning) return@collect
                packetIdleJob?.cancel()
                packetIdleJob = null
                flushWindowBufferInternal()
                stopScanningInternal(sendStopCommand = false)
                _state.update { it.copy(shipmentError = "device_disconnected") }
            }
        }
        viewModelScope.launch {
            BridgePlusConnectionController.epcEvents.collect { epc ->
                if (!_state.value.isScanning) return@collect
                val sid = _state.value.selectedShipmentId ?: return@collect
                val key = normalizeEpcKey(epc)
                if (key.isBlank()) return@collect
                if (_state.value.isFindPackageLookupActive) {
                    processFindPackageEpc(sid, key)
                    return@collect
                }
                val blocked = synchronized(epcRegistryLock) {
                    val set = committedEpcKeysByShipment[sid] ?: run {
                        rebuildCommittedEpcKeysLocked(sid)
                        committedEpcKeysByShipment[sid]!!
                    }
                    set
                }
                if (key in blocked) return@collect
                val security = shipmentStore[sid]?.profile == OperationProfile.INDITEX &&
                    InditexTagClassifier.isSecurityTag(key)
                var newEpc = false
                val count = synchronized(windowBuffer) {
                    newEpc = if (security) alarmBuffer.add(key) else windowBuffer.add(key)
                    windowBuffer.size + alarmBuffer.size
                }
                _state.update { it.copy(currentBatchEpcCount = count) }
                // Idle timer'ı yalnızca gerçekten yeni bir EPC geldiğinde başlat/sıfırla.
                // Aynı tag sürekli geliyorsa (cihaz stream davranışı) timer sıfırlanmamalı.
                if (newEpc) schedulePacketIdleFlush()
            }
        }
        viewModelScope.launch {
            BridgePlusConnectionController.barcodeEvents.collect { raw ->
                if (!readerSettings().barcodeEnabled) return@collect
                if (_state.value.isScanning) return@collect
                if (_state.value.selectedShipmentId == null) return@collect
                if (raw.isBlank()) return@collect
                Log.d(TAG_QR, "device Barcode -> QR dialog (Start gerekmez)")
                onQrScannerFinished(raw)
            }
        }
        refreshConsignments()
    }

    private fun normalizeEpcKey(raw: String): String = raw.trim().uppercase(Locale.ROOT)

    /** [epcRegistryLock] dışında çağırma. */
    private fun rebuildCommittedEpcKeysLocked(sid: String) {
        val keys = packageStore[sid]
            ?.asSequence()
            ?.flatMap { (it.epcs + it.securityEpcs).asSequence() }
            ?.map { normalizeEpcKey(it) }
            ?.filter { it.isNotBlank() }
            ?.toMutableSet()
            ?: mutableSetOf()
        committedEpcKeysByShipment[sid] = keys
    }

    private fun rebuildCommittedEpcKeys(sid: String) {
        synchronized(epcRegistryLock) {
            rebuildCommittedEpcKeysLocked(sid)
        }
    }

    private fun syncEpcRegistryWithPackageStore() {
        synchronized(epcRegistryLock) {
            committedEpcKeysByShipment.keys.retainAll(packageStore.keys)
            packageStore.keys.forEach { rebuildCommittedEpcKeysLocked(it) }
        }
    }

    override fun onCleared() {
        stopScanningInternal(sendStopCommand = true)
        super.onCleared()
    }

    fun refreshConsignments() {
        viewModelScope.launch {
            val token = userPreferences.getSessionToken()
            val companyId = userPreferences.getSessionCompanyId()
            if (token == null || companyId == null) {
                _state.update {
                    it.copy(
                        isLoadingShipments = false,
                        listLoadErrorKey = ListLoadErrorKey.Session,
                        shipments = emptyList(),
                        selectedShipmentId = null,
                        packages = emptyList()
                    )
                }
                return@launch
            }
            _state.update { it.copy(isLoadingShipments = true, listLoadErrorKey = null) }
            consignmentRepository.getConsignments(token, companyId)
                .onSuccess { rows ->
                    consignmentRepository.getConsignees(token, companyId)
                        .onSuccess { consignees ->
                            consigneeProfiles = consignees.associate { c ->
                                c.id to OperationProfile.fromViewId(c.viewId)
                            }
                        }
                    applyConsignmentRows(rows)
                }
                .onFailure { e ->
                    _state.update {
                        it.copy(
                            isLoadingShipments = false,
                            listLoadErrorKey = ListLoadErrorKey.Raw(e.message ?: "load_failed")
                        )
                    }
                }
        }
    }

    fun clearListLoadError() {
        _state.update { it.copy(listLoadErrorKey = null) }
    }

    private fun applyConsignmentRows(rows: List<ConsignmentData>) {
        val newShipmentStore = linkedMapOf<String, ShipmentSummaryUi>()
        val preservedPkg = packageStore.toMutableMap()
        for (row in rows) {
            val sid = row.consignmentKey()
            val localPkgs = preservedPkg[sid] ?: mutableListOf()
            val mapped = row.toShipmentSummaryUi(localPkgs.size)
            val ui = mapped.copy(profile = consigneeProfiles[mapped.consigneeId] ?: mapped.profile)
            newShipmentStore[sid] = ui
            preservedPkg[sid] = localPkgs
        }
        shipmentStore = newShipmentStore
        packageStore = preservedPkg.filterKeys { newShipmentStore.containsKey(it) }.toMutableMap()
        syncEpcRegistryWithPackageStore()
        syncCounts()
        val sel = _state.value.selectedShipmentId
        val createdName = pendingCreatedShipmentName
        val createdId = if (createdName != null) shipmentStore.values.firstOrNull { row ->
            row.id !in shipmentIdsBeforeCreation && row.name.startsWith(createdName, ignoreCase = true)
        }?.id else null
        pendingCreatedShipmentName = null
        shipmentIdsBeforeCreation = emptySet()
        val nextSel = when {
            createdId != null -> createdId
            sel != null && shipmentStore.containsKey(sel) -> sel
            else -> null
        }
        _state.update {
            it.copy(
                isLoadingShipments = false,
                listLoadErrorKey = null,
                shipments = shipmentStore.values.toList(),
                selectedShipmentId = nextSel,
                successfulCreationRequestId = it.successfulCreationRequestId + if (createdId != null) 1 else 0,
                uncertainEpcCount = nextSel?.let { id -> uncertainEpcsByShipment[id]?.size } ?: 0,
                packages = nextSel?.let { id -> packageStore[id].orEmpty().toList() } ?: emptyList()
            )
        }
        nextSel?.let { loadPackages(it) }
        nextSel?.let { loadEanCodesIfNeeded(it) }
    }

    private fun loadEanCodesIfNeeded(sid: String) {
        if (shipmentStore[sid]?.profile != OperationProfile.DECATHLON) return
        val token = userPreferences.getSessionToken() ?: return
        val companyId = userPreferences.getSessionCompanyId() ?: return
        viewModelScope.launch {
            operationRepository.eanCodes(token, companyId)
                .onSuccess { knownEanCodes = it }
                .onFailure { error -> _state.update { it.copy(shipmentError = error.message ?: "ean_list_failed") } }
        }
    }

    private fun loadPackages(sid: String) {
        val profile = shipmentStore[sid]?.profile ?: OperationProfile.UNKNOWN
        if (profile == OperationProfile.UNKNOWN) {
            _state.update {
                it.copy(
                    isLoadingPackages = false,
                    packages = if (it.selectedShipmentId == sid) emptyList() else it.packages
                )
            }
            return
        }
        val token = userPreferences.getSessionToken() ?: return
        val remoteId = shipmentStore[sid]?.consignmentRemoteId ?: return
        if (remoteId <= 0) return
        viewModelScope.launch {
            _state.update { it.copy(isLoadingPackages = true) }
            val result = if (profile == OperationProfile.INDITEX) {
                packagesRepository.getPackages(token, remoteId).map { rows -> rows.map { it.toShipmentPackageUi(sid) } }
            } else {
                operationRepository.packages(token, profile, remoteId, sid)
            }
            result.onSuccess { apiPkgs ->
                    val serverEpcs = apiPkgs.flatMap { it.epcs + it.securityEpcs }.map(::normalizeEpcKey).toSet()
                    uncertainEpcsByShipment[sid]?.removeAll(serverEpcs)
                    if (uncertainEpcsByShipment[sid]?.isEmpty() == true) uncertainEpcsByShipment.remove(sid)
                    userPreferences.saveUncertainReads(sid, uncertainEpcsByShipment[sid].orEmpty())
                    val old = packageStore[sid].orEmpty()
                    val localOnly = old.filter { it.extraFields["source"] == "local_scan" }
                    val merged = (apiPkgs + localOnly).distinctBy { it.id }
                    packageStore[sid] = merged.toMutableList()
                    rebuildCommittedEpcKeys(sid)
                    syncCounts()
                    _state.update {
                        it.copy(
                            isLoadingPackages = false,
                            uncertainEpcCount = if (it.selectedShipmentId == sid) uncertainEpcsByShipment[sid]?.size ?: 0 else it.uncertainEpcCount,
                            shipments = shipmentStore.values.toList(),
                            packages = if (it.selectedShipmentId == sid) merged else it.packages
                        )
                    }
                }
                .onFailure { e ->
                    val msg = e.message ?: "packages_failed"
                    if (msg.contains("paket bulunamadı", ignoreCase = true)) {
                        _state.update { it.copy(isLoadingPackages = false, packages = emptyList()) }
                    } else {
                        _state.update {
                            it.copy(
                                isLoadingPackages = false,
                                shipmentError = msg
                            )
                        }
                    }
                }
        }
    }

    private fun readerSettings(): UserPreferences.ReaderSettings {
        return userPreferences.getReaderSettings(
            default = UserPreferences.ReaderSettings(
                ant1 = 0,
                ant2 = 0,
                ant3 = 0,
                ant4 = 0,
                packetCloseTimeout = 5,
                weightEnabled = true,
                barcodeEnabled = false
            )
        )
    }

    /** QR-oncesi modunda: EPC oturumunu kapat; sonraki Start yine QR ister. */
    private fun interruptEpcScanForBarcodeCycleIfNeeded() {
        if (!readerSettings().barcodeEnabled) return
        stopScanningInternal(sendStopCommand = true)
    }

    private fun syncCounts() {
        shipmentStore.keys.forEach { sid ->
            val list = packageStore[sid].orEmpty()
            val summary = shipmentStore[sid] ?: return@forEach
            shipmentStore[sid] = summary.copy(packageCount = list.size)
        }
    }

    /** Sunucuya gidecek 1 tabanlı paket no: bu sevkiyatta şu an kaç paket varsa +1 (0 paket → 1). */
    private fun nextPackageNumberForShipment(sid: String): Int {
        val count = packageStore[sid]?.size ?: 0
        return count + 1
    }

    fun clearShipmentError() {
        _state.update { it.copy(shipmentError = null) }
    }

    fun updateCurrentEan(value: String) {
        _state.update { it.copy(currentEan = value.trim().take(32)) }
    }

    fun dismissAddPackageWarning() {
        _state.update { it.copy(addPackageWarningMessage = null) }
    }

    fun showSizeTotalsBreakdown() {
        val sid = _state.value.selectedShipmentId ?: return
        val remoteId = shipmentStore[sid]?.consignmentRemoteId ?: return
        if (remoteId <= 0) return
        val token = userPreferences.getSessionToken() ?: return
        _state.update { it.copy(sizeTotalsDialog = SizeTotalsDialogState.Loading) }
        viewModelScope.launch {
            consignmentRepository.getSizeTotalsByConsignment(token, remoteId.toString())
                .onSuccess { rows ->
                    _state.update { it.copy(sizeTotalsDialog = SizeTotalsDialogState.Success(rows)) }
                }
                .onFailure { e ->
                    _state.update {
                        it.copy(sizeTotalsDialog = SizeTotalsDialogState.Failure(e.message ?: "size_totals_failed"))
                    }
                }
        }
    }

    fun dismissSizeTotalsDialog() {
        _state.update { it.copy(sizeTotalsDialog = SizeTotalsDialogState.Hidden) }
    }

    fun dismissFindPackageDialog() {
        _state.update { it.copy(findPackageDialog = FindPackageDialogState.Hidden) }
    }

    fun startFindPackageLookup() {
        if (BridgePlusConnectionController.state.value !is DeviceConnectionState.Connected) return
        val sid = _state.value.selectedShipmentId ?: return
        val summary = shipmentStore[sid] ?: return
        if (summary.consignmentRemoteId <= 0) return
        if (_state.value.isFindPackageLookupActive) {
            stopScanningInternal(sendStopCommand = true)
            return
        }
        if (_state.value.isScanning) {
            stopScanningInternal(sendStopCommand = true)
        }
        startFindPackageLookupInternal()
    }

    private fun startFindPackageLookupInternal() {
        val sid = _state.value.selectedShipmentId ?: return
        shipmentStore[sid] ?: return
        packetIdleJob?.cancel()
        packetIdleJob = null
        synchronized(windowBuffer) { windowBuffer.clear() }
        synchronized(windowBuffer) { alarmBuffer.clear() }
        BridgePlusConnectionController.startScan()
        _state.update {
            it.copy(
                isScanning = true,
                isFindPackageLookupActive = true,
                currentBatchEpcCount = 0,
                shipmentError = null,
                isSubmittingBatch = false,
                findPackageDialog = FindPackageDialogState.Hidden
            )
        }
    }

    private fun processFindPackageEpc(sid: String, epc: String) {
        viewModelScope.launch {
            if (!findPackageMutex.tryLock()) return@launch
            try {
                val token = userPreferences.getSessionToken()
                val summary = shipmentStore[sid]
                if (token == null || summary == null || summary.consignmentRemoteId <= 0) {
                    _state.update { it.copy(shipmentError = "session") }
                    return@launch
                }
                packagesRepository.findPackage(token, summary.consignmentRemoteId, epc)
                    .onSuccess { data ->
                        stopScanningInternal(sendStopCommand = true)
                        _state.update { it.copy(findPackageDialog = FindPackageDialogState.Found(data)) }
                    }
                    .onFailure { e ->
                        _state.update {
                            it.copy(
                                findPackageDialog = FindPackageDialogState.Error(
                                    e.message?.takeIf { m -> m.isNotBlank() } ?: "find_failed"
                                )
                            )
                        }
                    }
            } finally {
                findPackageMutex.unlock()
            }
        }
    }

    fun selectShipment(id: String) {
        if (_state.value.isScanning) {
            stopScanningInternal(sendStopCommand = true)
        }
        sessionBarcodeForPackages = ""
        _state.update {
            it.copy(
                selectedShipmentId = id,
                currentEan = "",
                uncertainEpcCount = uncertainEpcsByShipment[id]?.size ?: 0,
                packages = packageStore[id].orEmpty().toList(),
                expandedPackageIds = emptySet(),
                selectedPackageIds = emptySet(),
                shipmentError = null,
                pendingQrRaw = null,
                qrScanRequestId = 0L,
                sizeTotalsDialog = SizeTotalsDialogState.Hidden,
                addPackageWarningMessage = null,
                findPackageDialog = FindPackageDialogState.Hidden,
                isFindPackageLookupActive = false
            )
        }
        rebuildCommittedEpcKeys(id)
        loadPackages(id)
        loadEanCodesIfNeeded(id)
    }

    fun togglePackageExpanded(packageId: String) {
        _state.update { s ->
            val next = s.expandedPackageIds.toMutableSet()
            if (!next.add(packageId)) next.remove(packageId)
            s.copy(expandedPackageIds = next)
        }
    }

    fun togglePackageSelection(packageId: String) {
        _state.update { s ->
            val next = s.selectedPackageIds.toMutableSet()
            if (!next.add(packageId)) next.remove(packageId)
            s.copy(selectedPackageIds = next)
        }
    }

    fun clearPackageSelection() {
        _state.update { it.copy(selectedPackageIds = emptySet()) }
    }

    fun showNewShipmentDialog() {
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        _state.update {
            it.copy(
                dialog = ShipmentDialog.NewShipment(
                    draftDeliveryDate = today,
                    isLoadingConsignees = true
                )
            )
        }
        viewModelScope.launch {
            val token = userPreferences.getSessionToken()
            val companyId = userPreferences.getSessionCompanyId()
            if (token == null || companyId == null) {
                _state.update { s ->
                    when (val d = s.dialog) {
                        is ShipmentDialog.NewShipment -> s.copy(
                            dialog = d.copy(isLoadingConsignees = false, consigneesLoadError = "session")
                        )
                        else -> s
                    }
                }
                return@launch
            }
            consignmentRepository.getConsignees(token, companyId)
                .onSuccess { list ->
                    _state.update { s ->
                        when (val d = s.dialog) {
                            is ShipmentDialog.NewShipment -> {
                                s.copy(
                                    dialog = d.copy(
                                        consignees = list,
                                        isLoadingConsignees = false,
                                        consigneesLoadError = null,
                                        selectedConsigneeId = null
                                    )
                                )
                            }
                            else -> s
                        }
                    }
                }
                .onFailure { e ->
                    _state.update { s ->
                        when (val d = s.dialog) {
                            is ShipmentDialog.NewShipment -> s.copy(
                                dialog = d.copy(
                                    isLoadingConsignees = false,
                                    consigneesLoadError = e.message ?: "consignees_failed"
                                )
                            )
                            else -> s
                        }
                    }
                }
            supportRepository.execute(token, SupportEndpoint.COUNTRY_CODES)
                .onSuccess { root ->
                    val names = root.get("data")?.takeIf { it.isJsonArray }?.asJsonArray
                        ?.mapNotNull { row ->
                            row.takeIf { it.isJsonObject }?.asJsonObject
                                ?.get("country_list_name")?.takeUnless { it == null || it.isJsonNull }?.asString
                        }?.sorted().orEmpty()
                    _state.update { state ->
                        val dialog = state.dialog as? ShipmentDialog.NewShipment ?: return@update state
                        state.copy(dialog = dialog.copy(countries = names))
                    }
                }
        }
    }

    fun showCloseConsignmentDialog() {
        val sid = _state.value.selectedShipmentId ?: return
        val remoteId = shipmentStore[sid]?.consignmentRemoteId ?: return
        if (remoteId <= 0) return
        _state.update { it.copy(dialog = ShipmentDialog.CloseConsignment()) }
    }

    fun confirmCloseConsignment() {
        val d = _state.value.dialog as? ShipmentDialog.CloseConsignment ?: return
        if (d.isSubmitting) return
        val sid = _state.value.selectedShipmentId ?: return
        val remoteId = shipmentStore[sid]?.consignmentRemoteId ?: return
        if (remoteId <= 0) return
        val token = userPreferences.getSessionToken()
        val companyId = userPreferences.getSessionCompanyId()
        if (token == null || companyId == null) {
            _state.update {
                it.copy(
                    dialog = ShipmentDialog.None,
                    shipmentError = "session"
                )
            }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(dialog = ShipmentDialog.CloseConsignment(isSubmitting = true)) }
            consignmentRepository.closeConsignment(token, companyId, remoteId)
                .onSuccess {
                    _state.update { it.copy(dialog = ShipmentDialog.None) }
                    refreshConsignments()
                }
                .onFailure { e ->
                    _state.update {
                        it.copy(
                            dialog = ShipmentDialog.None,
                            shipmentError = e.message ?: "close_failed"
                        )
                    }
                }
        }
    }

    fun updateNewShipmentDraftName(name: String) {
        _state.update { s ->
            when (val d = s.dialog) {
                is ShipmentDialog.NewShipment -> s.copy(dialog = d.copy(draftName = name))
                else -> s
            }
        }
    }

    fun updateNewShipmentDraftExpectedCount(value: String) {
        val digits = value.filter { it.isDigit() }.take(9)
        _state.update { s ->
            when (val d = s.dialog) {
                is ShipmentDialog.NewShipment -> s.copy(dialog = d.copy(draftExpectedCount = digits))
                else -> s
            }
        }
    }

    fun updateNewShipmentDraftDeliveryDate(value: String) {
        _state.update { s ->
            when (val d = s.dialog) {
                is ShipmentDialog.NewShipment -> s.copy(dialog = d.copy(draftDeliveryDate = value))
                else -> s
            }
        }
    }

    fun updateNewShipmentCountryCode(value: String) {
        _state.update { state ->
            val dialog = state.dialog as? ShipmentDialog.NewShipment ?: return@update state
            state.copy(dialog = dialog.copy(draftCountryCode = value.trim().take(100)))
        }
    }

    fun updateNewShipmentSsccCode(value: String) {
        _state.update { state ->
            val dialog = state.dialog as? ShipmentDialog.NewShipment ?: return@update state
            state.copy(dialog = dialog.copy(draftSsccCode = value.trim().take(40)))
        }
    }

    fun importNewShipmentRows(bytes: ByteArray, fileName: String?) {
        val dialog = _state.value.dialog as? ShipmentDialog.NewShipment ?: return
        val profile = dialog.consignees.firstOrNull { it.id == dialog.selectedConsigneeId }
            ?.let { OperationProfile.fromViewId(it.viewId) } ?: return
        runCatching { ImportRowsParser.parseDocument(profile, fileName.orEmpty(), bytes) }.onSuccess { rows ->
            _state.update { state ->
                val current = state.dialog as? ShipmentDialog.NewShipment ?: return@update state
                state.copy(dialog = current.copy(importedRowsText = rows.toString(), importedRowCount = rows.size()))
            }
        }.onFailure { error ->
            _state.update { it.copy(shipmentError = error.message ?: "product_file_failed") }
        }
    }

    fun updateNewShipmentSelectedConsigneeId(id: Int) {
        _state.update { s ->
            when (val d = s.dialog) {
                is ShipmentDialog.NewShipment -> s.copy(dialog = d.copy(
                    selectedConsigneeId = id,
                    importedRowsText = "",
                    importedRowCount = 0,
                    draftCountryCode = "",
                    draftSsccCode = ""
                ))
                else -> s
            }
        }
    }

    fun showEditShipmentDialog() {
        val sid = _state.value.selectedShipmentId ?: return
        val s = shipmentStore[sid] ?: return
        _state.update {
            it.copy(
                dialog = ShipmentDialog.EditShipment(
                    draftName = s.name,
                    draftExpectedCount = if (s.expectedItemCount > 0) s.expectedItemCount.toString() else "",
                    draftDeliveryDate = s.createdAtLabel
                )
            )
        }
    }

    fun updateEditShipmentDraftName(name: String) {
        _state.update { s ->
            when (val d = s.dialog) {
                is ShipmentDialog.EditShipment -> s.copy(dialog = d.copy(draftName = name))
                else -> s
            }
        }
    }

    fun updateEditShipmentDraftExpectedCount(value: String) {
        val digits = value.filter { it.isDigit() }.take(9)
        _state.update { s ->
            when (val d = s.dialog) {
                is ShipmentDialog.EditShipment -> s.copy(dialog = d.copy(draftExpectedCount = digits))
                else -> s
            }
        }
    }

    fun updateEditShipmentDraftDeliveryDate(value: String) {
        _state.update { s ->
            when (val d = s.dialog) {
                is ShipmentDialog.EditShipment -> s.copy(dialog = d.copy(draftDeliveryDate = value))
                else -> s
            }
        }
    }

    fun confirmEditShipment() {
        val d = _state.value.dialog as? ShipmentDialog.EditShipment ?: return
        if (d.isSubmitting) return
        val sid = _state.value.selectedShipmentId ?: return
        val existing = shipmentStore[sid] ?: return
        val existingConsignmentId = existing.consignmentRemoteId
        
        if (existingConsignmentId <= 0) {
            _state.update { it.copy(shipmentError = "local_edit_error") }
            return
        }

        val name = d.draftName.trim()
        val expectedStr = d.draftExpectedCount.trim()
        val expected = expectedStr.toIntOrNull() ?: existing.expectedItemCount
        val date = d.draftDeliveryDate.trim().ifBlank { existing.createdAtLabel }
        if (name.isBlank()) {
            _state.update { it.copy(shipmentError = "validation") }
            return
        }

        _state.update { it.copy(dialog = d.copy(isSubmitting = true)) }

        val model = com.takipsanplus.rfidtablet.data.model.consignment.UpdateConsignmentRequestModel(
            dataList = com.takipsanplus.rfidtablet.data.model.consignment.UpdateConsignmentDataList(
                id = existingConsignmentId,
                countryCode = "",
                deliveryDate = date,
                itemCount = expectedStr,
                plateNo = name
            )
        )

        viewModelScope.launch {
            val token = userPreferences.getSessionToken().orEmpty()
            consignmentRepository.updateConsignment(token, model)
                .onSuccess {
                    val updated = existing.copy(name = name, expectedItemCount = expected, createdAtLabel = date)
                    shipmentStore[sid] = updated
                    _state.update { st ->
                        st.copy(
                            dialog = ShipmentDialog.None,
                            shipments = st.shipments.map { if (it.id == sid) updated else it }
                        )
                    }
                    refreshConsignments()
                }
                .onFailure { e ->
                    _state.update {
                        it.copy(
                            dialog = d.copy(isSubmitting = false),
                            shipmentError = e.message ?: "update_failed"
                        )
                    }
                }
        }
    }

    fun dismissDialog() {
        _state.update { it.copy(dialog = ShipmentDialog.None) }
    }

    fun confirmNewShipment() {
        val d = _state.value.dialog as? ShipmentDialog.NewShipment ?: return
        if (d.isSubmitting || d.isLoadingConsignees) return
        val name = d.draftName.trim()
        val expected = d.draftExpectedCount.trim().toIntOrNull()
        val date = d.draftDeliveryDate.trim()
        val consigneeIdForApi = d.selectedConsigneeId
        if (name.isBlank() || expected == null || expected <= 0 || date.isBlank() ||
            consigneeIdForApi == null || consigneeIdForApi <= 0
        ) {
            _state.update { it.copy(shipmentError = "validation") }
            return
        }
        val selectedProfile = d.consignees.firstOrNull { it.id == consigneeIdForApi }
            ?.let { OperationProfile.fromViewId(it.viewId) } ?: OperationProfile.UNKNOWN
        if (selectedProfile == OperationProfile.UNKNOWN) {
            _state.update { it.copy(shipmentError = "profile_unknown") }
            return
        }
        val importedRows = runCatching {
            if (d.importedRowsText.isBlank()) com.google.gson.JsonArray()
            else ImportRowsParser.parse(d.importedRowsText)
        }.getOrElse { error ->
            _state.update { it.copy(shipmentError = error.message ?: "product_data_invalid") }
            return
        }
        if (selectedProfile.needsCountry && d.draftCountryCode.isBlank()) {
            _state.update { it.copy(shipmentError = "select_country") }
            return
        }
        if (selectedProfile.needsImport && importedRows.size() == 0) {
            _state.update { it.copy(shipmentError = "product_rows_required") }
            return
        }
        if (selectedProfile == OperationProfile.HM && d.draftSsccCode.isBlank()) {
            _state.update { it.copy(shipmentError = "hm_sscc_required") }
            return
        }
        val token = userPreferences.getSessionToken()
        val companyId = userPreferences.getSessionCompanyId()
        if (token == null || companyId == null) {
            _state.update { it.copy(shipmentError = "session") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(dialog = d.copy(isSubmitting = true), shipmentError = null) }
            val result = if (selectedProfile == OperationProfile.INDITEX || selectedProfile == OperationProfile.ZARA) {
                val body = AddConsignmentZaraRequestModel(
                    dataList = ZaraDataList(
                        consignee = consigneeIdForApi,
                        consigneeId = consigneeIdForApi,
                        deliveryDate = date,
                        itemCount = expected.toString(),
                        poNumber = name
                    )
                )
                consignmentRepository.addConsignmentZaraStore(token, companyId, body)
            } else {
                operationRepository.createConsignment(
                    token, companyId, selectedProfile,
                    NewConsignmentInput(
                        consigneeIdForApi, date, expected, name,
                        d.draftCountryCode, d.draftSsccCode, importedRows
                    )
                )
            }
            result
                .onSuccess {
                    pendingCreatedShipmentName = name
                    shipmentIdsBeforeCreation = shipmentStore.keys.toSet()
                    _state.update { it.copy(dialog = ShipmentDialog.None) }
                    refreshConsignments()
                }
                .onFailure { e ->
                    _state.update {
                        it.copy(
                            dialog = d.copy(isSubmitting = false),
                            shipmentError = e.message ?: "add_failed"
                        )
                    }
                }
        }
    }

    fun showDeletePackageDialog(packageId: String) {
        _state.update { it.copy(dialog = ShipmentDialog.DeletePackages(listOf(packageId))) }
    }

    fun showEditPackageDialog(packageId: String) {
        val sid = _state.value.selectedShipmentId ?: return
        if (packageStore[sid].orEmpty().none { it.id == packageId }) return
        _state.update { it.copy(dialog = ShipmentDialog.EditPackage(packageId)) }
        val token = userPreferences.getSessionToken() ?: return
        viewModelScope.launch {
            supportRepository.execute(token, SupportEndpoint.BOX_TYPES).onSuccess { root ->
                val types = root.get("data")?.takeIf { it.isJsonArray }?.asJsonArray
                    ?.mapNotNull { row ->
                        val item = row.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
                        val id = item.get("id")?.asInt ?: return@mapNotNull null
                        id to (item.get("name")?.asString ?: id.toString())
                    }.orEmpty()
                _state.update { state ->
                    val dialog = state.dialog as? ShipmentDialog.EditPackage ?: return@update state
                    state.copy(dialog = dialog.copy(boxTypes = types))
                }
            }
        }
    }

    fun updateEditPackageField(field: PackageEditField) {
        _state.update { state ->
            val dialog = state.dialog as? ShipmentDialog.EditPackage ?: return@update state
            state.copy(dialog = dialog.copy(field = field, value = "", secondaryValue = ""))
        }
    }

    fun updateEditPackageValue(value: String) {
        _state.update { state ->
            val dialog = state.dialog as? ShipmentDialog.EditPackage ?: return@update state
            state.copy(dialog = dialog.copy(value = value.take(100)))
        }
    }

    fun updateEditPackageSecondaryValue(value: String) {
        _state.update { state ->
            val dialog = state.dialog as? ShipmentDialog.EditPackage ?: return@update state
            state.copy(dialog = dialog.copy(secondaryValue = value.take(100)))
        }
    }

    fun confirmEditPackage() {
        val dialog = _state.value.dialog as? ShipmentDialog.EditPackage ?: return
        if (dialog.isSubmitting || dialog.value.isBlank()) return
        val sid = _state.value.selectedShipmentId ?: return
        val summary = shipmentStore[sid] ?: return
        val pkg = packageStore[sid]?.firstOrNull { it.id == dialog.packageId } ?: return
        val token = userPreferences.getSessionToken() ?: return
        val packageId = dialog.packageId.toIntOrNull() ?: return
        val packageNo = pkg.packageNo.toIntOrNull() ?: return
        val body = when (dialog.field) {
            PackageEditField.SHU, PackageEditField.SSCC -> com.google.gson.JsonObject().apply {
                addProperty("consignmentId", summary.consignmentRemoteId)
                addProperty("packageId", packageId)
                addProperty("shuCode", dialog.value.trim())
            }
            else -> null
        }
        val params = when (dialog.field) {
            PackageEditField.SIZE -> mapOf("consignmentId" to summary.consignmentRemoteId.toString(), "packageNo" to packageNo.toString(), "size" to dialog.value.trim())
            PackageEditField.MODEL -> mapOf("consignmentId" to summary.consignmentRemoteId.toString(), "packageNo" to packageNo.toString(), "model" to dialog.value.trim())
            PackageEditField.COLOR -> mapOf("consignmentId" to summary.consignmentRemoteId.toString(), "packageNo" to packageNo.toString(), "color" to dialog.value.trim())
            PackageEditField.TYPE -> {
                if (dialog.secondaryValue.isBlank()) return
                mapOf("packageId" to packageId.toString(), "box_type_id" to dialog.value.trim(), "load_type" to dialog.secondaryValue.trim())
            }
            else -> emptyMap()
        }
        viewModelScope.launch {
            _state.update { it.copy(dialog = dialog.copy(isSubmitting = true)) }
            supportRepository.execute(token, dialog.field.endpoint, params, body)
                .onSuccess {
                    _state.update { it.copy(dialog = ShipmentDialog.None) }
                    loadPackages(sid)
                }
                .onFailure { error ->
                    _state.update { it.copy(dialog = dialog, shipmentError = error.message ?: "package_edit_failed") }
                }
        }
    }

    fun showDeleteSelectedPackagesDialog() {
        val ids = _state.value.selectedPackageIds.toList()
        if (ids.isEmpty()) return
        _state.update { it.copy(dialog = ShipmentDialog.DeletePackages(ids)) }
    }

    fun selectAllPackages(packageIds: List<String>) {
        if (packageIds.isEmpty()) return
        _state.update { it.copy(selectedPackageIds = packageIds.toSet()) }
    }

    fun confirmDeletePackage() {
        val d = _state.value.dialog as? ShipmentDialog.DeletePackages ?: return
        if (d.packageIds.isEmpty()) return
        val sid = _state.value.selectedShipmentId ?: return
        if (!uncertainEpcsByShipment[sid].isNullOrEmpty()) {
            _state.update { it.copy(shipmentError = "send_uncertain") }
            loadPackages(sid)
            return
        }
        if (!requireSupportedPackageProfile(sid)) return
        val remoteId = shipmentStore[sid]?.consignmentRemoteId ?: return
        if (remoteId <= 0) {
            _state.update { it.copy(shipmentError = "package_missing_ids") }
            return
        }
        val token = userPreferences.getSessionToken()
        val companyId = userPreferences.getSessionCompanyId()
        if (token == null || companyId == null) {
            _state.update { it.copy(shipmentError = "session") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(isLoadingPackages = true, shipmentError = null) }
            val body = DeletePackageRequestModel(
                dataList = DeletePackageDataList(
                    consignmentId = remoteId,
                    entries = d.packageIds.map { DeletePackageData(id = it) }
                )
            )
            val result = if (shipmentStore[sid]?.profile == OperationProfile.DECATHLON) {
                operationRepository.deleteDcPackages(token, companyId, remoteId, d.packageIds)
            } else {
                packagesRepository.deletePackages(token, companyId, body)
            }
            result
                .onSuccess {
                    val removed = d.packageIds.toSet()
                    val nextList = packageStore[sid].orEmpty()
                        .filterNot { it.id in removed }
                        .toMutableList()
                    packageStore[sid] = nextList
                    rebuildCommittedEpcKeys(sid)
                    syncCounts()
                    _state.update {
                        it.copy(
                            dialog = ShipmentDialog.None,
                            selectedPackageIds = it.selectedPackageIds - removed,
                            shipments = shipmentStore.values.toList(),
                            packages = if (it.selectedShipmentId == sid) {
                                nextList.toList()
                            } else {
                                it.packages
                            }
                        )
                    }
                    loadPackages(sid)
                    interruptEpcScanForBarcodeCycleIfNeeded()
                }
                .onFailure { e ->
                    _state.update {
                        it.copy(
                            isLoadingPackages = false,
                            shipmentError = e.message ?: "delete_failed"
                        )
                    }
                }
        }
    }

    fun showMergeDialog() {
        val ids = _state.value.selectedPackageIds.toList()
        if (ids.size < 2) return
        _state.update { it.copy(dialog = ShipmentDialog.MergePackages(packageIds = ids)) }
    }

    fun confirmMergePackages() {
        val d = _state.value.dialog as? ShipmentDialog.MergePackages ?: return
        if (d.packageIds.size < 2) return
        val sid = _state.value.selectedShipmentId ?: return
        if (!requireSupportedPackageProfile(sid)) return
        val list = packageStore[sid] ?: return
        val remoteId = shipmentStore[sid]?.consignmentRemoteId ?: return
        if (remoteId <= 0) {
            _state.update { it.copy(shipmentError = "package_missing_ids") }
            return
        }
        val token = userPreferences.getSessionToken()
        val companyId = userPreferences.getSessionCompanyId()
        if (token == null || companyId == null) {
            _state.update { it.copy(shipmentError = "session") }
            return
        }
        val idSet = d.packageIds.toSet()
        if (list.none { it.id in idSet }) return
        viewModelScope.launch {
            _state.update { it.copy(isLoadingPackages = true, shipmentError = null) }
            val body = CombinePackageRequestModel(
                dataList = CombineDataList(
                    consignmentId = remoteId,
                    packages = d.packageIds
                )
            )
            packagesRepository.combinePackages(token, companyId, body)
                .onSuccess {
                    _state.update {
                        it.copy(
                            dialog = ShipmentDialog.None,
                            selectedPackageIds = emptySet(),
                            expandedPackageIds = emptySet()
                        )
                    }
                    loadPackages(sid)
                    interruptEpcScanForBarcodeCycleIfNeeded()
                }
                .onFailure { e ->
                    _state.update {
                        it.copy(
                            isLoadingPackages = false,
                            shipmentError = e.message ?: "merge_failed"
                        )
                    }
                }
        }
    }

    fun toggleScanning() {
        if (_state.value.isScanning) {
            stopScanningInternal(sendStopCommand = true)
            return
        }
        if (BridgePlusConnectionController.state.value !is DeviceConnectionState.Connected) return
        val sid = _state.value.selectedShipmentId ?: return
        if (!uncertainEpcsByShipment[sid].isNullOrEmpty()) {
            _state.update { it.copy(shipmentError = "send_uncertain") }
            loadPackages(sid)
            return
        }
        if (!requireSupportedPackageProfile(sid)) return
        if (shipmentStore[sid]?.profile == OperationProfile.DECATHLON && _state.value.currentEan !in knownEanCodes) {
            _state.update { it.copy(shipmentError = "ean_select_from_list") }
            return
        }
        shipmentStore[sid] ?: return
        val ws = readerSettings()
        if (ws.barcodeEnabled) {
            _state.update {
                it.copy(
                    qrScanRequestId = it.qrScanRequestId + 1L,
                    shipmentError = null
                )
            }
        } else {
            sessionBarcodeForPackages = ""
            startEpcScanning()
        }
    }

    fun onQrScannerFinished(raw: String?) {
        if (raw.isNullOrBlank()) {
            Log.d(TAG_QR, "scan result: <empty or cancelled>")
            return
        }
        Log.d(TAG_QR, "QR received; length=${raw.length}")
        _state.update { it.copy(pendingQrRaw = raw, shipmentError = null) }
    }

    fun confirmPendingQrAndStartEpc() {
        val raw = _state.value.pendingQrRaw ?: return
        sessionBarcodeForPackages = raw
        _state.update { it.copy(pendingQrRaw = null) }
        startEpcScanning()
    }

    fun dismissPendingQrAndRescan() {
        _state.update {
            it.copy(
                pendingQrRaw = null,
                qrScanRequestId = it.qrScanRequestId + 1L
            )
        }
    }

    private fun startEpcScanning() {
        if (_state.value.isScanning && !_state.value.isFindPackageLookupActive) return
        if (BridgePlusConnectionController.state.value !is DeviceConnectionState.Connected) return
        val sid = _state.value.selectedShipmentId ?: return
        if (!requireSupportedPackageProfile(sid)) return
        shipmentStore[sid] ?: return

        val ws = readerSettings()
        val seconds = ws.packetCloseTimeout.coerceIn(1, 10)

        packetIdleJob?.cancel()
        packetIdleJob = null
        synchronized(windowBuffer) { windowBuffer.clear() }
        synchronized(windowBuffer) { alarmBuffer.clear() }

        rebuildCommittedEpcKeys(sid)

        val wasFind = _state.value.isFindPackageLookupActive
        if (!wasFind) {
            BridgePlusConnectionController.startScan()
        }
        _state.update {
            it.copy(
                isScanning = true,
                isFindPackageLookupActive = false,
                currentBatchEpcCount = 0,
                packetCloseSeconds = seconds,
                shipmentError = null,
                isSubmittingBatch = false
            )
        }
    }

    /**
     * Okuyucu ayarındaki paket kapatma süresi (ör. 5 sn) boyunca **yeni benzersiz EPC gelmezse**
     * tampondaki okumalar tek paket olarak sunucuya gider. Her yeni EPC süreyi sıfırlar.
     */
    private fun schedulePacketIdleFlush() {
        if (!_state.value.isScanning) return
        if (_state.value.isFindPackageLookupActive) return
        val seconds = readerSettings().packetCloseTimeout.coerceIn(1, 10)
        packetIdleJob?.cancel()
        packetIdleJob = viewModelScope.launch {
            delay(seconds * 1000L)
            if (!isActive) return@launch
            if (!_state.value.isScanning) return@launch
            if (_state.value.isFindPackageLookupActive) return@launch
            viewModelScope.launch {
                flushWindowBufferInternal()
            }
        }
    }

    private suspend fun flushWindowBufferInternal() {
        flushMutex.withLock {
            val currentSid = _state.value.selectedShipmentId ?: return@withLock
            val batch = synchronized(windowBuffer) {
                val b = windowBuffer.toList()
                windowBuffer.clear()
                b
            }
            val alarms = synchronized(windowBuffer) {
                val values = alarmBuffer.toList()
                alarmBuffer.clear()
                values
            }
            _state.update { it.copy(currentBatchEpcCount = 0) }

            if (batch.isEmpty() && alarms.isEmpty()) return@withLock

            val distinct = batch.map { normalizeEpcKey(it) }.filter { it.isNotBlank() }.distinct()
            val blocked = synchronized(epcRegistryLock) {
                committedEpcKeysByShipment[currentSid] ?: run {
                    rebuildCommittedEpcKeysLocked(currentSid)
                    committedEpcKeysByShipment[currentSid]!!
                }
            }
            val newOnly = distinct.filter { it !in blocked }
            val newAlarms = alarms.map(::normalizeEpcKey).distinct().filter { it !in blocked }
            if (newOnly.isEmpty() && newAlarms.isEmpty()) return@withLock

            val token = userPreferences.getSessionToken()
            val companyId = userPreferences.getSessionCompanyId()
            val summary = shipmentStore[currentSid]
            if (token == null || companyId == null || summary == null) {
                _state.update { it.copy(shipmentError = "session") }
                return@withLock
            }
            if (summary.consignmentRemoteId <= 0) {
                _state.update { it.copy(shipmentError = "package_missing_ids") }
                return@withLock
            }
            if (summary.profile == OperationProfile.UNKNOWN) {
                synchronized(windowBuffer) { windowBuffer.addAll(newOnly); alarmBuffer.addAll(newAlarms) }
                _state.update {
                    it.copy(
                        currentBatchEpcCount = windowBuffer.size + alarmBuffer.size,
                        shipmentError = "profile_unknown_reads_saved"
                    )
                }
                return@withLock
            }
            if (summary.profile == OperationProfile.DECATHLON && _state.value.currentEan.isBlank()) {
                synchronized(windowBuffer) { windowBuffer.addAll(newOnly); alarmBuffer.addAll(newAlarms) }
                _state.update { it.copy(currentBatchEpcCount = windowBuffer.size + alarmBuffer.size, shipmentError = "decathlon_ean_required") }
                return@withLock
            }

            _state.update { it.copy(isSubmittingBatch = true) }
            try {
                val nextPackageNo = nextPackageNumberForShipment(currentSid)
                val deviceId = userPreferences.getSelectedDeviceId()
                if (deviceId == null) {
                    synchronized(windowBuffer) { windowBuffer.addAll(newOnly); alarmBuffer.addAll(newAlarms) }
                    _state.update { it.copy(currentBatchEpcCount = windowBuffer.size + alarmBuffer.size, shipmentError = "device_required") }
                    return@withLock
                }
                val result = if (summary.profile == OperationProfile.INDITEX) {
                    val body = ZaraPackageAdapter.buildRequest(
                        consignmentId = summary.consignmentRemoteId,
                        orderId = summary.orderRemoteId,
                        deviceId = deviceId,
                        packageNo = nextPackageNo,
                        epcs = newOnly,
                        barcode = sessionBarcodeForPackages,
                        extraAlarmEpcs = newAlarms
                    )
                    packagesRepository.addPackageZaraStore(token, companyId, body).map { outcome ->
                        when (outcome) {
                            AddPackageZaraResult.Ok -> null
                            is AddPackageZaraResult.OkWithServerMessage -> outcome.message
                        }
                    }
                } else {
                    operationRepository.createPackage(
                        token, companyId, summary.profile,
                        NewPackageInput(
                            summary.consignmentRemoteId, summary.orderRemoteId, deviceId,
                            nextPackageNo, newOnly, sessionBarcodeForPackages,
                            eanByEpc = if (summary.profile == OperationProfile.DECATHLON) {
                                newOnly.associateWith { _state.value.currentEan }
                            } else emptyMap()
                        )
                    )
                }
                result
                    .onSuccess { outcome ->
                        synchronized(epcRegistryLock) {
                            committedEpcKeysByShipment.getOrPut(currentSid) { mutableSetOf() }.addAll(newOnly + newAlarms)
                        }
                        // Sunucu format uyarısı verdiğinde operatör görmeden yeni koli üretme.
                        if (outcome != null) stopScanningInternal(sendStopCommand = true)
                        loadPackages(currentSid)
                        interruptEpcScanForBarcodeCycleIfNeeded()
                        outcome?.let { message -> _state.update { it.copy(addPackageWarningMessage = message) } }
                    }
                    .onFailure { e ->
                        uncertainEpcsByShipment.getOrPut(currentSid) { mutableSetOf() }.addAll(newOnly + newAlarms)
                        userPreferences.saveUncertainReads(currentSid, uncertainEpcsByShipment[currentSid].orEmpty())
                        stopScanningInternal(sendStopCommand = true)
                        loadPackages(currentSid)
                        _state.update {
                            it.copy(
                                uncertainEpcCount = uncertainEpcsByShipment[currentSid]?.size ?: 0,
                                addPackageWarningMessage = "send_uncertain_detail|" +
                                    (e.message?.takeIf { m -> m.isNotBlank() } ?: "api_error")
                            )
                        }
                    }
            } finally {
                _state.update { it.copy(isSubmittingBatch = false) }
            }
        }
    }

    private fun requireSupportedPackageProfile(sid: String): Boolean {
        if (shipmentStore[sid]?.profile != OperationProfile.UNKNOWN) return true
        _state.update {
            it.copy(shipmentError = "package_unsupported")
        }
        return false
    }

    private fun stopScanningInternal(sendStopCommand: Boolean) {
        packetIdleJob?.cancel()
        packetIdleJob = null
        synchronized(windowBuffer) { windowBuffer.clear() }
        synchronized(windowBuffer) { alarmBuffer.clear() }
        if (sendStopCommand) {
            BridgePlusConnectionController.stopScan()
        }
        sessionBarcodeForPackages = ""
        _state.update {
            it.copy(
                isScanning = false,
                isFindPackageLookupActive = false,
                currentBatchEpcCount = 0,
                isSubmittingBatch = false,
                pendingQrRaw = null,
                qrScanRequestId = 0L
            )
        }
    }

    class Factory(
        private val userPreferences: UserPreferences,
        private val consignmentRepository: ConsignmentRepository,
        private val packagesRepository: PackagesRepository,
        private val operationRepository: OperationRepository,
        private val supportRepository: SupportRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return ShipmentViewModel(
                userPreferences,
                consignmentRepository,
                packagesRepository,
                operationRepository,
                supportRepository
            ) as T
        }
    }
}
