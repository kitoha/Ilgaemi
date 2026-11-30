package io.github.kitoha.ilgaemi.verify

import io.github.kitoha.ilgaemi.IlgaemiApplication
import io.github.kitoha.ilgaemi.git.Git
import io.micrometer.core.instrument.MeterRegistry
import org.assertj.core.api.Assertions.assertThat
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.jdbc.core.simple.JdbcClient
import org.sqlite.SQLiteDataSource
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant

class VerifierStartupTest {

    @TempDir
    lateinit var userHome: Path

    @Test
    fun `the daemon closes interrupted verifications at startup and serves the verifier`() {
        val database = Files.createDirectories(userHome.resolve(".ilgaemi")).resolve("ilgaemi.db")
        val dataSource = SQLiteDataSource().apply { url = "jdbc:sqlite:$database" }
        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate()
        JdbcClient.create(dataSource).sql(
            "insert into verifications (id, repo_path, tree_hash, kind, command_hash, grade, started_at) " +
                "values ('interrupted', '/repo', 'tree', 'fast', 'cmd', 'none', 1)",
        ).update()
        val repository = Files.createDirectories(userHome.resolve("repo")).toRealPath()

        SpringApplicationBuilder(IlgaemiApplication::class.java).run(
            "--user.home=$userHome",
            "--ilgaemi.port=0",
            "--ilgaemi.projects[0].name=repo",
            "--ilgaemi.projects[0].root=$repository",
            "--ilgaemi.projects[0].vault=$repository/vault",
            "--ilgaemi.projects[0].verify.fast[0]=true",
        ).use { context ->
            val reader = context.getBean("readerJdbcClient", JdbcClient::class.java)
            val interrupted = reader.sql("select grade, finished_at from verifications where id = 'interrupted'")
                .query { rs, _ -> rs.getString("grade") to rs.getLong("finished_at") }
                .single()
            context.getBean(Git::class.java).run(repository, listOf("init", "-q"))

            val verification = context.getBean(Verifier::class.java).verify(
                VerificationRequest("repo", repository, VerificationKind.FAST, Instant.now().plusSeconds(30)),
            )

            assertThat(interrupted.first).isEqualTo(Grade.INSUFFICIENT.code)
            assertThat(interrupted.second).isPositive()
            assertThat(verification.grade).isEqualTo(Grade.VERIFIED)
            val meters = context.getBean(MeterRegistry::class.java)
            assertThat(meters.get("ilgaemi.verify.duration").tag("kind", "fast").timer().count()).isEqualTo(1)
            assertThat(meters.get("ilgaemi.verify.cache").tag("result", "miss").counter().count()).isEqualTo(1.0)
        }
    }
}
