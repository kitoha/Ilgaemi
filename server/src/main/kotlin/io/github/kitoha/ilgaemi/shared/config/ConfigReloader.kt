package io.github.kitoha.ilgaemi.shared.config

import org.slf4j.LoggerFactory
import org.springframework.beans.factory.DisposableBean
import org.springframework.beans.factory.InitializingBean
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.context.properties.bind.Bindable
import org.springframework.boot.context.properties.bind.Binder
import org.springframework.boot.context.properties.source.ConfigurationPropertySources
import org.springframework.boot.env.YamlPropertySourceLoader
import org.springframework.context.ApplicationEventPublisher
import org.springframework.core.io.ByteArrayResource
import org.springframework.stereotype.Component
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.security.MessageDigest
import java.time.Duration
import java.util.HexFormat

@Component
class ConfigReloader(
    private val properties: IlgaemiProperties,
    private val activeConfig: ActiveConfig,
    private val projectTableSync: ProjectTableSync,
    private val events: ApplicationEventPublisher,
    @Value("\${ilgaemi.config-file:\${user.home}/.ilgaemi/config.yml}") val configFile: Path,
    @Value("\${ilgaemi.user-home}") private val userHome: Path,
    @Value("\${ilgaemi.setup.watch-interval:1s}") private val interval: Duration,
) : InitializingBean, DisposableBean {

    private data class Reloaded(
        val port: Int? = null,
        val db: Path? = null,
        val env: Map<String, String> = emptyMap(),
        val projects: List<IlgaemiProperties.Project> = emptyList(),
        val notifications: IlgaemiProperties.Notifications = IlgaemiProperties.Notifications(),
    )

    private var poller: FixedDelayPoller? = null
    private var lastModified: FileTime? = null
    private var lastHash: String? = null

    override fun afterPropertiesSet() {
        readFile()?.let { (modified, bytes) ->
            lastModified = modified
            lastHash = hashOf(bytes)
        }
        poller = FixedDelayPoller("config-reload", interval, ::checkNow)
    }

    override fun destroy() {
        poller?.close()
    }

    @Synchronized
    fun checkNow() {
        val modified = runCatching { Files.getLastModifiedTime(configFile) }.getOrNull() ?: return
        if (modified == lastModified) return
        val (_, bytes) = readFile() ?: return
        lastModified = modified
        val hash = hashOf(bytes)
        if (hash == lastHash) return
        lastHash = hash
        try {
            apply(parse(bytes))
        } catch (failure: Exception) {
            val reason = generateSequence<Throwable>(failure) { it.cause }.last().message ?: failure.toString()
            log.warn("config reload failed; keeping the previous settings: {}", reason)
            activeConfig.fail(reason)
        }
        events.publishEvent(SetupUpdated)
    }

    private fun apply(reloaded: Reloaded) {
        val names = reloaded.projects.map { it.name }
        require(names.size == names.toSet().size) { "project names must be unique" }
        require(reloaded.projects.map { it.root }.let { it.size == it.toSet().size }) { "project roots must be unique" }
        projectTableSync.sync(reloaded.projects)?.let { error ->
            throw IllegalStateException("projects could not be saved: $error")
        }
        val restartRequired = buildList {
            if ((reloaded.port ?: properties.port) != properties.port) add(PORT_KEY)
            if ((reloaded.db ?: properties.db) != properties.db) add(DB_KEY)
        }
        activeConfig.replace(reloaded.projects, reloaded.env, restartRequired, reloaded.notifications.enabled)
    }

    private fun parse(bytes: ByteArray): Reloaded {
        val sources = YamlPropertySourceLoader().load("ilgaemi-config", ByteArrayResource(bytes))
        val loaded = Binder(ConfigurationPropertySources.from(sources))
            .bind(ROOT_KEY, Bindable.of(Reloaded::class.java))
            .orElseGet { Reloaded() }
        return loaded.copy(
            db = loaded.db?.let { HomePaths.expand(it.toString(), userHome.toString()) },
            projects = loaded.projects.map { it.expandedUnder(userHome) },
        )
    }

    private fun readFile(): Pair<FileTime, ByteArray>? =
        runCatching { Files.getLastModifiedTime(configFile) to Files.readAllBytes(configFile) }.getOrNull()

    private fun hashOf(bytes: ByteArray): String = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))

    private companion object {
        const val ROOT_KEY = "ilgaemi"
        const val PORT_KEY = "port"
        const val DB_KEY = "db"
        val log = LoggerFactory.getLogger(ConfigReloader::class.java)
    }
}
