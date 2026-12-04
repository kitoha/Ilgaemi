package io.github.kitoha.ilgaemi.vault

import java.nio.file.Path

interface TaskDocuments {

    fun scan(projectId: String): VaultScan

    fun read(projectId: String, id: TaskId): StoredTaskDocument?

    fun create(projectId: String, draft: TaskDraft): StoredTaskDocument

    fun update(projectId: String, id: TaskId, expectedHash: String, change: (TaskDocument) -> TaskDocument): CasResult
}

data class StoredTaskDocument(
    val document: TaskDocument,
    val hash: String,
    val docPath: String,
)

data class TaskDraft(
    val state: String,
    val role: String?,
    val deps: List<TaskId>,
    val body: String,
)

data class InvalidTaskDocument(
    val docPath: String,
    val reason: String,
)

data class VaultScan(
    val tasks: List<StoredTaskDocument>,
    val invalid: List<InvalidTaskDocument>,
)

class UnknownProjectException(projectId: String) :
    RuntimeException("등록되지 않은 프로젝트예요: '$projectId'")

class VaultUnavailableException(val projectId: String, val vault: Path) :
    RuntimeException("프로젝트 '$projectId'의 볼트 폴더를 열 수 없어요: $vault")

class TaskDocumentNotFoundException(projectId: String, id: TaskId) :
    RuntimeException("프로젝트 '$projectId'의 볼트에 업무 문서 $id 가 없어요")
