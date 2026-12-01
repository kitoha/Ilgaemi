package io.github.kitoha.ilgaemi.task

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.TimeUnit

class LaunchdScriptTest {

    @TempDir
    lateinit var tempDirectory: Path

    private val scratch: Path
        get() = tempDirectory.toRealPath()

    private val script: Path = Path.of("..", "cli", "ilgaemi").toAbsolutePath().normalize()
    private val label = "io.github.kitoha.ilgaemi"

    private lateinit var ilgaemiHome: Path
    private lateinit var launchAgents: Path
    private lateinit var launchctlCalls: Path
    private lateinit var launchctl: Path
    private lateinit var jar: Path
    private lateinit var java: Path

    @BeforeEach
    fun setUp() {
        ilgaemiHome = scratch.resolve("home")
        launchAgents = scratch.resolve("agents")
        launchctlCalls = scratch.resolve("launchctl-calls")
        launchctl = executable("launchctl", "#!/bin/sh\necho \"\$@\" >> '$launchctlCalls'\nexit \${FAKE_LAUNCHCTL_EXIT:-0}\n")
        java = executable("java", "#!/bin/sh\nexit 0\n")
        jar = Files.createFile(scratch.resolve("server.jar"))
    }

    @Test
    fun `install writes a plist that starts the jar at login and registers it`() {
        val result = run(listOf("install-launchd", "--jar", jar.toString(), "--java", java.toString()))

        assertThat(result.exitCode).describedAs(result.output).isZero()
        val plist = Files.readString(launchAgents.resolve("$label.plist"))
        assertThat(plist).contains("<string>$label</string>")
        assertThat(plist).contains("<string>$java</string>\n      <string>-jar</string>\n      <string>$jar</string>")
        assertThat(plist).contains("<key>RunAtLoad</key>\n    <true/>")
        assertThat(plist).contains("<key>StandardOutPath</key>\n    <string>$ilgaemiHome/daemon.log</string>")
        assertThat(plist).contains("<key>ILGAEMI_HOME</key>\n      <string>$ilgaemiHome</string>")
        assertThat(plist).contains("<key>PATH</key>\n      <string>/opt/test-bin:/usr/bin:/bin</string>")
        assertThat(plist).contains("<key>JAVA_HOME</key>\n      <string>/opt/test-jdk</string>")
        assertThat(lines(launchctlCalls)).containsExactly(
            "bootout gui/${uid()}/$label",
            "bootstrap gui/${uid()} ${launchAgents.resolve("$label.plist")}",
        )
        assertThat(Files.isDirectory(ilgaemiHome)).isTrue()
    }

    @Test
    fun `install leaves out java home when it is not set`() {
        val result = run(
            listOf("install-launchd", "--jar", jar.toString(), "--java", java.toString()),
            "JAVA_HOME" to "",
        )

        assertThat(result.exitCode).describedAs(result.output).isZero()
        val plist = Files.readString(launchAgents.resolve("$label.plist"))
        assertThat(plist).contains("<key>PATH</key>").doesNotContain("JAVA_HOME")
    }

    @Test
    fun `install is valid xml even when paths hold special characters`() {
        val oddJar = Files.createFile(scratch.resolve("a&b<c>.jar"))

        val result = run(listOf("install-launchd", "--jar", oddJar.toString(), "--java", java.toString()))

        assertThat(result.exitCode).describedAs(result.output).isZero()
        val plist = Files.readString(launchAgents.resolve("$label.plist"))
        assertThat(plist).contains("a&amp;b&lt;c&gt;.jar")
        javax.xml.parsers.DocumentBuilderFactory.newInstance().apply {
            setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
        }.newDocumentBuilder().parse(launchAgents.resolve("$label.plist").toFile())
    }

    @Test
    fun `install needs an existing jar`() {
        val missing = run(listOf("install-launchd", "--jar", scratch.resolve("none.jar").toString(), "--java", java.toString()))
        val absent = run(listOf("install-launchd", "--java", java.toString()))

        assertThat(missing.exitCode).isNotZero()
        assertThat(missing.output).contains("서버 jar를 찾을 수 없어요")
        assertThat(absent.exitCode).isNotZero()
        assertThat(absent.output).contains("서버 jar 경로가 필요해요")
        assertThat(Files.exists(launchAgents.resolve("$label.plist"))).isFalse()
    }

    @Test
    fun `a launchctl failure is reported`() {
        val result = run(
            listOf("install-launchd", "--jar", jar.toString(), "--java", java.toString()),
            "FAKE_LAUNCHCTL_EXIT" to "5",
        )

        assertThat(result.exitCode).isNotZero()
        assertThat(result.output).contains("launchd에 등록하지 못했어요")
    }

    @Test
    fun `uninstall unregisters and removes the plist`() {
        run(listOf("install-launchd", "--jar", jar.toString(), "--java", java.toString()))
        Files.deleteIfExists(launchctlCalls)

        val result = run(listOf("uninstall-launchd"))

        assertThat(result.exitCode).isZero()
        assertThat(Files.exists(launchAgents.resolve("$label.plist"))).isFalse()
        assertThat(lines(launchctlCalls)).containsExactly("bootout gui/${uid()}/$label")
    }

    @Test
    fun `uninstall without a registration says so`() {
        val result = run(listOf("uninstall-launchd"))

        assertThat(result.exitCode).isZero()
        assertThat(result.output).contains("등록돼 있지 않아요")
    }

    private fun lines(file: Path): List<String> = Files.readAllLines(file)

    private fun uid(): String = exec(listOf("id", "-u")).output.trim()

    private fun executable(name: String, content: String): Path {
        val file = scratch.resolve(name)
        Files.writeString(file, content)
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwxr-xr-x"))
        return file
    }

    private fun run(arguments: List<String>, vararg environment: Pair<String, String>): Result =
        exec(
            listOf("bash", script.toString()) + arguments,
            mapOf(
                "ILGAEMI_HOME" to ilgaemiHome.toString(),
                "ILGAEMI_LAUNCH_AGENTS_DIR" to launchAgents.toString(),
                "ILGAEMI_LAUNCHCTL" to launchctl.toString(),
                "PATH" to "/opt/test-bin:/usr/bin:/bin",
                "JAVA_HOME" to "/opt/test-jdk",
            ) + environment,
        )

    private data class Result(val exitCode: Int, val output: String)

    private fun exec(command: List<String>, environment: Map<String, String> = emptyMap()): Result {
        val builder = ProcessBuilder(command).redirectErrorStream(true)
        builder.environment().putAll(environment)
        val process = builder.start()
        process.outputStream.close()
        val output = process.inputStream.readAllBytes().toString(Charsets.UTF_8)
        check(process.waitFor(30, TimeUnit.SECONDS)) { "command did not finish: $output" }
        return Result(process.exitValue(), output)
    }
}
