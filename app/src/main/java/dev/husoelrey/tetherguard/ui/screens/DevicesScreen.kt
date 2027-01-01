package dev.husoelrey.tetherguard.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DevicesOther
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.TabletAndroid
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.husoelrey.tetherguard.model.ConnectionType
import dev.husoelrey.tetherguard.model.DeviceCategory
import dev.husoelrey.tetherguard.model.SpeedFormat
import dev.husoelrey.tetherguard.model.SpeedUnit
import dev.husoelrey.tetherguard.model.TetherGuardUiState
import dev.husoelrey.tetherguard.model.TrackedDevice
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun DevicesScreen(
  state: TetherGuardUiState,
  onUpdateDevice: (mac: String, customName: String?, category: DeviceCategory, customLimitKbps: Int, isBlocked: Boolean) -> Unit,
  onDeleteDevice: (mac: String) -> Unit,
  modifier: Modifier = Modifier
) {
  var selectedDevice by remember { mutableStateOf<TrackedDevice?>(null) }
  val unit = state.settings.speedUnit

  LazyColumn(
    modifier = modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp)
  ) {
    if (state.devices.isEmpty()) {
      item {
        Card(
          shape = RoundedCornerShape(22.dp),
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
        ) {
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
          ) {
            Icon(
              Icons.Rounded.Wifi,
              contentDescription = null,
              modifier = Modifier.size(40.dp),
              tint = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.height(10.dp))
            Text("No tethered devices yet", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(
              text = "Turn on Wi-Fi Hotspot or USB Tethering and connect a phone, tablet, or PC. Clients appear here automatically with live usage.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant
            )
          }
        }
      }
    } else {
      if (state.onlineDevices.isNotEmpty()) {
        item {
          Text(
            text = "Online (${state.onlineDevices.size})",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 4.dp)
          )
        }
        items(state.onlineDevices, key = { it.mac }) { dev ->
          DeviceCard(device = dev, unit = unit, onClick = { selectedDevice = dev })
        }
      }

      if (state.offlineDevices.isNotEmpty()) {
        item {
          Text(
            text = "History (${state.offlineDevices.size})",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
          )
        }
        items(state.offlineDevices, key = { it.mac }) { dev ->
          DeviceCard(device = dev, unit = unit, onClick = { selectedDevice = dev })
        }
      }
    }
  }

  val sheetDevice = selectedDevice
  if (sheetDevice != null) {
    // Keep freshest data for the open sheet
    val latest = state.devices.firstOrNull { it.mac == sheetDevice.mac } ?: sheetDevice
    DeviceDetailSheet(
      device = latest,
      unit = unit,
      onDismiss = { selectedDevice = null },
      onSave = { name, cat, limitKbps, blocked ->
        onUpdateDevice(latest.mac, name, cat, limitKbps, blocked)
        selectedDevice = null
      },
      onDelete = {
        onDeleteDevice(latest.mac)
        selectedDevice = null
      }
    )
  }
}

