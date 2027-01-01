package dev.husoelrey.tetherguard.data

import android.content.Context
import dev.husoelrey.tetherguard.model.AppSettings
import dev.husoelrey.tetherguard.model.QuotaConfig
import dev.husoelrey.tetherguard.model.SpeedPolicy
import dev.husoelrey.tetherguard.model.SpeedUnit
import dev.husoelrey.tetherguard.model.WebUiConfig
import kotlin.random.Random

class SettingsStore(context: Context) {
  private val prefs = context.getSharedPreferences("tetherguard_prefs", Context.MODE_PRIVATE)

  fun load(): AppSettings {
    val defaultPin = prefs.getString("web_pin", null) ?: run {
      val generated = Random.nextInt(1000, 9999).toString()
      prefs.edit().putString("web_pin", generated).apply()
      generated
    }

    return AppSettings(
      speedUnit = SpeedUnit.fromName(prefs.getString("speed_unit", SpeedUnit.MBPS.name)),
      autoStartOnBoot = prefs.getBoolean("auto_start_boot", true),
      quota = QuotaConfig(
        monthlyLimitGb = prefs.getFloat("quota_gb", 80f).toDouble(),
        resetDayOfMonth = prefs.getInt("quota_reset_day", 1).coerceIn(1, 28)
      ),
      policy = SpeedPolicy(
        masterEnabled = prefs.getBoolean("master_enabled", true),
        globalEnabled = prefs.getBoolean("global_enabled", true),
        globalLimitKbps = prefs.getInt("global_limit_kbps", 2500),
        hotspotEnabled = prefs.getBoolean("hotspot_enabled", false),
        hotspotLimitKbps = prefs.getInt("hotspot_limit_kbps", 2500),
        usbEnabled = prefs.getBoolean("usb_enabled", false),
        usbLimitKbps = prefs.getInt("usb_limit_kbps", 2500),
        ttlBypassEnabled = prefs.getBoolean("ttl_bypass", false),
        disableBpfOffload = prefs.getBoolean("disable_bpf_offload", true),
        vpnShareEnabled = prefs.getBoolean("vpn_share_enabled", false),
        vpnShareKillSwitch = prefs.getBoolean("vpn_share_kill_switch", false)
      ),
      webUi = WebUiConfig(
        enabled = prefs.getBoolean("web_enabled", false),
        port = prefs.getInt("web_port", 8888).coerceIn(1024, 65535),
        pin = defaultPin,
        requirePin = prefs.getBoolean("web_require_pin", false)
      )
    )
  }

  fun save(settings: AppSettings) {
    prefs.edit()
      .putString("speed_unit", settings.speedUnit.name)
      .putBoolean("auto_start_boot", settings.autoStartOnBoot)
      .putFloat("quota_gb", settings.quota.monthlyLimitGb.toFloat())
      .putInt("quota_reset_day", settings.quota.resetDayOfMonth.coerceIn(1, 28))
      .putBoolean("master_enabled", settings.policy.masterEnabled)
      .putBoolean("global_enabled", settings.policy.globalEnabled)
      .putInt("global_limit_kbps", settings.policy.globalLimitKbps)
      .putBoolean("hotspot_enabled", settings.policy.hotspotEnabled)
      .putInt("hotspot_limit_kbps", settings.policy.hotspotLimitKbps)
      .putBoolean("usb_enabled", settings.policy.usbEnabled)
      .putInt("usb_limit_kbps", settings.policy.usbLimitKbps)
      .putBoolean("ttl_bypass", settings.policy.ttlBypassEnabled)
      .putBoolean("disable_bpf_offload", settings.policy.disableBpfOffload)
      .putBoolean("vpn_share_enabled", settings.policy.vpnShareEnabled)
      .putBoolean("vpn_share_kill_switch", settings.policy.vpnShareKillSwitch)
      .putBoolean("web_enabled", settings.webUi.enabled)
      .putInt("web_port", settings.webUi.port.coerceIn(1024, 65535))
      .putString("web_pin", settings.webUi.pin.ifBlank { "4829" })
      .putBoolean("web_require_pin", settings.webUi.requirePin)
      .apply()
  }
}
