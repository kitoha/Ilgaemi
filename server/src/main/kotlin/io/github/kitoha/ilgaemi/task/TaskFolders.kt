package io.github.kitoha.ilgaemi.task

import io.github.kitoha.ilgaemi.vault.TaskId
import java.nio.file.Path

interface TaskFolders {

    fun find(projectId: String, id: TaskId, purpose: FolderPurpose): TaskFolder
}

sealed interface TaskFolder {

    data class Found(val repository: Path) : TaskFolder

    data class Missing(val reason: String) : TaskFolder
}

enum class FolderPurpose(val label: String) {
    VERIFICATION("이 업무를 검증할"),
    CHANGED_FILES("이 업무의 변경 파일을 볼"),
    APPROVAL("이 업무의 승인 근거를 확인할"),
}
