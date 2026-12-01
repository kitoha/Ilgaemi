package io.github.kitoha.ilgaemi.shared.db

import com.zaxxer.hikari.HikariDataSource
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.ApplicationContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager
import java.sql.SQLException
import javax.sql.DataSource

@SpringBootTest
class DatabaseSetupTest {

    @Autowired
    lateinit var context: ApplicationContext

    @Autowired
    @Qualifier("writerDataSource")
    lateinit var writerDataSource: HikariDataSource

    @Autowired
    @Qualifier("readerDataSource")
    lateinit var readerDataSource: HikariDataSource

    @Autowired
    lateinit var writerJdbcClient: JdbcClient

    @Autowired
    @Qualifier("readerJdbcClient")
    lateinit var readerJdbcClient: JdbcClient

    @Autowired
    lateinit var flyway: Flyway

    @Test
    fun `flyway applies V1, V3, V4 and V5 on startup`() {
        val appliedVersions = readerJdbcClient
            .sql("select version from flyway_schema_history where success = 1")
            .query(String::class.java)
            .list()
        val tables = readerJdbcClient
            .sql("select name from sqlite_master where type = 'table'")
            .query(String::class.java)
            .list()

        assertThat(appliedVersions).containsExactly("1", "3", "4", "5")
        assertThat(tables).contains(
            "projects", "sessions", "events", "tasks", "task_deps", "task_transitions", "verifications",
        )
    }

    @Test
    fun `flyway migrates through its own url outside the pools`() {
        val flywayDataSource = flyway.configuration.dataSource

        val flywayUrl = flywayDataSource.connection.use { it.metaData.url }

        assertThat(flywayUrl).isEqualTo("jdbc:sqlite:$dbFile")
        assertThat(flywayDataSource).isNotSameAs(writerDataSource).isNotSameAs(readerDataSource)
    }

    @Test
    fun `writer is the primary data source and jdbc client`() {
        assertThat(context.getBean(DataSource::class.java)).isSameAs(writerDataSource)
        assertThat(context.getBean(JdbcClient::class.java)).isSameAs(writerJdbcClient)
        assertThat(writerDataSource.maximumPoolSize).isEqualTo(1)
        assertThat(writerDataSource.connectionTimeout).isEqualTo(2_000L)
        assertThat(writerDataSource.leakDetectionThreshold).isPositive()
        assertThat(readerDataSource.maximumPoolSize).isEqualTo(4)
    }

    @Test
    fun `writer connection uses wal and shared pragmas`() {
        assertThat(pragma(writerJdbcClient, "journal_mode")).isEqualTo("wal")
        assertThat(pragma(writerJdbcClient, "busy_timeout")).isEqualTo("5000")
        assertThat(pragma(writerJdbcClient, "synchronous")).isEqualTo(SYNCHRONOUS_NORMAL)
        assertThat(pragma(writerJdbcClient, "foreign_keys")).isEqualTo("1")
    }

    @Test
    fun `reader connection shares busy timeout and foreign keys pragmas`() {
        assertThat(pragma(readerJdbcClient, "busy_timeout")).isEqualTo("5000")
        assertThat(pragma(readerJdbcClient, "synchronous")).isEqualTo(SYNCHRONOUS_NORMAL)
        assertThat(pragma(readerJdbcClient, "foreign_keys")).isEqualTo("1")
    }

    @Test
    fun `writer transactions take the write lock immediately`() {
        writerDataSource.connection.use { writer ->
            writer.autoCommit = false
            DriverManager.getConnection("jdbc:sqlite:$dbFile").use { other ->
                assertThatThrownBy {
                    other.createStatement().execute(
                        "insert into projects (id, root_path, vault_path) values ('blocked', '/blocked', '/blocked')",
                    )
                }.isInstanceOf(SQLException::class.java).hasMessageContaining("SQLITE_BUSY")
            }
            writer.rollback()
        }
    }

    @Test
    fun `reader rejects writes`() {
        assertThatThrownBy {
            readerJdbcClient
                .sql("insert into projects (id, root_path, vault_path) values ('r', '/r', '/r')")
                .update()
        }.hasRootCauseInstanceOf(SQLException::class.java)
            .rootCause()
            .hasMessageContaining("SQLITE_READONLY")
    }

    @Test
    fun `reader sees committed writer rows`() {
        writerJdbcClient
            .sql("insert into projects (id, root_path, vault_path) values ('visible', '/visible', '/visible-vault')")
            .update()

        val vaultPath = readerJdbcClient
            .sql("select vault_path from projects where id = 'visible'")
            .query(String::class.java)
            .single()

        assertThat(vaultPath).isEqualTo("/visible-vault")
    }

    private fun pragma(jdbcClient: JdbcClient, name: String): String =
        jdbcClient.sql("pragma $name").query(String::class.java).single()

    companion object {
        private const val SYNCHRONOUS_NORMAL = "1"
        private val dbFile: Path = Files.createTempDirectory("ilgaemi-db-test").resolve("ilgaemi.db")

        @JvmStatic
        @DynamicPropertySource
        fun databaseProperties(registry: DynamicPropertyRegistry) {
            registry.add("ilgaemi.db") { dbFile.toString() }
        }
    }
}
