package dev.husoelrey.tetherguard.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import dev.husoelrey.tetherguard.MainActivity
import dev.husoelrey.tetherguard.R
import dev.husoelrey.tetherguard.TetherGuardApp
import dev.husoelrey.tetherguard.model.SpeedFormat
import dev.husoelrey.tetherguard.model.TetherGuardUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class TetherGuardService : Service() {
  companion object {
    const val CHANNEL_ID = "tetherguard_monitor"
    const val NOTIFICATION_ID = 4101
    const val ACTION_START = "dev.husoelrey.tetherguard.START"
    const val ACTION_STOP = "dev.husoelrey.tetherguard.STOP"

    fun start(context: Context) {
      val intent = Intent(context, TetherGuardService::class.java).apply { action = ACTION_START }
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        context.startForegroundService(intent)
      } else {
        context.startService(intent)
      }
    }

    fun stop(context: Context) {
      val intent = Intent(context, TetherGuardService::class.java).apply { action = ACTION_STOP }
      context.startService(intent)
    }
  }

  private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

  override fun onCreate() {
    super.onCreate()
    createNotificationChannel()
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    val controller = (application as TetherGuardApp).controller
    if (intent?.action == ACTION_STOP) {
      controller.stopMonitoring(cleanupKernel = true)
      stopForeground(STOP_FOREGROUND_REMOVE)
      stopSelf()
      return START_NOT_STICKY
    }

    val notification = buildNotification(controller.uiState.value)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
      startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
    } else {
      startForeground(NOTIFICATION_ID, notification)
    }

    controller.startMonitoring()

    serviceScope.launch {
      var lastText = ""
      controller.uiState.collect { state ->
        val summary = buildSummaryText(state)
        if (summary != lastText) {
          lastText = summary
          val nm = getSystemService(NotificationManager::class.java)
          nm.notify(NOTIFICATION_ID, buildNotification(state))
        }
      }
    }

    return START_STICKY
  }

  override fun onDestroy() {
    serviceScope.cancel()
    super.onDestroy()
  }

  override fun onBind(intent: Intent?): IBinder? = null

  private fun createNotificationChannel() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val channel = NotificationChannel(
        CHANNEL_ID,
        "TetherGuard Router Monitor",
        NotificationManager.IMPORTANCE_LOW
      ).apply {
        description = "Shows active speed limit and connected tethered devices"
        setShowBadge(false)
      }
      getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }
  }

  private fun buildSummaryText(state: TetherGuardUiState): String {
    val p = state.settings.policy
    val limitText = if (p.masterEnabled && p.globalEnabled) {
      SpeedFormat.formatLimit(p.globalLimitKbps, state.settings.speedUnit)
    } else if (p.masterEnabled && p.hotspotEnabled) {
      "Hotspot ${SpeedFormat.formatLimit(p.hotspotLimitKbps, state.settings.speedUnit)}"
    } else {
      "Unlimited"
    }
    val online = state.onlineDevices.size
    val used = SpeedFormat.formatBytes(state.monthTotalBytes)
    return "$limitText · $online online · $used used"
  }

  private fun buildNotification(state: TetherGuardUiState): Notification {
    val openIntent = PendingIntent.getActivity(
      this,
      0,
      Intent(this, MainActivity::class.java),
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )
    return NotificationCompat.Builder(this, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_qs_tetherguard)
      .setContentTitle("TetherGuard Active")
      .setContentText(buildSummaryText(state))
      .setOngoing(true)
      .setOnlyAlertOnce(true)
      .setContentIntent(openIntent)
      .build()
  }
}
