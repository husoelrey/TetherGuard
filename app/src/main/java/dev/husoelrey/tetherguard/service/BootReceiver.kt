package dev.husoelrey.tetherguard.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.husoelrey.tetherguard.data.SettingsStore

class BootReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    if (intent.action == Intent.ACTION_BOOT_COMPLETED ||
      intent.action == Intent.ACTION_LOCKED_BOOT_COMPLETED
    ) {
      val settings = SettingsStore(context).load()
      if (settings.autoStartOnBoot) {
        TetherGuardService.start(context)
      }
    }
  }
}
