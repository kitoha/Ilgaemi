package io.github.kitoha.ilgaemi.shared.config

import org.assertj.core.api.Assertions.assertThat
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class ConfigStartupConflictTest {

    @Autowired
    lateinit var activeConfig: ActiveConfig

    @Autowired
    lateinit var jdbcClient: JdbcClient

    @Test
    fun `a restart whose config cannot be saved keeps only the projects the database already has`() {
        val snapshot = activeConfig.snapshot()

        assertThat(snapshot.error).contains("다른 프로젝트가 이미 쓰는 루트예요").contains(rootA.toString()).contains("alpha")
        assertThat(snapshot.error).contains("다른 이름을 거쳐 두 번")
        assertThat(snapshot.error).doesNotContain("SQLITE")
        assertThat(snapshot.projects).isEmpty()
        assertThat(
            jdbcClient.sql("select id || '@' || root_path from projects order by id").query(String::class.java).list(),
        ).containsExactly("alpha@$rootA", "beta@$rootB")
    }

    companion object {
        private val scratch: Path = Files.createTempDirectory("ilgaemi-startup-conflict").toRealPath()
        private val rootA: Path = Files.createDirectories(scratch.resolve("a"))
        private val rootB: Path = Files.createDirectories(scratch.resolve("b"))

        @JvmStatic
        @DynamicPropertySource
        fun properties(registry: DynamicPropertyRegistry) {
            val home = Files.createDirectories(scratch.resolve("home"))
            val db = home.resolve("ilgaemi.db")
            val url = "jdbc:sqlite:$db"
            Flyway.configure().dataSource(url, null, null).locations("classpath:db/migration").load().migrate()
            DriverManager.getConnection(url).use { connection ->
                connection.createStatement().use { statement ->
                    statement.execute("insert into projects (id, root_path, vault_path) values ('alpha', '$rootA', '$rootA/vault')")
                    statement.execute("insert into projects (id, root_path, vault_path) values ('beta', '$rootB', '$rootB/vault')")
                }
            }
            registry.add("ilgaemi.home") { home.toString() }
            registry.add("ilgaemi.db") { db.toString() }
            registry.add("ilgaemi.config-file") { scratch.resolve("config.yml").toString() }
            registry.add("ilgaemi.setup.watch-interval") { "1h" }
            registry.add("ilgaemi.projects[0].name") { "gamma" }
            registry.add("ilgaemi.projects[0].root") { rootA.toString() }
            registry.add("ilgaemi.projects[0].vault") { rootA.resolve("vault").toString() }
            registry.add("ilgaemi.projects[1].name") { "alpha" }
            registry.add("ilgaemi.projects[1].root") { rootB.toString() }
            registry.add("ilgaemi.projects[1].vault") { rootB.resolve("vault").toString() }
        }
    }
}
