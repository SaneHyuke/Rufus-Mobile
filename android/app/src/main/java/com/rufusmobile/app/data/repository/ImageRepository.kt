package com.rufusmobile.app.data.repository

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import com.rufusmobile.app.domain.model.ImageInfo
import com.rufusmobile.app.domain.usecase.ImageInspector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class ImageRepository(private val context: Context) {

    suspend fun inspectUri(uri: Uri, persistPermission: Boolean): ImageInfo = withContext(Dispatchers.IO) {
        if (persistPermission) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) {
                // Not fatal; some providers don't support persistable permissions.
            }
        }

        val (name, size) = queryMeta(uri)
        val header = readHeader(uri, 256 * 1024)
        val windowsMarkers = try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                ImageInspector.containsWindowsMarkers(input)
            } ?: false
        } catch (_: Exception) {
            false
        }

        val inspection = ImageInspector.inspect(name, size, header, windowsMarkers)
        ImageInfo(
            uri = uri,
            displayName = name,
            sizeBytes = size,
            kind = inspection.kind,
            detectedTypeLabel = inspection.detectedTypeLabel,
            sha256 = null,
            isWindowsIso = inspection.isWindowsIso,
            warning = inspection.warning,
            supported = inspection.supported
        )
    }

    suspend fun computeSha256(uri: Uri, onProgress: (Long) -> Unit): String = withContext(Dispatchers.IO) {
        context.contentResolver.openInputStream(uri)?.use { input ->
            ImageInspector.sha256(input, onProgress)
        } ?: throw IllegalStateException("Não foi possível abrir a imagem para leitura.")
    }

    private fun queryMeta(uri: Uri): Pair<String, Long> {
        var name = uri.lastPathSegment?.substringAfterLast('/') ?: "imagem"
        var size = -1L
        try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0) name = c.getString(nameIdx) ?: name
                    if (sizeIdx >= 0) size = if (c.isNull(sizeIdx)) -1L else c.getLong(sizeIdx)
                }
            }
        } catch (_: Exception) {
        }
        if (size <= 0) {
            try {
                context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                    if (afd.length > 0) size = afd.length
                }
            } catch (_: Exception) {
            }
        }
        return name to size
    }

    private fun readHeader(uri: Uri, maxBytes: Int): ByteArray {
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val buf = ByteArray(maxBytes)
                var total = 0
                while (total < maxBytes) {
                    val r = input.read(buf, total, maxBytes - total)
                    if (r <= 0) break
                    total += r
                }
                if (total == buf.size) buf else buf.copyOf(total)
            } ?: ByteArray(0)
        } catch (_: Exception) {
            ByteArray(0)
        }
    }
}
