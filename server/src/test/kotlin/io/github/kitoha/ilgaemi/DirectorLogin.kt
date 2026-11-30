package io.github.kitoha.ilgaemi

import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path

object DirectorLogin {

    private val client: HttpClient = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build()

    fun directorKey(ilgaemiHome: Path): String = Files.readString(ilgaemiHome.resolve("director-token")).trim()

    fun openUrl(port: Int, ilgaemiHome: Path, next: String? = null): String {
        val query = next?.let { "?next=" + java.net.URLEncoder.encode(it, Charsets.UTF_8) }.orEmpty()
        val response = client.send(
            HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/api/auth/open-url$query"))
                .header("Authorization", "Bearer ${directorKey(ilgaemiHome)}")
                .POST(HttpRequest.BodyPublishers.noBody())
                .build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        check(response.statusCode() == 200) { "open-url failed: ${response.statusCode()} ${response.body()}" }
        return checkNotNull(URL_FIELD.find(response.body())) { "no url in ${response.body()}" }.groupValues[1]
    }

    fun cookie(port: Int, ilgaemiHome: Path): String {
        val opened = client.send(
            HttpRequest.newBuilder(URI.create(openUrl(port, ilgaemiHome))).GET().build(),
            HttpResponse.BodyHandlers.discarding(),
        )
        val setCookie = opened.headers().firstValue("Set-Cookie").orElseThrow { IllegalStateException("no cookie issued") }
        return setCookie.substringBefore(';')
    }

    fun origin(port: Int): String = "http://127.0.0.1:$port"

    fun HttpRequest.Builder.asDirector(port: Int, ilgaemiHome: Path): HttpRequest.Builder =
        header("Cookie", cookie(port, ilgaemiHome)).header("Origin", origin(port))

    private val URL_FIELD = Regex("\"url\"\\s*:\\s*\"([^\"]+)\"")
}
