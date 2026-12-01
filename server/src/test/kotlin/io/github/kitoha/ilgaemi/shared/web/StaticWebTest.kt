package io.github.kitoha.ilgaemi.shared.web

import io.github.kitoha.ilgaemi.IlgaemiApplication
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.io.TempDir
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.boot.info.BuildProperties
import org.springframework.boot.web.server.context.WebServerApplicationContext
import org.springframework.context.ConfigurableApplicationContext
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Path

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class StaticWebTest {

    private lateinit var context: ConfigurableApplicationContext
    private val client = HttpClient.newHttpClient()

    @BeforeAll
    fun startDaemon(@TempDir userHome: Path) {
        context = SpringApplicationBuilder(IlgaemiApplication::class.java)
            .run("--user.home=$userHome", "--ilgaemi.port=0")
    }

    @AfterAll
    fun stopDaemon() {
        context.close()
    }

    @Test
    fun `root serves the web app`() {
        val response = get("/")

        assertThat(response.statusCode()).isEqualTo(200)
        assertThat(response.headers().firstValue("Content-Type").orElse("")).startsWith("text/html")
        assertThat(response.body()).contains(WEB_APP_ROOT)
    }

    @Test
    fun `client routes serve the web app so that reloading works`() {
        val root = get("/").body()

        assertThat(get("/sessions").body()).isEqualTo(root)
        assertThat(get("/projects/ilgaemi/tasks/T09").body()).isEqualTo(root)
        assertThat(get("/auth-required").statusCode()).isEqualTo(200)
    }

    @Test
    fun `api, hooks and actuator paths are never answered with the web app`() {
        listOf("/api/unknown", "/api", "/hooks/stop", "/actuator/unknown").forEach { path ->
            val response = get(path)
            assertThat(response.statusCode()).`as`(path).isBetween(400, 499)
            assertThat(response.body()).`as`(path).doesNotContain(WEB_APP_ROOT)
        }
        assertThat(get("/actuator/health").statusCode()).isEqualTo(200)
    }

    @Test
    fun `missing files are not answered with the web app`() {
        assertThat(get("/assets/missing.js").statusCode()).isEqualTo(404)
        assertThat(get("/favicon.ico").statusCode()).isEqualTo(404)
    }

    @Test
    fun `index html and client routes must be revalidated on every load`() {
        listOf("/", "/index.html", "/sessions", "/projects/ilgaemi/tasks/T09").forEach { path ->
            val cacheControl = get(path).headers().firstValue("Cache-Control").orElse("")
            assertThat(cacheControl).`as`(path).contains("no-cache")
            assertThat(cacheControl).`as`(path).doesNotContain("max-age=3")
        }
    }

    @Test
    fun `hashed assets are cached for a long time`() {
        val assetPath = Regex("""(/assets/[^"']+)""").find(get("/").body())?.groupValues?.get(1)
        assertThat(assetPath).isNotNull()

        val cacheControl = get(assetPath!!).headers().firstValue("Cache-Control").orElse("")

        assertThat(cacheControl).contains("max-age=31536000").contains("immutable").contains("public")
    }

    @Test
    fun `build id is the same in the page and in the server`() {
        val serverBuildId = context.getBean(BuildProperties::class.java).get("buildId")
        val pageBuildId = Regex("""<meta name="ilgaemi-build-id" content="([^"]*)"""")
            .find(get("/").body())
            ?.groupValues
            ?.get(1)

        assertThat(serverBuildId).isNotBlank()
        assertThat(pageBuildId).isEqualTo(serverBuildId)
    }

    private fun get(path: String): HttpResponse<String> {
        val port = (context as WebServerApplicationContext).webServer!!.port
        val request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$path")).GET().build()
        return client.send(request, HttpResponse.BodyHandlers.ofString())
    }

    private companion object {
        const val WEB_APP_ROOT = """<div id="root">"""
    }
}
