package io.github.kitoha.ilgaemi.ingest

import io.github.kitoha.ilgaemi.ingest.internal.HookIngestService
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.Timer
import org.slf4j.LoggerFactory
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.ObjectMapper

@RestController
class HookController(
    private val hookIngestService: HookIngestService,
    private val objectMapper: ObjectMapper,
    private val meterRegistry: MeterRegistry,
) {

    @PostMapping("/hooks/{event}")
    fun receive(
        @PathVariable event: String,
        @RequestHeader(HttpHeaders.AUTHORIZATION, required = false) authorization: String?,
        @RequestBody(required = false) body: String?,
    ): ResponseEntity<String> {
        val latency = Timer.start(meterRegistry)
        val decision = try {
            hookIngestService.handle(event, authorization, body.orEmpty())
        } catch (failure: Exception) {
            log.error("hook {} failed; answering with no decision", event, failure)
            HookIngestService.NO_DECISION
        } finally {
            latency.stop(meterRegistry.timer(LATENCY_METRIC, "event", event))
        }
        return ResponseEntity.ok()
            .contentType(MediaType.APPLICATION_JSON)
            .body(objectMapper.writeValueAsString(decision))
    }

    private companion object {
        const val LATENCY_METRIC = "ilgaemi.hook.latency"
        val log = LoggerFactory.getLogger(HookController::class.java)
    }
}
