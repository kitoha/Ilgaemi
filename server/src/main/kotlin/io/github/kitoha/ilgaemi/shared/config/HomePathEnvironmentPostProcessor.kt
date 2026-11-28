package io.github.kitoha.ilgaemi.shared.config

import org.springframework.boot.EnvironmentPostProcessor
import org.springframework.boot.SpringApplication
import org.springframework.core.Ordered
import org.springframework.core.env.ConfigurableEnvironment
import org.springframework.core.env.MapPropertySource
import java.nio.file.Files

class HomePathEnvironmentPostProcessor : EnvironmentPostProcessor, Ordered {

    override fun postProcessEnvironment(environment: ConfigurableEnvironment, application: SpringApplication) {
        val userHome = environment.getProperty("user.home") ?: return
        val expanded = PATH_KEYS.mapNotNull { key ->
            environment.getProperty(key)?.let { raw -> key to HomePaths.expand(raw, userHome) }
        }.toMap()
        if (expanded.isEmpty()) return
        environment.propertySources.addFirst(
            MapPropertySource(PROPERTY_SOURCE_NAME, expanded.mapValues { (_, path) -> path.toString() }),
        )
        expanded[DB_KEY]?.parent?.let(Files::createDirectories)
    }

    override fun getOrder(): Int = Ordered.LOWEST_PRECEDENCE

    companion object {
        const val PROPERTY_SOURCE_NAME = "ilgaemiExpandedHomePaths"
        private const val DB_KEY = "ilgaemi.db"
        private val PATH_KEYS = listOf("ilgaemi.home", DB_KEY)
    }
}
