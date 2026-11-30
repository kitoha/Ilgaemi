package io.github.kitoha.ilgaemi.api

import io.github.kitoha.ilgaemi.api.internal.SetupReport
import io.github.kitoha.ilgaemi.api.internal.SetupReporter
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

@RestController
class SetupController(private val setupReporter: SetupReporter) {

    @GetMapping("/api/setup")
    fun setup(): SetupReport = setupReporter.report()
}
