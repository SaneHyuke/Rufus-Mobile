package com.rufusmobile.app.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.rufusmobile.app.data.local.AppPreferences
import com.rufusmobile.app.data.local.AppSettings
import com.rufusmobile.app.data.repository.ImageRepository
import com.rufusmobile.app.data.repository.UsbRepository
import com.rufusmobile.app.domain.model.ImageInfo
import com.rufusmobile.app.domain.model.UsbMassStorageDevice
import com.rufusmobile.app.domain.model.VerificationResult
import com.rufusmobile.app.domain.model.WriteHistoryEntry
import com.rufusmobile.app.domain.model.WriteProgressState
import com.rufusmobile.app.domain.model.formatBytes
import com.rufusmobile.app.domain.usecase.ImageInspector
import com.rufusmobile.app.service.WriteForegroundService
import com.rufusmobile.app.service.WriteJobHolder
import com.rufusmobile.app.writing.RawImageWriter
import com.rufusmobile.app.writing.WriteRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

data class UiState(
    val image: ImageInfo? = null,
    val isLoadingImage: Boolean = false,
    val isHashing: Boolean = false,
    val hashProgressBytes: Long = 0L,
    val expectedSha256: String = "",
    val writeMode: com.rufusmobile.app.domain.model.WriteMode = com.rufusmobile.app.domain.model.WriteMode.DD,
    val devices: List<UsbMassStorageDevice> = emptyList(),
    val selectedDeviceId: Int? = null,
    val isRefreshingDevices: Boolean = false,
    val isProbingCapacity: Boolean = false,
    val hasUsbHostSupport: Boolean = true,
    val writeState: WriteProgressState = WriteProgressState.Idle,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
    val showConfirmDialog: Boolean = false
) {
    val selectedDevice: UsbMassStorageDevice?
        get() = devices.firstOrNull { it.deviceId == selectedDeviceId }

    val eligibilityBlockReason: String?
        get() {
            val img = image ?: return "Selecione uma imagem."
            val dev = selectedDevice ?: return "Selecione uma unidade USB."
            return ImageInspector.evaluateWriteEligibility(
                imageSizeBytes = img.sizeBytes,
                deviceCapacityBytes = dev.capacityBytes,
                imageSupported = img.supported,
                hasPermission = dev.hasPermission,
                deviceConnected = dev.isConnected
            )
        }

    val canWrite: Boolean
        get() = eligibilityBlockReason == null && !isBusyWriting && !isLoadingImage && !isHashing && !isProbingCapacity

    val isBusyWriting: Boolean
        get() = writeState is WriteProgressState.Preparing ||
            writeState is WriteProgressState.Writing ||
            writeState is WriteProgressState.Verifying
}

