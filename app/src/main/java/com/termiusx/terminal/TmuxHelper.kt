package com.termiusx.terminal

import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.Session
import com.termiusx.ssh.SftpArchiveHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

data class TmuxSessionInfo(
    val name: String,
    val windowsCount: Int,
    val attached: Boolean,
    val createdEpochSec: Long = 0L
)

data class TmuxProbeResult(
    val installed: Boolean,
    val sessions: List<TmuxSessionInfo>,
    val errorMessage: String? = null
)

/**
 * Lightweight zero-dependency remote tmux session manager over an existing SSH Session.
 * Reuses the active terminal's JSch Session so listing/killing tmux sessions adds zero handshake overhead.
 */
object TmuxHelper {

    private const val PROBE_CMD =
        "if ! command -v tmux >/dev/null 2>&1; then echo '__TMUX_MISSING__'; " +
            "else tmux list-sessions -F '#{session_name}\t#{session_windows}\t#{session_attached}\t#{session_created}' 2>&1 || true; fi"

    fun parseTmuxOutput(raw: String): TmuxProbeResult {
        val trimmed = raw.trim()
        if (trimmed.contains("__TMUX_MISSING__")) {
            return TmuxProbeResult(installed = false, sessions = emptyList())
        }
        if (trimmed.isEmpty() ||
            trimmed.contains("no server running", ignoreCase = true) ||
            trimmed.contains("no sessions", ignoreCase = true) ||
            trimmed.contains("error connecting to", ignoreCase = true)
        ) {
            return TmuxProbeResult(installed = true, sessions = emptyList())
        }
        val list = trimmed.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && it.contains('\t') }
            .mapNotNull { line ->
                val cols = line.split('\t')
                if (cols.size < 3) return@mapNotNull null
                val name = cols[0].trim()
                if (name.isEmpty()) return@mapNotNull null
                val windows = cols[1].trim().toIntOrNull()?.coerceAtLeast(1) ?: 1
                val attached = (cols[2].trim().toIntOrNull() ?: 0) > 0
                val created = cols.getOrNull(3)?.trim()?.toLongOrNull() ?: 0L
                TmuxSessionInfo(
                    name = name,
                    windowsCount = windows,
                    attached = attached,
                    createdEpochSec = created
                )
            }
            .toList()
        return TmuxProbeResult(installed = true, sessions = list)
    }

    fun attachCommand(sessionName: String): String {
        val q = SftpArchiveHelper.shellSingleQuote(sessionName.trim())
        return "tmux attach-session -t $q\n"
    }

    fun newSessionCommand(sessionName: String): String {
        val clean = sessionName.trim()
        return if (clean.isEmpty()) {
            "tmux new-session\n"
        } else {
            "tmux new-session -s ${SftpArchiveHelper.shellSingleQuote(clean)}\n"
        }
    }

    fun killSessionShellCommand(sessionName: String): String {
        val q = SftpArchiveHelper.shellSingleQuote(sessionName.trim())
        return "tmux kill-session -t $q"
    }

    // Standard Ctrl+B prefix sequences for 1-tap phone control when inside tmux
    const val SEQ_DETACH = "\u0002d"
    const val SEQ_NEW_WINDOW = "\u0002c"
    const val SEQ_NEXT_WINDOW = "\u0002n"
    const val SEQ_PREV_WINDOW = "\u0002p"
    const val SEQ_SPLIT_HORIZONTAL = "\u0002%"
    const val SEQ_SPLIT_VERTICAL = "\u0002\""
    const val SEQ_ZOOM_PANE = "\u0002z"
    const val SEQ_KILL_PANE = "\u0002x"

    suspend fun probeRemoteSessions(session: Session): Result<TmuxProbeResult> = withContext(Dispatchers.IO) {
        runCatching {
            val out = runExec(session, PROBE_CMD, timeoutMs = 8_000L)
            parseTmuxOutput(out)
        }
    }

    suspend fun killRemoteSession(session: Session, sessionName: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            runExec(session, killSessionShellCommand(sessionName), timeoutMs = 8_000L)
            Unit
        }
    }

    private fun runExec(session: Session, command: String, timeoutMs: Long): String {
        if (!session.isConnected) error("SSH session is disconnected.")
        val ch = session.openChannel("exec") as ChannelExec
        try {
            ch.setCommand(command)
            val outBuf = ByteArrayOutputStream()
            val errBuf = ByteArrayOutputStream()
            ch.setErrStream(errBuf)
            val inp = ch.inputStream
            ch.inputStream = null
            ch.connect(8_000)

            val deadline = System.currentTimeMillis() + timeoutMs
            val buf = ByteArray(4096)
            while (System.currentTimeMillis() < deadline) {
                if (inp.available() > 0) {
                    val n = inp.read(buf)
                    if (n > 0 && outBuf.size() < 262_144) outBuf.write(buf, 0, n)
                    else if (n < 0) break
                } else if (ch.isClosed) {
                    while (inp.available() > 0) {
                        val n = inp.read(buf)
                        if (n <= 0) break
                        if (outBuf.size() < 262_144) outBuf.write(buf, 0, n)
                    }
                    break
                } else {
                    Thread.sleep(20)
                }
            }
            val stdout = outBuf.toString(Charsets.UTF_8.name())
            val stderr = errBuf.toString(Charsets.UTF_8.name())
            return if (stdout.isNotBlank()) stdout else stderr
        } finally {
            runCatching { ch.disconnect() }
        }
    }
}
