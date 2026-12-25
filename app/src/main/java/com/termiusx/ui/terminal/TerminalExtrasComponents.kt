package com.termiusx.ui.terminal

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.ViewQuilt
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.termiusx.monitor.MonitoredHostState
import com.termiusx.monitor.ServerTelemetryParser
import com.termiusx.terminal.TmuxHelper
import com.termiusx.terminal.TmuxProbeResult
import com.termiusx.ui.theme.JetBrainsMonoFamily
import com.termiusx.ui.theme.TermiVaultThemeExtras
import com.termiusx.ui.theme.TerminalColorScheme
import kotlinx.coroutines.launch

/**
 * Compact 4-slot live telemetry strip rendered cleanly above the terminal session bar.
 * Fixed slot order (CPU · RAM · Net · Disk) with "—" placeholders so metrics never jump during polls.
 */
@Composable
fun TerminalMetricsBar(
    monitorState: MonitoredHostState?,
    colorScheme: TerminalColorScheme,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier
) {
    val extras = TermiVaultThemeExtras
    val snapshot = monitorState?.snapshot
    val isDarkBg = colorScheme.background.luminance() < 0.5f
    val fgColor = if (isDarkBg) extras.terminalDarkOverlayInk else extras.terminalLightOverlayInk
    val mutedColor = fgColor.copy(alpha = 0.68f)
    val borderColor = fgColor.copy(alpha = 0.10f)

    val cpuText = snapshot?.let { ServerTelemetryParser.formatPercent(it.cpu.totalPercent) } ?: "—"
    val memText = snapshot?.let { ServerTelemetryParser.formatPercent(it.memory.usedPercent) } ?: "—"
    val netTotal = snapshot?.let { it.totalRxBytesPerSec + it.totalTxBytesPerSec }
    val netText = netTotal?.let { ServerTelemetryParser.formatSpeedBps(it) } ?: "—"
    val diskText = snapshot?.let { ServerTelemetryParser.formatPercent(it.primaryDiskPercent) } ?: "—"

    val cpuHigh = (snapshot?.cpu?.totalPercent ?: 0f) >= 85f
    val memHigh = (snapshot?.memory?.usedPercent ?: 0f) >= 85f
    val diskHigh = (snapshot?.primaryDiskPercent ?: 0f) >= 90f

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(colorScheme.background)
            .clickable(onClick = onRefresh)
            .testTag("terminal_metrics_bar")
    ) {
        HorizontalDivider(thickness = 0.6.dp, color = borderColor)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            MetricSlot(
                icon = Icons.Filled.Speed,
                label = "CPU",
                value = cpuText,
                iconTint = if (cpuHigh) MaterialTheme.colorScheme.error else colorScheme.cursor,
                valueColor = if (cpuHigh) MaterialTheme.colorScheme.error else fgColor,
                labelColor = mutedColor,
                modifier = Modifier.weight(1f)
            )
            MetricSlot(
                icon = Icons.Filled.Memory,
                label = "RAM",
                value = memText,
                iconTint = if (memHigh) MaterialTheme.colorScheme.error else extras.statusConnected,
                valueColor = if (memHigh) MaterialTheme.colorScheme.error else fgColor,
                labelColor = mutedColor,
                modifier = Modifier.weight(1f)
            )
            MetricSlot(
                icon = Icons.Filled.NetworkCheck,
                label = "NET",
                value = netText,
                iconTint = extras.statusSftp,
                valueColor = fgColor,
                labelColor = mutedColor,
                modifier = Modifier.weight(1.25f)
            )
            MetricSlot(
                icon = Icons.Filled.Storage,
                label = "DSK",
                value = diskText,
                iconTint = if (diskHigh) MaterialTheme.colorScheme.error else extras.statusConnecting,
                valueColor = if (diskHigh) MaterialTheme.colorScheme.error else fgColor,
                labelColor = mutedColor,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun MetricSlot(
    icon: ImageVector,
    label: String,
    value: String,
    iconTint: Color,
    valueColor: Color,
    labelColor: Color,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = iconTint,
            modifier = Modifier.size(12.dp)
        )
        Text(
            text = value,
            fontFamily = JetBrainsMonoFamily,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Medium,
            color = valueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = label,
            fontSize = 9.sp,
            color = labelColor,
            maxLines = 1
        )
    }
}

