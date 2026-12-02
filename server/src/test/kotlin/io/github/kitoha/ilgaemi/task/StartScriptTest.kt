package io.github.kitoha.ilgaemi.task

import io.github.kitoha.ilgaemi.git.GitEnvironment
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.TimeUnit

class StartScriptTest {

    @TempDir
    lateinit var temporary: Path

    private val script: Path = Path.of("..", "cli", "ilgaemi").toAbsolutePath().normalize()

    private lateinit var scratch: Path
    private lateinit var root: Path
    private lateinit var bin: Path
    private lateinit var record: Path

    private val taskFolder: Path get() = root.resolve(".worktrees/T20")

    @BeforeEach
    fun createRepository() {
        scratch = temporary.toRealPath()
        root = Files.createDirectory(scratch.resolve("my project"))
        bin = Files.createDirectory(scratch.resolve("bin"))
        record = scratch.resolve("claude-record")
        val fakeClaude = bin.resolve("claude")
        javaClass.getResourceAsStream("/cli/fake-claude.sh")!!.use { Files.copy(it, fakeClaude) }
        Files.setPosixFilePermissions(fakeClaude, PosixFilePermissions.fromString("rwxr-xr-x"))
        git(root, "init", "-q", "-b", "main")
        commit(root, "first")
    }

    @Test
    fun `a new task gets a worktree from the remote default branch and claude starts inside it`() {
        val origin = scratch.resolve("origin.git")
        git(scratch, "clone", "-q", "--bare", root.toString(), origin.toString())
        git(root, "remote", "add", "origin", origin.toString())
        git(root, "fetch", "-q", "origin")
        git(root, "remote", "set-head", "origin", "main")
        val published = head(root)
        commit(root, "not pushed")

        val result = start(root, "--resume", "abc def")

        assertThat(result.exitCode).describedAs(result.output).isZero()
        assertThat(Files.readAllLines(record)).containsExactly(taskFolder.toString(), "T20", "--resume", "abc def")
        assertThat(branchOf(taskFolder)).isEqualTo("ilgaemi/T20")
        assertThat(head(taskFolder)).isEqualTo(published)
        assertThat(result.output).contains("origin/main")
        assertThat(git(root, "for-each-ref", "--format=%(upstream)", "refs/heads/ilgaemi/T20")).isEmpty()
    }

    @Test
    fun `without a remote the branch starts at the main worktree head even when run from another worktree`() {
        val other = scratch.resolve("other")
        git(root, "worktree", "add", "-q", "-b", "feature", other.toString())
        commit(other, "feature only")

        val result = start(other)

        assertThat(result.exitCode).describedAs(result.output).isZero()
        assertThat(claudeFolder()).isEqualTo(taskFolder.toString())
        assertThat(head(taskFolder)).isEqualTo(head(root))
        assertThat(result.output).contains("main")
        assertThat(other.resolve(".worktrees")).doesNotExist()
    }

    @Test
    fun `starting from a subfolder or from the task folder reuses the same worktree`() {
        val subfolder = Files.createDirectory(root.resolve("src"))
        assertThat(start(subfolder).exitCode).isZero()
        Files.writeString(taskFolder.resolve("unsaved.txt"), "work\n")

        val result = start(taskFolder)

        assertThat(result.exitCode).describedAs(result.output).isZero()
        assertThat(claudeFolder()).isEqualTo(taskFolder.toString())
        assertThat(taskFolder.resolve("unsaved.txt")).hasContent("work")
        assertThat(taskFolder.resolve(".worktrees")).doesNotExist()
    }

    @Test
    fun `an existing task branch is attached as it is`() {
        git(root, "switch", "-q", "-c", "ilgaemi/T20")
        commit(root, "earlier work")
        val earlier = head(root)
        git(root, "switch", "-q", "main")

        val result = start(root)

        assertThat(result.exitCode).describedAs(result.output).isZero()
        assertThat(claudeFolder()).isEqualTo(taskFolder.toString())
        assertThat(head(taskFolder)).isEqualTo(earlier)
    }

