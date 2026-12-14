package io.github.kitoha.ilgaemi.task

import com.sun.net.httpserver.HttpServer
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

class InstallScriptTest {

    @TempDir
    lateinit var tempDirectory: Path

    private val scratch: Path
        get() = tempDirectory.toRealPath()

    private val repository: Path = Path.of("..").toAbsolutePath().normalize()
    private val requests = CopyOnWriteArrayList<String>()
    private var uninstallStatus = 200

    private lateinit var daemon: HttpServer
    private lateinit var home: Path
    private lateinit var ilgaemiHome: Path
    private lateinit var releases: Path
    private lateinit var launchctl: Path
    private lateinit var launchctlCalls: Path

    @BeforeEach
    fun setUp() {
        daemon = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        daemon.createContext("/") { exchange ->
            val path = exchange.requestURI.path
            requests += "${exchange.requestMethod} $path ${exchange.requestHeaders.getFirst("Authorization").orEmpty()}"
            val status = if (path == "/api/admin/uninstall-hooks") uninstallStatus else 200
            val body = if (path == "/api/auth/open-url") {
                """{"url":"http://127.0.0.1:${daemon.address.port}/api/auth/open?code=abc"}"""
            } else {
                "{}"
            }
            val bytes = body.toByteArray()
            exchange.sendResponseHeaders(status, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        daemon.start()
        home = Files.createDirectories(scratch.resolve("user"))
        ilgaemiHome = home.resolve(".ilgaemi")
        configurePort(ServerSocket(0).use { it.localPort })
        Files.writeString(ilgaemiHome.resolve("director-token"), "director-secret\n")
        launchctlCalls = scratch.resolve("launchctl-calls")
        launchctl = executable(
            scratch.resolve("launchctl"),
            "#!/bin/sh\necho \"\$1\" >> '$launchctlCalls'\n" +
                "if [ \"\$1\" = bootstrap ]; then\n" +
                "  [ -e '$ilgaemiHome/app/lib/unregistrable' ] && exit 1\n" +
                "  [ -e '$ilgaemiHome/app/lib/unstartable' ] || echo ${daemon.address.port} > '$ilgaemiHome/port'\n" +
                "fi\nexit 0\n",
        )
        releases = publishBundle()
    }

    @AfterEach
    fun stop() {
        daemon.stop(0)
    }

    @Test
    fun `one command installs the app, puts the cli on the path, registers it and opens the screen`() {
        val result = install()

        assertThat(result.exitCode).describedAs(result.output).isZero()
        val app = ilgaemiHome.resolve("app")
        assertThat(app.resolve("lib/server.jar")).exists()
        assertThat(Files.readSymbolicLink(home.resolve(".local/bin/ilgaemi"))).isEqualTo(app.resolve("bin/ilgaemi"))
        assertThat(Files.readString(home.resolve(".zshrc")))
            .contains("export PATH=\"${home.resolve(".local/bin")}:\$PATH\" # added by ilgaemi installer")
        val plist = Files.readString(home.resolve("Library/LaunchAgents/io.github.kitoha.ilgaemi.plist"))
        assertThat(plist).contains("<string>$app/runtime/bin/java</string>", "<string>$app/lib/server.jar</string>")
        assertThat(Files.readAllLines(launchctlCalls)).endsWith("bootout", "bootstrap")
        assertThat(result.output).contains("/api/auth/open?code=abc", "설치했어요")
    }

    @Test
    fun `installing again replaces the app and adds the path line only once`() {
        install()
        Files.writeString(ilgaemiHome.resolve("app/stale"), "old")

        val result = install()

        assertThat(result.exitCode).describedAs(result.output).isZero()
        assertThat(ilgaemiHome.resolve("app/stale")).doesNotExist()
        assertThat(Files.readAllLines(home.resolve(".zshrc")).filter { "ilgaemi installer" in it }).hasSize(1)
    }

    @Test
    fun `a download that does not match its checksum installs nothing`() {
        Files.writeString(releases.resolve("ilgaemi-macos-arm64.tar.gz.sha256"), "0000  ilgaemi-macos-arm64.tar.gz\n")

        val result = install()

        assertThat(result.exitCode).isNotZero()
        assertThat(result.output).contains("손상됐어요")
        assertThat(ilgaemiHome.resolve("app")).doesNotExist()
        assertThat(launchctlCalls).doesNotExist()
    }

    @Test
    fun `another daemon on the port stops the install before anything is replaced`() {
        configurePort(daemon.address.port)

        val result = install()

        assertThat(result.exitCode).isNotZero()
        assertThat(result.output).contains("다른 일개미가 돌고 있어요")
        assertThat(ilgaemiHome.resolve("app")).doesNotExist()
    }

    @Test
    fun `uninstall removes hooks, login start and the program and keeps the user's files`() {
        Files.writeString(home.resolve(".zshrc"), "alias ll='ls -l'\n")
        Files.writeString(ilgaemiHome.resolve("ilgaemi.db"), "records")
        install()
        requests.clear()

        val result = uninstall()

        assertThat(result.exitCode).describedAs(result.output).isZero()
        assertThat(requests).contains("POST /api/admin/uninstall-hooks Bearer director-secret")
        assertThat(ilgaemiHome.resolve("app")).doesNotExist()
        assertThat(home.resolve(".local/bin/ilgaemi")).doesNotExist()
        assertThat(home.resolve("Library/LaunchAgents/io.github.kitoha.ilgaemi.plist")).doesNotExist()
        assertThat(Files.readString(home.resolve(".zshrc"))).isEqualTo("alias ll='ls -l'\n")
        assertThat(ilgaemiHome.resolve("config.yml")).exists()
        assertThat(ilgaemiHome.resolve("ilgaemi.db")).exists()
    }

    @Test
    fun `uninstall removes the hook file that ilgaemi start hands to claude`() {
        install()
        Files.writeString(ilgaemiHome.resolve("claude-settings.json"), "{}\n")

        val result = uninstall()

        assertThat(result.exitCode).describedAs(result.output).isZero()
        assertThat(ilgaemiHome.resolve("claude-settings.json")).doesNotExist()
    }

    @Test
    fun `uninstall keeps the hook file when the hooks cannot be removed`() {
        install()
        Files.writeString(ilgaemiHome.resolve("claude-settings.json"), "{}\n")
        uninstallStatus = 409

        assertThat(uninstall().exitCode).isNotZero()

        assertThat(ilgaemiHome.resolve("claude-settings.json")).exists()
    }

    @Test
    fun `uninstall removes only the ilgaemi links that lead into the program`() {
        install()
        val app = ilgaemiHome.resolve("app").toRealPath()
        val programLink = linkFolder("program", app.resolve("bin/ilgaemi"))
        val sourceLink = linkFolder("source", scratch.resolve("checkout/cli/ilgaemi"))
        val crowded = linkFolder("crowded", app.resolve("bin/ilgaemi"))
        Files.writeString(crowded.resolve("note"), "keep\n")

        val result = uninstall()

        assertThat(result.exitCode).describedAs(result.output).isZero()
        assertThat(programLink).doesNotExist()
        assertThat(Files.readSymbolicLink(sourceLink.resolve("ilgaemi"))).isEqualTo(scratch.resolve("checkout/cli/ilgaemi"))
        assertThat(crowded.resolve("note")).hasContent("keep")
        assertThat(crowded.resolve("ilgaemi")).isSymbolicLink()
    }

    @Test
    fun `uninstall leaves no link folder behind when every link led into the program`() {
        install()
        linkFolder("program", ilgaemiHome.resolve("app").toRealPath().resolve("bin/ilgaemi"))

        assertThat(uninstall().exitCode).isZero()

        assertThat(ilgaemiHome.resolve("bin")).doesNotExist()
    }

    @Test
    fun `uninstall removes nothing when the hooks cannot be removed`() {
        install()
        uninstallStatus = 409

        val result = uninstall()

        assertThat(result.exitCode).isNotZero()
        assertThat(result.output).contains("아무것도 지우지 않았어요")
        assertThat(ilgaemiHome.resolve("app/lib/server.jar")).exists()
        assertThat(home.resolve("Library/LaunchAgents/io.github.kitoha.ilgaemi.plist")).exists()
    }

    @Test
    fun `an upgrade stopped by a busy port leaves the login start registered`() {
        install()
        val registered = Files.readString(plist)
        configurePort(daemon.address.port)

        val result = install()

        assertThat(result.exitCode).isNotZero()
        assertThat(result.output).contains("다른 일개미가 돌고 있어요")
        assertThat(plist).hasContent(registered)
        assertThat(Files.readAllLines(launchctlCalls)).endsWith("bootout", "bootstrap")
    }

    @Test
    fun `an upgrade whose server never answers brings back the previous version`() {
        assertUpgradeIsRolledBack(brokenBy = "unstartable", message = "서버가 켜지지 않았어요")
    }

    @Test
    fun `an upgrade that cannot be registered brings back the previous version`() {
        assertUpgradeIsRolledBack(brokenBy = "unregistrable", message = "launchd에 등록하지 못했어요")
    }

    private fun assertUpgradeIsRolledBack(brokenBy: String, message: String) {
        install()
        Files.writeString(ilgaemiHome.resolve("app/previous-version"), "old")
        Files.writeString(plist, Files.readString(plist) + "<!-- previous registration -->\n")
        val registered = Files.readString(plist)
        publishBundle(brokenBy)

        val result = install()

        assertThat(result.exitCode).isNotZero()
        assertThat(result.output).contains(message, "이전 버전으로 되돌렸어요")
        assertThat(ilgaemiHome.resolve("app/previous-version")).exists()
        assertThat(ilgaemiHome.resolve("app/lib/$brokenBy")).doesNotExist()
        assertThat(ilgaemiHome.resolve("app.old")).doesNotExist()
        assertThat(plist).hasContent(registered)
        assertThat(Files.readAllLines(launchctlCalls)).endsWith("bootout", "bootstrap")
        assertThat(uninstall().exitCode).isZero()
    }

    private val plist: Path
        get() = home.resolve("Library/LaunchAgents/io.github.kitoha.ilgaemi.plist")

    private fun configurePort(port: Int) {
        Files.createDirectories(ilgaemiHome)
        Files.writeString(ilgaemiHome.resolve("config.yml"), "ilgaemi:\n  port: $port\n")
    }

    private fun publishBundle(marker: String? = null): Path {
        val bundle = Files.createDirectories(scratch.resolve("bundle/ilgaemi"))
        Files.createDirectories(bundle.resolve("bin"))
        Files.copy(
            repository.resolve("cli/ilgaemi"),
            bundle.resolve("bin/ilgaemi"),
            StandardCopyOption.COPY_ATTRIBUTES,
            StandardCopyOption.REPLACE_EXISTING,
        )
        Files.createDirectories(bundle.resolve("lib"))
        if (!Files.exists(bundle.resolve("lib/server.jar"))) Files.createFile(bundle.resolve("lib/server.jar"))
        marker?.let { Files.createFile(bundle.resolve("lib/$it")) }
        Files.createDirectories(bundle.resolve("runtime/bin"))
        executable(bundle.resolve("runtime/bin/java"), "#!/bin/sh\nexit 1\n")
        val releases = Files.createDirectories(scratch.resolve("releases"))
        val script = "tar -czf '$releases/ilgaemi-macos-arm64.tar.gz' -C '${bundle.parent}' ilgaemi && cd '$releases' && " +
            "(command -v shasum >/dev/null && shasum -a 256 ilgaemi-macos-arm64.tar.gz || sha256sum ilgaemi-macos-arm64.tar.gz) " +
            "> ilgaemi-macos-arm64.tar.gz.sha256"
        val packed = exec(listOf("sh", "-c", script))
        check(packed.exitCode == 0) { packed.output }
        return releases
    }

    private fun install(): Result = exec(listOf("bash", repository.resolve("scripts/install.sh").toString()))

    private fun uninstall(): Result = exec(listOf(home.resolve(".local/bin/ilgaemi").toString(), "uninstall"))

    private fun linkFolder(name: String, target: Path): Path {
        val folder = Files.createDirectories(ilgaemiHome.resolve("bin/$name"))
        Files.createSymbolicLink(folder.resolve("ilgaemi"), target)
        return folder
    }

    private fun executable(file: Path, content: String): Path {
        Files.writeString(file, content)
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwxr-xr-x"))
        return file
    }

    private data class Result(val exitCode: Int, val output: String)

    private fun exec(command: List<String>): Result {
        val builder = ProcessBuilder(command).redirectErrorStream(true)
        val environment = builder.environment()
        environment.keys.removeIf { it.startsWith("ILGAEMI_") || it == "ZDOTDIR" }
        environment.putAll(
            mapOf(
                "HOME" to home.toString(),
                "SHELL" to "/bin/zsh",
                "PATH" to "/usr/bin:/bin",
                "ILGAEMI_LAUNCHCTL" to launchctl.toString(),
                "ILGAEMI_DOWNLOAD_URL" to "file://${scratch.resolve("releases")}",
                "ILGAEMI_PLATFORM" to "macos-arm64",
                "ILGAEMI_NO_BROWSER" to "1",
                "ILGAEMI_START_TIMEOUT" to "5",
            ),
        )
        val process = builder.start()
        process.outputStream.close()
        val output = process.inputStream.readAllBytes().toString(Charsets.UTF_8)
        check(process.waitFor(60, TimeUnit.SECONDS)) { "command did not finish: $output" }
        return Result(process.exitValue(), output)
    }
}
