package dev.husoelrey.tetherguard.model

import java.util.Locale
import kotlin.math.roundToInt

enum class DeviceCategory(val label: String) {
  PHONE("Phone"),
  TABLET("Tablet"),
  PC("PC"),
  OTHER("Other");

  companion object {
    fun fromName(raw: String?): DeviceCategory =
      entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: OTHER
  }
}

enum class ConnectionType(val label: String) {
  WIFI_HOTSPOT("Wi-Fi Hotspot"),
  USB_TETHER("USB Tethering"),
  UNKNOWN("Shared");

  companion object {
    fun fromName(raw: String?): ConnectionType =
      entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: UNKNOWN
  }
}

enum class SpeedUnit(val suffix: String) {
  MBPS("Mbps"),
  KBPS("KB/s");

  companion object {
    fun fromName(raw: String?): SpeedUnit =
      entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: MBPS
  }
}

object SpeedFormat {
  const val KBPS_PER_MBPS = 125 // 1 Mbps = 1,000,000 bits/s = 125,000 bytes/s = 125 KB/s
  const val MIN_LIMIT_KBPS = 16 // 128 kbit/s
  const val MAX_LIMIT_KBPS = 25000 // 200 Mbps

  fun mbpsToKbps(mbps: Double): Int = (mbps * KBPS_PER_MBPS).roundToInt().coerceIn(0, MAX_LIMIT_KBPS)

  fun kbpsToMbps(kbps: Int): Double = kbps.toDouble() / KBPS_PER_MBPS

  fun kbpsToKbit(kbps: Int): Int = (kbps * 8).coerceAtLeast(64)

  fun formatLimit(kbps: Int, unit: SpeedUnit): String {
    if (kbps <= 0) return "Unlimited"
    return when (unit) {
      SpeedUnit.KBPS -> "$kbps KB/s"
      SpeedUnit.MBPS -> {
        val mbps = kbpsToMbps(kbps)
        if (mbps >= 10.0 || mbps == mbps.toInt().toDouble()) {
          String.format(Locale.US, "%.0f Mbps", mbps)
        } else {
          String.format(Locale.US, "%.1f Mbps", mbps)
        }
      }
    }
  }

  fun formatLiveRate(bytesPerSec: Long, unit: SpeedUnit): String {
    val safe = bytesPerSec.coerceAtLeast(0L)
    return when (unit) {
      SpeedUnit.KBPS -> when {
        safe >= 1024L * 1024L -> String.format(Locale.US, "%.2f MB/s", safe / (1024.0 * 1024.0))
        safe >= 1024L -> String.format(Locale.US, "%.0f KB/s", safe / 1024.0)
        else -> "$safe B/s"
      }
      SpeedUnit.MBPS -> {
        val bitsPerSec = safe * 8.0
        when {
          bitsPerSec >= 1_000_000.0 -> String.format(Locale.US, "%.1f Mbps", bitsPerSec / 1_000_000.0)
          bitsPerSec >= 1_000.0 -> String.format(Locale.US, "%.0f Kbps", bitsPerSec / 1_000.0)
          else -> "0 Kbps"
        }
      }
    }
  }

  fun formatBytes(bytes: Long): String {
    val safe = bytes.coerceAtLeast(0L)
    val kb = 1024.0
    val mb = kb * 1024.0
    val gb = mb * 1024.0
    return when {
      safe >= gb -> String.format(Locale.US, "%.2f GB", safe / gb)
      safe >= mb -> String.format(Locale.US, "%.1f MB", safe / mb)
      safe >= kb -> String.format(Locale.US, "%.0f KB", safe / kb)
      else -> "$safe B"
    }
  }
}

data class TrafficCounters(
  val rxBytes: Long = 0L,
  val txBytes: Long = 0L
) {
  val totalBytes: Long get() = rxBytes + txBytes
}