    @Test
    fun `a task branch checked out in another folder is used there`() {
        val elsewhere = scratch.resolve("else where")
        git(root, "worktree", "add", "-q", "-b", "ilgaemi/T20", elsewhere.toString())

        val result = start(root)

        assertThat(result.exitCode).describedAs(result.output).isZero()
        assertThat(claudeFolder()).isEqualTo(elsewhere.toString())
        assertThat(taskFolder).doesNotExist()
        assertThat(result.output).contains("프로젝트 루트 밖")
    }

    @Test
    fun `a task worktree whose folder was deleted is made again`() {
        assertThat(start(root).exitCode).isZero()
        taskFolder.toFile().deleteRecursively()

        val result = start(root)

        assertThat(result.exitCode).describedAs(result.output).isZero()
        assertThat(branchOf(taskFolder)).isEqualTo("ilgaemi/T20")
    }

    @Test
    fun `a task folder on another branch is left alone`() {
        git(root, "worktree", "add", "-q", "-b", "something-else", taskFolder.toString())

        val result = start(root)

        assertThat(result.exitCode).isNotZero()
        assertThat(result.output).contains(taskFolder.toString(), "something-else")
        assertThat(branchOf(taskFolder)).isEqualTo("something-else")
        assertThat(record).doesNotExist()
        assertThat(git(root, "branch", "--list", "ilgaemi/T20")).isEmpty()
    }

    @Test
    fun `a plain folder in the task folder's place is left alone`() {
        Files.createDirectories(taskFolder)
        Files.writeString(taskFolder.resolve("keep.txt"), "keep\n")

        val result = start(root)

        assertThat(result.exitCode).isNotZero()
        assertThat(result.output).contains(taskFolder.toString(), "worktree가 아니")
        assertThat(taskFolder.resolve("keep.txt")).hasContent("keep")
        assertThat(record).doesNotExist()
    }

    @Test
    fun `outside a git repository claude starts in place with a warning`() {
        val plain = Files.createDirectory(scratch.resolve("plain"))

        val result = start(plain, "--resume")

        assertThat(result.exitCode).describedAs(result.output).isZero()
        assertThat(Files.readAllLines(record)).containsExactly(plain.toString(), "T20", "--resume")
        assertThat(result.output).contains("git 저장소가 아니")
    }

    private data class Result(val exitCode: Int, val output: String)

    private fun start(folder: Path, vararg arguments: String): Result =
        execute(folder, listOf("bash", script.toString(), "start", "T20") + arguments)

    private fun git(folder: Path, vararg arguments: String): String {
        val result = execute(folder, listOf("git") + arguments)
        check(result.exitCode == 0) { "git ${arguments.joinToString(" ")} failed: ${result.output}" }
        return result.output.trim()
    }

    private fun commit(folder: Path, message: String) {
        git(folder, "commit", "-q", "--allow-empty", "-m", message)
    }

    private fun head(folder: Path): String = git(folder, "rev-parse", "HEAD")

    private fun branchOf(folder: Path): String = git(folder, "branch", "--show-current")

    private fun claudeFolder(): String = Files.readAllLines(record).first()

    private fun execute(folder: Path, command: List<String>): Result {
        val builder = ProcessBuilder(command).directory(folder.toFile()).redirectErrorStream(true)
        val environment = builder.environment()
        GitEnvironment.repositoryLocalVariables.forEach(environment::remove)
        environment.remove("ILGAEMI_TASK")
        environment["PATH"] = "$bin:${System.getenv("PATH")}"
        environment["FAKE_CLAUDE_RECORD"] = record.toString()
        environment["GIT_CONFIG_GLOBAL"] = "/dev/null"
        environment["GIT_CONFIG_NOSYSTEM"] = "1"
        environment["GIT_CEILING_DIRECTORIES"] = scratch.toString()
        listOf("AUTHOR", "COMMITTER").forEach {
            environment["GIT_${it}_NAME"] = "ant"
            environment["GIT_${it}_EMAIL"] = "ant@example.invalid"
        }
        val process = builder.start()
        process.outputStream.close()
        val output = process.inputStream.readAllBytes().toString(Charsets.UTF_8)
        check(process.waitFor(30, TimeUnit.SECONDS)) { "command did not finish: $output" }
        return Result(process.exitValue(), output)
    }
}
