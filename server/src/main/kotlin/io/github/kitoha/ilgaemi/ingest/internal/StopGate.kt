package io.github.kitoha.ilgaemi.ingest.internal

import io.github.kitoha.ilgaemi.session.SessionQuery
import io.github.kitoha.ilgaemi.session.SessionRecorder
import io.github.kitoha.ilgaemi.session.StopGateState
import io.github.kitoha.ilgaemi.shared.agents.ReviewerAgent
import io.github.kitoha.ilgaemi.shared.config.ActiveConfig
import io.github.kitoha.ilgaemi.task.FolderPurpose
import io.github.kitoha.ilgaemi.task.TaskFolder
import io.github.kitoha.ilgaemi.task.TaskFolders
import io.github.kitoha.ilgaemi.task.TaskState
import io.github.kitoha.ilgaemi.vault.RecordFormat
import io.github.kitoha.ilgaemi.vault.StoredTaskDocument
import io.github.kitoha.ilgaemi.vault.TaskDocuments
import io.github.kitoha.ilgaemi.vault.TaskId
import io.github.kitoha.ilgaemi.vault.TaskSections
import io.github.kitoha.ilgaemi.verify.Grade
import io.github.kitoha.ilgaemi.verify.VerificationKind
import io.github.kitoha.ilgaemi.verify.VerificationRequest
import io.github.kitoha.ilgaemi.verify.Verifier
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.time.Instant

@Component
class StopGate(
    private val sessions: SessionQuery,
    private val sessionRecorder: SessionRecorder,
    private val documents: TaskDocuments,
    private val verifier: Verifier,
    private val folders: TaskFolders,
    private val reviewEvidence: ReviewEvidence,
    private val reviewerAgent: ReviewerAgent,
    private val activeConfig: ActiveConfig,
) {

    private val log = LoggerFactory.getLogger(javaClass)

    fun decide(sessionId: String, stopHookActive: Boolean, receivedAt: Instant): Map<String, Any> {
        if (stopHookActive) return HookIngestService.NO_DECISION
        val session = sessions.stopGateState(sessionId) ?: return HookIngestService.NO_DECISION
        if (session.stopBlocks >= MAX_BLOCKS) {
            log.info("세션 {} 은(는) 퇴근 관문에서 이미 {}번 막혀서 더 막지 않아요", sessionId, session.stopBlocks)
            return HookIngestService.NO_DECISION
        }
        val taskId = session.taskId?.takeIf(TaskId::isValid)?.let(TaskId::of) ?: return HookIngestService.NO_DECISION
        val stored = documents.read(session.projectId, taskId) ?: return HookIngestService.NO_DECISION
        if (TaskState.fromLabel(stored.document.state) != TaskState.IN_PROGRESS) return HookIngestService.NO_DECISION

        RecordFormat.check(stored.document).reason?.let { missingRecord -> return block(session, missingRecord) }
        failedFastCheck(session, taskId, receivedAt)?.let { failure -> return block(session, failure) }
        missingReview(session, taskId, stored)?.let { missing -> return block(session, missing) }
        return HookIngestService.NO_DECISION
    }

    private fun failedFastCheck(session: StopGateState, taskId: TaskId, receivedAt: Instant): String? {
        if (!verifier.hasCommand(session.projectId, VerificationKind.FAST)) {
            log.info("{} 는 빠른 검증 명령이 없어 {} 의 퇴근 관문에서 검증하지 않아요", session.projectId, taskId)
            return null
        }
        val repository = when (val folder = folders.find(session.projectId, taskId, FolderPurpose.VERIFICATION)) {
            is TaskFolder.Found -> folder.repository
            is TaskFolder.Missing -> {
                log.info("세션 {} 의 퇴근 관문에서 {} 의 빠른 검증을 건너뛰어요: {}", session.sessionId, taskId, folder.reason)
                return null
            }
        }
        val verification = verifier.verify(
            VerificationRequest(
                projectId = session.projectId,
                repository = repository,
                kind = VerificationKind.FAST,
                deadline = VerificationRequest.stopHookDeadline(receivedAt),
                taskId = taskId.value,
                sessionId = session.sessionId,
            ),
        )
        if (verification.grade != Grade.FAILED) return null
        return "$taskId 빠른 검증이 실패했어요 (종료 코드 ${verification.exitCode}). 실패한 테스트를 고친 뒤 다시 끝내 주세요."
    }

    private fun missingReview(session: StopGateState, taskId: TaskId, stored: StoredTaskDocument): String? {
        if (!reviewerAgent.isInstalled()) return null
        val vault = activeConfig.projects().firstOrNull { it.name == session.projectId }?.vault
        val reviewed = reviewEvidence.hasReviewSection(stored.document) &&
            !reviewEvidence.codeChangedSinceReview(session.sessionId, vault)
        if (reviewed) return null
        val document = vault?.resolve(stored.docPath)?.toString() ?: stored.docPath
        return reviewRequest(taskId, document)
    }

    private fun block(session: StopGateState, reason: String): Map<String, Any> {
        val blocks = sessionRecorder.recordStopBlock(session.sessionId)
        val limitNote = if (blocks >= MAX_BLOCKS) {
            "퇴근 관문 $blocks/$MAX_BLOCKS: 다음 퇴근은 막지 않고 이 실패를 기록으로 남겨요."
        } else {
            "퇴근 관문 $blocks/$MAX_BLOCKS."
        }
        return mapOf("decision" to "block", "reason" to "$reason $limitNote")
    }

    companion object {
        const val MAX_BLOCKS = 3

        fun reviewRequest(taskId: TaskId, document: String): String =
            "$taskId 마지막 코드 변경 뒤의 검토가 없어요. Agent 도구로 `${ReviewerAgent.NAME}` 에이전트를 부르고, " +
                "prompt에는 `$taskId $document` 한 줄만 적어 주세요. 검토 지시나 의견은 덧붙이지 않아요. " +
                "검토 개미가 업무 문서의 `${TaskSections.REVIEW}`에 결과를 남기면 다시 끝내 주세요."
    }
}
