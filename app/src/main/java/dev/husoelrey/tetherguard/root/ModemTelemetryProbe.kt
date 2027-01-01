package dev.husoelrey.tetherguard.root

import dev.husoelrey.tetherguard.model.InterfaceSnapshot
import dev.husoelrey.tetherguard.model.ModemTelemetry

/**
 * Lightweight root telemetry probe for battery, thermal, LTE RF signal (RSRP/RSRQ/SINR/Band),
 * memory and uptime. Designed to run in a single shell invocation (~20ms).
 */
class ModemTelemetryProbe(
  private val shell: ShellExecutor
) {
  suspend fun probe(snapshot: InterfaceSnapshot): ModemTelemetry {
    val cmd = """
      echo "===BAT==="
      dumpsys battery 2>/dev/null | grep -E 'AC powered|USB powered|Wireless powered|status:|level:|voltage:|temperature:'
      echo "===MEM==="
      head -n 5 /proc/meminfo 2>/dev/null
      echo "===UP==="
      cat /proc/uptime 2>/dev/null
      echo "===PROP==="
      echo "op=$(getprop gsm.operator.alpha)"
      echo "sim=$(getprop gsm.sim.state)"
      echo "===TEL==="
      dumpsys telephony.registry 2>/dev/null | grep -E 'mServiceState=|mSignalStrength=' | head -n 6
    """.trimIndent()
    val res = shell.exec(cmd)
    if (!res.isSuccess && res.stdout.isBlank()) {
      return ModemTelemetry(
        tailscaleIp = snapshot.tailscaleIp,
        hotspotActive = snapshot.hotspotIfaces.isNotEmpty()
      )
    }
    return parseProbeOutput(
      output = res.stdout,
      tailscaleIp = snapshot.tailscaleIp,
      hotspotActive = snapshot.hotspotIfaces.isNotEmpty()
    )
  }

  companion object {
    private const val UNAVAILABLE = 2147483647

    fun parseProbeOutput(
      output: String,
      tailscaleIp: String? = null,
      hotspotActive: Boolean = false
    ): ModemTelemetry {
      val sections = splitSections(output)

      // 1. Battery
      val bat = sections["BAT"].orEmpty()
      val acPowered = bat.contains("AC powered: true")
      val usbPowered = bat.contains("USB powered: true")
      val wirelessPowered = bat.contains("Wireless powered: true")
      val batStatus = Regex("""^\s*status:\s*(\d+)""", RegexOption.MULTILINE).find(bat)?.groupValues?.get(1)?.toIntOrNull() ?: 0
      val level = Regex("""^\s*level:\s*(\d+)""", RegexOption.MULTILINE).find(bat)?.groupValues?.get(1)?.toIntOrNull() ?: -1
      val voltage = Regex("""^\s*voltage:\s*(\d+)""", RegexOption.MULTILINE).find(bat)?.groupValues?.get(1)?.toIntOrNull() ?: 0
      val tempTenths = Regex("""^\s*temperature:\s*(-?\d+)""", RegexOption.MULTILINE).find(bat)?.groupValues?.get(1)?.toIntOrNull() ?: 0
      val chargingSource = when {
        batStatus == 5 -> "Full"
        acPowered -> "AC"
        usbPowered -> "USB"
        wirelessPowered -> "Wireless"
        else -> "Battery"
      }

      // 2. Memory
      val mem = sections["MEM"].orEmpty()
      val memTotalKb = Regex("""MemTotal:\s*(\d+)""").find(mem)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
      val memAvailKb = Regex("""MemAvailable:\s*(\d+)""").find(mem)?.groupValues?.get(1)?.toLongOrNull()
        ?: Regex("""MemFree:\s*(\d+)""").find(mem)?.groupValues?.get(1)?.toLongOrNull()
        ?: 0L
      val memTotalMb = (memTotalKb / 1024L).toInt()
      val memUsedMb = ((memTotalKb - memAvailKb).coerceAtLeast(0L) / 1024L).toInt()

      // 3. Uptime
      val up = sections["UP"].orEmpty().trim()
      val uptimeSec = up.substringBefore(' ').toDoubleOrNull()?.toLong()?.coerceAtLeast(0L) ?: 0L

      // 4. SIM & Operator props
      val prop = sections["PROP"].orEmpty()
      val propOp = Regex("""^op=(.*)$""", RegexOption.MULTILINE).find(prop)?.groupValues?.get(1)
        ?.split(',')?.firstOrNull { it.isNotBlank() }?.trim().orEmpty()
      val propSim = Regex("""^sim=(.*)$""", RegexOption.MULTILINE).find(prop)?.groupValues?.get(1)
        ?.split(',')?.firstOrNull { it.isNotBlank() }?.trim().orEmpty()

      // 5. ServiceState & SignalStrength
      val tel = sections["TEL"].orEmpty()
      val serviceLine = tel.lineSequence().firstOrNull { it.contains("mServiceState=") }.orEmpty()
      val signalLine = tel.lineSequence().firstOrNull { it.contains("mSignalStrength=") }.orEmpty()

      val ssOp = Regex("""mOperatorAlphaLong=([^,}]+)""").find(serviceLine)?.groupValues?.get(1)
        ?.trim()?.takeUnless { it == "null" || it.isBlank() }.orEmpty()
      val operatorName = ssOp.ifBlank { propOp }

      val voiceRegInService = serviceLine.contains("mVoiceRegState=0(IN_SERVICE)")
      val dataRegInService = serviceLine.contains("mDataRegState=0(IN_SERVICE)")
      val dataTechRaw = Regex("""getRilDataRadioTechnology=\d+\(([^)]+)\)""").find(serviceLine)?.groupValues?.get(1)
        ?.trim().orEmpty()
      val voiceTechRaw = Regex("""getRilVoiceRadioTechnology=\d+\(([^)]+)\)""").find(serviceLine)?.groupValues?.get(1)
        ?.trim().orEmpty()
      val networkType = when {
        propSim.equals("ABSENT", ignoreCase = true) -> "No SIM"
        !voiceRegInService && !dataRegInService -> "No Service"
        dataTechRaw.isNotBlank() && !dataTechRaw.equals("Unknown", ignoreCase = true) -> dataTechRaw
        voiceTechRaw.isNotBlank() && !voiceTechRaw.equals("Unknown", ignoreCase = true) -> voiceTechRaw
        else -> "Cellular"
      }

      val bandsMatch = Regex("""mBands=\[([0-9,\s]+)\]""").find(serviceLine)?.groupValues?.get(1)
        ?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
      val lteBand = if (bandsMatch.isNotEmpty()) bandsMatch.joinToString("+") { "B$it" } else ""

      // Parse LTE SignalStrength first; fallback to NR or WCDMA if LTE unavailable
      val lteBlock = Regex("""CellSignalStrengthLte:([^}]+)""").find(signalLine)?.groupValues?.get(1)
        ?.substringBefore(",mNr=").orEmpty()
      val rsrpRaw = Regex("""\brsrp=(-?\d+)""").find(lteBlock)?.groupValues?.get(1)?.toIntOrNull()
      val rsrqRaw = Regex("""\brsrq=(-?\d+)""").find(lteBlock)?.groupValues?.get(1)?.toIntOrNull()
      val rssnrRaw = Regex("""\brssnr=(-?\d+)""").find(lteBlock)?.groupValues?.get(1)?.toIntOrNull()
      val lteLevel = Regex("""\blevel=(\d+)""").find(lteBlock)?.groupValues?.get(1)?.toIntOrNull() ?: 0

      val rsrp = rsrpRaw?.takeIf { it != UNAVAILABLE && it in -150..-30 }
      val rsrq = rsrqRaw?.takeIf { it != UNAVAILABLE && it in -40..0 }
      // Android reports rssnr either in dB (-20..30) or tenths of dB (-200..300) on some HALs
      val sinr = rssnrRaw?.takeIf { it != UNAVAILABLE && it in -300..400 }?.let { v ->
        if (v > 40 || v < -30) v / 10 else v
      }

      val wcdmaBlock = Regex("""CellSignalStrengthWcdma:([^,}]+(?:,[^,}]+)*)""").find(signalLine)
        ?.groupValues?.get(1)?.substringBefore(",mTdscdma=").orEmpty()
      val wcdmaLevel = Regex("""\blevel=(\d+)""").find(wcdmaBlock)?.groupValues?.get(1)?.toIntOrNull() ?: 0
      val bars = when {
        propSim.equals("ABSENT", ignoreCase = true) -> 0
        rsrp != null -> lteLevel.coerceIn(0, 4)
        voiceRegInService || dataRegInService -> wcdmaLevel.coerceIn(0, 4)
        else -> 0
      }

      return ModemTelemetry(
        batteryLevel = level,
        batteryTempC = tempTenths / 10.0,
        batteryVoltageMv = voltage,
        chargingSource = chargingSource,
        operatorName = operatorName,
        simState = propSim,
        networkType = networkType,
        lteBand = lteBand,
        rsrpDbm = rsrp,
        rsrqDb = rsrq,
        sinrDb = sinr,
        signalBars = bars,
        memUsedMb = memUsedMb,
        memTotalMb = memTotalMb,
        uptimeSeconds = uptimeSec,
        tailscaleIp = tailscaleIp,
        hotspotActive = hotspotActive
      )
    }

    private fun splitSections(output: String): Map<String, String> {
      val map = mutableMapOf<String, StringBuilder>()
      var currentKey: String? = null
      val markerRegex = Regex("""^===([A-Z]+)===$""")
      for (line in output.lineSequence()) {
        val m = markerRegex.matchEntire(line.trim())
        if (m != null) {
          currentKey = m.groupValues[1]
          map[currentKey] = StringBuilder()
        } else if (currentKey != null) {
          map[currentKey]?.append(line)?.append('\n')
        }
      }
      return map.mapValues { it.value.toString() }
    }
  }
}
