package io.github.kitoha.ilgaemi.shared.agents

import io.github.kitoha.ilgaemi.shared.config.IlgaemiProperties
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import tools.jackson.databind.ObjectMapper
import java.nio.file.Path
import java.time.Clock

@Configuration(proxyBeanMethods = false)
class AgentConfiguration {

    @Bean
    fun reviewerAgent(
        properties: IlgaemiProperties,
        @Value("\${ilgaemi.claude-settings:\${user.home}/.claude/settings.json}") globalSettingsPath: Path,
        clock: Clock,
        objectMapper: ObjectMapper,
    ): ReviewerAgent = ReviewerAgent(
        file = properties.home.resolve(ReviewerAgent.AGENTS_FILE),
        globalAgentsDirectory = globalSettingsPath.toAbsolutePath().parent.resolve("agents"),
        clock = clock,
        mapper = objectMapper,
    )
}
