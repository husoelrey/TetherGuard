package dev.husoelrey.tetherguard.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import dev.husoelrey.tetherguard.model.ConnectionType
import dev.husoelrey.tetherguard.model.DeviceCategory
import dev.husoelrey.tetherguard.model.TrackedDevice
import dev.husoelrey.tetherguard.model.TrafficCounters
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

object BillingCycleUtil {
  private val dayFmt: DateTimeFormatter = DateTimeFormatter.ISO_LOCAL_DATE

  fun todayKey(now: LocalDate = LocalDate.now()): String = now.format(dayFmt)

  fun cycleStartDate(resetDayOfMonth: Int, now: LocalDate = LocalDate.now()): LocalDate {
    val safeDay = resetDayOfMonth.coerceIn(1, 28)
    return if (now.dayOfMonth >= safeDay) {
      now.withDayOfMonth(safeDay)
    } else {
      now.minusMonths(1).withDayOfMonth(safeDay)
    }
  }

  fun cycleStartKey(resetDayOfMonth: Int, now: LocalDate = LocalDate.now()): String =
    cycleStartDate(resetDayOfMonth, now).format(dayFmt)

  fun daysUntilReset(resetDayOfMonth: Int, now: LocalDate = LocalDate.now()): Int {
    val safeDay = resetDayOfMonth.coerceIn(1, 28)
    val nextReset = if (now.dayOfMonth < safeDay) {
      now.withDayOfMonth(safeDay)
    } else {
      now.plusMonths(1).withDayOfMonth(safeDay)
    }
    return java.time.temporal.ChronoUnit.DAYS.between(now, nextReset).toInt().coerceAtLeast(0)
  }
}

data class StoredDeviceProfile(
  val mac: String,
  val customName: String?,
  val hostname: String?,
  val vendor: String?,
  val category: DeviceCategory,
  val connectionType: ConnectionType,
  val lastIp: String?,
  val lastIpv6: String?,
  val lastIface: String?,
  val isRandomizedMac: Boolean,
  val isBlocked: Boolean,
  val customLimitKbps: Int,
  val lastSeenMs: Long
)

