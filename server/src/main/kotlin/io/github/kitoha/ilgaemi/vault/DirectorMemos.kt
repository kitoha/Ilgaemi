package io.github.kitoha.ilgaemi.vault

interface DirectorMemos {

    fun ensureWritable(projectId: String)

    fun append(projectId: String, entry: List<String>)
}

class DirectionDocumentUnreadableException :
    RuntimeException("방향 문서(00_개요.md)를 UTF-8로 읽을 수 없어서 디렉터 메모를 덧붙이지 않았어요. 파일을 UTF-8로 저장한 뒤 다시 시도해 주세요")

class DirectionDocumentConflictException :
    RuntimeException("방향 문서(00_개요.md)가 계속 바뀌고 있어요. 잠시 뒤 다시 시도해 주세요")
