package io.github.kitoha.ilgaemi.session

interface SessionLinker {

    fun linkFor(request: SessionLinkRequest): SessionLink
}

data class SessionLinkRequest(
    val sessionId: String,
    val projectId: String,
    val cwd: String,
    val requestedTask: String?,
    val starting: Boolean,
)

sealed interface SessionLink {

    data object Kept : SessionLink

    data class Switched(val task: LinkedTask) : SessionLink

    data class Established(val branch: String?, val task: LinkedTask?) : SessionLink
}

data class LinkedTask(val id: String, val role: String?)
