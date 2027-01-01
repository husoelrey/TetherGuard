package dev.husoelrey.tetherguard

import dev.husoelrey.tetherguard.data.BillingCycleUtil
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class BillingCycleTest {

  @Test
  fun cycleStartAndDaysUntilResetHandleMidMonthResetDay() {
    val nowBefore = LocalDate.of(2027, 1, 10)
    assertEquals("2026-12-15", BillingCycleUtil.cycleStartKey(15, nowBefore))
    assertEquals(5, BillingCycleUtil.daysUntilReset(15, nowBefore))

    val nowAfter = LocalDate.of(2027, 1, 20)
    assertEquals("2027-01-15", BillingCycleUtil.cycleStartKey(15, nowAfter))
    assertEquals(26, BillingCycleUtil.daysUntilReset(15, nowAfter))
  }

  @Test
  fun cycleStartOnFirstOfMonth() {
    val now = LocalDate.of(2027, 1, 1)
    assertEquals("2027-01-01", BillingCycleUtil.cycleStartKey(1, now))
    assertEquals(31, BillingCycleUtil.daysUntilReset(1, now))
  }
}