@Composable
fun MinimizedConnectionPill(
    label: String,
    accentColor: Color,
    onExpand: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onExpand,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = CircleShape,
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.45f)),
        shadowElevation = 6.dp,
        modifier = modifier.testTag("pill_connection_minimized")
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(14.dp),
                strokeWidth = 2.dp,
                color = accentColor
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            IconButton(
                onClick = onCancel,
                modifier = Modifier.testTag("btn_connection_pill_cancel")
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = "Cancel connection",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TmuxSessionSheet(
    hostLabel: String,
    onProbeSessions: suspend () -> Result<TmuxProbeResult>,
    onKillSession: suspend (String) -> Result<Unit>,
    onSendCommand: (String) -> Unit,
    onSendControlSeq: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val extras = TermiVaultThemeExtras
    var loading by remember { mutableStateOf(true) }
    var probeResult by remember { mutableStateOf<TmuxProbeResult?>(null) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var newSessionName by remember { mutableStateOf("") }

    fun reload() {
        scope.launch {
            loading = true
            errorMsg = null
            onProbeSessions()
                .onSuccess { probeResult = it }
                .onFailure { errorMsg = it.message ?: "Failed to query tmux" }
            loading = false
        }
    }

    LaunchedEffect(Unit) { reload() }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ViewQuilt,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column {
                        Text(
                            text = "tmux Sessions",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "$hostLabel • Persistent shell sessions",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                IconButton(
                    onClick = { reload() },
                    modifier = Modifier.testTag("btn_tmux_refresh")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Refresh,
                        contentDescription = "Refresh tmux sessions",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }

            // Quick 1-tap Ctrl+B controls when inside a tmux session
            Text(
                text = "Quick Controls (Ctrl+B)",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    "Detach" to TmuxHelper.SEQ_DETACH,
                    "New Win" to TmuxHelper.SEQ_NEW_WINDOW,
                    "Prev Win" to TmuxHelper.SEQ_PREV_WINDOW,
                    "Next Win" to TmuxHelper.SEQ_NEXT_WINDOW,
                    "Split V" to TmuxHelper.SEQ_SPLIT_HORIZONTAL,
                    "Split H" to TmuxHelper.SEQ_SPLIT_VERTICAL,
                    "Zoom" to TmuxHelper.SEQ_ZOOM_PANE
                ).forEach { (label, seq) ->
                    Surface(
                        onClick = {
                            onSendControlSeq(seq)
                            onDismiss()
                        },
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                        )
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

            if (loading) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 20.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("Checking remote tmux sessions…", style = MaterialTheme.typography.bodyMedium)
                }
            } else if (errorMsg != null) {
                Text(
                    text = errorMsg.orEmpty(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
            } else if (probeResult?.installed == false) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "tmux is not installed on $hostLabel",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Install with: sudo apt install tmux  (or apk add tmux / yum install tmux)",
                            fontFamily = JetBrainsMonoFamily,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                val sessions = probeResult?.sessions.orEmpty()
                if (sessions.isEmpty()) {
                    Text(
                        text = "No active tmux sessions yet. Create one below to keep jobs alive after disconnect.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.height((sessions.size * 72).coerceIn(80, 240).dp)
                    ) {
                        items(sessions, key = { it.name }) { session ->
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Text(
                                                text = session.name,
                                                fontFamily = JetBrainsMonoFamily,
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                            if (session.attached) {
                                                Surface(
                                                    color = extras.statusConnected.copy(alpha = 0.16f),
                                                    shape = CircleShape
                                                ) {
                                                    Text(
                                                        text = "Attached",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = extras.statusConnected,
                                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                                    )
                                                }
                                            }
                                        }
                                        Text(
                                            text = "${session.windowsCount} window${if (session.windowsCount == 1) "" else "s"}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    FilledTonalButton(
                                        onClick = {
                                            onSendCommand(TmuxHelper.attachCommand(session.name))
                                            onDismiss()
                                        },
                                        shape = CircleShape,
                                        modifier = Modifier.testTag("btn_tmux_attach_${session.name}")
                                    ) {
                                        Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Attach")
                                    }
                                    IconButton(
                                        onClick = {
                                            scope.launch {
                                                onKillSession(session.name)
                                                reload()
                                            }
                                        }
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Delete,
                                            contentDescription = "Kill session ${session.name}",
                                            tint = MaterialTheme.colorScheme.error
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Create new tmux session row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = newSessionName,
                        onValueChange = { newSessionName = it },
                        label = { Text("New session name") },
                        placeholder = { Text("main") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = {
                            onSendCommand(TmuxHelper.newSessionCommand(newSessionName))
                            onDismiss()
                        },
                        shape = CircleShape,
                        modifier = Modifier.testTag("btn_tmux_new_session")
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Start")
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
        }
    }
}
