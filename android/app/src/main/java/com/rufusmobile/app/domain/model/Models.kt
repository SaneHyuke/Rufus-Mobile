package com.rufusmobile.app.domain.model

import android.net.Uri

enum class ImageKind {
    ISO,
    IMG,
    UNKNOWN
}

enum class WriteMode(val label: String) {
    DD("DD (imagem bruta)"),
    FAT32_COPY("FAT32 + copiar arquivos (experimental)")
}

enum class WriteStrategy {
    /** Raw byte-for-byte write to the device (DD-like). Safe to implement generically. */
    RAW_DD,
    /** Format FAT32 and copy files (simple ISOs only). */
    FAT32_COPY,
    /** Not implemented: would require partitioning/filesystem handling (e.g. Windows UEFI:NTFS). */
    UNSUPPORTED_WINDOWS_SPECIAL
}

data class ImageInfo(
    val uri: Uri,
    val displayName: String,
    val sizeBytes: Long,
    val kind: ImageKind,
    val detectedTypeLabel: String,
    val sha256: String? = null,
    val isWindowsIso: Boolean = false,
    val warning: String? = null,
    val supported: Boolean = true
)

data class UsbMassStorageDevice(
    val deviceId: Int,
    val deviceName: String,
    val vendorId: Int,
    val productId: Int,
    val manufacturer: String?,
    val product: String?,
    val serialNumber: String?,
    val interfaceId: Int,
    val endpointIn: Int,
    val endpointOut: Int,
    val maxPacketSizeIn: Int,
    val maxPacketSizeOut: Int,
    /** Capacity in bytes, if known from SCSI READ CAPACITY. */
    val capacityBytes: Long? = null,
    /** Logical block size, if known. */
    val blockSize: Int? = null,
    val hasPermission: Boolean = false,
    val isConnected: Boolean = true
) {
    val displayTitle: String
        get() = listOfNotNull(manufacturer?.takeIf { it.isNotBlank() }, product?.takeIf { it.isNotBlank() })
            .joinToString(" ")
            .ifBlank { "Dispositivo USB" }

    val displayId: String
        get() = "VID ${vendorId.toString(16).uppercase().padStart(4, '0')}:" +
            "PID ${productId.toString(16).uppercase().padStart(4, '0')}"

    val capacityLabel: String
        get() = capacityBytes?.let { formatBytes(it) } ?: "Capacidade desconhecida"
}

data class WriteLogLine(val timeMs: Long, val message: String)

sealed class WriteProgressState {
    data object Idle : WriteProgressState()
    data class Preparing(val message: String, val log: List<WriteLogLine> = emptyList()) : WriteProgressState()
    data class Writing(
        val bytesWritten: Long,
        val totalBytes: Long,
        val bytesPerSecond: Long,
        val etaSeconds: Long? = null,
        val log: List<WriteLogLine> = emptyList()
    ) : WriteProgressState() {
        val fraction: Float = if (totalBytes > 0) (bytesWritten.toDouble() / totalBytes).toFloat().coerceIn(0f, 1f) else 0f
        val percent: Int = (fraction * 100).toInt()
    }
    data class Verifying(val bytesRead: Long, val totalBytes: Long, val log: List<WriteLogLine> = emptyList()) : WriteProgressState() {
        val fraction: Float = if (totalBytes > 0) (bytesRead.toDouble() / totalBytes).toFloat().coerceIn(0f, 1f) else 0f
        val percent: Int = (fraction * 100).toInt()
    }
    data class Finished(
        val success: Boolean,
        val message: String,
        val bytesWritten: Long,
        val verification: VerificationResult,
        val log: List<WriteLogLine> = emptyList()
    ) : WriteProgressState()
    data class Error(val message: String, val log: List<WriteLogLine> = emptyList()) : WriteProgressState()
    data class Cancelled(val log: List<WriteLogLine> = emptyList()) : WriteProgressState()
}

enum class VerificationResult { PASSED, FAILED, SKIPPED, NOT_REQUESTED }

data class WriteHistoryEntry(
    val id: String,
    val timestampMs: Long,
    val imageName: String,
    val imageSizeBytes: Long,
    val imageSha256: String?,
    val deviceName: String,
    val deviceCapacityBytes: Long?,
    val success: Boolean,
    val verification: VerificationResult,
    val message: String
)

data class DeviceSelection(
    val deviceId: Int,
    val deviceName: String
)

fun formatBytes(bytes: Long): String {
    if (bytes < 0) return "0 B"
    val kb = 1024.0
    val mb = kb * 1024
    val gb = mb * 1024
    val tb = gb * 1024
    return when {
        bytes >= tb -> String.format(java.util.Locale.US, "%.2f TB", bytes / tb)
        bytes >= gb -> String.format(java.util.Locale.US, "%.2f GB", bytes / gb)
        bytes >= mb -> String.format(java.util.Locale.US, "%.2f MB", bytes / mb)
        bytes >= kb -> String.format(java.util.Locale.US, "%.2f KB", bytes / kb)
        else -> "$bytes B"
    }
}
