package io.github.kitoha.ilgaemi.shared.config

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.util.concurrent.atomic.AtomicLong

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@RecordApplicationEvents
class ConfigReloaderTest {

    @Autowired
    lateinit var reloader: ConfigReloader

    @Autowired
    lateinit var activeConfig: ActiveConfig

    @Autowired
    lateinit var projectTableSync: ProjectTableSync

    @Autowired
    lateinit var jdbcClient: JdbcClient

    @Autowired
    lateinit var events: ApplicationEvents

    @BeforeEach
    fun resetConfig() {
        jdbcClient.sql("delete from sessions").update()
        jdbcClient.sql("delete from role_characters").update()
        jdbcClient.sql("delete from projects").update()
        writeConfig(projects = listOf("alpha" to rootA))
        reloader.checkNow()
        projectTableSync.sync(activeConfig.projects())
        events.clear()
    }

    private fun writeConfig(
        projects: List<Pair<String, Path>>,
        port: Int = 7420,
        db: String? = null,
        notificationsEnabled: Boolean? = null,
    ) {
        val lines = buildList {
            add("ilgaemi:")
            add("  schema: 1")
            add("  port: $port")
            db?.let { add("  db: $it") }
            notificationsEnabled?.let {
                add("  notifications:")
                add("    enabled: $it")
            }
            add("  env:")
            add("    PATH: /usr/bin")
            add("  projects:")
            projects.forEach { (name, root) ->
                add("    - name: $name")
                add("      root: $root")
                add("      vault: $root/vault")
            }
        }
        write(lines.joinToString("\n") + "\n")
    }

    private fun write(content: String) {
        Files.writeString(configFile, content)
        Files.setLastModifiedTime(configFile, FileTime.fromMillis(clock.incrementAndGet()))
    }

    private fun setupUpdates() = events.stream(SetupUpdated::class.java).count()

    private fun projectRows(): List<String?> =
        jdbcClient.sql("select id || '@' || root_path from projects order by id").query(String::class.java).list()

    private fun projectIds(): List<String?> = jdbcClient.sql("select id from projects order by id").query(String::class.java).list()

    @Test
    fun `notifications are turned off and back on by the file without a restart`() {
        writeConfig(projects = listOf("alpha" to rootA), notificationsEnabled = false)
        reloader.checkNow()
        assertThat(activeConfig.notificationsEnabled()).isFalse()

        writeConfig(projects = listOf("alpha" to rootA))
        reloader.checkNow()
        assertThat(activeConfig.notificationsEnabled()).isTrue()
    }

    @Test
    fun `a project added to the file is registered without a restart`() {
        writeConfig(projects = listOf("alpha" to rootA, "beta" to rootB))

        reloader.checkNow()

        assertThat(activeConfig.projects().map { it.name }).containsExactly("alpha", "beta")
        assertThat(activeConfig.snapshot().error).isNull()
        assertThat(projectIds()).containsExactly("alpha", "beta")
        assertThat(setupUpdates()).isEqualTo(1)
    }

    @Test
    fun `changed verify commands and env are picked up`() {
        write(
            """
            ilgaemi:
              env:
                PATH: /opt/bin
              projects:
                - name: alpha
                  root: $rootA
                  vault: $rootA/vault
                  verify:
                    fast: ["./gradlew", "test"]
            """.trimIndent(),
        )

        reloader.checkNow()

        assertThat(activeConfig.env()).containsEntry("PATH", "/opt/bin")
        assertThat(activeConfig.projects().single().verify.fast).containsExactly("./gradlew", "test")
    }

    @Test
    fun `a broken file keeps the previous settings and reports the error`() {
        write("ilgaemi:\n  projects: [unclosed")

        reloader.checkNow()

        assertThat(activeConfig.projects().map { it.name }).containsExactly("alpha")
        assertThat(activeConfig.snapshot().error).isNotBlank()
        assertThat(setupUpdates()).isEqualTo(1)

        writeConfig(projects = listOf("alpha" to rootA, "beta" to rootB))
        reloader.checkNow()

        assertThat(activeConfig.snapshot().error).isNull()
        assertThat(activeConfig.projects().map { it.name }).containsExactly("alpha", "beta")
    }

    @Test
    fun `a project without a root is rejected as a whole and the old settings stay`() {
        write("ilgaemi:\n  projects:\n    - name: broken\n")

        reloader.checkNow()

        assertThat(activeConfig.projects().map { it.name }).containsExactly("alpha")
        assertThat(activeConfig.snapshot().error).isNotBlank()
        assertThat(projectIds()).containsExactly("alpha")
    }

    @Test
    fun `duplicate project names are rejected`() {
        writeConfig(projects = listOf("alpha" to rootA, "alpha" to rootB))

        reloader.checkNow()

        assertThat(activeConfig.snapshot().error).contains("unique")
        assertThat(activeConfig.projects().map { it.name }).containsExactly("alpha")
    }

