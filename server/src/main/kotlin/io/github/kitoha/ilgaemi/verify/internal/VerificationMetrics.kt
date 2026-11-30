package io.github.kitoha.ilgaemi.verify.internal

import io.github.kitoha.ilgaemi.verify.VerificationKind
import io.micrometer.core.instrument.Counter
import io.micrometer.core.instrument.Gauge
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.Timer
import org.springframework.stereotype.Component
import java.time.Duration

enum class CacheResult(val tag: String) {
    HIT("hit"),
    SHARED("shared"),
    MISS("miss"),
}

@Component
class VerificationMetrics(private val registry: MeterRegistry) {

    private val cacheCounters: Map<CacheResult, Counter> = CacheResult.entries.associateWith { result ->
        Counter.builder(CACHE_METRIC).tag("result", result.tag).register(registry)
    }

    private val durations: Map<VerificationKind, Timer> = VerificationKind.entries.associateWith { kind ->
        Timer.builder(DURATION_METRIC)
            .tag("kind", kind.code)
            .publishPercentiles(0.5, 0.95, 0.99)
            .register(registry)
    }

    init {
        Gauge.builder(HIT_RATIO_METRIC, this) { it.hitRatio() }.register(registry)
    }

    fun recordCache(result: CacheResult) {
        cacheCounters.getValue(result).increment()
    }

    fun recordDuration(kind: VerificationKind, duration: Duration) {
        durations.getValue(kind).record(duration)
    }

    fun hitRatio(): Double {
        val total = cacheCounters.values.sumOf { it.count() }
        return if (total == 0.0) 0.0 else cacheCounters.getValue(CacheResult.HIT).count() / total
    }

    companion object {
        const val DURATION_METRIC = "ilgaemi.verify.duration"
        const val CACHE_METRIC = "ilgaemi.verify.cache"
        const val HIT_RATIO_METRIC = "ilgaemi.verify.cache.hit.ratio"
    }
}
