package io.github.kitoha.ilgaemi.verify.internal

import io.github.kitoha.ilgaemi.git.internal.GitCli
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class TreeHasherTest {

    @TempDir
    lateinit var repository: Path

    private val git = GitCli()
    private val hasher = TreeHasher(git)

    @BeforeEach
    fun initRepository() {
        git.run(repository, listOf("init", "-q"))
        git.run(repository, listOf("config", "user.email", "ant@example.com"))
        git.run(repository, listOf("config", "user.name", "ant"))
        Files.writeString(repository.resolve("a.txt"), "first\n")
        git.run(repository, listOf("add", "a.txt"))
        git.run(repository, listOf("commit", "-q", "-m", "init"))
    }

    @Test
    fun `same working tree gives the same hash`() {
        Files.writeString(repository.resolve("a.txt"), "changed\n")
        Files.writeString(repository.resolve("new.txt"), "untracked\n")

        assertThat(hasher.hash(repository)).isEqualTo(hasher.hash(repository))
    }

    @Test
    fun `a content change gives a different hash`() {
        val before = hasher.hash(repository)
        Files.writeString(repository.resolve("a.txt"), "changed\n")
        val after = hasher.hash(repository)

        assertThat(after).isNotEqualTo(before)
    }

    @Test
    fun `untracked files and deletions are part of the hash`() {
        val clean = hasher.hash(repository)
        Files.writeString(repository.resolve("new.txt"), "untracked\n")
        val withNewFile = hasher.hash(repository)
        Files.delete(repository.resolve("new.txt"))
        Files.delete(repository.resolve("a.txt"))
        val withoutAnyFile = hasher.hash(repository)

        assertThat(setOf(clean, withNewFile, withoutAnyFile)).hasSize(3)
    }

    @Test
    fun `restoring the content restores the hash`() {
        val before = hasher.hash(repository)
        Files.writeString(repository.resolve("a.txt"), "changed\n")
        Files.writeString(repository.resolve("a.txt"), "first\n")

        assertThat(hasher.hash(repository)).isEqualTo(before)
    }

    @Test
    fun `the real index is left untouched`() {
        Files.writeString(repository.resolve("a.txt"), "changed\n")
        Files.writeString(repository.resolve("new.txt"), "untracked\n")
        val indexFile = repository.resolve(".git/index")
        val indexBefore = Files.readAllBytes(indexFile)
        val stagedBefore = git.run(repository, listOf("ls-files", "--stage"))
        val statusBefore = git.run(repository, listOf("status", "--porcelain"))

        hasher.hash(repository)

        assertThat(Files.readAllBytes(indexFile)).isEqualTo(indexBefore)
        assertThat(git.run(repository, listOf("ls-files", "--stage"))).isEqualTo(stagedBefore)
        assertThat(git.run(repository, listOf("status", "--porcelain"))).isEqualTo(statusBefore)
    }

    @Test
    fun `a same-size edit in the second of a commit is still seen after that second`() {
        repeat(3) { round ->
            Files.writeString(repository.resolve("a.txt"), "one-$round\n")
            git.run(repository, listOf("add", "-A"))
            git.run(repository, listOf("-c", "commit.gpgsign=false", "commit", "-q", "-m", "round $round"))
            val committedTree = git.run(repository, listOf("rev-parse", "HEAD^{tree}"))
            Files.writeString(repository.resolve("a.txt"), "ONE-$round\n")
            Thread.sleep(1_200)

            assertThat(hasher.hash(repository)).describedAs("round $round").isNotEqualTo(committedTree)
        }
    }

    @Test
    fun `ignored files do not affect the hash`() {
        Files.writeString(repository.resolve(".gitignore"), ".env\n")
        val before = hasher.hash(repository)
        Files.writeString(repository.resolve(".env"), "SECRET=1\n")

        assertThat(hasher.hash(repository)).isEqualTo(before)
    }

    @Test
    fun `works in a repository without an index yet`() {
        val fresh = Files.createDirectory(repository.resolve("fresh"))
        git.run(fresh, listOf("init", "-q"))
        Files.writeString(fresh.resolve("x.txt"), "x\n")

        assertThat(hasher.hash(fresh)).hasSize(40)
        assertThat(fresh.resolve(".git/index")).doesNotExist()
    }

    @Test
    fun `works from a linked worktree and leaves its index untouched`() {
        val worktree = repository.resolveSibling(repository.fileName.toString() + "-linked")
        git.run(repository, listOf("worktree", "add", "-q", "-b", "linked", worktree.toString()))
        Files.writeString(worktree.resolve("w.txt"), "w\n")
        val indexPath = worktree.resolve(git.run(worktree, listOf("rev-parse", "--git-path", "index")))
        val before = Files.readAllBytes(indexPath)

        val hash = hasher.hash(worktree)

        assertThat(hash).hasSize(40)
        assertThat(Files.readAllBytes(indexPath)).isEqualTo(before)
        worktree.toFile().deleteRecursively()
    }
}
