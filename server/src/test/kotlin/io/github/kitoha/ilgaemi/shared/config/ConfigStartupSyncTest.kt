package io.github.kitoha.ilgaemi.shared.config

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.MethodOrderer
import org.junit.jupiter.api.Order
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestMethodOrder
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import java.nio.file.Files
import java.nio.file.Path

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@TestMethodOrder(MethodOrderer.OrderAnnotation::class)
class ConfigStartupSyncTest {

    @Autowired
    lateinit var activeConfig: ActiveConfig

    @Autowired
    lateinit var reloader: ConfigReloader

    @Autowired
    lateinit var jdbcClient: JdbcClient

    @Test
    @Order(1)
    fun `projects that cannot be registered at startup are reported as a config error and none is half saved`() {
        assertThat(activeConfig.snapshot().error).isNotBlank()
        assertThat(jdbcClient.sql("select count(*) from projects").query(Long::class.java).single()).isZero()
    }

    @Test
    @Order(2)
    fun `a config file without a port is not reported as needing a restart when the daemon runs on another port`() {
        Files.writeString(configFile, "ilgaemi:\n  projects: []\n")
        Files.setLastModifiedTime(configFile, java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis() + 5_000))

        reloader.checkNow()

        assertThat(activeConfig.snapshot().restartRequired).isEmpty()
    }

    companion object {
        private val scratch: Path = Files.createTempDirectory("ilgaemi-startup-sync").toRealPath()
        private val configFile: Path = scratch.resolve("config.yml")
        private val shared: Path = Files.createDirectories(scratch.resolve("shared"))

        @JvmStatic
        @DynamicPropertySource
        fun properties(registry: DynamicPropertyRegistry) {
            val home = Files.createDirectories(scratch.resolve("home"))
            Files.writeString(configFile, "ilgaemi:\n  port: 7555\n")
            registry.add("ilgaemi.home") { home.toString() }
            registry.add("ilgaemi.db") { home.resolve("ilgaemi.db").toString() }
            registry.add("ilgaemi.port") { "7555" }
            registry.add("ilgaemi.config-file") { configFile.toString() }
            registry.add("ilgaemi.setup.watch-interval") { "1h" }
            registry.add("ilgaemi.projects[0].name") { "one" }
            registry.add("ilgaemi.projects[0].root") { shared.toString() }
            registry.add("ilgaemi.projects[0].vault") { shared.resolve("vault").toString() }
            registry.add("ilgaemi.projects[1].name") { "two" }
            registry.add("ilgaemi.projects[1].root") { shared.toString() }
            registry.add("ilgaemi.projects[1].vault") { shared.resolve("vault").toString() }
        }
    }
}
