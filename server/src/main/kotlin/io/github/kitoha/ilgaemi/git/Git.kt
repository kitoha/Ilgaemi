package io.github.kitoha.ilgaemi.git

import java.nio.file.Path

interface Git {
    fun run(repository: Path, arguments: List<String>, environment: Map<String, String> = emptyMap()): String
}

class GitCommandException(val arguments: List<String>, val exitCode: Int, val errorOutput: String) :
    RuntimeException("git ${arguments.joinToString(" ")} failed with exit code $exitCode: $errorOutput")
