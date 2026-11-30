package io.github.kitoha.ilgaemi.shared.config

import org.slf4j.LoggerFactory
import org.springframework.beans.factory.InitializingBean
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate

@Component
@DependsOnDatabaseInitialization
class ProjectTableSync(
    private val activeConfig: ActiveConfig,
    private val jdbcClient: JdbcClient,
    transactionManager: PlatformTransactionManager,
) : InitializingBean {

    private val transaction = TransactionTemplate(transactionManager)

    override fun afterPropertiesSet() {
        sync(activeConfig.projects())?.let { error ->
            log.error("projects from config could not be registered: {}", error)
            activeConfig.fail(error)
        }
    }

    fun sync(projects: List<IlgaemiProperties.Project>): String? {
        val configuredNames = projects.map { it.name }.toSet()
        return try {
            transaction.executeWithoutResult {
                projects.forEach { project -> upsert(project, configuredNames) }
            }
            null
        } catch (conflict: DataAccessException) {
            conflict.mostSpecificCause.message ?: conflict.message ?: "projects could not be saved"
        }
    }

    private fun upsert(project: IlgaemiProperties.Project, configuredNames: Set<String>) {
        renameIfOnlyNameChanged(project, configuredNames)
        jdbcClient.sql(
            """
            insert into projects (id, root_path, vault_path) values (:id, :root, :vault)
            on conflict (id) do update set root_path = excluded.root_path, vault_path = excluded.vault_path
            """.trimIndent(),
        )
            .param("id", project.name)
            .param("root", project.root.toString())
            .param("vault", project.vault.toString())
            .update()
    }

    private fun renameIfOnlyNameChanged(project: IlgaemiProperties.Project, configuredNames: Set<String>) {
        val sameRootOwner = jdbcClient.sql("select id from projects where root_path = :root")
            .param("root", project.root.toString())
            .query(String::class.java)
            .optional()
            .orElse(null)
        if (sameRootOwner == null || sameRootOwner == project.name || sameRootOwner in configuredNames) return
        if (projectExists(project.name)) return
        jdbcClient.sql("pragma defer_foreign_keys = on").update()
        jdbcClient.sql("update projects set id = :new where id = :old").param("new", project.name).param("old", sameRootOwner).update()
        PROJECT_OWNED_TABLES.forEach { table ->
            jdbcClient.sql("update $table set project_id = :new where project_id = :old")
                .param("new", project.name)
                .param("old", sameRootOwner)
                .update()
        }
        log.info("project {} renamed to {}; its sessions, tasks and history moved with it", sameRootOwner, project.name)
    }

    private fun projectExists(name: String): Boolean =
        jdbcClient.sql("select count(*) from projects where id = :id").param("id", name).query(Long::class.java).single() > 0

    private companion object {
        val PROJECT_OWNED_TABLES = listOf("sessions", "tasks", "task_deps", "task_transitions", "verifications")
        val log = LoggerFactory.getLogger(ProjectTableSync::class.java)
    }
}
