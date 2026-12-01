package io.github.kitoha.ilgaemi.api

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.node.ObjectNode
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class OpenApiExportTest {

    @LocalServerPort
    var port: Int = 0

    @Autowired
    lateinit var objectMapper: ObjectMapper

    @Test
    fun `the generated spec describes the api and is written for the web client`() {
        val response = HttpClient.newHttpClient().send(
            HttpRequest.newBuilder(URI("http://127.0.0.1:$port/v3/api-docs")).GET().build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertThat(response.statusCode()).isEqualTo(200)

        val spec = objectMapper.readTree(response.body())
        assertThat(spec.get("openapi").asString()).startsWith("3.")
        assertThat(spec.get("paths").propertyNames()).contains("/api/sessions")

        (spec as ObjectNode).remove("servers")
        val pretty = objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(sorted(spec)) + "\n"
        val target = webApiDirectory().resolve("openapi.json")
        if (!Files.exists(target) || Files.readString(target) != pretty) {
            Files.writeString(target, pretty)
        }
    }

    private fun sorted(node: tools.jackson.databind.JsonNode): tools.jackson.databind.JsonNode {
        if (node.isObject) {
            val result = objectMapper.createObjectNode()
            node.propertyNames().asSequence().sorted().forEach { result.set(it, sorted(node.get(it))) }
            return result
        }
        if (node.isArray) {
            val result = objectMapper.createArrayNode()
            node.forEach { result.add(sorted(it)) }
            return result
        }
        return node
    }

    private fun webApiDirectory(): Path {
        var directory: Path = Path.of("").toAbsolutePath()
        while (!Files.isDirectory(directory.resolve("web/src/api"))) {
            directory = directory.parent ?: error("web/src/api not found")
        }
        return directory.resolve("web/src/api")
    }

    companion object {
        private val ilgaemiHome: Path = Files.createTempDirectory("ilgaemi-openapi-test").resolve(".ilgaemi")

        @JvmStatic
        @DynamicPropertySource
        fun properties(registry: DynamicPropertyRegistry) {
            Files.createDirectories(ilgaemiHome)
            registry.add("ilgaemi.home") { ilgaemiHome.toString() }
            registry.add("ilgaemi.db") { ilgaemiHome.resolve("ilgaemi.db").toString() }
        }
    }
}
