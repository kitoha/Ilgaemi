package io.github.kitoha.ilgaemi.verify.internal

import io.github.kitoha.ilgaemi.git.internal.GitCli
import io.github.kitoha.ilgaemi.verify.ChangedFile
import io.github.kitoha.ilgaemi.verify.UnknownChangedPathException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class GitChangedFilesTest {

    @TempDir
    lateinit var scratch: Path

    private lateinit var repository: Path
    private lateinit var base: String
    private val git = GitCli()
    private val changedFiles = GitChangedFiles(git, TreeHasher(git))

    private fun commit(message: String) {
        git.run(repository, listOf("add", "-A"))
        git.run(
            repository,
            listOf("-c", "user.name=ant", "-c", "user.email=ant@example.com", "-c", "commit.gpgsign=false", "commit", "-q", "-m", message),
        )
    }

    @BeforeEach
    fun createRepository() {
        repository = Files.createDirectory(scratch.resolve("repository")).toRealPath()
        git.run(repository, listOf("init", "-q"))
        Files.writeString(repository.resolve(".gitignore"), ".env\n")
        Files.writeString(repository.resolve("a.txt"), "one\ntwo\nthree\n")
        Files.writeString(repository.resolve("gone.txt"), "bye\n")
        Files.writeString(repository.resolve("same.txt"), "same\n")
        commit("init")
        base = git.run(repository, listOf("rev-parse", "HEAD"))
    }

    @Test
    fun `lists committed, modified, new and deleted files since the base with line counts`() {
        Files.writeString(repository.resolve("committed.txt"), "c\n")
        commit("work")
        Files.writeString(repository.resolve("a.txt"), "one\nTWO\nthree\nfour\n")
        Files.writeString(repository.resolve("new.txt"), "n1\nn2\n")
        Files.delete(repository.resolve("gone.txt"))
        Files.writeString(repository.resolve(".env"), "SECRET=1\n")

        val files = changedFiles.list(repository, base)

        assertThat(files).containsExactlyInAnyOrder(
            ChangedFile("a.txt", 2, 1),
            ChangedFile("committed.txt", 1, 0),
            ChangedFile("gone.txt", 0, 1),
            ChangedFile("new.txt", 2, 0),
        )
    }

    @Test
    fun `listing leaves the real index untouched`() {
        Files.writeString(repository.resolve("new.txt"), "n\n")
        val indexBefore = Files.readAllBytes(repository.resolve(".git/index"))

        changedFiles.list(repository, base)

        assertThat(Files.readAllBytes(repository.resolve(".git/index"))).isEqualTo(indexBefore)
        assertThat(git.run(repository, listOf("status", "--porcelain"))).isEqualTo("?? new.txt")
    }

    @Test
    fun `binary files have no line counts`() {
        Files.write(repository.resolve("image.bin"), byteArrayOf(0, 1, 2, 0, 3))

        val binary = changedFiles.list(repository, base).single { it.path == "image.bin" }

        assertThat(binary.added).isNull()
        assertThat(binary.deleted).isNull()
        assertThat(binary.binary).isTrue()
    }

    @Test
    fun `the diff of a changed file shows its added and removed lines`() {
        Files.writeString(repository.resolve("a.txt"), "one\nTWO\nthree\n")

        val diff = changedFiles.diff(repository, base, "a.txt")

        assertThat(diff.path).isEqualTo("a.txt")
        assertThat(diff.truncated).isFalse()
        assertThat(diff.text).contains("-two").contains("+TWO").contains("a/a.txt")
    }

    @Test
    fun `paths outside the changed file list are refused`() {
        Files.writeString(repository.resolve("a.txt"), "changed\n")
        Files.writeString(scratch.resolve("secret.txt"), "secret\n")

        listOf("../secret.txt", repository.resolve("a.txt").toString(), "/etc/passwd", "--output=x", "same.txt", "", "a.txt/../a.txt")
            .forEach { path ->
                assertThatThrownBy { changedFiles.diff(repository, base, path) }
                    .describedAs(path)
                    .isInstanceOf(UnknownChangedPathException::class.java)
            }
        assertThat(repository.resolve("x")).doesNotExist()
    }

    @Test
    fun `a changed file named like an option is passed as a path, not an option`() {
        Files.writeString(repository.resolve("--output=x"), "tricky\n")

        val diff = changedFiles.diff(repository, base, "--output=x")

        assertThat(diff.text).contains("+tricky")
        assertThat(repository.resolve("x")).doesNotExist()
        assertThat(Path.of("x")).doesNotExist()
    }

    @Test
    fun `a changed file named like a pattern shows only its own diff`() {
        Files.writeString(repository.resolve("a.txt"), "changed\n")
        Files.writeString(repository.resolve("*.txt"), "star\n")

        val diff = changedFiles.diff(repository, base, "*.txt")

        assertThat(diff.text).contains("+star").doesNotContain("a/a.txt")
    }

    @Test
    fun `a base that looks like an option is refused`() {
        assertThatThrownBy { changedFiles.list(repository, "--output=y") }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThat(repository.resolve("y")).doesNotExist()
    }

    @Test
    fun `a large diff is cut at the size limit and marked as truncated`() {
        Files.writeString(repository.resolve("big.txt"), "x".repeat(100) + "\n".repeat(1) + ("line\n").repeat(100_000))

        val diff = changedFiles.diff(repository, base, "big.txt")

        assertThat(diff.truncated).isTrue()
        assertThat(diff.text.length).isEqualTo(GitChangedFiles.MAX_DIFF_CHARS)
    }
}
