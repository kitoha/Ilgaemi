package io.github.kitoha.ilgaemi.task.internal

import io.github.kitoha.ilgaemi.task.ChangedArea
import io.github.kitoha.ilgaemi.task.ChangedAreas
import io.github.kitoha.ilgaemi.task.NextTaskDraft
import io.github.kitoha.ilgaemi.task.TaskDetail
import io.github.kitoha.ilgaemi.task.TaskQuery
import io.github.kitoha.ilgaemi.task.TaskState
import io.github.kitoha.ilgaemi.task.VerdictCard
import io.github.kitoha.ilgaemi.task.VerdictEvidence
import io.github.kitoha.ilgaemi.vault.TaskId
import io.github.kitoha.ilgaemi.verify.RepositoryUnavailableException
import org.springframework.stereotype.Component

@Component
class VerdictCards(
    private val query: TaskQuery,
    private val taskFiles: TaskFiles,
) {

    fun card(projectId: String, id: TaskId): VerdictCard {
        val detail = query.detail(projectId, id)
        val record = VerdictRecord.of(detail.body)
        val reviewing = detail.task.state == TaskState.REVIEW.label
        val blockedReason = if (reviewing) detail.task.approval?.blockedReason else "판정 대기가 아니에요 (지금: ${detail.task.state})"
        return VerdictCard(
            task = detail.task,
            solutions = record.solutions,
            confirmations = record.confirmations,
            review = record.review,
            next = record.openNextSteps.map { draftOf(detail, it) },
            changes = changesOf(projectId, id),
            evidence = evidenceOf(detail),
            approvable = reviewing && detail.task.approval != null && blockedReason == null,
            blockedReason = blockedReason,
        )
    }

    private fun draftOf(detail: TaskDetail, step: String): NextTaskDraft {
        val shortened = step.length > TaskCreationController.MAX_TITLE
        val title = if (shortened) step.take(TaskCreationController.MAX_TITLE - 1) + "…" else step
        val origin = "${detail.task.id} ${detail.task.title}에서 남긴 일이에요."
        return NextTaskDraft(text = step, title = title, description = if (shortened) "$origin\n\n$step" else origin)
    }

    private fun changesOf(projectId: String, id: TaskId): ChangedAreas {
        val files = try {
            taskFiles.list(projectId, id).files
        } catch (missing: VerificationFolderNotFoundException) {
            return ChangedAreas(emptyList(), 0, missing.message)
        } catch (unreadable: RepositoryUnavailableException) {
            return ChangedAreas(emptyList(), 0, unreadable.message)
        }
        val areas = files.groupingBy { areaOf(it.path) }.eachCount()
            .map { (path, count) -> ChangedArea(path, count) }
            .sortedWith(compareByDescending<ChangedArea> { it.files }.thenBy { it.path })
        return ChangedAreas(areas, files.size, null)
    }

    private fun areaOf(path: String): String {
        val folders = path.split('/').dropLast(1)
        return if (folders.isEmpty()) ROOT else folders.take(AREA_DEPTH).joinToString("/")
    }

    private fun evidenceOf(detail: TaskDetail): VerdictEvidence {
        val gradeRecord = detail.verifications.firstOrNull { it.id == detail.gradeVerificationId }
        val tree = detail.tree
        return VerdictEvidence(
            grade = detail.task.grade,
            gradeReason = gradeRecord?.reason,
            testCount = gradeRecord?.testCount,
            verifiedTree = tree.verified,
            currentTree = tree.current,
            treeSame = tree.same,
            folderProblem = tree.folderProblem,
        )
    }

    private companion object {
        const val ROOT = "."
        const val AREA_DEPTH = 2
    }
}
