package io.github.kitoha.ilgaemi.shared.agents

import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.nio.file.Path
import java.time.Clock

@Configuration(proxyBeanMethods = false)
class AgentConfiguration {

    @Bean
    fun reviewerAgent(
        @Value("\${ilgaemi.claude-settings:\${user.home}/.claude/settings.json}") settingsPath: Path,
        clock: Clock,
    ): ReviewerAgent = ReviewerAgent.besideSettings(settingsPath, clock)
}
