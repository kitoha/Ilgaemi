package io.github.kitoha.ilgaemi.vault.internal

import org.springframework.stereotype.Component
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

@Component
class WrittenHashes {

    private val lastWritten = ConcurrentHashMap<Path, String>()

    fun record(path: Path, hash: String) {
        lastWritten[path] = hash
    }

    fun isOwnWrite(path: Path, hash: String): Boolean = lastWritten[path] == hash
}
