package io.github.kitoha.ilgaemi.report.internal

import io.github.kitoha.ilgaemi.report.DailySummaries
import io.github.kitoha.ilgaemi.report.DailySummary
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RestController

@RestController
class DailySummaryController(private val summaries: DailySummaries) {

    @PostMapping("/api/projects/{id}/daily-summary")
    fun dailySummary(@PathVariable id: String): DailySummary = summaries.write(id)
}
