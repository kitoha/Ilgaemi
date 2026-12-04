package io.github.kitoha.ilgaemi.shared.config

import org.springframework.stereotype.Component
import java.util.concurrent.atomic.AtomicReference

@Component
class ActiveConfig(properties: IlgaemiProperties) {

    data class Snapshot(
        val projects: List<IlgaemiProperties.Project>,
        val env: Map<String, String>,
        val restartRequired: List<String>,
        val error: String?,
        val notificationsEnabled: Boolean,
    )

    private val current = AtomicReference(
        Snapshot(properties.projects, properties.env, emptyList(), null, properties.notifications.enabled),
    )

    fun snapshot(): Snapshot = current.get()

    fun projects(): List<IlgaemiProperties.Project> = current.get().projects

    fun env(): Map<String, String> = current.get().env

    fun notificationsEnabled(): Boolean = current.get().notificationsEnabled

    fun replace(
        projects: List<IlgaemiProperties.Project>,
        env: Map<String, String>,
        restartRequired: List<String>,
        notificationsEnabled: Boolean,
    ) {
        current.set(Snapshot(projects, env, restartRequired, null, notificationsEnabled))
    }

    fun keepOnly(error: String, keep: (IlgaemiProperties.Project) -> Boolean) {
        current.updateAndGet { it.copy(projects = it.projects.filter(keep), error = error) }
    }

    fun fail(error: String) {
        current.updateAndGet { it.copy(error = error) }
    }
}
