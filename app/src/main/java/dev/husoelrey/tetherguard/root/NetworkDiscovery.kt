package dev.husoelrey.tetherguard.root

import dev.husoelrey.tetherguard.model.ConnectionType
import dev.husoelrey.tetherguard.model.DeviceCategory
import dev.husoelrey.tetherguard.model.InterfaceSnapshot
import dev.husoelrey.tetherguard.model.TrafficCounters
import java.util.Locale

data class DiscoveredNeighbor(
  val mac: String,
  val ipAddress: String?,
  val ipv6Address: String?,
  val iface: String,
  val connectionType: ConnectionType,
  val state: String,
  val hostname: String?,
  val vendor: String?,
  val guessedCategory: DeviceCategory,
  val isRandomizedMac: Boolean
)

object NetworkDiscovery {
  private val mobileRegex = Regex("^(ccmni\\d+|rmnet_data\\d+|rmnet\\d+|wwan\\d+|pdp\\d+|seth_lte\\d+)$")
  private val hotspotRegex = Regex("^(ap\\d+|softap\\d+|swlan\\d+|ap_br_ap\\d+|wlan[1-9]\\d*)$")
  private val usbRegex = Regex("^(rndis\\d+|ncm\\d+|usb\\d+)$")
  private val vpnIfaceRegex = Regex("^(tun\\d+|wg\\d+|ppp\\d+|tailscale\\d+)$")
  private val ipv4Regex = Regex("(\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3})(/\\d+)?")
  private val ipv6Regex = Regex("([0-9a-fA-F:]+:[0-9a-fA-F:]+)(/\\d+)?")
  private val macRegex = Regex("([0-9a-fA-F]{2}:){5}[0-9a-fA-F]{2}")

  fun parseInterfaces(
    ipBrAddrOutput: String,
    defaultRouteOutput: String = "",
    allDefaultRoutesOutput: String = ""
  ): InterfaceSnapshot {
    val mobile = mutableListOf<String>()
    val hotspot = mutableListOf<String>()
    val usb = mutableListOf<String>()
    var wifi: String? = null
    var tailscaleIp: String? = null
    var hotspotIp: String? = null
    var lanIp: String? = null
    var ifb0 = false
    var ifb1 = false

    data class VpnCandidate(
      val iface: String,
      val isTailscaleOnly: Boolean,
      val hasGlobalIpv6: Boolean
    )
    val vpnCandidates = mutableListOf<VpnCandidate>()

    val defaultIface = Regex("\\bdev\\s+(\\S+)").find(defaultRouteOutput)?.groupValues?.getOrNull(1)
    val ifacesWithDefaultRoute = Regex("\\bdev\\s+(\\S+)")
      .findAll(allDefaultRoutesOutput)
      .map { it.groupValues[1] }
      .toSet()

    for (rawLine in ipBrAddrOutput.lineSequence()) {
      val line = rawLine.trim()
      if (line.isEmpty()) continue
      val parts = line.split(Regex("\\s+"))
      if (parts.size < 2) continue
      val iface = parts[0].substringBefore("@")
      val state = parts[1].uppercase(Locale.US)
      val rest = parts.drop(2).joinToString(" ")
      val ipv4s = ipv4Regex.findAll(rest).map { it.groupValues[1] }.toList()
      val ipv6s = ipv6Regex.findAll(rest).map { it.groupValues[1].lowercase(Locale.US) }.toList()
      val isUp = state == "UP" || (state == "UNKNOWN" && ipv4s.isNotEmpty())

      when {
        iface == "ifb0" -> ifb0 = true
        iface == "ifb1" -> ifb1 = true
        vpnIfaceRegex.matches(iface) && isUp && ipv4s.isNotEmpty() -> {
          val ts = ipv4s.firstOrNull { isTailscaleIp(it) }
          if (ts != null) tailscaleIp = ts
          val isTailscaleOnly = iface.startsWith("tailscale") ||
            (ipv4s.isNotEmpty() && ipv4s.all { isTailscaleIp(it) })
          val hasGlobalIpv6 = ipv6s.any { ip ->
            !ip.startsWith("fe80:") && !ip.startsWith("::1") && !ip.startsWith("fd7a:115c:a1e0:")
          }
          vpnCandidates += VpnCandidate(iface, isTailscaleOnly, hasGlobalIpv6)
        }
        mobileRegex.matches(iface) && isUp && ipv4s.isNotEmpty() -> {
          mobile += iface
        }
        hotspotRegex.matches(iface) && isUp -> {
          hotspot += iface
          if (hotspotIp == null) {
            hotspotIp = ipv4s.firstOrNull { !it.startsWith("127.") }
          }
        }
        usbRegex.matches(iface) && isUp -> {
          usb += iface
          if (hotspotIp == null) {
            hotspotIp = ipv4s.firstOrNull { !it.startsWith("127.") }
          }
        }
        iface == "wlan0" && isUp -> {
          wifi = iface
          lanIp = ipv4s.firstOrNull { !it.startsWith("127.") }
        }
      }
    }

    // Prefer a real internet VPN (non-Tailscale tun/wg/ppp) first; fall back to Tailscale only if it carries a default route (Exit Node)
    val chosenVpn = vpnCandidates.firstOrNull { !it.isTailscaleOnly && it.iface in ifacesWithDefaultRoute }
      ?: vpnCandidates.firstOrNull { !it.isTailscaleOnly }
      ?: vpnCandidates.firstOrNull { it.isTailscaleOnly && it.iface in ifacesWithDefaultRoute }

    return InterfaceSnapshot(
      mobileIfaces = mobile.distinct(),
      wifiIface = wifi,
      defaultRouteIface = defaultIface,
      hotspotIfaces = hotspot.distinct(),
      usbIfaces = usb.distinct(),
      tailscaleIp = tailscaleIp,
      hotspotIp = hotspotIp,
      lanIp = lanIp,
      activeVpnIface = chosenVpn?.iface,
      activeVpnHasIpv6 = chosenVpn?.hasGlobalIpv6 == true,
      ifb0Present = ifb0,
      ifb1Present = ifb1
    )
  }

