package io.github.kitoha.ilgaemi.shared.auth

import io.github.kitoha.ilgaemi.shared.config.IlgaemiProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

class HookTokenTest {

    @TempDir
    lateinit var home: Path

    private fun properties() = IlgaemiProperties(home = home, db = home.resolve("db"), userHome = home)

    @Test
    fun `daemons starting together without a token file all end up with the same token`() {
        val daemons = 16
        val ready = CountDownLatch(daemons)
        val go = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(daemons)
        try {
            val tokens = (1..daemons).map {
                pool.submit<String> {
                    ready.countDown()
                    go.await()
                    HookToken(properties()).value()
                }
            }
            ready.await()
            go.countDown()

            val values = tokens.map { it.get() }

            assertThat(values.toSet()).hasSize(1)
            assertThat(Files.readString(home.resolve("hook-token")).trim()).isEqualTo(values.first())
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun `an existing token file is reused and no temporary file is left behind`() {
        val first = HookToken(properties()).value()

        val second = HookToken(properties()).value()

        assertThat(second).isEqualTo(first)
        assertThat(Files.list(home).use { stream -> stream.map { it.fileName.toString() }.toList() }).containsExactly("hook-token")
    }

    @Test
    fun `the director token lives in its own file and differs from the hook token`() {
        val hook = HookToken(properties()).value()

        val director = DirectorToken(properties()).value()

        assertThat(director).isNotEqualTo(hook)
        assertThat(Files.readString(home.resolve("director-token")).trim()).isEqualTo(director)
        assertThat(DirectorToken(properties()).matches("Bearer $hook")).isFalse()
        assertThat(DirectorToken(properties()).matches("Bearer $director")).isTrue()
    }
}
