package dev.husoelrey.tetherguard.root

import dev.husoelrey.tetherguard.model.EngineDiagnostics
import dev.husoelrey.tetherguard.model.InterfaceSnapshot
import dev.husoelrey.tetherguard.model.SpeedFormat
import dev.husoelrey.tetherguard.model.SpeedPolicy
import dev.husoelrey.tetherguard.model.TrackedDevice
import dev.husoelrey.tetherguard.model.TrafficCounters
import java.util.Locale

/**
 * Pure kernel-level traffic shaping & accounting engine:
 *  - Global download shaping via `clsact` ingress prio 100 -> `mirred` -> `ifb0` -> `tc htb`
 *  - Hotspot (`ap0`) & USB (`rndis0`) egress shaping via `tc htb` root + per-client `u32`/`fw` classes
 *  - Per-device IPv4 + IPv6 byte accounting via dedicated `TG_ACCT_FWD` chain
 *  - Per-device internet blocking via `TG_BLOCK_FWD` chain
 *  - Optional `TTL=65` mangle rule via `TG_TTL_POST` chain
 *
 * All rules live in dedicated `TG_*` chains / `prio 100` filters so `cleanup()` leaves 0 residual rules.
 */
class TrafficControlEngine(
  private val shell: ShellExecutor
) {
  companion object {
    const val CHAIN_ACCT = "TG_ACCT_FWD"
    const val CHAIN_BLOCK = "TG_BLOCK_FWD"
    const val CHAIN_TTL = "TG_TTL_POST"
    const val CHAIN_MARK = "TG_MARK_POST"
    const val INGRESS_PRIO = 100
    const val UNLIMITED_KBIT = 1_000_000 // 1 Gbps ceiling for root when only per-client limits apply

    fun parseAccountingCounters(iptablesVnxOutput: String): Map<String, TrafficCounters> {
      val rxByMac = mutableMapOf<String, Long>()
      val txByMac = mutableMapOf<String, Long>()
      val commentRegex = Regex("tg_(dl|ul)_([0-9a-fA-F:]{17})")

      for (rawLine in iptablesVnxOutput.lineSequence()) {
        val line = rawLine.trim()
        if (line.isEmpty() || line.startsWith("Chain") || line.startsWith("pkts")) continue
        val match = commentRegex.find(line) ?: continue
        val tokens = line.split(Regex("\\s+"))
        if (tokens.size < 2) continue
        val bytes = tokens[1].toLongOrNull() ?: continue
        val dir = match.groupValues[1]
        val mac = match.groupValues[2].lowercase(Locale.US)
        if (dir == "dl") {
          rxByMac[mac] = (rxByMac[mac] ?: 0L) + bytes
        } else {
          txByMac[mac] = (txByMac[mac] ?: 0L) + bytes
        }
      }

      val allMacs = rxByMac.keys + txByMac.keys
      return allMacs.associateWith { mac ->
        TrafficCounters(
          rxBytes = rxByMac[mac] ?: 0L,
          txBytes = txByMac[mac] ?: 0L
        )
      }
    }

    fun buildGlobalShapingScript(
      upstreamIfaces: List<String>,
      enabled: Boolean,
      limitKbps: Int
    ): String {
      val sb = StringBuilder()
      // Always clear previous prio 100 redirect filters on known upstream interfaces
      for (iface in upstreamIfaces) {
        sb.append("tc filter del dev $iface ingress pref $INGRESS_PRIO 2>/dev/null || true\n")
      }
      if (!enabled || limitKbps <= 0 || upstreamIfaces.isEmpty()) {
        sb.append("tc qdisc del dev ifb0 root 2>/dev/null || true\n")
        return sb.toString()
      }

      val kbit = SpeedFormat.kbpsToKbit(limitKbps)
      val burstKb = (limitKbps / 10).coerceIn(16, 256)
      sb.append("ip link set dev ifb0 up 2>/dev/null || true\n")
      sb.append("tc qdisc del dev ifb0 root 2>/dev/null || true\n")
      sb.append("tc qdisc add dev ifb0 root handle 1: htb default 10 r2q 10\n")
      sb.append("tc class add dev ifb0 parent 1: classid 1:1 htb rate ${kbit}kbit ceil ${kbit}kbit burst ${burstKb}k cburst ${burstKb}k\n")
      sb.append("tc class add dev ifb0 parent 1:1 classid 1:10 htb rate ${kbit}kbit ceil ${kbit}kbit burst ${burstKb}k cburst ${burstKb}k\n")

      for (iface in upstreamIfaces) {
        sb.append("tc qdisc add dev $iface clsact 2>/dev/null || true\n")
        sb.append("tc filter add dev $iface ingress pref $INGRESS_PRIO protocol all u32 match u32 0 0 action mirred egress redirect dev ifb0\n")
      }
      return sb.toString()
    }

    fun buildTetherShapingScript(
      iface: String,
      sharedLimitEnabled: Boolean,
      sharedLimitKbps: Int,
      clientsOnIface: List<TrackedDevice>
    ): String {
      val sb = StringBuilder()
      val customClients = clientsOnIface.filter { it.isOnline && it.customLimitKbps > 0 && (!it.ipAddress.isNullOrBlank() || !it.ipv6Address.isNullOrBlank()) }
      val needShaping = (sharedLimitEnabled && sharedLimitKbps > 0) || customClients.isNotEmpty()

      sb.append("tc qdisc del dev $iface root 2>/dev/null || true\n")
      if (!needShaping) {
        return sb.toString()
      }

      val sharedKbit = if (sharedLimitEnabled && sharedLimitKbps > 0) {
        SpeedFormat.kbpsToKbit(sharedLimitKbps)
      } else {
        UNLIMITED_KBIT
      }
      val maxClientKbit = customClients.maxOfOrNull { SpeedFormat.kbpsToKbit(it.customLimitKbps) } ?: 0
      val rootKbit = if (sharedLimitEnabled && sharedLimitKbps > 0) {
        maxOf(sharedKbit, maxClientKbit)
      } else {
        UNLIMITED_KBIT
      }
      val sharedBurst = ((sharedKbit / 8) / 10).coerceIn(16, 256)

      sb.append("tc qdisc add dev $iface root handle 1: htb default 99 r2q 10\n")
      sb.append("tc class add dev $iface parent 1: classid 1:1 htb rate ${rootKbit}kbit ceil ${rootKbit}kbit\n")
      sb.append("tc class add dev $iface parent 1:1 classid 1:99 htb rate ${sharedKbit}kbit ceil ${sharedKbit}kbit burst ${sharedBurst}k cburst ${sharedBurst}k\n")

      customClients.take(80).forEachIndexed { idx, client ->
        val classId = 10 + idx
        val clientKbit = SpeedFormat.kbpsToKbit(client.customLimitKbps)
        val cBurst = (client.customLimitKbps / 10).coerceIn(16, 256)
        sb.append("tc class add dev $iface parent 1:1 classid 1:$classId htb rate ${clientKbit}kbit ceil ${clientKbit}kbit burst ${cBurst}k cburst ${cBurst}k\n")
        val ipv4 = client.ipAddress
        if (!ipv4.isNullOrBlank()) {
          sb.append("tc filter add dev $iface parent 1: protocol ip prio 10 u32 match ip dst $ipv4/32 flowid 1:$classId\n")
        }
        val ipv6 = client.ipv6Address
        if (!ipv6.isNullOrBlank()) {
          val mark = 0x200 + classId
          sb.append("ip6tables -t mangle -A $CHAIN_MARK -o $iface -d $ipv6 -j MARK --set-mark $mark 2>/dev/null || true\n")
          sb.append("tc filter add dev $iface parent 1: protocol ipv6 prio 11 handle $mark fw flowid 1:$classId 2>/dev/null || true\n")
        }
      }
      return sb.toString()
    }

    fun buildFirewallSyncScript(
      devices: List<TrackedDevice>,
      upstreamIfaces: List<String>,
      ttlBypassEnabled: Boolean
    ): String {
      val sb = StringBuilder()

      // Ensure dedicated chains exist and are hooked exactly once at top of FORWARD / POSTROUTING
      for (bin in listOf("iptables", "ip6tables")) {
        sb.append("$bin -N $CHAIN_ACCT 2>/dev/null || true\n")
        sb.append("$bin -C FORWARD -j $CHAIN_ACCT 2>/dev/null || $bin -I FORWARD 1 -j $CHAIN_ACCT\n")
        sb.append("$bin -N $CHAIN_BLOCK 2>/dev/null || true\n")
        sb.append("$bin -C FORWARD -j $CHAIN_BLOCK 2>/dev/null || $bin -I FORWARD 1 -j $CHAIN_BLOCK\n")
        sb.append("$bin -F $CHAIN_BLOCK\n")
        sb.append("$bin -t mangle -N $CHAIN_MARK 2>/dev/null || true\n")
        sb.append("$bin -t mangle -C POSTROUTING -j $CHAIN_MARK 2>/dev/null || $bin -t mangle -A POSTROUTING -j $CHAIN_MARK\n")
        sb.append("$bin -t mangle -F $CHAIN_MARK\n")
      }

      // Per-device accounting rules (add only if missing so live byte counters aren't wiped on every sync!)
      for (dev in devices.filter { it.isOnline }) {
        val mac = dev.mac.lowercase(Locale.US)
        val iface = dev.iface ?: continue
        val ipv4 = dev.ipAddress
        if (!ipv4.isNullOrBlank()) {
          sb.append("iptables -C $CHAIN_ACCT -o $iface -d $ipv4 -m comment --comment tg_dl_$mac 2>/dev/null || ")
          sb.append("iptables -A $CHAIN_ACCT -o $iface -d $ipv4 -m comment --comment tg_dl_$mac\n")
          sb.append("iptables -C $CHAIN_ACCT -i $iface -s $ipv4 -m comment --comment tg_ul_$mac 2>/dev/null || ")
          sb.append("iptables -A $CHAIN_ACCT -i $iface -s $ipv4 -m comment --comment tg_ul_$mac\n")
        }
        val ipv6 = dev.ipv6Address
        if (!ipv6.isNullOrBlank()) {
          sb.append("ip6tables -C $CHAIN_ACCT -o $iface -d $ipv6 -m comment --comment tg_dl_$mac 2>/dev/null || ")
          sb.append("ip6tables -A $CHAIN_ACCT -o $iface -d $ipv6 -m comment --comment tg_dl_$mac\n")
          sb.append("ip6tables -C $CHAIN_ACCT -i $iface -s $ipv6 -m comment --comment tg_ul_$mac 2>/dev/null || ")
          sb.append("ip6tables -A $CHAIN_ACCT -i $iface -s $ipv6 -m comment --comment tg_ul_$mac\n")
        }
      }

      // Blocking rules
      for (dev in devices.filter { it.isBlocked }) {
        val mac = dev.mac.lowercase(Locale.US)
        sb.append("iptables -A $CHAIN_BLOCK -m mac --mac-source $mac -j DROP\n")
        sb.append("ip6tables -A $CHAIN_BLOCK -m mac --mac-source $mac -j DROP 2>/dev/null || true\n")
        if (!dev.ipAddress.isNullOrBlank()) {
          sb.append("iptables -A $CHAIN_BLOCK -d ${dev.ipAddress} -j DROP\n")
        }
        if (!dev.ipv6Address.isNullOrBlank()) {
          sb.append("ip6tables -A $CHAIN_BLOCK -d ${dev.ipv6Address} -j DROP 2>/dev/null || true\n")
        }
      }

      // Optional TTL=65 mangle rule for carrier hotspot-throttling bypass
      sb.append("iptables -t mangle -N $CHAIN_TTL 2>/dev/null || true\n")
      sb.append("iptables -t mangle -C POSTROUTING -j $CHAIN_TTL 2>/dev/null || iptables -t mangle -A POSTROUTING -j $CHAIN_TTL\n")
      sb.append("iptables -t mangle -F $CHAIN_TTL\n")
      if (ttlBypassEnabled) {
        for (iface in upstreamIfaces) {
          sb.append("iptables -t mangle -A $CHAIN_TTL -o $iface -j TTL --ttl-set 65 2>/dev/null || true\n")
        }
      }

      return sb.toString()
    }
  }

  private var lastGlobalIfaces: Set<String> = emptySet()
  private var lastTetherIfaces: Set<String> = emptySet()

  suspend fun probeDiagnostics(snapshot: InterfaceSnapshot, webRunning: Boolean): EngineDiagnostics {
    val hasRoot = shell.isRootAvailable()
    if (!hasRoot) {
      return EngineDiagnostics(
        hasRoot = false,
        suPath = shell.detectedSuPath(),
        webServerRunning = webRunning,
        lastError = "Root access not granted"
      )
    }

    val probeCmd = """
      which tc >/dev/null 2>&1 && echo "TC=1" || echo "TC=0"
      which iptables >/dev/null 2>&1 && echo "IPT=1" || echo "IPT=0"
      which ip6tables >/dev/null 2>&1 && echo "IP6T=1" || echo "IP6T=0"
      ip link show ifb0 >/dev/null 2>&1 && echo "IFB=1" || echo "IFB=0"
      if [ -r /proc/config.gz ]; then
        zcat /proc/config.gz 2>/dev/null | grep -q "CONFIG_NET_SCH_HTB=y" && echo "HTB=1" || echo "HTB=0"
      else
        echo "HTB=1"
      fi
      echo "OFFLOAD=$(settings get global tether_offload_disabled 2>/dev/null)"
    """.trimIndent()

    val res = shell.exec(probeCmd)
    val kv = res.stdout.lineSequence()
      .mapNotNull { line ->
        val i = line.indexOf('=')
        if (i > 0) line.substring(0, i).trim() to line.substring(i + 1).trim() else null
      }.toMap()

    return EngineDiagnostics(
      hasRoot = true,
      suPath = shell.detectedSuPath(),
      tcAvailable = kv["TC"] == "1",
      htbSupported = kv["HTB"] == "1",
      ifbSupported = kv["IFB"] == "1" || snapshot.ifb0Present,
      iptablesAvailable = kv["IPT"] == "1",
      ip6tablesAvailable = kv["IP6T"] == "1",
      bpfOffloadDisabled = kv["OFFLOAD"] == "1",
      activeUpstreamIfaces = snapshot.activeUpstreamIfaces,
      activeTetherIfaces = snapshot.activeTetherIfaces,
      tailscaleIp = snapshot.tailscaleIp,
      hotspotIp = snapshot.hotspotIp ?: snapshot.lanIp,
      webServerRunning = webRunning,
      lastAppliedSummary = "Ready"
    )
  }

  suspend fun discoverSnapshot(): InterfaceSnapshot {
    val res = shell.exec("ip -br addr; echo '___ROUTE___'; ip route show default 2>/dev/null | head -n 3")
    if (!res.isSuccess) return InterfaceSnapshot()
    val parts = res.stdout.split("___ROUTE___")
    return NetworkDiscovery.parseInterfaces(
      ipBrAddrOutput = parts.getOrElse(0) { "" },
      defaultRouteOutput = parts.getOrElse(1) { "" }
    )
  }

  suspend fun discoverNeighbors(snapshot: InterfaceSnapshot): List<DiscoveredNeighbor> {
    if (snapshot.activeTetherIfaces.isEmpty()) return emptyList()
    val cmd = """
      ip neigh show
      echo '___LEASES___'
      cat /data/misc/dhcp/dnsmasq.leases 2>/dev/null || true
      dumpsys tethering 2>/dev/null | grep -iE 'lease|hostname|client|192\.168\.|mac=' | head -n 80 || true
    """.trimIndent()
    val res = shell.exec(cmd)
    if (!res.isSuccess) return emptyList()
    val parts = res.stdout.split("___LEASES___")
    val hostnames = NetworkDiscovery.parseDhcpHostnames(parts.getOrElse(1) { "" })
    return NetworkDiscovery.parseNeighbors(
      ipNeighOutput = parts.getOrElse(0) { "" },
      hotspotIfaces = snapshot.hotspotIfaces.toSet(),
      usbIfaces = snapshot.usbIfaces.toSet(),
      hostnames = hostnames
    )
  }

  suspend fun readInterfaceByteCounters(): Map<String, TrafficCounters> {
    val res = shell.exec("cat /proc/net/dev")
    if (!res.isSuccess) return emptyMap()
    return NetworkDiscovery.parseProcNetDev(res.stdout)
  }

  suspend fun readPerDeviceCounters(): Map<String, TrafficCounters> {
    val res = shell.exec(
      "iptables -L $CHAIN_ACCT -vnx 2>/dev/null || true; " +
        "ip6tables -L $CHAIN_ACCT -vnx 2>/dev/null || true"
    )
    if (!res.isSuccess) return emptyMap()
    return parseAccountingCounters(res.stdout)
  }

  suspend fun applyPolicy(
    policy: SpeedPolicy,
    snapshot: InterfaceSnapshot,
    devices: List<TrackedDevice>
  ): ShellResult {
    val sb = StringBuilder()

    // Optionally disable Android BPF tether offload so iptables FORWARD + tc see all tethered packets
    if (policy.disableBpfOffload && snapshot.activeTetherIfaces.isNotEmpty()) {
      sb.append("settings put global tether_offload_disabled 1 2>/dev/null || true\n")
    }

    // 1. Firewall accounting, blocking & TTL
    sb.append(
      buildFirewallSyncScript(
        devices = devices,
        upstreamIfaces = snapshot.activeUpstreamIfaces,
        ttlBypassEnabled = policy.masterEnabled && policy.ttlBypassEnabled
      )
    )

    // 2. Global device shaping via ifb0
    val allUpstreams = (lastGlobalIfaces + snapshot.activeUpstreamIfaces).toList()
    val applyGlobal = policy.masterEnabled && policy.globalEnabled && policy.globalLimitKbps > 0
    if (applyGlobal) {
      // Clear stale interfaces first, then apply to active upstreams
      for (stale in lastGlobalIfaces - snapshot.activeUpstreamIfaces.toSet()) {
        sb.append("tc filter del dev $stale ingress pref $INGRESS_PRIO 2>/dev/null || true\n")
      }
      sb.append(
        buildGlobalShapingScript(
          upstreamIfaces = snapshot.activeUpstreamIfaces,
          enabled = true,
          limitKbps = policy.globalLimitKbps
        )
      )
      lastGlobalIfaces = snapshot.activeUpstreamIfaces.toSet()
    } else {
      sb.append(
        buildGlobalShapingScript(
          upstreamIfaces = allUpstreams,
          enabled = false,
          limitKbps = 0
        )
      )
      lastGlobalIfaces = emptySet()
    }

    // 3. Shared Hotspot & USB Tethering shaping + Per-Client HTB classes
    val activeHotspot = snapshot.hotspotIfaces.toSet()
    val activeUsb = snapshot.usbIfaces.toSet()
    val staleTethers = lastTetherIfaces - (activeHotspot + activeUsb)
    for (stale in staleTethers) {
      sb.append("tc qdisc del dev $stale root 2>/dev/null || true\n")
    }

    for (iface in activeHotspot) {
      val clients = devices.filter { it.iface == iface && it.isOnline }
      sb.append(
        buildTetherShapingScript(
          iface = iface,
          sharedLimitEnabled = policy.masterEnabled && policy.hotspotEnabled,
          sharedLimitKbps = policy.hotspotLimitKbps,
          clientsOnIface = if (policy.masterEnabled) clients else emptyList()
        )
      )
    }

    for (iface in activeUsb) {
      val clients = devices.filter { it.iface == iface && it.isOnline }
      sb.append(
        buildTetherShapingScript(
          iface = iface,
          sharedLimitEnabled = policy.masterEnabled && policy.usbEnabled,
          sharedLimitKbps = policy.usbLimitKbps,
          clientsOnIface = if (policy.masterEnabled) clients else emptyList()
        )
      )
    }

    lastTetherIfaces = activeHotspot + activeUsb
    return shell.exec(sb.toString())
  }

  suspend fun cleanupAll(snapshot: InterfaceSnapshot): ShellResult {
    val sb = StringBuilder()
    for (iface in (lastGlobalIfaces + snapshot.activeUpstreamIfaces)) {
      sb.append("tc filter del dev $iface ingress pref $INGRESS_PRIO 2>/dev/null || true\n")
    }
    sb.append("tc qdisc del dev ifb0 root 2>/dev/null || true\n")
    for (iface in (lastTetherIfaces + snapshot.activeTetherIfaces)) {
      sb.append("tc qdisc del dev $iface root 2>/dev/null || true\n")
    }
    for (bin in listOf("iptables", "ip6tables")) {
      sb.append("$bin -D FORWARD -j $CHAIN_ACCT 2>/dev/null || true\n")
      sb.append("$bin -F $CHAIN_ACCT 2>/dev/null || true\n")
      sb.append("$bin -X $CHAIN_ACCT 2>/dev/null || true\n")
      sb.append("$bin -D FORWARD -j $CHAIN_BLOCK 2>/dev/null || true\n")
      sb.append("$bin -F $CHAIN_BLOCK 2>/dev/null || true\n")
      sb.append("$bin -X $CHAIN_BLOCK 2>/dev/null || true\n")
      sb.append("$bin -t mangle -D POSTROUTING -j $CHAIN_MARK 2>/dev/null || true\n")
      sb.append("$bin -t mangle -F $CHAIN_MARK 2>/dev/null || true\n")
      sb.append("$bin -t mangle -X $CHAIN_MARK 2>/dev/null || true\n")
    }
    sb.append("iptables -t mangle -D POSTROUTING -j $CHAIN_TTL 2>/dev/null || true\n")
    sb.append("iptables -t mangle -F $CHAIN_TTL 2>/dev/null || true\n")
    sb.append("iptables -t mangle -X $CHAIN_TTL 2>/dev/null || true\n")
    lastGlobalIfaces = emptySet()
    lastTetherIfaces = emptySet()
    return shell.exec(sb.toString())
  }
}
