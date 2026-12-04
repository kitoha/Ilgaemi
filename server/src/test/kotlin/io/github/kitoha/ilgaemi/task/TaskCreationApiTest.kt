package io.github.kitoha.ilgaemi.task

import io.github.kitoha.ilgaemi.DirectorLogin.asDirector
import io.github.kitoha.ilgaemi.TaskFixtures
import io.github.kitoha.ilgaemi.api.internal.StreamHub
import io.github.kitoha.ilgaemi.vault.RecordFormat
import io.github.kitoha.ilgaemi.vault.TaskDocuments
import io.github.kitoha.ilgaemi.vault.TaskId
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.timeout
import org.mockito.Mockito.verify
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Executors
import kotlin.io.path.deleteRecursively
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class TaskCreationApiTest {

    @LocalServerPort
    var port: Int = 0

    @Autowired
    lateinit var objectMapper: ObjectMapper

    @Autowired
    lateinit var jdbcClient: JdbcClient

    @Autowired
    lateinit var documents: TaskDocuments

    @MockitoSpyBean
    lateinit var streamHub: StreamHub

    private val httpClient: HttpClient = HttpClient.newHttpClient()

    @BeforeEach
    @OptIn(kotlin.io.path.ExperimentalPathApi::class)
    fun reset() {
        vault.resolve("업무").deleteRecursively()
        listOf("task_deps", "tasks").forEach { jdbcClient.sql("delete from $it").update() }
    }

    @Test
    fun `a title alone creates a todo document with empty problem and criteria`() {
        val response = create("""{"title":"로그인 화면이 두 번 깜빡여요"}""")

        assertThat(response.statusCode()).isEqualTo(201)
        val task = json(response)["task"]
        assertThat(task["id"].stringValue()).isEqualTo("T01")
        assertThat(task["state"].stringValue()).isEqualTo("할 일")
        assertThat(task["title"].stringValue()).isEqualTo("로그인 화면이 두 번 깜빡여요")
        assertThat(task["docPath"].stringValue()).isEqualTo("업무/T01-로그인-화면이-두-번-깜빡여요.md")
        assertThat(Files.readString(vault.resolve(task["docPath"].stringValue())))
            .isEqualTo(TaskFixtures.document("created/title-only"))
        assertThat(jdbcClient.sql("select state from tasks where project_id = 'alpha' and id = 'T01'").query(String::class.java).single())
            .isEqualTo("할 일")
        verify(streamHub, timeout(2_000)).broadcast("task.updated", mapOf("taskId" to "T01", "projectId" to "alpha"))
    }

    @Test
    fun `description, role and deps go into the document without breaking its sections`() {
        writeTask("T07", "T07-앞-업무.md")
        val description = TaskFixtures.resource("vault/created/description.txt")

        val response = create(
            objectMapper.writeValueAsString(
                mapOf("title" to "  알림 재발송 ", "description" to description, "role" to " 백엔드 ", "deps" to listOf("T07", "T07")),
            ),
        )

        assertThat(response.statusCode()).isEqualTo(201)
        assertThat(Files.readString(vault.resolve("업무/T08-알림-재발송.md"))).isEqualTo(TaskFixtures.document("created/full"))
        val stored = documents.read("alpha", TaskId.of("T08"))!!.document
        assertThat(RecordFormat.check(stored).missing.map { it.name }).containsExactly("SOLUTION", "CONFIRMATION")
        assertThat(json(response)["task"]["deps"][0]["id"].stringValue()).isEqualTo("T07")
    }

    @Test
    fun `the next id follows the highest number anywhere in the task folder`() {
        writeTask("T03", "T03-a.md")
        writeTask("T09", "메모/어떤-이름.md")
        Files.writeString(vault.resolve("업무/깨진.md"), "---\nid: T41\n---\n")
        Files.writeString(vault.resolve("업무/T55-frontmatter-없음.md"), "# 메모\n")

        val response = create("""{"title":"다음"}""")

        assertThat(json(response)["task"]["id"].stringValue()).isEqualTo("T56")
    }

    @Test
    fun `an id another task still depends on is not handed out again`() {
        Files.createDirectories(vault.resolve("업무"))
        Files.writeString(vault.resolve("업무/T02-기다림.md"), TaskFixtures.task("T02", deps = listOf("T12")))

        assertThat(json(create("""{"title":"다음"}"""))["task"]["id"].stringValue()).isEqualTo("T13")
    }

    @Test
    fun `tasks created at the same time never share an id`() {
        val titles = (1..12).map { "같은 제목" }
        val ids = Executors.newVirtualThreadPerTaskExecutor().use { executor ->
            titles.map { executor.submit<String> { json(create("""{"title":"$it"}"""))["task"]["id"].stringValue() } }
                .map { it.get() }
        }

        assertThat(ids).doesNotHaveDuplicates().hasSize(12)
        assertThat(vault.resolve("업무").listDirectoryEntries().map { it.name.substringBefore('-') })
            .containsExactlyInAnyOrderElementsOf(ids)
    }

    @Test
    fun `title characters that cannot be in a file name stay only in the document`() {
        val title = "a/b: \"c\" <d>? e*|f\\\\g " + "가".repeat(100)
        val response = create(objectMapper.writeValueAsString(mapOf("title" to title)))

        assertThat(response.statusCode()).isEqualTo(201)
        val docPath = json(response)["task"]["docPath"].stringValue()
        assertThat(docPath).startsWith("업무/T01-a-b-c-d-e-f-g-가")
        assertThat(docPath.removePrefix("업무/").toByteArray().size).isLessThan(200)
        assertThat(json(response)["task"]["title"].stringValue()).isEqualTo(title.trim())
    }

    @Test
    fun `bad input is refused and nothing is written`() {
        val bodies = listOf(
            """{}""",
            """{"title":"  "}""",
            """{"title":"첫 줄\n둘째 줄"}""",
            """{"title":"${"가".repeat(201)}"}""",
            """{"title":"제목","role":"백\n엔드"}""",
            """{"title":"제목","deps":["X1"]}""",
            """{"title":"제목","deps":["T99"]}""",
        )

        bodies.forEach { body ->
            val response = create(body)
            assertThat(response.statusCode()).describedAs(body).isIn(400, 404)
        }
        assertThat(Files.exists(vault.resolve("업무"))).isFalse()
    }

    @Test
    fun `unknown projects and missing vaults answer with a problem`() {
        assertThat(json(create("""{"title":"제목"}""", project = "nope"))["type"].stringValue()).isEqualTo("/problems/unknown-project")
        assertThat(json(create("""{"title":"제목"}""", project = "typo"))["type"].stringValue()).isEqualTo("/problems/vault-unavailable")
    }

    @Test
    fun `only the director can create tasks`() {
        val hookToken = Files.readString(ilgaemiHome.resolve("hook-token")).trim()
        val anonymous = send(request("alpha", """{"title":"제목"}"""))
        val ant = send(request("alpha", """{"title":"제목"}""").header("Authorization", "Bearer $hookToken"))

        assertThat(anonymous.statusCode()).isEqualTo(401)
        assertThat(ant.statusCode()).isEqualTo(401)
        assertThat(Files.exists(vault.resolve("업무"))).isFalse()
    }

    private fun writeTask(id: String, fileName: String) {
        val file = vault.resolve("업무").resolve(fileName)
        Files.createDirectories(file.parent)
        Files.writeString(file, TaskFixtures.task(id))
    }

    private fun create(body: String, project: String = "alpha"): HttpResponse<String> =
        send(request(project, body).asDirector(port, ilgaemiHome))

    private fun request(project: String, body: String): HttpRequest.Builder =
        HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/api/projects/$project/tasks"))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body))

    private fun send(builder: HttpRequest.Builder): HttpResponse<String> =
        httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString())

    private fun json(response: HttpResponse<String>): JsonNode = objectMapper.readTree(response.body())

    companion object {
        private val scratch: Path = Files.createTempDirectory("ilgaemi-task-creation-test").toRealPath()
        private val ilgaemiHome: Path = Files.createDirectories(scratch.resolve(".ilgaemi"))
        private val vault: Path = Files.createDirectories(scratch.resolve("alpha/vault"))

        @JvmStatic
        @DynamicPropertySource
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("ilgaemi.home") { ilgaemiHome.toString() }
            registry.add("ilgaemi.db") { ilgaemiHome.resolve("ilgaemi.db").toString() }
            registry.add("ilgaemi.projects[0].name") { "alpha" }
            registry.add("ilgaemi.projects[0].root") { vault.parent.toString() }
            registry.add("ilgaemi.projects[0].vault") { vault.toString() }
            registry.add("ilgaemi.projects[1].name") { "typo" }
            registry.add("ilgaemi.projects[1].root") { scratch.resolve("typo").toString() }
            registry.add("ilgaemi.projects[1].vault") { scratch.resolve("typo/no-such-vault").toString() }
        }
    }
}