@Composable
private fun DeviceCard(
  device: TrackedDevice,
  unit: SpeedUnit,
  onClick: () -> Unit
) {
  Card(
    modifier = Modifier
      .fillMaxWidth()
      .clickable(onClick = onClick),
    shape = RoundedCornerShape(20.dp),
    colors = CardDefaults.cardColors(
      containerColor = if (device.isOnline) {
        MaterialTheme.colorScheme.surfaceContainerHigh
      } else {
        MaterialTheme.colorScheme.surfaceContainerLow
      }
    )
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(14.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (device.isBlocked) {
          MaterialTheme.colorScheme.errorContainer
        } else if (device.isOnline) {
          MaterialTheme.colorScheme.primaryContainer
        } else {
          MaterialTheme.colorScheme.surfaceContainerHighest
        },
        modifier = Modifier.size(44.dp)
      ) {
        Icon(
          imageVector = if (device.isBlocked) Icons.Rounded.Block else categoryIcon(device.category),
          contentDescription = device.category.label,
          tint = if (device.isBlocked) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer,
          modifier = Modifier.padding(10.dp)
        )
      }

      Spacer(Modifier.width(12.dp))
      Column(modifier = Modifier.weight(1f)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(
            text = device.displayName,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold
          )
          if (device.isRandomizedMac) {
            Spacer(Modifier.width(6.dp))
            Icon(
              Icons.Rounded.WarningAmber,
              contentDescription = "Randomized MAC",
              tint = MaterialTheme.colorScheme.tertiary,
              modifier = Modifier.size(15.dp)
            )
          }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          Icon(
            imageVector = if (device.connectionType == ConnectionType.USB_TETHER) Icons.Rounded.Usb else Icons.Rounded.Wifi,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(13.dp)
          )
          Text(
            text = buildString {
              append(device.category.label)
              if (device.isOnline && !device.ipAddress.isNullOrBlank()) {
                append(" · ").append(device.ipAddress)
              }
              if (device.isBlocked) {
                append(" · Blocked")
              } else if (device.customLimitKbps > 0) {
                append(" · ").append(SpeedFormat.formatLimit(device.customLimitKbps, unit))
              }
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
          )
        }
      }

      Column(horizontalAlignment = Alignment.End) {
        Text(
          text = SpeedFormat.formatBytes(device.monthTotalBytes),
          style = MaterialTheme.typography.titleSmall,
          fontWeight = FontWeight.Bold
        )
        Text(
          text = if (device.isOnline && (device.currentRxBps + device.currentTxBps) > 0L) {
            SpeedFormat.formatLiveRate(device.currentRxBps + device.currentTxBps, unit)
          } else {
            "Today ${SpeedFormat.formatBytes(device.todayTotalBytes)}"
          },
          style = MaterialTheme.typography.labelSmall,
          color = if (device.isOnline) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
        )
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DeviceDetailSheet(
  device: TrackedDevice,
  unit: SpeedUnit,
  onDismiss: () -> Unit,
  onSave: (customName: String?, category: DeviceCategory, customLimitKbps: Int, isBlocked: Boolean) -> Unit,
  onDelete: () -> Unit
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  var nameText by remember(device.mac) { mutableStateOf(device.customName ?: device.hostname.orEmpty()) }
  var category by remember(device.mac) { mutableStateOf(device.category) }
  var isBlocked by remember(device.mac) { mutableStateOf(device.isBlocked) }
  var useCustomLimit by remember(device.mac) { mutableStateOf(device.customLimitKbps > 0) }
  var customKbps by remember(device.mac) {
    mutableIntStateOf(if (device.customLimitKbps > 0) device.customLimitKbps else 1250)
  }
  var limitText by remember(device.mac, unit) {
    mutableStateOf(
      when (unit) {
        SpeedUnit.KBPS -> customKbps.toString()
        SpeedUnit.MBPS -> String.format(Locale.US, "%.1f", SpeedFormat.kbpsToMbps(customKbps)).removeSuffix(".0")
      }
    )
  }

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 20.dp, vertical = 8.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
      Text(
        text = device.displayName,
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.Bold
      )
      Text(
        text = "MAC ${device.mac.uppercase(Locale.US)} · ${device.ipAddress ?: "Offline"}" +
          (device.vendor?.let { " · $it" } ?: ""),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
      )

      if (device.isRandomizedMac) {
        Surface(
          shape = RoundedCornerShape(12.dp),
          color = MaterialTheme.colorScheme.secondaryContainer
        ) {
          Text(
            text = "Randomized MAC detected. Switch this Wi-Fi network to 'Device MAC' on the client for permanent tracking across reconnects.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(10.dp)
          )
        }
      }

      // Usage breakdown
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
      ) {
        StatPill("Today", SpeedFormat.formatBytes(device.todayTotalBytes))
        StatPill("This Cycle", SpeedFormat.formatBytes(device.monthTotalBytes))
        StatPill("DL / UL", "${SpeedFormat.formatBytes(device.monthRxBytes)} / ${SpeedFormat.formatBytes(device.monthTxBytes)}")
      }

      HorizontalDivider()

      OutlinedTextField(
        value = nameText,
        onValueChange = { nameText = it },
        singleLine = true,
        label = { Text("Device Name") },
        modifier = Modifier.fillMaxWidth()
      )

      Text("Category", style = MaterialTheme.typography.labelLarge)
      FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (cat in DeviceCategory.entries) {
          FilterChip(
            selected = category == cat,
            onClick = { category = cat },
            label = { Text(cat.label) }
          )
        }
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text("Custom Speed Limit", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
          Text(
            text = if (useCustomLimit) SpeedFormat.formatLimit(customKbps, unit) else "Inherits shared hotspot/USB limit",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
          )
        }
        Switch(checked = useCustomLimit, onCheckedChange = { useCustomLimit = it })
      }

      if (useCustomLimit) {
        Slider(
          value = customKbps.toFloat().coerceIn(64f, 12500f),
          valueRange = 64f..12500f,
          onValueChange = { v ->
            customKbps = (v / 25f).roundToInt() * 25
            limitText = when (unit) {
              SpeedUnit.KBPS -> customKbps.toString()
              SpeedUnit.MBPS -> String.format(Locale.US, "%.1f", SpeedFormat.kbpsToMbps(customKbps)).removeSuffix(".0")
            }
          }
        )
        OutlinedTextField(
          value = limitText,
          onValueChange = { raw ->
            limitText = raw.filter { c -> c.isDigit() || c == '.' || c == ',' }
            val p = limitText.replace(",", ".").toDoubleOrNull()
            if (p != null) {
              customKbps = when (unit) {
                SpeedUnit.KBPS -> p.roundToInt()
                SpeedUnit.MBPS -> SpeedFormat.mbpsToKbps(p)
              }.coerceIn(SpeedFormat.MIN_LIMIT_KBPS, SpeedFormat.MAX_LIMIT_KBPS)
            }
          },
          singleLine = true,
          label = { Text("Exact per-device limit (${unit.suffix})") },
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
          modifier = Modifier.fillMaxWidth()
        )
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text("Block Internet Access", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
          Text(
            text = "Drops all forwarded traffic for this device",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
          )
        }
        Switch(checked = isBlocked, onCheckedChange = { isBlocked = it })
      }

      Spacer(Modifier.height(4.dp))
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        TextButton(onClick = onDelete) {
          Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(4.dp))
          Text("Forget")
        }
        Button(
          onClick = {
            onSave(
              nameText.trim().ifBlank { null },
              category,
              if (useCustomLimit) customKbps else 0,
              isBlocked
            )
          }
        ) {
          Text("Save")
        }
      }
      Spacer(Modifier.height(18.dp))
    }
  }
}

@Composable
private fun StatPill(label: String, value: String) {
  Column {
    Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
  }
}

private fun categoryIcon(category: DeviceCategory): ImageVector = when (category) {
  DeviceCategory.PHONE -> Icons.Rounded.Smartphone
  DeviceCategory.TABLET -> Icons.Rounded.TabletAndroid
  DeviceCategory.PC -> Icons.Rounded.Computer
  DeviceCategory.OTHER -> Icons.Rounded.DevicesOther
}
