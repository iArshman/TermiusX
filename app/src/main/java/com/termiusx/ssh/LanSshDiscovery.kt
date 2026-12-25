package com.termiusx.ssh

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

data class DiscoveredSshHost(
    val ip: String,
    val port: Int = 22,
    val hostname: String? = null,
    val sshBanner: String = "",
    val osHint: String = "linux",
    val latencyMs: Long = 0L,
    val source: String = "LAN"
)

data class LanScanProgress(
    val subnetLabel: String = "",
    val scannedCount: Int = 0,
    val totalTargets: Int = 0,
    val found: List<DiscoveredSshHost> = emptyList(),
    val isScanning: Boolean = true,
    val errorMessage: String? = null
)

/**
 * Local Wi-Fi / Ethernet SSH auto-discovery scanner:
 * combines bounded concurrent TCP/22 + SSH banner probing across the active IPv4 subnet
 * with Android NsdManager (`_ssh._tcp.`) mDNS discovery.
 */
object LanSshDiscovery {

    data class LocalIpv4Subnet(
        val interfaceName: String,
        val localIp: String,
        val prefixLength: Int
    ) {
        val label: String
            get() {
                val effectivePrefix = prefixLength.coerceIn(24, 30)
                val base = maskToNetworkAddress(localIp, effectivePrefix)
                return "$base/$effectivePrefix ($interfaceName)"
            }
    }

    fun detectActivePrivateSubnets(): List<LocalIpv4Subnet> {
        val results = mutableListOf<LocalIpv4Subnet>()
        val ifaces = runCatching { NetworkInterface.getNetworkInterfaces() }.getOrNull() ?: return emptyList()
        while (ifaces.hasMoreElements()) {
            val iface = ifaces.nextElement()
            val up = runCatching { iface.isUp && !iface.isLoopback }.getOrDefault(false)
            if (!up) continue
            for (addr in iface.interfaceAddresses) {
                val inet = addr.address as? Inet4Address ?: continue
                if (inet.isLoopbackAddress || inet.isLinkLocalAddress) continue
                val ip = inet.hostAddress ?: continue
                if (!isPrivateIpv4(ip)) continue
                results.add(
                    LocalIpv4Subnet(
                        interfaceName = iface.name ?: "wlan0",
                        localIp = ip,
                        prefixLength = addr.networkPrefixLength.toInt().coerceIn(8, 30)
                    )
                )
            }
        }
        return results
    }

    internal fun isPrivateIpv4(ip: String): Boolean {
        val parts = ip.split('.').mapNotNull { it.toIntOrNull() }
        if (parts.size != 4) return false
        return when {
            parts[0] == 10 -> true
            parts[0] == 172 && parts[1] in 16..31 -> true
            parts[0] == 192 && parts[1] == 168 -> true
            parts[0] == 100 && parts[1] in 64..127 -> true // Tailscale / CGNAT LAN
            else -> false
        }
    }

    internal fun ipv4ToInt(ip: String): Int? {
        val parts = ip.split('.').mapNotNull { it.toIntOrNull() }
        if (parts.size != 4 || parts.any { it !in 0..255 }) return null
        return (parts[0] shl 24) or (parts[1] shl 16) or (parts[2] shl 8) or parts[3]
    }

    internal fun intToIpv4(value: Int): String =
        "${(value ushr 24) and 0xFF}.${(value ushr 16) and 0xFF}.${(value ushr 8) and 0xFF}.${value and 0xFF}"

    internal fun maskToNetworkAddress(ip: String, prefixLength: Int): String {
        val ipInt = ipv4ToInt(ip) ?: return ip
        val clamped = prefixLength.coerceIn(0, 32)
        val mask = if (clamped == 0) 0 else (-1 shl (32 - clamped))
        return intToIpv4(ipInt and mask)
    }

    /**
     * Enumerates scannable host IPv4 addresses for [localIp]/[prefixLength], excluding network,
     * broadcast, and [localIp] itself. Subnets larger than /24 clamp to the local /24 block
     * so scans finish in ~2-3 seconds without flooding the Wi-Fi network.
     */
    fun enumerateSubnetHosts(localIp: String, prefixLength: Int): List<String> {
        val ipInt = ipv4ToInt(localIp) ?: return emptyList()
        val effectivePrefix = prefixLength.coerceIn(24, 30)
        val hostBits = 32 - effectivePrefix
        val mask = -1 shl hostBits
        val network = ipInt and mask
        val broadcast = network or ((1 shl hostBits) - 1)
        val out = ArrayList<String>((broadcast - network - 1).coerceAtLeast(0))
        var cur = network + 1
        while (cur < broadcast) {
            if (cur != ipInt) {
                out.add(intToIpv4(cur))
            }
            cur++
        }
        return out
    }

    fun inferOsHintFromBanner(banner: String): String {
        val b = banner.lowercase()
        return when {
            "ubuntu" in b -> "ubuntu"
            "debian" in b -> "debian"
            "raspbian" in b || "raspberry" in b -> "raspberry"
            "alpine" in b -> "alpine"
            "centos" in b || "rhel" in b || "fedora" in b || "rocky" in b -> "redhat"
            "freebsd" in b || "openbsd" in b -> "freebsd"
            "arch" in b -> "arch"
            "darwin" in b || "macos" in b -> "macos"
            "windows" in b -> "windows"
            "dropbear" in b || "openwrt" in b -> "linux"
            else -> "linux"
        }
    }

