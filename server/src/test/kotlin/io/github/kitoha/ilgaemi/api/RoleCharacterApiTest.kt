package io.github.kitoha.ilgaemi.api

import io.github.kitoha.ilgaemi.DirectorLogin.asDirector
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class RoleCharacterApiTest {

    @LocalServerPort
    var port: Int = 0

    @Autowired
    lateinit var objectMapper: ObjectMapper

    @Autowired
    lateinit var jdbcClient: JdbcClient

    private val httpClient: HttpClient = HttpClient.newHttpClient()

    @BeforeEach
    fun reset() {
        jdbcClient.sql("delete from role_characters").update()
        jdbcClient.sql("delete from sessions").update()
    }

    @Test
    fun `with no roles the list is empty and offers the three animals`() {
        val body = json(get())

        assertThat(body["options"].items().map { it.stringValue() }).containsExactly("cat", "penguin", "shiba")
        assertThat(body["roles"].items()).isEmpty()
    }

    @Test
    fun `roles seen in sessions get animals in the order they first appeared and are pending`() {
        session("s1", "백엔드", startedAt = 100)
        session("s2", "프런트", startedAt = 200)
        session("s3", "인프라", startedAt = 300)
        session("s4", "검토", startedAt = 400)
        session("s5", "백엔드", startedAt = 500)

        val roles = json(get())["roles"].items().associateBy { it.text("role") }

        assertThat(roles.keys).containsExactlyInAnyOrder("백엔드", "프런트", "인프라", "검토")
        assertThat(roles.getValue("백엔드").text("character")).isEqualTo("cat")
        assertThat(roles.getValue("프런트").text("character")).isEqualTo("penguin")
        assertThat(roles.getValue("인프라").text("character")).isEqualTo("shiba")
        assertThat(roles.getValue("검토").text("character")).isEqualTo("cat")
        assertThat(roles.values).allSatisfy { role ->
            assertThat(role.text("projectId")).isEqualTo(PROJECT)
            assertThat(role.get("pending").asBoolean()).isTrue()
            assertThat(role.get("chosen").asBoolean()).isFalse()
        }
    }

    @Test
    fun `choosing an animal keeps it and the role is no longer pending`() {
        session("s1", "백엔드", startedAt = 100)

        val response = put(decisions(Triple(PROJECT, "백엔드", "shiba")))

        assertThat(response.statusCode()).isEqualTo(200)
        val role = json(response)["roles"].items().single()
        assertThat(role.text("character")).isEqualTo("shiba")
        assertThat(role.get("chosen").asBoolean()).isTrue()
        assertThat(role.get("pending").asBoolean()).isFalse()
        assertThat(json(get())["roles"].items().single().text("character")).isEqualTo("shiba")
    }

    @Test
    fun `dismissing without a choice keeps the default animal and stops asking`() {
        session("s1", "백엔드", startedAt = 100)
        session("s2", "프런트", startedAt = 200)

        put(decisions(Triple(PROJECT, "백엔드", null), Triple(PROJECT, "프런트", null)))

        val roles = json(get())["roles"].items().associateBy { it.text("role") }
        assertThat(roles.getValue("백엔드").text("character")).isEqualTo("cat")
        assertThat(roles.getValue("프런트").text("character")).isEqualTo("penguin")
        assertThat(roles.values).allSatisfy { role ->
            assertThat(role.get("pending").asBoolean()).isFalse()
            assertThat(role.get("chosen").asBoolean()).isFalse()
        }
    }

    @Test
    fun `a later role does not shift the animals of roles already seen`() {
        session("s1", "백엔드", startedAt = 100)
        session("s2", "프런트", startedAt = 200)
        val before = json(get())["roles"].items().associate { it.text("role") to it.text("character") }

        session("s3", "문서", startedAt = 300)
        val after = json(get())["roles"].items().associate { it.text("role") to it.text("character") }

        assertThat(after).containsAllEntriesOf(before)
        assertThat(after.getValue("문서")).isEqualTo("shiba")
    }

    @Test
    fun `an unknown animal, an unknown project and an empty request are refused`() {
        session("s1", "백엔드", startedAt = 100)

        val ant = put(decisions(Triple(PROJECT, "백엔드", "ant")))
        val project = put(decisions(Triple("nope", "백엔드", "cat")))
        val empty = put(decisions())

        listOf(ant, project, empty).forEach { response ->
            assertThat(response.statusCode()).isEqualTo(400)
            assertThat(json(response)["type"].stringValue()).isEqualTo("/problems/invalid-request")
        }
        assertThat(jdbcClient.sql("select count(*) from role_characters").query(Int::class.java).single()).isZero()
    }

    @Test
    fun `without the director cookie the list and the choice are refused`() {
        val list = httpClient.send(HttpRequest.newBuilder(uri()).GET().build(), HttpResponse.BodyHandlers.ofString())
        val choice = httpClient.send(
            HttpRequest.newBuilder(uri())
                .header("Content-Type", "application/json")
                .header("Origin", "http://127.0.0.1:$port")
                .PUT(HttpRequest.BodyPublishers.ofString(decisions(Triple(PROJECT, "백엔드", "cat"))))
                .build(),
            HttpResponse.BodyHandlers.ofString(),
        )

        assertThat(list.statusCode()).isEqualTo(401)
        assertThat(choice.statusCode()).isEqualTo(401)
    }

    private fun session(id: String, role: String, startedAt: Long) {
        jdbcClient.sql(
            "insert into sessions (id, project_id, cwd, state, role, started_at, last_event_at) " +
                "values (:id, :project, '/x', 'ended', :role, :at, :at)",
        ).param("id", id).param("project", PROJECT).param("role", role).param("at", startedAt).update()
    }

    private fun decisions(vararg entries: Triple<String, String, String?>): String =
        objectMapper.writeValueAsString(
            mapOf("decisions" to entries.map { (project, role, character) -> mapOf("projectId" to project, "role" to role, "character" to character) }),
        )

    private fun get(): HttpResponse<String> =
        httpClient.send(HttpRequest.newBuilder(uri()).asDirector(port, ilgaemiHome).GET().build(), HttpResponse.BodyHandlers.ofString())

    private fun put(body: String): HttpResponse<String> =
        httpClient.send(
            HttpRequest.newBuilder(uri())
                .asDirector(port, ilgaemiHome)
                .header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(body))
                .build(),
            HttpResponse.BodyHandlers.ofString(),
        )

    private fun uri(): URI = URI.create("http://127.0.0.1:$port/api/role-characters")

    private fun json(response: HttpResponse<String>): JsonNode = objectMapper.readTree(response.body())

    private fun JsonNode.items(): List<JsonNode> = this.toList()

    private fun JsonNode.text(field: String): String = get(field).stringValue()

    companion object {
        private const val PROJECT = "sample"
        private val scratch: Path = Files.createTempDirectory("ilgaemi-role-characters-test").toRealPath()
        private val ilgaemiHome: Path = Files.createDirectories(scratch.resolve(".ilgaemi"))
        private val projectRoot: Path = Files.createDirectories(scratch.resolve("project"))

        @JvmStatic
        @DynamicPropertySource
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("ilgaemi.home") { ilgaemiHome.toString() }
            registry.add("ilgaemi.db") { ilgaemiHome.resolve("ilgaemi.db").toString() }
            registry.add("ilgaemi.projects[0].name") { PROJECT }
            registry.add("ilgaemi.projects[0].root") { projectRoot.toString() }
            registry.add("ilgaemi.projects[0].vault") { Files.createDirectories(projectRoot.resolve("vault")).toString() }
        }
    }
}
