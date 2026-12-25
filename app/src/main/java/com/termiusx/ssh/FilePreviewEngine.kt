package com.termiusx.ssh

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.RandomAccessFile
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream

enum class FilePreviewKind(val label: String) {
    IMAGE("Image"),
    MARKDOWN("Markdown"),
    STRUCTURED("Formatted"),
    ARCHIVE("Archive"),
    LARGE_TEXT("Chunked Text"),
    BINARY("Hex Viewer"),
    TEXT("Text")
}

data class ArchiveEntryInfo(
    val path: String,
    val sizeBytes: Long,
    val isDirectory: Boolean,
    val hasTraversal: Boolean
)

data class ArchiveInspectionResult(
    val format: String,
    val entries: List<ArchiveEntryInfo>,
    val totalUncompressedBytes: Long,
    val truncated: Boolean,
    val hasUnsafePaths: Boolean
)

/**
 * Pure file preview engine: format classifier, safe read-only archive tree inspector
 * (ZIP/JAR/APK/TAR/TAR.GZ with decompression-bomb & zip-slip traversal guards),
 * JSON/CSV formatter, and 128 KB chunked / 64 KB hex dump reader.
 */
object FilePreviewEngine {
    const val INLINE_TEXT_MAX_BYTES = 1024 * 1024L // 1 MB
    const val CHUNK_TEXT_BYTES = 128 * 1024        // 128 KB window
    const val CHUNK_HEX_BYTES = 64 * 1024          // 64 KB window
    const val MAX_ARCHIVE_PREVIEW_BYTES = 32L * 1024 * 1024 // 32 MB download cap for inspection
    const val MAX_IMAGE_PREVIEW_BYTES = 16L * 1024 * 1024   // 16 MB download cap for image decode
    private const val MAX_ARCHIVE_ENTRIES = 5_000
    private const val MAX_ARCHIVE_UNCOMPRESSED_BYTES = 64L * 1024 * 1024

    private val imageExts = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp", "ico")
    private val markdownExts = setOf("md", "markdown", "mdown")
    private val structuredExts = setOf("json", "yaml", "yml", "xml", "csv", "toml", "ini", "conf")
    private val archiveExts = setOf("zip", "jar", "apk", "tar", "tgz", "gz")
    private val binaryExts = setOf(
        "so", "bin", "exe", "dll", "elf", "o", "a", "class", "dex",
        "pdf", "mp3", "mp4", "mkv", "mov", "wav", "flac", "ogg",
        "db", "sqlite", "sqlite3", "wasm", "ttf", "otf", "woff", "woff2"
    )

    fun isInspectableArchive(fileName: String): Boolean {
        val lower = fileName.lowercase()
        return lower.endsWith(".zip") ||
            lower.endsWith(".jar") ||
            lower.endsWith(".apk") ||
            lower.endsWith(".tar") ||
            lower.endsWith(".tar.gz") ||
            lower.endsWith(".tgz")
    }

    fun classifyFile(
        fileName: String,
        sizeBytes: Long,
        sampleBytes: ByteArray? = null
    ): FilePreviewKind {
        val lower = fileName.lowercase()
        val ext = lower.substringAfterLast('.', "")
        if (ext in imageExts) return FilePreviewKind.IMAGE
        if (isInspectableArchive(lower)) return FilePreviewKind.ARCHIVE
        if (ext in markdownExts && sizeBytes <= INLINE_TEXT_MAX_BYTES) return FilePreviewKind.MARKDOWN
        if (ext in structuredExts && sizeBytes <= INLINE_TEXT_MAX_BYTES) return FilePreviewKind.STRUCTURED
        if (ext in binaryExts) return FilePreviewKind.BINARY
        if (sampleBytes != null && looksBinary(sampleBytes)) return FilePreviewKind.BINARY
        if (sizeBytes > INLINE_TEXT_MAX_BYTES) return FilePreviewKind.LARGE_TEXT
        return FilePreviewKind.TEXT
    }

    fun looksBinary(bytes: ByteArray): Boolean {
        if (bytes.isEmpty()) return false
        val inspectLen = minOf(bytes.size, 4096)
        var nonPrintable = 0
        for (i in 0 until inspectLen) {
            val b = bytes[i].toInt() and 0xFF
            if (b == 0) return true
            if (b < 0x09 || (b in 0x0E..0x1F && b != 0x1B)) {
                nonPrintable++
            }
        }
        return nonPrintable.toFloat() / inspectLen.toFloat() > 0.15f
    }

