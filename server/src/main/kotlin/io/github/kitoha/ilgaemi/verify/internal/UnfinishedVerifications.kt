package io.github.kitoha.ilgaemi.verify.internal

import org.slf4j.LoggerFactory
import org.springframework.beans.factory.InitializingBean
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization
import org.springframework.stereotype.Component
import java.time.Clock

@Component
@DependsOnDatabaseInitialization
class UnfinishedVerifications(
    private val store: VerificationStore,
    private val clock: Clock,
) : InitializingBean {

    override fun afterPropertiesSet() {
        val closed = store.closeUnfinished(clock.instant())
        if (closed > 0) log.info("closed {} verifications interrupted by a restart as insufficient evidence", closed)
    }

    private companion object {
        val log = LoggerFactory.getLogger(UnfinishedVerifications::class.java)
    }
}
