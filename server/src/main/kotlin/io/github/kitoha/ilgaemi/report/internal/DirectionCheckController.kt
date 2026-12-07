package io.github.kitoha.ilgaemi.report.internal

import io.github.kitoha.ilgaemi.report.DirectionCheck
import io.github.kitoha.ilgaemi.report.DirectionChecks
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RestController

@RestController
class DirectionCheckController(private val checks: DirectionChecks) {

    @PostMapping("/api/projects/{id}/direction-check")
    fun directionCheck(@PathVariable id: String): DirectionCheck = checks.request(id)
}
