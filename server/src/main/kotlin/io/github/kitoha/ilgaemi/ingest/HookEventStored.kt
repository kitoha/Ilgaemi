package io.github.kitoha.ilgaemi.ingest

data class HookEventStored(val projectId: String, val event: String, val payload: String)
