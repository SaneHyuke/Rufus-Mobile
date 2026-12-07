package com.rufusmobile.app.writing

import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class IsoEntry(
    val name: String,
    val isDirectory: Boolean,
    val extentLba: Int,
    val size: Int,
    val path: String
)

/**
 * Minimal ISO9660 reader for simple (non-Joliet/Rock Ridge heavy) ISOs.
 * Used for file-copy mode. Not sufficient for all boot scenarios.
 */
class Iso9660Reader(private val input: RandomAccessInput) {

    fun readEntries(): List<IsoEntry> {
        val pvd = ByteArray(2048)
        // Primary Volume Descriptor at logical sector 16
        input.readAt(16L * 2048L, pvd, 0, 2048)
        if (String(pvd, 1, 5, Charsets.US_ASCII) != "CD001") {
            throw IllegalArgumentException("ISO9660 PVD não encontrado.")
        }
        val rootRecord = pvd.copyOfRange(156, 156 + 34)
        val rootExtent = le32(rootRecord, 2)
        val rootSize = le32(rootRecord, 10)
        val out = mutableListOf<IsoEntry>()
        walkDir(rootExtent, rootSize, "", out)
        return out.filter { it.name != "." && it.name != ".." }
    }

    private fun walkDir(extentLba: Int, size: Int, parentPath: String, out: MutableList<IsoEntry>) {
        val data = ByteArray(size)
        input.readAt(extentLba.toLong() * 2048L, data, 0, size)
        var pos = 0
        while (pos < data.size) {
            val len = data[pos].toInt() and 0xFF
            if (len == 0) {
                // move to next sector boundary
                val next = ((pos / 2048) + 1) * 2048
                if (next <= pos) break
                pos = next
                continue
            }
            if (pos + len > data.size) break
            val rec = data.copyOfRange(pos, pos + len)
            val ext = le32(rec, 2)
            val recSize = le32(rec, 10)
            val flags = rec[25].toInt() and 0xFF
            val nameLen = rec[32].toInt() and 0xFF
            val nameRaw = String(rec, 33, nameLen, Charsets.US_ASCII)
            val isDir = (flags and 0x02) != 0
            val clean = cleanName(nameRaw)
            if (clean != "." && clean != "..") {
                val fullPath = if (parentPath.isEmpty()) clean else "$parentPath/$clean"
                out.add(IsoEntry(clean, isDir, ext, recSize, fullPath))
                if (isDir) {
                    walkDir(ext, recSize, fullPath, out)
                }
            }
            pos += len
        }
    }

    private fun cleanName(name: String): String {
        if (name.length == 1 && (name[0].code == 0 || name[0].code == 1)) return if (name[0].code == 0) "." else ".."
        return name.substringBefore(';').trim().trimEnd('.')
    }

    private fun le32(b: ByteArray, off: Int): Int {
        return ByteBuffer.wrap(b, off, 4).order(ByteOrder.LITTLE_ENDIAN).int
    }
}

interface RandomAccessInput {
    fun readAt(position: Long, buffer: ByteArray, offset: Int, length: Int): Int
}
