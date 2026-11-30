package io.github.kitoha.ilgaemi.verify

import java.nio.file.Path

interface ChangedFiles {

    fun list(repository: Path, base: String): List<ChangedFile>

    fun diff(repository: Path, base: String, path: String): FileDiff
}

data class ChangedFile(
    val path: String,
    val added: Int?,
    val deleted: Int?,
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
