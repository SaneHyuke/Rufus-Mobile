package com.rufusmobile.app.writing

import com.rufusmobile.app.usb.UsbMassStorageClient
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Minimal FAT32 formatter (single partition MBR layout).
 * Creates MBR + boot sector + FSInfo + FATs + empty root directory.
 * Intended as a base for file-copy modes; does not copy ISO contents.
 */
class Fat32Formatter(private val client: UsbMassStorageClient) {

    fun format(volumeLabel: String = "RUFUSMOB") {
        val sectorSize = client.blockSize
        require(sectorSize == 512 || sectorSize == 4096) { "Tamanho de setor não suportado: $sectorSize" }
        val totalSectors = client.blockCount.toInt().coerceAtLeast(0)
        val partitionStart = 2048
        val partitionSectors = totalSectors - partitionStart
        require(partitionSectors > 65536) { "Unidade muito pequena para FAT32." }

        val sectorsPerCluster = chooseSectorsPerCluster(partitionSectors, sectorSize)
        val reserved = 32
        val numFats = 2
        val fatSize = PartitionUtils.calcFat32Sectors(partitionSectors, sectorSize, sectorsPerCluster, reserved, numFats)

        // MBR
        val mbr = PartitionUtils.buildMbr(client.capacityBytes, sectorSize, partitionStart, 0x0C)
        writeSector(0, mbr, sectorSize)

        // Boot sector
        val bs = PartitionUtils.buildFat32BootSector(partitionSectors, sectorSize, sectorsPerCluster, reserved, numFats, partitionStart, volumeLabel)
        writeSector(partitionStart, bs, sectorSize)
        // FSInfo
        val fsinfo = PartitionUtils.buildFsInfoSector(sectorSize)
        writeSector(partitionStart + 1, fsinfo, sectorSize)
        // backup boot
        writeSector(partitionStart + 6, bs, sectorSize)

        // FATs (zeroed then initial entries)
        val zero = ByteArray(sectorSize)
        val fatSectors = numFats * fatSize
        for (i in 0 until fatSectors) {
            val sec = zero.copyOf()
            if (i == 0 || i == fatSize) {
                val bb = ByteBuffer.wrap(sec).order(ByteOrder.LITTLE_ENDIAN)
                bb.putInt(0, 0x0FFFFFF8.toInt())
                bb.putInt(4, 0x0FFFFFFF.toInt())
                bb.putInt(8, 0x0FFFFFFF.toInt()) // EOC for root cluster
            }
            writeSector(partitionStart + reserved + i, sec, sectorSize)
        }

        // Root directory cluster (first data cluster = 2), zero one cluster
        val rootFirstSector = partitionStart + reserved + fatSectors
        for (i in 0 until sectorsPerCluster) {
            writeSector(rootFirstSector + i, ByteArray(sectorSize), sectorSize)
        }
    }

    private fun chooseSectorsPerCluster(partitionSectors: Int, sectorSize: Int): Int {
        // Simple defaults for 512-byte sectors
        val mb = 1024 * 1024L
        val gb = 1024L * mb
        val sizeBytes = partitionSectors.toLong() * sectorSize
        return when {
            sizeBytes <= 260L * mb -> 1
            sizeBytes <= 8L * gb -> 8
            sizeBytes <= 16L * gb -> 16
            sizeBytes <= 32L * gb -> 32
            else -> 64
        }
    }

    private fun writeSector(lba: Int, data: ByteArray, sectorSize: Int) {
        val buf = if (data.size == sectorSize) data else data.copyOf(sectorSize)
        client.writeBlocks(lba, 1, buf, 0)
    }
}
