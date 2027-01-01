package dev.husoelrey.tetherguard.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.husoelrey.tetherguard.data.BillingCycleUtil
import dev.husoelrey.tetherguard.model.CategoryBreakdown
import dev.husoelrey.tetherguard.model.ModemTelemetry
import dev.husoelrey.tetherguard.model.SpeedFormat
import dev.husoelrey.tetherguard.model.SpeedUnit
import dev.husoelrey.tetherguard.model.TetherGuardUiState
import dev.husoelrey.tetherguard.ui.components.SpeedLimitCard
import java.util.Locale

@Composable
fun OverviewScreen(
  state: TetherGuardUiState,
  onStartService: () -> Unit,
  onStopService: () -> Unit,
  onToggleMaster: (Boolean) -> Unit,
  onToggleGlobal: (Boolean) -> Unit,
  onGlobalLimitChange: (Int) -> Unit,
  onToggleHotspot: (Boolean) -> Unit,
  onHotspotLimitChange: (Int) -> Unit,
  onToggleUsb: (Boolean) -> Unit,
  onUsbLimitChange: (Int) -> Unit,
  onToggleVpnShare: (Boolean) -> Unit,
  onToggleVpnKillSwitch: (Boolean) -> Unit,
  onUpdateQuota: (Double, Int) -> Unit,
  onResetUsage: () -> Unit,
  onToggleUnit: () -> Unit,
  modifier: Modifier = Modifier
) {
  var showToday by remember { mutableStateOf(false) }
  var showQuotaDialog by remember { mutableStateOf(false) }
  var showResetConfirm by remember { mutableStateOf(false) }
  val unit = state.settings.speedUnit
  val policy = state.settings.policy
  val quota = state.settings.quota
  val breakdown = if (showToday) state.todayBreakdown else state.monthBreakdown

  LazyColumn(
    modifier = modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp)
  ) {
    // 1. Live Status & Master Control Card
    item {
      Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
      ) {
        Column(modifier = Modifier.padding(18.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = if (state.serviceRunning) "Router Monitor Active" else "Monitor Stopped",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
              )
              Text(
                text = if (!state.diagnostics.hasRoot) {
                  "Waiting for root permission"
                } else {
                  "${state.onlineDevices.size} online · ${state.diagnostics.lastAppliedSummary}"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
              )
            }
            Button(
              onClick = { if (state.serviceRunning) onStopService() else onStartService() },
              colors = ButtonDefaults.buttonColors(
                containerColor = if (state.serviceRunning) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primary,
                contentColor = if (state.serviceRunning) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimary
              )
            ) {
              Icon(
                imageVector = if (state.serviceRunning) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
              )
              Spacer(Modifier.width(6.dp))
              Text(if (state.serviceRunning) "Stop" else "Start")
            }
          }

          Spacer(Modifier.height(14.dp))
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Icon(
                Icons.Rounded.ArrowDownward,
                contentDescription = "Download",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
              )
              Spacer(Modifier.width(4.dp))
              Text(
                text = SpeedFormat.formatLiveRate(state.liveTotalRxBps, unit),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
              )
              Spacer(Modifier.width(16.dp))
              Icon(
                Icons.Rounded.ArrowUpward,
                contentDescription = "Upload",
                tint = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.size(18.dp)
              )
              Spacer(Modifier.width(4.dp))
              Text(
                text = SpeedFormat.formatLiveRate(state.liveTotalTxBps, unit),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
              )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
              Text(
                text = if (policy.masterEnabled) "Limits On" else "Paused",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
              )
              Spacer(Modifier.width(8.dp))
              Switch(
                checked = policy.masterEnabled,
                onCheckedChange = onToggleMaster
              )
            }
          }
        }
      }
    }

    // 1b. Modem Health & LTE Signal Card
    item {
      ModemHealthCard(
        telemetry = state.telemetry,
        onlineClients = state.onlineDevices.size,
        ttlEnabled = policy.ttlBypassEnabled
      )
    }

    // 1c. VPN Hotspot Sharing Card
    item {
      VpnShareCard(
        vpnShareEnabled = policy.vpnShareEnabled,
        killSwitchEnabled = policy.vpnShareKillSwitch,
        activeVpnIface = state.diagnostics.activeVpnIface,
        tetherActive = state.diagnostics.activeTetherIfaces.isNotEmpty(),
        onToggleVpnShare = onToggleVpnShare,
        onToggleKillSwitch = onToggleVpnKillSwitch
      )
    }

    // 2. Monthly Quota + Category Breakdown Card
    item {
      val usedMonth = state.monthTotalBytes
      val limitBytes = quota.monthlyLimitBytes.coerceAtLeast(1L)
      val ratio = (usedMonth.toDouble() / limitBytes.toDouble()).toFloat().coerceIn(0f, 1f)
      val pct = (ratio * 100f).toInt()
      val daysLeft = BillingCycleUtil.daysUntilReset(quota.resetDayOfMonth)

      Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
      ) {
        Column(modifier = Modifier.padding(16.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = "Monthly Quota",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
              )
              Text(
                text = "${SpeedFormat.formatBytes(usedMonth)} of ${String.format(Locale.US, "%.0f", quota.monthlyLimitGb)} GB · $daysLeft days left (Day ${quota.resetDayOfMonth})",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
              )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
              IconButton(onClick = { showQuotaDialog = true }) {
                Icon(Icons.Rounded.Edit, contentDescription = "Edit Quota", modifier = Modifier.size(20.dp))
              }
              IconButton(onClick = { showResetConfirm = true }) {
                Icon(Icons.Rounded.RestartAlt, contentDescription = "Reset Usage", modifier = Modifier.size(20.dp))
              }
              Text(
                text = "$pct%",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = if (ratio > 0.85f) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
              )
            }
          }

          Spacer(Modifier.height(10.dp))
          LinearProgressIndicator(
            progress = { ratio },
            modifier = Modifier
              .fillMaxWidth()
              .height(10.dp)
              .clip(RoundedCornerShape(8.dp))
          )

          Spacer(Modifier.height(14.dp))
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
              selected = !showToday,
              onClick = { showToday = false },
              label = { Text("This Cycle") }
            )
            FilterChip(
              selected = showToday,
              onClick = { showToday = true },
              label = { Text("Today") }
            )
          }

          Spacer(Modifier.height(10.dp))
          CategoryBreakdownBar(breakdown = breakdown)
        }
      }
    }

    // 3. Total Speed Cap (Main Pipe: This Device + All Shared Clients)
    item {
      SpeedLimitCard(
        title = "Total Speed Cap (All Traffic)",
        subtitle = "Main pipe ceiling: this device + Wi-Fi Hotspot + USB Tethering combined",
        enabled = policy.globalEnabled,
        limitKbps = policy.globalLimitKbps,
        unit = unit,
        masterEnabled = policy.masterEnabled,
        inactiveHint = "Unlimited main pipe (sub-caps below still apply if enabled)",
        onToggle = onToggleGlobal,
        onLimitChange = onGlobalLimitChange,
        onUnitToggle = onToggleUnit
      )
    }

    // 4. Wi-Fi Hotspot Cap
    item {
      val wifiCapped = policy.globalEnabled && policy.hotspotEnabled && policy.hotspotLimitKbps > policy.globalLimitKbps
      val wifiWarning = if (wifiCapped) {
        "Effective: ${SpeedFormat.formatLimit(policy.effectiveHotspotKbps(), unit)} — capped by Total Speed Cap. Raise or turn off Total Cap for higher speed."
      } else null
      val wifiInactive = if (policy.globalEnabled) {
        "Follows Total Speed Cap (${SpeedFormat.formatLimit(policy.globalLimitKbps, unit)})"
      } else {
        "Unlimited"
      }
      SpeedLimitCard(
        title = "Wi-Fi Hotspot Cap",
        subtitle = "Optional tighter cap for wireless hotspot clients (ap0 / wlan)",
        enabled = policy.hotspotEnabled,
        limitKbps = policy.hotspotLimitKbps,
        unit = unit,
        masterEnabled = policy.masterEnabled,
        inactiveHint = wifiInactive,
        effectiveWarning = wifiWarning,
        onToggle = onToggleHotspot,
        onLimitChange = onHotspotLimitChange,
        onUnitToggle = onToggleUnit
      )
    }

    // 5. USB Tethering Cap
    item {
      val usbCapped = policy.globalEnabled && policy.usbEnabled && policy.usbLimitKbps > policy.globalLimitKbps
      val usbWarning = if (usbCapped) {
        "Effective: ${SpeedFormat.formatLimit(policy.effectiveUsbKbps(), unit)} — capped by Total Speed Cap. Raise or turn off Total Cap for higher speed."
      } else null
      val usbInactive = if (policy.globalEnabled) {
        "Follows Total Speed Cap (${SpeedFormat.formatLimit(policy.globalLimitKbps, unit)})"
      } else {
        "Unlimited"
      }
      SpeedLimitCard(
        title = "USB Tethering Cap",
        subtitle = "Optional tighter cap for USB tethered computers (rndis0 / ncm0)",
        enabled = policy.usbEnabled,
        limitKbps = policy.usbLimitKbps,
        unit = unit,
        masterEnabled = policy.masterEnabled,
        inactiveHint = usbInactive,
        effectiveWarning = usbWarning,
        onToggle = onToggleUsb,
        onLimitChange = onUsbLimitChange,
        onUnitToggle = onToggleUnit
      )
    }
  }

  if (showQuotaDialog) {
    var gbInput by remember(quota.monthlyLimitGb) {
      mutableStateOf(
        if (quota.monthlyLimitGb == quota.monthlyLimitGb.toInt().toDouble()) {
          quota.monthlyLimitGb.toInt().toString()
        } else {
          String.format(Locale.US, "%.1f", quota.monthlyLimitGb)
        }
      )
    }
    var dayInput by remember(quota.resetDayOfMonth) {
      mutableStateOf(quota.resetDayOfMonth.toString())
    }
    AlertDialog(
      onDismissRequest = { showQuotaDialog = false },
      title = { Text("Edit Monthly Quota") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
          OutlinedTextField(
            value = gbInput,
            onValueChange = { gbInput = it.filter { c -> c.isDigit() || c == '.' }.take(6) },
            singleLine = true,
            label = { Text("Monthly Limit (GB)") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.fillMaxWidth()
          )
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(20, 50, 80, 100, 200).forEach { preset ->
              FilterChip(
                selected = gbInput == preset.toString(),
                onClick = { gbInput = preset.toString() },
                label = { Text("${preset}G") }
              )
            }
          }
          OutlinedTextField(
            value = dayInput,
            onValueChange = { dayInput = it.filter { c -> c.isDigit() }.take(2) },
            singleLine = true,
            label = { Text("Billing Reset Day (1-28)") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth()
          )
        }
      },
      confirmButton = {
        TextButton(
          onClick = {
            val gb = gbInput.toDoubleOrNull()?.coerceIn(0.5, 5000.0) ?: quota.monthlyLimitGb
            val day = dayInput.toIntOrNull()?.coerceIn(1, 28) ?: quota.resetDayOfMonth
            onUpdateQuota(gb, day)
            showQuotaDialog = false
          }
        ) { Text("Save") }
      },
      dismissButton = {
        TextButton(onClick = { showQuotaDialog = false }) { Text("Cancel") }
      }
    )
  }

  if (showResetConfirm) {
    AlertDialog(
      onDismissRequest = { showResetConfirm = false },
      title = { Text("Reset Usage Counters?") },
      text = { Text("This sets today and monthly traffic totals for this phone and all devices back to 0 B. Saved device names and limits are kept.") },
      confirmButton = {
        TextButton(
          onClick = {
            onResetUsage()
            showResetConfirm = false
          }
        ) { Text("Reset to 0") }
      },
      dismissButton = {
        TextButton(onClick = { showResetConfirm = false }) { Text("Cancel") }
      }
    )
  }
}

