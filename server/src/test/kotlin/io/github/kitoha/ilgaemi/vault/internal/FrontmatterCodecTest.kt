package io.github.kitoha.ilgaemi.vault.internal

import io.github.kitoha.ilgaemi.vault.TaskDocument
import io.github.kitoha.ilgaemi.vault.TaskId
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class FrontmatterCodecTest {

    private val sample = listOf(
        "---",
        "id: T18",
        "schema: 1",
        "state: 할 일",
        "role: 백엔드",
        "deps: [T07, T44]",
        "---",
        "",
        "# 볼트 코덱, CAS 쓰기, 볼트 잠금",
        "",
        "M2 업무 · 크기 L",
        "",
        "## 완료 기준",
        "- [ ] frontmatter 왕복 시 본문 무손실",
        "---",
        "구분선 아래 문단도 본문이다.",
        "",
    ).joinToString("\n")

    @Test
    fun `decodes the frontmatter fields and keeps the body as is`() {
        val document = FrontmatterCodec.decode(sample)!!

        assertThat(document.id).isEqualTo(TaskId.of("T18"))
        assertThat(document.schema).isEqualTo(1)
        assertThat(document.state).isEqualTo("할 일")
        assertThat(document.role).isEqualTo("백엔드")
        assertThat(document.deps).containsExactly(TaskId.of("T07"), TaskId.of("T44"))
        assertThat(document.title).isEqualTo("볼트 코덱, CAS 쓰기, 볼트 잠금")
        assertThat(document.body).isEqualTo(sample.substringAfter("deps: [T07, T44]\n---\n"))
    }

    @Test
    fun `round trip without changes gives back the same text`() {
        val document = FrontmatterCodec.decode(sample)!!

        assertThat(FrontmatterCodec.encode(document, sample)).isEqualTo(sample)
    }

    @Test
    fun `changing state rewrites only the state line and keeps the body byte for byte`() {
        val document = FrontmatterCodec.decode(sample)!!

        val encoded = FrontmatterCodec.encode(document.copy(state = "진행 중"), sample)

        assertThat(encoded).isEqualTo(sample.replace("state: 할 일", "state: 진행 중"))
        assertThat(FrontmatterCodec.decode(encoded)!!.body).isEqualTo(document.body)
    }

    @Test
    fun `changing the body keeps the frontmatter lines as written`() {
        val text = "---\nid: T05\nstate: 할 일   # 사람이 단 주석\ndeps: []\nowner: 사람\n---\n본문\n"
        val document = FrontmatterCodec.decode(text)!!

        val encoded = FrontmatterCodec.encode(document.copy(body = "바뀐 본문\n"), text)

        assertThat(encoded).isEqualTo("---\nid: T05\nstate: 할 일   # 사람이 단 주석\ndeps: []\nowner: 사람\n---\n바뀐 본문\n")
    }

    @Test
    fun `inline comments are ignored on read and kept on rewrite`() {
        val text = "---\nid: T42\nstate: 진행 중     # 할 일 | 진행 중 | 완료\n---\n"
        val document = FrontmatterCodec.decode(text)!!

        val encoded = FrontmatterCodec.encode(document.copy(state = "완료"), text)

        assertThat(document.state).isEqualTo("진행 중")
        assertThat(encoded).isEqualTo("---\nid: T42\nstate: 완료     # 할 일 | 진행 중 | 완료\n---\n")
    }

    @Test
    fun `unknown keys and nested lines survive a change`() {
        val text = "---\nid: T01\nstate: 할 일\nlinks:\n  - a\n  - b\nnote: \"따옴표 # 그대로\"\n---\n"
        val document = FrontmatterCodec.decode(text)!!

        val encoded = FrontmatterCodec.encode(document.copy(state = "완료", role = "웹"), text)

        assertThat(encoded).isEqualTo(
            "---\nid: T01\nstate: 완료\nlinks:\n  - a\n  - b\nnote: \"따옴표 # 그대로\"\nrole: 웹\n---\n",
        )
    }

    @Test
    fun `block style deps are read and rewritten as a flow list only when changed`() {
        val text = "---\nid: T20\nstate: 선행 대기\ndeps:\n  - T18\n  - T19\nrole: 백엔드\n---\n본문"
        val document = FrontmatterCodec.decode(text)!!

        assertThat(document.deps).containsExactly(TaskId.of("T18"), TaskId.of("T19"))
        assertThat(FrontmatterCodec.encode(document, text)).isEqualTo(text)
        assertThat(FrontmatterCodec.encode(document.copy(deps = listOf(TaskId.of("T18"))), text))
            .isEqualTo("---\nid: T20\nstate: 선행 대기\ndeps: [T18]\nrole: 백엔드\n---\n본문")
    }

    @Test
    fun `removing the role drops its line`() {
        val text = "---\nid: T03\nstate: 할 일\nrole: 백엔드\ndeps: []\n---\n"
        val document = FrontmatterCodec.decode(text)!!

        assertThat(FrontmatterCodec.encode(document.copy(role = null), text))
            .isEqualTo("---\nid: T03\nstate: 할 일\ndeps: []\n---\n")
    }

    @Test
    fun `crlf documents keep their line endings`() {
        val text = "---\r\nid: T11\r\nstate: 할 일\r\n---\r\n# 제목\r\n본문\r\n"
        val document = FrontmatterCodec.decode(text)!!

        val encoded = FrontmatterCodec.encode(document.copy(state = "막힘", role = "백엔드"), text)

        assertThat(document.title).isEqualTo("제목")
        assertThat(document.body).isEqualTo("# 제목\r\n본문\r\n")
        assertThat(encoded).isEqualTo("---\r\nid: T11\r\nstate: 막힘\r\nrole: 백엔드\r\n---\r\n# 제목\r\n본문\r\n")
    }

    @Test
    fun `closing fence at the end of file means an empty body`() {
        val text = "---\nid: T12\nstate: 완료\n---"
        val document = FrontmatterCodec.decode(text)!!

        assertThat(document.body).isEmpty()
        assertThat(document.title).isEqualTo("T12")
        assertThat(FrontmatterCodec.encode(document, text)).isEqualTo(text)
    }

    @Test
    fun `values that would read differently are quoted on write and read back the same`() {
        val document = TaskDocument(id = TaskId.of("T30"), state = "진행 중", role = "a: b # c")

        val encoded = FrontmatterCodec.encode(document)

        assertThat(encoded).isEqualTo("---\nid: T30\nschema: 1\nstate: 진행 중\nrole: \"a: b # c\"\ndeps: []\n---\n")
        assertThat(FrontmatterCodec.decode(encoded)).isEqualTo(document)
    }

    @Test
    fun `quoted values are unquoted on read`() {
        val text = "---\nid: \"T31\"\nstate: '질문 있음'\nrole: \"say \\\"hi\\\"\"\n---\n"

        val document = FrontmatterCodec.decode(text)!!

        assertThat(document.id).isEqualTo(TaskId.of("T31"))
        assertThat(document.state).isEqualTo("질문 있음")
        assertThat(document.role).isEqualTo("say \"hi\"")
    }

    @Test
    fun `documents without frontmatter or without id are not tasks`() {
        assertThat(FrontmatterCodec.decode("# 설계\n\n본문")).isNull()
        assertThat(FrontmatterCodec.decode("---\ntitle: 메모\n---\n본문")).isNull()
        assertThat(FrontmatterCodec.decode("---\nid: T01\nstate: 할 일\n")).isNull()
    }

    @Test
    fun `an id outside the task id format is rejected`() {
        assertThatThrownBy { FrontmatterCodec.decode("---\nid: 01JD7K\nstate: 할 일\n---\n") }
            .isInstanceOf(InvalidFrontmatterException::class.java)
            .hasMessageContaining("01JD7K")
        assertThatThrownBy { FrontmatterCodec.decode("---\nid: T1\nstate: 할 일\n---\n") }
            .isInstanceOf(InvalidFrontmatterException::class.java)
    }

    @Test
    fun `missing state, bad schema and bad deps are rejected`() {
        assertThatThrownBy { FrontmatterCodec.decode("---\nid: T01\n---\n") }
            .isInstanceOf(InvalidFrontmatterException::class.java)
            .hasMessageContaining("state")
        assertThatThrownBy { FrontmatterCodec.decode("---\nid: T01\nstate: 할 일\nschema: one\n---\n") }
            .isInstanceOf(InvalidFrontmatterException::class.java)
            .hasMessageContaining("schema")
        assertThatThrownBy { FrontmatterCodec.decode("---\nid: T01\nstate: 할 일\ndeps: [T2]\n---\n") }
            .isInstanceOf(InvalidFrontmatterException::class.java)
            .hasMessageContaining("T2")
    }
}
