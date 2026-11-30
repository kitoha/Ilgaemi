package io.github.kitoha.ilgaemi.vault.internal

import org.springframework.stereotype.Component
import java.nio.file.Path
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

@Component
class WrittenHashes(private val clock: Clock) {

    private val lastWritten = ConcurrentHashMap<Path, Written>()

    fun record(path: Path, hash: String) {
        lastWritten[path] = Written(hash, clock.instant())
    }

    fun isOwnWrite(path: Path, hash: String): Boolean = lastWritten[path]?.hash == hash

    fun wroteWithin(path: Path, window: Duration): Boolean {
        val written = lastWritten[path] ?: return false
        return !written.at.isBefore(clock.instant().minus(window))
    }

    private data class Written(val hash: String, val at: Instant)
}
