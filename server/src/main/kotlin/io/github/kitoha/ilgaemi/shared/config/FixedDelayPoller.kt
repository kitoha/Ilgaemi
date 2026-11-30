package io.github.kitoha.ilgaemi.shared.config

import org.slf4j.LoggerFactory
import java.time.Duration
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class FixedDelayPoller(name: String, interval: Duration, private val check: () -> Unit) : AutoCloseable {

    private val executor = Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().name(name).factory())

    init {
        val delayMillis = interval.toMillis()
        executor.scheduleWithFixedDelay(::runGuarded, delayMillis, delayMillis, TimeUnit.MILLISECONDS)
    }

    private fun runGuarded() {
        try {
            check()
        } catch (failure: Exception) {
            log.warn("poll failed", failure)
        }
    }

    override fun close() {
        executor.shutdownNow()
    }

    private companion object {
        val log = LoggerFactory.getLogger(FixedDelayPoller::class.java)
    }
}
