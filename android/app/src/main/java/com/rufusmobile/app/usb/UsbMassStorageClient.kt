package com.rufusmobile.app.usb

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import com.rufusmobile.app.domain.model.UsbMassStorageDevice
import java.io.Closeable
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger

/**
 * Minimal USB Mass Storage (Bulk-Only Transport) + SCSI client.
 *
 * This supports the common case: USB flash drives exposing interface class 8,
 * subclass 6 (SCSI transparent command set), protocol 80 (bulk-only).
 *
 * It is intentionally conservative: it reads/writes in block-sized chunks and
 * surfaces errors clearly. It does NOT implement filesystem formatting.
 */
class UsbMassStorageClient(
    private val connection: UsbDeviceConnection,
    private val usbInterface: UsbInterface,
    private val endpointIn: UsbEndpoint,
    private val endpointOut: UsbEndpoint
) : Closeable {

    private val tag = AtomicInteger(1)
    var blockSize: Int = 512
        private set
    var blockCount: Long = 0
        private set

    val capacityBytes: Long
        get() = blockCount * blockSize.toLong()

    fun init(): UsbMassStorageClient {
        claim()
        inquiry()
        testUnitReadyWithRetry()
        readCapacity()
        return this
    }

    private fun claim() {
        if (!connection.claimInterface(usbInterface, true)) {
            throw IOException("Não foi possível obter acesso exclusivo à interface USB.")
        }
    }

    fun readBlocks(lba: Int, blocks: Int, dest: ByteArray, destOffset: Int = 0) {
        require(blocks > 0)
        val total = blocks * blockSize
        require(destOffset + total <= dest.size)
        val cmd = ByteArray(10)
        cmd[0] = 0x28 // READ(10)
        writeInt32BE(cmd, 2, lba)
        writeInt16BE(cmd, 7, blocks)
        transferCommand(cmd, total, isRead = true, data = dest, dataOffset = destOffset, dataLength = total)
    }

    fun writeBlocks(lba: Int, blocks: Int, src: ByteArray, srcOffset: Int = 0) {
        require(blocks > 0)
        val total = blocks * blockSize
        require(srcOffset + total <= src.size)
        val cmd = ByteArray(10)
        cmd[0] = 0x2A // WRITE(10)
        writeInt32BE(cmd, 2, lba)
        writeInt16BE(cmd, 7, blocks)
        transferCommand(cmd, total, isRead = false, data = src, dataOffset = srcOffset, dataLength = total)
    }

    fun syncCache() {
        // SYNCHRONIZE CACHE (10). Some devices don't support it; treat failure as warning by throwing.
        val cmd = ByteArray(10)
        cmd[0] = 0x35
        try {
            transferCommand(cmd, 0, isRead = true, data = ByteArray(0), dataOffset = 0, dataLength = 0)
        } catch (_: Exception) {
            // Best effort; many flash drives don't need/support it.
        }
    }

    private fun inquiry() {
        val data = ByteArray(36)
        val cmd = ByteArray(6)
        cmd[0] = 0x12 // INQUIRY
        cmd[4] = 36
        transferCommand(cmd, 36, isRead = true, data = data, dataOffset = 0, dataLength = 36)
        // We don't strictly need to parse it; success means device responds.
    }

    private fun testUnitReadyWithRetry() {
        var last: Exception? = null
        repeat(5) { attempt ->
            try {
                val cmd = ByteArray(6)
                cmd[0] = 0x00 // TEST UNIT READY
                transferCommand(cmd, 0, isRead = true, data = ByteArray(0), dataOffset = 0, dataLength = 0)
                return
            } catch (e: Exception) {
                last = e
                requestSenseQuietly()
                try { Thread.sleep((300L * (attempt + 1))) } catch (_: InterruptedException) {}
            }
        }
        throw IOException("A unidade não ficou pronta (TEST UNIT READY falhou).", last)
    }

    private fun readCapacity() {
        val data = ByteArray(8)
        val cmd = ByteArray(10)
        cmd[0] = 0x25 // READ CAPACITY(10)
        transferCommand(cmd, 8, isRead = true, data = data, dataOffset = 0, dataLength = 8)
        val lastLba = readUInt32BE(data, 0)
        val blkSize = readUInt32BE(data, 4)
        if (blkSize <= 0 || blkSize > 1024 * 1024) throw IOException("Tamanho de bloco inválido: $blkSize")
        blockSize = blkSize.toInt()
        blockCount = (lastLba.toLong() and 0xFFFFFFFFL) + 1L
        if (blockCount <= 0) throw IOException("Capacidade de dispositivo inválida.")
    }

    private fun requestSenseQuietly() {
        try {
            val data = ByteArray(18)
            val cmd = ByteArray(6)
            cmd[0] = 0x03 // REQUEST SENSE
            cmd[4] = 18
            transferCommand(cmd, 18, isRead = true, data = data, dataOffset = 0, dataLength = 18)
        } catch (_: Exception) {
        }
    }

    @Synchronized
    private fun transferCommand(
        commandBlock: ByteArray,
        dataTransferLength: Int,
        isRead: Boolean,
        data: ByteArray,
        dataOffset: Int,
        dataLength: Int
    ) {
        val currentTag = tag.getAndIncrement()
        val cbw = ByteArray(31)
        val bb = ByteBuffer.wrap(cbw).order(ByteOrder.LITTLE_ENDIAN)
        bb.putInt(0x43425355) // 'USBC'
        bb.putInt(currentTag)
        bb.putInt(dataTransferLength)
        bb.put((if (isRead) 0x80 else 0x00).toByte()) // direction
        bb.put(0.toByte()) // LUN
        bb.put(commandBlock.size.toByte())
        bb.position(15)
        bb.put(commandBlock, 0, commandBlock.size)

        val cbwSent = bulkOut(cbw, cbw.size, 5000)
        if (cbwSent != cbw.size) throw IOException("Falha ao enviar CBW ($cbwSent/${cbw.size}).")

        if (dataTransferLength > 0) {
            if (isRead) {
                var received = 0
                while (received < dataLength) {
                    val chunk = bulkIn(data, dataOffset + received, dataLength - received, 10000)
                    if (chunk < 0) throw IOException("Falha ao ler dados USB ($chunk).")
                    if (chunk == 0) throw IOException("Leitura USB retornou 0 bytes.")
                    received += chunk
                }
            } else {
                var sent = 0
                while (sent < dataLength) {
                    val toSend = minOf(endpointOut.maxPacketSize.coerceAtLeast(512) * 64, dataLength - sent)
                    val chunk = bulkOutOffset(data, dataOffset + sent, toSend, 10000)
                    if (chunk < 0) throw IOException("Falha ao escrever dados USB ($chunk).")
                    if (chunk == 0) throw IOException("Escrita USB retornou 0 bytes.")
                    sent += chunk
                }
            }
        }

        val csw = ByteArray(13)
        val cswRead = readExactlyIn(csw, 13, 5000)
        if (cswRead != 13) throw IOException("Falha ao ler CSW ($cswRead).")
        val cswBuf = ByteBuffer.wrap(csw).order(ByteOrder.LITTLE_ENDIAN)
        val signature = cswBuf.getInt(0)
        val cswTag = cswBuf.getInt(4)
        val residue = cswBuf.getInt(8)
        val status = csw[12].toInt() and 0xFF
        if (signature != 0x53425355) throw IOException("CSW inválido (assinatura).")
        if (cswTag != currentTag) throw IOException("CSW com tag incorreta.")
        if (status != 0) {
            requestSenseQuietly()
            throw IOException("Comando SCSI falhou (status=$status, residue=$residue).")
        }
    }

    private fun bulkOut(data: ByteArray, length: Int, timeoutMs: Int): Int {
        val r = connection.bulkTransfer(endpointOut, data, length, timeoutMs)
        if (r >= 0) return r
        // one retry for transient USB hiccups
        try { Thread.sleep(100) } catch (_: InterruptedException) {}
        return connection.bulkTransfer(endpointOut, data, length, timeoutMs)
    }

    private fun bulkOutOffset(data: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int {
        val r = if (offset == 0 && length == data.size) {
            connection.bulkTransfer(endpointOut, data, length, timeoutMs)
        } else {
            val tmp = data.copyOfRange(offset, offset + length)
            connection.bulkTransfer(endpointOut, tmp, length, timeoutMs)
        }
        if (r >= 0) return r
        try { Thread.sleep(100) } catch (_: InterruptedException) {}
        return if (offset == 0 && length == data.size) {
            connection.bulkTransfer(endpointOut, data, length, timeoutMs)
        } else {
            val tmp = data.copyOfRange(offset, offset + length)
            connection.bulkTransfer(endpointOut, tmp, length, timeoutMs)
        }
    }

    private fun bulkIn(buffer: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int {
        val readOnce = { off: Int, len: Int ->
            if (off == 0) connection.bulkTransfer(endpointIn, buffer, len, timeoutMs)
            else {
                val tmp = ByteArray(len)
                val rr = connection.bulkTransfer(endpointIn, tmp, len, timeoutMs)
                if (rr > 0) System.arraycopy(tmp, 0, buffer, off, rr)
                rr
            }
        }
        val r = readOnce(offset, length)
        if (r >= 0) return r
        try { Thread.sleep(100) } catch (_: InterruptedException) {}
        return readOnce(offset, length)
    }

    private fun readExactlyIn(buffer: ByteArray, length: Int, timeoutMs: Int): Int {
        var total = 0
        while (total < length) {
            val r = bulkIn(buffer, total, length - total, timeoutMs)
            if (r < 0) return r
            if (r == 0) break
            total += r
        }
        return total
    }

    override fun close() {
        try { connection.releaseInterface(usbInterface) } catch (_: Exception) {}
        try { connection.close() } catch (_: Exception) {}
    }

    companion object {
        fun findMassStorageInterface(device: UsbDevice): Triple<UsbInterface, UsbEndpoint, UsbEndpoint>? {
            for (i in 0 until device.interfaceCount) {
                val iface = device.getInterface(i)
                if (iface.interfaceClass != UsbConstants.USB_CLASS_MASS_STORAGE) continue
                // Prefer Bulk-Only (0x50)
                if (iface.interfaceProtocol != 0x50 && iface.interfaceProtocol != 0x01) {
                    // still accept but prefer 0x50; keep scanning
                }
                var inEp: UsbEndpoint? = null
                var outEp: UsbEndpoint? = null
                for (e in 0 until iface.endpointCount) {
                    val ep = iface.getEndpoint(e)
                    if (ep.type != UsbConstants.USB_ENDPOINT_XFER_BULK) continue
                    if (ep.direction == UsbConstants.USB_DIR_IN) inEp = ep
                    else outEp = ep
                }
                if (inEp != null && outEp != null) return Triple(iface, inEp, outEp)
            }
            return null
        }

        fun toModel(device: UsbDevice, hasPermission: Boolean, capacityBytes: Long? = null, blockSize: Int? = null): UsbMassStorageDevice? {
            val triple = findMassStorageInterface(device) ?: return null
            val (iface, inEp, outEp) = triple
            return UsbMassStorageDevice(
                deviceId = device.deviceId,
                deviceName = device.deviceName,
                vendorId = device.vendorId,
                productId = device.productId,
                manufacturer = device.manufacturerName,
                product = device.productName,
                serialNumber = try { device.serialNumber } catch (_: SecurityException) { null },
                interfaceId = iface.id,
                endpointIn = inEp.address,
                endpointOut = outEp.address,
                maxPacketSizeIn = inEp.maxPacketSize,
                maxPacketSizeOut = outEp.maxPacketSize,
                capacityBytes = capacityBytes,
                blockSize = blockSize,
                hasPermission = hasPermission,
                isConnected = true
            )
        }

        private fun writeInt32BE(buf: ByteArray, offset: Int, value: Int) {
            buf[offset] = ((value ushr 24) and 0xFF).toByte()
            buf[offset + 1] = ((value ushr 16) and 0xFF).toByte()
            buf[offset + 2] = ((value ushr 8) and 0xFF).toByte()
            buf[offset + 3] = (value and 0xFF).toByte()
        }

        private fun writeInt16BE(buf: ByteArray, offset: Int, value: Int) {
            buf[offset] = ((value ushr 8) and 0xFF).toByte()
            buf[offset + 1] = (value and 0xFF).toByte()
        }

        private fun readUInt32BE(buf: ByteArray, offset: Int): Long {
            return ((buf[offset].toLong() and 0xFF) shl 24) or
                ((buf[offset + 1].toLong() and 0xFF) shl 16) or
                ((buf[offset + 2].toLong() and 0xFF) shl 8) or
                (buf[offset + 3].toLong() and 0xFF)
        }
    }
}
