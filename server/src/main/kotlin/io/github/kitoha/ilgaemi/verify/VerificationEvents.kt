package io.github.kitoha.ilgaemi.verify

data class VerificationStarted(
    val verificationId: String,
    val projectId: String,
    val taskId: String?,
    val sessionId: String?,
    val kind: VerificationKind,
)

data class VerificationFinished(
    val verification: Verification,
    val projectId: String,
    val taskId: String?,
    val sessionId: String?,
)
