package io.github.kitoha.ilgaemi.api

import io.github.kitoha.ilgaemi.DirectorLogin.asDirector
import io.github.kitoha.ilgaemi.TaskFixtures
import io.github.kitoha.ilgaemi.shared.auth.HookToken
import io.github.kitoha.ilgaemi.shared.config.ConfigReloader
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ProjectRegistrationApiTest {

    @LocalServerPort
    var port: Int = 0

    @Autowired
    lateinit var hookToken: HookToken

    @Autowired
    lateinit var reloader: ConfigReloader

    private val mapper = JsonMapper.builder().build()
    private val httpClient = HttpClient.newHttpClient()

    private lateinit var workspace: Path
    private lateinit var original: String

    @BeforeEach
    fun freshProjects() {
        workspace = Files.createTempDirectory(scratch, "case")
        val existing = repository("existing-$workspaceSuffix")
        original = TaskFixtures.resource("config/registered-before.yml")
            .replace("{{root}}", existing.toString())
            .replace("{{vault}}", existing.resolve("vault").toString())
        Files.writeString(configFile, original)
        reloader.checkNow()
    }

    private val workspaceSuffix: String get() = workspace.fileName.toString()

    private fun repository(name: String): Path {
        val root = Files.createDirectories(workspace.resolve(name))
        Files.createDirectories(root.resolve(".git/info"))
        Files.writeString(root.resolve(".git/HEAD"), "ref: refs/heads/main\n")
        return root.toRealPath()
    }

    private fun send(method: String, path: String, body: Any? = null): Pair<Int, JsonNode> {
        val publisher = body?.let { HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(it)) }
            ?: HttpRequest.BodyPublishers.noBody()
        val response = httpClient.send(
            HttpRequest.newBuilder(URI("http://127.0.0.1:$port$path"))
                .asDirector(port, ilgaemiHome)
                .header("Content-Type", "application/json")
                .method(method, publisher)
                .build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        return response.statusCode() to mapper.readTree(response.body())
    }

    private fun register(body: Map<String, Any>) = send("POST", "/api/projects", body)

    private fun registeredNames(): List<String> = send("GET", "/api/setup").second["projects"].toList().map { it["name"].asString() }

    @Test
    fun `registering writes the config file, creates the vault and takes effect at once`() {
        val root = repository("shop")
        val vault = root.resolve("ilgaemi")

        val (status, body) = register(
            mapOf(
                "root" to root.toString(),
                "vault" to vault.toString(),
                "verify" to mapOf("fast" to listOf("pnpm", "test"), "full" to listOf("pnpm", "build")),
                "excludeFromGit" to true,
            ),
        )

        assertThat(status).isEqualTo(201)
        assertThat(body["name"].asString()).isEqualTo("shop")
        assertThat(body["vaultCreated"].asBoolean()).isTrue()
        assertThat(body["excludedFromGit"].asBoolean()).isTrue()
        assertThat(Files.readString(configFile)).startsWith(original).contains("shop")
        assertThat(vault.resolve("00_개요.md")).content().contains("## 목표", "## 자율 범위")
        listOf("설계", "업무", "일지", "회의").forEach { assertThat(vault.resolve(it)).isDirectory() }
        assertThat(root.resolve(".git/info/exclude")).content().isEqualTo("/ilgaemi/\n")
        val setup = send("GET", "/api/setup").second
        assertThat(setup["config"]["error"].isNull).isTrue()
        assertThat(setup["projects"].toList().map { it["name"].asString() }).containsExactly("existing", "shop")
        assertThat(setup["projects"][1]["verify"]["fast"].toString()).isEqualTo("[\"pnpm\",\"test\"]")
        assertThat(send("GET", "/api/projects/shop/tasks").first).isEqualTo(200)
    }

    @Test
    fun `a vault with files in it is left as it is and nothing is excluded unless asked`() {
        val root = repository("notes-app")
        val vault = Files.createDirectories(workspace.resolve("notes"))
        Files.writeString(vault.resolve("memo.md"), "메모")

        val (status, body) = register(mapOf("root" to root.toString(), "vault" to vault.toString()))

        assertThat(status).isEqualTo(201)
        assertThat(body["vaultCreated"].asBoolean()).isFalse()
        assertThat(body["excludedFromGit"].asBoolean()).isFalse()
        assertThat(vault.resolve("업무")).doesNotExist()
        assertThat(root.resolve(".git/info/exclude")).doesNotExist()
    }

    @Test
    fun `a folder that is not a git repository is refused with the command to run and nothing changes`() {
        val root = Files.createDirectories(workspace.resolve("it's plain")).toRealPath()

        val (status, body) = register(mapOf("root" to root.toString(), "vault" to root.resolve("ilgaemi").toString()))

        assertThat(status).isEqualTo(409)
        assertThat(body["type"].asString()).isEqualTo("/problems/not-a-git-repository")
        assertThat(body["detail"].asString()).contains("git 저장소가 아니에요")
        assertThat(body["command"].asString()).isEqualTo("git init '${root.toString().replace("'", "'\\''")}'")
        assertThat(root.resolve(".git")).doesNotExist()
        assertThat(root.resolve("ilgaemi")).doesNotExist()
        assertThat(Files.readString(configFile)).isEqualTo(original)
    }

    @Test
    fun `a subfolder of a repository and a linked worktree are refused before registering`() {
        val outer = repository("outer")
        val inner = Files.createDirectories(outer.resolve("inner"))
        val linked = Files.createDirectories(workspace.resolve("linked"))
        Files.writeString(linked.resolve(".git"), "gitdir: ${outer.resolve(".git/worktrees/linked")}\n")

        val sub = register(mapOf("root" to inner.toString(), "vault" to workspace.resolve("v1").toString()))
        val worktree = register(mapOf("root" to linked.toString(), "vault" to workspace.resolve("v2").toString()))

        assertThat(sub.first).isEqualTo(409)
        assertThat(sub.second["repository"].asString()).isEqualTo(outer.toString())
        assertThat(worktree.first).isEqualTo(409)
        assertThat(worktree.second["type"].asString()).isEqualTo("/problems/unsupported-git-folder")
        assertThat(registeredNames()).containsExactly("existing")
    }

    @Test
    fun `a folder can be checked before registering`() {
        val plain = Files.createDirectories(workspace.resolve("existing")).toRealPath()

        val (status, body) = send("GET", "/api/project-folders?path=${URLEncoder.encode(plain.toString(), Charsets.UTF_8)}")

        assertThat(status).isEqualTo(200)
        assertThat(body["path"].asString()).isEqualTo(plain.toString())
        assertThat(body["suggestedName"].asString()).isEqualTo("existing-2")
        assertThat(body["registeredAs"].isNull).isTrue()
        assertThat(body["gitProblem"]["command"].asString()).startsWith("git init ")
    }

    @Test
    fun `duplicates and unusable input are refused and nothing changes`() {
        val root = repository("app")
        val registeredRoot = send("GET", "/api/setup").second["projects"][0]["root"].asString()
        val registeredVault = send("GET", "/api/setup").second["projects"][0]["vault"].asString()
        val vault = workspace.resolve("vault").toString()
        val cases = listOf(
            mapOf("name" to "existing", "root" to root.toString(), "vault" to vault) to 409,
            mapOf("root" to registeredRoot, "vault" to vault) to 409,
            mapOf("root" to root.toString(), "vault" to registeredVault) to 409,
            mapOf("root" to "relative/path", "vault" to vault) to 400,
            mapOf("root" to root.toString()) to 400,
            mapOf("root" to workspace.resolve("missing").toString(), "vault" to vault) to 400,
            mapOf("root" to root.toString(), "vault" to root.toString()) to 400,
            mapOf("root" to root.toString(), "vault" to workspace.toString()) to 400,
            mapOf("name" to "a/b", "root" to root.toString(), "vault" to vault) to 400,
            mapOf("root" to root.toString(), "vault" to vault, "verify" to mapOf("fast" to listOf(" "))) to 400,
        )

        cases.forEach { (request, expected) ->
            assertThat(register(request).first).describedAs("request: %s", request).isEqualTo(expected)
        }

        assertThat(Files.readString(configFile)).isEqualTo(original)
        assertThat(workspace.resolve("vault")).doesNotExist()
    }

    @Test
    fun `folders opened with claude code are offered with their registration and git state`() {
        val app = repository("opened-app")
        val plain = Files.createDirectories(workspace.resolve("opened-plain")).toRealPath()
        val linked = Files.createDirectories(workspace.resolve("opened-linked")).toRealPath()
        Files.writeString(linked.resolve(".git"), "gitdir: ${app.resolve(".git/worktrees/linked")}\n")
        listOf(app, plain, linked).forEach { opened ->
            val entry = claudeProjects.resolve(opened.toString().replace(Regex("[^A-Za-z0-9]"), "-"))
            Files.createDirectories(entry)
        }

        val (status, body) = send("GET", "/api/project-candidates")

        assertThat(status).isEqualTo(200)
        val byPath = body.toList().associateBy { it["path"].asString() }
        assertThat(byPath.keys).contains(app.toString(), plain.toString()).doesNotContain(linked.toString())
        assertThat(byPath.getValue(app.toString())["suggestedName"].asString()).isEqualTo("opened-app")
        assertThat(byPath.getValue(app.toString())["gitProblem"].isNull).isTrue()
        assertThat(byPath.getValue(plain.toString())["gitProblem"]["command"].asString()).isEqualTo("git init '$plain'")
    }

    @Test
    fun `checking a folder suggests check commands without running them`() {
        val root = repository("with-checks")
        Files.writeString(root.resolve("gradlew"), "#!/bin/sh\ntouch ran-by-mistake\n")

        val (_, body) = send("GET", "/api/project-folders?path=${URLEncoder.encode(root.toString(), Charsets.UTF_8)}")

        assertThat(body["checks"][0]["tool"].asString()).isEqualTo("gradle")
        assertThat(body["checks"][0]["fast"].toString()).isEqualTo("[\"./gradlew\",\"test\",\"--no-daemon\"]")
        assertThat(root.resolve("ran-by-mistake")).doesNotExist()
    }

    private fun registeredWithNewVault(name: String): Path {
        val root = repository(name)
        val vault = workspace.resolve("$name-vault")
        assertThat(register(mapOf("root" to root.toString(), "vault" to vault.toString())).first).isEqualTo(201)
        return vault
    }

    @Test
    fun `a new vault gets the direction draft task and shows it on the board`() {
        val vault = registeredWithNewVault("first-day")

        val document = vault.resolve("업무/T01-방향-문서-초안.md")
        assertThat(document).content().contains("state: 할 일", "## 완료 기준", "README와 코드를 읽고 `00_개요.md`")
        val (status, direction) = send("GET", "/api/projects/first-day/direction-task")
        assertThat(status).isEqualTo(200)
        assertThat(direction["taskId"].asString()).isEqualTo("T01")
        assertThat(direction["answered"].asBoolean()).isFalse()
        val task = send("GET", "/api/tasks/T01?project=first-day")
        assertThat(task.first).isEqualTo(200)
    }

    @Test
    fun `the director's three answers go into the problem section and can be corrected`() {
        val vault = registeredWithNewVault("answers")
        val path = "/api/projects/answers/direction-task"
        send("PUT", path, mapOf("building" to "처음 답", "mustKeep" to "처음 규칙", "mustNotDo" to "처음 금지"))

        val (status, body) = send(
            "PUT",
            path,
            mapOf("building" to "동네 가게의 주문 앱\n두 번째 줄\n\n## 제목처럼 보이는 줄", "mustKeep" to "결제 정보는 저장하지 않기"),
        )

        assertThat(status).isEqualTo(200)
        assertThat(body["answered"].asBoolean()).isTrue()
        assertThat(vault.resolve("업무/T01-방향-문서-초안.md")).content().isEqualTo(TaskFixtures.resource("vault/direction/answered.md"))
    }

    @Test
    fun `correcting answers keeps what the director wrote below them`() {
        val vault = registeredWithNewVault("noted")
        val path = "/api/projects/noted/direction-task"
        val document = vault.resolve("업무/T01-방향-문서-초안.md")
        Files.writeString(document, TaskFixtures.resource("vault/direction/noted.md"))

        val (status, _) = send("PUT", path, mapOf("building" to "예약 앱", "mustNotDo" to "회원 가입"))

        assertThat(status).isEqualTo(200)
        assertThat(document).content().isEqualTo(TaskFixtures.resource("vault/direction/noted-reanswered.md"))
    }

    @Test
    fun `answers are refused once the task has started, or without a first answer, or without the task`() {
        val vault = registeredWithNewVault("started")
        val path = "/api/projects/started/direction-task"
        val document = vault.resolve("업무/T01-방향-문서-초안.md")

        assertThat(send("PUT", path, mapOf("mustKeep" to "규칙만")).first).isEqualTo(400)
        Files.writeString(document, Files.readString(document).replace("state: 할 일", "state: 진행 중"))
        assertThat(send("PUT", path, mapOf("building" to "늦은 답")).first).isEqualTo(409)
        assertThat(document).content().doesNotContain("늦은 답")
        val existingVault = send("PUT", "/api/projects/existing/direction-task", mapOf("building" to "답"))
        assertThat(existingVault.first).isIn(404, 409)
        assertThat(send("GET", "/api/projects/nope/direction-task").first).isEqualTo(404)
    }

    @Test
    fun `a vault that already has files gets no task`() {
        val root = repository("has-notes")
        val vault = Files.createDirectories(workspace.resolve("has-notes-vault"))
        Files.writeString(vault.resolve("memo.md"), "메모")
        register(mapOf("root" to root.toString(), "vault" to vault.toString()))

        val (status, body) = send("GET", "/api/projects/has-notes/direction-task")

        assertThat(status).isEqualTo(404)
        assertThat(body["type"].asString()).isEqualTo("/problems/no-direction-task")
    }

    @Test
    fun `updating changes only the given values and keeps the rest of the file`() {
        val root = send("GET", "/api/setup").second["projects"][0]["root"].asString()
        val newVault = workspace.resolve("moved-vault")

        val (status, body) = send(
            "PUT",
            "/api/projects/existing",
            mapOf("root" to root, "vault" to newVault.toString(), "verify" to mapOf("fast" to listOf("true"), "full" to listOf("make"))),
        )

        assertThat(status).isEqualTo(200)
        assertThat(body["vaultCreated"].asBoolean()).isTrue()
        val written = Files.readString(configFile)
        assertThat(written).contains("# 포트는 그대로", "name: existing   # 첫 프로젝트", "JAVA_HOME: /opt/jdk", "full: [\"make\"]")
        assertThat(written).contains("vault: \"$newVault\"", "root: $root\n", "fast: [\"true\"]")
        assertThat(send("GET", "/api/setup").second["projects"][0]["vault"].asString()).isEqualTo(newVault.toString())
    }

    @Test
    fun `updating an unknown project is not found`() {
        val (status, body) = send("PUT", "/api/projects/nope", mapOf("root" to "/tmp", "vault" to "/tmp/v"))

        assertThat(status).isEqualTo(404)
        assertThat(body["type"].asString()).isEqualTo("/problems/unknown-project")
    }

    @Test
    fun `a config file that cannot be edited safely is reported and left alone`() {
        val broken = "ilgaemi: [broken\n"
        Files.writeString(configFile, broken)
        val root = repository("app")

        val (status, body) = register(mapOf("root" to root.toString(), "vault" to workspace.resolve("vault").toString()))

        assertThat(status).isEqualTo(409)
        assertThat(body["type"].asString()).isEqualTo("/problems/config-not-editable")
        assertThat(Files.readString(configFile)).isEqualTo(broken)
        assertThat(workspace.resolve("vault")).doesNotExist()
    }

    @Test
    fun `the hook token cannot register a project`() {
        val response = httpClient.send(
            HttpRequest.newBuilder(URI("http://127.0.0.1:$port/api/projects"))
                .header("Authorization", "Bearer ${hookToken.value()}")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{}"))
                .build(),
            HttpResponse.BodyHandlers.ofString(),
        )

        assertThat(response.statusCode()).isEqualTo(401)
    }

    companion object {
        private val scratch: Path = Files.createTempDirectory("ilgaemi-registration-test").toRealPath()
        private val ilgaemiHome: Path = Files.createDirectories(scratch.resolve("home"))
        private val configFile: Path = scratch.resolve("config.yml")
        private val claudeProjects: Path = scratch.resolve("claude/projects")

        @JvmStatic
        @DynamicPropertySource
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("ilgaemi.home") { ilgaemiHome.toString() }
            registry.add("ilgaemi.db") { ilgaemiHome.resolve("ilgaemi.db").toString() }
            registry.add("ilgaemi.claude-settings") { scratch.resolve("claude/settings.json").toString() }
            registry.add("ilgaemi.config-file") { configFile.toString() }
            registry.add("ilgaemi.claude-projects") { claudeProjects.toString() }
            registry.add("ilgaemi.setup.watch-interval") { "1h" }
        }
    }
}
