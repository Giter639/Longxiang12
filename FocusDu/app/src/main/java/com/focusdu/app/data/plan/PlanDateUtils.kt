package com.focusdu.app.data.plan

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

object PlanDateUtils {
    fun startOfWeek(date: LocalDate): LocalDate =
        date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

    fun weekDays(date: LocalDate): List<LocalDate> {
        val start = startOfWeek(date)
        return (0L..6L).map(start::plusDays)
    }

    fun minuteText(minuteOfDay: Int): String {
        val normalized = minuteOfDay.coerceIn(0, 23 * 60 + 59)
        return "%02d:%02d".format(normalized / 60, normalized % 60)
    }
}