    fun scanLan(context: Context, port: Int = 22): Flow<LanScanProgress> = callbackFlow {
        val subnets = detectActivePrivateSubnets()
        if (subnets.isEmpty()) {
            trySend(
                LanScanProgress(
                    subnetLabel = "No Wi-Fi / LAN detected",
                    isScanning = false,
                    errorMessage = "Connect to Wi-Fi or local Ethernet to scan your LAN for SSH hosts."
                )
            )
            close()
            return@callbackFlow
        }

        val primarySubnet = subnets.first()
        val targets = enumerateSubnetHosts(primarySubnet.localIp, primarySubnet.prefixLength)
        val foundMap = ConcurrentHashMap<String, DiscoveredSshHost>()
        val scannedCounter = AtomicInteger(0)

        fun emitState(scanning: Boolean) {
            val sorted = foundMap.values.sortedWith(
                compareBy<DiscoveredSshHost> { ipv4ToInt(it.ip) ?: Int.MAX_VALUE }
            )
            trySend(
                LanScanProgress(
                    subnetLabel = primarySubnet.label,
                    scannedCount = scannedCounter.get(),
                    totalTargets = targets.size,
                    found = sorted,
                    isScanning = scanning
                )
            )
        }

        emitState(scanning = true)

        // Optional Android mDNS (_ssh._tcp.) discovery running alongside subnet probe
        val nsdManager = runCatching {
            context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
        }.getOrNull()
        var nsdListener: NsdManager.DiscoveryListener? = null
        if (nsdManager != null) {
            val listener = object : NsdManager.DiscoveryListener {
                override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) = Unit
                override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) = Unit
                override fun onDiscoveryStarted(serviceType: String?) = Unit
                override fun onDiscoveryStopped(serviceType: String?) = Unit
                override fun onServiceLost(serviceInfo: NsdServiceInfo?) = Unit
                override fun onServiceFound(serviceInfo: NsdServiceInfo?) {
                    val info = serviceInfo ?: return
                    @Suppress("DEPRECATION")
                    runCatching {
                        nsdManager.resolveService(info, object : NsdManager.ResolveListener {
                            override fun onResolveFailed(si: NsdServiceInfo?, err: Int) = Unit
                            override fun onServiceResolved(resolved: NsdServiceInfo?) {
                                @Suppress("DEPRECATION")
                                val hostAddr = resolved?.host?.hostAddress ?: return
                                if (hostAddr == primarySubnet.localIp) return
                                val svcPort = resolved.port.takeIf { it in 1..65535 } ?: port
                                val key = "$hostAddr:$svcPort"
                                val existing = foundMap[key]
                                foundMap[key] = (existing ?: DiscoveredSshHost(
                                    ip = hostAddr,
                                    port = svcPort,
                                    source = "mDNS"
                                )).copy(
                                    hostname = resolved.serviceName?.takeIf { it.isNotBlank() } ?: existing?.hostname,
                                    source = "mDNS"
                                )
                                emitState(scanning = true)
                            }
                        })
                    }
                }
            }
            if (runCatching { nsdManager.discoverServices("_ssh._tcp.", NsdManager.PROTOCOL_DNS_SD, listener) }.isSuccess) {
                nsdListener = listener
            }
        }

        val scanJob = launch(Dispatchers.IO) {
            val sem = Semaphore(48)
            coroutineScope {
                targets.map { ip ->
                    async {
                        sem.withPermit {
                            val probed = probeSshHost(ip, port)
                            val count = scannedCounter.incrementAndGet()
                            if (probed != null) {
                                val key = "$ip:$port"
                                val prev = foundMap[key]
                                foundMap[key] = if (prev != null) {
                                    probed.copy(
                                        hostname = prev.hostname ?: probed.hostname,
                                        source = prev.source
                                    )
                                } else {
                                    probed
                                }
                                emitState(scanning = true)
                            } else if (count % 12 == 0 || count == targets.size) {
                                emitState(scanning = true)
                            }
                        }
                    }
                }.awaitAll()
            }
            emitState(scanning = false)
            close()
        }

        awaitClose {
            scanJob.cancel()
            nsdListener?.let { l -> runCatching { nsdManager?.stopServiceDiscovery(l) } }
        }
    }

    private fun probeSshHost(ip: String, port: Int): DiscoveredSshHost? {
        val startNs = System.nanoTime()
        return runCatching {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(ip, port), 550)
                val latencyMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                socket.soTimeout = 500
                val banner = runCatching {
                    BufferedReader(InputStreamReader(socket.getInputStream())).readLine().orEmpty().trim()
                }.getOrDefault("")
                if (banner.isNotEmpty() && !banner.startsWith("SSH-", ignoreCase = true)) {
                    return null
                }
                val resolvedName = runCatching {
                    val host = InetAddress.getByName(ip).canonicalHostName
                    if (host != null && host != ip) host.removeSuffix(".local") else null
                }.getOrNull()
                DiscoveredSshHost(
                    ip = ip,
                    port = port,
                    hostname = resolvedName,
                    sshBanner = banner.ifBlank { "SSH (port $port)" },
                    osHint = inferOsHintFromBanner(banner),
                    latencyMs = latencyMs,
                    source = "LAN"
                )
            }
        }.getOrNull()
    }
}
