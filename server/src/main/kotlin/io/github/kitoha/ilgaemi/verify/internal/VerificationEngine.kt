package io.github.kitoha.ilgaemi.verify.internal

import com.github.f4b6a3.ulid.UlidCreator
import io.github.kitoha.ilgaemi.git.Git
import io.github.kitoha.ilgaemi.git.GitCommandException
import io.github.kitoha.ilgaemi.verify.Grade
import io.github.kitoha.ilgaemi.verify.Verification
import io.github.kitoha.ilgaemi.verify.VerificationFinished
import io.github.kitoha.ilgaemi.verify.VerificationKind
import io.github.kitoha.ilgaemi.verify.VerificationRecords
import io.github.kitoha.ilgaemi.verify.VerificationRequest
import io.github.kitoha.ilgaemi.verify.VerificationStarted
import io.github.kitoha.ilgaemi.verify.Verifier
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.io.IOException
import java.nio.file.Path
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.locks.ReentrantLock

@Component
class VerificationEngine(
    private val commands: VerificationCommands,
    private val treeHasher: TreeHasher,
    private val processRunner: ProcessRunner,
    private val store: VerificationStore,
    transactionManager: PlatformTransactionManager,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
    private val metrics: VerificationMetrics,
    private val git: Git,
) : Verifier {

    private val transactions = TransactionTemplate(transactionManager)
    private val inFlight = ConcurrentHashMap<CacheKey, CompletableFuture<Verification>>()
    private val repositoryLocks = ConcurrentHashMap<String, ReentrantLock>()

    override fun verify(request: VerificationRequest): Verification {
        val startedNanos = System.nanoTime()
        try {
            return verifyAndRecord(request)
        } finally {
            metrics.recordDuration(request.kind, Duration.ofNanos(System.nanoTime() - startedNanos))
        }
    }

    private fun verifyAndRecord(request: VerificationRequest): Verification {
        val owner = VerificationOwner(request.projectId, request.taskId, request.sessionId)
        val command = commands.commandFor(request.projectId, request.kind)
        val repository = try {
            repositoryRoot(request.repository)
        } catch (missing: IOException) {
            val key = CacheKey(request.repository.toAbsolutePath().toString(), UNKNOWN_TREE, request.kind, CommandHash.of(command.argv))
            return recordInsufficient(key, owner, "저장소 폴더를 찾지 못함: ${request.repository}")
        }
        val treeHash = try {
            treeHasher.hash(repository)
        } catch (failure: RuntimeException) {
            val key = CacheKey(repository.toString(), UNKNOWN_TREE, request.kind, CommandHash.of(command.argv))
            return recordInsufficient(key, owner, "트리 해시를 만들지 못함: ${failure.message}")
        }
        val key = CacheKey(repository.toString(), treeHash, request.kind, CommandHash.of(command.argv))
        if (command.argv.isEmpty()) {
            return recordInsufficient(key, owner, "검증 명령이 설정되지 않음: ${request.projectId} ${request.kind.code}")
        }
        store.findPassed(key)?.let { passed ->
            metrics.recordCache(CacheResult.HIT)
            return reuseFor(owner, key, passed)
        }

        val mine = CompletableFuture<Verification>()
        val shared = inFlight.putIfAbsent(key, mine)
        if (shared != null) {
            metrics.recordCache(CacheResult.SHARED)
            val result = awaitShared(shared, key, owner, request.deadline)
            return if (result.grade == Grade.VERIFIED) reuseFor(owner, key, result) else result
        }
        try {
            val result = runHoldingRepositoryLock(key, owner, command, repository, request.deadline)
            mine.complete(result)
            return result
        } catch (failure: Throwable) {
            mine.completeExceptionally(failure)
            throw failure
        } finally {
            inFlight.remove(key, mine)
        }
    }

    override fun hasCommand(projectId: String, kind: VerificationKind): Boolean =
        commands.commandFor(projectId, kind).argv.isNotEmpty()

    override fun currentGrade(projectId: String, repository: Path, kind: VerificationKind): Grade {
        val command = commands.commandFor(projectId, kind)
        if (command.argv.isEmpty()) return Grade.NONE
        val realRepository = repositoryRoot(repository)
        val key = CacheKey(realRepository.toString(), treeHasher.hash(realRepository), kind, CommandHash.of(command.argv))
        return store.latestGrade(key)
    }

    override fun acceptTestCountBaseline(projectId: String, taskId: String): List<Verification> =
        store.latestFinishedPerKind(projectId, taskId)
            .filter { it.grade == Grade.INSUFFICIENT && it.exitCode == 0 && it.testCount != null }
            .map { source ->
                recordPassedCopy(
                    source.key,
                    VerificationOwner(projectId, taskId, null),
                    exitCode = source.exitCode,
                    testCount = source.testCount,
                    note = "${VerificationRecords.BASELINE_NOTE_PREFIX} ${source.testCount}개로 다시 잡음 (원래 기록 ${source.id})",
                )
            }

    private fun reuseFor(owner: VerificationOwner, key: CacheKey, passed: Verification): Verification {
        val taskId = owner.taskId ?: return passed
        if (store.hasPassedFor(key, taskId)) return passed
        return recordPassedCopy(key, owner, passed.exitCode, passed.testCount, "같은 트리의 통과 기록 ${passed.id}을(를) 재사용")
    }

    private fun recordPassedCopy(key: CacheKey, owner: VerificationOwner, exitCode: Int?, testCount: Int?, note: String): Verification {
        val verification = Verification(
            id = newId(),
            kind = key.kind,
            grade = Grade.VERIFIED,
            treeHash = key.treeHash,
            exitCode = exitCode,
            testCount = testCount,
            elapsed = null,
            reason = note,
            reused = true,
        )
        transactions.executeWithoutResult {
            store.insertPassedCopy(verification.id, key, owner, exitCode, testCount, clock.instant(), note)
            events.publishEvent(VerificationFinished(verification, owner.projectId, owner.taskId, owner.sessionId))
        }
        return verification
    }

    private fun repositoryRoot(directory: Path): Path {
        val realDirectory = directory.toRealPath()
        return try {
            Path.of(git.run(realDirectory, listOf("rev-parse", "--show-toplevel"))).toRealPath()
        } catch (notRepository: GitCommandException) {
            realDirectory
        }
    }

    private fun awaitShared(
        shared: CompletableFuture<Verification>,
        key: CacheKey,
        owner: VerificationOwner,
        deadline: Instant,
    ): Verification =
        try {
            shared.get(remainingUntil(deadline).toNanos(), TimeUnit.NANOSECONDS)
        } catch (_: TimeoutException) {
            recordInsufficient(key, owner, "같은 검증이 마감 시각($deadline)까지 끝나지 않음")
        } catch (failure: ExecutionException) {
            recordInsufficient(key, owner, "함께 기다린 검증이 기록되지 못함: ${failure.cause?.message}")
        }

    private fun runHoldingRepositoryLock(
        key: CacheKey,
        owner: VerificationOwner,
        command: VerificationCommand,
        repository: Path,
        deadline: Instant,
    ): Verification {
        val lock = repositoryLocks.computeIfAbsent(key.repositoryPath) { ReentrantLock() }
        if (!lock.tryLock(remainingUntil(deadline).toNanos(), TimeUnit.NANOSECONDS)) {
            metrics.recordCache(CacheResult.MISS)
            return recordInsufficient(key, owner, "저장소 잠금을 마감 시각($deadline)까지 얻지 못함")
        }
        try {
            store.findPassed(key)?.let { passed ->
                metrics.recordCache(CacheResult.HIT)
                return reuseFor(owner, key, passed)
            }
            metrics.recordCache(CacheResult.MISS)
            return run(key, owner, command, repository, deadline)
        } finally {
            lock.unlock()
        }
    }

    private fun run(
        key: CacheKey,
        owner: VerificationOwner,
        command: VerificationCommand,
        repository: Path,
        deadline: Instant,
    ): Verification {
        val id = newId()
        val startedAt = clock.instant()
        transactions.executeWithoutResult {
            store.insertStarted(id, key, owner, startedAt)
            events.publishEvent(VerificationStarted(id, owner.projectId, owner.taskId, owner.sessionId, key.kind))
        }
        val finished = try {
            Outcome.of(processRunner.run(command.argv, repository, deadline, command.environment), deadline)
        } catch (failure: Exception) {
            Outcome.notStarted("검증 명령을 실행하지 못함: ${failure.message ?: failure.javaClass.simpleName}")
        }
        val testCount = if (finished.ran) JUnitReports.countTests(repository, startedAt) else null
        val outcome = finished.comparedWith(store.lastVerifiedTestCount(key, owner), testCount)
        val verification = Verification(
            id = id,
            kind = key.kind,
            grade = outcome.grade,
            treeHash = key.treeHash,
            exitCode = outcome.exitCode,
            testCount = testCount,
            elapsed = outcome.elapsed,
            reason = outcome.reason,
            reused = false,
        )
        transactions.executeWithoutResult {
            store.finish(id, outcome.grade, outcome.exitCode, testCount, outcome.outputTail(), clock.instant())
            events.publishEvent(VerificationFinished(verification, owner.projectId, owner.taskId, owner.sessionId))
        }
        return verification
    }

    private fun recordInsufficient(key: CacheKey, owner: VerificationOwner, reason: String): Verification {
        val verification = Verification(
            id = newId(),
            kind = key.kind,
            grade = Grade.INSUFFICIENT,
            treeHash = key.treeHash,
            exitCode = null,
            testCount = null,
            elapsed = null,
            reason = reason,
            reused = false,
        )
        transactions.executeWithoutResult {
            store.insertFinished(verification.id, key, owner, Grade.INSUFFICIENT, clock.instant(), reason)
            events.publishEvent(VerificationFinished(verification, owner.projectId, owner.taskId, owner.sessionId))
        }
        return verification
    }

    private fun remainingUntil(deadline: Instant): Duration =
        Duration.between(clock.instant(), deadline).coerceAtLeast(Duration.ZERO)

    private fun newId(): String = UlidCreator.getMonotonicUlid().toString()

    private class Outcome(
        val grade: Grade,
        val exitCode: Int?,
        val elapsed: Duration?,
        val reason: String?,
        val ran: Boolean,
        private val output: String,
    ) {
        fun comparedWith(lastVerifiedTestCount: Int?, testCount: Int?): Outcome =
            if (grade == Grade.VERIFIED && testCount != null && lastVerifiedTestCount != null && testCount < lastVerifiedTestCount) {
                Outcome(Grade.INSUFFICIENT, exitCode, elapsed, "테스트 수가 ${lastVerifiedTestCount}개에서 ${testCount}개로 줄어듦", ran, output)
            } else {
                this
            }

        fun outputTail(): String {
            val tail = output.takeLast(OUTPUT_TAIL_CHARS)
            return if (reason == null) tail else "$reason\n$tail"
        }

        companion object {
            fun of(result: ProcessResult, deadline: Instant): Outcome {
                val output = result.standardOutputTail + result.standardErrorTail
                return when {
                    result.cancelled -> Outcome(Grade.INSUFFICIENT, null, result.elapsed, "데몬이 종료되어 검증을 멈춤", false, output)
                    result.timedOut -> Outcome(Grade.INSUFFICIENT, null, result.elapsed, "마감 시각($deadline)까지 끝나지 않아 멈춤", false, output)
                    result.exitCode == 0 -> Outcome(Grade.VERIFIED, 0, result.elapsed, null, true, output)
                    else -> Outcome(Grade.FAILED, result.exitCode, result.elapsed, null, true, output)
                }
            }

            fun notStarted(reason: String): Outcome = Outcome(Grade.INSUFFICIENT, null, null, reason, false, "")
        }
    }

    private companion object {
        const val UNKNOWN_TREE = ""
        const val OUTPUT_TAIL_CHARS = 64 * 1024
    }
}
