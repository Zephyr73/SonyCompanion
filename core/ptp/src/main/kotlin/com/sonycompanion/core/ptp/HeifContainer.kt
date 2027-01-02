package com.sonycompanion.core.ptp

import java.nio.ByteBuffer

/** What [HeifContainer.parse] could read from the ISO-BMFF `meta` box without decoding any pixels. */
data class HeifInfo(
    /** Raw TIFF payload (starts with `II*\0` / `MM\0*`) of the `Exif` item, or `null` if absent or truncated. */
    val exifTiff: ByteArray?,
    /** Primary item width (`ispe`) in pixels before `irot`, or 0 if unknown. */
    val width: Int,
    /** Primary item height (`ispe`) in pixels before `irot`, or 0 if unknown. */
    val height: Int,
    /** Primary item `irot` rotation in quarter turns (counter-clockwise), 0..3. */
    val rotationQuarterTurns: Int,
    /** HEVC `chroma_format_idc` from the primary item's (or its `dimg` tile's) `hvcC`, or [CHROMA_UNKNOWN]. */
    val chromaFormat: Int = CHROMA_UNKNOWN,
) {
    /** Displayed width after applying [rotationQuarterTurns]. */
    val displayWidth: Int get() = if (rotationQuarterTurns % 2 == 1) height else width

    /** Displayed height after applying [rotationQuarterTurns]. */
    val displayHeight: Int get() = if (rotationQuarterTurns % 2 == 1) width else height

    /** True when the primary image uses 4:2:2 chroma subsampling. */
    val is422: Boolean get() = chromaFormat == CHROMA_422

    companion object {
        const val CHROMA_UNKNOWN = -1
        const val CHROMA_MONOCHROME = 0
        const val CHROMA_420 = 1
        const val CHROMA_422 = 2
        const val CHROMA_444 = 3
    }
}

/**
 * Minimal, decoder-free ISO-BMFF (HEIF) reader. Sony 4:2:2 10-bit HIF files cannot be opened by
 * Android's `MediaMetadataRetriever` / HEVC decoders on most phones, so EXIF and dimensions are
 * read straight from `meta` (`pitm`, `iinf`, `iloc`, `iprp`). Works on a truncated file prefix as
 * long as `meta` and the `Exif` item bytes are inside it.
 */
object HeifContainer {

    private val HEIF_BRANDS = setOf("heic", "heix", "hevc", "hevx", "heim", "heis", "mif1", "msf1", "avif")
    private const val HVCC_CHROMA_OFFSET = 16
    private const val HVCC_MIN_BYTES = 23

    private class Box(val type: String, val start: Int, val payload: Int, val end: Int)

    private class Item(val id: Int, val type: String)

    private class Extent(val offset: Long, val length: Long)

    fun isHeif(bytes: ByteArray): Boolean {
        if (bytes.size < 12 || String(bytes, 4, 4, Charsets.ISO_8859_1) != "ftyp") return false
        val end = minOf(bytes.size.toLong(), readU32(bytes, 0).let { if (it < 16) 16 else it }).toInt()
        var p = 8
        while (p + 4 <= end) {
            if (String(bytes, p, 4, Charsets.ISO_8859_1).lowercase() in HEIF_BRANDS) return true
            p += 4
        }
        return false
    }

