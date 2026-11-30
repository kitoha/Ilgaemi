package io.github.kitoha.ilgaemi.shared.config

import java.nio.file.Path

object HomePaths {

    fun expand(raw: String, userHome: String = System.getProperty("user.home")): Path =
        when {
            raw == "~" -> Path.of(userHome)
            raw.startsWith("~/") -> Path.of(userHome, raw.removePrefix("~/"))
            else -> Path.of(raw)
        }
}
