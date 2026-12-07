package com.rufusmobile.app.writing

import com.rufusmobile.app.usb.UsbMassStorageClient
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

/**
 * Experimental FAT32 file copier for simple ISOs.
 * Limitations: 8.3 names only, no LFN, no bootloader install, no Joliet/RockRidge.
 */
class Fat32FileCopier(
    private val client: UsbMassStorageClient,
    private val iso: RandomAccessInput,
    private val volumeLabel: String = "RUFUSMOB"
) {
    private val sectorSize = client.blockSize
    private val partitionStart = 2048
    private val reserved = 32
    private val numFats = 2
    private var sectorsPerCluster = 8
    private var fatSizeSectors = 0
    private var dataStartLba = 0
    private var totalClusters = 0
    private var nextFreeCluster = 3 // 2=root

    suspend fun formatAndCopy(entries: List<IsoEntry>, onProgress: suspend (copied: Int, total: Int, name: String) -> Unit) {
        val totalSectors = client.blockCount.toInt()
        val partitionSectors = totalSectors - partitionStart
        require(partitionSectors > 65536) { "Unidade muito pequena para FAT32." }
        sectorsPerCluster = chooseSectorsPerCluster(partitionSectors, sectorSize)
        fatSizeSectors = PartitionUtils.calcFat32Sectors(partitionSectors, sectorSize, sectorsPerCluster, reserved, numFats)
        dataStartLba = partitionStart + reserved + (numFats * fatSizeSectors)
        totalClusters = (partitionSectors - reserved - (numFats * fatSizeSectors)) / sectorsPerCluster

        // write MBR + boot + fsinfo + FATs + root
        writeSector(0, PartitionUtils.buildMbr(client.capacityBytes, sectorSize, partitionStart, 0x0C))
        val bs = PartitionUtils.buildFat32BootSector(partitionSectors, sectorSize, sectorsPerCluster, reserved, numFats, partitionStart, volumeLabel)
        writeSector(partitionStart, bs)
        writeSector(partitionStart + 1, PartitionUtils.buildFsInfoSector(sectorSize))
        writeSector(partitionStart + 6, bs)
        for (i in 0 until numFats * fatSizeSectors) {
            val sec = ByteArray(sectorSize)
            if (i == 0 || i == fatSizeSectors) {
                val bb = ByteBuffer.wrap(sec).order(ByteOrder.LITTLE_ENDIAN)
                bb.putInt(0, 0x0FFFFFF8.toInt()); bb.putInt(4, 0x0FFFFFFF.toInt()); bb.putInt(8, 0x0FFFFFFF.toInt())
            }
            writeSector(partitionStart + reserved + i, sec)
        }
        // zero root cluster
        zeroCluster(2)

        // build directory tree map path->cluster
        val dirClusters = mutableMapOf<String, Int>("" to 2)
        val dirs = entries.filter { it.isDirectory }.sortedBy { it.path.length }
        for (d in dirs) {
            val parent = d.path.substringBeforeLast('/', "")
            val parentCluster = dirClusters[parent] ?: 2
            val cluster = allocCluster()
            zeroCluster(cluster)
            addDirEntry(parentCluster, d.name, cluster, 0, true)
            addDirEntry(cluster, ".", cluster, 0, true)
            addDirEntry(cluster, "..", if (parentCluster == 2) 0 else parentCluster, 0, true)
            dirClusters[d.path] = cluster
        }

        val files = entries.filter { !it.isDirectory }
        files.forEachIndexed { idx, f ->
            onProgress(idx + 1, files.size, f.path)
            val parent = f.path.substringBeforeLast('/', "")
            val parentCluster = dirClusters[parent] ?: 2
            val firstCluster = if (f.size == 0) 0 else writeFileData(f)
            addDirEntry(parentCluster, f.name, firstCluster, f.size, false)
        }
    }

    private fun writeFileData(entry: IsoEntry): Int {
        var remaining = entry.size
        var srcPos = entry.extentLba.toLong() * 2048L
        var firstCluster = 0
        var prevCluster = 0
        val clusterBytes = sectorsPerCluster * sectorSize
        val buf = ByteArray(clusterBytes)
        while (remaining > 0) {
            val cluster = allocCluster()
            if (firstCluster == 0) firstCluster = cluster
            if (prevCluster != 0) writeFatEntry(prevCluster, cluster)
            val toRead = minOf(clusterBytes, remaining)
            // zero buffer tail
            if (toRead < buf.size) for (i in toRead until buf.size) buf[i] = 0
            iso.readAt(srcPos, buf, 0, toRead)
            writeCluster(cluster, buf)
            srcPos += toRead
            remaining -= toRead
            prevCluster = cluster
        }
        if (prevCluster != 0) writeFatEntry(prevCluster, 0x0FFFFFFF.toInt())
        return firstCluster
    }

    private fun allocCluster(): Int {
        val c = nextFreeCluster
        if (c >= totalClusters + 2) throw IllegalStateException("Sem espaço no FAT32 para copiar arquivos.")
        nextFreeCluster++
        writeFatEntry(c, 0x0FFFFFFF.toInt())
        return c
    }

    private fun writeFatEntry(cluster: Int, value: Int) {
        val fatOffset = cluster * 4
        val secIndex = fatOffset / sectorSize
        val within = fatOffset % sectorSize
        for (fat in 0 until numFats) {
            val lba = partitionStart + reserved + fat * fatSizeSectors + secIndex
            val sec = ByteArray(sectorSize)
            client.readBlocks(lba, 1, sec, 0)
            val bb = ByteBuffer.wrap(sec).order(ByteOrder.LITTLE_ENDIAN)
            bb.putInt(within, value)
            client.writeBlocks(lba, 1, sec, 0)
        }
    }

    private fun addDirEntry(dirCluster: Int, name: String, firstCluster: Int, size: Int, isDir: Boolean) {
        val entry = ByteArray(32)
        val (base, ext) = shortName(name, isDir)
        for (i in 0 until 8) entry[i] = (base.getOrNull(i) ?: ' ').code.toByte()
        for (i in 0 until 3) entry[8 + i] = (ext.getOrNull(i) ?: ' ').code.toByte()
        entry[11] = if (isDir) 0x10 else 0x20
        val bb = ByteBuffer.wrap(entry).order(ByteOrder.LITTLE_ENDIAN)
        bb.putShort(20, ((firstCluster ushr 16) and 0xFFFF).toShort())
        bb.putShort(26, (firstCluster and 0xFFFF).toShort())
        bb.putInt(28, size)
        // find free slot in directory cluster chain (simple: single cluster)
        val clusterBytes = sectorsPerCluster * sectorSize
        val buf = ByteArray(clusterBytes)
        readCluster(dirCluster, buf)
        var pos = 0
        while (pos + 32 <= buf.size) {
            val b = buf[pos].toInt() and 0xFF
            if (b == 0x00 || b == 0xE5) {
                System.arraycopy(entry, 0, buf, pos, 32)
                writeCluster(dirCluster, buf)
                return
            }
            pos += 32
        }
        throw IllegalStateException("Diretório cheio para entrada: $name (limitação do modo experimental).")
    }

    private fun shortName(name: String, isDir: Boolean): Pair<String, String> {
        val clean = name.uppercase(Locale.US).replace(Regex("[^A-Z0-9._-]"), "_")
        val parts = if (isDir) listOf(clean) else clean.split('.')
        val base = (if (parts.size > 1) parts.dropLast(1).joinToString("_") else parts[0]).replace(".", "_").take(8).ifBlank { "FILE" }
        val ext = if (!isDir && parts.size > 1) parts.last().take(3) else ""
        return base to ext
    }

    private fun readCluster(cluster: Int, buf: ByteArray) {
        val lba = dataStartLba + (cluster - 2) * sectorsPerCluster
        for (i in 0 until sectorsPerCluster) {
            client.readBlocks(lba + i, 1, buf, i * sectorSize)
        }
    }
    private fun writeCluster(cluster: Int, buf: ByteArray) {
        val lba = dataStartLba + (cluster - 2) * sectorsPerCluster
        for (i in 0 until sectorsPerCluster) {
            client.writeBlocks(lba + i, 1, buf, i * sectorSize)
        }
    }
    private fun zeroCluster(cluster: Int) { writeCluster(cluster, ByteArray(sectorsPerCluster * sectorSize)) }

    private fun chooseSectorsPerCluster(partitionSectors: Int, sectorSize: Int): Int {
        val sizeBytes = partitionSectors.toLong() * sectorSize
        val mb = 1024L * 1024L; val gb = 1024L * mb
        return when { sizeBytes <= 260L * mb -> 1; sizeBytes <= 8L * gb -> 8; sizeBytes <= 16L * gb -> 16; sizeBytes <= 32L * gb -> 32; else -> 64 }
    }

    private fun writeSector(lba: Int, data: ByteArray) {
        val buf = if (data.size == sectorSize) data else data.copyOf(sectorSize)
        client.writeBlocks(lba, 1, buf, 0)
    }
}
