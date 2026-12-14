package io.github.kitoha.ilgaemi.api.internal

import io.github.kitoha.ilgaemi.shared.agents.ReviewerAgent
import io.github.kitoha.ilgaemi.shared.auth.HookToken
import io.github.kitoha.ilgaemi.shared.config.IlgaemiProperties
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import tools.jackson.databind.ObjectMapper
import java.nio.file.Path
import java.time.Clock

@Configuration(proxyBeanMethods = false)
class HookInstallConfiguration {

    @Bean
    fun hookSettingsInstaller(
        properties: IlgaemiProperties,
        hookToken: HookToken,
        clock: Clock,
        objectMapper: ObjectMapper,
        reviewerAgent: ReviewerAgent,
        @Value("\${ilgaemi.claude-settings:\${user.home}/.claude/settings.json}") globalSettingsPath: Path,
    ): HookSettingsInstaller = HookSettingsInstaller(
        settingsPath = properties.home.resolve(HOOK_FILE),
        port = properties.port,
        token = hookToken.value(),
        clock = clock,
        mapper = objectMapper,
        choice = HookBundleChoice(properties.home.resolve("hook-bundles")),
        reviewerAgent = reviewerAgent,
        legacySettingsPath = globalSettingsPath,
    )

    companion object {
        const val HOOK_FILE = "claude-settings.json"
    }
}
