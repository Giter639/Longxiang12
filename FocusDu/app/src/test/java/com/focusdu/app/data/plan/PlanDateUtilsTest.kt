package com.focusdu.app.data.plan

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate

class PlanDateUtilsTest {

    @Test
    fun `week starts on Monday and ends on Sunday`() {
        val days = PlanDateUtils.weekDays(LocalDate.of(2026, 12, 3))

        assertEquals(LocalDate.of(2026, 11, 30), days.first())
        assertEquals(DayOfWeek.MONDAY, days.first().dayOfWeek)
        assertEquals(LocalDate.of(2026, 12, 6), days.last())
        assertEquals(DayOfWeek.SUNDAY, days.last().dayOfWeek)
    }

    @Test
    fun `weekday dates remain in correct sequence across month boundary`() {
        val days = PlanDateUtils.weekDays(LocalDate.of(2026, 11, 30))

        assertEquals(
            listOf("11-30", "12-01", "12-02", "12-03", "12-04", "12-05", "12-06"),
            days.map { "%02d-%02d".format(it.monthValue, it.dayOfMonth) },
        )
    }

    @Test
    fun `minute of day formats as clock time`() {
        assertEquals("09:05", PlanDateUtils.minuteText(9 * 60 + 5))
        assertEquals("23:59", PlanDateUtils.minuteText(23 * 60 + 59))
    }
}
