package io.github.kitoha.ilgaemi.api.internal

import io.github.kitoha.ilgaemi.shared.config.ActiveConfig
import io.github.kitoha.ilgaemi.shared.config.ConfigReloader
import org.springframework.core.env.Environment
import org.springframework.stereotype.Component
import java.nio.file.Files

data class SetupReport(
    val daemon: Daemon,
    val config: Config,
    val projects: List<Project>,
    val hooks: Hooks,
) {
    data class Daemon(val url: String, val port: Int)

    data class Config(val path: String, val error: String?, val restartRequired: List<String>)

    data class Project(
        val name: String,
        val root: String,
        val vault: String,
        val problems: List<String>,
        val verify: Verify,
    )

    data class Verify(val fast: List<String>, val full: List<String>)

    data class Hooks(
        val settingsPath: String,
        val installed: Boolean,
        val missingEvents: List<String>,
        val error: String?,
        val bundles: List<Bundle>,
    )

    data class Bundle(
        val id: String,
        val required: Boolean,
        val chosen: Boolean,
        val installed: Boolean,
        val missingEvents: List<String>,
        val missingAgents: List<String>,
        val agentProblems: List<String>,
    )
}

@Component
class SetupReporter(
    private val activeConfig: ActiveConfig,
    private val configReloader: ConfigReloader,
    private val installer: HookSettingsInstaller,
    private val environment: Environment,
) {

    fun report(): SetupReport {
        val config = activeConfig.snapshot()
        val port = environment.getProperty("local.server.port", Int::class.java)
            ?: environment.getRequiredProperty("server.port", Int::class.java)
        val hooks = installer.inspect()
        return SetupReport(
            daemon = SetupReport.Daemon("http://127.0.0.1:$port", port),
            config = SetupReport.Config(configReloader.configFile.toString(), config.error, config.restartRequired),
            projects = config.projects.map { project ->
                SetupReport.Project(
                    name = project.name,
                    root = project.root.toString(),
                    vault = project.vault.toString(),
                    problems = buildList {
                        if (!Files.isDirectory(project.root)) add(ROOT_MISSING)
                        if (!Files.isDirectory(project.vault)) add(VAULT_MISSING)
                    },
                    verify = SetupReport.Verify(project.verify.fast, project.verify.full),
                )
            },
            hooks = SetupReport.Hooks(
                settingsPath = hooks.settingsPath.toString(),
                installed = hooks.installed,
                missingEvents = hooks.missingEvents,
                error = hooks.error,
                bundles = hooks.bundles.map { status ->
                    SetupReport.Bundle(
                        id = status.bundle.code,
                        required = status.bundle.required,
                        chosen = status.chosen,
                        installed = status.installed,
                        missingEvents = status.missingEvents,
                        missingAgents = status.missingAgents,
                        agentProblems = status.agentProblems,
                    )
                },
            ),
        )
    }

    private companion object {
        const val ROOT_MISSING = "root-missing"
        const val VAULT_MISSING = "vault-missing"
    }
}