    fun parse(bytes: ByteArray): HeifInfo? = runCatching {
        if (!isHeif(bytes)) return@runCatching null
        val meta = boxes(bytes, 0, bytes.size).firstOrNull { it.type == "meta" } ?: return@runCatching null
        val children = boxes(bytes, meta.payload + 4, meta.end) // meta is a FullBox
        val primary = children.firstOrNull { it.type == "pitm" }?.let { readPrimaryId(bytes, it) }
        val items = children.firstOrNull { it.type == "iinf" }?.let { readItems(bytes, it) }.orEmpty()
        val locations = children.firstOrNull { it.type == "iloc" }?.let { readLocations(bytes, it) }.orEmpty()
        val derivedRefs = children.firstOrNull { it.type == "iref" }?.let { readDerivedImageRefs(bytes, it) }.orEmpty()

        val exifItem = items.firstOrNull { it.type == "Exif" }
        val exifTiff = exifItem?.let { extractExif(bytes, locations[it.id]) }

        var width = 0
        var height = 0
        var quarterTurns = 0
        var chromaFormat = HeifInfo.CHROMA_UNKNOWN
        val iprp = children.firstOrNull { it.type == "iprp" }
        if (iprp != null && primary != null) {
            val props = boxes(bytes, iprp.payload, iprp.end)
            val ipco = props.firstOrNull { it.type == "ipco" }
            val ipma = props.firstOrNull { it.type == "ipma" }
            if (ipco != null && ipma != null) {
                val propertyBoxes = boxes(bytes, ipco.payload, ipco.end)
                val associations = readAssociations(bytes, ipma)
                for (index in associations[primary].orEmpty()) {
                    val box = propertyBoxes.getOrNull(index - 1) ?: continue
                    when (box.type) {
                        "ispe" -> if (box.end - box.payload >= 12) {
                            width = readU32(bytes, box.payload + 4).toInt()
                            height = readU32(bytes, box.payload + 8).toInt()
                        }
                        "irot" -> if (box.end - box.payload >= 1) quarterTurns = bytes[box.payload].toInt() and 3
                    }
                }
                chromaFormat = readPrimaryChromaFormat(bytes, primary, derivedRefs, associations, propertyBoxes)
            }
        }
        if (exifTiff == null && width <= 0 && height <= 0 && chromaFormat == HeifInfo.CHROMA_UNKNOWN) {
            null
        } else {
            HeifInfo(exifTiff, width, height, quarterTurns, chromaFormat)
        }
    }.getOrNull()

    private fun boxes(b: ByteArray, from: Int, to: Int): List<Box> {
        val out = ArrayList<Box>()
        var p = from
        val limit = minOf(to, b.size)
        while (p + 8 <= limit) {
            var size = readU32(b, p)
            var header = 8
            if (size == 1L) {
                if (p + 16 > limit) break
                size = ByteBuffer.wrap(b, p + 8, 8).long
                header = 16
            } else if (size == 0L) {
                size = (limit - p).toLong()
            }
            if (size < header || size > limit.toLong() - p) break
            val end = (p + size).toInt()
            out += Box(String(b, p + 4, 4, Charsets.ISO_8859_1), p, p + header, end)
            p = end
        }
        return out
    }

    private fun readPrimaryId(b: ByteArray, box: Box): Int =
        if (b[box.payload].toInt() == 0) readU16(b, box.payload + 4) else readU32(b, box.payload + 4).toInt()

    private fun readItems(b: ByteArray, iinf: Box): List<Item> {
        val version = b[iinf.payload].toInt()
        val start = iinf.payload + 4 + if (version == 0) 2 else 4
        return boxes(b, start, iinf.end).filter { it.type == "infe" }.mapNotNull { infe ->
            val v = b[infe.payload].toInt()
            if (v < 2) return@mapNotNull null
            val idSize = if (v == 2) 2 else 4
            val id = if (v == 2) readU16(b, infe.payload + 4) else readU32(b, infe.payload + 4).toInt()
            val typeAt = infe.payload + 4 + idSize + 2
            if (typeAt + 4 > infe.end) null else Item(id, String(b, typeAt, 4, Charsets.ISO_8859_1))
        }
    }

    private fun readLocations(b: ByteArray, iloc: Box): Map<Int, List<Extent>> {
        var p = iloc.payload
        val version = b[p].toInt()
        p += 4
        val sizes = readU16(b, p)
        p += 2
        val offsetSize = (sizes shr 12) and 0xF
        val lengthSize = (sizes shr 8) and 0xF
        val baseSize = (sizes shr 4) and 0xF
        val indexSize = if (version == 1 || version == 2) sizes and 0xF else 0
        val count = if (version < 2) readU16(b, p).also { p += 2 } else readU32(b, p).toInt().also { p += 4 }
        val result = HashMap<Int, List<Extent>>()
        repeat(count) {
            val id = if (version < 2) readU16(b, p).also { p += 2 } else readU32(b, p).toInt().also { p += 4 }
            var method = 0
            if (version == 1 || version == 2) {
                method = readU16(b, p) and 0xF
                p += 2
            }
            p += 2 // data_reference_index
            val base = readN(b, p, baseSize).also { p += baseSize }
            val extentCount = readU16(b, p).also { p += 2 }
            val extents = ArrayList<Extent>()
            repeat(extentCount) {
                if (indexSize > 0) p += indexSize
                val off = readN(b, p, offsetSize).also { p += offsetSize }
                val len = readN(b, p, lengthSize).also { p += lengthSize }
                if (method == 0) extents += Extent(base + off, len)
            }
            if (method == 0) result[id] = extents
        }
        return result
    }

