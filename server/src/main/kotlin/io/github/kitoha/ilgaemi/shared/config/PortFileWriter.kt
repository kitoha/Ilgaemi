package io.github.kitoha.ilgaemi.shared.config

import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.boot.web.server.context.WebServerApplicationContext
import org.springframework.context.event.ContextClosedEvent
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Component
import java.nio.file.Files
import java.nio.file.StandardCopyOption

@Component
class PortFileWriter(private val properties: IlgaemiProperties) {

    @EventListener
    fun writePortWhenReady(event: ApplicationReadyEvent) {
        val webServerContext = event.applicationContext as? WebServerApplicationContext ?: return
        val port = webServerContext.webServer?.port ?: return
        writtenPort = port
        val portFile = properties.portFile
        Files.createDirectories(portFile.parent)
        val tempFile = Files.createTempFile(portFile.parent, ".port", ".ilgaemi-tmp")
        Files.writeString(tempFile, port.toString())
        Files.move(tempFile, portFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    @EventListener
    fun removePortFileOnShutdown(event: ContextClosedEvent) {
        if (event.applicationContext !is WebServerApplicationContext) return
        val port = writtenPort ?: return
        val portFile = properties.portFile
        val stillOurs = runCatching { Files.readString(portFile).trim() == port.toString() }.getOrDefault(false)
        if (stillOurs) Files.deleteIfExists(portFile)
    }

    @Volatile
    private var writtenPort: Int? = null
}
