package com.ishot.app.storage

import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Preserves Ultra HDR / ProXDR Gainmap (secondary JPEG image appended after primary EOI)
 * and keeps the APP2 MPF (Multi-Picture Format) offset valid after ExifInterface edits.
 */
object UltraHdrExifHelper {
    private const val TAG = "iShotUltraHdr"

    data class SplitJpeg(
        val primaryEndOffset: Int,
        val gainmapTail: ByteArray?
    )

    /**
     * Parses top-level JPEG markers of the primary image and locates the exact byte offset
     * right after its EOI (0xFF 0xD9). If additional bytes (the Gainmap JPEG starting with FF D8)
     * exist after EOI, returns them as [SplitJpeg.gainmapTail].
     */
    fun extractGainmapTail(jpegBytes: ByteArray): SplitJpeg {
        val primaryEnd = findPrimaryJpegEnd(jpegBytes)
        if (primaryEnd in 1 until jpegBytes.size) {
            val tailLen = jpegBytes.size - primaryEnd
            if (tailLen > 4 &&
                (jpegBytes[primaryEnd].toInt() and 0xFF) == 0xFF &&
                (jpegBytes[primaryEnd + 1].toInt() and 0xFF) == 0xD8
            ) {
                return SplitJpeg(primaryEnd, jpegBytes.copyOfRange(primaryEnd, jpegBytes.size))
            }
        }
        return SplitJpeg(jpegBytes.size, null)
    }

    /**
     * After ExifInterface.saveAttributes() modifies [file], ensures the original [gainmapTail]
     * is still attached at the end of the primary image and updates the APP2 MPF secondary image
     * offset & size so Android Ultra HDR / ColorOS ProXDR decodes the Gainmap cleanly.
     */
    fun restoreGainmapAndFixMpf(file: File, gainmapTail: ByteArray): Boolean {
        val edited = file.readBytes()
        val newPrimaryEnd = findPrimaryJpegEnd(edited)
        if (newPrimaryEnd <= 0) {
            Log.w(TAG, "Could not locate primary JPEG EOI after ExifInterface edit")
            return false
        }

        // Rebuild full bytes: edited primary image + original untouched Gainmap JPEG tail
        val combined = ByteArrayOutputStream(newPrimaryEnd + gainmapTail.size).apply {
            write(edited, 0, newPrimaryEnd)
            write(gainmapTail)
        }.toByteArray()

        // Patch MPF APP2 offset for secondary image (index 1) relative to MPF TIFF header
        val patched = patchMpfSecondaryImageOffset(combined, newPrimaryEnd, gainmapTail.size)
        file.writeBytes(combined)
        Log.i(TAG, "UltraHDR tail preserved: primaryEnd=$newPrimaryEnd tail=${gainmapTail.size} mpfPatched=$patched")
        return patched
    }

    private fun findPrimaryJpegEnd(data: ByteArray): Int {
        if (data.size < 4) return -1
        if ((data[0].toInt() and 0xFF) != 0xFF || (data[1].toInt() and 0xFF) != 0xD8) return -1

        var i = 2
        while (i + 1 < data.size) {
            if ((data[i].toInt() and 0xFF) != 0xFF) {
                i++
                continue
            }
            while (i < data.size && (data[i].toInt() and 0xFF) == 0xFF) {
                i++
            }
            if (i >= data.size) break
            val marker = data[i].toInt() and 0xFF
            i++

            when (marker) {
                0xD9 -> return i // EOI
                0xD8, 0x01, in 0xD0..0xD7 -> continue // Standalone markers without length
                0xDA -> {
                    // SOS: skip header, then scan entropy-coded data for real EOI (FF D9)
                    if (i + 1 >= data.size) return -1
                    val segLen = ((data[i].toInt() and 0xFF) shl 8) or (data[i + 1].toInt() and 0xFF)
                    i += segLen
                    while (i + 1 < data.size) {
                        if ((data[i].toInt() and 0xFF) == 0xFF) {
                            val next = data[i + 1].toInt() and 0xFF
                            if (next == 0x00 || next in 0xD0..0xD7) {
                                i += 2
                                continue
                            }
                            if (next == 0xD9) {
                                return i + 2
                            }
                            if (next == 0xFF) {
                                i++
                                continue
                            }
                        }
                        i++
                    }
                    return -1
                }
                else -> {
                    if (i + 1 >= data.size) return -1
                    val segLen = ((data[i].toInt() and 0xFF) shl 8) or (data[i + 1].toInt() and 0xFF)
                    if (segLen < 2 || i + segLen > data.size) return -1
                    i += segLen
                }
            }
        }
        return -1
    }

