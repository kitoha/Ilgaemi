package io.github.kitoha.ilgaemi.shared.config

import io.github.kitoha.ilgaemi.IlgaemiApplication
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.boot.web.server.context.WebServerApplicationContext
import org.springframework.jdbc.core.simple.JdbcClient
import java.nio.file.Files
import java.nio.file.Path

class DaemonStartupTest {

    @TempDir
    lateinit var userHome: Path

    @Test
    fun `daemon reads optional config, migrates the configured db and writes its port`() {
        val ilgaemiHome = Files.createDirectories(userHome.resolve(".ilgaemi"))
        Files.writeString(
            ilgaemiHome.resolve("config.yml"),
            """
            ilgaemi:
              schema: 1
              port: 0
              db: ~/data/daemon.db
              env:
                PATH: /opt/homebrew/bin:/usr/bin:/bin
                JAVA_HOME: /jdk
              projects:
                - name: sample
                  root: /work/sample
                  vault: /work/sample/vault
                  verify:
                    fast: ["./gradlew", "test", "--offline", "--no-daemon"]
                    full: ["./gradlew", "build", "--no-daemon"]
            """.trimIndent(),
        )

        startDaemon().use { context ->
            val properties = context.getBean(IlgaemiProperties::class.java)
            val actualPort = (context as WebServerApplicationContext).webServer!!.port
            val migratedVersion = context.getBean("readerJdbcClient", JdbcClient::class.java)
                .sql("select max(version) from flyway_schema_history where success = 1")
                .query(String::class.java)
                .single()

            assertThat(properties.db).isEqualTo(userHome.resolve("data/daemon.db"))
            assertThat(properties.home).isEqualTo(ilgaemiHome)
            assertThat(properties.env).containsEntry("PATH", "/opt/homebrew/bin:/usr/bin:/bin")
            assertThat(properties.env).containsEntry("JAVA_HOME", "/jdk")
            assertThat(properties.projects).singleElement().satisfies({ project ->
                assertThat(project.name).isEqualTo("sample")
                assertThat(project.root).isEqualTo(Path.of("/work/sample"))
                assertThat(project.verify.fast).containsExactly("./gradlew", "test", "--offline", "--no-daemon")
            })
            assertThat(Files.exists(userHome.resolve("data/daemon.db"))).isTrue()
            assertThat(migratedVersion).isEqualTo("4")
            assertThat(actualPort).isPositive()
            assertThat(Files.readString(ilgaemiHome.resolve("port"))).isEqualTo(actualPort.toString())
        }
    }

    @Test
    fun `daemon starts with defaults under the user home when no config exists`() {
        startDaemon("--ilgaemi.port=0").use { context ->
            val properties = context.getBean(IlgaemiProperties::class.java)

            assertThat(properties.port).isZero()
            assertThat(properties.db).isEqualTo(userHome.resolve(".ilgaemi/ilgaemi.db"))
            assertThat(properties.projects).isEmpty()
            assertThat(Files.exists(properties.db)).isTrue()
            assertThat(Files.exists(userHome.resolve(".ilgaemi/port"))).isTrue()
        }
    }

    @Test
    fun `project root and vault tildes follow the user home passed to spring`() {
        val ilgaemiHome = Files.createDirectories(userHome.resolve(".ilgaemi"))
        Files.writeString(
            ilgaemiHome.resolve("config.yml"),
            """
            ilgaemi:
              port: 0
              projects:
                - name: repo
                  root: ~/repo
                  vault: ~/repo/vault
            """.trimIndent(),
        )

        startDaemon().use { context ->
            val project = context.getBean(IlgaemiProperties::class.java).projects.single()
            val storedPaths = context.getBean("readerJdbcClient", JdbcClient::class.java)
                .sql("select root_path, vault_path from projects where id = 'repo'")
                .query { rs, _ -> rs.getString("root_path") to rs.getString("vault_path") }
                .single()

            assertThat(userHome.toString()).isNotEqualTo(System.getProperty("user.home"))
            assertThat(project.root).isEqualTo(userHome.resolve("repo"))
            assertThat(project.vault).isEqualTo(userHome.resolve("repo/vault"))
            assertThat(storedPaths).isEqualTo(userHome.resolve("repo").toString() to userHome.resolve("repo/vault").toString())
        }
    }

    @Test
    fun `daemon removes its port file on a normal shutdown`() {
        val portFile = userHome.resolve(".ilgaemi/port")

        startDaemon("--ilgaemi.port=0").use {
            assertThat(Files.exists(portFile)).isTrue()
        }

        assertThat(Files.exists(portFile)).isFalse()
    }

    @Test
    fun `daemon leaves a port file that another daemon has since rewritten`() {
        val portFile = userHome.resolve(".ilgaemi/port")

        startDaemon("--ilgaemi.port=0").use {
            Files.writeString(portFile, "1")
        }

        assertThat(Files.readString(portFile)).isEqualTo("1")
    }

    private fun startDaemon(vararg extraArgs: String) =
        SpringApplicationBuilder(IlgaemiApplication::class.java)
            .run("--user.home=$userHome", *extraArgs)
}