class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val imageRepo = ImageRepository(app)
    private val usbRepo = UsbRepository(app)
    private val prefs = AppPreferences(app)
    private val writer = RawImageWriter(app)

    private val _ui = MutableStateFlow(UiState())
    val ui: StateFlow<UiState> = _ui.asStateFlow()

    val settings: StateFlow<AppSettings> = prefs.settingsFlow.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettings()
    )
    val history = prefs.historyFlow.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList()
    )

    private var hashJob: Job? = null

    init {
        _ui.update { it.copy(hasUsbHostSupport = usbRepo.hasUsbHostSupport()) }
        observeUsb()
        observeWriteState()
        refreshDevices()
    }

    private fun observeWriteState() {
        viewModelScope.launch {
            WriteJobHolder.state.collect { ws ->
                _ui.update { it.copy(writeState = ws) }
                if (ws is WriteProgressState.Finished || ws is WriteProgressState.Error || ws is WriteProgressState.Cancelled) {
                    // Save history entry when terminal
                    handleTerminalState(ws)
                }
            }
        }
    }

    private var lastSavedTerminalKey: String? = null
    private fun handleTerminalState(ws: WriteProgressState) {
        val key = ws.hashCode().toString() + System.identityHashCode(ws)
        if (key == lastSavedTerminalKey) return
        lastSavedTerminalKey = key
        val img = _ui.value.image ?: return
        val dev = _ui.value.selectedDevice
        val settings = settings.value
        val (success, verification, message) = when (ws) {
            is WriteProgressState.Finished -> Triple(ws.success, ws.verification, ws.message)
            is WriteProgressState.Error -> Triple(false, VerificationResult.NOT_REQUESTED, ws.message)
            is WriteProgressState.Cancelled -> Triple(false, VerificationResult.NOT_REQUESTED, "Cancelado pelo usuário.")
            else -> return
        }
        val entry = WriteHistoryEntry(
            id = UUID.randomUUID().toString(),
            timestampMs = System.currentTimeMillis(),
            imageName = img.displayName,
            imageSizeBytes = img.sizeBytes,
            imageSha256 = img.sha256,
            deviceName = dev?.displayTitle ?: "Unidade USB",
            deviceCapacityBytes = dev?.capacityBytes,
            success = success,
            verification = verification,
            message = message
        )
        viewModelScope.launch {
            prefs.addHistoryEntry(entry, saveEnabled = settings.saveHistory)
        }
    }

    private fun observeUsb() {
        viewModelScope.launch {
            usbRepo.deviceEvents().collect { event ->
                when (event) {
                    is UsbRepository.UsbEvent.Refresh -> refreshDevices()
                    is UsbRepository.UsbEvent.Attached -> {
                        _ui.update { it.copy(statusMessage = "Dispositivo USB conectado.") }
                        refreshDevices()
                    }
                    is UsbRepository.UsbEvent.Detached -> {
                        val detachedId = event.deviceId
                        _ui.update { state ->
                            val wasSelected = detachedId != null && state.selectedDeviceId == detachedId
                            state.copy(
                                statusMessage = "Dispositivo USB removido.",
                                errorMessage = if (wasSelected && state.isBusyWriting) "A unidade USB foi removida durante a operação." else state.errorMessage
                            )
                        }
                        refreshDevices()
                    }
                    is UsbRepository.UsbEvent.PermissionResult -> {
                        if (event.granted) {
                            _ui.update { it.copy(statusMessage = "Permissão USB concedida.") }
                            refreshDevices(probeSelected = true)
                        } else {
                            _ui.update { it.copy(errorMessage = "Permissão USB negada. Não é possível gravar sem permissão.") }
                            refreshDevices()
                        }
                    }
                }
            }
        }
    }

    fun refreshDevices(probeSelected: Boolean = false) {
        viewModelScope.launch {
            _ui.update { it.copy(isRefreshingDevices = true) }
            val devices = withContext(Dispatchers.IO) { usbRepo.listMassStorageDevices() }
            _ui.update { state ->
                val selected = state.selectedDeviceId?.takeIf { id -> devices.any { it.deviceId == id } }
                    ?: devices.firstOrNull()?.deviceId
                state.copy(devices = devices, selectedDeviceId = selected, isRefreshingDevices = false)
            }
            val selectedId = _ui.value.selectedDeviceId
            if (selectedId != null) {
                val dev = _ui.value.devices.firstOrNull { it.deviceId == selectedId }
                if (dev != null && dev.hasPermission && dev.capacityBytes == null) {
                    probeCapacity(selectedId)
                } else if (probeSelected && dev != null && dev.hasPermission) {
                    probeCapacity(selectedId)
                }
            }
        }
    }

    fun selectDevice(deviceId: Int) {
        _ui.update { it.copy(selectedDeviceId = deviceId, errorMessage = null, statusMessage = null) }
        val dev = _ui.value.devices.firstOrNull { it.deviceId == deviceId } ?: return
        if (dev.hasPermission && dev.capacityBytes == null) {
            probeCapacity(deviceId)
        }
    }

    fun requestPermissionForSelected() {
        val dev = getSelectedUsbDevice() ?: run {
            _ui.update { it.copy(errorMessage = "Nenhum dispositivo selecionado.") }
            return
        }
        usbRepo.requestPermission(dev)
        _ui.update { it.copy(statusMessage = "Solicitando permissão USB…") }
    }

    private fun probeCapacity(deviceId: Int) {
        val usb = getSelectedUsbDevice(deviceId) ?: return
        viewModelScope.launch {
            _ui.update { it.copy(isProbingCapacity = true) }
            val cap = usbRepo.probeCapacity(usb)
            _ui.update { state ->
                val updated = state.devices.map { d ->
                    if (d.deviceId == deviceId && cap != null) d.copy(capacityBytes = cap.first, blockSize = cap.second) else d
                }
                state.copy(devices = updated, isProbingCapacity = false,
                    errorMessage = if (cap == null && usbRepo.hasPermission(usb)) "Não foi possível ler a capacidade da unidade. Verifique compatibilidade USB/OTG." else state.errorMessage)
            }
        }
    }

    fun onImagePicked(uri: Uri?) {
        if (uri == null) return
        viewModelScope.launch {
            _ui.update { it.copy(isLoadingImage = true, errorMessage = null, statusMessage = null) }
            try {
                val info = imageRepo.inspectUri(uri, persistPermission = true)
                _ui.update { it.copy(image = info, isLoadingImage = false, hashProgressBytes = 0L) }
            } catch (e: Exception) {
                _ui.update { it.copy(isLoadingImage = false, errorMessage = "Falha ao ler a imagem: ${e.message}") }
            }
        }
    }

    fun computeHash() {
        val img = _ui.value.image ?: return
        if (_ui.value.isHashing) return
        hashJob = viewModelScope.launch {
            _ui.update { it.copy(isHashing = true, hashProgressBytes = 0L, errorMessage = null) }
            try {
                val hash = imageRepo.computeSha256(img.uri) { bytes ->
                    _ui.update { it.copy(hashProgressBytes = bytes) }
                }
                _ui.update { state -> state.copy(isHashing = false, image = state.image?.copy(sha256 = hash)) }
            } catch (e: Exception) {
                _ui.update { it.copy(isHashing = false, errorMessage = "Falha ao calcular SHA-256: ${e.message}") }
            }
        }
    }

    fun cancelHash() {
        hashJob?.cancel()
        _ui.update { it.copy(isHashing = false) }
    }

    fun requestWriteConfirmation() {
        val reason = _ui.value.eligibilityBlockReason
        if (reason != null) {
            _ui.update { it.copy(errorMessage = reason) }
            return
        }
        _ui.update { it.copy(showConfirmDialog = true) }
    }

    fun dismissConfirmDialog() { _ui.update { it.copy(showConfirmDialog = false) } }

    fun confirmAndWrite() {
        _ui.update { it.copy(showConfirmDialog = false, errorMessage = null, statusMessage = null) }
        val img = _ui.value.image ?: return
        val devModel = _ui.value.selectedDevice ?: return
        val usb = getSelectedUsbDevice(devModel.deviceId) ?: run {
            _ui.update { it.copy(errorMessage = "Dispositivo USB não encontrado. Conecte novamente.") }
            return
        }
        val reason = _ui.value.eligibilityBlockReason
        if (reason != null) {
            _ui.update { it.copy(errorMessage = reason) }
            return
        }

        val req = WriteRequest(
            imageUri = img.uri,
            imageSizeBytes = img.sizeBytes,
            usbDevice = usb,
            verifyAfterWrite = settings.value.verifyAfterWrite,
            expectedSha256 = img.sha256,
            mode = _ui.value.writeMode
        )

        WriteJobHolder.reset()
        WriteForegroundService.start(getApplication())

        val job = viewModelScope.launch {
            writer.write(req).collect { state ->
                WriteJobHolder.update(state)
                WriteForegroundService.update(getApplication())
            }
        }
        WriteJobHolder.activeJob = job
        job.invokeOnCompletion {
            // ensure service updates final state
            WriteForegroundService.update(getApplication())
        }
    }

    fun cancelWrite() {
        WriteJobHolder.cancel()
    }

    fun clearStatus() { _ui.update { it.copy(statusMessage = null, errorMessage = null) } }

    fun setExpectedSha256(value: String) {
        _ui.update { it.copy(expectedSha256 = value.filter { c -> c.isDigit() || c.lowercaseChar() in 'a'..'f' || c == ':' || c == ' ' }.trim().lowercase()) }
    }

    fun setWriteMode(mode: com.rufusmobile.app.domain.model.WriteMode) {
        _ui.update { it.copy(writeMode = mode, errorMessage = null) }
    }

    fun verifyExpectedHash() {
        val img = _ui.value.image ?: return
        val expected = _ui.value.expectedSha256.lowercase().filter { it.isDigit() || it in 'a'..'f' }
        val actual = img.sha256?.lowercase()
        when {
            expected.isBlank() -> _ui.update { it.copy(errorMessage = "Cole o SHA-256 esperado para comparar.") }
            actual == null -> _ui.update { it.copy(errorMessage = "Calcule o SHA-256 da imagem antes de comparar.") }
            expected.length != 64 -> _ui.update { it.copy(errorMessage = "O SHA-256 esperado deve ter 64 caracteres hexadecimais.") }
            expected == actual -> _ui.update { it.copy(statusMessage = "SHA-256 confere com o valor esperado.", errorMessage = null) }
            else -> _ui.update { it.copy(errorMessage = "SHA-256 NÃO confere com o valor esperado.") }
        }
    }

    fun setSaveHistory(enabled: Boolean) { viewModelScope.launch { prefs.setSaveHistory(enabled) } }
    fun setVerifyAfterWrite(enabled: Boolean) { viewModelScope.launch { prefs.setVerifyAfterWrite(enabled) } }
    fun clearHistory() { viewModelScope.launch { prefs.clearHistory() } }

    private fun getSelectedUsbDevice(deviceId: Int? = _ui.value.selectedDeviceId): android.hardware.usb.UsbDevice? {
        val id = deviceId ?: return null
        return usbRepo.getUsbDevice(id)
    }
}
