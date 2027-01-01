package dev.husoelrey.tetherguard

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.core.content.ContextCompat
import dev.husoelrey.tetherguard.model.SpeedUnit
import dev.husoelrey.tetherguard.service.TetherGuardService
import dev.husoelrey.tetherguard.ui.screens.DevicesScreen
import dev.husoelrey.tetherguard.ui.screens.OverviewScreen
import dev.husoelrey.tetherguard.ui.screens.SettingsScreen
import dev.husoelrey.tetherguard.ui.theme.TetherGuardTheme

class MainActivity : ComponentActivity() {
  private val notifPermissionLauncher = registerForActivityResult(
    ActivityResultContracts.RequestPermission()
  ) { }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
      ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
    ) {
      notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    val controller = (application as TetherGuardApp).controller

    setContent {
      TetherGuardTheme {
        TetherGuardRootScreen(
          controller = controller,
          onStartService = { TetherGuardService.start(this) },
          onStopService = { TetherGuardService.stop(this) }
        )
      }
    }
  }

  override fun onStart() {
    super.onStart()
    (application as TetherGuardApp).controller.setUiVisible(true)
  }

  override fun onStop() {
    (application as TetherGuardApp).controller.setUiVisible(false)
    super.onStop()
  }
}

@Composable
private fun TetherGuardRootScreen(
  controller: dev.husoelrey.tetherguard.service.TetherGuardController,
  onStartService: () -> Unit,
  onStopService: () -> Unit
) {
  val state by controller.uiState.collectAsState()
  var tab by rememberSaveable { mutableIntStateOf(0) }

  Scaffold(
    topBar = {
      CenterAlignedTopAppBar(
        title = {
          Text(
            text = "TetherGuard",
            fontWeight = FontWeight.Bold
          )
        }
      )
    },
    bottomBar = {
      NavigationBar {
        NavigationBarItem(
          selected = tab == 0,
          onClick = { tab = 0 },
          icon = { Icon(Icons.Rounded.Speed, contentDescription = "Overview") },
          label = { Text("Overview") }
        )
        NavigationBarItem(
          selected = tab == 1,
          onClick = { tab = 1 },
          icon = { Icon(Icons.Rounded.Devices, contentDescription = "Devices") },
          label = {
            val count = state.onlineDevices.size
            Text(if (count > 0) "Devices ($count)" else "Devices")
          }
        )
        NavigationBarItem(
          selected = tab == 2,
          onClick = { tab = 2 },
          icon = { Icon(Icons.Rounded.Tune, contentDescription = "Settings") },
          label = { Text("Settings") }
        )
      }
    }
  ) { innerPadding ->
    when (tab) {
      0 -> OverviewScreen(
        state = state,
        onStartService = onStartService,
        onStopService = onStopService,
        onToggleMaster = { on ->
          controller.updateSettings { it.copy(policy = it.policy.copy(masterEnabled = on)) }
        },
        onToggleGlobal = { on ->
          controller.updateSettings { it.copy(policy = it.policy.copy(globalEnabled = on)) }
        },
        onGlobalLimitChange = { kbps ->
          controller.updateSettings { it.copy(policy = it.policy.withGlobalLimit(kbps)) }
        },
        onToggleHotspot = { on ->
          controller.updateSettings { s ->
            val p = s.policy
            val clamped = if (on && p.globalEnabled && p.hotspotLimitKbps > p.globalLimitKbps) p.globalLimitKbps else p.hotspotLimitKbps
            s.copy(policy = p.copy(hotspotEnabled = on, hotspotLimitKbps = clamped))
          }
        },
        onHotspotLimitChange = { kbps ->
          controller.updateSettings { it.copy(policy = it.policy.copy(hotspotLimitKbps = kbps)) }
        },
        onToggleUsb = { on ->
          controller.updateSettings { s ->
            val p = s.policy
            val clamped = if (on && p.globalEnabled && p.usbLimitKbps > p.globalLimitKbps) p.globalLimitKbps else p.usbLimitKbps
            s.copy(policy = p.copy(usbEnabled = on, usbLimitKbps = clamped))
          }
        },
        onUsbLimitChange = { kbps ->
          controller.updateSettings { it.copy(policy = it.policy.copy(usbLimitKbps = kbps)) }
        },
        onToggleVpnShare = { on ->
          controller.updateSettings { it.copy(policy = it.policy.copy(vpnShareEnabled = on)) }
        },
        onToggleVpnKillSwitch = { on ->
          controller.updateSettings { it.copy(policy = it.policy.copy(vpnShareKillSwitch = on)) }
        },
        onUpdateQuota = { gb, day ->
          controller.updateQuota(gb, day)
        },
        onResetUsage = {
          controller.resetUsageHistory()
        },
        onToggleUnit = {
          controller.updateSettings { s ->
            val next = if (s.speedUnit == SpeedUnit.MBPS) SpeedUnit.KBPS else SpeedUnit.MBPS
            s.copy(speedUnit = next)
          }
        },
        modifier = Modifier.padding(innerPadding)
      )

      1 -> DevicesScreen(
        state = state,
        onUpdateDevice = { mac, name, cat, limit, blocked ->
          controller.updateDevice(mac, name, cat, limit, blocked)
        },
        onDeleteDevice = { mac -> controller.deleteDevice(mac) },
        modifier = Modifier.padding(innerPadding)
      )

      else -> SettingsScreen(
        state = state,
        onUpdateSettings = { controller.updateSettings(it) },
        onResetUsage = { controller.resetUsageHistory() },
        onRefreshDiagnostics = { controller.refreshNow() },
        modifier = Modifier.padding(innerPadding)
      )
    }
  }
}
