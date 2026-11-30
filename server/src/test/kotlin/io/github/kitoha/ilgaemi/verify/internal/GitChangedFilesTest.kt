package io.github.kitoha.ilgaemi.verify.internal

import io.github.kitoha.ilgaemi.git.internal.GitCli
import io.github.kitoha.ilgaemi.verify.BaseCommit
import io.github.kitoha.ilgaemi.verify.ChangedFile
import io.github.kitoha.ilgaemi.verify.RepositoryUnavailableException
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
        git.run(repository, listOf("init", "-q", "-b", "main"))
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

        val files = changedFiles.list(repository, base).files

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

        val binary = changedFiles.list(repository, base).files.single { it.path == "image.bin" }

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

    private fun clone(origin: Path, name: String): Path {
        val clone = scratch.resolve(name)
        git.run(scratch, listOf("clone", "-q", origin.toString(), clone.toString()))
        return clone.toRealPath()
    }

    private fun commitIn(repo: Path, file: String, content: String) {
        Files.writeString(repo.resolve(file), content)
        git.run(repo, listOf("add", "-A"))
        git.run(
            repo,
            listOf("-c", "user.name=ant", "-c", "user.email=ant@example.com", "-c", "commit.gpgsign=false", "commit", "-q", "-m", file),
        )
    }

    @Test
    fun `the default base is where the task branch left the remote default branch`() {
        val work = clone(repository, "work")
        git.run(work, listOf("switch", "-q", "-c", "task/t99"))
        commitIn(work, "task.txt", "task\n")
        commitIn(repository, "merged-later.txt", "someone else\n")
        git.run(work, listOf("fetch", "-q", "origin"))
        Files.writeString(work.resolve("draft.txt"), "uncommitted\n")

        val defaultBase = changedFiles.defaultBase(work)
        val listed = changedFiles.list(work, defaultBase.commit)

        assertThat(defaultBase).isEqualTo(BaseCommit(base, "origin/main"))
        assertThat(listed.base).isEqualTo(base)
        assertThat(listed.tree).isEqualTo(TreeHasher(git).hash(work))
        assertThat(listed.files.map { it.path }).containsExactlyInAnyOrder("task.txt", "draft.txt")
    }

    @Test
    fun `without a remote the local main branch is the base`() {
        git.run(repository, listOf("switch", "-q", "-c", "task/t99"))
        commitIn(repository, "task.txt", "task\n")

        assertThat(changedFiles.defaultBase(repository)).isEqualTo(BaseCommit(base, "main"))
    }

    @Test
    fun `a repository without commits compares with the empty tree`() {
        val fresh = Files.createDirectory(scratch.resolve("fresh")).toRealPath()
        git.run(fresh, listOf("init", "-q"))
        Files.writeString(fresh.resolve("first.txt"), "first\n")

        val defaultBase = changedFiles.defaultBase(fresh)

        assertThat(defaultBase.ref).isNull()
        assertThat(changedFiles.list(fresh, defaultBase.commit).files).containsExactly(ChangedFile("first.txt", 1, 0))
    }

    @Test
    fun `files changed after the verified tree are marked`() {
        Files.writeString(repository.resolve("a.txt"), "verified\n")
        Files.writeString(repository.resolve("new.txt"), "n\n")
        val verifiedTree = TreeHasher(git).hash(repository)
        Files.writeString(repository.resolve("new.txt"), "edited after verification\n")

        val files = changedFiles.list(repository, base, verifiedTree).files.associate { it.path to it.changedAfterVerification }

        assertThat(files).containsExactlyInAnyOrderEntriesOf(mapOf("a.txt" to false, "new.txt" to true))
    }

    @Test
    fun `an unknown verified tree leaves the after-verification mark empty`() {
        Files.writeString(repository.resolve("a.txt"), "changed\n")

        val file = changedFiles.list(repository, base, "1111111111111111111111111111111111111111").files.single()

        assertThat(file.changedAfterVerification).isNull()
    }

    @Test
    fun `a folder that is not a readable repository is reported as unavailable`() {
        val plain = Files.createDirectory(scratch.resolve("plain"))

        assertThatThrownBy { changedFiles.defaultBase(scratch.resolve("gone")) }
            .isInstanceOf(RepositoryUnavailableException::class.java)
        assertThatThrownBy { changedFiles.defaultBase(plain) }
            .isInstanceOf(RepositoryUnavailableException::class.java)
    }
}
