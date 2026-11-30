package io.github.kitoha.ilgaemi.git.internal

import io.github.kitoha.ilgaemi.git.Git
import io.github.kitoha.ilgaemi.git.GitCommandException
import io.github.kitoha.ilgaemi.git.GitEnvironment
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.stereotype.Component
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

@Component
class GitCli internal constructor(private val inheritedEnvironment: Map<String, String>) : Git {

    @Autowired
    constructor() : this(System.getenv())

    override fun run(repository: Path, arguments: List<String>, environment: Map<String, String>): String {
        val process = ProcessBuilder(listOf("git") + arguments)
            .directory(repository.toFile())
            .apply {
                environment().clear()
                environment().putAll(inheritedEnvironment)
                GitEnvironment.clearRepositoryLocal(environment())
                environment().putAll(environment)
            }
            .start()
        process.outputStream.close()
        val standardOutput = CompletableFuture.supplyAsync({ process.inputStream.readAllBytes() }, Thread::startVirtualThread)
        val standardError = CompletableFuture.supplyAsync({ process.errorStream.readAllBytes() }, Thread::startVirtualThread)
        if (!process.waitFor(COMMAND_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            process.descendants().forEach { it.destroyForcibly() }
            process.destroyForcibly()
            throw GitCommandException(arguments, TIMED_OUT_EXIT_CODE, "timed out after $COMMAND_TIMEOUT_SECONDS seconds")
        }
        val output = String(standardOutput.get(), Charsets.UTF_8)
        val errorOutput = String(standardError.get(), Charsets.UTF_8).trim()
        if (process.exitValue() != 0) throw GitCommandException(arguments, process.exitValue(), errorOutput)
        return output.trimEnd('\n', '\r')
    }

    private companion object {
        const val COMMAND_TIMEOUT_SECONDS = 120L
        const val TIMED_OUT_EXIT_CODE = -1
    }
}
