package io.github.kitoha.ilgaemi.vault.internal

import org.springframework.stereotype.Component
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

@Component
class VaultLocks {

    private val locks = ConcurrentHashMap<String, ReentrantLock>()

    fun <T> withLock(projectId: String, action: () -> T): T =
        locks.computeIfAbsent(projectId) { ReentrantLock() }.withLock(action)
}
