package dev.husoelrey.tetherguard.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.husoelrey.tetherguard.model.AppSettings
import dev.husoelrey.tetherguard.model.SpeedUnit
import dev.husoelrey.tetherguard.model.TetherGuardUiState
import java.util.Locale

@Composable
fun SettingsScreen(
  state: TetherGuardUiState,
  onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
  onResetUsage: () -> Unit,
  onRefreshDiagnostics: () -> Unit,
  modifier: Modifier = Modifier
) {
  val settings = state.settings
  val diag = state.diagnostics
  var quotaText by remember(settings.quota.monthlyLimitGb) {
    mutableStateOf(String.format(Locale.US, "%.0f", settings.quota.monthlyLimitGb))
  }
  var resetDayText by remember(settings.quota.resetDayOfMonth) {
    mutableStateOf(settings.quota.resetDayOfMonth.toString())
  }
  var pinText by remember(settings.webUi.pin) { mutableStateOf(settings.webUi.pin) }
  var portText by remember(settings.webUi.port) { mutableStateOf(settings.webUi.port.toString()) }
  var showDiagnostics by remember { mutableStateOf(false) }
  var showResetConfirm by remember { mutableStateOf(false) }

  LazyColumn(
    modifier = modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp)
  ) {
    // 1. Quota & Units
    item {
      Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Text("Quota & Display Units", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

          Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
              value = quotaText,
              onValueChange = { quotaText = it.filter { c -> c.isDigit() || c == '.' } },
              singleLine = true,
              label = { Text("Monthly Quota (GB)") },
              keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
              modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
              value = resetDayText,
              onValueChange = { resetDayText = it.filter { c -> c.isDigit() }.take(2) },
              singleLine = true,
              label = { Text("Reset Day (1-28)") },
              keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
              modifier = Modifier.weight(1f)
            )
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              FilterChip(
                selected = settings.speedUnit == SpeedUnit.MBPS,
                onClick = { onUpdateSettings { it.copy(speedUnit = SpeedUnit.MBPS) } },
                label = { Text("Mbps") }
              )
              FilterChip(
                selected = settings.speedUnit == SpeedUnit.KBPS,
                onClick = { onUpdateSettings { it.copy(speedUnit = SpeedUnit.KBPS) } },
                label = { Text("KB/s") }
              )
            }
            Button(
              onClick = {
                val gb = quotaText.toDoubleOrNull()?.coerceIn(1.0, 2000.0) ?: settings.quota.monthlyLimitGb
                val day = resetDayText.toIntOrNull()?.coerceIn(1, 28) ?: settings.quota.resetDayOfMonth
                onUpdateSettings { s ->
                  s.copy(quota = s.quota.copy(monthlyLimitGb = gb, resetDayOfMonth = day))
                }
              }
            ) {
              Text("Save Quota")
            }
          }
        }
      }
    }

    // 2. Remote Web Dashboard
    item {
      Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text("Remote Web Dashboard", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
              Text(
                text = "Control speed limits and view modem telemetry from your browser (LAN/Tailscale only)",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
              )
            }
            Spacer(Modifier.width(8.dp))
            Switch(
              checked = settings.webUi.enabled,
              onCheckedChange = { on ->
                onUpdateSettings { it.copy(webUi = it.webUi.copy(enabled = on)) }
              }
            )
          }

          if (settings.webUi.enabled) {
            val port = settings.webUi.port
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
              diag.tailscaleIp?.let {
                Text("Tailscale: http://$it:$port", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
              }
              diag.hotspotIp?.let {
                Text("Local / Hotspot: http://$it:$port", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
              }
            }

            ToggleRow(
              title = "Require Access PIN",
              subtitle = "Keep off for instant 1-tap access over Tailscale; turn on if sharing hotspot with untrusted guests",
              checked = settings.webUi.requirePin,
              onCheckedChange = { req ->
                onUpdateSettings { it.copy(webUi = it.webUi.copy(requirePin = req)) }
              }
            )

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
              if (settings.webUi.requirePin) {
                OutlinedTextField(
                  value = pinText,
                  onValueChange = { pinText = it.filter { c -> c.isDigit() }.take(8) },
                  singleLine = true,
                  label = { Text("Access PIN") },
                  keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                  modifier = Modifier.weight(1f)
                )
              }
              OutlinedTextField(
                value = portText,
                onValueChange = { portText = it.filter { c -> c.isDigit() }.take(5) },
                singleLine = true,
                label = { Text("Port") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f)
              )
              TextButton(
                onClick = {
                  val newPort = portText.toIntOrNull()?.coerceIn(1024, 65535) ?: 8888
                  val newPin = pinText.ifBlank { "4829" }
                  onUpdateSettings { it.copy(webUi = it.webUi.copy(port = newPort, pin = newPin)) }
                }
              ) {
                Text("Apply")
              }
            }
          }
        }
      }
    }

    // 3. Automation & Kernel Options
    item {
      Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
          Text("Router & Kernel Options", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

          ToggleRow(
            title = "Auto-start on Boot",
            subtitle = "Restore speed limits and usage monitoring after reboot",
            checked = settings.autoStartOnBoot,
            onCheckedChange = { on -> onUpdateSettings { it.copy(autoStartOnBoot = on) } }
          )

          ToggleRow(
            title = "Disable BPF Tether Offload",
            subtitle = "Ensures Android 12+ forwards tethered packets through iptables & tc HTB",
            checked = settings.policy.disableBpfOffload,
            onCheckedChange = { on ->
              onUpdateSettings { it.copy(policy = it.policy.copy(disableBpfOffload = on)) }
            }
          )

          ToggleRow(
            title = "TTL=65 Carrier Bypass",
            subtitle = "Normalizes outbound packet TTL to avoid carrier hotspot throttling",
            checked = settings.policy.ttlBypassEnabled,
            onCheckedChange = { on ->
              onUpdateSettings { it.copy(policy = it.policy.copy(ttlBypassEnabled = on)) }
            }
          )
        }
      }
    }

    // 4. Collapsible Engine Diagnostics (Progressive Disclosure)
    item {
      Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
      ) {
        Column(modifier = Modifier.padding(16.dp)) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .clickable { showDiagnostics = !showDiagnostics },
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Column {
              Text("Engine Diagnostics", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
              Text(
                text = if (diag.hasRoot) "Root OK · HTB ${if (diag.htbSupported) "ready" else "missing"}" else "No root access",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
              )
            }
            Icon(
              imageVector = if (showDiagnostics) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
              contentDescription = null
            )
          }

          if (showDiagnostics) {
            Spacer(Modifier.height(10.dp))
            DiagRow("Root / su", if (diag.hasRoot) "Granted (${diag.suPath ?: "su"})" else "Denied")
            DiagRow("tc / HTB / IFB", "tc=${diag.tcAvailable} · HTB=${diag.htbSupported} · ifb0=${diag.ifbSupported}")
            DiagRow("iptables / ip6tables", "v4=${diag.iptablesAvailable} · v6=${diag.ip6tablesAvailable}")
            DiagRow("Upstream", diag.activeUpstreamIfaces.joinToString(", ").ifBlank { "None" })
            DiagRow("Tether Interfaces", diag.activeTetherIfaces.joinToString(", ").ifBlank { "None active" })
            DiagRow("Active VPN", diag.activeVpnIface ?: "None")
            DiagRow("VPN Hotspot Sharing", if (diag.vpnShareActive) "Active (table 66)" else if (settings.policy.vpnShareEnabled) "Waiting for VPN" else "Off")
            DiagRow("BPF Offload Disabled", diag.bpfOffloadDisabled.toString())
            DiagRow("Web Server", if (diag.webServerRunning) "Running (:${settings.webUi.port})" else "Stopped")
            diag.lastError?.let { DiagRow("Last Error", it) }

            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onRefreshDiagnostics) {
              Text("Re-check Engine")
            }
          }
        }
      }
    }

    // 5. Reset Usage Data
    item {
      OutlinedButton(
        onClick = { showResetConfirm = true },
        modifier = Modifier.fillMaxWidth()
      ) {
        Text("Reset Stored Usage Counters")
      }
    }
  }

  if (showResetConfirm) {
    AlertDialog(
      onDismissRequest = { showResetConfirm = false },
      title = { Text("Reset Usage History?") },
      text = { Text("This clears all daily and monthly traffic totals for all devices. Saved device names and categories are kept.") },
      confirmButton = {
        TextButton(
          onClick = {
            onResetUsage()
            showResetConfirm = false
          }
        ) {
          Text("Reset")
        }
      },
      dismissButton = {
        TextButton(onClick = { showResetConfirm = false }) {
          Text("Cancel")
        }
      }
    )
  }
}

@Composable
private fun ToggleRow(
  title: String,
  subtitle: String,
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically
  ) {
    Column(modifier = Modifier.weight(1f)) {
      Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
      Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Spacer(Modifier.width(8.dp))
    Switch(checked = checked, onCheckedChange = onCheckedChange)
  }
}

@Composable
private fun DiagRow(label: String, value: String) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .padding(vertical = 2.dp),
    horizontalArrangement = Arrangement.SpaceBetween
  ) {
    Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.width(12.dp))
    Text(value, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
  }
}
