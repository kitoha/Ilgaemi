package io.github.kitoha.ilgaemi.shared.config

import org.springframework.boot.context.properties.ConfigurationProperties
import java.nio.file.Path

@ConfigurationProperties("ilgaemi")
class IlgaemiProperties(
    val schema: Int = 1,
    val port: Int = 7420,
    val home: Path,
    val db: Path,
    val env: Map<String, String> = emptyMap(),
    val allowedOrigins: List<String> = emptyList(),
    val notifications: Notifications = Notifications(),
    userHome: Path,
    projects: List<Project> = emptyList(),
) {
    val projects: List<Project> = projects.map { project -> project.expandedUnder(userHome) }

    val portFile: Path
        get() = home.resolve("port")

    data class Project(
        val name: String,
        val root: Path,
        val vault: Path,
        val verify: Verify = Verify(),
    ) {
        fun expandedUnder(userHome: Path): Project = copy(
            root = HomePaths.expand(root.toString(), userHome.toString()),
            vault = HomePaths.expand(vault.toString(), userHome.toString()),
        )
    }

    data class Notifications(
        val enabled: Boolean = true,
        val osascript: String = "/usr/bin/osascript",
    )

    data class Verify(
        val fast: List<String> = emptyList(),
        val full: List<String> = emptyList(),
    )
}