    fun isUnsafeArchivePath(path: String): Boolean {
        if (path.isBlank()) return false
        if (path.startsWith("/") || path.startsWith("\\")) return true
        if (path.contains('\u0000')) return true
        val segments = path.replace('\\', '/').split('/')
        return segments.any { it == ".." }
    }

    fun inspectArchiveFile(file: File): ArchiveInspectionResult {
        val lower = file.name.lowercase()
        return when {
            lower.endsWith(".zip") || lower.endsWith(".jar") || lower.endsWith(".apk") -> {
                FileInputStream(file).use { inspectZipStream(BufferedInputStream(it), lower.substringAfterLast('.').uppercase()) }
            }
            lower.endsWith(".tar.gz") || lower.endsWith(".tgz") -> {
                FileInputStream(file).use { fis ->
                    GZIPInputStream(BufferedInputStream(fis)).use { gzis ->
                        inspectTarStream(gzis, "TAR.GZ")
                    }
                }
            }
            lower.endsWith(".tar") -> {
                FileInputStream(file).use { inspectTarStream(BufferedInputStream(it), "TAR") }
            }
            else -> error("Unsupported archive format for preview: ${file.name}")
        }
    }

    fun inspectZipStream(input: InputStream, formatLabel: String = "ZIP"): ArchiveInspectionResult {
        val entries = ArrayList<ArchiveEntryInfo>()
        var totalSize = 0L
        var truncated = false
        var hasUnsafe = false
        ZipInputStream(input).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                if (entries.size >= MAX_ARCHIVE_ENTRIES) {
                    truncated = true
                    break
                }
                val name = entry.name
                val unsafe = isUnsafeArchivePath(name)
                if (unsafe) hasUnsafe = true
                val size = entry.size.coerceAtLeast(0L)
                totalSize += size
                entries.add(
                    ArchiveEntryInfo(
                        path = name,
                        sizeBytes = size,
                        isDirectory = entry.isDirectory,
                        hasTraversal = unsafe
                    )
                )
                if (totalSize > MAX_ARCHIVE_UNCOMPRESSED_BYTES) {
                    truncated = true
                    break
                }
                zis.closeEntry()
            }
        }
        return ArchiveInspectionResult(
            format = formatLabel,
            entries = entries.sortedWith(compareByDescending<ArchiveEntryInfo> { it.isDirectory }.thenBy { it.path.lowercase() }),
            totalUncompressedBytes = totalSize,
            truncated = truncated,
            hasUnsafePaths = hasUnsafe
        )
    }

    fun inspectTarStream(input: InputStream, formatLabel: String = "TAR"): ArchiveInspectionResult {
        val entries = ArrayList<ArchiveEntryInfo>()
        var totalSize = 0L
        var truncated = false
        var hasUnsafe = false
        val header = ByteArray(512)

        while (true) {
            val read = readFully(input, header, 512)
            if (read < 512) break
            // Two consecutive zero blocks signal end of tar archive
            if (header.all { it == 0.toByte() }) break

            val rawName = extractTarString(header, 0, 100)
            val prefix = extractTarString(header, 345, 155)
            val fullName = if (prefix.isNotEmpty()) "$prefix/$rawName" else rawName
            val sizeStr = extractTarString(header, 124, 12).trim()
            val size = sizeStr.toLongOrNull(8)?.coerceAtLeast(0L) ?: 0L
            val typeFlag = header[156].toInt().toChar()
            val isDir = typeFlag == '5' || fullName.endsWith("/")

            if (entries.size >= MAX_ARCHIVE_ENTRIES) {
                truncated = true
                break
            }
            if (fullName.isNotBlank() && typeFlag != 'x' && typeFlag != 'g') {
                val unsafe = isUnsafeArchivePath(fullName)
                if (unsafe) hasUnsafe = true
                totalSize += size
                entries.add(
                    ArchiveEntryInfo(
                        path = fullName,
                        sizeBytes = size,
                        isDirectory = isDir,
                        hasTraversal = unsafe
                    )
                )
            }
            if (totalSize > MAX_ARCHIVE_UNCOMPRESSED_BYTES) {
                truncated = true
                break
            }

            // Skip entry payload padded to 512-byte boundary
            val paddedSize = ((size + 511L) / 512L) * 512L
            if (!skipFully(input, paddedSize)) break
        }

        return ArchiveInspectionResult(
            format = formatLabel,
            entries = entries.sortedWith(compareByDescending<ArchiveEntryInfo> { it.isDirectory }.thenBy { it.path.lowercase() }),
            totalUncompressedBytes = totalSize,
            truncated = truncated,
            hasUnsafePaths = hasUnsafe
        )
    }

    private fun extractTarString(buf: ByteArray, offset: Int, length: Int): String {
        var end = offset
        val max = minOf(buf.size, offset + length)
        while (end < max && buf[end] != 0.toByte()) end++
        return String(buf, offset, end - offset, Charsets.UTF_8).trim()
    }

    private fun readFully(input: InputStream, buf: ByteArray, count: Int): Int {
        var total = 0
        while (total < count) {
            val n = input.read(buf, total, count - total)
            if (n <= 0) break
            total += n
        }
        return total
    }

    private fun skipFully(input: InputStream, bytes: Long): Boolean {
        var remaining = bytes
        val scratch = ByteArray(4096)
        while (remaining > 0L) {
            val n = input.read(scratch, 0, minOf(scratch.size.toLong(), remaining).toInt())
            if (n <= 0) return false
            remaining -= n
        }
        return true
    }

    fun formatStructuredText(fileName: String, rawText: String): String {
        val ext = fileName.lowercase().substringAfterLast('.', "")
        val trimmed = rawText.trim()
        return when (ext) {
            "json" -> runCatching {
                when {
                    trimmed.startsWith("{") -> JSONObject(trimmed).toString(2)
                    trimmed.startsWith("[") -> JSONArray(trimmed).toString(2)
                    else -> rawText
                }
            }.getOrDefault(rawText)
            "csv" -> formatCsvAligned(rawText)
            else -> rawText
        }
    }

    private fun formatCsvAligned(raw: String): String {
        val lines = raw.lineSequence().take(400).toList()
        if (lines.isEmpty()) return raw
        val rows = lines.map { it.split(',').map { cell -> cell.trim() } }
        val colCount = rows.maxOfOrNull { it.size } ?: return raw
        val widths = IntArray(colCount)
        rows.forEach { row ->
            row.forEachIndexed { i, cell ->
                widths[i] = maxOf(widths[i], cell.length.coerceAtMost(32))
            }
        }
        return buildString {
            rows.forEachIndexed { idx, row ->
                row.forEachIndexed { col, cell ->
                    val w = widths[col]
                    append(cell.take(32).padEnd(w))
                    if (col < row.lastIndex) append(" | ")
                }
                if (idx == 0 && rows.size > 1) {
                    append('\n')
                    widths.forEachIndexed { col, w ->
                        append("-".repeat(w.coerceAtLeast(3)))
                        if (col < colCount - 1) append("-+-")
                    }
                }
                if (idx < rows.lastIndex) append('\n')
            }
        }
    }

    fun formatHexDump(bytes: ByteArray, baseOffset: Long = 0L): String {
        if (bytes.isEmpty()) return "(empty)"
        val sb = StringBuilder(bytes.size * 4)
        var i = 0
        while (i < bytes.size) {
            val rowLen = minOf(16, bytes.size - i)
            sb.append(String.format("%08X  ", baseOffset + i))
            for (j in 0 until 16) {
                if (j < rowLen) {
                    sb.append(String.format("%02X ", bytes[i + j].toInt() and 0xFF))
                } else {
                    sb.append("   ")
                }
                if (j == 7) sb.append(' ')
            }
            sb.append(" |")
            for (j in 0 until rowLen) {
                val c = bytes[i + j].toInt() and 0xFF
                sb.append(if (c in 0x20..0x7E) c.toChar() else '.')
            }
            sb.append('|')
            i += 16
            if (i < bytes.size) sb.append('\n')
        }
        return sb.toString()
    }

    fun readLocalChunk(file: File, offset: Long, maxBytes: Int): Pair<ByteArray, Long> {
        val total = file.length()
        if (total <= 0L || offset >= total) return ByteArray(0) to total
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(offset.coerceAtLeast(0L))
            val toRead = minOf(maxBytes.toLong(), total - offset).toInt().coerceAtLeast(0)
            val buf = ByteArray(toRead)
            val actual = raf.read(buf)
            return (if (actual <= 0) ByteArray(0) else buf.copyOf(actual)) to total
        }
    }
}
