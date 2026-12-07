package com.rufusmobile.app.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.rufusmobile.app.domain.model.ImageInfo
import com.rufusmobile.app.domain.model.UsbMassStorageDevice
import com.rufusmobile.app.domain.model.VerificationResult
import com.rufusmobile.app.domain.model.WriteHistoryEntry
import com.rufusmobile.app.domain.model.WriteProgressState
import com.rufusmobile.app.domain.model.formatBytes
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    ui: UiState,
    settings: com.rufusmobile.app.data.local.AppSettings,
    history: List<WriteHistoryEntry>,
    onPickImage: (android.net.Uri?) -> Unit,
    onComputeHash: () -> Unit,
    onCancelHash: () -> Unit,
    onRefreshDevices: () -> Unit,
    onSelectDevice: (Int) -> Unit,
    onRequestPermission: () -> Unit,
    onRequestWrite: () -> Unit,
    onConfirmWrite: () -> Unit,
    onDismissConfirm: () -> Unit,
    onCancelWrite: () -> Unit,
    onSetSaveHistory: (Boolean) -> Unit,
    onSetVerifyAfterWrite: (Boolean) -> Unit,
    onClearHistory: () -> Unit,
    onClearStatus: () -> Unit,
    onSetExpectedSha256: (String) -> Unit,
    onVerifyExpectedHash: () -> Unit,
    onSetWriteMode: (com.rufusmobile.app.domain.model.WriteMode) -> Unit
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val tabs = listOf("Criar", "Imagens", "Ajustes")
    val icons = listOf(Icons.Filled.Usb, Icons.Filled.History, Icons.Filled.Settings)

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Rufus Mobile", fontWeight = FontWeight.Bold)
                        Text(
                            "Preparar USB com cuidado",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        },
        bottomBar = {
            NavigationBar {
                tabs.forEachIndexed { index, label ->
                    NavigationBarItem(
                        selected = tab == index,
                        onClick = { tab = index },
                        icon = { Icon(icons[index], contentDescription = label) },
                        label = { Text(label) }
                    )
                }
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(MaterialTheme.colorScheme.background)
        ) {
            when (tab) {
                0 -> CreateScreen(ui, onPickImage, onComputeHash, onCancelHash, onRefreshDevices, onSelectDevice, onRequestPermission, onRequestWrite, onConfirmWrite, onDismissConfirm, onCancelWrite, onClearStatus, onSetWriteMode)
                1 -> ImagesScreen(ui, history, onPickImage, onComputeHash, onCancelHash, onClearHistory, onSetExpectedSha256, onVerifyExpectedHash)
                2 -> SettingsScreen(settings, onSetSaveHistory, onSetVerifyAfterWrite)
            }
        }
    }
}