@Composable
private fun ModemHealthCard(
  telemetry: ModemTelemetry,
  onlineClients: Int,
  ttlEnabled: Boolean
) {
  val batText = if (telemetry.batteryLevel >= 0) {
    "${telemetry.batteryLevel}% · ${telemetry.chargingSource} · ${String.format(Locale.US, "%.1f°C", telemetry.batteryTempC)}"
  } else {
    "Reading battery…"
  }
  val radioLine = buildString {
    if (telemetry.operatorName.isNotBlank()) append(telemetry.operatorName).append(" · ")
    append(telemetry.networkType.ifBlank { "Standby" })
    if (telemetry.lteBand.isNotBlank()) append(" ").append(telemetry.lteBand)
    if (telemetry.rsrpDbm != null) {
      append(" · RSRP ").append(telemetry.rsrpDbm).append(" dBm")
      if (telemetry.sinrDb != null) append(" · SINR ").append(telemetry.sinrDb).append(" dB")
    }
  }
  val uptimeHrs = telemetry.uptimeSeconds / 3600L
  val uptimeMins = (telemetry.uptimeSeconds % 3600L) / 60L
  val ramText = if (telemetry.memTotalMb > 0) {
    String.format(Locale.US, "RAM %.1f/%.1f GB", telemetry.memUsedMb / 1024.0, telemetry.memTotalMb / 1024.0)
  } else {
    "RAM —"
  }

  Card(
    shape = RoundedCornerShape(22.dp),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
  ) {
    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Text(
          text = "Modem Health & Signal",
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold
        )
        Text(
          text = if (ttlEnabled) "TTL 65 ON" else "$onlineClients online",
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.primary
        )
      }
      Text(
        text = batText,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.Medium
      )
      Text(
        text = radioLine,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
      )
      Text(
        text = "$ramText · Up ${uptimeHrs}h ${uptimeMins}m" +
          (telemetry.tailscaleIp?.let { " · TS $it" } ?: ""),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
      )
    }
  }
}

