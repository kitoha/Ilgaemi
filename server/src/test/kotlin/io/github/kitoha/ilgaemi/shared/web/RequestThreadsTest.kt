package io.github.kitoha.ilgaemi.shared.web

import io.github.kitoha.ilgaemi.IlgaemiApplication
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.io.TempDir
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.boot.tomcat.TomcatWebServer
import org.springframework.boot.web.server.context.WebServerApplicationContext
import org.springframework.context.ConfigurableApplicationContext
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RequestThreadsTest {

    private lateinit var context: ConfigurableApplicationContext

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
    fun `requests run on platform threads so that class loading cannot pin every carrier at startup`() {
        val webServer = (context as WebServerApplicationContext).webServer as TomcatWebServer
        val executor = webServer.tomcat.connector.protocolHandler.executor
        val ranOnVirtualThread = CompletableFuture<Boolean>()

        executor.execute { ranOnVirtualThread.complete(Thread.currentThread().isVirtual) }

        assertThat(ranOnVirtualThread.get(5, TimeUnit.SECONDS)).isFalse()
    }
}
