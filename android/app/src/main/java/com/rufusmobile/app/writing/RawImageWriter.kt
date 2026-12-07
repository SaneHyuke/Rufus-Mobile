package com.rufusmobile.app.writing

import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.net.Uri
import com.rufusmobile.app.domain.model.VerificationResult
import com.rufusmobile.app.domain.model.WriteProgressState
import com.rufusmobile.app.usb.UsbMassStorageClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.io.IOException
import java.io.InputStream

data class WriteRequest(
    val imageUri: Uri,
    val imageSizeBytes: Long,
    val usbDevice: UsbDevice,
    val verifyAfterWrite: Boolean,
    val expectedSha256: String?,
    val mode: com.rufusmobile.app.domain.model.WriteMode = com.rufusmobile.app.domain.model.WriteMode.DD
)

data class WriteOutcome(
    val success: Boolean,
    val message: String,
    val bytesWritten: Long,
    val verification: VerificationResult
)

class RawImageWriter(private val context: Context) {

    fun write(request: WriteRequest): Flow<WriteProgressState> = flow {
        val logs = mutableListOf<com.rufusmobile.app.domain.model.WriteLogLine>()
        fun log(msg: String) { logs.add(com.rufusmobile.app.domain.model.WriteLogLine(System.currentTimeMillis(), msg)); if (logs.size > 200) logs.removeAt(0) }
        fun snapshot() = logs.toList()

        val power = context.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
        val wakeLock = power.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "RufusMobile:Write")
        wakeLock.setReferenceCounted(false)

