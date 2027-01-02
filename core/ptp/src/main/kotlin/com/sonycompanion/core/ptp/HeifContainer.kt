package com.sonycompanion.core.ptp

import java.io.ByteArrayOutputStream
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

/** Location and codec/color metadata for an embedded `hvc1` HEIF preview item. */
data class HeifPreviewLocation(
    val width: Int,
    val height: Int,
    val offset: Long,
    val length: Long,
    val hvcc: ByteArray,
    val rotationQuarterTurns: Int,
    val colorPrimaries: Int = DEFAULT_COLOR_PRIMARIES_BT709,
    val transferCharacteristics: Int = DEFAULT_TRANSFER_SRGB,
    val matrixCoefficients: Int = HeifContainer.DEFAULT_MATRIX_BT601,
    val fullRange: Boolean = true,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is HeifPreviewLocation) return false
        return width == other.width &&
            height == other.height &&
            offset == other.offset &&
            length == other.length &&
            hvcc.contentEquals(other.hvcc) &&
            rotationQuarterTurns == other.rotationQuarterTurns &&
            colorPrimaries == other.colorPrimaries &&
            transferCharacteristics == other.transferCharacteristics &&
            matrixCoefficients == other.matrixCoefficients &&
            fullRange == other.fullRange
    }

    override fun hashCode(): Int {
        var result = width
        result = 31 * result + height
        result = 31 * result + offset.hashCode()
        result = 31 * result + length.hashCode()
        result = 31 * result + hvcc.contentHashCode()
        result = 31 * result + rotationQuarterTurns
        result = 31 * result + colorPrimaries
        result = 31 * result + transferCharacteristics
        result = 31 * result + matrixCoefficients
        result = 31 * result + fullRange.hashCode()
        return result
    }

    companion object {
        const val DEFAULT_COLOR_PRIMARIES_BT709 = 1
        const val DEFAULT_TRANSFER_SRGB = 13
    }
}

/** Extracted preview item metadata plus concatenated bitstream sample bytes. */
data class HeifPreviewPayload(
    val location: HeifPreviewLocation,
    val sampleBytes: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is HeifPreviewPayload) return false
        return location == other.location && sampleBytes.contentEquals(other.sampleBytes)
    }

    override fun hashCode(): Int = 31 * location.hashCode() + sampleBytes.contentHashCode()
}

/**
 * Minimal ISO-BMFF (HEIF) reader and single-item preview wrapper. Sony 4:2:2/4:2:0 10-bit HIF files
 * cannot be opened by Android's `MediaMetadataRetriever` / HEVC decoders on most phones, so EXIF,
 * dimensions, and preview item locations are read straight from `meta` (`pitm`, `iinf`, `iloc`,
 * `iref`, `iprp`). Works on a truncated file prefix as long as `meta` (and `Exif`, if needed) fit.
 */
object HeifContainer {

    private val HEIF_BRANDS = setOf("heic", "heix", "hevc", "hevx", "heim", "heis", "mif1", "msf1", "avif")
    private const val HVCC_CHROMA_OFFSET = 16
    private const val HVCC_MIN_BYTES = 23

    const val MAX_BOXES = 512
    const val MAX_PREVIEW_DIM = 2048
    const val MAX_PREVIEW_PIXELS = 2_500_000L
    const val MIN_SCREENNAIL_EDGE = 640
    const val MAX_HVCC_BYTES = 65_536
    const val MAX_PREVIEW_PAYLOAD_BYTES = 4 * 1024 * 1024
    const val DEFAULT_MATRIX_BT601 = 5

    private const val MIN_PREVIEW_SAMPLE_BYTES = 4L

    private class Box(val type: String, val start: Int, val payload: Int, val end: Int)

    private class Item(val id: Int, val type: String)

    private class Extent(val offset: Long, val length: Long)

    private class ItemRefs(
        val dimgFromTo: Map<Int, List<Int>>,
        val thmbToFrom: Map<Int, List<Int>>,
    )