data class TrackedDevice(
  val mac: String,
  val ipAddress: String? = null,
  val ipv6Address: String? = null,
  val iface: String? = null,
  val hostname: String? = null,
  val customName: String? = null,
  val vendor: String? = null,
  val category: DeviceCategory = DeviceCategory.OTHER,
  val connectionType: ConnectionType = ConnectionType.WIFI_HOTSPOT,
  val isOnline: Boolean = false,
  val isRandomizedMac: Boolean = false,
  val isBlocked: Boolean = false,
  val customLimitKbps: Int = 0, // 0 = inherit shared limit
  val todayRxBytes: Long = 0L,
  val todayTxBytes: Long = 0L,
  val monthRxBytes: Long = 0L,
  val monthTxBytes: Long = 0L,
  val totalRxBytes: Long = 0L,
  val totalTxBytes: Long = 0L,
  val currentRxBps: Long = 0L,
  val currentTxBps: Long = 0L,
  val lastSeenMs: Long = 0L
) {
  val displayName: String
    get() = customName?.takeIf { it.isNotBlank() }
      ?: hostname?.takeIf { it.isNotBlank() }
      ?: vendor?.let { "$it ${category.label}" }
      ?: mac.uppercase(Locale.US)

  val todayTotalBytes: Long get() = todayRxBytes + todayTxBytes
  val monthTotalBytes: Long get() = monthRxBytes + monthTxBytes
}

data class SpeedPolicy(
  val masterEnabled: Boolean = true,
  val globalEnabled: Boolean = true,
  val globalLimitKbps: Int = 2500, // 20 Mbps (main pipe: host + all shared clients)
  val hotspotEnabled: Boolean = false, // Off by default = follows Total Speed Cap
  val hotspotLimitKbps: Int = 2500,
  val usbEnabled: Boolean = false, // Off by default = follows Total Speed Cap
  val usbLimitKbps: Int = 2500,
  val ttlBypassEnabled: Boolean = false,
  val disableBpfOffload: Boolean = true,
  val vpnShareEnabled: Boolean = false,
  val vpnShareKillSwitch: Boolean = false
) {
  /** Effective download ceiling experienced by Wi-Fi Hotspot clients (0 = unlimited). */
  fun effectiveHotspotKbps(): Int {
    if (!masterEnabled) return 0
    val g = if (globalEnabled && globalLimitKbps > 0) globalLimitKbps else Int.MAX_VALUE
    val h = if (hotspotEnabled && hotspotLimitKbps > 0) hotspotLimitKbps else Int.MAX_VALUE
    val m = minOf(g, h)
    return if (m == Int.MAX_VALUE) 0 else m
  }

  /** Effective download ceiling experienced by USB tethered clients (0 = unlimited). */
  fun effectiveUsbKbps(): Int {
    if (!masterEnabled) return 0
    val g = if (globalEnabled && globalLimitKbps > 0) globalLimitKbps else Int.MAX_VALUE
    val u = if (usbEnabled && usbLimitKbps > 0) usbLimitKbps else Int.MAX_VALUE
    val m = minOf(g, u)
    return if (m == Int.MAX_VALUE) 0 else m
  }

  /** When Total Speed Cap is lowered, clamp active sub-caps so the UI never contradicts the real ceiling. */
  fun withGlobalLimit(newKbps: Int): SpeedPolicy {
    val safe = newKbps.coerceIn(SpeedFormat.MIN_LIMIT_KBPS, SpeedFormat.MAX_LIMIT_KBPS)
    return copy(
      globalLimitKbps = safe,
      hotspotLimitKbps = if (globalEnabled && hotspotEnabled && hotspotLimitKbps > safe) safe else hotspotLimitKbps,
      usbLimitKbps = if (globalEnabled && usbEnabled && usbLimitKbps > safe) safe else usbLimitKbps
    )
  }
}

data class QuotaConfig(
  val monthlyLimitGb: Double = 80.0,
  val resetDayOfMonth: Int = 1
) {
  val monthlyLimitBytes: Long get() = (monthlyLimitGb * 1024.0 * 1024.0 * 1024.0).toLong()
}

data class WebUiConfig(
  val enabled: Boolean = false,
  val port: Int = 8888,
  val pin: String = "4829",
  val requirePin: Boolean = false
)

data class AppSettings(
  val speedUnit: SpeedUnit = SpeedUnit.MBPS,
  val autoStartOnBoot: Boolean = true,
  val quota: QuotaConfig = QuotaConfig(),
  val policy: SpeedPolicy = SpeedPolicy(),
  val webUi: WebUiConfig = WebUiConfig()
)

