package io.github.kitoha.ilgaemi.shared.config

import org.slf4j.LoggerFactory
import org.springframework.beans.factory.InitializingBean
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component

@Component
@DependsOnDatabaseInitialization
class ProjectTableSync(
    private val properties: IlgaemiProperties,
    private val jdbcClient: JdbcClient,
) : InitializingBean {

    override fun afterPropertiesSet() {
        properties.projects.forEach(::upsert)
    }

    private fun upsert(project: IlgaemiProperties.Project) {
        try {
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
        } catch (conflict: DataAccessException) {
            log.warn("project {} could not be synced from config: {}", project.name, conflict.message)
        }
    }

    private companion object {
        val log = LoggerFactory.getLogger(ProjectTableSync::class.java)
    }
}