    private fun readDerivedImageRefs(b: ByteArray, iref: Box): Map<Int, List<Int>> {
        if (iref.end - iref.payload < 4) return emptyMap()
        val version = b[iref.payload].toInt() and 0xFF
        val idSize = if (version == 0) 2 else 4
        val out = HashMap<Int, MutableList<Int>>()
        for (ref in boxes(b, iref.payload + 4, iref.end)) {
            if (ref.type != "dimg") continue
            var p = ref.payload
            if (p + idSize + 2 > ref.end) continue
            val fromId = if (version == 0) {
                readU16(b, p).also { p += 2 }
            } else {
                readU32(b, p).toInt().also { p += 4 }
            }
            val count = readU16(b, p)
            p += 2
            val safeCount = minOf(count, (ref.end - p) / idSize)
            val targets = out.getOrPut(fromId) { ArrayList(safeCount) }
            repeat(safeCount) {
                val toId = if (version == 0) {
                    readU16(b, p).also { p += 2 }
                } else {
                    readU32(b, p).toInt().also { p += 4 }
                }
                targets += toId
            }
        }
        return out
    }

    private fun readPrimaryChromaFormat(
        bytes: ByteArray,
        primary: Int,
        derivedRefs: Map<Int, List<Int>>,
        associations: Map<Int, List<Int>>,
        propertyBoxes: List<Box>,
    ): Int {
        val candidates = listOf(primary) + derivedRefs[primary].orEmpty()
        for (itemId in candidates) {
            val chroma = readItemChromaFormat(bytes, associations[itemId].orEmpty(), propertyBoxes)
            if (chroma != HeifInfo.CHROMA_UNKNOWN) return chroma
        }
        return HeifInfo.CHROMA_UNKNOWN
    }

    private fun readItemChromaFormat(
        bytes: ByteArray,
        indices: List<Int>,
        propertyBoxes: List<Box>,
    ): Int {
        for (index in indices) {
            val box = propertyBoxes.getOrNull(index - 1) ?: continue
            if (box.type == "hvcC" && box.end - box.payload >= HVCC_MIN_BYTES) {
                return bytes[box.payload + HVCC_CHROMA_OFFSET].toInt() and 0x03
            }
        }
        return HeifInfo.CHROMA_UNKNOWN
    }

    private fun readAssociations(b: ByteArray, ipma: Box): Map<Int, List<Int>> {
        var p = ipma.payload
        val version = b[p].toInt()
        val wide = (b[p + 3].toInt() and 1) != 0
        p += 4
        val entries = readU32(b, p).toInt()
        p += 4
        val out = HashMap<Int, List<Int>>()
        repeat(entries) {
            val id = if (version < 1) readU16(b, p).also { p += 2 } else readU32(b, p).toInt().also { p += 4 }
            val n = b[p++].toInt() and 0xFF
            val list = ArrayList<Int>(n)
            repeat(n) {
                if (wide) {
                    list += readU16(b, p) and 0x7FFF
                    p += 2
                } else {
                    list += b[p++].toInt() and 0x7F
                }
            }
            out[id] = list
        }
        return out
    }

    private fun extractExif(b: ByteArray, extents: List<Extent>?): ByteArray? {
        val extent = extents?.singleOrNull() ?: return null
        if (extent.length < 12 || extent.offset + extent.length > b.size) return null
        val start = extent.offset.toInt()
        val tiffOffset = readU32(b, start).toInt()
        val tiffStart = start + 4 + tiffOffset
        val end = start + extent.length.toInt()
        if (tiffOffset < 0 || tiffStart + 8 > end) return null
        return b.copyOfRange(tiffStart, end)
    }

    private fun readU16(b: ByteArray, p: Int): Int = ((b[p].toInt() and 0xFF) shl 8) or (b[p + 1].toInt() and 0xFF)

    private fun readU32(b: ByteArray, p: Int): Long =
        ((readU16(b, p).toLong()) shl 16) or readU16(b, p + 2).toLong()

    private fun readN(b: ByteArray, p: Int, n: Int): Long {
        var v = 0L
        for (i in 0 until n) v = (v shl 8) or (b[p + i].toLong() and 0xFF)
        return v
    }
}
