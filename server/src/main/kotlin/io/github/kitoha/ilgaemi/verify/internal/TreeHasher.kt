package io.github.kitoha.ilgaemi.verify.internal

import io.github.kitoha.ilgaemi.git.Git
import org.springframework.stereotype.Component
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

@Component
class TreeHasher(private val git: Git) {

    fun hash(repository: Path): String {
        val realIndex = repository.resolve(git.run(repository, listOf("rev-parse", "--git-path", "index"))).toAbsolutePath()
        val scratchIndex = Files.createTempFile("ilgaemi-index-", ".tmp").toAbsolutePath()
        try {
            if (Files.exists(realIndex)) {
                Files.copy(realIndex, scratchIndex, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES)
            } else {
                Files.delete(scratchIndex)
            }
            val environment = mapOf("GIT_INDEX_FILE" to scratchIndex.toString())
            git.run(repository, listOf("add", "-A"), environment)
            return git.run(repository, listOf("write-tree"), environment)
        } finally {
            Files.deleteIfExists(scratchIndex)
        }
    }
}
