package io.github.kitoha.ilgaemi.vault

interface DirectorMemos {

    fun append(projectId: String, entry: List<String>)
}

class DirectionDocumentConflictException :
    RuntimeException("방향 문서(00_개요.md)가 계속 바뀌고 있어요. 잠시 뒤 다시 시도해 주세요")
