package com.box.l10n.mojito.mf2

import java.nio.ByteBuffer
import java.nio.ByteOrder.LITTLE_ENDIAN
import java.nio.channels.FileChannel
import java.nio.charset.CharacterCodingException
import java.nio.file.Path

/** Read-only MF2001 or legacy RB001 snapshot. Never modify a mapped file in place. */
class Mf2PackedCatalog private constructor(path: Path) {
    companion object {
        @JvmStatic
        fun open(path: Path): Mf2PackedCatalog = Mf2PackedCatalog(path)
    }

    private val data = FileChannel.open(path).use { file ->
        val size = file.size()
        require(size in 20L..Int.MAX_VALUE.toLong()) { "Invalid packed catalog size" }
        file.map(FileChannel.MapMode.READ_ONLY, 0, size).order(LITTLE_ENDIAN)
    }
    private val ids: Map<String, Int>
    private val locales: Map<String, Int>
    private val table: Int
    private val payload: Int

    init {
        val signature = data.utf8(0, 8)
        require(signature == "MF2001\u0000\u0000" || signature == "RB001\u0000\u0000\u0000") {
            "Unknown packed catalog version"
        }
        val metadataSize = data.getInt(8)
        require(metadataSize in 8..(data.limit() - 12)) { "Invalid packed catalog metadata size" }
        val metadata = data.slice(12, metadataSize).order(LITTLE_ENDIAN)
        val idCount = metadata.int
        val localeCount = metadata.int
        require(idCount >= 0 && localeCount >= 0 && idCount.toLong() + localeCount <= metadata.remaining() / 4) {
            "Invalid packed catalog dimensions"
        }
        table = 12 + metadataSize
        val cells = idCount.toLong() * localeCount
        require(cells <= (data.limit() - table) / 8) { "Truncated packed catalog table" }
        payload = table + cells.toInt() * 8
        ids = metadata.readNames(idCount)
        locales = metadata.readNames(localeCount)
        require(!metadata.hasRemaining()) { "Trailing packed catalog metadata" }
    }

    /** Exact source lookup. A missing locale or ID returns null, an empty value returns "". */
    fun source(locale: String, id: String): String? {
        val cell = cell(locale, id)
        return if (cell == 0L) null else source(cell)
    }

    // One absolute read gives the one-based offset and length. Only (0, 0) is absent.
    internal fun cell(locale: String, id: String): Long {
        val row = locales[locale] ?: return 0L
        val column = ids[id] ?: return 0L
        return data.getLong(table + (row * ids.size + column) * 8)
    }

    internal fun source(cell: Long): String {
        val offset = cell.toInt()
        val length = (cell ushr 32).toInt()
        require(offset > 0 && length >= 0 && offset - 1 <= data.limit() - payload - length) {
            "Invalid packed catalog entry"
        }
        return data.utf8(payload + (offset - 1), length)
    }

    private fun ByteBuffer.readNames(count: Int): Map<String, Int> {
        val names = HashMap<String, Int>()
        repeat(count) { index ->
            require(remaining() >= 4) { "Missing packed catalog name length" }
            val length = int
            require(length in 0..remaining()) { "Invalid packed catalog name length" }
            val name = utf8(position(), length)
            require(names.put(name, index) == null) { "Duplicate packed catalog name" }
            position(position() + length)
        }
        return names
    }

    private fun ByteBuffer.utf8(start: Int, length: Int): String = try {
        Charsets.UTF_8.newDecoder().decode(slice(start, length)).toString()
    } catch (error: CharacterCodingException) {
        throw IllegalArgumentException("Invalid packed catalog UTF-8", error)
    }
}