class UsageDatabase(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {
  companion object {
    const val DB_NAME = "tetherguard.db"
    const val DB_VERSION = 1
    const val THIS_DEVICE_KEY = "__this_device__"
  }

  override fun onCreate(db: SQLiteDatabase) {
    db.execSQL(
      """
      CREATE TABLE devices (
        mac TEXT PRIMARY KEY,
        custom_name TEXT,
        hostname TEXT,
        vendor TEXT,
        category TEXT NOT NULL,
        connection_type TEXT NOT NULL,
        last_ip TEXT,
        last_ipv6 TEXT,
        last_iface TEXT,
        is_randomized INTEGER NOT NULL DEFAULT 0,
        is_blocked INTEGER NOT NULL DEFAULT 0,
        custom_limit_kbps INTEGER NOT NULL DEFAULT 0,
        last_seen_ms INTEGER NOT NULL DEFAULT 0
      )
      """.trimIndent()
    )
    db.execSQL(
      """
      CREATE TABLE daily_usage (
        mac TEXT NOT NULL,
        day_key TEXT NOT NULL,
        rx_bytes INTEGER NOT NULL DEFAULT 0,
        tx_bytes INTEGER NOT NULL DEFAULT 0,
        PRIMARY KEY (mac, day_key)
      )
      """.trimIndent()
    )
    db.execSQL("CREATE INDEX idx_daily_usage_day ON daily_usage(day_key)")
  }

  override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

  @Synchronized
  fun getAllDeviceProfiles(): Map<String, StoredDeviceProfile> {
    val result = linkedMapOf<String, StoredDeviceProfile>()
    readableDatabase.rawQuery(
      "SELECT mac, custom_name, hostname, vendor, category, connection_type, last_ip, last_ipv6, last_iface, is_randomized, is_blocked, custom_limit_kbps, last_seen_ms FROM devices ORDER BY last_seen_ms DESC",
      null
    ).use { c ->
      while (c.moveToNext()) {
        val mac = c.getString(0).lowercase(Locale.US)
        result[mac] = StoredDeviceProfile(
          mac = mac,
          customName = c.getString(1),
          hostname = c.getString(2),
          vendor = c.getString(3),
          category = DeviceCategory.fromName(c.getString(4)),
          connectionType = ConnectionType.fromName(c.getString(5)),
          lastIp = c.getString(6),
          lastIpv6 = c.getString(7),
          lastIface = c.getString(8),
          isRandomizedMac = c.getInt(9) != 0,
          isBlocked = c.getInt(10) != 0,
          customLimitKbps = c.getInt(11),
          lastSeenMs = c.getLong(12)
        )
      }
    }
    return result
  }

  @Synchronized
  fun upsertDeviceProfile(profile: StoredDeviceProfile) {
    val cv = ContentValues().apply {
      put("mac", profile.mac.lowercase(Locale.US))
      put("custom_name", profile.customName)
      put("hostname", profile.hostname)
      put("vendor", profile.vendor)
      put("category", profile.category.name)
      put("connection_type", profile.connectionType.name)
      put("last_ip", profile.lastIp)
      put("last_ipv6", profile.lastIpv6)
      put("last_iface", profile.lastIface)
      put("is_randomized", if (profile.isRandomizedMac) 1 else 0)
      put("is_blocked", if (profile.isBlocked) 1 else 0)
      put("custom_limit_kbps", profile.customLimitKbps)
      put("last_seen_ms", profile.lastSeenMs)
    }
    writableDatabase.insertWithOnConflict("devices", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
  }

  @Synchronized
  fun addUsageDelta(mac: String, dayKey: String, rxDelta: Long, txDelta: Long) {
    if (rxDelta <= 0L && txDelta <= 0L) return
    val key = mac.lowercase(Locale.US)
    writableDatabase.execSQL(
      """
      INSERT INTO daily_usage (mac, day_key, rx_bytes, tx_bytes)
      VALUES (?, ?, ?, ?)
      ON CONFLICT(mac, day_key) DO UPDATE SET
        rx_bytes = rx_bytes + excluded.rx_bytes,
        tx_bytes = tx_bytes + excluded.tx_bytes
      """.trimIndent(),
      arrayOf<Any>(key, dayKey, rxDelta.coerceAtLeast(0L), txDelta.coerceAtLeast(0L))
    )
  }

  @Synchronized
  fun getUsageForDay(dayKey: String): Map<String, TrafficCounters> {
    val map = mutableMapOf<String, TrafficCounters>()
    readableDatabase.rawQuery(
      "SELECT mac, rx_bytes, tx_bytes FROM daily_usage WHERE day_key = ?",
      arrayOf(dayKey)
    ).use { c ->
      while (c.moveToNext()) {
        map[c.getString(0)] = TrafficCounters(c.getLong(1), c.getLong(2))
      }
    }
    return map
  }

  @Synchronized
  fun getUsageSince(startDayKey: String): Map<String, TrafficCounters> {
    val map = mutableMapOf<String, TrafficCounters>()
    readableDatabase.rawQuery(
      "SELECT mac, SUM(rx_bytes), SUM(tx_bytes) FROM daily_usage WHERE day_key >= ? GROUP BY mac",
      arrayOf(startDayKey)
    ).use { c ->
      while (c.moveToNext()) {
        map[c.getString(0)] = TrafficCounters(c.getLong(1), c.getLong(2))
      }
    }
    return map
  }

  @Synchronized
  fun getTotalUsage(): Map<String, TrafficCounters> {
    val map = mutableMapOf<String, TrafficCounters>()
    readableDatabase.rawQuery(
      "SELECT mac, SUM(rx_bytes), SUM(tx_bytes) FROM daily_usage GROUP BY mac",
      null
    ).use { c ->
      while (c.moveToNext()) {
        map[c.getString(0)] = TrafficCounters(c.getLong(1), c.getLong(2))
      }
    }
    return map
  }

  @Synchronized
  fun clearUsageHistory() {
    writableDatabase.delete("daily_usage", null, null)
  }

  @Synchronized
  fun deleteDevice(mac: String) {
    val key = mac.lowercase(Locale.US)
    writableDatabase.delete("devices", "mac = ?", arrayOf(key))
    writableDatabase.delete("daily_usage", "mac = ?", arrayOf(key))
  }
}