        try {
            wakeLock.acquire(60 * 60 * 1000L) // safety cap 60 min
            log("Iniciando: modo ${request.mode.label}.")
            emit(WriteProgressState.Preparing("Abrindo conexão com a unidade USB…", snapshot()))

            val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
            val connection = usbManager.openDevice(request.usbDevice)
                ?: throw IOException("Não foi possível abrir o dispositivo USB. Verifique a permissão.")

            val triple = UsbMassStorageClient.findMassStorageInterface(request.usbDevice)
                ?: throw IOException("Nenhuma interface de armazenamento em massa (USB Mass Storage) foi encontrada neste dispositivo.")

            val client = UsbMassStorageClient(connection, triple.first, triple.second, triple.third)
            try {
                log("Abrindo interface USB mass storage...")
                emit(WriteProgressState.Preparing("Inicializando unidade USB (SCSI)…", snapshot()))
                client.init()
                log("Dispositivo pronto. Bloco=${client.blockSize} bytes, capacidade=${formatBytesSimple(client.capacityBytes)}")

                val deviceCapacity = client.capacityBytes
                if (deviceCapacity <= 0) throw IOException("Capacidade da unidade inválida.")
                if (request.imageSizeBytes > deviceCapacity) {
                    throw IOException("A imagem (${formatBytesSimple(request.imageSizeBytes)}) é maior que a unidade (${formatBytesSimple(deviceCapacity)}).")
                }

                val blockSize = client.blockSize
                val totalBytes = request.imageSizeBytes
                log("Tamanho da imagem: ${formatBytesSimple(totalBytes)}")

                var bytesWritten = 0L
                if (request.mode == com.rufusmobile.app.domain.model.WriteMode.FAT32_COPY) {
                    emit(WriteProgressState.Preparing("Modo experimental: formatando FAT32 e copiando arquivos (não-Windows)...", snapshot()))
                    val pfd = context.contentResolver.openFileDescriptor(request.imageUri, "r")
                        ?: throw IOException("Não foi possível abrir a imagem para leitura aleatória (necessário no modo cópia).")
                    pfd.use { fd ->
                        val channel = java.io.FileInputStream(fd.fileDescriptor).channel
                        val rai = object : RandomAccessInput {
                            override fun readAt(position: Long, buffer: ByteArray, offset: Int, length: Int): Int {
                                channel.position(position)
                                var total = 0
                                while (total < length) {
                                    val bb = java.nio.ByteBuffer.wrap(buffer, offset + total, length - total)
                                    val r = channel.read(bb)
                                    if (r <= 0) break
                                    total += r
                                }
                                return total
                            }
                        }
                        val iso = Iso9660Reader(rai)
                        log("Lendo estrutura ISO9660...")
                        val entries = iso.readEntries()
                        log("Entradas encontradas: ${entries.size}")
                        val copier = Fat32FileCopier(client, rai)
                        copier.formatAndCopy(entries) { copied, total, name ->
                            log("Copiando ($copied/$total): $name")
                            emit(WriteProgressState.Writing(copied.toLong(), total.toLong(), 0, null, snapshot()))
                        }
                        bytesWritten = totalBytes
                    }
                    log("Cópia FAT32 concluída (modo experimental, sem bootloader Windows).")
                } else {
                    emit(WriteProgressState.Preparing("Iniciando gravação bruta (DD). Todos os dados da unidade serão apagados…", snapshot()))
                    val buffer = ByteArray(blockSize * 1024)
                    var lba = 0
                    val startMs = System.currentTimeMillis()

                    context.contentResolver.openInputStream(request.imageUri).use { raw ->
                        val input = raw ?: throw IOException("Não foi possível abrir a imagem selecionada.")
                        while (bytesWritten < totalBytes) {
                            currentCoroutineContext().ensureActive()
                            val remaining = (totalBytes - bytesWritten).toInt().coerceAtMost(buffer.size)
                            val read = readFully(input, buffer, remaining)
                            if (read <= 0) throw IOException("A imagem terminou antes do esperado.")

                            val toWrite = if (read % blockSize != 0) {
                                val padded = ((read / blockSize) + 1) * blockSize
                                for (i in read until padded) buffer[i] = 0
                                padded
                            } else read

                            var offset = 0
                            while (offset < toWrite) {
                                currentCoroutineContext().ensureActive()
                                val chunkBlocks = ((toWrite - offset) / blockSize).coerceAtMost(1024)
                                client.writeBlocks(lba, chunkBlocks, buffer, offset)
                                val chunkBytes = chunkBlocks * blockSize
                                offset += chunkBytes
                                lba += chunkBlocks
                            }

                            bytesWritten += read
                            val elapsedMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1)
                            val bps = (bytesWritten * 1000L / elapsedMs)
                            val eta = if (bps > 0) ((totalBytes - bytesWritten) / bps) else null
                            emit(WriteProgressState.Writing(bytesWritten, totalBytes, bps, eta, snapshot()))
                        }
                    }
                }

                log("Gravação concluída. Sincronizando...")
                emit(WriteProgressState.Preparing("Sincronizando gravação…", snapshot()))
                client.syncCache()
                log("Sincronização concluída.")

                var verification = VerificationResult.NOT_REQUESTED
                val canVerifyRaw = request.mode == com.rufusmobile.app.domain.model.WriteMode.DD
                if (request.verifyAfterWrite && canVerifyRaw) {
                    log("Iniciando verificação...")
                    emit(WriteProgressState.Preparing("Iniciando verificação dos dados gravados…", snapshot()))
                    verification = verify(client, request.imageUri, totalBytes) { readBytes ->
                        emit(WriteProgressState.Verifying(readBytes, totalBytes, snapshot()))
                    }
                    when (verification) {
                        VerificationResult.PASSED -> {
                            log("Verificação: OK (dados conferem).")
                            emit(WriteProgressState.Finished(true, "Gravação concluída e verificada com sucesso.", bytesWritten, verification, snapshot()))
                        }
                        VerificationResult.FAILED -> {
                            log("Verificação: FALHOU (dados diferentes).")
                            emit(WriteProgressState.Finished(false, "A gravação terminou, mas a verificação falhou: os dados lidos não conferem.", bytesWritten, verification, snapshot()))
                        }
                        else -> {
                            log("Verificação: não concluída.")
                            emit(WriteProgressState.Finished(true, "Gravação concluída.", bytesWritten, verification, snapshot()))
                        }
                    }
                } else {
                    val msg = if (!canVerifyRaw) "Cópia concluída (modo FAT32 experimental). Verificação byte-a-byte não se aplica neste modo; boot não garantido." else "Gravação concluída. A verificação não foi executada."
                    log(if (!canVerifyRaw) "Verificação DD ignorada no modo FAT32." else "Verificação desativada pelo usuário.")
                    emit(WriteProgressState.Finished(true, msg, bytesWritten, VerificationResult.SKIPPED, snapshot()))
                }
            } finally {
                try { client.close() } catch (_: Exception) {}
            }
        } catch (ce: CancellationException) {
            log("Operação cancelada pelo usuário.")
            emit(WriteProgressState.Cancelled(snapshot()))
            throw ce
        } catch (e: Exception) {
            log("Erro: ${e.message}")
            emit(WriteProgressState.Error(e.message ?: "Erro desconhecido durante a gravação.", snapshot()))
        } finally {
            try { if (wakeLock.isHeld) wakeLock.release() } catch (_: Exception) {}
        }
    }.flowOn(Dispatchers.IO)

    private suspend fun verify(
        client: UsbMassStorageClient,
        imageUri: Uri,
        totalBytes: Long,
        onProgress: suspend (Long) -> Unit
    ): VerificationResult {
        return try {
            val blockSize = client.blockSize
            val bufferDevice = ByteArray(blockSize * 1024)
            val bufferImage = ByteArray(blockSize * 1024)
            var verified = 0L
            var lba = 0
            context.contentResolver.openInputStream(imageUri).use { raw ->
                val input = raw ?: return VerificationResult.FAILED
                while (verified < totalBytes) {
                    currentCoroutineContext().ensureActive()
                    val remaining = (totalBytes - verified).toInt().coerceAtMost(bufferImage.size)
                    val read = readFully(input, bufferImage, remaining)
                    if (read <= 0) return VerificationResult.FAILED

                    val toReadBlocks = ((read + blockSize - 1) / blockSize)
                    var offset = 0
                    var blocksLeft = toReadBlocks
                    while (blocksLeft > 0) {
                        currentCoroutineContext().ensureActive()
                        val chunkBlocks = blocksLeft.coerceAtMost(1024)
                        client.readBlocks(lba, chunkBlocks, bufferDevice, offset)
                        val chunkBytes = chunkBlocks * blockSize
                        offset += chunkBytes
                        lba += chunkBlocks
                        blocksLeft -= chunkBlocks
                    }

                    // compare only the meaningful bytes (ignore padding in last block)
                    for (i in 0 until read) {
                        if (bufferDevice[i] != bufferImage[i]) return VerificationResult.FAILED
                    }
                    verified += read
                    onProgress(verified)
                }
            }
            VerificationResult.PASSED
        } catch (_: CancellationException) {
            throw CancellationException("Verificação cancelada")
        } catch (_: Exception) {
            VerificationResult.FAILED
        }
    }

    private fun readFully(input: InputStream, buffer: ByteArray, maxBytes: Int): Int {
        var total = 0
        while (total < maxBytes) {
            val r = input.read(buffer, total, maxBytes - total)
            if (r <= 0) break
            total += r
            if (total == maxBytes) break
        }
        return total
    }

    private fun formatBytesSimple(bytes: Long): String {
        val gb = 1024.0 * 1024 * 1024
        val mb = 1024.0 * 1024
        return when {
            bytes >= gb -> String.format(java.util.Locale.US, "%.2f GB", bytes / gb)
            bytes >= mb -> String.format(java.util.Locale.US, "%.2f MB", bytes / mb)
            else -> "$bytes B"
        }
    }
}