@Composable
private fun CreateScreen(
    ui: UiState,
    onPickImage: (android.net.Uri?) -> Unit,
    onComputeHash: () -> Unit,
    onCancelHash: () -> Unit,
    onRefreshDevices: () -> Unit,
    onSelectDevice: (Int) -> Unit,
    onRequestPermission: () -> Unit,
    onRequestWrite: () -> Unit,
    onConfirmWrite: () -> Unit,
    onDismissConfirm: () -> Unit,
    onCancelWrite: () -> Unit,
    onClearStatus: () -> Unit,
    onSetWriteMode: (com.rufusmobile.app.domain.model.WriteMode) -> Unit
) {
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> onPickImage(uri) }
    val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { _ -> onRequestWrite() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (!ui.hasUsbHostSupport) {
            Banner(
                text = "Este aparelho não informou suporte a USB Host/OTG. Você pode explorar a interface, mas a gravação pode não funcionar.",
                isError = false
            )
        }
        ui.errorMessage?.let { Banner(text = it, isError = true, onDismiss = onClearStatus) }
        ui.statusMessage?.let { Banner(text = it, isError = false, onDismiss = onClearStatus) }

        SectionCard(title = "1. Imagem", icon = { Icon(Icons.Filled.Storage, null) }) {
            if (ui.image == null) {
                Text("Nenhuma imagem selecionada.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Escolha um arquivo .iso ou .img no armazenamento.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                ImageSummary(ui.image)
                if (ui.image.warning != null) {
                    Spacer(Modifier.height(8.dp))
                    Banner(text = ui.image.warning, isError = false)
                }
                if (ui.isHashing) {
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text("Calculando SHA-256… ${formatBytes(ui.hashProgressBytes)} lidos", style = MaterialTheme.typography.bodySmall)
                }
                if (ui.image.sha256 != null) {
                    Spacer(Modifier.height(8.dp))
                    HashBlock(ui.image.sha256)
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(onClick = { imagePicker.launch(arrayOf("*/*")) }, enabled = !ui.isBusyWriting && !ui.isLoadingImage) {
                    Text(if (ui.image == null) "Selecionar imagem" else "Trocar imagem")
                }
                if (ui.image != null && !ui.isHashing) {
                    OutlinedButton(onClick = onComputeHash, enabled = !ui.isBusyWriting) { Text("SHA-256") }
                } else if (ui.isHashing) {
                    OutlinedButton(onClick = onCancelHash) { Text("Cancelar hash") }
                }
            }
            if (ui.isLoadingImage) {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text("Lendo imagem…", style = MaterialTheme.typography.bodySmall)
            }
        }

        SectionCard(title = "Modo de gravação", icon = { Icon(Icons.Filled.Memory, null) }) {
            val modes = listOf(com.rufusmobile.app.domain.model.WriteMode.DD, com.rufusmobile.app.domain.model.WriteMode.FAT32_COPY)
            modes.forEach { mode ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    androidx.compose.material3.RadioButton(selected = ui.writeMode == mode, onClick = { onSetWriteMode(mode) })
                    Column {
                        Text(mode.label, fontWeight = if (ui.writeMode == mode) FontWeight.Medium else FontWeight.Normal)
                        val desc = when (mode) {
                            com.rufusmobile.app.domain.model.WriteMode.DD -> "Gravação bruta byte a byte. Melhor para ISOs híbridas/imagens de disco."
                            com.rufusmobile.app.domain.model.WriteMode.FAT32_COPY -> "Experimental: formata FAT32 (MBR) e copia arquivos da ISO. Sem bootloader Windows, nomes 8.3, pode não inicializar."
                        }
                        Text(desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (ui.writeMode == com.rufusmobile.app.domain.model.WriteMode.FAT32_COPY) {
                Spacer(Modifier.height(8.dp))
                Banner("Modo experimental: não instala bootloader, não suporta Windows/UEFI:NTFS/WIM split e usa nomes 8.3. Use apenas para cópia simples em ISOs não-Windows.", isError = false)
            }
        }

        SectionCard(title = "2. Unidade USB", icon = { Icon(Icons.Filled.Usb, null) }) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Dispositivos de armazenamento em massa", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = onRefreshDevices, enabled = !ui.isBusyWriting) {
                    Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Atualizar")
                }
            }
            if (ui.devices.isEmpty()) {
                Text("Nenhum dispositivo USB detectado.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Conecte um pendrive por OTG e toque em Atualizar.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                ui.devices.forEach { dev ->
                    DeviceRow(
                        device = dev,
                        selected = ui.selectedDeviceId == dev.deviceId,
                        onSelect = { onSelectDevice(dev.deviceId) }
                    )
                    Spacer(Modifier.height(8.dp))
                }
            }
            val selected = ui.selectedDevice
            if (selected != null && !selected.hasPermission) {
                Spacer(Modifier.height(4.dp))
                FilledTonalButton(onClick = onRequestPermission, enabled = !ui.isBusyWriting) {
                    Text("Permitir acesso ao USB")
                }
            }
            if (ui.isProbingCapacity) {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text("Lendo capacidade da unidade…", style = MaterialTheme.typography.bodySmall)
            }
        }

        SectionCard(title = "Estado", icon = { Icon(Icons.Filled.Info, null) }) {
            val reason = ui.eligibilityBlockReason
            if (reason == null) {
                StatusLine("Pronto para gravar.", ok = true)
            } else {
                StatusLine(reason, ok = false)
            }
            Spacer(Modifier.height(8.dp))
            Text("A gravação bruta (DD) apaga todos os dados da unidade selecionada.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            Spacer(Modifier.height(10.dp))
            WriteProgressBlock(ui.writeState)

            if (ui.isBusyWriting) {
                Spacer(Modifier.height(10.dp))
                OutlinedButton(onClick = onCancelWrite) { Text("Cancelar operação") }
            }
        }

        Button(
            onClick = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    onRequestWrite()
                }
            },
            enabled = ui.canWrite,
            modifier = Modifier.fillMaxWidth().height(52.dp),
            shape = RoundedCornerShape(14.dp)
        ) {
            Text("Gravar na unidade USB", fontWeight = FontWeight.SemiBold)
        }

        Text(
            "Nada é gravado automaticamente. Você precisará confirmar o dispositivo e o apagamento.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(12.dp))
    }

    if (ui.showConfirmDialog) {
        val img = ui.image
        val dev = ui.selectedDevice
        AlertDialog(
            onDismissRequest = onDismissConfirm,
            icon = { Icon(Icons.Filled.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary) },
            title = { Text("Apagar unidade USB?") },
            text = {
                Text(
                    "Todos os dados em ${dev?.displayTitle ?: "dispositivo"} (${dev?.capacityLabel ?: "capacidade desconhecida"}) serão apagados permanentemente.\n\n" +
                        "Imagem: ${img?.displayName ?: "-"}\n" +
                        "Tamanho: ${img?.let { formatBytes(it.sizeBytes) } ?: "-"}\n" +
                        "Dispositivo: ${dev?.displayId ?: "-"}\n\n" +
                        "Esta ação não pode ser desfeita. Confirme apenas se você escolheu a unidade correta."
                )
            },
            confirmButton = {
                Button(onClick = onConfirmWrite) { Text("Apagar e gravar") }
            },
            dismissButton = {
                TextButton(onClick = onDismissConfirm) { Text("Cancelar") }
            }
        )
    }
}

@Composable
private fun ImagesScreen(
    ui: UiState,
    history: List<WriteHistoryEntry>,
    onPickImage: (android.net.Uri?) -> Unit,
    onComputeHash: () -> Unit,
    onCancelHash: () -> Unit,
    onClearHistory: () -> Unit,
    onSetExpectedSha256: (String) -> Unit,
    onVerifyExpectedHash: () -> Unit
) {
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> onPickImage(uri) }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        SectionCard(title = "Imagem selecionada", icon = { Icon(Icons.Filled.Storage, null) }) {
            if (ui.image == null) {
                Text("Nenhuma imagem selecionada.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                Button(onClick = { imagePicker.launch(arrayOf("*/*")) }) { Text("Selecionar imagem") }
            } else {
                ImageSummary(ui.image)
                if (ui.image.sha256 != null) {
                    Spacer(Modifier.height(8.dp))
                    HashBlock(ui.image.sha256)
                } else {
                    Spacer(Modifier.height(8.dp))
                    Text("SHA-256 ainda não calculado.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { imagePicker.launch(arrayOf("*/*")) }) { Text("Trocar") }
                    if (!ui.isHashing) {
                        Button(onClick = onComputeHash, enabled = !ui.isBusyWriting) { Text("Calcular SHA-256") }
                    } else {
                        OutlinedButton(onClick = onCancelHash) { Text("Cancelar") }
                    }
                }
                if (ui.isHashing) {
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text("${formatBytes(ui.hashProgressBytes)} lidos", style = MaterialTheme.typography.bodySmall)
                }
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = ui.expectedSha256,
                    onValueChange = onSetExpectedSha256,
                    label = { Text("SHA-256 esperado (opcional)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = onVerifyExpectedHash, enabled = ui.image != null) { Text("Comparar hash") }
            }
        }

        SectionCard(title = "Histórico local", icon = { Icon(Icons.Filled.History, null) }) {
            Text(
                "O histórico é salvo apenas neste aparelho quando a opção estiver ativa em Ajustes. Nenhum dado é enviado pela rede.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(10.dp))
            if (history.isEmpty()) {
                Text("Nenhuma gravação registrada ainda.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                history.forEach { entry ->
                    HistoryItem(entry)
                    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                }
                TextButton(onClick = onClearHistory) { Text("Limpar histórico") }
            }
        }
    }
}

@Composable
private fun SettingsScreen(
    settings: com.rufusmobile.app.data.local.AppSettings,
    onSetSaveHistory: (Boolean) -> Unit,
    onSetVerifyAfterWrite: (Boolean) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        SectionCard(title = "Ajustes", icon = { Icon(Icons.Filled.Settings, null) }) {
            SettingToggle(
                title = "Salvar histórico local",
                description = "Guarda nome da imagem, hash e resultado no aparelho. Nada é enviado pela rede.",
                checked = settings.saveHistory,
                onCheckedChange = onSetSaveHistory
            )
            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
            SettingToggle(
                title = "Verificar após gravar",
                description = "Lê os dados gravados e compara com a imagem. Demora mais, mas aumenta a confiança.",
                checked = settings.verifyAfterWrite,
                onCheckedChange = onSetVerifyAfterWrite
            )
        }

        SectionCard(title = "Sobre", icon = { Icon(Icons.Filled.Info, null) }) {
            Text("Rufus Mobile", fontWeight = FontWeight.SemiBold)
            Text(
                "Projeto comunitário independente para preparar unidades USB no Android. Não é uma versão oficial do Rufus.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "O Rufus desktop (Windows/Linux) é licenciado sob GPLv3. Antes de redistribuir código derivado, verifique as condições da licença no repositório de origem e preserve os avisos aplicáveis.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        SectionCard(title = "Limitações importantes", icon = { Icon(Icons.Filled.Warning, null) }) {
            val items = listOf(
                "Requer Android com suporte a USB Host/OTG e adaptador compatível.",
                "Usa acesso USB direto (mass storage). Não requer root, mas nem todo aparelho/controlador é compatível.",
                "Modo suportado com segurança: gravação bruta (DD) de imagens compatíveis, como ISO híbridas e imagens de disco (.img).",
                "ISOs do Windows podem exigir particionamento/UEFI:NTFS especial. Esse tratamento não está implementado; o app não declara a unidade inicializável nesses casos.",
                "Todos os dados da unidade selecionada são apagados ao gravar.",
                "Nenhuma ISO é baixada automaticamente. Nenhum dado é enviado pela rede."
            )
            items.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

@Composable
private fun SectionCard(
    title: String,
    icon: @Composable () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(18.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                icon()
                Spacer(Modifier.width(8.dp))
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(12.dp))
            content()
        }
    }
}

@Composable
private fun ImageSummary(image: ImageInfo) {
    Text(image.displayName, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(4.dp))
    Text("Tipo detectado: ${image.detectedTypeLabel}", style = MaterialTheme.typography.bodySmall)
    Text("Tamanho: ${formatBytes(image.sizeBytes)} (${image.sizeBytes} bytes)", style = MaterialTheme.typography.bodySmall)
    Text("Origem: ${image.uri}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun HashBlock(hash: String) {
    val clipboard = LocalClipboardManager.current
    Text("SHA-256", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(hash, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
    Spacer(Modifier.height(4.dp))
    TextButton(onClick = { clipboard.setText(AnnotatedString(hash)) }) { Text("Copiar hash") }
}

@Composable
private fun DeviceRow(device: UsbMassStorageDevice, selected: Boolean, onSelect: () -> Unit) {
    Card(
        onClick = onSelect,
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
        ),
        shape = RoundedCornerShape(14.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Usb, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(device.displayTitle, fontWeight = FontWeight.Medium)
                    Text(device.displayId, style = MaterialTheme.typography.bodySmall)
                }
                if (selected) {
                    Icon(Icons.Filled.CheckCircle, contentDescription = "Selecionado", tint = MaterialTheme.colorScheme.primary)
                }
            }
            Spacer(Modifier.height(6.dp))
            Text("Capacidade: ${device.capacityLabel}", style = MaterialTheme.typography.bodySmall)
            val perm = if (device.hasPermission) "Permissão concedida" else "Permissão necessária"
            val conn = if (device.isConnected) "Conectado" else "Desconectado"
            Text("$conn • $perm", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Sistema: ${device.deviceName}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun StatusLine(text: String, ok: Boolean) {
    Row(verticalAlignment = Alignment.Top) {
        Icon(
            if (ok) Icons.Filled.CheckCircle else Icons.Filled.Warning,
            contentDescription = null,
            tint = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary,
            modifier = Modifier.size(18.dp)
        )
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun WriteProgressBlock(state: WriteProgressState) {
    val logs = when (state) {
        is WriteProgressState.Preparing -> state.log
        is WriteProgressState.Writing -> state.log
        is WriteProgressState.Verifying -> state.log
        is WriteProgressState.Finished -> state.log
        is WriteProgressState.Error -> state.log
        is WriteProgressState.Cancelled -> state.log
        else -> emptyList()
    }
    when (state) {
        is WriteProgressState.Idle -> { /* nothing */ }
        is WriteProgressState.Preparing -> {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(6.dp))
            Text(state.message, style = MaterialTheme.typography.bodySmall)
        }
        is WriteProgressState.Writing -> {
            LinearProgressIndicator(progress = { state.fraction }, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(6.dp))
            Text("Gravando: ${state.percent}% • ${formatBytes(state.bytesWritten)} / ${formatBytes(state.totalBytes)}", style = MaterialTheme.typography.bodySmall)
            val eta = state.etaSeconds?.let { s -> if (s >= 3600) String.format("%dh %02dm", s/3600, (s%3600)/60) else String.format("%dm %02ds", s/60, s%60) }
            Text("Velocidade: ${formatBytes(state.bytesPerSecond)}/s" + (if (eta != null) " • ETA: $eta" else ""), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        is WriteProgressState.Verifying -> {
            LinearProgressIndicator(progress = { state.fraction }, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(6.dp))
            Text("Verificando: ${state.percent}% • ${formatBytes(state.bytesRead)} / ${formatBytes(state.totalBytes)}", style = MaterialTheme.typography.bodySmall)
        }
        is WriteProgressState.Finished -> {
            val ok = state.success && state.verification != VerificationResult.FAILED
            StatusLine(state.message, ok = ok)
            Spacer(Modifier.height(4.dp))
            val ver = when (state.verification) {
                VerificationResult.PASSED -> "Verificação: passou."
                VerificationResult.FAILED -> "Verificação: falhou."
                VerificationResult.SKIPPED -> "Verificação: não executada (desativada)."
                VerificationResult.NOT_REQUESTED -> "Verificação: não solicitada."
            }
            Text(ver, style = MaterialTheme.typography.bodySmall)
        }
        is WriteProgressState.Error -> {
            StatusLine(state.message, ok = false)
        }
        is WriteProgressState.Cancelled -> {
            StatusLine("Operação cancelada. A unidade pode estar em estado parcial; grave novamente se necessário.", ok = false)
        }
    }
    if (logs.isNotEmpty()) {
        Spacer(Modifier.height(8.dp))
        Text("Log", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant), shape = RoundedCornerShape(10.dp)) {
            Column(modifier = Modifier.padding(8.dp)) {
                logs.takeLast(8).forEach { line ->
                    Text(line.message, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                }
            }
        }
    }
}

@Composable
private fun Banner(text: String, isError: Boolean, onDismiss: (() -> Unit)? = null) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer
        ),
        shape = RoundedCornerShape(12.dp)
    ) {
        Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.Top) {
            Icon(
                if (isError) Icons.Filled.Error else Icons.Filled.Warning,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            if (onDismiss != null) {
                TextButton(onClick = onDismiss) { Text("OK") }
            }
        }
    }
}

@Composable
private fun SettingToggle(title: String, description: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Medium)
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun HistoryItem(entry: WriteHistoryEntry) {
    val fmt = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("pt", "BR"))
    val date = fmt.format(Date(entry.timestampMs))
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                if (entry.success) Icons.Filled.CheckCircle else Icons.Filled.Error,
                contentDescription = null,
                tint = if (entry.success) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(entry.imageName, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(4.dp))
        Text(date, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("Dispositivo: ${entry.deviceName}${entry.deviceCapacityBytes?.let { " • ${formatBytes(it)}" } ?: ""}", style = MaterialTheme.typography.bodySmall)
        Text("Tamanho: ${formatBytes(entry.imageSizeBytes)}", style = MaterialTheme.typography.bodySmall)
        if (!entry.imageSha256.isNullOrBlank()) {
            Text("SHA-256: ${entry.imageSha256}", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
        }
        val ver = when (entry.verification) {
            VerificationResult.PASSED -> "Verificação: passou"
            VerificationResult.FAILED -> "Verificação: falhou"
            VerificationResult.SKIPPED -> "Verificação: não executada"
            VerificationResult.NOT_REQUESTED -> "Verificação: não solicitada"
        }
        Text(ver, style = MaterialTheme.typography.bodySmall)
        Text(entry.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
