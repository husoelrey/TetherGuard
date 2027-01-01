package dev.husoelrey.tetherguard.service

import android.content.Context
import dev.husoelrey.tetherguard.data.BillingCycleUtil
import dev.husoelrey.tetherguard.data.SettingsStore
import dev.husoelrey.tetherguard.data.StoredDeviceProfile
import dev.husoelrey.tetherguard.data.UsageDatabase
import dev.husoelrey.tetherguard.model.AppSettings
import dev.husoelrey.tetherguard.model.CategoryBreakdown
import dev.husoelrey.tetherguard.model.DeviceCategory
import dev.husoelrey.tetherguard.model.InterfaceSnapshot
import dev.husoelrey.tetherguard.model.SpeedFormat
import dev.husoelrey.tetherguard.model.TetherGuardUiState
import dev.husoelrey.tetherguard.model.TrackedDevice
import dev.husoelrey.tetherguard.model.TrafficCounters
import dev.husoelrey.tetherguard.root.ModemTelemetryProbe
import dev.husoelrey.tetherguard.root.PersistentRootShell
import dev.husoelrey.tetherguard.root.TrafficControlEngine
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

interface WebServerBridge {
  fun start(port: Int, pin: String, requirePin: Boolean = false): Boolean
  fun stop()
  fun isRunning(): Boolean
}

