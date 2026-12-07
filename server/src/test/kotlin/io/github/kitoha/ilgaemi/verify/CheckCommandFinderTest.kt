package io.github.kitoha.ilgaemi.verify

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path

class CheckCommandFinderTest {

    private val finder = CheckCommandFinder()

    private fun fixture(name: String): Path =
        Path.of(checkNotNull(javaClass.getResource("/checks/$name")) { "missing fixture $name" }.toURI())

    private fun onlyCandidate(name: String): CheckCandidate = finder.find(fixture(name)).single()

    @Test
    fun `a gradle wrapper offers test and build without a daemon`() {
        assertThat(onlyCandidate("gradle")).isEqualTo(
            CheckCandidate("gradle", listOf("./gradlew", "test", "--no-daemon"), listOf("./gradlew", "build", "--no-daemon")),
        )
    }

    @Test
    fun `package scripts are run with the package manager of the lock file`() {
        assertThat(onlyCandidate("pnpm")).isEqualTo(
            CheckCandidate(
                "package.json",
                listOf("pnpm", "run", "test"),
                listOf("sh", "-c", "pnpm run typecheck && pnpm run test && pnpm run build"),
            ),
        )
    }

    @Test
    fun `the placeholder test script of a new npm package is not offered`() {
        assertThat(onlyCandidate("npm-placeholder"))
            .isEqualTo(CheckCandidate("package.json", emptyList(), listOf("npm", "run", "build")))
    }

    @Test
    fun `pytest runs through the tool that locks the python project`() {
        assertThat(onlyCandidate("pytest-uv"))
            .isEqualTo(CheckCandidate("pytest", listOf("uv", "run", "pytest", "-q"), listOf("uv", "run", "pytest")))
    }

    @Test
    fun `a python project without any sign of pytest gets no candidate`() {
        assertThat(finder.find(fixture("pyproject-plain"))).isEmpty()
    }

    @Test
    fun `cargo, go and make projects get their usual commands`() {
        assertThat(onlyCandidate("cargo")).isEqualTo(CheckCandidate("cargo", listOf("cargo", "check"), listOf("cargo", "test")))
        assertThat(onlyCandidate("go"))
            .isEqualTo(CheckCandidate("go", listOf("go", "vet", "./..."), listOf("go", "test", "./...")))
        assertThat(onlyCandidate("make")).isEqualTo(CheckCandidate("make", listOf("make", "test"), listOf("make", "check")))
    }

    @Test
    fun `several build tools are all offered, gradle first`() {
        assertThat(finder.find(fixture("mixed")).map { it.tool }).containsExactly("gradle", "package.json")
    }

    @Test
    fun `finding candidates runs nothing`() {
        listOf("gradle", "pnpm", "make", "mixed").forEach { name ->
            finder.find(fixture(name))

            assertThat(fixture(name).resolve("ran-by-mistake")).doesNotExist()
        }
    }

    @Test
    fun `broken build files are skipped`() {
        val folder = Files.createTempDirectory("ilgaemi-broken-checks")
        Files.writeString(folder.resolve("package.json"), "{ broken")
        Files.createDirectory(folder.resolve("Makefile"))

        assertThat(finder.find(folder)).isEmpty()
    }
}
