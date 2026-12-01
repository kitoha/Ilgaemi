package io.github.kitoha.ilgaemi.task.internal

import io.github.kitoha.ilgaemi.session.SessionQuery
import io.github.kitoha.ilgaemi.shared.config.ActiveConfig
import io.github.kitoha.ilgaemi.task.TaskCommands
import io.github.kitoha.ilgaemi.task.TaskEvent
import io.github.kitoha.ilgaemi.vault.TaskId
import io.github.kitoha.ilgaemi.verify.Grade
import io.github.kitoha.ilgaemi.verify.Verification
import io.github.kitoha.ilgaemi.verify.VerificationKind
import io.github.kitoha.ilgaemi.verify.VerificationRequest
import io.github.kitoha.ilgaemi.verify.Verifier
import jakarta.annotation.PreDestroy
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.nio.file.Path
import java.time.Clock
import java.time.Instant
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future

@Component
class DoneVerification(
    private val verifier: Verifier,
    private val sessions: SessionQuery,
    private val config: ActiveConfig,
    private val commands: TaskCommands,
    private val clock: Clock,
) {

    private val log = LoggerFactory.getLogger(javaClass)
    private val executor: ExecutorService = Executors.newVirtualThreadPerTaskExecutor()

    fun start(projectId: String, id: TaskId): Future<*> {
        val declaredAt = clock.instant()
        return executor.submit {
            try {
                verifyAndAdvance(projectId, id, VerificationRequest.doneDeadline(declaredAt))
            } catch (exception: RuntimeException) {
                log.warn("업무 {}/{} 퇴근 선언 뒤 전체 검증을 끝내지 못했어요", projectId, id, exception)
            }
        }
    }

    fun reverify(projectId: String, id: TaskId): Future<*> {
        val requestedAt = clock.instant()
        return executor.submit {
            try {
                val workingDirectory = workingDirectoryOf(projectId, id) ?: run {
                    log.warn("업무 {}/{} 를 다시 검증할 폴더를 찾지 못했어요 (등록되지 않은 프로젝트)", projectId, id)
                    return@submit
                }
                val verification = verifier.verify(
                    VerificationRequest(
                        projectId,
                        workingDirectory,
                        VerificationKind.FULL,
                        VerificationRequest.doneDeadline(requestedAt),
                        taskId = id.value,
                    ),
                )
                log.info("업무 {}/{} 다시 검증 결과는 {}예요: {}", projectId, id, verification.grade.label, verification.reason)
            } catch (exception: RuntimeException) {
                log.warn("업무 {}/{} 다시 검증을 끝내지 못했어요", projectId, id, exception)
            }
        }
    }

    private fun verifyAndAdvance(projectId: String, id: TaskId, deadline: Instant) {
        val workingDirectory = workingDirectoryOf(projectId, id) ?: run {
            log.warn("업무 {}/{} 를 검증할 폴더를 찾지 못했어요 (등록되지 않은 프로젝트)", projectId, id)
            return
        }
        val verification = verifier.verify(
            VerificationRequest(projectId, workingDirectory, VerificationKind.FULL, deadline, taskId = id.value),
        )
        val passed = passedEvent(verification) ?: run {
            log.info("업무 {}/{} 전체 검증 결과가 {}라 진행 중으로 둬요: {}", projectId, id, verification.grade.label, verification.reason)
            return
        }
        commands.apply(projectId, id, passed)
    }

    private fun workingDirectoryOf(projectId: String, id: TaskId): Path? =
        sessions.lastWorkingDirectory(projectId, id.value)?.let(Path::of)
            ?: config.projects().firstOrNull { it.name == projectId }?.root

    private fun passedEvent(verification: Verification): TaskEvent.VerifyPassed? = when {
        verification.grade == Grade.VERIFIED -> TaskEvent.VerifyPassed()
        verification.testCountDecreased -> TaskEvent.VerifyPassed(
            "근거 부족: ${verification.reason}. 테스트를 일부러 지웠다면 승인해 주세요. 승인하면 ${verification.testCount}개가 새 기준이 돼요",
        )
        else -> null
    }

    @PreDestroy
    fun stop() {
        executor.shutdownNow()
    }
}
