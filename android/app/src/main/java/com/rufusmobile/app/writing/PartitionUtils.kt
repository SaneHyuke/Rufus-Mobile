package com.rufusmobile.app.writing

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max

object PartitionUtils {

    /** Builds a simple MBR with one bootable FAT32 LBA partition. */
    fun buildMbr(
        diskSizeBytes: Long,
        sectorSize: Int = 512,
        partitionStartLba: Int = 2048,
        partitionType: Int = 0x0C // FAT32 LBA
    ): ByteArray {
        val mbr = ByteArray(sectorSize)
        val totalSectors = (diskSizeBytes / sectorSize).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val partSectors = max(0, totalSectors - partitionStartLba)
        val bb = ByteBuffer.wrap(mbr).order(ByteOrder.LITTLE_ENDIAN)
        // partition entry 1 at 446
        val off = 446
        mbr[off] = 0x80.toByte() // bootable
        // CHS start (dummy, LBA is used)
        mbr[off + 1] = 0xFE.toByte(); mbr[off + 2] = 0xFF.toByte(); mbr[off + 3] = 0xFF.toByte()
        mbr[off + 4] = partitionType.toByte()
        // CHS end dummy
        mbr[off + 5] = 0xFE.toByte(); mbr[off + 6] = 0xFF.toByte(); mbr[off + 7] = 0xFF.toByte()
        bb.putInt(off + 8, partitionStartLba)
        bb.putInt(off + 12, partSectors)
        // signature
        mbr[510] = 0x55
        mbr[511] = 0xAA.toByte()
        return mbr
    }

    /** Builds a minimal FAT32 boot sector. Not a full formatter; enough for simple layouts. */
    fun buildFat32BootSector(
        totalPartitionSectors: Int,
        bytesPerSector: Int = 512,
        sectorsPerCluster: Int = 8,
        reservedSectors: Int = 32,
        numFats: Int = 2,
        hiddenSectors: Int = 2048,
        volumeLabel: String = "RUFUSMOB"
    ): ByteArray {
        val bs = ByteArray(bytesPerSector)
        val bb = ByteBuffer.wrap(bs).order(ByteOrder.LITTLE_ENDIAN)
        bs[0] = 0xEB.toByte(); bs[1] = 0x58.toByte(); bs[2] = 0x90.toByte()
        bb.position(3)
        bb.put("MSDOS5.0".toByteArray(Charsets.US_ASCII))
        bb.putShort(11, bytesPerSector.toShort())
        bs[13] = sectorsPerCluster.toByte()
        bb.putShort(14, reservedSectors.toShort())
        bs[16] = numFats.toByte()
        bb.putShort(17, 0) // root entry count (FAT32)
        bb.putShort(19, 0) // total16
        bs[21] = 0xF8.toByte() // media
        bb.putShort(22, 0) // fat16 size
        bb.putShort(24, 63) // sectors/track
        bb.putShort(26, 255) // heads
        bb.putInt(28, hiddenSectors)
        bb.putInt(32, totalPartitionSectors)

        val fatSize = calcFat32Sectors(totalPartitionSectors, bytesPerSector, sectorsPerCluster, reservedSectors, numFats)
        bb.putInt(36, fatSize)
        bb.putShort(40, 0) // ext flags
        bb.putShort(42, 0) // fs ver
        bb.putInt(44, 2) // root cluster
        bb.putShort(48, 1) // fs info
        bb.putShort(50, 6) // backup boot
        bs[64] = 0x80.toByte() // drive
        bs[66] = 0x29
        bb.putInt(67, 0x524D4F42) // serial
        val label = volumeLabel.take(11).uppercase().padEnd(11, ' ')
        bb.position(71); bb.put(label.toByteArray(Charsets.US_ASCII))
        bb.position(82); bb.put("FAT32   ".toByteArray(Charsets.US_ASCII))
        bs[510] = 0x55; bs[511] = 0xAA.toByte()
        return bs
    }

    fun buildFsInfoSector(bytesPerSector: Int = 512): ByteArray {
        val s = ByteArray(bytesPerSector)
        val bb = ByteBuffer.wrap(s).order(ByteOrder.LITTLE_ENDIAN)
        bb.putInt(0, 0x41615252)
        bb.putInt(484, 0x61417272)
        bb.putInt(488, 0xFFFFFFFF.toInt()) // free count unknown
        bb.putInt(492, 0xFFFFFFFF.toInt()) // next free unknown
        s[510] = 0x55; s[511] = 0xAA.toByte()
        return s
    }

    fun calcFat32Sectors(totalPartitionSectors: Int, bytesPerSector: Int, sectorsPerCluster: Int, reservedSectors: Int, numFats: Int): Int {
        // iterative approximation
        var fatSize = 1
        repeat(8) {
            val dataSectors = totalPartitionSectors - reservedSectors - (numFats * fatSize)
            val clusters = dataSectors / sectorsPerCluster
            val fatBytes = (clusters + 2) * 4
            fatSize = ((fatBytes + bytesPerSector - 1) / bytesPerSector)
        }
        return max(1, fatSize)
    }
}
