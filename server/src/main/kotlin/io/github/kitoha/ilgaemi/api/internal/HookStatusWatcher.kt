package io.github.kitoha.ilgaemi.api.internal

import io.github.kitoha.ilgaemi.shared.config.FixedDelayPoller
import io.github.kitoha.ilgaemi.shared.config.SetupUpdated
import org.springframework.beans.factory.DisposableBean
import org.springframework.beans.factory.InitializingBean
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import java.time.Duration

@Component
class HookStatusWatcher(
    private val installer: HookSettingsInstaller,
    private val events: ApplicationEventPublisher,
    @Value("\${ilgaemi.setup.watch-interval:1s}") private val interval: Duration,
) : InitializingBean, DisposableBean {

    private var poller: FixedDelayPoller? = null
    private var lastStatus: HookInstallStatus? = null

    override fun afterPropertiesSet() {
        lastStatus = installer.inspect()
        poller = FixedDelayPoller("hook-status-watch", interval, ::checkNow)
    }

    override fun destroy() {
        poller?.close()
    }

    @Synchronized
    fun checkNow() {
        val status = installer.inspect()
        if (status == lastStatus) return
        lastStatus = status
        events.publishEvent(SetupUpdated)
    }
}
