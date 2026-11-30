package io.github.kitoha.ilgaemi.shared.config

import org.springframework.boot.context.properties.ConfigurationProperties
import java.nio.file.Path

@ConfigurationProperties("ilgaemi")
data class IlgaemiProperties(
    val schema: Int = 1,
    val port: Int = 7420,
    val home: Path,
    val db: Path,
    val env: Map<String, String> = emptyMap(),
    val projects: List<Project> = emptyList(),
) {
    val portFile: Path
        get() = home.resolve("port")

    data class Project(
        val name: String,
        val root: String,
        val vault: String,
        val verify: Verify = Verify(),
    ) {
        val rootPath: Path
            get() = HomePaths.expand(root)

        val vaultPath: Path
            get() = HomePaths.expand(vault)
    }

    data class Verify(
        val fast: List<String> = emptyList(),
        val full: List<String> = emptyList(),
    )
}