  fun parseProcNetDev(procNetDevOutput: String): Map<String, TrafficCounters> {
    val result = mutableMapOf<String, TrafficCounters>()
    for (rawLine in procNetDevOutput.lineSequence()) {
      val idx = rawLine.indexOf(':')
      if (idx <= 0) continue
      val iface = rawLine.substring(0, idx).trim()
      val nums = rawLine.substring(idx + 1).trim().split(Regex("\\s+"))
      if (nums.size < 10) continue
      val rx = nums[0].toLongOrNull() ?: continue
      val tx = nums[8].toLongOrNull() ?: continue
      result[iface] = TrafficCounters(rxBytes = rx, txBytes = tx)
    }
    return result
  }

  fun parseDhcpHostnames(dumpsysAndLeases: String): Map<String, String> {
    val map = mutableMapOf<String, String>() // normalized mac or ip -> hostname
    for (rawLine in dumpsysAndLeases.lineSequence()) {
      val line = rawLine.trim()
      if (line.isEmpty()) continue
      val mac = macRegex.find(line)?.value?.lowercase(Locale.US)
      val ip = ipv4Regex.find(line)?.groupValues?.getOrNull(1)

      // Match patterns like "hostname=DESKTOP-ABC", "name=Huseyin-PC", or dnsmasq "expiry mac ip hostname"
      val explicit = Regex("(?:hostname|name|host)\\s*[=:]\\s*([A-Za-z0-9._-]{2,48})", RegexOption.IGNORE_CASE)
        .find(line)?.groupValues?.getOrNull(1)
      if (explicit != null && !explicit.equals("null", ignoreCase = true) && explicit != "*") {
        if (mac != null) map[mac] = explicit
        if (ip != null) map[ip] = explicit
        continue
      }

      // dnsmasq lease format: <timestamp> <mac> <ip> <hostname> <clientid>
      val tokens = line.split(Regex("\\s+"))
      if (tokens.size >= 4 && tokens[0].all { it.isDigit() } && macRegex.matches(tokens[1])) {
        val host = tokens[3]
        if (host != "*" && host.length >= 2) {
          map[tokens[1].lowercase(Locale.US)] = host
          map[tokens[2]] = host
        }
      }
    }
    return map
  }

