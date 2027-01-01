package dev.husoelrey.tetherguard

import dev.husoelrey.tetherguard.web.LocalWebServer
import java.net.InetAddress
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalWebServerSecurityTest {

  @Test
  fun allowsLocalLanAndTailscaleAddressesOnly() {
    assertTrue(LocalWebServer.isAllowedClientAddress(InetAddress.getByName("127.0.0.1")))
    assertTrue(LocalWebServer.isAllowedClientAddress(InetAddress.getByName("192.168.43.12")))
    assertTrue(LocalWebServer.isAllowedClientAddress(InetAddress.getByName("10.0.0.5")))
    assertTrue(LocalWebServer.isAllowedClientAddress(InetAddress.getByName("100.77.201.50")))
    assertTrue(LocalWebServer.isAllowedClientAddress(InetAddress.getByName("100.127.255.1")))
    assertFalse(LocalWebServer.isAllowedClientAddress(InetAddress.getByName("8.8.8.8")))
    assertFalse(LocalWebServer.isAllowedClientAddress(InetAddress.getByName("1.1.1.1")))
    assertFalse(LocalWebServer.isAllowedClientAddress(InetAddress.getByName("100.63.0.1")))
    assertFalse(LocalWebServer.isAllowedClientAddress(InetAddress.getByName("100.128.0.1")))
  }

  @Test
  fun constantTimePinComparisonWorks() {
    assertTrue(LocalWebServer.constantTimeEquals("4829", "4829"))
    assertFalse(LocalWebServer.constantTimeEquals("4829", "4820"))
    assertFalse(LocalWebServer.constantTimeEquals("4829", "482"))
  }
}
