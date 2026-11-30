package io.github.kitoha.ilgaemi.verify

import java.nio.file.Path

interface ChangedFiles {

    fun defaultBase(repository: Path): BaseCommit

    fun list(repository: Path, base: String, verifiedTree: String? = null): ChangedFileList

    fun diff(repository: Path, base: String, path: String): FileDiff
}

data class BaseCommit(
    val commit: String,
    val ref: String?,
)

data class ChangedFileList(
    val base: String,
    val tree: String,
    val files: List<ChangedFile>,
)

data class ChangedFile(
    val path: String,
    val added: Int?,
    val deleted: Int?,
    val changedAfterVerification: Boolean? = null,
) {
    val binary: Boolean
        get() = added == null && deleted == null
}

data class FileDiff(
    val path: String,
    val text: String,
    val truncated: Boolean,
)

class UnknownChangedPathException(path: String) :
    IllegalArgumentException("변경 파일 목록에 없는 경로예요: '$path'")

class RepositoryUnavailableException(repository: Path, reason: String?) :
    RuntimeException("저장소를 읽지 못했어요: $repository${reason?.let { " ($it)" }.orEmpty()}")
