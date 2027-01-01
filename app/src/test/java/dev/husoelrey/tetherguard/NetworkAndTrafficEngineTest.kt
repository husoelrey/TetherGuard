package dev.husoelrey.tetherguard

import dev.husoelrey.tetherguard.model.ConnectionType
import dev.husoelrey.tetherguard.model.DeviceCategory
import dev.husoelrey.tetherguard.model.SpeedFormat
import dev.husoelrey.tetherguard.model.SpeedUnit
import dev.husoelrey.tetherguard.model.TrackedDevice
import dev.husoelrey.tetherguard.root.NetworkDiscovery
import dev.husoelrey.tetherguard.root.TrafficControlEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkAndTrafficEngineTest {

  @Test
  fun parseInterfacesDetectsMobileHotspotUsbTailscaleAndIfb() {
    val sample = """
      lo               UNKNOWN        127.0.0.1/8 ::1/128
      ccmni0           UP             10.22.45.19/32
      ifb0             DOWN
      ifb1             DOWN
      wlan0            UP             192.168.1.110/24
      tun1             UNKNOWN        100.64.10.20/32 fd7a:115c:a1e0::1/128
      ap0              UP             192.168.43.1/24
      rndis0           UP             192.168.42.129/24
    """.trimIndent()

    val snap = NetworkDiscovery.parseInterfaces(sample, "default via 10.22.45.1 dev ccmni0")
    assertEquals(listOf("ccmni0"), snap.mobileIfaces)
    assertEquals(listOf("ap0"), snap.hotspotIfaces)
    assertEquals(listOf("rndis0"), snap.usbIfaces)
    assertEquals("100.64.10.20", snap.tailscaleIp)
    assertEquals("192.168.43.1", snap.hotspotIp)
    assertTrue(snap.ifb0Present)
    assertTrue(snap.ifb1Present)
  }

  @Test
  fun parseNeighborsCategorizesClientsAndDetectsRandomizedMac() {
    val neigh = """
      192.168.43.12 dev ap0 lladdr 1c:77:f6:aa:bb:cc REACHABLE
      192.168.43.25 dev ap0 lladdr 48:51:b7:11:22:33 STALE
      192.168.43.44 dev ap0 lladdr 6e:a0:25:60:00:a5 REACHABLE
      192.168.42.10 dev rndis0 lladdr 00:e0:4c:de:ad:be REACHABLE
      192.168.1.1 dev wlan0 lladdr 9c:a2:f4:be:08:8b REACHABLE
    """.trimIndent()
    val leases = """
      1739869999 48:51:b7:11:22:33 192.168.43.25 DESKTOP-LAB *
      1739869999 6e:a0:25:60:00:a5 192.168.43.44 MatePad-DBR-W09 *
    """.trimIndent()

    val hostnames = NetworkDiscovery.parseDhcpHostnames(leases)
    val clients = NetworkDiscovery.parseNeighbors(
      ipNeighOutput = neigh,
      hotspotIfaces = setOf("ap0"),
      usbIfaces = setOf("rndis0"),
      hostnames = hostnames
    )

    assertEquals(4, clients.size)
    val realme = clients.first { it.mac == "1c:77:f6:aa:bb:cc" }
    assertEquals(DeviceCategory.PHONE, realme.guessedCategory)
    assertFalse(realme.isRandomizedMac)

    val pc = clients.first { it.mac == "48:51:b7:11:22:33" }
    assertEquals(DeviceCategory.PC, pc.guessedCategory)
    assertEquals("DESKTOP-LAB", pc.hostname)

    val tablet = clients.first { it.mac == "6e:a0:25:60:00:a5" }
    assertEquals(DeviceCategory.TABLET, tablet.guessedCategory)
    assertTrue(tablet.isRandomizedMac)

    val usbPc = clients.first { it.mac == "00:e0:4c:de:ad:be" }
    assertEquals(ConnectionType.USB_TETHER, usbPc.connectionType)
    assertEquals(DeviceCategory.PC, usbPc.guessedCategory)
  }

  @Test
  fun parseAccountingCountersAggregatesIpv4AndIpv6() {
    val iptablesOut = """
      Chain TG_ACCT_FWD (1 references)
       pkts      bytes target     prot opt in     out     source               destination
       1200  1500000            all  --  *      ap0     0.0.0.0/0            192.168.43.12        /* tg_dl_1c:77:f6:aa:bb:cc */
        400   250000            all  --  ap0    *       192.168.43.12        0.0.0.0/0            /* tg_ul_1c:77:f6:aa:bb:cc */
        100   500000            all  --  *      ap0     ::/0                 2001:db8::12         /* tg_dl_1c:77:f6:aa:bb:cc */
    """.trimIndent()

    val parsed = TrafficControlEngine.parseAccountingCounters(iptablesOut)
    val c = parsed["1c:77:f6:aa:bb:cc"]!!
    assertEquals(2_000_000L, c.rxBytes)
    assertEquals(250_000L, c.txBytes)
  }

  @Test
  fun buildTetherShapingScriptGeneratesHtbAndPerClientFilter() {
    val laptop = TrackedDevice(
      mac = "48:51:b7:11:22:33",
      ipAddress = "192.168.43.25",
      iface = "ap0",
      isOnline = true,
      customLimitKbps = 1250 // 10 Mbps
    )
    val script = TrafficControlEngine.buildTetherShapingScript(
      iface = "ap0",
      sharedLimitEnabled = true,
      sharedLimitKbps = 2500, // 20 Mbps
      clientsOnIface = listOf(laptop)
    )
    assertTrue(script.contains("tc qdisc add dev ap0 root handle 1: htb default 99"))
    assertTrue(script.contains("classid 1:99 htb rate 20000kbit ceil 20000kbit"))
    assertTrue(script.contains("classid 1:10 htb rate 10000kbit ceil 10000kbit"))
    assertTrue(script.contains("match ip dst 192.168.43.25/32 flowid 1:10"))
  }

  @Test
  fun speedFormatConversionsAreConsistent() {
    assertEquals(2500, SpeedFormat.mbpsToKbps(20.0))
    assertEquals("20 Mbps", SpeedFormat.formatLimit(2500, SpeedUnit.MBPS))
    assertEquals("2500 KB/s", SpeedFormat.formatLimit(2500, SpeedUnit.KBPS))
    assertEquals("Unlimited", SpeedFormat.formatLimit(0, SpeedUnit.MBPS))
  }

  @Test
  fun speedPolicyClampsSubCapsAndComputesEffectiveSpeed() {
    val initial = dev.husoelrey.tetherguard.model.SpeedPolicy(
      masterEnabled = true,
      globalEnabled = true,
      globalLimitKbps = 2500,
      hotspotEnabled = true,
      hotspotLimitKbps = 2500,
      usbEnabled = false,
      usbLimitKbps = 2500
    )
    // Lowering Total Cap to 10 Mbps (1250 KB/s) clamps active hotspot cap to 1250 too
    val lowered = initial.withGlobalLimit(1250)
    assertEquals(1250, lowered.globalLimitKbps)
    assertEquals(1250, lowered.hotspotLimitKbps)
    assertEquals(1250, lowered.effectiveHotspotKbps())
    assertEquals(1250, lowered.effectiveUsbKbps()) // USB off -> inherits Global 1250

    // If user manually raises hotspot above global, effective still reports min(global, hotspot)
    val higherHotspot = lowered.copy(hotspotLimitKbps = 5000)
    assertEquals(1250, higherHotspot.effectiveHotspotKbps())

    // Turning Global off frees hotspot to its own 5000 and USB to unlimited (0)
    val noGlobal = higherHotspot.copy(globalEnabled = false)
    assertEquals(5000, noGlobal.effectiveHotspotKbps())
    assertEquals(0, noGlobal.effectiveUsbKbps())
  }

  @Test
  fun parseInterfacesDistinguishesTailscaleDaemonFromInternetVpn() {
    val sample = """
      lo               UNKNOWN        127.0.0.1/8 ::1/128
      ccmni0           UP             10.22.45.19/32
      tailscale0       UNKNOWN        100.77.201.50/32 fd7a:115c:a1e0::430:c933/128
      tun0             UNKNOWN        10.2.0.2/32
      ap0              UP             192.168.43.1/24
    """.trimIndent()
    val allDefaults = """
      default dev tun0 table tun0 scope link
      default via 10.22.45.1 dev ccmni0 table ccmni0
    """.trimIndent()

    val snap = NetworkDiscovery.parseInterfaces(sample, "default via 10.22.45.1 dev ccmni0", allDefaults)
    assertEquals("100.77.201.50", snap.tailscaleIp)
    assertEquals("tun0", snap.activeVpnIface)
    assertFalse(snap.activeVpnHasIpv6)

    // Without tun0 and with management-only tailscale0 (no default route), activeVpnIface stays null
    val mgmtOnly = """
      ccmni0           UP             10.22.45.19/32
      tailscale0       UNKNOWN        100.77.201.50/32 fd7a:115c:a1e0::430:c933/128
      ap0              UP             192.168.43.1/24
    """.trimIndent()
    val snapMgmt = NetworkDiscovery.parseInterfaces(mgmtOnly, "default via 10.22.45.1 dev ccmni0", "default via 10.22.45.1 dev ccmni0")
    assertEquals("100.77.201.50", snapMgmt.tailscaleIp)
    assertEquals(null, snapMgmt.activeVpnIface)

    // If tailscale0 acts as an Exit Node (has default route), it is selectable as activeVpnIface
    val snapExit = NetworkDiscovery.parseInterfaces(mgmtOnly, "", "default dev tailscale0 table 52")
    assertEquals("tailscale0", snapExit.activeVpnIface)
  }

  @Test
  fun buildVpnShareScriptGeneratesPolicyRoutingNatMssAndKillSwitch() {
    val activeScript = TrafficControlEngine.buildVpnShareScript(
      vpnShareEnabled = true,
      vpnShareKillSwitch = true,
      vpnIface = "tun0",
      vpnHasIpv6 = false,
      tetherIfaces = listOf("ap0", "rndis0")
    )
    assertTrue(activeScript.contains("ip route replace default dev tun0 table 66"))
    assertTrue(activeScript.contains("ip rule add pref 6590 iif ap0 lookup local_network"))
    assertTrue(activeScript.contains("ip rule add pref 6600 iif ap0 lookup 66"))
    assertTrue(activeScript.contains("ip rule add pref 6600 iif rndis0 lookup 66"))
    assertTrue(activeScript.contains("iptables -A TG_VPN_FWD -i ap0 -o tun0 -j ACCEPT"))
    assertTrue(activeScript.contains("iptables -t nat -A TG_VPN_NAT -o tun0 -j MASQUERADE"))
    assertTrue(activeScript.contains("TCPMSS --clamp-mss-to-pmtu"))
    assertTrue(activeScript.contains("ip6tables -A TG_VPN_FWD -i ap0 -j DROP"))

    val killSwitchScript = TrafficControlEngine.buildVpnShareScript(
      vpnShareEnabled = true,
      vpnShareKillSwitch = true,
      vpnIface = null,
      vpnHasIpv6 = false,
      tetherIfaces = listOf("ap0")
    )
    assertTrue(killSwitchScript.contains("iptables -A TG_VPN_FWD -i ap0 -j DROP"))
    assertFalse(killSwitchScript.contains("MASQUERADE"))

    val disabledScript = TrafficControlEngine.buildVpnShareScript(
      vpnShareEnabled = false,
      vpnShareKillSwitch = true,
      vpnIface = "tun0",
      vpnHasIpv6 = false,
      tetherIfaces = listOf("ap0")
    )
    assertTrue(disabledScript.contains("ip route flush table 66"))
    assertFalse(disabledScript.contains("MASQUERADE"))
    assertFalse(disabledScript.contains("lookup 66"))
  }
}