  fun parseNeighbors(
    ipNeighOutput: String,
    hotspotIfaces: Set<String>,
    usbIfaces: Set<String>,
    hostnames: Map<String, String> = emptyMap()
  ): List<DiscoveredNeighbor> {
    val tetherIfaces = hotspotIfaces + usbIfaces
    if (tetherIfaces.isEmpty()) return emptyList()

    data class Acc(
      val mac: String,
      var ipv4: String? = null,
      var ipv6: String? = null,
      var iface: String,
      var connType: ConnectionType,
      var bestState: String
    )

    val byMac = linkedMapOf<String, Acc>()
    val activeStates = setOf("REACHABLE", "DELAY", "PROBE", "STALE", "PERMANENT")

    for (rawLine in ipNeighOutput.lineSequence()) {
      val line = rawLine.trim()
      if (line.isEmpty()) continue
      val tokens = line.split(Regex("\\s+"))
      if (tokens.size < 5) continue

      val ip = tokens[0]
      val devIdx = tokens.indexOf("dev")
      val llIdx = tokens.indexOf("lladdr")
      if (devIdx < 0 || devIdx + 1 >= tokens.size || llIdx < 0 || llIdx + 1 >= tokens.size) continue

      val iface = tokens[devIdx + 1]
      if (iface !in tetherIfaces) continue

      val mac = tokens[llIdx + 1].lowercase(Locale.US)
      if (!macRegex.matches(mac) || mac == "00:00:00:00:00:00") continue

      val state = tokens.last().uppercase(Locale.US)
      if (state !in activeStates) continue

      val connType = when {
        iface in usbIfaces -> ConnectionType.USB_TETHER
        iface in hotspotIfaces -> ConnectionType.WIFI_HOTSPOT
        else -> ConnectionType.UNKNOWN
      }

      val existing = byMac[mac]
      if (existing == null) {
        val isV6 = ip.contains(":")
        byMac[mac] = Acc(
          mac = mac,
          ipv4 = if (!isV6) ip else null,
          ipv6 = if (isV6 && !ip.startsWith("fe80:")) ip else null,
          iface = iface,
          connType = connType,
          bestState = state
        )
      } else {
        val isV6 = ip.contains(":")
        if (!isV6) {
          existing.ipv4 = ip
        } else if (!ip.startsWith("fe80:")) {
          existing.ipv6 = ip
        }
        if (state == "REACHABLE") {
          existing.bestState = state
        }
      }
    }

    return byMac.values.map { acc ->
      val hostname = hostnames[acc.mac] ?: acc.ipv4?.let { hostnames[it] }
      val randomized = isLocallyAdministeredMac(acc.mac)
      val vendor = if (!randomized) OuiVendorLookup.lookupVendor(acc.mac) else null
      val category = OuiVendorLookup.guessCategory(
        connectionType = acc.connType,
        hostname = hostname,
        vendor = vendor
      )
      DiscoveredNeighbor(
        mac = acc.mac,
        ipAddress = acc.ipv4,
        ipv6Address = acc.ipv6,
        iface = acc.iface,
        connectionType = acc.connType,
        state = acc.bestState,
        hostname = hostname,
        vendor = vendor,
        guessedCategory = category,
        isRandomizedMac = randomized
      )
    }
  }

  fun isLocallyAdministeredMac(mac: String): Boolean {
    val firstOctet = mac.substringBefore(':').toIntOrNull(16) ?: return false
    return (firstOctet and 0x02) != 0
  }

  private fun isTailscaleIp(ip: String): Boolean {
    val octets = ip.split('.')
    if (octets.size != 4) return false
    val a = octets[0].toIntOrNull() ?: return false
    val b = octets[1].toIntOrNull() ?: return false
    return a == 100 && b in 64..127
  }
}

