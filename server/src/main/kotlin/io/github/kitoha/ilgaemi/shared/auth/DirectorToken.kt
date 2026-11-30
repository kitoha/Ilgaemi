package io.github.kitoha.ilgaemi.shared.auth

import io.github.kitoha.ilgaemi.shared.config.IlgaemiProperties
import org.springframework.stereotype.Component

@Component
class DirectorToken(properties: IlgaemiProperties) : LocalSecret(properties.home.resolve("director-token"))
