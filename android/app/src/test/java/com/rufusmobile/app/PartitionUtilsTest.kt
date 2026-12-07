package com.rufusmobile.app

import com.rufusmobile.app.writing.PartitionUtils
import org.junit.Assert.assertEquals
import org.junit.Test

class PartitionUtilsTest {
    @Test
    fun mbrHasSignatureAndPartition() {
        val mbr = PartitionUtils.buildMbr(diskSizeBytes = 8L * 1024 * 1024 * 1024, sectorSize = 512)
        assertEquals(512, mbr.size)
        assertEquals(0x55, mbr[510].toInt() and 0xFF)
        assertEquals(0xAA, mbr[511].toInt() and 0xFF)
        assertEquals(0x80.toByte(), mbr[446]) // bootable
        assertEquals(0x0C.toByte(), mbr[450]) // FAT32 LBA
    }

    @Test
    fun fat32BootSectorHasSignature() {
        val bs = PartitionUtils.buildFat32BootSector(totalPartitionSectors = 1024 * 1024, hiddenSectors = 2048)
        assertEquals(512, bs.size)
        assertEquals(0x55, bs[510].toInt() and 0xFF)
        assertEquals(0xAA, bs[511].toInt() and 0xFF)
    }
}
