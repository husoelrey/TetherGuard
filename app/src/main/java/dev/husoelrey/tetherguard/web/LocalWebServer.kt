package dev.husoelrey.tetherguard.web

import dev.husoelrey.tetherguard.data.BillingCycleUtil
import dev.husoelrey.tetherguard.model.DeviceCategory
import dev.husoelrey.tetherguard.model.SpeedFormat
import dev.husoelrey.tetherguard.model.SpeedUnit
import dev.husoelrey.tetherguard.model.TetherGuardUiState
import dev.husoelrey.tetherguard.service.TetherGuardController
import dev.husoelrey.tetherguard.service.WebServerBridge
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONArray
import org.json.JSONObject

/**
 * Ultra-lightweight embedded HTTP dashboard with PIN protection.
 * Restricts remote clients to private LAN / Hotspot / Tailscale CGNAT (100.64.0.0/10) addresses.
 */
class LocalWebServer(
  private val controller: TetherGuardController,
  private val htmlProvider: () -> String
) : WebServerBridge {
  private val running = AtomicBoolean(false)
  private var serverSocket: ServerSocket? = null
  private var executor: ExecutorService? = null
  @Volatile
  private var activePort: Int = 8888
  @Volatile
  private var activePin: String = "4829"
  @Volatile
  private var requirePin: Boolean = false

  override fun isRunning(): Boolean = running.get()

  @Synchronized
  override fun start(port: Int, pin: String, requirePin: Boolean): Boolean {
    activePin = pin.ifBlank { "4829" }
    this.requirePin = requirePin
    if (running.get() && activePort == port) {
      return true
    }
    stop()
    return try {
      val ss = ServerSocket(port)
      ss.reuseAddress = true
      serverSocket = ss
      activePort = port
      val pool = Executors.newCachedThreadPool()
      executor = pool
      running.set(true)
      pool.execute { acceptLoop(ss, pool) }
      true
    } catch (_: Exception) {
      running.set(false)
      false
    }
  }

  @Synchronized
  override fun stop() {
    running.set(false)
    runCatching { serverSocket?.close() }
    serverSocket = null
    runCatching { executor?.shutdownNow() }
    executor = null
  }

  private fun acceptLoop(ss: ServerSocket, pool: ExecutorService) {
    while (running.get() && !ss.isClosed) {
      try {
        val client = ss.accept()
        pool.execute { handleClient(client) }
      } catch (_: Exception) {
        if (!running.get()) break
      }
    }
  }

  private fun handleClient(socket: Socket) {
    socket.use { s ->
      s.soTimeout = 5000
      if (!isAllowedClientAddress(s.inetAddress)) {
        writeResponse(s.getOutputStream(), 403, "text/plain", "Forbidden: local/Tailscale clients only")
        return
      }

      val input = BufferedInputStream(s.getInputStream())
      val requestLine = readLine(input) ?: return
      val reqParts = requestLine.split(' ')
      if (reqParts.size < 2) return
      val method = reqParts[0].uppercase(Locale.US)
      val rawPath = reqParts[1]
      val path = rawPath.substringBefore('?')

      val headers = mutableMapOf<String, String>()
      while (true) {
        val line = readLine(input) ?: break
        if (line.isEmpty()) break
        val idx = line.indexOf(':')
        if (idx > 0) {
          headers[line.substring(0, idx).trim().lowercase(Locale.US)] = line.substring(idx + 1).trim()
        }
      }

      val contentLen = headers["content-length"]?.toIntOrNull()?.coerceIn(0, 65536) ?: 0
      val bodyBytes = if (contentLen > 0) readExact(input, contentLen) else ByteArray(0)
      val body = String(bodyBytes, StandardCharsets.UTF_8)

      val out = s.getOutputStream()
      if (method == "GET" && (path == "/" || path == "/index.html")) {
        writeResponse(out, 200, "text/html; charset=utf-8", htmlProvider())
        return
      }

      if (path == "/api/health") {
        writeResponse(out, 200, "application/json", """{"ok":true,"app":"TetherGuard","pinRequired":$requirePin}""")
        return
      }

      if (requirePin) {
        val suppliedPin = headers["x-tetherguard-pin"].orEmpty()
        if (!constantTimeEquals(suppliedPin, activePin)) {
          writeResponse(out, 401, "application/json", """{"error":"Invalid PIN"}""")
          return
        }
      }

      when {
        method == "GET" && path == "/api/state" -> {
          val json = serializeState(controller.uiState.value)
          writeResponse(out, 200, "application/json; charset=utf-8", json)
        }
        method == "POST" && path == "/api/policy" -> {
          val err = applyPolicyPatch(body)
          if (err == null) {
            writeResponse(out, 200, "application/json; charset=utf-8", serializeState(controller.uiState.value))
          } else {
            writeResponse(out, 400, "application/json", JSONObject().put("error", err).toString())
          }
        }
        method == "POST" && path == "/api/device" -> {
          val err = applyDevicePatch(body)
          if (err == null) {
            writeResponse(out, 200, "application/json; charset=utf-8", serializeState(controller.uiState.value))
          } else {
            writeResponse(out, 400, "application/json", JSONObject().put("error", err).toString())
          }
        }
        method == "POST" && path == "/api/quota" -> {
          val err = applyQuotaPatch(body)
          if (err == null) {
            writeResponse(out, 200, "application/json; charset=utf-8", serializeState(controller.uiState.value))
          } else {
            writeResponse(out, 400, "application/json", JSONObject().put("error", err).toString())
          }
        }
        method == "POST" && path == "/api/usage/reset" -> {
          controller.resetUsageHistory()
          writeResponse(out, 200, "application/json; charset=utf-8", serializeState(controller.uiState.value))
        }
        else -> {
          writeResponse(out, 404, "application/json", """{"error":"Not found"}""")
        }
      }
    }
  }

  private fun applyPolicyPatch(body: String): String? {
    return try {
      val obj = JSONObject(body)
      controller.updateSettings { s ->
        var p = s.policy
        if (obj.has("masterEnabled")) p = p.copy(masterEnabled = obj.getBoolean("masterEnabled"))
        if (obj.has("globalEnabled")) p = p.copy(globalEnabled = obj.getBoolean("globalEnabled"))
        if (obj.has("globalLimitKbps")) p = p.withGlobalLimit(obj.getInt("globalLimitKbps"))
        if (obj.has("hotspotEnabled")) {
          val on = obj.getBoolean("hotspotEnabled")
          val clamped = if (on && p.globalEnabled && p.hotspotLimitKbps > p.globalLimitKbps) p.globalLimitKbps else p.hotspotLimitKbps
          p = p.copy(hotspotEnabled = on, hotspotLimitKbps = clamped)
        }
        if (obj.has("hotspotLimitKbps")) p = p.copy(hotspotLimitKbps = obj.getInt("hotspotLimitKbps").coerceIn(SpeedFormat.MIN_LIMIT_KBPS, SpeedFormat.MAX_LIMIT_KBPS))
        if (obj.has("usbEnabled")) {
          val on = obj.getBoolean("usbEnabled")
          val clamped = if (on && p.globalEnabled && p.usbLimitKbps > p.globalLimitKbps) p.globalLimitKbps else p.usbLimitKbps
          p = p.copy(usbEnabled = on, usbLimitKbps = clamped)
        }
        if (obj.has("usbLimitKbps")) p = p.copy(usbLimitKbps = obj.getInt("usbLimitKbps").coerceIn(SpeedFormat.MIN_LIMIT_KBPS, SpeedFormat.MAX_LIMIT_KBPS))
        if (obj.has("ttlBypassEnabled")) p = p.copy(ttlBypassEnabled = obj.getBoolean("ttlBypassEnabled"))
        if (obj.has("vpnShareEnabled")) p = p.copy(vpnShareEnabled = obj.getBoolean("vpnShareEnabled"))
        if (obj.has("vpnShareKillSwitch")) p = p.copy(vpnShareKillSwitch = obj.getBoolean("vpnShareKillSwitch"))
        val unit = if (obj.has("speedUnit")) SpeedUnit.fromName(obj.getString("speedUnit")) else s.speedUnit
        s.copy(speedUnit = unit, policy = p)
      }
      null
    } catch (e: Exception) {
      e.message ?: "Bad request"
    }
  }

  private fun applyQuotaPatch(body: String): String? {
    return try {
      val obj = JSONObject(body)
      val cur = controller.uiState.value.settings.quota
      val gb = if (obj.has("monthlyLimitGb")) obj.getDouble("monthlyLimitGb") else cur.monthlyLimitGb
      val day = if (obj.has("resetDayOfMonth")) obj.getInt("resetDayOfMonth") else cur.resetDayOfMonth
      controller.updateQuota(gb, day)
      null
    } catch (e: Exception) {
      e.message ?: "Bad request"
    }
  }

  private fun applyDevicePatch(body: String): String? {
    return try {
      val obj = JSONObject(body)
      val mac = obj.getString("mac")
      val existing = controller.uiState.value.devices.firstOrNull { it.mac.equals(mac, ignoreCase = true) }
        ?: return "Device not found"
      val name = if (obj.has("customName")) obj.optString("customName").ifBlank { null } else existing.customName
      val cat = if (obj.has("category")) DeviceCategory.fromName(obj.getString("category")) else existing.category
      val limit = if (obj.has("customLimitKbps")) obj.getInt("customLimitKbps").coerceIn(0, SpeedFormat.MAX_LIMIT_KBPS) else existing.customLimitKbps
      val blocked = if (obj.has("isBlocked")) obj.getBoolean("isBlocked") else existing.isBlocked
      controller.updateDevice(mac, name, cat, limit, blocked)
      null
    } catch (e: Exception) {
      e.message ?: "Bad request"
    }
  }

  private fun serializeState(state: TetherGuardUiState): String {
    val root = JSONObject()
    root.put("serviceRunning", state.serviceRunning)
    root.put("speedUnit", state.settings.speedUnit.name)
    root.put("liveRxBps", state.liveTotalRxBps)
    root.put("liveTxBps", state.liveTotalTxBps)
    root.put("monthTotalBytes", state.monthTotalBytes)
    root.put("todayTotalBytes", state.todayTotalBytes)
    root.put("monthlyQuotaGb", state.settings.quota.monthlyLimitGb)
    root.put("quotaResetDay", state.settings.quota.resetDayOfMonth)
    root.put("daysUntilReset", BillingCycleUtil.daysUntilReset(state.settings.quota.resetDayOfMonth))

    val p = state.settings.policy
    root.put(
      "policy",
      JSONObject()
        .put("masterEnabled", p.masterEnabled)
        .put("globalEnabled", p.globalEnabled)
        .put("globalLimitKbps", p.globalLimitKbps)
        .put("hotspotEnabled", p.hotspotEnabled)
        .put("hotspotLimitKbps", p.hotspotLimitKbps)
        .put("usbEnabled", p.usbEnabled)
        .put("usbLimitKbps", p.usbLimitKbps)
        .put("ttlBypassEnabled", p.ttlBypassEnabled)
        .put("vpnShareEnabled", p.vpnShareEnabled)
        .put("vpnShareKillSwitch", p.vpnShareKillSwitch)
    )

    val mb = state.monthBreakdown
    root.put(
      "breakdown",
      JSONObject()
        .put("pc", mb.pcBytes)
        .put("phone", mb.phoneBytes)
        .put("tablet", mb.tabletBytes)
        .put("other", mb.otherBytes)
        .put("thisDevice", mb.thisDeviceBytes)
    )

    val t = state.telemetry
    root.put(
      "telemetry",
      JSONObject()
        .put("batteryLevel", t.batteryLevel)
        .put("batteryTempC", t.batteryTempC)
        .put("batteryVoltageMv", t.batteryVoltageMv)
        .put("chargingSource", t.chargingSource)
        .put("operatorName", t.operatorName)
        .put("simState", t.simState)
        .put("networkType", t.networkType)
        .put("lteBand", t.lteBand)
        .put("rsrpDbm", t.rsrpDbm ?: JSONObject.NULL)
        .put("rsrqDb", t.rsrqDb ?: JSONObject.NULL)
        .put("sinrDb", t.sinrDb ?: JSONObject.NULL)
        .put("signalBars", t.signalBars)
        .put("memUsedMb", t.memUsedMb)
        .put("memTotalMb", t.memTotalMb)
        .put("uptimeSeconds", t.uptimeSeconds)
        .put("tailscaleIp", t.tailscaleIp ?: "")
        .put("hotspotActive", t.hotspotActive)
        .put("activeVpnIface", t.activeVpnIface ?: "")
        .put("vpnShareActive", t.vpnShareActive)
        .put("onlineClients", state.onlineDevices.size)
    )

    val devArr = JSONArray()
    for (d in state.devices) {
      devArr.put(
        JSONObject()
          .put("mac", d.mac)
          .put("displayName", d.displayName)
          .put("customName", d.customName ?: "")
          .put("ip", d.ipAddress ?: "")
          .put("category", d.category.name)
          .put("connectionType", d.connectionType.label)
          .put("isOnline", d.isOnline)
          .put("isBlocked", d.isBlocked)
          .put("customLimitKbps", d.customLimitKbps)
          .put("todayBytes", d.todayTotalBytes)
          .put("monthBytes", d.monthTotalBytes)
          .put("liveBps", d.currentRxBps + d.currentTxBps)
      )
    }
    root.put("devices", devArr)
    return root.toString()
  }

  private fun readLine(input: BufferedInputStream): String? {
    val buf = ByteArrayOutputStream()
    var b = input.read()
    if (b == -1) return null
    while (b != -1 && b != '\n'.code) {
      if (b != '\r'.code) buf.write(b)
      b = input.read()
    }
    return String(buf.toByteArray(), StandardCharsets.UTF_8)
  }

  private fun readExact(input: BufferedInputStream, length: Int): ByteArray {
    val out = ByteArray(length)
    var offset = 0
    while (offset < length) {
      val read = input.read(out, offset, length - offset)
      if (read <= 0) break
      offset += read
    }
    return out
  }

  private fun writeResponse(out: OutputStream, status: Int, contentType: String, body: String) {
    val statusText = when (status) {
      200 -> "OK"
      400 -> "Bad Request"
      401 -> "Unauthorized"
      403 -> "Forbidden"
      404 -> "Not Found"
      else -> "Error"
    }
    val payload = body.toByteArray(StandardCharsets.UTF_8)
    val header = buildString {
      append("HTTP/1.1 $status $statusText\r\n")
      append("Content-Type: $contentType\r\n")
      append("Content-Length: ${payload.size}\r\n")
      append("Cache-Control: no-store\r\n")
      append("Connection: close\r\n\r\n")
    }
    out.write(header.toByteArray(StandardCharsets.US_ASCII))
    out.write(payload)
    out.flush()
  }

  companion object {
    fun isAllowedClientAddress(address: InetAddress?): Boolean {
      if (address == null) return false
      if (address.isLoopbackAddress || address.isSiteLocalAddress || address.isLinkLocalAddress) return true
      if (address is Inet4Address) {
        val b = address.address
        val o0 = b[0].toInt() and 0xFF
        val o1 = b[1].toInt() and 0xFF
        if (o0 == 100 && o1 in 64..127) return true
      }
      val host = address.hostAddress?.lowercase(Locale.US).orEmpty()
      if (host.startsWith("fd7a:115c:a1e0:")) return true
      return false
    }

    fun constantTimeEquals(a: String, b: String): Boolean {
      val ab = a.toByteArray(StandardCharsets.UTF_8)
      val bb = b.toByteArray(StandardCharsets.UTF_8)
      return MessageDigest.isEqual(ab, bb)
    }
  }
}
