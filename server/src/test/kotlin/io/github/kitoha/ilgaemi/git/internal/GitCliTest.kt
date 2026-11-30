package io.github.kitoha.ilgaemi.git.internal

import io.github.kitoha.ilgaemi.git.GitEnvironment
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class GitCliTest {

    @TempDir
    lateinit var scratch: Path

    private lateinit var repository: Path
    private lateinit var otherRepository: Path

    private val cleanGit = GitCli()

    @BeforeEach
    fun createRepositories() {
        repository = Files.createDirectory(scratch.resolve("repository")).toRealPath()
        otherRepository = Files.createDirectory(scratch.resolve("other")).toRealPath()
        cleanGit.run(repository, listOf("init", "-q"))
        cleanGit.run(otherRepository, listOf("init", "-q"))
        Files.writeString(otherRepository.resolve("other.txt"), "other\n")
        cleanGit.run(otherRepository, listOf("add", "other.txt"))
    }

    @Test
    fun `repository variables inherited from the daemon do not redirect git to another repository`() {
        val inherited = System.getenv() + mapOf(
            "GIT_DIR" to otherRepository.resolve(".git").toString(),
            "GIT_WORK_TREE" to otherRepository.toString(),
            "GIT_INDEX_FILE" to otherRepository.resolve(".git/index").toString(),
        )
        val git = GitCli(inherited)

        assertThat(git.run(repository, listOf("rev-parse", "--show-toplevel"))).isEqualTo(repository.toString())
        assertThat(git.run(repository, listOf("rev-parse", "--absolute-git-dir")))
            .isEqualTo(repository.resolve(".git").toString())
        assertThat(git.run(repository, listOf("ls-files"))).isEmpty()
    }

    @Test
    fun `variables passed by the caller still apply`() {
        val scratchIndex = scratch.resolve("scratch-index")
        val inherited = System.getenv() + ("GIT_INDEX_FILE" to otherRepository.resolve(".git/index").toString())
        val git = GitCli(inherited)
        Files.writeString(repository.resolve("mine.txt"), "mine\n")

        git.run(repository, listOf("add", "mine.txt"), mapOf("GIT_INDEX_FILE" to scratchIndex.toString()))

        assertThat(scratchIndex).exists()
        assertThat(git.run(repository, listOf("ls-files"), mapOf("GIT_INDEX_FILE" to scratchIndex.toString())))
            .isEqualTo("mine.txt")
        assertThat(repository.resolve(".git/index")).doesNotExist()
    }

    @Test
    fun `the cleared variables match what git itself treats as repository local`() {
        val reportedByGit = cleanGit.run(repository, listOf("rev-parse", "--local-env-vars")).lines().toSet()

        assertThat(GitEnvironment.repositoryLocalVariables).containsAll(reportedByGit)
    }

    @Test
    fun `clearing keeps unrelated variables`() {
        val environment = mutableMapOf("GIT_DIR" to "/elsewhere", "PATH" to "/bin", "GIT_AUTHOR_NAME" to "ant")

        GitEnvironment.clearRepositoryLocal(environment)

        assertThat(environment).containsOnlyKeys("PATH", "GIT_AUTHOR_NAME")
    }
}
