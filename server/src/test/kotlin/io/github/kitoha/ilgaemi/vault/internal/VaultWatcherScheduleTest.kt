package io.github.kitoha.ilgaemi.vault.internal

import io.github.kitoha.ilgaemi.TaskFixtures
import org.assertj.core.api.Assertions.assertThat
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration

@SpringBootTest(properties = ["ilgaemi.vault.watch-interval=100ms"])
class VaultWatcherScheduleTest {

    @Autowired
    lateinit var jdbcClient: JdbcClient

    @Test
    fun `a running daemon picks up human edits on its own`() {
        val doc = vault.resolve("업무/T20-업무.md")
        Files.writeString(doc, TaskFixtures.task("T20", "할 일"))
        await().atMost(Duration.ofSeconds(5)).until { cachedState() == "할 일" }

        Files.writeString(doc, TaskFixtures.task("T20", "진행 중"))

        await().atMost(Duration.ofSeconds(5)).until { cachedState() == "진행 중" }
        await().atMost(Duration.ofSeconds(5)).untilAsserted {
            assertThat(
                jdbcClient.sql("select actor from task_transitions where task_id = 'T20'").query(String::class.java).list(),
            ).containsExactly("manual")
        }
    }

    private fun cachedState(): String? =
        jdbcClient.sql("select state from tasks where project_id = 'alpha' and id = 'T20'")
            .query(String::class.java).optional().orElse(null)

    companion object {
        private val base: Path = Files.createTempDirectory("ilgaemi-watch-schedule").toRealPath()
        private val vault: Path = Files.createDirectories(base.resolve("alpha/vault/업무")).parent

        @JvmStatic
        @DynamicPropertySource
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("ilgaemi.home") { base.resolve(".ilgaemi").toString() }
            registry.add("ilgaemi.db") { base.resolve("ilgaemi.db").toString() }
            registry.add("ilgaemi.projects[0].name") { "alpha" }
            registry.add("ilgaemi.projects[0].root") { vault.parent.toString() }
            registry.add("ilgaemi.projects[0].vault") { vault.toString() }
        }
    }
}
