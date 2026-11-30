package io.github.kitoha.ilgaemi.ingest

import io.github.kitoha.ilgaemi.ingest.internal.HookEvents
import io.github.kitoha.ilgaemi.ingest.internal.HookIngestService
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.Timer
import jakarta.servlet.http.HttpServletRequest
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.util.unit.DataSize
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.ObjectMapper

@RestController
class HookController(
    private val hookIngestService: HookIngestService,
    private val objectMapper: ObjectMapper,
    private val meterRegistry: MeterRegistry,
    @Value("\${ilgaemi.hook.max-body-size:4MB}") maxBodySize: DataSize,
) {

    private val maxBodyBytes: Int = Math.toIntExact(maxBodySize.toBytes())

    @PostMapping("/hooks/{event}")
    fun receive(
        @PathVariable event: String,
        @RequestHeader(HttpHeaders.AUTHORIZATION, required = false) authorization: String?,
        @RequestHeader(TASK_HEADER, required = false) requestedTask: String?,
        request: HttpServletRequest,
    ): ResponseEntity<String> {
        val latency = Timer.start(meterRegistry)
        val decision = try {
            val body = readBody(request)
            if (body == null) {
                log.warn("hook {} ignored: body is larger than {} bytes", HookEvents.metricTag(event), maxBodyBytes)
                HookIngestService.NO_DECISION
            } else {
                hookIngestService.handle(event, authorization, requestedTask, body)
            }
        } catch (failure: Exception) {
            log.error("hook {} failed; answering with no decision", HookEvents.metricTag(event), failure)
            HookIngestService.NO_DECISION
        } finally {
            latency.stop(meterRegistry.timer(LATENCY_METRIC, "event", HookEvents.metricTag(event)))
        }
        return ResponseEntity.ok()
            .contentType(MediaType.APPLICATION_JSON)
            .body(objectMapper.writeValueAsString(decision))
    }

    private fun readBody(request: HttpServletRequest): String? {
        if (request.contentLengthLong > maxBodyBytes) return null
        val bytes = request.inputStream.readNBytes(maxBodyBytes + 1)
        if (bytes.size > maxBodyBytes) return null
        return String(bytes, Charsets.UTF_8)
    }

    private companion object {
        const val LATENCY_METRIC = "ilgaemi.hook.latency"
        const val TASK_HEADER = "X-Ilgaemi-Task"
        val log = LoggerFactory.getLogger(HookController::class.java)
    }
}