    /**
     * Locates APP2 "MPF\0" segment inside primary JPEG and updates MP Entry #1 (Gainmap)
     * size and offset (= primaryEnd - mpfTiffStart).
     */
    private fun patchMpfSecondaryImageOffset(data: ByteArray, primaryEnd: Int, gainmapSize: Int): Boolean {
        var i = 2
        while (i + 4 < primaryEnd) {
            if ((data[i].toInt() and 0xFF) != 0xFF) {
                i++
                continue
            }
            val marker = data[i + 1].toInt() and 0xFF
            if (marker == 0xDA || marker == 0xD9) break
            if (marker == 0xD8 || marker == 0x01 || marker in 0xD0..0xD7) {
                i += 2
                continue
            }
            val segLen = ((data[i + 2].toInt() and 0xFF) shl 8) or (data[i + 3].toInt() and 0xFF)
            if (segLen < 2 || i + 2 + segLen > primaryEnd) break

            if (marker == 0xE2 && segLen > 12) {
                val payloadStart = i + 4
                if (data[payloadStart] == 'M'.code.toByte() &&
                    data[payloadStart + 1] == 'P'.code.toByte() &&
                    data[payloadStart + 2] == 'F'.code.toByte() &&
                    data[payloadStart + 3] == 0.toByte()
                ) {
                    val tiffStart = payloadStart + 4
                    return patchMpfTiff(data, tiffStart, i + 2 + segLen, primaryEnd, gainmapSize)
                }
            }
            i += 2 + segLen
        }
        return false
    }

    private fun patchMpfTiff(
        data: ByteArray,
        tiffStart: Int,
        segEnd: Int,
        primaryEnd: Int,
        gainmapSize: Int
    ): Boolean {
        if (tiffStart + 8 > segEnd) return false
        val isLittleEndian = data[tiffStart] == 'I'.code.toByte() && data[tiffStart + 1] == 'I'.code.toByte()
        val isBigEndian = data[tiffStart] == 'M'.code.toByte() && data[tiffStart + 1] == 'M'.code.toByte()
        if (!isLittleEndian && !isBigEndian) return false

        val ifdOffset = readUInt32(data, tiffStart + 4, isLittleEndian)
        val ifdPos = tiffStart + ifdOffset
        if (ifdPos + 2 > segEnd) return false

        val entryCount = readUInt16(data, ifdPos, isLittleEndian)
        var mpEntryOffsetRel = -1
        var mpEntryCountBytes = 0

        for (idx in 0 until entryCount) {
            val ePos = ifdPos + 2 + idx * 12
            if (ePos + 12 > segEnd) break
            val tag = readUInt16(data, ePos, isLittleEndian)
            if (tag == 0xB002) { // MPEntry
                mpEntryCountBytes = readUInt32(data, ePos + 4, isLittleEndian)
                mpEntryOffsetRel = readUInt32(data, ePos + 8, isLittleEndian)
                break
            }
        }

        if (mpEntryOffsetRel < 0 || mpEntryCountBytes < 32) return false
        val mpEntriesPos = tiffStart + mpEntryOffsetRel
        // Entry 0 (bytes 0..15): Primary image -> update size (bytes 4..7)
        // Entry 1 (bytes 16..31): Gainmap image -> update size (bytes 20..23) & offset (bytes 24..27)
        if (mpEntriesPos + 32 > segEnd) return false

        val gainmapRelOffset = primaryEnd - tiffStart
        if (gainmapRelOffset <= 0) return false

        writeUInt32(data, mpEntriesPos + 4, primaryEnd, isLittleEndian)
        writeUInt32(data, mpEntriesPos + 16 + 4, gainmapSize, isLittleEndian)
        writeUInt32(data, mpEntriesPos + 16 + 8, gainmapRelOffset, isLittleEndian)
        return true
    }

    private fun readUInt16(data: ByteArray, offset: Int, le: Boolean): Int {
        val b0 = data[offset].toInt() and 0xFF
        val b1 = data[offset + 1].toInt() and 0xFF
        return if (le) (b1 shl 8) or b0 else (b0 shl 8) or b1
    }

    private fun readUInt32(data: ByteArray, offset: Int, le: Boolean): Int {
        val b0 = data[offset].toInt() and 0xFF
        val b1 = data[offset + 1].toInt() and 0xFF
        val b2 = data[offset + 2].toInt() and 0xFF
        val b3 = data[offset + 3].toInt() and 0xFF
        return if (le) {
            (b3 shl 24) or (b2 shl 16) or (b1 shl 8) or b0
        } else {
            (b0 shl 24) or (b1 shl 16) or (b2 shl 8) or b3
        }
    }

    private fun writeUInt32(data: ByteArray, offset: Int, value: Int, le: Boolean) {
        if (le) {
            data[offset] = (value and 0xFF).toByte()
            data[offset + 1] = ((value ushr 8) and 0xFF).toByte()
            data[offset + 2] = ((value ushr 16) and 0xFF).toByte()
            data[offset + 3] = ((value ushr 24) and 0xFF).toByte()
        } else {
            data[offset] = ((value ushr 24) and 0xFF).toByte()
            data[offset + 1] = ((value ushr 16) and 0xFF).toByte()
            data[offset + 2] = ((value ushr 8) and 0xFF).toByte()
            data[offset + 3] = (value and 0xFF).toByte()
        }
    }
}
