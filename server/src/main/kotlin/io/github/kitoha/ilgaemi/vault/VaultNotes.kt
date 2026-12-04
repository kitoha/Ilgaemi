package io.github.kitoha.ilgaemi.vault

interface VaultNotes {

    fun write(projectId: String, relativePath: String, change: (String?) -> String): NoteWrite
}

enum class NoteWriteResult(val code: String) {
    CREATED("created"),
    UPDATED("updated"),
    UNCHANGED("unchanged"),
}

data class NoteWrite(val path: String, val result: NoteWriteResult, val content: String)

class NoteConflictException(path: String) :
    RuntimeException("$path 문서가 계속 바뀌고 있어요. 잠시 뒤 다시 시도해 주세요")

class NoteOutsideVaultException(path: String) :
    RuntimeException("$path 는 볼트 폴더 밖을 가리켜서 쓰지 않았어요")
