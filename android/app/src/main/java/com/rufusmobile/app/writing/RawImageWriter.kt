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
    val expectedSha256: String?
)

data class WriteOutcome(
    val success: Boolean,
    val message: String,
    val bytesWritten: Long,
    val verification: VerificationResult
)

class RawImageWriter(private val context: Context) {

    fun write(request: WriteRequest): Flow<WriteProgressState> = flow {
        emit(WriteProgressState.Preparing("Abrindo conexão com a unidade USB…"))

        val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
        val connection = usbManager.openDevice(request.usbDevice)
            ?: throw IOException("Não foi possível abrir o dispositivo USB. Verifique a permissão.")

        val triple = UsbMassStorageClient.findMassStorageInterface(request.usbDevice)
            ?: throw IOException("Nenhuma interface de armazenamento em massa (USB Mass Storage) foi encontrada neste dispositivo.")

        val client = UsbMassStorageClient(connection, triple.first, triple.second, triple.third)
        try {
            emit(WriteProgressState.Preparing("Inicializando unidade USB (SCSI)…"))
            client.init()

            val deviceCapacity = client.capacityBytes
            if (deviceCapacity <= 0) throw IOException("Capacidade da unidade inválida.")
            if (request.imageSizeBytes > deviceCapacity) {
                throw IOException("A imagem (${formatBytesSimple(request.imageSizeBytes)}) é maior que a unidade (${formatBytesSimple(deviceCapacity)}).")
            }

            val blockSize = client.blockSize
            val totalBytes = request.imageSizeBytes
            val totalBlocks = ((totalBytes + blockSize - 1) / blockSize).toInt()

            // Write
            emit(WriteProgressState.Preparing("Iniciando gravação bruta (DD). Todos os dados da unidade serão apagados…"))
            val buffer = ByteArray(blockSize * 1024) // 1024 blocks per chunk (usually 512KB)
            var bytesWritten = 0L
            var lba = 0
            val startMs = System.currentTimeMillis()

            context.contentResolver.openInputStream(request.imageUri).use { raw ->
                val input = raw ?: throw IOException("Não foi possível abrir a imagem selecionada.")
                while (bytesWritten < totalBytes) {
                    currentCoroutineContext().ensureActive()
                    val remaining = (totalBytes - bytesWritten).toInt().coerceAtMost(buffer.size)
                    val read = readFully(input, buffer, remaining)
                    if (read <= 0) throw IOException("A imagem terminou antes do esperado.")

                    // pad last block to full block size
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
                    val elapsedSec = ((System.currentTimeMillis() - startMs).coerceAtLeast(1)) / 1000.0
                    val bps = (bytesWritten / elapsedSec).toLong()
                    emit(WriteProgressState.Writing(bytesWritten, totalBytes, bps))
                }
            }

            emit(WriteProgressState.Preparing("Sincronizando gravação…"))
            client.syncCache()

            var verification = VerificationResult.NOT_REQUESTED
            if (request.verifyAfterWrite) {
                emit(WriteProgressState.Preparing("Iniciando verificação dos dados gravados…"))
                verification = verify(client, request.imageUri, totalBytes) { readBytes ->
                    emit(WriteProgressState.Verifying(readBytes, totalBytes))
                }
                when (verification) {
                    VerificationResult.PASSED -> emit(
                        WriteProgressState.Finished(true, "Gravação concluída e verificada com sucesso.", bytesWritten, verification)
                    )
                    VerificationResult.FAILED -> emit(
                        WriteProgressState.Finished(false, "A gravação terminou, mas a verificação falhou: os dados lidos não conferem.", bytesWritten, verification)
                    )
                    else -> emit(
                        WriteProgressState.Finished(true, "Gravação concluída.", bytesWritten, verification)
                    )
                }
            } else {
                emit(
                    WriteProgressState.Finished(
                        true,
                        "Gravação concluída. A verificação não foi executada.",
                        bytesWritten,
                        VerificationResult.SKIPPED
                    )
                )
            }
        } catch (ce: CancellationException) {
            emit(WriteProgressState.Cancelled)
            throw ce
        } catch (e: Exception) {
            emit(WriteProgressState.Error(e.message ?: "Erro desconhecido durante a gravação."))
        } finally {
            try { client.close() } catch (_: Exception) {}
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