    private class Nclx(
        val primaries: Int,
        val transfer: Int,
        val matrix: Int,
        val fullRange: Boolean,
    )

    private class ParsedMeta(
        val primary: Int?,
        val items: List<Item>,
        val locations: Map<Int, List<Extent>>,
        val refs: ItemRefs,
        val associations: Map<Int, List<Int>>,
        val propertyBoxes: List<Box>,
    )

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
        val meta = parseMeta(bytes) ?: return@runCatching null
        val exifItem = meta.items.firstOrNull { it.type == "Exif" }
        val exifTiff = exifItem?.let { extractExif(bytes, meta.locations[it.id]) }

        var width = 0
        var height = 0
        var quarterTurns = 0
        var chromaFormat = HeifInfo.CHROMA_UNKNOWN
        val primary = meta.primary
        if (primary != null && meta.propertyBoxes.isNotEmpty()) {
            for (index in meta.associations[primary].orEmpty()) {
                val box = meta.propertyBoxes.getOrNull(index - 1) ?: continue
                when (box.type) {
                    "ispe" -> if (box.end - box.payload >= 12) {
                        width = readU32(bytes, box.payload + 4).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                        height = readU32(bytes, box.payload + 8).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                    }
                    "irot" -> if (box.end - box.payload >= 1) quarterTurns = bytes[box.payload].toInt() and 3
                }
            }
            chromaFormat = readPrimaryChromaFormat(bytes, primary, meta.refs.dimgFromTo, meta.associations, meta.propertyBoxes)
        }
        if (exifTiff == null && width <= 0 && height <= 0 && chromaFormat == HeifInfo.CHROMA_UNKNOWN) {
            null
        } else {
            HeifInfo(exifTiff, width, height, quarterTurns, chromaFormat)
        }
    }.getOrNull()

    /**
     * Parses preview item metadata (offset, length, `hvcC`, `ispe`, `irot`, `colr`) from a HEIF header
     * prefix without requiring the preview bitstream bytes themselves to be present.
     *
     * Prefers the largest `hvc1` `thmb` item with `max(w, h) >= 640`, `<= 2048`, and `<= 2.5M` pixels.
     * Falls back to the primary item only when it is `hvc1` (never `grid`) and fits those bounds.
     * Requires a single `iloc` `method == 0` extent with length in `4..4MB`.
     */
    fun parsePreviewLocation(bytes: ByteArray): HeifPreviewLocation? = runCatching {
        val meta = parseMeta(bytes) ?: return@runCatching null
        val (item, extents) = selectPreviewCandidate(bytes, meta) ?: return@runCatching null
        val single = extents.singleOrNull() ?: return@runCatching null
        if (single.offset < 0L || single.length !in MIN_PREVIEW_SAMPLE_BYTES..MAX_PREVIEW_PAYLOAD_BYTES.toLong()) {
            return@runCatching null
        }
        buildPreviewLocation(bytes, meta, item, single.offset, single.length)
    }.getOrNull()

    /**
     * Extracts preview item metadata and concatenated sample bytes from a complete or single-item HEIF.
     * Supports 1 or more `iloc` `method == 0` extents as long as all lie within [bytes] and the total
     * sample size is in `4..4MB`.
     */
    fun extractPreviewPayload(bytes: ByteArray): HeifPreviewPayload? = runCatching {
        val meta = parseMeta(bytes) ?: return@runCatching null
        val (item, extents) = selectPreviewCandidate(bytes, meta) ?: return@runCatching null
        if (extents.isEmpty()) return@runCatching null
        var totalLen = 0L
        for (ext in extents) {
            if (ext.offset < 0L || ext.length < 0L) return@runCatching null
            if (ext.offset > bytes.size.toLong() - ext.length) return@runCatching null
            if (ext.length > MAX_PREVIEW_PAYLOAD_BYTES.toLong() - totalLen) return@runCatching null
            totalLen += ext.length
        }
        if (totalLen !in MIN_PREVIEW_SAMPLE_BYTES..MAX_PREVIEW_PAYLOAD_BYTES.toLong()) return@runCatching null
        val location = buildPreviewLocation(bytes, meta, item, extents.first().offset, totalLen)
            ?: return@runCatching null
        val sampleBytes = if (extents.size == 1) {
            val ext = extents[0]
            bytes.copyOfRange(ext.offset.toInt(), (ext.offset + ext.length).toInt())
        } else {
            val out = ByteArrayOutputStream(totalLen.toInt())
            for (ext in extents) {
                out.write(bytes, ext.offset.toInt(), ext.length.toInt())
            }
            out.toByteArray()
        }
        HeifPreviewPayload(location, sampleBytes)
    }.getOrNull()

    /**
     * Wraps a single `hvc1` preview bitstream and its metadata into a minimal, self-contained HEIF
     * container so callers can pass a single [ByteArray] through the viewer/cache pipeline.
     */
    fun wrapSingleItemHeif(loc: HeifPreviewLocation, sampleBytes: ByteArray): ByteArray {
        val ftyp = box("ftyp") {
            writeAscii("mif1")
            writeU32(0)
            writeAscii("mif1")
            writeAscii("heic")
        }

        val hdlr = fullBox("hdlr", version = 0, flags = 0) {
            writeU32(0) // pre_defined
            writeAscii("pict")
            writeU32(0) // reserved[0]
            writeU32(0) // reserved[1]
            writeU32(0) // reserved[2]
            write(0) // null-terminated name
        }

        val pitm = fullBox("pitm", version = 0, flags = 0) {
            writeU16(1)
        }

        val infe = fullBox("infe", version = 2, flags = 0) {
            writeU16(1) // item_ID
            writeU16(0) // item_protection_index
            writeAscii("hvc1")
            write(0) // null-terminated item_name
        }

        val iinf = fullBox("iinf", version = 0, flags = 0) {
            writeU16(1) // entry_count
            write(infe)
        }

        val ispe = fullBox("ispe", version = 0, flags = 0) {
            writeU32(loc.width.toLong())
            writeU32(loc.height.toLong())
        }

        val hvccBox = box("hvcC") {
            write(loc.hvcc)
        }

        val irot = box("irot") {
            write(loc.rotationQuarterTurns and 0x03)
        }

        val colr = box("colr") {
            writeAscii("nclx")
            writeU16(loc.colorPrimaries)
            writeU16(loc.transferCharacteristics)
            writeU16(loc.matrixCoefficients)
            write(if (loc.fullRange) 0x80 else 0x00)
        }

        val ipco = box("ipco") {
            write(ispe)
            write(hvccBox)
            write(irot)
            write(colr)
        }

        val ipma = fullBox("ipma", version = 0, flags = 0) {
            writeU32(1) // entry_count
            writeU16(1) // item_ID
            write(4) // association_count
            write(0x81) // ispe (essential)
            write(0x82) // hvcC (essential)
            write(0x83) // irot (essential)
            write(0x04) // colr (non-essential)
        }

        val iprp = box("iprp") {
            write(ipco)
            write(ipma)
        }

        fun buildMeta(extentOffset: Long): ByteArray = fullBox("meta", version = 0, flags = 0) {
            write(hdlr)
            write(pitm)
            write(iinf)
            write(iprp)
            write(
                fullBox("iloc", version = 0, flags = 0) {
                    write(0x44) // offset_size=4, length_size=4
                    write(0x00) // base_offset_size=0, index_size=0
                    writeU16(1) // item_count
                    writeU16(1) // item_ID
                    writeU16(0) // data_reference_index
                    writeU16(1) // extent_count
                    writeU32(extentOffset)
                    writeU32(sampleBytes.size.toLong())
                },
            )
        }

        val placeholderMeta = buildMeta(0L)
        val mdatPayloadOffset = ftyp.size.toLong() + placeholderMeta.size.toLong() + 8L
        val meta = buildMeta(mdatPayloadOffset)

        val out = ByteArrayOutputStream(ftyp.size + meta.size + 8 + sampleBytes.size)
        out.write(ftyp)
        out.write(meta)
        out.writeU32(8L + sampleBytes.size.toLong())
        out.writeAscii("mdat")
        out.write(sampleBytes)
        return out.toByteArray()
    }

    private fun parseMeta(bytes: ByteArray): ParsedMeta? {
        if (!isHeif(bytes)) return null
        val meta = boxes(bytes, 0, bytes.size).firstOrNull { it.type == "meta" } ?: return null
        if (meta.end - meta.payload < 4) return null
        val children = boxes(bytes, meta.payload + 4, meta.end) // meta is a FullBox
        val primary = children.firstOrNull { it.type == "pitm" }?.let { readPrimaryId(bytes, it) }
        val items = children.firstOrNull { it.type == "iinf" }?.let { readItems(bytes, it) }.orEmpty()
        val locations = children.firstOrNull { it.type == "iloc" }?.let { readLocations(bytes, it) }.orEmpty()
        val refs = children.firstOrNull { it.type == "iref" }?.let { readItemRefs(bytes, it) }
            ?: ItemRefs(emptyMap(), emptyMap())

        val iprp = children.firstOrNull { it.type == "iprp" }
        var propertyBoxes: List<Box> = emptyList()
        var associations: Map<Int, List<Int>> = emptyMap()
        if (iprp != null) {
            val props = boxes(bytes, iprp.payload, iprp.end)
            val ipco = props.firstOrNull { it.type == "ipco" }
            val ipma = props.firstOrNull { it.type == "ipma" }
            if (ipco != null && ipma != null) {
                propertyBoxes = boxes(bytes, ipco.payload, ipco.end)
                associations = readAssociations(bytes, ipma)
            }
        }
        return ParsedMeta(primary, items, locations, refs, associations, propertyBoxes)
    }

    private fun selectPreviewCandidate(bytes: ByteArray, meta: ParsedMeta): Pair<Item, List<Extent>>? {
        val primary = meta.primary ?: return null
        if (meta.propertyBoxes.isEmpty()) return null
        val itemsById = meta.items.associateBy { it.id }

        val thmbIds = meta.refs.thmbToFrom[primary].orEmpty()
        var bestThmb: Pair<Item, List<Extent>>? = null
        var bestPixels = -1L
        for (thmbId in thmbIds) {
            val item = itemsById[thmbId] ?: continue
            if (item.type != "hvc1") continue
            val extents = meta.locations[item.id] ?: continue
            val dims = readItemDimensions(bytes, meta, item.id) ?: continue
            val (w, h) = dims
            if (!fitsPreviewBounds(w, h) || maxOf(w, h) < MIN_SCREENNAIL_EDGE) continue
            val pixels = w.toLong() * h.toLong()
            if (pixels > bestPixels) {
                bestPixels = pixels
                bestThmb = item to extents
            }
        }
        if (bestThmb != null) return bestThmb

        val primaryItem = itemsById[primary] ?: return null
        if (primaryItem.type != "hvc1") return null
        val primaryExtents = meta.locations[primary] ?: return null
        val primaryDims = readItemDimensions(bytes, meta, primary) ?: return null
        return if (fitsPreviewBounds(primaryDims.first, primaryDims.second)) {
            primaryItem to primaryExtents
        } else {
            null
        }
    }

    private fun fitsPreviewBounds(width: Int, height: Int): Boolean =
        width in 1..MAX_PREVIEW_DIM &&
            height in 1..MAX_PREVIEW_DIM &&
            width.toLong() * height.toLong() <= MAX_PREVIEW_PIXELS

    private fun readItemDimensions(bytes: ByteArray, meta: ParsedMeta, itemId: Int): Pair<Int, Int>? {
        var width = 0
        var height = 0
        for (index in meta.associations[itemId].orEmpty()) {
            val box = meta.propertyBoxes.getOrNull(index - 1) ?: continue
            if (box.type == "ispe" && box.end - box.payload >= 12) {
                val rawW = readU32(bytes, box.payload + 4)
                val rawH = readU32(bytes, box.payload + 8)
                if (rawW !in 1L..MAX_PREVIEW_DIM.toLong() || rawH !in 1L..MAX_PREVIEW_DIM.toLong()) return null
                width = rawW.toInt()
                height = rawH.toInt()
            }
        }
        return if (width > 0 && height > 0) width to height else null
    }

    private fun buildPreviewLocation(
        bytes: ByteArray,
        meta: ParsedMeta,
        item: Item,
        offset: Long,
        length: Long,
    ): HeifPreviewLocation? {
        var width = 0
        var height = 0
        var quarterTurns = 0
        var hvcc: ByteArray? = null
        var nclx: Nclx? = null
        for (index in meta.associations[item.id].orEmpty()) {
            val box = meta.propertyBoxes.getOrNull(index - 1) ?: continue
            when (box.type) {
                "ispe" -> if (box.end - box.payload >= 12) {
                    val rawW = readU32(bytes, box.payload + 4)
                    val rawH = readU32(bytes, box.payload + 8)
                    if (rawW !in 1L..MAX_PREVIEW_DIM.toLong() || rawH !in 1L..MAX_PREVIEW_DIM.toLong()) return null
                    width = rawW.toInt()
                    height = rawH.toInt()
                }
                "irot" -> if (box.end - box.payload >= 1) {
                    quarterTurns = bytes[box.payload].toInt() and 3
                }
                "hvcC" -> {
                    val size = box.end - box.payload
                    if (size !in HVCC_MIN_BYTES..MAX_HVCC_BYTES) return null
                    hvcc = bytes.copyOfRange(box.payload, box.end)
                }
                "colr" -> nclx = readNclx(bytes, box)
            }
        }
        val finalHvcc = hvcc ?: return null
        if (!fitsPreviewBounds(width, height)) return null
        return HeifPreviewLocation(
            width = width,
            height = height,
            offset = offset,
            length = length,
            hvcc = finalHvcc,
            rotationQuarterTurns = quarterTurns,
            colorPrimaries = nclx?.primaries ?: HeifPreviewLocation.DEFAULT_COLOR_PRIMARIES_BT709,
            transferCharacteristics = nclx?.transfer ?: HeifPreviewLocation.DEFAULT_TRANSFER_SRGB,
            matrixCoefficients = nclx?.matrix ?: DEFAULT_MATRIX_BT601,
            fullRange = nclx?.fullRange ?: true,
        )
    }

    private fun readNclx(b: ByteArray, box: Box): Nclx? {
        if (box.end - box.payload < 11) return null
        if (String(b, box.payload, 4, Charsets.ISO_8859_1) != "nclx") return null
        val primaries = readU16(b, box.payload + 4)
        val transfer = readU16(b, box.payload + 6)
        val matrix = readU16(b, box.payload + 8)
        val fullRange = (b[box.payload + 10].toInt() and 0x80) != 0
        return Nclx(primaries, transfer, matrix, fullRange)
    }

    private fun boxes(b: ByteArray, from: Int, to: Int): List<Box> {
        val out = ArrayList<Box>()
        var p = from.coerceAtLeast(0)
        val limit = minOf(to, b.size)
        while (p + 8 <= limit && out.size < MAX_BOXES) {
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

    private fun readPrimaryId(b: ByteArray, box: Box): Int? {
        if (box.end - box.payload < 4) return null
        val version = b[box.payload].toInt() and 0xFF
        return if (version == 0) {
            if (box.end - box.payload < 6) null else readU16(b, box.payload + 4)
        } else {
            if (box.end - box.payload < 8) null else readU32(b, box.payload + 4).toInt()
        }
    }

    private fun readItems(b: ByteArray, iinf: Box): List<Item> {
        if (iinf.end - iinf.payload < 4) return emptyList()
        val version = b[iinf.payload].toInt() and 0xFF
        val countSize = if (version == 0) 2 else 4
        if (iinf.end - iinf.payload < 4 + countSize) return emptyList()
        val start = iinf.payload + 4 + countSize
        return boxes(b, start, iinf.end).filter { it.type == "infe" }.mapNotNull { infe ->
            if (infe.end - infe.payload < 4) return@mapNotNull null
            val v = b[infe.payload].toInt() and 0xFF
            if (v < 2) return@mapNotNull null
            val idSize = if (v == 2) 2 else 4
            if (infe.end - infe.payload < 4 + idSize + 2 + 4) return@mapNotNull null
            val id = if (v == 2) readU16(b, infe.payload + 4) else readU32(b, infe.payload + 4).toInt()
            val typeAt = infe.payload + 4 + idSize + 2
            Item(id, String(b, typeAt, 4, Charsets.ISO_8859_1))
        }
    }

    private fun readLocations(b: ByteArray, iloc: Box): Map<Int, List<Extent>> {
        var p = iloc.payload
        val end = iloc.end
        if (end - p < 6) return emptyMap()
        val version = b[p].toInt() and 0xFF
        p += 4
        val sizes = readU16(b, p)
        p += 2
        val offsetSize = (sizes shr 12) and 0xF
        val lengthSize = (sizes shr 8) and 0xF
        val baseSize = (sizes shr 4) and 0xF
        val indexSize = if (version == 1 || version == 2) sizes and 0xF else 0
        if (offsetSize !in 0..8 || lengthSize !in 0..8 || baseSize !in 0..8 || indexSize !in 0..8) {
            return emptyMap()
        }
        val countSize = if (version < 2) 2 else 4
        if (end - p < countSize) return emptyMap()
        val rawCount = if (version < 2) readU16(b, p).toLong() else readU32(b, p)
        p += countSize
        val minItemBytes = (if (version < 2) 2 else 4) + (if (version == 1 || version == 2) 2 else 0) + 2 + baseSize + 2
        val maxPossibleItems = (end - p) / minItemBytes
        if (rawCount < 0L || rawCount > maxPossibleItems.toLong()) return emptyMap()
        val count = rawCount.toInt()
        val result = HashMap<Int, List<Extent>>(minOf(count, MAX_BOXES))
        val minExtentBytes = indexSize + offsetSize + lengthSize
        repeat(count) {
            val idSize = if (version < 2) 2 else 4
            if (end - p < idSize) return result
            val id = if (version < 2) readU16(b, p).also { p += 2 } else readU32(b, p).toInt().also { p += 4 }
            var method = 0
            if (version == 1 || version == 2) {
                if (end - p < 2) return result
                method = readU16(b, p) and 0xF
                p += 2
            }
            if (end - p < 2 + baseSize + 2) return result
            p += 2 // data_reference_index
            val base = readN(b, p, baseSize).also { p += baseSize }
            val extentCount = readU16(b, p).also { p += 2 }
            if (minExtentBytes > 0 && extentCount > (end - p) / minExtentBytes) return result
            val extents = ArrayList<Extent>(minOf(extentCount, MAX_BOXES))
            var overflowed = false
            repeat(extentCount) {
                if (end - p < minExtentBytes) return result
                if (indexSize > 0) p += indexSize
                val off = readN(b, p, offsetSize).also { p += offsetSize }
                val len = readN(b, p, lengthSize).also { p += lengthSize }
                if (method == 0) {
                    if (base < 0L || off < 0L || len < 0L || base > Long.MAX_VALUE - off) {
                        overflowed = true
                    } else {
                        extents += Extent(base + off, len)
                    }
                }
            }
            if (method == 0 && !overflowed) result[id] = extents
        }
        return result
    }

    private fun readItemRefs(b: ByteArray, iref: Box): ItemRefs {
        if (iref.end - iref.payload < 4) return ItemRefs(emptyMap(), emptyMap())
        val version = b[iref.payload].toInt() and 0xFF
        val idSize = if (version == 0) 2 else 4
        val dimgFromTo = HashMap<Int, MutableList<Int>>()
        val thmbToFrom = HashMap<Int, MutableList<Int>>()
        for (ref in boxes(b, iref.payload + 4, iref.end)) {
            if (ref.type != "dimg" && ref.type != "thmb") continue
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
            if (ref.type == "dimg") {
                val targets = dimgFromTo.getOrPut(fromId) { ArrayList(safeCount) }
                repeat(safeCount) {
                    val toId = if (version == 0) {
                        readU16(b, p).also { p += 2 }
                    } else {
                        readU32(b, p).toInt().also { p += 4 }
                    }
                    targets += toId
                }
            } else {
                repeat(safeCount) {
                    val toId = if (version == 0) {
                        readU16(b, p).also { p += 2 }
                    } else {
                        readU32(b, p).toInt().also { p += 4 }
                    }
                    thmbToFrom.getOrPut(toId) { ArrayList(1) } += fromId
                }
            }
        }
        return ItemRefs(dimgFromTo, thmbToFrom)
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
        val end = ipma.end
        if (end - p < 8) return emptyMap()
        val version = b[p].toInt() and 0xFF
        val wide = (b[p + 3].toInt() and 1) != 0
        p += 4
        val rawEntries = readU32(b, p)
        p += 4
        val idSize = if (version < 1) 2 else 4
        val minEntryBytes = idSize + 1
        if (rawEntries < 0L || rawEntries > ((end - p) / minEntryBytes).toLong()) return emptyMap()
        val entries = rawEntries.toInt()
        val out = HashMap<Int, List<Int>>(minOf(entries, MAX_BOXES))
        val assocSize = if (wide) 2 else 1
        repeat(entries) {
            if (end - p < minEntryBytes) return out
            val id = if (version < 1) readU16(b, p).also { p += 2 } else readU32(b, p).toInt().also { p += 4 }
            val n = b[p++].toInt() and 0xFF
            if (end - p < n * assocSize) return out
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
        if (extent.offset < 0L || extent.length < 12L || extent.offset > b.size.toLong() - extent.length) return null
        val start = extent.offset.toInt()
        val tiffOffsetLong = readU32(b, start)
        val end = start + extent.length.toInt()
        val tiffStartLong = start.toLong() + 4L + tiffOffsetLong
        if (tiffOffsetLong < 0L || tiffStartLong + 8L > end.toLong()) return null
        return b.copyOfRange(tiffStartLong.toInt(), end)
    }

    private fun readU16(b: ByteArray, p: Int): Int = ((b[p].toInt() and 0xFF) shl 8) or (b[p + 1].toInt() and 0xFF)

    private fun readU32(b: ByteArray, p: Int): Long =
        ((readU16(b, p).toLong()) shl 16) or readU16(b, p + 2).toLong()

    private fun readN(b: ByteArray, p: Int, n: Int): Long {
        var v = 0L
        for (i in 0 until n) v = (v shl 8) or (b[p + i].toLong() and 0xFF)
        return v
    }

    private inline fun box(type: String, body: ByteArrayOutputStream.() -> Unit): ByteArray {
        val payload = ByteArrayOutputStream().apply(body).toByteArray()
        val out = ByteArrayOutputStream(8 + payload.size)
        out.writeU32(8L + payload.size.toLong())
        out.writeAscii(type)
        out.write(payload)
        return out.toByteArray()
    }

    private inline fun fullBox(type: String, version: Int, flags: Int, body: ByteArrayOutputStream.() -> Unit): ByteArray =
        box(type) {
            write(version and 0xFF)
            write((flags shr 16) and 0xFF)
            write((flags shr 8) and 0xFF)
            write(flags and 0xFF)
            body()
        }

    private fun ByteArrayOutputStream.writeAscii(s: String) {
        for (c in s) write(c.code and 0xFF)
    }

    private fun ByteArrayOutputStream.writeU16(v: Int) {
        write((v shr 8) and 0xFF)
        write(v and 0xFF)
    }

    private fun ByteArrayOutputStream.writeU32(v: Long) {
        write(((v shr 24) and 0xFF).toInt())
        write(((v shr 16) and 0xFF).toInt())
        write(((v shr 8) and 0xFF).toInt())
        write((v and 0xFF).toInt())
    }
}