class TetherGuardController(
  private val appContext: Context,
  private val webServerFactory: (TetherGuardController) -> WebServerBridge? = { null }
) {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val settingsStore = SettingsStore(appContext)
  private val db = UsageDatabase(appContext)
  private val shell = PersistentRootShell()
  private val engine = TrafficControlEngine(shell)
  private val telemetryProbe = ModemTelemetryProbe(shell)
  private val syncMutex = Mutex()
  private var lastTelemetrySampleMs: Long = 0L

  private var webServer: WebServerBridge? = null
  private var monitorJob: Job? = null
  @Volatile
  private var uiVisible: Boolean = false

  private var lastSnapshot: InterfaceSnapshot = InterfaceSnapshot()
  private var lastAppliedSignature: String = ""
  private var lastDeviceCounters: Map<String, TrafficCounters> = emptyMap()
  private var lastUpstreamCounters: Map<String, TrafficCounters> = emptyMap()
  private var lastSampleTimeMs: Long = 0L

  private val _uiState = MutableStateFlow(
    TetherGuardUiState(settings = settingsStore.load())
  )
  val uiState: StateFlow<TetherGuardUiState> = _uiState.asStateFlow()

    init {
    webServer = webServerFactory(this)
    scope.launch {
      refreshFromDatabaseOnly()
      val snap = engine.discoverSnapshot()
      lastSnapshot = snap
      val vpnShareActive = _uiState.value.settings.policy.vpnShareEnabled && !snap.activeVpnIface.isNullOrBlank()
      val diag = engine.probeDiagnostics(snap, webServer?.isRunning() == true)
        .copy(vpnShareActive = vpnShareActive)
      val tel = telemetryProbe.probe(snap).copy(
        activeVpnIface = snap.activeVpnIface,
        vpnShareActive = vpnShareActive
      )
      lastTelemetrySampleMs = System.currentTimeMillis()
      _uiState.update { it.copy(diagnostics = diag, telemetry = tel) }
    }
  }

  fun setUiVisible(visible: Boolean) {
    uiVisible = visible
  }

  fun startMonitoring() {
    if (monitorJob?.isActive == true) return
    _uiState.update { it.copy(serviceRunning = true) }
    syncWebServer(_uiState.value.settings)
    monitorJob = scope.launch {
      lastAppliedSignature = ""
      while (isActive) {
        runCatching { pollOnce(forceApply = false) }
          .onFailure { err ->
            _uiState.update {
              it.copy(diagnostics = it.diagnostics.copy(lastError = err.message ?: "Poll failed"))
            }
          }
        val sleepMs = when {
          uiVisible -> 2_000L
          lastSnapshot.activeTetherIfaces.isNotEmpty() -> 5_000L
          else -> 8_000L
        }
        delay(sleepMs)
      }
    }
  }

  fun stopMonitoring(cleanupKernel: Boolean = true) {
    monitorJob?.cancel()
    monitorJob = null
    webServer?.stop()
    scope.launch {
      syncMutex.withLock {
        if (cleanupKernel) {
          engine.cleanupAll(lastSnapshot)
        }
        lastAppliedSignature = ""
        _uiState.update {
          it.copy(
            serviceRunning = false,
            liveTotalRxBps = 0L,
            liveTotalTxBps = 0L,
            diagnostics = it.diagnostics.copy(
              webServerRunning = false,
              lastAppliedSummary = "Stopped (rules cleaned)"
            )
          )
        }
      }
    }
  }

  fun updateSettings(transform: (AppSettings) -> AppSettings) {
    val updated = transform(_uiState.value.settings)
    settingsStore.save(updated)
    _uiState.update { it.copy(settings = updated) }
    syncWebServer(updated)
    scope.launch {
      if (_uiState.value.serviceRunning) {
        pollOnce(forceApply = true)
      } else {
        // Apply immediately even if foreground service isn't started yet when user toggles limits
        val snap = engine.discoverSnapshot()
        lastSnapshot = snap
        val devices = buildDevicesFromDb(emptyMap(), emptyMap(), emptyMap(), emptyMap())
        engine.applyPolicy(updated.policy, snap, devices)
        val diag = engine.probeDiagnostics(snap, webServer?.isRunning() == true)
        _uiState.update { it.copy(diagnostics = diag.copy(lastAppliedSummary = summarizePolicy(updated))) }
      }
    }
  }

  fun toggleMasterLimit(): Boolean {
    val next = !_uiState.value.settings.policy.masterEnabled
    updateSettings { s -> s.copy(policy = s.policy.copy(masterEnabled = next)) }
    return next
  }

  fun updateDevice(
    mac: String,
    customName: String?,
    category: DeviceCategory,
    customLimitKbps: Int,
    isBlocked: Boolean
  ) {
    scope.launch {
      syncMutex.withLock {
        val key = mac.lowercase(Locale.US)
        val profiles = db.getAllDeviceProfiles()
        val existing = profiles[key] ?: return@withLock
        db.upsertDeviceProfile(
          existing.copy(
            customName = customName?.trim()?.ifBlank { null },
            category = category,
            customLimitKbps = customLimitKbps.coerceIn(0, SpeedFormat.MAX_LIMIT_KBPS),
            isBlocked = isBlocked
          )
        )
      }
      pollOnce(forceApply = true)
    }
  }

  fun deleteDevice(mac: String) {
    scope.launch {
      syncMutex.withLock {
        db.deleteDevice(mac)
      }
      pollOnce(forceApply = true)
    }
  }

  fun updateQuota(monthlyLimitGb: Double, resetDayOfMonth: Int) {
    val safeGb = monthlyLimitGb.coerceIn(0.5, 5000.0)
    val safeDay = resetDayOfMonth.coerceIn(1, 28)
    updateSettings { s ->
      s.copy(quota = s.quota.copy(monthlyLimitGb = safeGb, resetDayOfMonth = safeDay))
    }
    scope.launch {
      syncMutex.withLock {
        refreshFromDatabaseOnly()
      }
    }
  }

  fun resetUsageHistory() {
    scope.launch {
      syncMutex.withLock {
        db.clearUsageHistory()
        engine.zeroAccountingCounters()
        lastDeviceCounters = emptyMap()
        lastUpstreamCounters = emptyMap()
        lastSampleTimeMs = 0L
        refreshFromDatabaseOnly()
      }
      pollOnce(forceApply = false)
    }
  }

  fun refreshNow() {
    scope.launch {
      pollOnce(forceApply = true)
    }
  }

  private fun syncWebServer(settings: AppSettings) {
    val server = webServer ?: return
    if (settings.webUi.enabled) {
      val started = server.start(settings.webUi.port, settings.webUi.pin, settings.webUi.requirePin)
      _uiState.update { it.copy(diagnostics = it.diagnostics.copy(webServerRunning = started)) }
    } else {
      server.stop()
      _uiState.update { it.copy(diagnostics = it.diagnostics.copy(webServerRunning = false)) }
    }
  }

  private suspend fun pollOnce(forceApply: Boolean) = syncMutex.withLock {
    val settings = _uiState.value.settings
    val nowMs = System.currentTimeMillis()
    val todayKey = BillingCycleUtil.todayKey()
    val cycleStartKey = BillingCycleUtil.cycleStartKey(settings.quota.resetDayOfMonth)

    val snapshot = engine.discoverSnapshot()
    lastSnapshot = snapshot

    val neighbors = engine.discoverNeighbors(snapshot)
    val stored = db.getAllDeviceProfiles().toMutableMap()

    // Merge newly discovered neighbors into persistent device table
    val onlineMap = mutableMapOf<String, Boolean>()
    for (n in neighbors) {
      onlineMap[n.mac] = true
      val existing = stored[n.mac]
      val merged = if (existing == null) {
        StoredDeviceProfile(
          mac = n.mac,
          customName = null,
          hostname = n.hostname,
          vendor = n.vendor,
          category = n.guessedCategory,
          connectionType = n.connectionType,
          lastIp = n.ipAddress,
          lastIpv6 = n.ipv6Address,
          lastIface = n.iface,
          isRandomizedMac = n.isRandomizedMac,
          isBlocked = false,
          customLimitKbps = 0,
          lastSeenMs = nowMs
        )
      } else {
        existing.copy(
          hostname = n.hostname ?: existing.hostname,
          vendor = n.vendor ?: existing.vendor,
          connectionType = n.connectionType,
          lastIp = n.ipAddress ?: existing.lastIp,
          lastIpv6 = n.ipv6Address ?: existing.lastIpv6,
          lastIface = n.iface,
          isRandomizedMac = n.isRandomizedMac,
          lastSeenMs = nowMs
        )
      }
      db.upsertDeviceProfile(merged)
      stored[n.mac] = merged
    }

    // Build current device list for policy application
    val preliminaryDevices = stored.values.map { p ->
      TrackedDevice(
        mac = p.mac,
        ipAddress = p.lastIp,
        ipv6Address = p.lastIpv6,
        iface = p.lastIface,
        hostname = p.hostname,
        customName = p.customName,
        vendor = p.vendor,
        category = p.category,
        connectionType = p.connectionType,
        isOnline = onlineMap[p.mac] == true,
        isRandomizedMac = p.isRandomizedMac,
        isBlocked = p.isBlocked,
        customLimitKbps = p.customLimitKbps,
        lastSeenMs = p.lastSeenMs
      )
    }

    val signature = buildPolicySignature(settings, snapshot, preliminaryDevices)
    var lastError: String? = null
    if (forceApply || signature != lastAppliedSignature) {
      val res = engine.applyPolicy(settings.policy, snapshot, preliminaryDevices)
      if (res.isSuccess) {
        lastAppliedSignature = signature
      } else {
        lastError = res.stderr.ifBlank { res.stdout.take(180) }
      }
    }

    // Read kernel byte counters and compute deltas + live rates
    val devCounters = engine.readPerDeviceCounters()
    val ifaceCounters = engine.readInterfaceByteCounters()
    val dtSec = if (lastSampleTimeMs > 0L) ((nowMs - lastSampleTimeMs) / 1000.0).coerceAtLeast(0.5) else 0.0

    val deviceRates = mutableMapOf<String, Pair<Long, Long>>()
    var totalClientRxDelta = 0L
    var totalClientTxDelta = 0L

    val shouldSampleTel = forceApply || (nowMs - lastTelemetrySampleMs >= 6_000L)
    val vpnShareActive = settings.policy.vpnShareEnabled && !snapshot.activeVpnIface.isNullOrBlank()
    val latestTelemetry = if (shouldSampleTel) {
      lastTelemetrySampleMs = nowMs
      telemetryProbe.probe(snapshot).copy(
        activeVpnIface = snapshot.activeVpnIface,
        vpnShareActive = vpnShareActive
      )
    } else {
      _uiState.value.telemetry.copy(
        tailscaleIp = snapshot.tailscaleIp,
        hotspotActive = snapshot.hotspotIfaces.isNotEmpty(),
        activeVpnIface = snapshot.activeVpnIface,
        vpnShareActive = vpnShareActive
      )
    }

    if (lastSampleTimeMs > 0L) {
      for ((mac, curr) in devCounters) {
        val prev = lastDeviceCounters[mac]
        if (prev != null) {
          val rxD = if (curr.rxBytes >= prev.rxBytes) curr.rxBytes - prev.rxBytes else curr.rxBytes
          val txD = if (curr.txBytes >= prev.txBytes) curr.txBytes - prev.txBytes else curr.txBytes
          if (rxD > 0L || txD > 0L) {
            db.addUsageDelta(mac, todayKey, rxD, txD)
            totalClientRxDelta += rxD
            totalClientTxDelta += txD
          }
          deviceRates[mac] = (rxD / dtSec).toLong() to (txD / dtSec).toLong()
        }
      }

      var upstreamRxDelta = 0L
      var upstreamTxDelta = 0L
      for (iface in snapshot.activeUpstreamIfaces) {
        val curr = ifaceCounters[iface] ?: continue
        val prev = lastUpstreamCounters[iface] ?: continue
        val rxD = if (curr.rxBytes >= prev.rxBytes) curr.rxBytes - prev.rxBytes else 0L
        val txD = if (curr.txBytes >= prev.txBytes) curr.txBytes - prev.txBytes else 0L
        upstreamRxDelta += rxD
        upstreamTxDelta += txD
      }

      val selfRxDelta = (upstreamRxDelta - totalClientRxDelta).coerceAtLeast(0L)
      val selfTxDelta = (upstreamTxDelta - totalClientTxDelta).coerceAtLeast(0L)
      if (selfRxDelta > 0L || selfTxDelta > 0L) {
        db.addUsageDelta(UsageDatabase.THIS_DEVICE_KEY, todayKey, selfRxDelta, selfTxDelta)
      }

      val totalRxBps = (upstreamRxDelta / dtSec).toLong().coerceAtLeast(0L)
      val totalTxBps = (upstreamTxDelta / dtSec).toLong().coerceAtLeast(0L)

      val todayUsage = db.getUsageForDay(todayKey)
      val monthUsage = db.getUsageSince(cycleStartKey)
      val totalUsage = db.getTotalUsage()
      val finalDevices = buildDevicesFromDb(onlineMap, deviceRates, todayUsage, monthUsage, totalUsage)
      val selfToday = todayUsage[UsageDatabase.THIS_DEVICE_KEY] ?: TrafficCounters()
      val selfMonth = monthUsage[UsageDatabase.THIS_DEVICE_KEY] ?: TrafficCounters()
      val diag = engine.probeDiagnostics(snapshot, webServer?.isRunning() == true).copy(
        vpnShareActive = vpnShareActive,
        lastAppliedSummary = summarizePolicy(settings),
        lastError = lastError
      )

      _uiState.update {
        it.copy(
          diagnostics = diag,
          telemetry = latestTelemetry,
          devices = finalDevices,
          thisDeviceToday = selfToday,
          thisDeviceMonth = selfMonth,
          liveTotalRxBps = totalRxBps,
          liveTotalTxBps = totalTxBps,
          todayBreakdown = computeBreakdown(finalDevices, selfToday.totalBytes, useToday = true),
          monthBreakdown = computeBreakdown(finalDevices, selfMonth.totalBytes, useToday = false),
          lastUpdatedMs = nowMs
        )
      }
    } else {
      val todayUsage = db.getUsageForDay(todayKey)
      val monthUsage = db.getUsageSince(cycleStartKey)
      val totalUsage = db.getTotalUsage()
      val finalDevices = buildDevicesFromDb(onlineMap, emptyMap(), todayUsage, monthUsage, totalUsage)
      val selfToday = todayUsage[UsageDatabase.THIS_DEVICE_KEY] ?: TrafficCounters()
      val selfMonth = monthUsage[UsageDatabase.THIS_DEVICE_KEY] ?: TrafficCounters()
      val diag = engine.probeDiagnostics(snapshot, webServer?.isRunning() == true).copy(
        vpnShareActive = vpnShareActive,
        lastAppliedSummary = summarizePolicy(settings),
        lastError = lastError
      )
      _uiState.update {
        it.copy(
          diagnostics = diag,
          telemetry = latestTelemetry,
          devices = finalDevices,
          thisDeviceToday = selfToday,
          thisDeviceMonth = selfMonth,
          todayBreakdown = computeBreakdown(finalDevices, selfToday.totalBytes, useToday = true),
          monthBreakdown = computeBreakdown(finalDevices, selfMonth.totalBytes, useToday = false),
          lastUpdatedMs = nowMs
        )
      }
    }

    lastDeviceCounters = devCounters
    lastUpstreamCounters = ifaceCounters
    lastSampleTimeMs = nowMs
  }

  private fun refreshFromDatabaseOnly() {
    val settings = _uiState.value.settings
    val todayKey = BillingCycleUtil.todayKey()
    val cycleStartKey = BillingCycleUtil.cycleStartKey(settings.quota.resetDayOfMonth)
    val todayUsage = db.getUsageForDay(todayKey)
    val monthUsage = db.getUsageSince(cycleStartKey)
    val totalUsage = db.getTotalUsage()
    val devices = buildDevicesFromDb(emptyMap(), emptyMap(), todayUsage, monthUsage, totalUsage)
    val selfToday = todayUsage[UsageDatabase.THIS_DEVICE_KEY] ?: TrafficCounters()
    val selfMonth = monthUsage[UsageDatabase.THIS_DEVICE_KEY] ?: TrafficCounters()
    _uiState.update {
      it.copy(
        devices = devices,
        thisDeviceToday = selfToday,
        thisDeviceMonth = selfMonth,
        todayBreakdown = computeBreakdown(devices, selfToday.totalBytes, useToday = true),
        monthBreakdown = computeBreakdown(devices, selfMonth.totalBytes, useToday = false)
      )
    }
  }

  private fun buildDevicesFromDb(
    onlineMap: Map<String, Boolean>,
    rates: Map<String, Pair<Long, Long>>,
    todayUsage: Map<String, TrafficCounters> = emptyMap(),
    monthUsage: Map<String, TrafficCounters> = emptyMap(),
    totalUsage: Map<String, TrafficCounters> = emptyMap()
  ): List<TrackedDevice> {
    return db.getAllDeviceProfiles().values.map { p ->
      val t = todayUsage[p.mac] ?: TrafficCounters()
      val m = monthUsage[p.mac] ?: TrafficCounters()
      val tot = totalUsage[p.mac] ?: TrafficCounters()
      val rate = rates[p.mac] ?: (0L to 0L)
      TrackedDevice(
        mac = p.mac,
        ipAddress = p.lastIp,
        ipv6Address = p.lastIpv6,
        iface = p.lastIface,
        hostname = p.hostname,
        customName = p.customName,
        vendor = p.vendor,
        category = p.category,
        connectionType = p.connectionType,
        isOnline = onlineMap[p.mac] == true,
        isRandomizedMac = p.isRandomizedMac,
        isBlocked = p.isBlocked,
        customLimitKbps = p.customLimitKbps,
        todayRxBytes = t.rxBytes,
        todayTxBytes = t.txBytes,
        monthRxBytes = m.rxBytes,
        monthTxBytes = m.txBytes,
        totalRxBytes = tot.rxBytes,
        totalTxBytes = tot.txBytes,
        currentRxBps = rate.first,
        currentTxBps = rate.second,
        lastSeenMs = p.lastSeenMs
      )
    }.sortedWith(
      compareByDescending<TrackedDevice> { it.isOnline }
        .thenByDescending { it.monthTotalBytes }
        .thenByDescending { it.lastSeenMs }
    )
  }

  private fun computeBreakdown(
    devices: List<TrackedDevice>,
    thisDeviceBytes: Long,
    useToday: Boolean
  ): CategoryBreakdown {
    var pc = 0L
    var phone = 0L
    var tablet = 0L
    var other = 0L
    for (d in devices) {
      val bytes = if (useToday) d.todayTotalBytes else d.monthTotalBytes
      when (d.category) {
        DeviceCategory.PC -> pc += bytes
        DeviceCategory.PHONE -> phone += bytes
        DeviceCategory.TABLET -> tablet += bytes
        DeviceCategory.OTHER -> other += bytes
      }
    }
    return CategoryBreakdown(
      pcBytes = pc,
      phoneBytes = phone,
      tabletBytes = tablet,
      otherBytes = other,
      thisDeviceBytes = thisDeviceBytes
    )
  }

  private fun buildPolicySignature(
    settings: AppSettings,
    snapshot: InterfaceSnapshot,
    devices: List<TrackedDevice>
  ): String {
    val devSig = devices.filter { it.isOnline || it.isBlocked }
      .sortedBy { it.mac }
      .joinToString("|") { "${it.mac}:${it.ipAddress}:${it.ipv6Address}:${it.iface}:${it.isOnline}:${it.isBlocked}:${it.customLimitKbps}" }
    return "${settings.policy}|${snapshot.activeUpstreamIfaces}|${snapshot.hotspotIfaces}|${snapshot.usbIfaces}|${snapshot.activeVpnIface}:${snapshot.activeVpnHasIpv6}|$devSig"
  }

  private fun summarizePolicy(settings: AppSettings): String {
    val p = settings.policy
    if (!p.masterEnabled) return "Limits paused (monitoring active)"
    val parts = mutableListOf<String>()
    if (p.globalEnabled && p.globalLimitKbps > 0) {
      parts += "Global ${SpeedFormat.formatLimit(p.globalLimitKbps, settings.speedUnit)}"
    }
    if (p.hotspotEnabled && p.hotspotLimitKbps > 0) {
      parts += "Wi-Fi ${SpeedFormat.formatLimit(p.hotspotLimitKbps, settings.speedUnit)}"
    }
    if (p.usbEnabled && p.usbLimitKbps > 0) {
      parts += "USB ${SpeedFormat.formatLimit(p.usbLimitKbps, settings.speedUnit)}"
    }
    if (p.vpnShareEnabled) {
      parts += "VPN Share"
    }
    return if (parts.isEmpty()) "No active limits" else parts.joinToString(" · ")
  }
}
