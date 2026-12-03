package io.github.kitoha.ilgaemi.shared.db

import org.assertj.core.api.Assertions.assertThat
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.sql.Connection
import java.sql.DriverManager

class SessionRoleMigrationTest {

    @TempDir
    lateinit var dir: Path

    private val url: String
        get() = "jdbc:sqlite:${dir.resolve("migration.db")}"

    @Test
    fun `sessions gain a nullable role and existing sessions keep their data with no role`() {
        flyway().target("3").load().migrate()
        connect().use { connection ->
            connection.execute("insert into projects (id, root_path, vault_path) values ('a', '/a', '/a/vault')")
            connection.execute(
                "insert into sessions (id, project_id, task_id, cwd, branch, state, started_at, last_event_at) " +
                    "values ('s1', 'a', 'T10', '/a', 'ilgaemi/T10', 'active', 1, 2)",
            )
        }

        val result = flyway().target("4").load().migrate()

        assertThat(result.targetSchemaVersion).isEqualTo("4")
        connect().use { connection ->
            assertThat(connection.single("select task_id || ':' || branch || ':' || last_event_at from sessions"))
                .isEqualTo("T10:ilgaemi/T10:2")
            assertThat(connection.single("select coalesce(role, 'none') from sessions")).isEqualTo("none")
            assertThat(connection.single("select \"notnull\" from pragma_table_info('sessions') where name = 'role'"))
                .isEqualTo("0")
        }
    }

    private fun flyway() = Flyway.configure()
        .dataSource(url, null, null)
        .locations("classpath:db/migration")

    private fun connect(): Connection = DriverManager.getConnection(url)

    private fun Connection.execute(sql: String) {
        createStatement().use { it.execute(sql) }
    }

    private fun Connection.single(sql: String): String = createStatement().use { statement ->
        statement.executeQuery(sql).use { rows ->
            check(rows.next()) { "no row for $sql" }
            rows.getString(1)
        }
    }
}
