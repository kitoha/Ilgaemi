package io.github.kitoha.ilgaemi.shared.config

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.nio.file.Path

class HomePathsTest {

    @Test
    fun `expands a leading tilde to the user home`() {
        assertThat(HomePaths.expand("~/.ilgaemi/ilgaemi.db", "/home/ant"))
            .isEqualTo(Path.of("/home/ant/.ilgaemi/ilgaemi.db"))
        assertThat(HomePaths.expand("~", "/home/ant")).isEqualTo(Path.of("/home/ant"))
    }

    @Test
    fun `leaves other paths untouched`() {
        assertThat(HomePaths.expand("/var/ilgaemi.db", "/home/ant")).isEqualTo(Path.of("/var/ilgaemi.db"))
        assertThat(HomePaths.expand("~ant/x", "/home/ant")).isEqualTo(Path.of("~ant/x"))
    }
}
