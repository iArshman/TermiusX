package com.termiusx

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import com.termiusx.ssh.SftpClientSession
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.UUID

/**
 * In-process handoff inbox holding staged local copies of files shared into TermiusX
 * via Android ACTION_SEND / ACTION_SEND_MULTIPLE.
 */
object IncomingShareInbox {
    const val ACTION_INCOMING_SHARE = "com.termiusx.action.INCOMING_SHARE"

    private val _pendingFiles = MutableStateFlow<List<File>>(emptyList())
    val pendingFiles: StateFlow<List<File>> = _pendingFiles.asStateFlow()

    fun enqueue(files: List<File>) {
        if (files.isEmpty()) return
        _pendingFiles.value = _pendingFiles.value + files
    }

    fun consumeAll(): List<File> {
        val current = _pendingFiles.value
        _pendingFiles.value = emptyList()
        return current
    }
}

/**
 * Lightweight no-UI trampoline activity for Android ACTION_SEND / ACTION_SEND_MULTIPLE.
 * Safely copies foreign content:// URIs into app-private cache before forwarding to the single
 * MainActivity instance so sharing files never spawns duplicate MainActivity tasks.
 */
class IncomingShareActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uris = extractSharedUris(intent)
        if (uris.isNotEmpty()) {
            sweepStaleIncomingBatches()
            val staged = stageUrisToCache(uris)
            if (staged.isNotEmpty()) {
                IncomingShareInbox.enqueue(staged)
            }
        }
        val forward = Intent(this, MainActivity::class.java).apply {
            action = IncomingShareInbox.ACTION_INCOMING_SHARE
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        startActivity(forward)
        finish()
    }

    private fun extractSharedUris(intent: Intent?): List<Uri> {
        if (intent == null) return emptyList()
        return when (intent.action) {
            Intent.ACTION_SEND -> {
                val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                listOfNotNull(uri)
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val list = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
                }
                list?.filterNotNull().orEmpty()
            }
            else -> emptyList()
        }
    }

    private fun stageUrisToCache(uris: List<Uri>): List<File> {
        val batchDir = File(File(cacheDir, "incoming"), UUID.randomUUID().toString()).apply { mkdirs() }
        val staged = mutableListOf<File>()
        uris.take(20).forEachIndexed { idx, uri ->
            runCatching {
                val rawName = SftpClientSession.resolveDisplayName(contentResolver, uri)
                    ?: "shared_${idx + 1}"
                val safeName = rawName
                    .replace(Regex("[/\\\\\\u0000]"), "_")
                    .trim()
                    .ifBlank { "shared_${idx + 1}" }
                var dest = File(batchDir, safeName)
                if (dest.exists()) {
                    dest = File(batchDir, "${idx + 1}_$safeName")
                }
                contentResolver.openInputStream(uri)?.use { inp ->
                    dest.outputStream().use { out ->
                        inp.copyTo(out, bufferSize = 16384)
                    }
                    staged.add(dest)
                }
            }
        }
        return staged
    }

    private fun sweepStaleIncomingBatches() {
        val root = File(cacheDir, "incoming")
        if (!root.exists()) return
        val cutoff = System.currentTimeMillis() - 24L * 60L * 60L * 1000L
        root.listFiles()?.forEach { child ->
            if (child.lastModified() < cutoff) {
                runCatching { child.deleteRecursively() }
            }
        }
    }
}
