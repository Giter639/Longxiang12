package com.focusdu.app.report

object GrowthStageCalculator {
    private val stageStarts = intArrayOf(0, 2, 5, 10, 20)

    data class Progress(
        val stageIndex: Int,
        val roundsToNext: Int?,
    )

    fun progress(rounds: Int): Progress {
        val normalized = rounds.coerceAtLeast(0)
        val index = stageStarts.indexOfLast { normalized >= it }.coerceAtLeast(0)
        val next = stageStarts.getOrNull(index + 1)
        return Progress(index, next?.minus(normalized)?.coerceAtLeast(0))
    }
}
