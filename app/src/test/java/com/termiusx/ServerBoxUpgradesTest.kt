package com.termiusx

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.termiusx.data.local.HostEntity
import com.termiusx.data.preferences.AppThemeMode
import com.termiusx.monitor.CpuMetrics
import com.termiusx.monitor.MemoryMetrics
import com.termiusx.monitor.ServerSnapshot
import com.termiusx.monitor.ServerTelemetryParser
import com.termiusx.monitor.TcpConnStats
import com.termiusx.ssh.FilePreviewEngine
import com.termiusx.ssh.FilePreviewKind
import com.termiusx.ssh.LanSshDiscovery
import com.termiusx.ssh.ScpFileBackend
import com.termiusx.terminal.TerminalEmulator
import com.termiusx.terminal.TmuxHelper
import com.termiusx.ui.monitor.ServerStatusPoster
import com.termiusx.ui.theme.TermiVaultDarkScheme
import com.termiusx.ui.theme.TermiVaultLightScheme
import com.termiusx.ui.theme.toAmoledBlack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ServerBoxUpgradesTest {

    @Test
    fun `tmux helper parses sessions, missing binary, no server, and shell-escapes names`() {
        val missing = TmuxHelper.parseTmuxOutput("__TMUX_MISSING__\n")
        assertFalse(missing.installed)
        assertTrue(missing.sessions.isEmpty())

        val noServer = TmuxHelper.parseTmuxOutput("no server running on /tmp/tmux-1000/default")
        assertTrue(noServer.installed)
        assertTrue(noServer.sessions.isEmpty())

        val active = TmuxHelper.parseTmuxOutput(
            "dev\t3\t1\t1700000000\nprod-logs\t2\t0\t1700001000\n"
        )
        assertTrue(active.installed)
        assertEquals(2, active.sessions.size)
        assertEquals("dev", active.sessions[0].name)
        assertEquals(3, active.sessions[0].windowsCount)
        assertTrue(active.sessions[0].attached)
        assertEquals("prod-logs", active.sessions[1].name)
        assertFalse(active.sessions[1].attached)

        val attachCmd = TmuxHelper.attachCommand("my'work")
        assertTrue(attachCmd.startsWith("tmux attach-session -t "))
        assertTrue(attachCmd.endsWith("\n"))
        assertTrue(attachCmd.contains("'\\''"))
    }

    @Test
    fun `terminal emulator parses OSC 9 4 progress states`() {
        val events = mutableListOf<Pair<Int, Int>>()
        val emu = TerminalEmulator(
            initialCols = 40,
            initialRows = 10,
            onProgressChange = { state, percent -> events.add(state to percent) }
        )
        emu.feedLocalText("\u001B]9;4;1;65\u0007")
        emu.feedLocalText("\u001B]9;4;3;0\u001B\\")
        emu.feedLocalText("\u001B]9;4;0;0\u0007")

        assertEquals(listOf(1 to 65, 3 to 0, 0 to 0), events)
    }

    @Test
    fun `file preview engine classifies formats, inspects zip with zip-slip guard, formats JSON and hex`() {
        assertEquals(FilePreviewKind.IMAGE, FilePreviewEngine.classifyFile("diagram.png", 1024))
        assertEquals(FilePreviewKind.MARKDOWN, FilePreviewEngine.classifyFile("README.md", 2048))
        assertEquals(FilePreviewKind.STRUCTURED, FilePreviewEngine.classifyFile("config.json", 512))
        assertEquals(FilePreviewKind.ARCHIVE, FilePreviewEngine.classifyFile("release.tar.gz", 50_000))
        assertEquals(FilePreviewKind.LARGE_TEXT, FilePreviewEngine.classifyFile("access.log", 5 * 1024 * 1024L))
        assertEquals(FilePreviewKind.BINARY, FilePreviewEngine.classifyFile("app.so", 4096))

        val formattedJson = FilePreviewEngine.formatStructuredText("a.json", "{\"a\":1,\"b\":[2,3]}")
        assertTrue(formattedJson.contains("\n"))
        assertTrue(formattedJson.contains("\"a\": 1"))

        val hex = FilePreviewEngine.formatHexDump("Hello!".toByteArray(), baseOffset = 16L)
        assertTrue(hex.startsWith("00000010  48 65 6C 6C 6F 21"))
        assertTrue(hex.contains("|Hello!|"))

        val tmpZip = File.createTempFile("preview_test_", ".zip")
        try {
            ZipOutputStream(FileOutputStream(tmpZip)).use { zos ->
                zos.putNextEntry(ZipEntry("docs/readme.txt"))
                zos.write("safe content".toByteArray())
                zos.closeEntry()

                zos.putNextEntry(ZipEntry("../evil.sh"))
                zos.write("bad".toByteArray())
                zos.closeEntry()
            }
            val result = FilePreviewEngine.inspectArchiveFile(tmpZip)
            assertEquals("ZIP", result.format)
            assertEquals(2, result.entries.size)
            assertTrue(result.hasUnsafePaths)
            assertFalse(result.entries.first { it.path == "docs/readme.txt" }.hasTraversal)
            assertTrue(result.entries.first { it.path == "../evil.sh" }.hasTraversal)
        } finally {
            tmpZip.delete()
        }
    }

    @Test
    fun `lan ssh discovery enumerates subnet hosts and infers OS hints`() {
        val hosts30 = LanSshDiscovery.enumerateSubnetHosts("192.168.1.2", 30)
        // /30 block 192.168.1.0..3 -> usable hosts are .1 and .2; .2 is self -> only .1
        assertEquals(listOf("192.168.1.1"), hosts30)

        val hosts24 = LanSshDiscovery.enumerateSubnetHosts("10.0.0.42", 24)
        assertEquals(253, hosts24.size)
        assertFalse(hosts24.contains("10.0.0.0"))
        assertFalse(hosts24.contains("10.0.0.255"))
        assertFalse(hosts24.contains("10.0.0.42"))

        assertEquals("ubuntu", LanSshDiscovery.inferOsHintFromBanner("SSH-2.0-OpenSSH_9.6p1 Ubuntu-3ubuntu13"))
        assertEquals("debian", LanSshDiscovery.inferOsHintFromBanner("SSH-2.0-OpenSSH_9.2p1 Debian-2+deb12u2"))
        assertEquals("freebsd", LanSshDiscovery.inferOsHintFromBanner("SSH-2.0-OpenSSH_9.5 FreeBSD-20231004"))
        assertEquals("linux", LanSshDiscovery.inferOsHintFromBanner("SSH-2.0-dropbear_2022.83"))
    }

    @Test
    fun `server telemetry parser handles TCP sockets, CPU frequency, and macOS BSD fallback`() {
        val tcp = ServerTelemetryParser.parseTcpConnections("01\n01\n0A\n06\n0A\n0A\n")
        assertEquals(2, tcp.established)
        assertEquals(3, tcp.listen)
        assertEquals(1, tcp.timeWait)
        assertEquals(6, tcp.total)

        val freqKhz = ServerTelemetryParser.parseCpuFreqMhz("3450000\n")
        assertNotNull(freqKhz)
        assertEquals(3450f, freqKhz!!, 0.1f)
        assertEquals("3.45 GHz", ServerTelemetryParser.formatCpuFreq(freqKhz))

        val freqMhz = ServerTelemetryParser.parseCpuFreqMhz("cpu MHz\t\t: 850.000\n")
        assertNotNull(freqMhz)
        assertEquals("850 MHz", ServerTelemetryParser.formatCpuFreq(freqMhz!!))

        // 15-part payload simulating macOS/BSD host where /proc/meminfo & /etc/os-release are empty
        val parts = MutableList(15) { "" }
        parts[0] = "mac-studio.local"
        parts[1] = "23.5.0 arm64"
        parts[12] = "01\n0A"
        parts[13] = "3200000"
        parts[14] = "SYS:Darwin\nMEM:34359738368\nLOAD:{ 1.25 1.50 1.75 }\nOS:macOS 14.5"
        val parsed = ServerTelemetryParser.parseRawTelemetry(
            raw = parts.joinToString("\n${ServerTelemetryParser.SEPARATOR}\n"),
            timestampMs = 1_000_000L
        )
        assertEquals("macOS 14.5", parsed.snapshot.osName)
        assertEquals(34_359_738_368L, parsed.snapshot.memory.totalBytes)
        assertEquals(1.25f, parsed.snapshot.load1, 0.01f)
        assertEquals(1, parsed.snapshot.tcpConnections.established)
        assertEquals(3200f, parsed.snapshot.cpuFreqMhz!!, 0.1f)
    }

    @Test
    fun `scp backend parses STAT and BusyBox ls -la directory listings and symbolic modes`() {
        assertEquals(0x1ED, ScpFileBackend.parseSymbolicModeToOctal("-rwxr-xr-x")) // 0755
        assertEquals(0x180, ScpFileBackend.parseSymbolicModeToOctal("-rw-------")) // 0600

        val statOut = """
            STAT	etc	755	drwxr-xr-x	4096	1700000000	0	0	d	
            STAT	init.sh	750	-rwxr-x---	256	1700000010	0	0	f	
            STAT	current	777	lrwxrwxrwx	12	1700000020	0	0	l	/opt/v2
        """.trimIndent()
        val statItems = ScpFileBackend.parseDirectoryListing("/root", statOut)
        assertEquals(3, statItems.size)
        assertTrue(statItems[0].isDirectory)
        assertEquals("etc", statItems[0].name)
        assertEquals("/root/etc", statItems[0].fullPath)
        val link = statItems.first { it.name == "current" }
        assertTrue(link.isSymlink)
        assertEquals("/opt/v2", link.symlinkTarget)

        val busyboxOut = """
            total 16
            drwxr-xr-x    2 root     root          4096 Jan  1 00:00 config
            -rw-r--r--    1 root     root          1024 Jan  1 00:00 router.conf
        """.trimIndent()
        val bbItems = ScpFileBackend.parseDirectoryListing("/etc", busyboxOut)
        assertEquals(2, bbItems.size)
        assertTrue(bbItems[0].isDirectory)
        assertEquals("config", bbItems[0].name)
        assertEquals(0x1A4, bbItems[1].octalPermissions)
    }

    @Test
    fun `server status poster renders valid PNG dimensions`() {
        val host = HostEntity(label = "Prod API", address = "10.0.0.5", username = "ubuntu")
        val snap = ServerSnapshot(
            hostname = "prod-api-01",
            osName = "Ubuntu 24.04 LTS",
            kernel = "6.8.0-generic",
            arch = "x86_64",
            uptimeSeconds = 123_456L,
            load1 = 0.42f,
            load5 = 0.55f,
            load15 = 0.61f,
            cpu = CpuMetrics(modelName = "AMD EPYC 7763", totalPercent = 28f, coreCount = 8),
            memory = MemoryMetrics(totalBytes = 16L * 1024 * 1024 * 1024, usedBytes = 7L * 1024 * 1024 * 1024),
            tcpConnections = TcpConnStats(established = 42, listen = 9, timeWait = 3, total = 54),
            cpuFreqMhz = 2450f
        )
        val bmp = ServerStatusPoster.renderPosterBitmap(host, snap)
        try {
            assertEquals(1080, bmp.width)
            assertEquals(1320, bmp.height)
        } finally {
            bmp.recycle()
        }
    }

    private fun contrastRatio(fg: Color, bg: Color): Float {
        val l1 = maxOf(fg.luminance(), bg.luminance())
        val l2 = minOf(fg.luminance(), bg.luminance())
        return (l1 + 0.05f) / (l2 + 0.05f)
    }

    @Test
    fun `dark, light, and amoled color schemes satisfy WCAG 2_1 AA contrast`() {
        val schemes = listOf(
            "Dark" to TermiVaultDarkScheme,
            "Light" to TermiVaultLightScheme,
            "AMOLED" to TermiVaultDarkScheme.toAmoledBlack()
        )
        for ((name, scheme) in schemes) {
            val strictTextPairs = listOf(
                "onPrimaryContainer/primaryContainer" to (scheme.onPrimaryContainer to scheme.primaryContainer),
                "onSecondary/secondary" to (scheme.onSecondary to scheme.secondary),
                "onSecondaryContainer/secondaryContainer" to (scheme.onSecondaryContainer to scheme.secondaryContainer),
                "onTertiary/tertiary" to (scheme.onTertiary to scheme.tertiary),
                "onTertiaryContainer/tertiaryContainer" to (scheme.onTertiaryContainer to scheme.tertiaryContainer),
                "onError/error" to (scheme.onError to scheme.error),
                "onErrorContainer/errorContainer" to (scheme.onErrorContainer to scheme.errorContainer),
                "onBackground/background" to (scheme.onBackground to scheme.background),
                "onSurface/surface" to (scheme.onSurface to scheme.surface),
                "onSurfaceVariant/surfaceContainer" to (scheme.onSurfaceVariant to scheme.surfaceContainer),
                "inverseOnSurface/inverseSurface" to (scheme.inverseOnSurface to scheme.inverseSurface)
            )
            for ((pairName, colors) in strictTextPairs) {
                val ratio = contrastRatio(colors.first, colors.second)
                assertTrue("$name $pairName contrast was $ratio (< 4.5)", ratio >= 4.5f)
            }
            val uiAccentPairs = listOf(
                "onPrimary/primary" to (scheme.onPrimary to scheme.primary),
                "primary/surfaceContainerHigh" to (scheme.primary to scheme.surfaceContainerHigh),
                "onSurfaceVariant/surfaceContainerHighest" to (scheme.onSurfaceVariant to scheme.surfaceContainerHighest),
                "outline/surfaceContainer" to (scheme.outline to scheme.surfaceContainer)
            )
            for ((pairName, colors) in uiAccentPairs) {
                val ratio = contrastRatio(colors.first, colors.second)
                assertTrue("$name $pairName contrast was $ratio (< 3.0)", ratio >= 3.0f)
            }
        }

        assertEquals(Color(0xFF1A8CFF), TermiVaultDarkScheme.primary)
        assertEquals(Color.White, TermiVaultDarkScheme.onPrimary)

        val amoled = TermiVaultDarkScheme.toAmoledBlack()
        assertEquals(Color.Black, amoled.background)
        assertEquals(Color.Black, amoled.surface)
        assertEquals(listOf("Dark", "Light", "System"), AppThemeMode.entries.map { it.label })
        assertEquals(AppThemeMode.DARK, com.termiusx.data.preferences.UserPreferences().appThemeMode)
        assertFalse(com.termiusx.data.preferences.UserPreferences().amoledBlackEnabled)
    }
}