object OuiVendorLookup {
  private val ouiVendors: Map<String, String> = mapOf(
    // Intel / PC Wi-Fi & Ethernet
    "00:1b:21" to "Intel",
    "00:1e:64" to "Intel",
    "00:21:6a" to "Intel",
    "24:77:03" to "Intel",
    "3c:a9:f4" to "Intel",
    "48:51:b7" to "Intel",
    "5c:e0:c5" to "Intel",
    "60:57:18" to "Intel",
    "7c:7a:91" to "Intel",
    "80:86:f2" to "Intel",
    "94:65:9c" to "Intel",
    "a4:c4:94" to "Intel",
    "b4:6b:fc" to "Intel",
    "c8:21:58" to "Intel",
    "d4:3b:04" to "Intel",
    "e4:a4:71" to "Intel",
    "f8:16:54" to "Intel",
    // Realtek / Dell / HP / Lenovo / Asus
    "00:e0:4c" to "Realtek",
    "52:54:00" to "QEMU/PC",
    "00:14:22" to "Dell",
    "18:03:73" to "Dell",
    "d4:be:d9" to "Dell",
    "3c:d9:2b" to "HP",
    "9c:8e:99" to "HP",
    "00:21:cc" to "Lenovo",
    "54:ee:75" to "Lenovo",
    "70:5a:0f" to "HP",
    "04:d4:c4" to "ASUS",
    "2c:fd:a1" to "ASUS",
    "b0:6e:bf" to "ASUS",
    // Apple
    "00:1c:b3" to "Apple",
    "28:cf:e9" to "Apple",
    "3c:15:c2" to "Apple",
    "58:55:ca" to "Apple",
    "70:56:81" to "Apple",
    "8c:85:90" to "Apple",
    "a4:83:e7" to "Apple",
    "dc:a9:04" to "Apple",
    "f0:18:98" to "Apple",
    // Samsung
    "00:12:47" to "Samsung",
    "18:3a:2d" to "Samsung",
    "34:23:ba" to "Samsung",
    "50:01:bb" to "Samsung",
    "78:47:1d" to "Samsung",
    "94:35:0a" to "Samsung",
    "bc:14:85" to "Samsung",
    "cc:07:ab" to "Samsung",
    // Huawei / Honor
    "00:e0:fc" to "Huawei",
    "20:08:ed" to "Huawei",
    "48:46:fb" to "Huawei",
    "70:72:3c" to "Huawei",
    "88:cf:98" to "Huawei",
    "c8:d1:5e" to "Huawei",
    // Xiaomi / Redmi / Poco
    "04:cf:8c" to "Xiaomi",
    "28:6c:07" to "Xiaomi",
    "50:8f:4c" to "Xiaomi",
    "64:b4:73" to "Xiaomi",
    "7c:1d:d9" to "Xiaomi",
    "f8:a4:5f" to "Xiaomi",
    // OPPO / Realme / OnePlus
    "1c:77:f6" to "Realme/OPPO",
    "2c:5b:b8" to "Realme/OPPO",
    "60:3a:af" to "Realme/OPPO",
    "94:65:2d" to "OnePlus",
    "c0:ee:fb" to "OnePlus",
    // Google
    "3c:5a:b4" to "Google",
    "94:eb:2c" to "Google",
    "f4:f5:d8" to "Google"
  )

  fun lookupVendor(mac: String): String? {
    val prefix = mac.lowercase(Locale.US).take(8)
    return ouiVendors[prefix]
  }

  fun guessCategory(
    connectionType: ConnectionType,
    hostname: String?,
    vendor: String?
  ): DeviceCategory {
    if (connectionType == ConnectionType.USB_TETHER) return DeviceCategory.PC

    val h = hostname?.lowercase(Locale.US).orEmpty()
    if (h.isNotEmpty()) {
      when {
        h.contains("ipad") || h.contains("matepad") || h.contains("tablet") ||
          h.contains("galaxy-tab") || h.contains("tab-") || h.contains("dbr-w09") ->
          return DeviceCategory.TABLET

        h.contains("desktop") || h.contains("laptop") || h.contains("macbook") ||
          h.contains("thinkpad") || h.contains("ideapad") || h.contains("windows") ||
          h.contains("ubuntu") || h.contains("arch") || h.contains("fedora") ||
          h.contains("pc") || h.contains("msi") || h.contains("vivobook") ->
          return DeviceCategory.PC

        h.contains("phone") || h.contains("iphone") || h.contains("realme") ||
          h.contains("rmx") || h.contains("pixel") || h.contains("galaxy") ||
          h.contains("redmi") || h.contains("poco") || h.contains("oneplus") ||
          h.contains("android") ->
          return DeviceCategory.PHONE
      }
    }

    val v = vendor?.lowercase(Locale.US).orEmpty()
    return when {
      v in setOf("intel", "realtek", "dell", "hp", "lenovo", "asus", "qemu/pc") -> DeviceCategory.PC
      v in setOf("realme/oppo", "oneplus", "xiaomi", "google", "samsung") -> DeviceCategory.PHONE
      else -> DeviceCategory.OTHER
    }
  }
}
