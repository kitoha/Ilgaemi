package io.github.kitoha.ilgaemi.api.internal

import io.github.kitoha.ilgaemi.shared.auth.DirectorToken
import io.github.kitoha.ilgaemi.shared.config.IlgaemiProperties
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter
import tools.jackson.databind.ObjectMapper

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
class RequestGuardFilter(
    private val directorToken: DirectorToken,
    private val directorSessions: DirectorSessions,
    private val objectMapper: ObjectMapper,
    properties: IlgaemiProperties,
) : OncePerRequestFilter() {

    private val extraOrigins: Set<String> = properties.allowedOrigins.map { it.trimEnd('/') }.toSet()

    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        val ownOrigin = "http://$LOOPBACK:${request.localPort}"
        val origin = request.getHeader(HttpHeaders.ORIGIN)
        when {
            !ownOrigin.endsWith("//${request.getHeader(HttpHeaders.HOST)}") ->
                refuse(response, HttpStatus.FORBIDDEN, FORBIDDEN_HOST, "일개미는 $ownOrigin 주소로만 받아요")
            origin != null && origin != ownOrigin && origin !in extraOrigins ->
                refuse(response, HttpStatus.FORBIDDEN, FORBIDDEN_ORIGIN, "다른 사이트에서 보낸 요청은 받지 않아요")
            isDirectorPath(request) -> guardDirector(request, response, chain, origin)
            else -> chain.doFilter(request, response)
        }
    }

    private fun guardDirector(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain, origin: String?) {
        when {
            directorToken.matches(request.getHeader(HttpHeaders.AUTHORIZATION)) -> chain.doFilter(request, response)
            !directorSessions.isValid(directorCookie(request)) ->
                refuse(response, HttpStatus.UNAUTHORIZED, UNAUTHORIZED, "디렉터 인증이 필요해요. ilgaemi open으로 화면을 다시 열어 주세요")
            request.method !in READ_METHODS && origin == null ->
                refuse(response, HttpStatus.FORBIDDEN, FORBIDDEN_ORIGIN, "화면에서 보낸 요청에는 Origin이 있어야 해요")
            else -> chain.doFilter(request, response)
        }
    }

    private fun isDirectorPath(request: HttpServletRequest): Boolean {
        val path = request.servletPath + request.pathInfo.orEmpty()
        val underApi = path == API || path.startsWith("$API/")
        return underApi && OPEN_API_PREFIXES.none { path == it || path.startsWith("$it/") }
    }

    private fun directorCookie(request: HttpServletRequest): String? =
        request.cookies?.firstOrNull { it.name == DirectorSessions.COOKIE_NAME }?.value

    private fun refuse(response: HttpServletResponse, status: HttpStatus, type: String, detail: String) {
        response.status = status.value()
        response.contentType = MediaType.APPLICATION_PROBLEM_JSON_VALUE
        response.characterEncoding = Charsets.UTF_8.name()
        response.writer.write(
            objectMapper.writeValueAsString(
                mapOf("type" to type, "title" to status.reasonPhrase, "status" to status.value(), "detail" to detail),
            ),
        )
    }

    private companion object {
        const val LOOPBACK = "127.0.0.1"
        const val API = "/api"
        val OPEN_API_PREFIXES = listOf("/api/ant", "/api/auth/open")
        val READ_METHODS = setOf("GET", "HEAD", "OPTIONS")
        const val UNAUTHORIZED = "/problems/unauthorized"
        const val FORBIDDEN_HOST = "/problems/forbidden-host"
        const val FORBIDDEN_ORIGIN = "/problems/forbidden-origin"
    }
}
