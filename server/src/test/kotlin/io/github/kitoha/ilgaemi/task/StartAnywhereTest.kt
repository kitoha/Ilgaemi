package io.github.kitoha.ilgaemi.task

import com.sun.net.httpserver.HttpServer
import io.github.kitoha.ilgaemi.TaskFixtures
import io.github.kitoha.ilgaemi.git.GitEnvironment
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.TimeUnit
import kotlin.io.path.deleteRecursively

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class StartAnywhereTest {

    @LocalServerPort
    var port: Int = 0

    @TempDir
    lateinit var temporary: Path

    private val script: Path = Path.of("..", "cli", "ilgaemi").toAbsolutePath().normalize()

    private val cliHome: Path get() = temporary.resolve("cli-home")
    private val record: Path get() = temporary.resolve("claude-record")
    private val outside: Path get() = temporary.toRealPath().resolve("outside")

    @BeforeEach
    @OptIn(kotlin.io.path.ExperimentalPathApi::class)
    fun reset() {
        listOf(alpha, beta).forEach { root ->
            root.resolve("vault/업무").deleteRecursively()
            Files.createDirectories(root.resolve("vault/업무"))
            root.resolve(".worktrees").deleteRecursively()
            git(root, "worktree", "prune")
            git(root, "branch", "--list", "ilgaemi/*", "--format=%(refname:short)").lines()
                .filter { it.isNotBlank() }
                .forEach { git(root, "branch", "-q", "-D", it) }
        }
        Files.createDirectories(outside)
        Files.createDirectories(cliHome)
        Files.writeString(cliHome.resolve("port"), "$port\n")
        Files.copy(ilgaemiHome.resolve("hook-token"), cliHome.resolve("hook-token"))
        val claude = Files.createDirectories(temporary.resolve("bin")).resolve("claude")
        javaClass.getResourceAsStream("/cli/fake-claude.sh")!!.use { Files.copy(it, claude) }
        Files.setPosixFilePermissions(claude, PosixFilePermissions.fromString("rwxr-xr-x"))
    }

    @Test
    fun `outside every project the task's project is found and claude starts in its task worktree`() {
        writeTask(beta, "T20")

        val result = start(outside, "T20", "--resume")

        assertThat(result.exitCode).describedAs(result.output).isZero()
        assertThat(Files.readAllLines(record)).containsExactly("${beta.resolve(".worktrees/T20")}", "T20", "--resume")
        assertThat(result.output).contains("beta", beta.toString())
        assertThat(alpha.resolve(".worktrees")).doesNotExist()
    }

    @Test
    fun `a repository that is not registered does not get the task worktree`() {
        writeTask(beta, "T20")
        git(outside, "init", "-q", "-b", "main")

        val result = start(outside, "T20")

        assertThat(result.exitCode).describedAs(result.output).isZero()
        assertThat(claudeFolder()).isEqualTo("${beta.resolve(".worktrees/T20")}")
        assertThat(outside.resolve(".worktrees")).doesNotExist()
    }

    @Test
    fun `the same id in several projects stops and asks for a project`() {
        writeTask(alpha, "T20")
        writeTask(beta, "T20")

        val result = start(outside, "T20")

        assertThat(result.exitCode).isNotZero()
        assertThat(result.output).contains("alpha", "beta", "--project")
        assertThat(record).doesNotExist()
        assertThat(start(outside, "T20", "--project", "beta").exitCode).isZero()
        assertThat(claudeFolder()).isEqualTo("${beta.resolve(".worktrees/T20")}")
    }

    @Test
    fun `inside a project the task starts there without looking anywhere else`() {
        writeTask(beta, "T20")
        val subfolder = Files.createDirectories(alpha.resolve("src"))

        val result = start(subfolder, "T20")

        assertThat(result.exitCode).describedAs(result.output).isZero()
        assertThat(claudeFolder()).isEqualTo("${alpha.resolve(".worktrees/T20")}")
    }

    @Test
    fun `unknown tasks and projects start nothing`() {
        writeTask(alpha, "T20")

        val missing = start(outside, "T99")
        val unknownProject = start(outside, "T20", "--project", "gamma")
        val notThere = start(outside, "T20", "--project", "beta")

        assertThat(missing.output).contains("T99")
        assertThat(unknownProject.output).contains("gamma")
        assertThat(notThere.output).contains("T20")
        assertThat(listOf(missing, unknownProject, notThere).map { it.exitCode }).doesNotContain(0)
        assertThat(record).doesNotExist()
    }

    @Test
    fun `without an id the first todo whose deps are done is started`() {
        writeTask(alpha, "T09", state = "완료")
        writeTask(alpha, "T10", state = "진행 중")
        writeTask(alpha, "T11", deps = listOf("T10"))
        writeTask(alpha, "T12", deps = listOf("T77"))
        writeTask(alpha, "T100", deps = listOf("T09"))
        writeTask(alpha, "T13", deps = listOf("T09"))

        val result = start(alpha, "--resume")

        assertThat(result.exitCode).describedAs(result.output).isZero()
        assertThat(Files.readAllLines(record)).containsExactly("${alpha.resolve(".worktrees/T13")}", "T13", "--resume")
        assertThat(result.output).contains("T13")
    }

    @Test
    fun `without an id a named project is enough even from outside`() {
        writeTask(beta, "T30")

        val result = start(outside, "--project", "beta")

        assertThat(result.exitCode).describedAs(result.output).isZero()
        assertThat(claudeFolder()).isEqualTo("${beta.resolve(".worktrees/T30")}")
    }

    @Test
    fun `without an id and without a project there is guidance`() {
        writeTask(beta, "T30")

        val result = start(outside)

        assertThat(result.exitCode).isNotZero()
        assertThat(result.output).contains("등록된 프로젝트", "--project")
        assertThat(record).doesNotExist()
    }

    @Test
    fun `a project with nothing ready says so`() {
        writeTask(alpha, "T10", state = "리뷰 대기")

        val result = start(alpha)

        assertThat(result.exitCode).isNotZero()
        assertThat(result.output).contains("시작할 수 있는 할 일이 없어요")
        assertThat(record).doesNotExist()
    }

    @Test
    fun `with the daemon off the project is found from the config file`() {
        writeTask(beta, "T20")
        daemonOff()

        val result = start(outside, "T20")

        assertThat(result.exitCode).describedAs(result.output).isZero()
        assertThat(claudeFolder()).isEqualTo("${beta.resolve(".worktrees/T20")}")
        assertThat(result.output).contains("서버가 꺼져")
    }

    @Test
    fun `with the daemon off a stale port file is treated the same way`() {
        writeTask(beta, "T20")
        daemonOff()
        Files.writeString(cliHome.resolve("port"), "${java.net.ServerSocket(0).use { it.localPort }}")

        val result = start(outside, "T20")

        assertThat(result.exitCode).describedAs(result.output).isZero()
        assertThat(claudeFolder()).isEqualTo("${beta.resolve(".worktrees/T20")}")
    }

    @Test
    fun `with the daemon off duplicates, unknown ids and a missing id still stop`() {
        writeTask(alpha, "T20")
        writeTask(beta, "T20")
        daemonOff()

        val duplicate = start(outside, "T20")
        val missing = start(outside, "T99")
        val noId = start(alpha)

        assertThat(duplicate.output).contains("alpha", "beta", "--project")
        assertThat(missing.output).contains("T99")
        assertThat(noId.output).contains("서버가 꺼져", "ilgaemi start <업무ID>")
        assertThat(listOf(duplicate, missing, noId).map { it.exitCode }).doesNotContain(0)
        assertThat(record).doesNotExist()
        assertThat(start(outside, "T20", "--project", "alpha").exitCode).isZero()
        assertThat(claudeFolder()).isEqualTo("${alpha.resolve(".worktrees/T20")}")
    }

    @Test
    fun `with the daemon off a task inside its project starts as before`() {
        daemonOff()

        val result = start(alpha, "T42")

        assertThat(result.exitCode).describedAs(result.output).isZero()
        assertThat(claudeFolder()).isEqualTo("${alpha.resolve(".worktrees/T42")}")
    }

    @ParameterizedTest
    @CsvSource("404,Not Found", "401,Unauthorized", "500,Internal Server Error", "200,<!doctype html>", "400,Bad Request")
    fun `a daemon that does not answer properly does not stop a task inside its project`(status: Int, body: String) {
        writeConfig()
        answeringWith(status, body) {
            val result = start(alpha, "T42")

            assertThat(result.exitCode).describedAs(result.output).isZero()
            assertThat(claudeFolder()).isEqualTo("${alpha.resolve(".worktrees/T42")}")
            assertThat(result.output).contains("제대로 답하지 않아요", "HTTP $status").doesNotContain("서버가 꺼져")
        }
    }

    @Test
    fun `a failing daemon falls back to the config file from outside and cannot pick the next task`() {
        writeTask(beta, "T20")
        writeConfig()
        answeringWith(404, "Not Found") {
            val noId = start(alpha)

            assertThat(noId.exitCode).isNotZero()
            assertThat(noId.output).contains("제대로 답하지 않아", "ilgaemi start <업무ID>").doesNotContain("서버가 꺼져")
            assertThat(record).doesNotExist()
            assertThat(start(outside, "T20").exitCode).isZero()
            assertThat(claudeFolder()).isEqualTo("${beta.resolve(".worktrees/T20")}")
        }
    }

    private fun answeringWith(status: Int, body: String, block: () -> Unit) {
        val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        server.createContext("/") { exchange ->
            exchange.requestBody.readAllBytes()
            val bytes = body.toByteArray()
            exchange.sendResponseHeaders(status, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            Files.writeString(cliHome.resolve("port"), "${server.address.port}\n")
            block()
        } finally {
            server.stop(0)
        }
    }

    private fun daemonOff() {
        Files.delete(cliHome.resolve("port"))
        writeConfig()
    }

    private fun writeConfig() {
        Files.writeString(
            cliHome.resolve("config.yml"),
            TaskFixtures.resource("cli/config.yml").replace("{{alpha}}", "$alpha").replace("{{beta}}", "$beta"),
        )
    }

    private fun writeTask(root: Path, id: String, state: String = "할 일", deps: List<String> = emptyList()) {
        Files.writeString(root.resolve("vault/업무/$id-업무.md"), TaskFixtures.task(id, state, deps = deps))
    }

    private fun claudeFolder(): String = Files.readAllLines(record).first()

    private data class Result(val exitCode: Int, val output: String)

    private fun start(folder: Path, vararg arguments: String): Result {
        val output = Files.createTempFile(temporary, "output", ".txt")
        val builder = ProcessBuilder(listOf("bash", script.toString(), "start") + arguments)
            .directory(folder.toFile())
            .redirectErrorStream(true)
            .redirectOutput(output.toFile())
        val environment = builder.environment()
        GitEnvironment.repositoryLocalVariables.forEach(environment::remove)
        environment.remove("ILGAEMI_TASK")
        environment["ILGAEMI_HOME"] = cliHome.toString()
        environment["PATH"] = "${temporary.resolve("bin")}:${System.getenv("PATH")}"
        environment["FAKE_CLAUDE_RECORD"] = record.toString()
        environment["GIT_CONFIG_GLOBAL"] = "/dev/null"
        environment["GIT_CONFIG_NOSYSTEM"] = "1"
        environment["GIT_CEILING_DIRECTORIES"] = scratch.parent.toString()
        val process = builder.start()
        process.outputStream.close()
        check(process.waitFor(30, TimeUnit.SECONDS)) { "cli did not finish: ${Files.readString(output)}" }
        return Result(process.exitValue(), Files.readString(output))
    }

    companion object {
        private val scratch: Path = Files.createTempDirectory("ilgaemi-start-anywhere-test").toRealPath()
        private val ilgaemiHome: Path = Files.createDirectories(scratch.resolve(".ilgaemi"))
        private val alpha: Path = repository("alpha project")
        private val beta: Path = repository("beta")

        private fun repository(name: String): Path {
            val root = Files.createDirectories(scratch.resolve(name))
            Files.createDirectories(root.resolve("vault/업무"))
            git(root, "init", "-q", "-b", "main")
            git(root, "-c", "user.name=ant", "-c", "user.email=ant@example.invalid", "commit", "-q", "--allow-empty", "-m", "first")
            return root
        }

        private fun git(folder: Path, vararg arguments: String): String {
            val builder = ProcessBuilder(listOf("git") + arguments).directory(folder.toFile()).redirectErrorStream(true)
            GitEnvironment.repositoryLocalVariables.forEach(builder.environment()::remove)
            val process = builder.start()
            val output = process.inputStream.readAllBytes().toString(Charsets.UTF_8)
            check(process.waitFor() == 0) { output }
            return output.trim()
        }

        @JvmStatic
        @DynamicPropertySource
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("ilgaemi.home") { ilgaemiHome.toString() }
            registry.add("ilgaemi.db") { ilgaemiHome.resolve("ilgaemi.db").toString() }
            registry.add("ilgaemi.projects[0].name") { "alpha" }
            registry.add("ilgaemi.projects[0].root") { alpha.toString() }
            registry.add("ilgaemi.projects[0].vault") { alpha.resolve("vault").toString() }
            registry.add("ilgaemi.projects[1].name") { "beta" }
            registry.add("ilgaemi.projects[1].root") { beta.toString() }
            registry.add("ilgaemi.projects[1].vault") { beta.resolve("vault").toString() }
        }
    }
}
