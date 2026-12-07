package com.rufusmobile.app

import com.rufusmobile.app.domain.model.ImageKind
import com.rufusmobile.app.domain.model.WriteStrategy
import com.rufusmobile.app.domain.usecase.ImageInspector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class ImageInspectorTest {

    @Test
    fun detectsIso9660Signature() {
        val header = ByteArray(40000)
        val sig = "CD001".toByteArray(Charsets.US_ASCII)
        System.arraycopy(sig, 0, header, 32769, sig.size)
        val result = ImageInspector.inspect("ubuntu.iso", 1024 * 1024, header, windowsMarkersFound = false)
        assertEquals(ImageKind.ISO, result.kind)
        assertTrue(result.supported)
        assertEquals(WriteStrategy.RAW_DD, result.strategy)
        assertFalse(result.isWindowsIso)
    }

    @Test
    fun detectsWindowsIsoByMarkers() {
        val header = ByteArray(40000)
        val sig = "CD001".toByteArray(Charsets.US_ASCII)
        System.arraycopy(sig, 0, header, 32769, sig.size)
        val result = ImageInspector.inspect("Win11.iso", 5_000_000_000L, header, windowsMarkersFound = true)
        assertEquals(ImageKind.ISO, result.kind)
        assertTrue(result.isWindowsIso)
        assertTrue(result.supported) // supported as raw DD, but with warning
        assertEquals(WriteStrategy.RAW_DD, result.strategy)
        assertTrue(result.warning?.contains("Windows") == true)
    }

    @Test
    fun detectsRawDiskImageByExtensionAndMbr() {
        val header = ByteArray(512)
        header[510] = 0x55
        header[511] = 0xAA.toByte()
        val result = ImageInspector.inspect("disk.img", 2_000_000_000L, header, windowsMarkersFound = false)
        assertEquals(ImageKind.IMG, result.kind)
        assertTrue(result.supported)
        assertEquals(WriteStrategy.RAW_DD, result.strategy)
        assertNull(result.warning)
    }

    @Test
    fun rejectsUnknownFormat() {
        val header = ByteArray(512)
        val result = ImageInspector.inspect("document.pdf", 12345L, header, windowsMarkersFound = false)
        assertEquals(ImageKind.UNKNOWN, result.kind)
        assertFalse(result.supported)
    }

    @Test
    fun rejectsEmptyFile() {
        val header = ByteArray(512)
        header[510] = 0x55
        header[511] = 0xAA.toByte()
        val result = ImageInspector.inspect("disk.img", 0L, header, windowsMarkersFound = false)
        assertFalse(result.supported)
    }

    @Test
    fun containsWindowsMarkersFindsInstallWim() {
        val data = ("random padding .... sources/install.wim .... more").toByteArray(Charsets.US_ASCII)
        assertTrue(ImageInspector.containsWindowsMarkers(ByteArrayInputStream(data), maxBytes = 1024 * 1024))
    }

    @Test
    fun containsWindowsMarkersReturnsFalseForLinuxIsoContent() {
        val data = ("isolinux.bin vmlinuz initrd.img EFI/BOOT/BOOTX64.EFI").toByteArray(Charsets.US_ASCII)
        assertFalse(ImageInspector.containsWindowsMarkers(ByteArrayInputStream(data), maxBytes = 1024 * 1024))
    }

    @Test
    fun evaluateWriteEligibilityBlocksMissingPermission() {
        val reason = ImageInspector.evaluateWriteEligibility(
            imageSizeBytes = 1000,
            deviceCapacityBytes = 2000,
            imageSupported = true,
            hasPermission = false,
            deviceConnected = true
        )
        assertTrue(reason?.contains("Permissão") == true)
    }

    @Test
    fun evaluateWriteEligibilityBlocksTooLargeImage() {
        val reason = ImageInspector.evaluateWriteEligibility(
            imageSizeBytes = 4096,
            deviceCapacityBytes = 2048,
            imageSupported = true,
            hasPermission = true,
            deviceConnected = true
        )
        assertTrue(reason?.contains("maior") == true)
    }

    @Test
    fun evaluateWriteEligibilityBlocksUnknownCapacity() {
        val reason = ImageInspector.evaluateWriteEligibility(
            imageSizeBytes = 1000,
            deviceCapacityBytes = null,
            imageSupported = true,
            hasPermission = true,
            deviceConnected = true
        )
        assertTrue(reason?.contains("capacidade") == true)
    }

    @Test
    fun evaluateWriteEligibilityAllowsValidCase() {
        val reason = ImageInspector.evaluateWriteEligibility(
            imageSizeBytes = 1000,
            deviceCapacityBytes = 2000,
            imageSupported = true,
            hasPermission = true,
            deviceConnected = true
        )
        assertNull(reason)
    }

    @Test
    fun sha256IsDeterministic() {
        val bytes = "rufus-mobile".toByteArray()
        val h1 = ImageInspector.sha256(ByteArrayInputStream(bytes))
        val h2 = ImageInspector.sha256(ByteArrayInputStream(bytes))
        assertEquals(h1, h2)
        assertEquals(64, h1.length)
    }
}