@Composable
private fun VpnShareCard(
  vpnShareEnabled: Boolean,
  killSwitchEnabled: Boolean,
  activeVpnIface: String?,
  tetherActive: Boolean,
  onToggleVpnShare: (Boolean) -> Unit,
  onToggleKillSwitch: (Boolean) -> Unit
) {
  val statusText = when {
    vpnShareEnabled && !activeVpnIface.isNullOrBlank() && tetherActive ->
      "Routing Hotspot & USB traffic via $activeVpnIface"
    vpnShareEnabled && !activeVpnIface.isNullOrBlank() ->
      "VPN $activeVpnIface ready (waiting for Hotspot/USB)"
    vpnShareEnabled && killSwitchEnabled ->
      "No active VPN — tethered internet blocked (Kill Switch)"
    vpnShareEnabled ->
      "No active VPN detected (connect a VPN app to route clients)"
    !activeVpnIface.isNullOrBlank() ->
      "VPN $activeVpnIface detected · Off (clients use direct data)"
    else ->
      "Route Wi-Fi Hotspot & USB clients through phone's active VPN"
  }
  val badgeText = when {
    vpnShareEnabled && !activeVpnIface.isNullOrBlank() -> "VIA $activeVpnIface"
    vpnShareEnabled && killSwitchEnabled -> "KILL SWITCH"
    vpnShareEnabled -> "WAITING"
    else -> "OFF"
  }

  Card(
    shape = RoundedCornerShape(22.dp),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
  ) {
    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
              text = "VPN Hotspot Sharing",
              style = MaterialTheme.typography.titleMedium,
              fontWeight = FontWeight.SemiBold
            )
            Text(
              text = badgeText,
              style = MaterialTheme.typography.labelSmall,
              fontWeight = FontWeight.Bold,
              color = if (vpnShareEnabled && !activeVpnIface.isNullOrBlank()) {
                MaterialTheme.colorScheme.primary
              } else {
                MaterialTheme.colorScheme.onSurfaceVariant
              }
            )
          }
          Text(
            text = statusText,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
          )
        }
        Spacer(Modifier.width(8.dp))
        Switch(
          checked = vpnShareEnabled,
          onCheckedChange = onToggleVpnShare
        )
      }

      if (vpnShareEnabled) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = "VPN Kill Switch",
              style = MaterialTheme.typography.titleSmall,
              fontWeight = FontWeight.Medium
            )
            Text(
              text = "Block hotspot clients if the VPN drops so your real IP never leaks",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant
            )
          }
          Spacer(Modifier.width(8.dp))
          Switch(
            checked = killSwitchEnabled,
            onCheckedChange = onToggleKillSwitch
          )
        }
      }
    }
  }
}

