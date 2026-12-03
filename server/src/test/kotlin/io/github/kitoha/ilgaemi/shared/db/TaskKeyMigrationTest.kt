package io.github.kitoha.ilgaemi.shared.db

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.sql.Connection
import java.sql.DriverManager
import java.sql.SQLException

class TaskKeyMigrationTest {

    @TempDir
    lateinit var dir: Path

    private val url: String
        get() = "jdbc:sqlite:${dir.resolve("migration.db")}"

    @Test
    fun `fresh database applies V1, V3, V4 and V5 without a V2`() {
        val result = flyway().migrate()

        assertThat(result.migrationsExecuted).isEqualTo(4)
        connect().use { connection ->
            assertThat(appliedVersions(connection)).containsExactly("1", "3", "4", "5")
        }
    }

    @Test
    fun `tasks are keyed by project and id so two projects can share a task id`() {
        flyway().migrate()

        connect().use { connection ->
            connection.execute("insert into projects (id, root_path, vault_path) values ('a', '/a', '/a/vault')")
            connection.execute("insert into projects (id, root_path, vault_path) values ('b', '/b', '/b/vault')")
            connection.execute(taskInsert("a", "T01"))
            connection.execute(taskInsert("b", "T01"))

            assertThat(connection.count("select count(*) from tasks where id = 'T01'")).isEqualTo(2)
            assertThatThrownBy { connection.execute(taskInsert("a", "T01")) }
                .isInstanceOf(SQLException::class.java)
                .hasMessageContaining("UNIQUE")
            assertThat(primaryKey(connection, "tasks")).containsExactly("project_id", "id")
            assertThat(primaryKey(connection, "task_deps")).containsExactly("project_id", "task_id", "depends_on")
            assertThat(columns(connection, "task_transitions")).contains("project_id")
            assertThat(columns(connection, "verifications")).contains("project_id")
            assertThat(indexes(connection, "tasks")).contains("ix_tasks_project")
        }
    }

    @Test
    fun `existing rows keep their data and gain the project of their task`() {
        flywayConfiguration().target("1").load().migrate()
        connect().use { connection ->
            connection.execute("insert into projects (id, root_path, vault_path) values ('a', '/a', '/a/vault')")
            connection.execute("insert into projects (id, root_path, vault_path) values ('b', '/b', '/b/vault')")
            connection.execute(
                "insert into tasks (id, project_id, title, state, role, doc_path, content_hash, mtime) " +
                    "values ('T07', 'b', 'boot', '완료', '백엔드', '업무/T07.md', 'h7', 7)",
            )
            connection.execute("insert into task_deps (task_id, depends_on) values ('T07', 'T03')")
            connection.execute(
                "insert into task_transitions (id, task_id, from_state, to_state, actor, reason, at) " +
                    "values (5, 'T07', '진행 중', '리뷰 대기', 'ant', null, 100)",
            )
            connection.execute(
                "insert into verifications (id, task_id, session_id, repo_path, tree_hash, kind, command_hash, grade, started_at) " +
                    "values ('v1', 'T07', 's1', '/b', 'tree', 'fast', 'cmd', '검증됨', 1)",
            )
        }

        flyway().migrate()

        connect().use { connection ->
            assertThat(connection.single("select project_id || ':' || title || ':' || mtime from tasks"))
                .isEqualTo("b:boot:7")
            assertThat(connection.single("select project_id || ':' || task_id || ':' || depends_on from task_deps"))
                .isEqualTo("b:T07:T03")
            assertThat(connection.single("select id || ':' || project_id || ':' || to_state from task_transitions"))
                .isEqualTo("5:b:리뷰 대기")
            assertThat(connection.single("select project_id from verifications where id = 'v1'"))
                .isEqualTo("b")
        }
    }

    @Test
    fun `transitions of an uncached task fall back to the only project`() {
        flywayConfiguration().target("1").load().migrate()
        connect().use { connection ->
            connection.execute("insert into projects (id, root_path, vault_path) values ('solo', '/s', '/s/vault')")
            connection.execute(
                "insert into task_transitions (id, task_id, from_state, to_state, actor, reason, at) " +
                    "values (1, 'T09', '할 일', '진행 중', 'ant', null, 1)",
            )
        }

        flyway().migrate()

        connect().use { connection ->
            assertThat(connection.single("select project_id from task_transitions where id = 1")).isEqualTo("solo")
        }
    }

    private fun flyway(): Flyway = flywayConfiguration().load()

    private fun flywayConfiguration() = Flyway.configure()
        .dataSource(url, null, null)
        .locations("classpath:db/migration")

    private fun connect(): Connection = DriverManager.getConnection(url)

    private fun taskInsert(project: String, id: String) =
        "insert into tasks (project_id, id, title, state, role, doc_path, content_hash, mtime) " +
            "values ('$project', '$id', 't', '할 일', null, '업무/$id.md', 'h', 0)"

    private fun appliedVersions(connection: Connection): List<String> =
        connection.list("select version from flyway_schema_history where success = 1 order by installed_rank")

    private fun primaryKey(connection: Connection, table: String): List<String> =
        connection.list("select name from pragma_table_info('$table') where pk > 0 order by pk")

    private fun columns(connection: Connection, table: String): List<String> =
        connection.list("select name from pragma_table_info('$table')")

    private fun indexes(connection: Connection, table: String): List<String> =
        connection.list("select name from pragma_index_list('$table')")

    private fun Connection.execute(sql: String) {
        createStatement().use { it.execute(sql) }
    }

    private fun Connection.count(sql: String): Int = single(sql).toInt()

    private fun Connection.single(sql: String): String = list(sql).single()

    private fun Connection.list(sql: String): List<String> = createStatement().use { statement ->
        statement.executeQuery(sql).use { rows ->
            buildList { while (rows.next()) add(rows.getString(1)) }
        }
    }
}