    @Test
    fun `renaming a project keeps its sessions and history`() {
        jdbcClient.sql(
            "insert into sessions (id, project_id, cwd, state, started_at, last_event_at) values ('s1', 'alpha', '/x', 'active', 1, 1)",
        ).update()
        jdbcClient.sql("insert into role_characters (project_id, role, character, reviewed_at) values ('alpha', '백엔드', 'shiba', 1)").update()

        writeConfig(projects = listOf("gamma" to rootA))
        reloader.checkNow()

        assertThat(projectIds()).containsExactly("gamma")
        assertThat(jdbcClient.sql("select project_id from role_characters where role = '백엔드'").query(String::class.java).single())
            .isEqualTo("gamma")
        assertThat(jdbcClient.sql("select project_id from sessions where id = 's1'").query(String::class.java).single())
            .isEqualTo("gamma")
        assertThat(activeConfig.projects().map { it.name }).containsExactly("gamma")
        assertThat(activeConfig.snapshot().error).isNull()
    }

    @Test
    fun `a project taking over another projects root fails as a whole and leaves the old settings and rows`() {
        writeConfig(projects = listOf("alpha" to rootA, "beta" to rootB))
        reloader.checkNow()
        events.clear()

        writeConfig(projects = listOf("gamma" to rootA, "alpha" to rootB))
        reloader.checkNow()

        assertThat(activeConfig.snapshot().error).contains("다른 프로젝트가 이미 쓰는 루트예요").doesNotContain("SQLITE")
        assertThat(activeConfig.projects().map { it.name to it.root }).containsExactly("alpha" to rootA, "beta" to rootB)
        assertThat(projectRows()).containsExactly("alpha@$rootA", "beta@$rootB")
        assertThat(setupUpdates()).isEqualTo(1)
    }

    @Test
    fun `swapping the roots of two projects fails the same way instead of half applying`() {
        writeConfig(projects = listOf("alpha" to rootA, "beta" to rootB))
        reloader.checkNow()

        writeConfig(projects = listOf("alpha" to rootB, "beta" to rootA))
        reloader.checkNow()

        assertThat(activeConfig.snapshot().error).isNotBlank()
        assertThat(projectRows()).containsExactly("alpha@$rootA", "beta@$rootB")
        assertThat(activeConfig.projects().map { it.name to it.root }).containsExactly("alpha" to rootA, "beta" to rootB)
    }

    @Test
    fun `a failed project sync is cleared by the next good file`() {
        writeConfig(projects = listOf("alpha" to rootA, "beta" to rootB))
        reloader.checkNow()
        writeConfig(projects = listOf("alpha" to rootB, "beta" to rootA))
        reloader.checkNow()

        writeConfig(projects = listOf("alpha" to rootA, "beta" to rootB, "delta" to rootC))
        reloader.checkNow()

        assertThat(activeConfig.snapshot().error).isNull()
        assertThat(projectIds()).containsExactly("alpha", "beta", "delta")
    }

    @Test
    fun `changing port or db is reported as needing a restart and clears when reverted`() {
        writeConfig(projects = listOf("alpha" to rootA), port = 7777, db = "/tmp/other.db")

        reloader.checkNow()

        assertThat(activeConfig.snapshot().restartRequired).containsExactlyInAnyOrder("port", "db")
        assertThat(activeConfig.projects().map { it.name }).containsExactly("alpha")

        writeConfig(projects = listOf("alpha" to rootA))
        reloader.checkNow()

        assertThat(activeConfig.snapshot().restartRequired).isEmpty()
    }

    @Test
    fun `touching the file without changing its content announces nothing`() {
        Files.setLastModifiedTime(configFile, FileTime.fromMillis(clock.incrementAndGet()))

        reloader.checkNow()

        assertThat(setupUpdates()).isZero()
    }

    companion object {
        private val scratch: Path = Files.createTempDirectory("ilgaemi-config-reload").toRealPath()
        private val configFile: Path = scratch.resolve("config.yml")
        private val rootA: Path = Files.createDirectories(scratch.resolve("a"))
        private val rootB: Path = Files.createDirectories(scratch.resolve("b"))
        private val rootC: Path = Files.createDirectories(scratch.resolve("c"))
        private val clock = AtomicLong(1_700_000_000_000)

        @JvmStatic
        @DynamicPropertySource
        fun properties(registry: DynamicPropertyRegistry) {
            val home = Files.createDirectories(scratch.resolve("home"))
            Files.writeString(configFile, "ilgaemi:\n  projects: []\n")
            registry.add("ilgaemi.home") { home.toString() }
            registry.add("ilgaemi.db") { home.resolve("ilgaemi.db").toString() }
            registry.add("ilgaemi.config-file") { configFile.toString() }
            registry.add("ilgaemi.setup.watch-interval") { "1h" }
            registry.add("ilgaemi.projects[0].name") { "alpha" }
            registry.add("ilgaemi.projects[0].root") { rootA.toString() }
            registry.add("ilgaemi.projects[0].vault") { rootA.resolve("vault").toString() }
        }
    }
}
