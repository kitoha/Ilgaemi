package io.github.kitoha.ilgaemi.verify.internal

import io.github.kitoha.ilgaemi.verify.FinishedRun
import io.github.kitoha.ilgaemi.verify.Grade
import io.github.kitoha.ilgaemi.verify.VerificationKind
import io.github.kitoha.ilgaemi.verify.VerificationRecord
import io.github.kitoha.ilgaemi.verify.VerificationRecords
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.nio.file.Files
import java.nio.file.Path

@Component
class JdbcVerificationRecords(
    @Qualifier("readerJdbcClient") private val reader: JdbcClient,
    private val treeHasher: TreeHasher,
) : VerificationRecords {

    private val log = LoggerFactory.getLogger(javaClass)

    override fun forTask(projectId: String, taskId: String): List<VerificationRecord> =
        reader.sql(
            """
            select id, kind, grade, repo_path, tree_hash, exit_code, test_count, output_tail, started_at, finished_at
            from verifications
            where project_id = :projectId and task_id = :taskId
            order by started_at desc, id desc
            """.trimIndent(),
        )
            .param("projectId", projectId)
            .param("taskId", taskId)
            .query { rs, _ ->
                val grade = rs.getString("grade")
                val outputTail = rs.getString("output_tail")
                VerificationRecord(
                    id = rs.getString("id"),
                    kind = rs.getString("kind"),
                    grade = grade,
                    repoPath = rs.getString("repo_path"),
                    treeHash = rs.getString("tree_hash"),
                    exitCode = rs.getObject("exit_code")?.let { (it as Number).toInt() },
                    testCount = rs.getObject("test_count")?.let { (it as Number).toInt() },
                    startedAt = rs.getLong("started_at"),
                    finishedAt = rs.getObject("finished_at")?.let { (it as Number).toLong() },
                    outputTail = outputTail,
                    reason = insufficientReason(grade, outputTail),
                )
            }
            .list()

    override fun latestGrades(projectId: String): Map<String, String> =
        reader.sql(
            """
            select v.task_id, v.grade from verifications v
            where v.project_id = :projectId and v.task_id is not null and v.finished_at is not null
              and v.id = (
                select l.id from verifications l
                where l.project_id = v.project_id and l.task_id = v.task_id and l.finished_at is not null and l.kind = :full
                order by l.started_at desc, l.id desc limit 1
              )
            """.trimIndent(),
        )
            .param("projectId", projectId)
            .param("full", VerificationKind.FULL.code)
            .query { rs, _ -> rs.getString("task_id") to rs.getString("grade") }
            .list()
            .toMap()

    override fun finishedRuns(projectId: String): Map<String, List<FinishedRun>> =
        reader.sql(
            """
            select task_id, grade, output_tail, finished_at from verifications
            where project_id = :projectId and task_id is not null and finished_at is not null and kind = :full
            order by finished_at, id
            """.trimIndent(),
        )
            .param("projectId", projectId)
            .param("full", VerificationKind.FULL.code)
            .query { rs, _ ->
                val grade = rs.getString("grade")
                rs.getString("task_id") to FinishedRun(rs.getLong("finished_at"), grade, insufficientReason(grade, rs.getString("output_tail")))
            }
            .list()
            .groupBy({ it.first }, { it.second })

    private fun insufficientReason(grade: String, outputTail: String?): String? =
        outputTail
            ?.takeIf { grade == Grade.INSUFFICIENT.code }
            ?.substringBefore('\n')
            ?.trim()
            ?.ifEmpty { null }

    override fun currentTree(repository: Path): String? {
        if (!Files.isDirectory(repository)) return null
        return try {
            treeHasher.hash(repository)
        } catch (exception: RuntimeException) {
            log.warn("지금 트리를 계산하지 못했어요: {}", repository, exception)
            null
        }
    }
}
