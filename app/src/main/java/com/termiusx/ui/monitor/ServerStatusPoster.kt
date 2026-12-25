package com.termiusx.ui.monitor

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import androidx.core.content.FileProvider
import com.termiusx.data.local.HostEntity
import com.termiusx.monitor.ServerSnapshot
import com.termiusx.monitor.ServerTelemetryParser
import com.termiusx.ui.components.formatByteCount
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Generates a high-contrast shareable PNG Server Status Poster rendered natively on Android Canvas,
 * saved to `cacheDir/shared/` and shared via FileProvider.
 */
object ServerStatusPoster {

    private const val WIDTH = 1080
    private const val HEIGHT = 1320

    fun renderPosterBitmap(host: HostEntity, snap: ServerSnapshot): Bitmap {
        val bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        // Background gradient
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat(),
                intArrayOf(
                    Color.parseColor("#0B0F17"),
                    Color.parseColor("#111827"),
                    Color.parseColor("#0A1220")
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat(), bgPaint)

        // Subtle top accent glow bar
        val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                56f, 0f, WIDTH - 56f, 0f,
                Color.parseColor("#00E5B8"),
                Color.parseColor("#3B82F6"),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRoundRect(RectF(56f, 44f, WIDTH - 56f, 52f), 4f, 4f, accentPaint)

        // Header brand + timestamp
        val mutedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#94A3B8")
            textSize = 26f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
        }
        val brandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#00E5B8")
            textSize = 28f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(snap.sampledAtMs.takeIf { it > 0L } ?: System.currentTimeMillis()))
        canvas.drawText("TERMIUSX · SERVER STATUS", 56f, 102f, brandPaint)
        val tsWidth = mutedPaint.measureText(timestamp)
        canvas.drawText(timestamp, WIDTH - 56f - tsWidth, 102f, mutedPaint)

        // Host title & address
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F8FAFC")
            textSize = 54f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val label = host.label.ifBlank { host.address }
        canvas.drawText(ellipsize(label, titlePaint, WIDTH - 112f), 56f, 174f, titlePaint)

        val subText = buildString {
            append(snap.hostname.ifBlank { host.address })
            if (snap.osName.isNotBlank()) append("  ·  ${snap.osName}")
        }
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#CBD5E1")
            textSize = 28f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        canvas.drawText(ellipsize(subText, subPaint, WIDTH - 112f), 56f, 218f, subPaint)

        val metaText = buildString {
            if (snap.kernel.isNotBlank()) append("Kernel ${snap.kernel}")
            if (snap.arch.isNotBlank()) append(" (${snap.arch})")
            if (isNotEmpty()) append("  ·  ")
            append("Up ${ServerTelemetryParser.formatUptime(snap.uptimeSeconds)}")
            append("  ·  Load ${String.format(Locale.getDefault(), "%.2f %.2f %.2f", snap.load1, snap.load5, snap.load15)}")
        }
        canvas.drawText(ellipsize(metaText, mutedPaint, WIDTH - 112f), 56f, 258f, mutedPaint)

        // Card 1 & 2: CPU + RAM side-by-side
        val cardGap = 24f
        val halfWidth = (WIDTH - 112f - cardGap) / 2f
        val row1Top = 296f
        val row1Height = 280f

        val cpuSubtitle = buildString {
            if (snap.cpu.coreCount > 0) append("${snap.cpu.coreCount} cores")
            snap.cpuFreqMhz?.let {
                if (isNotEmpty()) append(" · ")
                append(ServerTelemetryParser.formatCpuFreq(it))
            }
            if (isEmpty()) append("Processor load")
        }
        drawMetricCard(
            canvas = canvas,
            rect = RectF(56f, row1Top, 56f + halfWidth, row1Top + row1Height),
            title = "CPU",
            headline = ServerTelemetryParser.formatPercent(snap.cpu.totalPercent),
            subtitle = cpuSubtitle,
            detail = "user ${String.format(Locale.getDefault(), "%.1f%%", snap.cpu.userPercent)} · sys ${String.format(Locale.getDefault(), "%.1f%%", snap.cpu.systemPercent)} · io ${String.format(Locale.getDefault(), "%.1f%%", snap.cpu.iowaitPercent)}",
            percent = snap.cpu.totalPercent,
            accentColor = severityColor(snap.cpu.totalPercent, Color.parseColor("#00E5B8"))
        )

        val ramSubtitle = "${formatByteCount(snap.memory.usedBytes)} / ${formatByteCount(snap.memory.totalBytes)}"
        val ramDetail = if (snap.memory.swapTotalBytes > 0L) {
            "Swap ${ServerTelemetryParser.formatPercent(snap.memory.swapPercent)} of ${formatByteCount(snap.memory.swapTotalBytes)}"
        } else {
            "Avail ${formatByteCount(snap.memory.availableBytes)} · Cached ${formatByteCount(snap.memory.cachedBytes)}"
        }
        drawMetricCard(
            canvas = canvas,
            rect = RectF(56f + halfWidth + cardGap, row1Top, WIDTH - 56f, row1Top + row1Height),
            title = "MEMORY",
            headline = ServerTelemetryParser.formatPercent(snap.memory.usedPercent),
            subtitle = ramSubtitle,
            detail = ramDetail,
            percent = snap.memory.usedPercent,
            accentColor = severityColor(snap.memory.usedPercent, Color.parseColor("#3B82F6"))
        )

        // Card 3 & 4: Disk + Network side-by-side
        val row2Top = row1Top + row1Height + cardGap
        val row2Height = 280f
        val rootDisk = snap.disks.firstOrNull { it.mount == "/" } ?: snap.disks.firstOrNull()
        val diskPct = snap.primaryDiskPercent
        val diskSub = if (rootDisk != null) {
            "${formatByteCount(rootDisk.usedBytes)} / ${formatByteCount(rootDisk.totalBytes)} (${rootDisk.mount})"
        } else {
            "No block mounts"
        }
        val diskDetail = "R ${ServerTelemetryParser.formatSpeedBps(snap.diskIo.readBytesPerSec)} · W ${ServerTelemetryParser.formatSpeedBps(snap.diskIo.writeBytesPerSec)}"
        drawMetricCard(
            canvas = canvas,
            rect = RectF(56f, row2Top, 56f + halfWidth, row2Top + row2Height),
            title = "STORAGE",
            headline = ServerTelemetryParser.formatPercent(diskPct),
            subtitle = diskSub,
            detail = diskDetail,
            percent = diskPct,
            accentColor = severityColor(diskPct, Color.parseColor("#8B5CF6"))
        )

        val netCardRect = RectF(56f + halfWidth + cardGap, row2Top, WIDTH - 56f, row2Top + row2Height)
        drawCardShell(canvas, netCardRect)
        drawCardTitle(canvas, netCardRect, "NETWORK")
        val netValuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F8FAFC")
            textSize = 36f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        canvas.drawText(
            "↓ ${ServerTelemetryParser.formatSpeedBps(snap.totalRxBytesPerSec)}",
            netCardRect.left + 28f,
            netCardRect.top + 124f,
            netValuePaint
        )
        canvas.drawText(
            "↑ ${ServerTelemetryParser.formatSpeedBps(snap.totalTxBytesPerSec)}",
            netCardRect.left + 28f,
            netCardRect.top + 178f,
            netValuePaint
        )
        val tcpInfo = if (snap.tcpConnections.total > 0) {
            "TCP  EST ${snap.tcpConnections.established} · LISTEN ${snap.tcpConnections.listen} · TW ${snap.tcpConnections.timeWait}"
        } else {
            "${snap.netInterfaces.size} active interface${if (snap.netInterfaces.size == 1) "" else "s"}"
        }
        val detailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#94A3B8")
            textSize = 23f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
        }
        canvas.drawText(
            ellipsize(tcpInfo, detailPaint, netCardRect.width() - 56f),
            netCardRect.left + 28f,
            netCardRect.bottom - 34f,
            detailPaint
        )

        // Bottom Wide System Summary Card (CPU model, Temp, Mounts, Interfaces)
        val row3Top = row2Top + row2Height + cardGap
        val row3Rect = RectF(56f, row3Top, WIDTH - 56f, HEIGHT - 98f)
        drawCardShell(canvas, row3Rect)
        drawCardTitle(canvas, row3Rect, "SYSTEM DETAILS")

        val kvLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#94A3B8")
            textSize = 26f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        val kvValPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E2E8F0")
            textSize = 26f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
        }

        val rows = buildList {
            if (snap.cpu.modelName.isNotBlank()) add("Processor" to snap.cpu.modelName)
            snap.maxTempCelsius?.let { add("Peak Thermal" to ServerTelemetryParser.formatCelsius(it)) }
            if (snap.tcpConnections.total > 0) {
                add("TCP Sockets" to "${snap.tcpConnections.established} est · ${snap.tcpConnections.listen} listen · ${snap.tcpConnections.timeWait} tw")
            }
            if (snap.disks.isNotEmpty()) {
                val mountsSummary = snap.disks.take(3).joinToString("  |  ") {
                    "${it.mount} ${ServerTelemetryParser.formatPercent(it.usedPercent)}"
                }
                add("Mounts" to mountsSummary)
            }
            if (snap.netInterfaces.isNotEmpty()) {
                val ifaceSummary = snap.netInterfaces.take(3).joinToString(", ") { it.name }
                add("Interfaces" to ifaceSummary)
            }
        }

        var y = row3Rect.top + 114f
        val maxValWidth = row3Rect.width() - 270f
        for ((k, v) in rows.take(5)) {
            canvas.drawText(k, row3Rect.left + 28f, y, kvLabelPaint)
            canvas.drawText(ellipsize(v, kvValPaint, maxValWidth), row3Rect.left + 240f, y, kvValPaint)
            y += 50f
        }

        // Footer
        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#64748B")
            textSize = 22f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
        }
        canvas.drawText("Captured live over SSH · TermiusX", 56f, HEIGHT - 42f, footerPaint)

        return bitmap
    }

    fun shareServerStatusPoster(
        context: Context,
        host: HostEntity,
        snapshot: ServerSnapshot
    ): Result<Unit> = runCatching {
        val label = host.label.ifBlank { host.address }
        val safeName = label.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(32).ifBlank { "server" }
        val sharedDir = File(context.cacheDir, "shared").apply { mkdirs() }
        val outFile = File(sharedDir, "status_${safeName}_${System.currentTimeMillis()}.png")

        val bitmap = renderPosterBitmap(host, snapshot)
        try {
            FileOutputStream(outFile).use { fos ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 96, fos)
            }
        } finally {
            bitmap.recycle()
        }

        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
        val summary = buildString {
            appendLine("$label (${host.address})")
            if (snapshot.osName.isNotBlank()) appendLine("OS: ${snapshot.osName}")
            appendLine("Uptime: ${ServerTelemetryParser.formatUptime(snapshot.uptimeSeconds)}")
            appendLine("CPU: ${ServerTelemetryParser.formatPercent(snapshot.cpu.totalPercent)} (${snapshot.cpu.coreCount} cores)")
            appendLine("RAM: ${ServerTelemetryParser.formatPercent(snapshot.memory.usedPercent)} of ${formatByteCount(snapshot.memory.totalBytes)}")
            appendLine("Net: ↑${ServerTelemetryParser.formatSpeedBps(snapshot.totalTxBytesPerSec)}  ↓${ServerTelemetryParser.formatSpeedBps(snapshot.totalRxBytesPerSec)}")
        }.trim()

        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "$label — Server Status")
            putExtra(Intent.EXTRA_TEXT, summary)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Share server status poster"))
    }

    private fun drawCardShell(canvas: Canvas, rect: RectF) {
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#161F30")
            style = Paint.Style.FILL
        }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#293548")
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }
        canvas.drawRoundRect(rect, 28f, 28f, fillPaint)
        canvas.drawRoundRect(rect, 28f, 28f, strokePaint)
    }

    private fun drawCardTitle(canvas: Canvas, rect: RectF, title: String) {
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#94A3B8")
            textSize = 24f
            letterSpacing = 0.08f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        canvas.drawText(title, rect.left + 28f, rect.top + 48f, titlePaint)
    }

    private fun drawMetricCard(
        canvas: Canvas,
        rect: RectF,
        title: String,
        headline: String,
        subtitle: String,
        detail: String,
        percent: Float,
        accentColor: Int
    ) {
        drawCardShell(canvas, rect)
        drawCardTitle(canvas, rect, title)

        val bigPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F8FAFC")
            textSize = 68f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        canvas.drawText(headline, rect.left + 28f, rect.top + 132f, bigPaint)

        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#CBD5E1")
            textSize = 25f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        canvas.drawText(ellipsize(subtitle, subPaint, rect.width() - 56f), rect.left + 28f, rect.top + 174f, subPaint)

        // Progress track + bar
        val barTop = rect.top + 196f
        val barBottom = barTop + 14f
        val barLeft = rect.left + 28f
        val barRight = rect.right - 28f
        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#253146")
        }
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accentColor
        }
        canvas.drawRoundRect(RectF(barLeft, barTop, barRight, barBottom), 7f, 7f, trackPaint)
        val fraction = (percent / 100f).coerceIn(0.02f, 1f)
        val fillRight = barLeft + (barRight - barLeft) * fraction
        canvas.drawRoundRect(RectF(barLeft, barTop, fillRight, barBottom), 7f, 7f, fillPaint)

        val detailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#94A3B8")
            textSize = 22f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
        }
        canvas.drawText(ellipsize(detail, detailPaint, rect.width() - 56f), rect.left + 28f, rect.bottom - 26f, detailPaint)
    }

    private fun severityColor(percent: Float, normalColor: Int): Int = when {
        percent >= 88f -> Color.parseColor("#EF4444")
        percent >= 72f -> Color.parseColor("#F59E0B")
        else -> normalColor
    }

    private fun ellipsize(text: String, paint: Paint, maxWidth: Float): String {
        if (paint.measureText(text) <= maxWidth) return text
        var end = text.length
        while (end > 1 && paint.measureText(text.substring(0, end) + "…") > maxWidth) {
            end--
        }
        return text.substring(0, end) + "…"
    }
}