@Composable
private fun CategoryBreakdownBar(breakdown: CategoryBreakdown) {
  val segments = listOf(
    Triple("PC", breakdown.pcBytes, Color(0xFF38BDF8)),
    Triple("Phone", breakdown.phoneBytes, Color(0xFF34D399)),
    Triple("Tablet", breakdown.tabletBytes, Color(0xFFA78BFA)),
    Triple("Other", breakdown.otherBytes, Color(0xFFFBBF24)),
    Triple("This Device", breakdown.thisDeviceBytes, Color(0xFF94A3B8))
  )
  val total = breakdown.totalBytes.coerceAtLeast(1L)

  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .height(10.dp)
        .clip(RoundedCornerShape(8.dp))
        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
    ) {
      for ((_, bytes, color) in segments) {
        if (bytes > 0L) {
          val weight = (bytes.toFloat() / total.toFloat()).coerceAtLeast(0.02f)
          Box(
            modifier = Modifier
              .weight(weight)
              .fillMaxSize()
              .background(color)
          )
        }
      }
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
      for ((label, bytes, color) in segments) {
        if (bytes > 0L || label == "PC" || label == "Phone" || label == "Tablet" || label == "This Device") {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Box(
                modifier = Modifier
                  .size(10.dp)
                  .clip(CircleShape)
                  .background(color)
              )
              Spacer(Modifier.width(8.dp))
              Text(label, style = MaterialTheme.typography.bodySmall)
            }
            Text(
              text = SpeedFormat.formatBytes(bytes),
              style = MaterialTheme.typography.bodySmall,
              fontWeight = FontWeight.Medium,
              color = MaterialTheme.colorScheme.onSurfaceVariant
            )
          }
        }
      }
    }
  }
}
