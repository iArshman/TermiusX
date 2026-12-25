package com.termiusx.ssh

import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.Session
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Pure SCP + ChannelExec file transport fallback for minimal servers (OpenWrt, Dropbear,
 * BusyBox routers, embedded Linux) that do not ship an `sftp-server` subsystem.
 */
internal class ScpFileBackend(
    private val primarySession: Session,
    private val execShell: suspend (command: String, timeoutMs: Long, stdinPayload: ByteArray?) -> RemoteExecResult
) {
    private fun quote(path: String): String = SftpArchiveHelper.shellSingleQuote(path)

    suspend fun pwd(): String {
        val res = execShell("pwd", 10_000L, null)
        return res.stdout.trim().ifBlank { "/" }
    }

    suspend fun exists(path: String): Boolean {
        val res = execShell("test -e ${quote(path)}", 10_000L, null)
        return res.exitCode == 0
    }

    suspend fun statOctalMode(path: String): Int? {
        val q = quote(path)
        val res = runCatching {
            execShell("stat -c %a $q 2>/dev/null || ls -ld $q 2>/dev/null | awk '{print \$1}'", 8_000L, null)
        }.getOrNull() ?: return null
        val token = res.stdout.trim().lineSequence().firstOrNull()?.trim().orEmpty()
        if (token.isEmpty()) return null
        token.toIntOrNull(8)?.let { return it and 0xFFF }
        return parseSymbolicModeToOctal(token)
    }

    suspend fun listDirectory(path: String): List<SftpFileItem> {
        val normalized = SftpArchiveHelper.normalizeRemotePath(path)
        val qPath = quote(normalized)
        // Prefer stat -c when available, gracefully fall back to ls -lAn on BusyBox/OpenWrt
        val statScript = "if command -v stat >/dev/null 2>&1 && stat -c %a / >/dev/null 2>&1; then " +
            "for p in $qPath/* $qPath/.*; do " +
            "[ -e \"\$p\" ] || [ -L \"\$p\" ] || continue; " +
            "name=\${p##*/}; [ \"\$name\" = \".\" ] || [ \"\$name\" = \"..\" ] && continue; " +
            "perm=\$(stat -c %a \"\$p\" 2>/dev/null || echo 644); " +
            "mode=\$(stat -c %A \"\$p\" 2>/dev/null || echo -rw-r--r--); " +
            "size=\$(stat -c %s \"\$p\" 2>/dev/null || echo 0); " +
            "mtime=\$(stat -c %Y \"\$p\" 2>/dev/null || echo 0); " +
            "uid=\$(stat -c %u \"\$p\" 2>/dev/null || echo 0); " +
            "gid=\$(stat -c %g \"\$p\" 2>/dev/null || echo 0); " +
            "type=f; [ -d \"\$p\" ] && type=d; [ -L \"\$p\" ] && type=l; " +
            "target=\"\"; if [ -L \"\$p\" ]; then target=\$(readlink \"\$p\" 2>/dev/null || true); fi; " +
            "printf 'STAT\\t%s\\t%s\\t%s\\t%s\\t%s\\t%s\\t%s\\t%s\\t%s\\n' \"\$name\" \"\$perm\" \"\$mode\" \"\$size\" \"\$mtime\" \"\$uid\" \"\$gid\" \"\$type\" \"\$target\"; " +
            "done; else ls -lAn $qPath 2>/dev/null || ls -la $qPath; fi"

        val res = execShell(statScript, 25_000L, null)
        if (res.exitCode != 0 && res.stdout.isBlank()) {
            error(res.stderr.ifBlank { "Unable to list $normalized via SCP/shell" })
        }
        return parseDirectoryListing(normalized, res.stdout)
    }

    suspend fun mkdir(path: String) {
        val res = execShell("mkdir -p ${quote(path)}", 15_000L, null)
        if (res.exitCode != 0) error(res.stderr.ifBlank { "mkdir failed" })
    }

    suspend fun createEmptyFile(path: String) {
        val res = execShell("touch ${quote(path)}", 15_000L, null)
        if (res.exitCode != 0) error(res.stderr.ifBlank { "touch failed" })
    }

    suspend fun rename(oldPath: String, newPath: String) {
        val res = execShell("mv ${quote(oldPath)} ${quote(newPath)}", 15_000L, null)
        if (res.exitCode != 0) error(res.stderr.ifBlank { "mv failed" })
    }

    suspend fun chmod(octalMask: Int, path: String) {
        val octalStr = (octalMask and 0xFFF).toString(8).padStart(3, '0')
        val res = execShell("chmod $octalStr ${quote(path)}", 15_000L, null)
        if (res.exitCode != 0) error(res.stderr.ifBlank { "chmod failed" })
    }

    suspend fun delete(path: String, isDirectory: Boolean) {
        val flag = if (isDirectory) "-rf" else "-f"
        val res = execShell("rm $flag ${quote(path)}", 30_000L, null)
        if (res.exitCode != 0) error(res.stderr.ifBlank { "rm failed" })
    }

    suspend fun readFileSize(path: String): Long {
        val res = execShell("wc -c < ${quote(path)}", 10_000L, null)
        return res.stdout.trim().toLongOrNull() ?: 0L
    }

    suspend fun readFileChunk(path: String, offset: Long, maxBytes: Int): Pair<ByteArray, Long> =
        withContext(Dispatchers.IO) {
            val totalSize = readFileSize(path)
            if (totalSize <= 0L || offset >= totalSize) return@withContext ByteArray(0) to totalSize
            val startOneBased = (offset + 1L).coerceAtLeast(1L)
            val cmd = "tail -c +$startOneBased ${quote(path)} | head -c $maxBytes"
            val bytes = execRawStdout(cmd, maxBytes)
            bytes to totalSize
        }

    suspend fun readTextFile(path: String, maxBytes: Int = 1024 * 1024): String {
        val size = readFileSize(path)
        if (size > maxBytes) error("File is too large for inline editor (> 1 MB).")
        val bytes = execRawStdout("cat ${quote(path)}", maxBytes + 1)
        if (bytes.size > maxBytes) error("File is too large for inline editor (> 1 MB).")
        if (bytes.any { it == 0.toByte() }) error("Binary file cannot be opened in the text editor.")
        return String(bytes, Charsets.UTF_8)
    }

    suspend fun writeTextFile(path: String, content: String) {
        val existingMode = statOctalMode(path)
        val bytes = content.toByteArray(Charsets.UTF_8)
        val res = execShell("cat > ${quote(path)}", 30_000L, bytes)
        if (res.exitCode != 0) error(res.stderr.ifBlank { "Write failed (exit ${res.exitCode})" })
        if (existingMode != null) {
            runCatching { chmod(existingMode, path) }
        }
    }

    suspend fun downloadToStream(
        remotePath: String,
        output: OutputStream,
        totalBytesHint: Long,
        cancelled: AtomicBoolean,
        onProgress: (transferred: Long, total: Long) -> Unit
    ) = withContext(Dispatchers.IO) {
        if (!primarySession.isConnected) error("SSH session is disconnected.")
        val total = if (totalBytesHint > 0L) totalBytesHint else readFileSize(remotePath).coerceAtLeast(1L)
        // Try standard SCP protocol first, fall back to raw cat stream if remote lacks scp binary
        val scpResult = runCatching {
            scpDownload(remotePath, output, total, cancelled, onProgress)
        }
        if (scpResult.isFailure && !cancelled.get()) {
            // Fallback raw stream over ChannelExec (works on stripped BusyBox without scp binary)
            val ch = primarySession.openChannel("exec") as ChannelExec
            try {
                ch.setCommand("cat ${quote(remotePath)}")
                val inp = ch.inputStream
                ch.connect(10_000)
                val buf = ByteArray(16384)
                var transferred = 0L
                var lastEmit = System.currentTimeMillis()
                onProgress(0L, total)
                while (!cancelled.get()) {
                    val read = inp.read(buf)
                    if (read <= 0) break
                    output.write(buf, 0, read)
                    transferred += read
                    val now = System.currentTimeMillis()
                    if (now - lastEmit >= 120L || transferred >= total) {
                        lastEmit = now
                        onProgress(transferred, total)
                    }
                }
                output.flush()
                onProgress(transferred, total)
            } finally {
                runCatching { ch.disconnect() }
            }
        }
    }

    suspend fun uploadFromStream(
        input: InputStream,
        totalBytes: Long,
        remotePath: String,
        cancelled: AtomicBoolean,
        onProgress: (transferred: Long, total: Long) -> Unit
    ) = withContext(Dispatchers.IO) {
        if (!primarySession.isConnected) error("SSH session is disconnected.")
        val existingMode = statOctalMode(remotePath)
        val octalMode = (existingMode ?: 0x1A4).toString(8).padStart(4, '0')
        val total = totalBytes.coerceAtLeast(1L)
        if (totalBytes >= 0L) {
            val scpOk = runCatching {
                scpUpload(input, totalBytes, remotePath, octalMode, cancelled, onProgress)
            }
            if (scpOk.isSuccess) {
                if (existingMode != null) runCatching { chmod(existingMode, remotePath) }
                return@withContext
            }
            if (cancelled.get()) return@withContext
            // If SCP failed before reading (e.g., remote missing scp), fall through only if stream isn't consumed.
            throw scpOk.exceptionOrNull() ?: IllegalStateException("SCP upload failed")
        } else {
            // Unknown content length: stream directly via `cat > remotePath`
            val ch = primarySession.openChannel("exec") as ChannelExec
            try {
                ch.setCommand("cat > ${quote(remotePath)}")
                val out = ch.outputStream
                ch.connect(10_000)
                val buf = ByteArray(16384)
                var transferred = 0L
                var lastEmit = System.currentTimeMillis()
                onProgress(0L, total)
                while (!cancelled.get()) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    out.write(buf, 0, read)
                    transferred += read
                    val now = System.currentTimeMillis()
                    if (now - lastEmit >= 120L) {
                        lastEmit = now
                        onProgress(transferred, maxOf(total, transferred))
                    }
                }
                out.flush()
                out.close()
                onProgress(transferred, maxOf(total, transferred))
            } finally {
                runCatching { ch.disconnect() }
            }
            if (existingMode != null) runCatching { chmod(existingMode, remotePath) }
        }
    }

    private fun scpDownload(
        remotePath: String,
        output: OutputStream,
        totalHint: Long,
        cancelled: AtomicBoolean,
        onProgress: (transferred: Long, total: Long) -> Unit
    ) {
        val ch = primarySession.openChannel("exec") as ChannelExec
        try {
            ch.setCommand("scp -f ${quote(remotePath)}")
            val out = ch.outputStream
            val inp = ch.inputStream
            ch.connect(10_000)

            // Send initial '\0'
            out.write(0)
            out.flush()

            val headerType = inp.read()
            if (headerType != 'C'.code) {
                error("SCP server rejected file download (code=$headerType)")
            }
            val headerLine = readAsciiLine(inp) // "0644 12345 filename"
            val parts = headerLine.split(' ', limit = 3)
            val fileSize = parts.getOrNull(1)?.toLongOrNull() ?: totalHint

            // Acknowledge header
            out.write(0)
            out.flush()

            val buf = ByteArray(16384)
            var remaining = fileSize
            var transferred = 0L
            var lastEmit = System.currentTimeMillis()
            onProgress(0L, fileSize.coerceAtLeast(1L))

            while (remaining > 0L && !cancelled.get()) {
                val toRead = minOf(buf.size.toLong(), remaining).toInt()
                val read = inp.read(buf, 0, toRead)
                if (read <= 0) error("Unexpected EOF during SCP download")
                output.write(buf, 0, read)
                remaining -= read
                transferred += read
                val now = System.currentTimeMillis()
                if (now - lastEmit >= 120L || remaining == 0L) {
                    lastEmit = now
                    onProgress(transferred, fileSize.coerceAtLeast(1L))
                }
            }
            output.flush()
            if (!cancelled.get()) {
                checkScpAck(inp)
                out.write(0)
                out.flush()
            }
        } finally {
            runCatching { ch.disconnect() }
        }
    }

    private fun scpUpload(
        input: InputStream,
        fileSize: Long,
        remotePath: String,
        octalMode: String,
        cancelled: AtomicBoolean,
        onProgress: (transferred: Long, total: Long) -> Unit
    ) {
        val fileName = remotePath.substringAfterLast('/').ifBlank { "upload" }
        val ch = primarySession.openChannel("exec") as ChannelExec
        try {
            ch.setCommand("scp -t ${quote(remotePath)}")
            val out = ch.outputStream
            val inp = ch.inputStream
            ch.connect(10_000)

            checkScpAck(inp)

            val cmd = "C$octalMode $fileSize $fileName\n"
            out.write(cmd.toByteArray(Charsets.UTF_8))
            out.flush()
            checkScpAck(inp)

            val buf = ByteArray(16384)
            var transferred = 0L
            var lastEmit = System.currentTimeMillis()
            val total = fileSize.coerceAtLeast(1L)
            onProgress(0L, total)

            while (!cancelled.get()) {
                val read = input.read(buf)
                if (read <= 0) break
                out.write(buf, 0, read)
                transferred += read
                val now = System.currentTimeMillis()
                if (now - lastEmit >= 120L || transferred >= total) {
                    lastEmit = now
                    onProgress(transferred, total)
                }
            }
            if (!cancelled.get()) {
                out.write(0)
                out.flush()
                checkScpAck(inp)
            }
        } finally {
            runCatching { ch.disconnect() }
        }
    }

    private fun execRawStdout(command: String, maxBytes: Int): ByteArray {
        if (!primarySession.isConnected) error("SSH session is disconnected.")
        val ch = primarySession.openChannel("exec") as ChannelExec
        return try {
            ch.setCommand(command)
            val inp = ch.inputStream
            ch.connect(10_000)
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            while (out.size() < maxBytes) {
                val read = inp.read(buf, 0, minOf(buf.size, maxBytes - out.size()))
                if (read <= 0) break
                out.write(buf, 0, read)
            }
            out.toByteArray()
        } finally {
            runCatching { ch.disconnect() }
        }
    }

    private fun readAsciiLine(inp: InputStream): String {
        val sb = StringBuilder()
        while (true) {
            val b = inp.read()
            if (b < 0 || b == '\n'.code) break
            sb.append(b.toChar())
        }
        return sb.toString()
    }

    private fun checkScpAck(inp: InputStream) {
        val b = inp.read()
        if (b == 0) return
        if (b == 1 || b == 2) {
            val msg = readAsciiLine(inp)
            error(msg.ifBlank { "SCP remote error (code=$b)" })
        }
        if (b < 0) error("SCP connection closed unexpectedly")
    }

    companion object {
        internal fun parseSymbolicModeToOctal(mode: String): Int? {
            if (mode.length < 10) return null
            var octal = 0
            if (mode[1] == 'r') octal = octal or 0x100
            if (mode[2] == 'w') octal = octal or 0x080
            if (mode[3] == 'x' || mode[3] == 's') octal = octal or 0x040
            if (mode[4] == 'r') octal = octal or 0x020
            if (mode[5] == 'w') octal = octal or 0x010
            if (mode[6] == 'x' || mode[6] == 's') octal = octal or 0x008
            if (mode[7] == 'r') octal = octal or 0x004
            if (mode[8] == 'w') octal = octal or 0x002
            if (mode[9] == 'x' || mode[9] == 't') octal = octal or 0x001
            return octal
        }

        internal fun parseDirectoryListing(normalizedDir: String, rawOutput: String): List<SftpFileItem> {
            val lines = rawOutput.lineSequence().filter { it.isNotBlank() }.toList()
            if (lines.isEmpty()) return emptyList()

            val items = if (lines.any { it.startsWith("STAT\t") }) {
                lines.mapNotNull { line ->
                    if (!line.startsWith("STAT\t")) return@mapNotNull null
                    val cols = line.split('\t')
                    if (cols.size < 9) return@mapNotNull null
                    val name = cols[1]
                    val oct = cols[2].toIntOrNull(8) ?: 0x1A4
                    val permStr = cols[3]
                    val size = cols[4].toLongOrNull() ?: 0L
                    val mtime = cols[5].toLongOrNull() ?: 0L
                    val uid = cols[6].toIntOrNull() ?: 0
                    val gid = cols[7].toIntOrNull() ?: 0
                    val typeChar = cols[8]
                    val linkTarget = cols.getOrNull(9)?.takeIf { it.isNotBlank() }
                    SftpFileItem(
                        name = name,
                        fullPath = SftpArchiveHelper.joinRemotePath(normalizedDir, name),
                        isDirectory = typeChar == "d",
                        isSymlink = typeChar == "l",
                        sizeBytes = size,
                        modifiedEpochSec = mtime,
                        permissionsString = permStr,
                        octalPermissions = oct,
                        uid = uid,
                        gid = gid,
                        symlinkTarget = linkTarget
                    )
                }
            } else {
                // BusyBox / OpenWrt `ls -la` fallback parser
                lines.mapNotNull { line ->
                    if (line.startsWith("total ")) return@mapNotNull null
                    val parts = line.trim().split(Regex("\\s+"), limit = 9)
                    if (parts.size < 9) return@mapNotNull null
                    val mode = parts[0]
                    val rawName = parts[8]
                    if (rawName == "." || rawName == "..") return@mapNotNull null
                    val isLink = mode.startsWith('l')
                    val isDir = mode.startsWith('d')
                    val (name, target) = if (isLink && rawName.contains(" -> ")) {
                        val split = rawName.split(" -> ", limit = 2)
                        split[0] to split[1]
                    } else {
                        rawName to null
                    }
                    SftpFileItem(
                        name = name,
                        fullPath = SftpArchiveHelper.joinRemotePath(normalizedDir, name),
                        isDirectory = isDir,
                        isSymlink = isLink,
                        sizeBytes = parts[4].toLongOrNull() ?: 0L,
                        modifiedEpochSec = 0L,
                        permissionsString = mode,
                        octalPermissions = parseSymbolicModeToOctal(mode) ?: 0x1A4,
                        uid = parts[2].toIntOrNull() ?: 0,
                        gid = parts[3].toIntOrNull() ?: 0,
                        symlinkTarget = target
                    )
                }
            }
            return items.sortedWith(compareByDescending<SftpFileItem> { it.isDirectory }.thenBy { it.name.lowercase() })
        }
    }
}
