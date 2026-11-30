package io.github.kitoha.ilgaemi.shared.config

import io.github.kitoha.ilgaemi.task.TaskQuery
import io.github.kitoha.ilgaemi.vault.TaskId
import io.github.kitoha.ilgaemi.vault.internal.VaultWatcher
import io.github.kitoha.ilgaemi.verify.VerificationKind
import io.github.kitoha.ilgaemi.verify.internal.VerificationCommands
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.util.concurrent.atomic.AtomicLong

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class ActiveConfigReadersTest {

    @Autowired
    lateinit var reloader: ConfigReloader

    @Autowired
    lateinit var activeConfig: ActiveConfig

    @Autowired
    lateinit var verificationCommands: VerificationCommands

    @Autowired
    lateinit var taskQuery: TaskQuery

    @Autowired
    lateinit var vaultWatcher: VaultWatcher

    @Autowired
    lateinit var jdbcClient: JdbcClient

    @BeforeEach
    fun startFromAlphaOnly() {
        writeConfig(listOf(Project("alpha", rootA)))
        reloader.checkNow()
        assertThat(activeConfig.projects().map { it.name }).containsExactly("alpha")
        jdbcClient.sql("delete from tasks").update()
        vaultWatcher.rebuild()
    }

    @Test
    fun `a project added to config yml reaches verification commands, task queries and the vault watcher`() {
        writeConfig(
            listOf(Project("alpha", rootA), Project("beta", rootB, fast = listOf("./gradlew", "test", "--offline"))),
            env = mapOf("PATH" to "/opt/reloaded/bin"),
        )

        reloader.checkNow()

        assertThat(activeConfig.snapshot().error).isNull()
        val command = verificationCommands.commandFor("beta", VerificationKind.FAST)
        assertThat(command.argv).containsExactly("./gradlew", "test", "--offline")
        assertThat(command.environment).containsEntry("PATH", "/opt/reloaded/bin")
        assertThat(taskQuery.projects().map { it.id }).containsExactly("alpha", "beta")
        assertThat(taskQuery.locate(TaskId.of("T02"), null)).isEqualTo("beta")
        assertThat(taskQuery.board("beta")?.tasks?.map { it.id }).containsExactly("T02")

        vaultWatcher.tick()

        assertThat(cachedTasks()).containsExactlyInAnyOrder("alpha/T01", "beta/T02")
    }

    @Test
    fun `renaming a project in config yml moves all three readers to the new name`() {
        assertThat(cachedTasks()).containsExactly("alpha/T01")

        writeConfig(listOf(Project("alpha-renamed", rootA, fast = listOf("make", "check"))))
        reloader.checkNow()

        assertThat(activeConfig.snapshot().error).isNull()
        assertThat(verificationCommands.commandFor("alpha-renamed", VerificationKind.FAST).argv).containsExactly("make", "check")
        assertThat(verificationCommands.commandFor("alpha", VerificationKind.FAST).argv).isEmpty()
        assertThat(taskQuery.projects().map { it.id }).containsExactly("alpha-renamed")
        assertThat(taskQuery.locate(TaskId.of("T01"), null)).isEqualTo("alpha-renamed")
        assertThat(taskQuery.board("alpha")).isNull()

        vaultWatcher.tick()

        assertThat(cachedTasks()).containsExactly("alpha-renamed/T01")
    }

    private fun cachedTasks(): List<String?> =
        jdbcClient.sql("select project_id || '/' || id from tasks").query(String::class.java).list()

    private data class Project(val name: String, val root: Path, val fast: List<String> = emptyList())

    private fun writeConfig(projects: List<Project>, env: Map<String, String> = mapOf("PATH" to "/usr/bin")) {
        val lines = buildList {
            add("ilgaemi:")
            add("  env:")
            env.forEach { (key, value) -> add("    $key: $value") }
            add("  projects:")
            projects.forEach { project ->
                add("    - name: ${project.name}")
                add("      root: ${project.root}")
                add("      vault: ${project.root.resolve("vault")}")
                if (project.fast.isNotEmpty()) {
                    add("      verify:")
                    add("        fast: [${project.fast.joinToString(", ") { "\"$it\"" }}]")
                }
            }
        }
        Files.writeString(configFile, lines.joinToString("\n") + "\n")
        Files.setLastModifiedTime(configFile, FileTime.fromMillis(clock.incrementAndGet()))
    }

    companion object {
        private val scratch: Path = Files.createTempDirectory("ilgaemi-active-config-readers").toRealPath()
        private val configFile: Path = scratch.resolve("config.yml")
        private val rootA: Path = projectWithTask("a", "T01")
        private val rootB: Path = projectWithTask("b", "T02")
        private val clock = AtomicLong(1_700_000_000_000)

        private fun projectWithTask(directory: String, id: String): Path {
            val root = Files.createDirectories(scratch.resolve(directory))
            val tasks = Files.createDirectories(root.resolve("vault/업무"))
            Files.writeString(
                tasks.resolve("$id-sample.md"),
                "---\nid: $id\nschema: 1\nstate: 할 일\nrole: 백엔드\ndeps: []\n---\n\n# $id sample\n",
            )
            return root
        }

        @JvmStatic
        @DynamicPropertySource
        fun properties(registry: DynamicPropertyRegistry) {
            val home = Files.createDirectories(scratch.resolve("home"))
            Files.writeString(configFile, "ilgaemi:\n  projects:\n    - name: alpha\n      root: $rootA\n      vault: $rootA/vault\n")
            registry.add("ilgaemi.home") { home.toString() }
            registry.add("ilgaemi.db") { home.resolve("ilgaemi.db").toString() }
            registry.add("ilgaemi.config-file") { configFile.toString() }
            registry.add("ilgaemi.setup.watch-interval") { "1h" }
            registry.add("ilgaemi.vault.watch-interval") { "0s" }
            registry.add("ilgaemi.projects[0].name") { "alpha" }
            registry.add("ilgaemi.projects[0].root") { rootA.toString() }
            registry.add("ilgaemi.projects[0].vault") { rootA.resolve("vault").toString() }
        }
    }
}