data class InterfaceSnapshot(
  val mobileIfaces: List<String> = emptyList(),
  val wifiIface: String? = null,
  val defaultRouteIface: String? = null,
  val hotspotIfaces: List<String> = emptyList(),
  val usbIfaces: List<String> = emptyList(),
  val tailscaleIp: String? = null,
  val hotspotIp: String? = null,
  val lanIp: String? = null,
  val activeVpnIface: String? = null,
  val activeVpnHasIpv6: Boolean = false,
  val ifb0Present: Boolean = false,
  val ifb1Present: Boolean = false
) {
  val activeTetherIfaces: List<String> get() = hotspotIfaces + usbIfaces
  val activeUpstreamIfaces: List<String>
    get() = when {
      mobileIfaces.isNotEmpty() -> mobileIfaces
      !defaultRouteIface.isNullOrBlank() -> listOf(defaultRouteIface)
      !wifiIface.isNullOrBlank() -> listOf(wifiIface)
      else -> emptyList()
    }
}

data class EngineDiagnostics(
  val hasRoot: Boolean = false,
  val suPath: String? = null,
  val tcAvailable: Boolean = false,
  val htbSupported: Boolean = false,
  val ifbSupported: Boolean = false,
  val iptablesAvailable: Boolean = false,
  val ip6tablesAvailable: Boolean = false,
  val bpfOffloadDisabled: Boolean = false,
  val activeUpstreamIfaces: List<String> = emptyList(),
  val activeTetherIfaces: List<String> = emptyList(),
  val tailscaleIp: String? = null,
  val hotspotIp: String? = null,
  val activeVpnIface: String? = null,
  val vpnShareActive: Boolean = false,
  val webServerRunning: Boolean = false,
  val lastAppliedSummary: String = "Idle",
  val lastError: String? = null
)

data class CategoryBreakdown(
  val pcBytes: Long = 0L,
  val phoneBytes: Long = 0L,
  val tabletBytes: Long = 0L,
  val otherBytes: Long = 0L,
  val thisDeviceBytes: Long = 0L
) {
  val totalBytes: Long get() = pcBytes + phoneBytes + tabletBytes + otherBytes + thisDeviceBytes
}

data class ModemTelemetry(
  val batteryLevel: Int = -1,
  val batteryTempC: Double = 0.0,
  val batteryVoltageMv: Int = 0,
  val chargingSource: String = "Battery",
  val operatorName: String = "",
  val simState: String = "",
  val networkType: String = "",
  val lteBand: String = "",
  val rsrpDbm: Int? = null,
  val rsrqDb: Int? = null,
  val sinrDb: Int? = null,
  val signalBars: Int = 0,
  val memUsedMb: Int = 0,
  val memTotalMb: Int = 0,
  val uptimeSeconds: Long = 0L,
  val tailscaleIp: String? = null,
  val hotspotActive: Boolean = false,
  val activeVpnIface: String? = null,
  val vpnShareActive: Boolean = false
)

data class TetherGuardUiState(
  val serviceRunning: Boolean = false,
  val settings: AppSettings = AppSettings(),
  val diagnostics: EngineDiagnostics = EngineDiagnostics(),
  val telemetry: ModemTelemetry = ModemTelemetry(),
  val devices: List<TrackedDevice> = emptyList(),
  val thisDeviceToday: TrafficCounters = TrafficCounters(),
  val thisDeviceMonth: TrafficCounters = TrafficCounters(),
  val liveTotalRxBps: Long = 0L,
  val liveTotalTxBps: Long = 0L,
  val todayBreakdown: CategoryBreakdown = CategoryBreakdown(),
  val monthBreakdown: CategoryBreakdown = CategoryBreakdown(),
  val lastUpdatedMs: Long = 0L
) {
  val onlineDevices: List<TrackedDevice> get() = devices.filter { it.isOnline }
  val offlineDevices: List<TrackedDevice> get() = devices.filter { !it.isOnline }
  val monthTotalBytes: Long get() = monthBreakdown.totalBytes
  val todayTotalBytes: Long get() = todayBreakdown.totalBytes
}
