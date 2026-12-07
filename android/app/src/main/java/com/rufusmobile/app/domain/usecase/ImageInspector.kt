package com.rufusmobile.app.domain.usecase

import com.rufusmobile.app.domain.model.ImageKind
import com.rufusmobile.app.domain.model.WriteStrategy
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale

data class ImageInspection(
    val kind: ImageKind,
    val detectedTypeLabel: String,
    val isWindowsIso: Boolean,
    val supported: Boolean,
    val warning: String?,
    val strategy: WriteStrategy
)

object ImageInspector {

    private val ISO_SIGNATURE = "CD001".toByteArray(Charsets.US_ASCII)
    // Common offsets for ISO9660 volume descriptors: 32768 + 1 (for "CD001")
    private val ISO_DESCRIPTOR_OFFSETS = listOf(32769L, 34817L, 36865L)

    fun inspect(
        fileName: String,
        sizeBytes: Long,
        header: ByteArray,
        windowsMarkersFound: Boolean
    ): ImageInspection {
        val nameLower = fileName.lowercase(Locale.ROOT)
        val extIso = nameLower.endsWith(".iso")
        val extImg = nameLower.endsWith(".img") || nameLower.endsWith(".raw") || nameLower.endsWith(".dd")
        val hasIsoSig = hasIso9660Signature(header)
        val hasMbrSig = hasMbrSignature(header)

        val kind = when {
            hasIsoSig -> ImageKind.ISO
            extIso && sizeBytes > 0 -> ImageKind.ISO // name hint, but we still mark uncertain in label
            extImg || hasMbrSig -> ImageKind.IMG
            else -> ImageKind.UNKNOWN
        }

        val isWindows = kind == ImageKind.ISO && windowsMarkersFound

        val (supported, strategy, warning, label) = when {
            kind == ImageKind.ISO && isWindows -> {
                Quad(
                    supported = true,
                    strategy = WriteStrategy.RAW_DD,
                    warning = "Esta imagem parece ser um ISO do Windows. A gravação bruta (DD) pode não iniciar em todos os firmwares. Modos especiais (UEFI:NTFS/particionamento) não estão implementados; a unidade pode não ficar inicializável.",
                    label = "ISO do Windows (gravação bruta)"
                )
            }
            kind == ImageKind.ISO && hasIsoSig -> {
                Quad(true, WriteStrategy.RAW_DD, null, "Imagem ISO (híbrida/bruta)")
            }
            kind == ImageKind.ISO -> {
                Quad(true, WriteStrategy.RAW_DD, "Assinatura ISO9660 não confirmada no cabeçalho; verifique se a imagem está íntegra.", "Imagem ISO")
            }
            kind == ImageKind.IMG -> {
                Quad(true, WriteStrategy.RAW_DD, null, "Imagem de disco (bruta)")
            }
            else -> {
                Quad(false, WriteStrategy.UNSUPPORTED_WINDOWS_SPECIAL, "Formato não reconhecido. Use imagens .iso ou .img para gravação bruta.", "Formato não suportado")
            }
        }

        return ImageInspection(
            kind = kind,
            detectedTypeLabel = label,
            isWindowsIso = isWindows,
            supported = supported && sizeBytes > 0,
            warning = if (sizeBytes <= 0) "Arquivo vazio ou tamanho desconhecido." else warning,
            strategy = strategy
        )
    }

    fun hasIso9660Signature(header: ByteArray): Boolean {
        for (offset in ISO_DESCRIPTOR_OFFSETS) {
            val i = offset.toInt()
            if (i + ISO_SIGNATURE.size <= header.size) {
                var match = true
                for (j in ISO_SIGNATURE.indices) {
                    if (header[i + j] != ISO_SIGNATURE[j]) { match = false; break }
                }
                if (match) return true
            }
        }
        return false
    }

    fun hasMbrSignature(header: ByteArray): Boolean {
        return header.size >= 512 && header[510] == 0x55.toByte() && header[511] == 0xAA.toByte()
    }

    /**
     * Scan a stream (up to [maxBytes]) for Windows-install markers.
     * This is heuristic: looks for ASCII tokens common in Windows ISOs.
     */
    fun containsWindowsMarkers(input: InputStream, maxBytes: Long = 4L * 1024 * 1024): Boolean {
        val markers = listOf(
            "install.wim", "install.esd", "bootmgr.efi", "sources\\install",
            "WINDOWS/BOOT", "efi/microsoft"
        ).map { it.lowercase(Locale.ROOT).toByteArray(Charsets.US_ASCII) }

        val buffer = ByteArray(64 * 1024)
        val tail = ByteArray(256) // keep overlap for markers across chunks
        var tailLen = 0
        var remaining = maxBytes
        while (remaining > 0) {
            val toRead = minOf(buffer.size.toLong(), remaining).toInt()
            val read = input.read(buffer, 0, toRead)
            if (read <= 0) break
            remaining -= read

            // Search in tail + current chunk
            val combined = if (tailLen > 0) tail.copyOf(tailLen) + buffer.copyOf(read) else buffer.copyOf(read)
            val hay = combined.toAsciiLower()
            for (marker in markers) {
                if (indexOf(hay, marker) >= 0) return true
            }
            // keep tail
            tailLen = minOf(255, read)
            System.arraycopy(buffer, read - tailLen, tail, 0, tailLen)
        }
        return false
    }

    private fun ByteArray.toAsciiLower(): ByteArray {
        val out = ByteArray(size)
        for (i in indices) {
            val b = this[i].toInt() and 0xFF
            out[i] = (if (b in 65..90) b + 32 else b).toByte()
        }
        return out
    }

    private fun indexOf(haystack: ByteArray, needle: ByteArray): Int {
        if (needle.isEmpty() || needle.size > haystack.size) return -1
        outer@ for (i in 0..(haystack.size - needle.size)) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }

    fun sha256(input: InputStream, onProgress: ((bytesRead: Long) -> Unit)? = null): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(128 * 1024)
        var total = 0L
        while (true) {
            val r = input.read(buf)
            if (r <= 0) break
            md.update(buf, 0, r)
            total += r
            onProgress?.invoke(total)
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun evaluateWriteEligibility(
        imageSizeBytes: Long,
        deviceCapacityBytes: Long?,
        imageSupported: Boolean,
        hasPermission: Boolean,
        deviceConnected: Boolean
    ): String? {
        if (!imageSupported) return "A imagem selecionada não é suportada para gravação segura."
        if (imageSizeBytes <= 0) return "O tamanho da imagem é inválido."
        if (!deviceConnected) return "Nenhuma unidade USB conectada."
        if (!hasPermission) return "Permissão USB necessária para a unidade selecionada."
        if (deviceCapacityBytes == null) return "Não foi possível determinar a capacidade da unidade. A gravação foi bloqueada por segurança."
        if (deviceCapacityBytes <= 0) return "A capacidade da unidade é inválida."
        if (imageSizeBytes > deviceCapacityBytes) {
            return "A imagem é maior que a unidade USB."
        }
        return null
    }

    private data class Quad(
        val supported: Boolean,
        val strategy: WriteStrategy,
        val warning: String?,
        val label: String
    )
}
