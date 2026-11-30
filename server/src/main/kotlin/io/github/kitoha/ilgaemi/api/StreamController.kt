package io.github.kitoha.ilgaemi.api

import io.github.kitoha.ilgaemi.api.internal.StreamHub
import org.springframework.http.MediaType
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter

@RestController
class StreamController(private val streamHub: StreamHub) {

    @GetMapping("/api/stream", produces = [MediaType.TEXT_EVENT_STREAM_VALUE])
    fun stream(): SseEmitter = streamHub.connect()
}
