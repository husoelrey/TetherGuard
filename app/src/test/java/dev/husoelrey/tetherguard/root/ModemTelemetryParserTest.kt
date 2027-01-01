package dev.husoelrey.tetherguard.root

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ModemTelemetryParserTest {

  @Test
  fun parsesLteSignalBatteryMemoryAndUptime() {
    val sample = """
      ===BAT===
        AC powered: false
        USB powered: true
        Wireless powered: false
        Max charging voltage: 5000000
        status: 2
        level: 84
        voltage: 4210
        temperature: 345
      ===MEM===
      MemTotal:        3827628 kB
      MemFree:          112000 kB
      MemAvailable:    1950000 kB
      ===UP===
      7985.42 29100.11
      ===PROP===
      op=CarrierLTE
      sim=LOADED
      ===TEL===
          mServiceState={mVoiceRegState=0(IN_SERVICE), mDataRegState=0(IN_SERVICE), mOperatorAlphaLong=CarrierLTE, getRilVoiceRadioTechnology=14(LTE), getRilDataRadioTechnology=14(LTE), cellIdentity=CellIdentityLte:{ mBands=[3, 7] }}
          mSignalStrength=SignalStrength:{mLte=CellSignalStrengthLte: rssi=-61 rsrp=-91 rsrq=-9 rssnr=160 cqi=12 level=4,mNr=CellSignalStrengthNr:{ ssRsrp = 2147483647 }}
    """.trimIndent()

    val tel = ModemTelemetryProbe.parseProbeOutput(sample, tailscaleIp = "100.64.10.20", hotspotActive = true)
    assertEquals(84, tel.batteryLevel)
    assertEquals(34.5, tel.batteryTempC, 0.01)
    assertEquals(4210, tel.batteryVoltageMv)
    assertEquals("USB", tel.chargingSource)
    assertEquals("CarrierLTE", tel.operatorName)
    assertEquals("LTE", tel.networkType)
    assertEquals("B3+B7", tel.lteBand)
    assertEquals(-91, tel.rsrpDbm)
    assertEquals(-9, tel.rsrqDb)
    assertEquals(16, tel.sinrDb)
    assertEquals(4, tel.signalBars)
    assertEquals(7985L, tel.uptimeSeconds)
    assertEquals("100.64.10.20", tel.tailscaleIp)
    assertEquals(true, tel.hotspotActive)
  }

  @Test
  fun handlesAbsentSimCleanly() {
    val sample = """
      ===BAT===
        AC powered: false
        USB powered: false
        status: 3
        level: 72
        voltage: 3980
        temperature: 280
      ===MEM===
      MemTotal:        3827628 kB
      MemAvailable:    2048000 kB
      ===UP===
      360.0 1000.0
      ===PROP===
      op=
      sim=ABSENT
      ===TEL===
          mServiceState={mVoiceRegState=1(OUT_OF_SERVICE), mDataRegState=1(OUT_OF_SERVICE), mOperatorAlphaLong=null, getRilDataRadioTechnology=0(Unknown)}
          mSignalStrength=SignalStrength:{mLte=CellSignalStrengthLte: rsrp=2147483647 rsrq=2147483647 rssnr=2147483647 level=0}
    """.trimIndent()

    val tel = ModemTelemetryProbe.parseProbeOutput(sample)
    assertEquals(72, tel.batteryLevel)
    assertEquals("Battery", tel.chargingSource)
    assertEquals("No SIM", tel.networkType)
    assertNull(tel.rsrpDbm)
    assertNull(tel.sinrDb)
    assertEquals(0, tel.signalBars)
  }
}
