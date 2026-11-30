package io.github.kitoha.ilgaemi.verify.internal

import io.github.kitoha.ilgaemi.shared.config.IlgaemiProperties
import io.github.kitoha.ilgaemi.verify.VerificationKind
import org.springframework.stereotype.Component

data class VerificationCommand(
    val argv: List<String>,
    val environment: Map<String, String>,
)

@Component
class VerificationCommands(private val properties: IlgaemiProperties) {

    fun commandFor(projectId: String, kind: VerificationKind): VerificationCommand {
        val project = properties.projects.firstOrNull { it.name == projectId }
        val argv = when (kind) {
            VerificationKind.FAST -> project?.verify?.fast
            VerificationKind.FULL -> project?.verify?.full
        }.orEmpty()
        return VerificationCommand(argv, properties.env)
    }
}
