package io.github.kitoha.ilgaemi.vault

interface TaskDocuments {

    fun scan(projectId: String): VaultScan

    fun read(projectId: String, id: TaskId): StoredTaskDocument?

    fun update(projectId: String, id: TaskId, expectedHash: String, change: (TaskDocument) -> TaskDocument): CasResult
}

data class StoredTaskDocument(
    val document: TaskDocument,
    val hash: String,
    val docPath: String,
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

class TaskDocumentNotFoundException(projectId: String, id: TaskId) :
    RuntimeException("프로젝트 '$projectId'의 볼트에 업무 문서 $id 가 없어요")
