package io.github.kitoha.ilgaemi.task.internal

import io.github.kitoha.ilgaemi.task.ReviewRequirement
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
import java.time.Clock
import java.time.Instant
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future

@Component
class DoneVerification(
    private val verifier: Verifier,
    private val workingDirectories: TaskWorkingDirectories,
    private val commands: TaskCommands,
    private val clock: Clock,
    private val reviewRequirement: ReviewRequirement,
) {

    private val log = LoggerFactory.getLogger(javaClass)
    private val executor: ExecutorService = Executors.newVirtualThreadPerTaskExecutor()

    fun requireWorkingDirectory(projectId: String, id: TaskId) {
        workingDirectories.require(projectId, id)
    }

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
                val workingDirectory = workingDirectories.require(projectId, id)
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
        val workingDirectory = workingDirectories.require(projectId, id)
        val verification = verifier.verify(
            VerificationRequest(projectId, workingDirectory, VerificationKind.FULL, deadline, taskId = id.value),
        )
        val passed = passedEvent(verification) ?: run {
            log.info("업무 {}/{} 전체 검증 결과가 {}라 진행 중으로 둬요: {}", projectId, id, verification.grade.label, verification.reason)
            return
        }
        reviewRequirement.missing(projectId, id)?.let { reason ->
            log.info("업무 {}/{} 전체 검증은 통과했지만 검토가 없어 진행 중으로 둬요: {}", projectId, id, reason)
            return
        }
        commands.apply(projectId, id, passed)
    }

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
