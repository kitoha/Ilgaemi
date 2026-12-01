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
            val stored = storedProjects()
            activeConfig.keepOnly(error) { project -> stored[project.name] == project.root.toString() }
        }
    }

    private fun storedProjects(): Map<String, String> =
        jdbcClient.sql("select id, root_path from projects")
            .query { rs, _ -> rs.getString("id") to rs.getString("root_path") }
            .list()
            .toMap()

    fun sync(projects: List<IlgaemiProperties.Project>): String? {
        val configuredNames = projects.map { it.name }.toSet()
        return try {
            transaction.executeWithoutResult {
                projects.forEach { project -> upsert(project, configuredNames) }
            }
            null
        } catch (conflict: ProjectConflictException) {
            conflict.message
        } catch (conflict: DataAccessException) {
            conflict.mostSpecificCause.message ?: conflict.message ?: "projects could not be saved"
        }
    }

    private fun upsert(project: IlgaemiProperties.Project, configuredNames: Set<String>) {
        renameIfOnlyNameChanged(project, configuredNames)
        rootOwner(project.root.toString())?.takeIf { it != project.name }?.let { owner ->
            throw ProjectConflictException(
                "다른 프로젝트가 이미 쓰는 루트예요: ${project.root} (프로젝트 $owner). " +
                    "프로젝트 ${project.name}이(가) 이 루트를 쓰려면 먼저 $owner 의 루트를 바꾼 뒤 저장해 주세요. " +
                    "두 프로젝트의 루트를 서로 맞바꾸려면 다른 이름을 거쳐 두 번에 나눠 저장해야 해요.",
            )
        }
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

    private fun rootOwner(root: String): String? =
        jdbcClient.sql("select id from projects where root_path = :root")
            .param("root", root)
            .query(String::class.java)
            .optional()
            .orElse(null)

    private class ProjectConflictException(message: String) : RuntimeException(message)

    private fun renameIfOnlyNameChanged(project: IlgaemiProperties.Project, configuredNames: Set<String>) {
        val sameRootOwner = rootOwner(project.root.toString())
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
        val PROJECT_OWNED_TABLES = listOf("sessions", "tasks", "task_deps", "task_transitions", "verifications", "role_characters")
        val log = LoggerFactory.getLogger(ProjectTableSync::class.java)
    }
}
