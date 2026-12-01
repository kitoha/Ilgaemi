package io.github.kitoha.ilgaemi.verify.internal

import io.github.kitoha.ilgaemi.verify.Grade
import io.github.kitoha.ilgaemi.verify.Verification
import io.github.kitoha.ilgaemi.verify.VerificationKind
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.time.Instant

data class CacheKey(
    val repositoryPath: String,
    val treeHash: String,
    val kind: VerificationKind,
    val commandHash: String,
)

data class StoredVerification(
    val id: String,
    val key: CacheKey,
    val grade: Grade,
    val exitCode: Int?,
    val testCount: Int?,
)

data class VerificationOwner(
    val projectId: String,
    val taskId: String?,
    val sessionId: String?,
)

@Component
class VerificationStore(
    private val writer: JdbcClient,
    @Qualifier("readerJdbcClient") private val reader: JdbcClient,
) {

    fun findPassed(key: CacheKey): Verification? =
        writer.sql(
            """
            select id, tree_hash, exit_code, test_count from verifications
            where repo_path = :repo and tree_hash = :tree and kind = :kind and command_hash = :command
              and grade = :verified and finished_at is not null
            order by finished_at desc, id desc
            limit 1
            """.trimIndent(),
        )
            .withKey(key)
            .param("verified", Grade.VERIFIED.code)
            .query { rs, _ ->
                Verification(
                    id = rs.getString("id"),
                    kind = key.kind,
                    grade = Grade.VERIFIED,
                    treeHash = rs.getString("tree_hash"),
                    exitCode = rs.getInt("exit_code").takeUnless { rs.wasNull() },
                    testCount = rs.getInt("test_count").takeUnless { rs.wasNull() },
                    elapsed = null,
                    reason = null,
                    reused = true,
                )
            }
            .optional()
            .orElse(null)

    fun hasPassedFor(key: CacheKey, taskId: String): Boolean =
        writer.sql(
            """
            select count(*) from verifications
            where repo_path = :repo and tree_hash = :tree and kind = :kind and command_hash = :command
              and grade = :verified and finished_at is not null and task_id = :taskId
            """.trimIndent(),
        )
            .withKey(key)
            .param("verified", Grade.VERIFIED.code)
            .param("taskId", taskId)
            .query(Int::class.java)
            .single() > 0

    fun latestFinishedPerKind(projectId: String, taskId: String): List<StoredVerification> =
        writer.sql(
            """
            select v.id, v.repo_path, v.tree_hash, v.kind, v.command_hash, v.grade, v.exit_code, v.test_count
            from verifications v
            where v.project_id = :projectId and v.task_id = :taskId and v.finished_at is not null
              and v.id = (
                select latest.id from verifications latest
                where latest.project_id = v.project_id and latest.task_id = v.task_id and latest.kind = v.kind
                  and latest.finished_at is not null
                order by latest.finished_at desc, latest.id desc
                limit 1
              )
            """.trimIndent(),
        )
            .param("projectId", projectId)
            .param("taskId", taskId)
            .query { rs, _ ->
                StoredVerification(
                    id = rs.getString("id"),
                    key = CacheKey(
                        rs.getString("repo_path"),
                        rs.getString("tree_hash"),
                        VerificationKind.entries.first { it.code == rs.getString("kind") },
                        rs.getString("command_hash"),
                    ),
                    grade = Grade.ofCode(rs.getString("grade")),
                    exitCode = rs.getInt("exit_code").takeUnless { rs.wasNull() },
                    testCount = rs.getInt("test_count").takeUnless { rs.wasNull() },
                )
            }
            .list()

    fun lastVerifiedTestCount(key: CacheKey, owner: VerificationOwner): Int? {
        val taskId = owner.taskId ?: return null
        return writer.sql(
            """
            select test_count from verifications
            where project_id = :projectId and task_id = :taskId and kind = :kind and command_hash = :command
              and grade = :verified and test_count is not null and finished_at is not null
            order by finished_at desc, id desc
            limit 1
            """.trimIndent(),
        )
            .param("projectId", owner.projectId)
            .param("taskId", taskId)
            .param("kind", key.kind.code)
            .param("command", key.commandHash)
            .param("verified", Grade.VERIFIED.code)
            .query { rs, _ -> rs.getInt("test_count") }
            .optional()
            .orElse(null)
    }

    fun latestGrade(key: CacheKey): Grade {
        val grades = reader.sql(
            """
            select grade from verifications
            where repo_path = :repo and tree_hash = :tree and kind = :kind and command_hash = :command
              and finished_at is not null
            order by finished_at desc, id desc
            """.trimIndent(),
        )
            .withKey(key)
            .query { rs, _ -> Grade.ofCode(rs.getString("grade")) }
            .list()
        return when {
            Grade.VERIFIED in grades -> Grade.VERIFIED
            else -> grades.firstOrNull() ?: Grade.NONE
        }
    }

    fun insertStarted(id: String, key: CacheKey, owner: VerificationOwner, startedAt: Instant) {
        insert(id, key, owner, Grade.NONE, startedAt, finishedAt = null, outputTail = null)
    }

    fun insertFinished(id: String, key: CacheKey, owner: VerificationOwner, grade: Grade, at: Instant, outputTail: String) {
        insert(id, key, owner, grade, at, finishedAt = at, outputTail = outputTail)
    }

    fun insertPassedCopy(id: String, key: CacheKey, owner: VerificationOwner, exitCode: Int?, testCount: Int?, at: Instant, note: String) {
        insert(id, key, owner, Grade.VERIFIED, at, finishedAt = at, outputTail = note, exitCode = exitCode, testCount = testCount)
    }

    fun finish(id: String, grade: Grade, exitCode: Int?, testCount: Int?, outputTail: String, finishedAt: Instant) {
        writer.sql(
            """
            update verifications
            set grade = :grade, exit_code = :exitCode, test_count = :testCount, output_tail = :outputTail,
                finished_at = :finishedAt
            where id = :id
            """.trimIndent(),
        )
            .param("id", id)
            .param("grade", grade.code)
            .param("exitCode", exitCode)
            .param("testCount", testCount)
            .param("outputTail", outputTail)
            .param("finishedAt", finishedAt.toEpochMilli())
            .update()
    }

    fun closeUnfinished(now: Instant): Int =
        writer.sql(
            """
            update verifications
            set grade = :insufficient, finished_at = :now,
                output_tail = :reason || char(10) || coalesce(output_tail, '')
            where finished_at is null
            """.trimIndent(),
        )
            .param("insufficient", Grade.INSUFFICIENT.code)
            .param("now", now.toEpochMilli())
            .param("reason", INTERRUPTED_BY_RESTART)
            .update()

    private fun insert(
        id: String,
        key: CacheKey,
        owner: VerificationOwner,
        grade: Grade,
        startedAt: Instant,
        finishedAt: Instant?,
        outputTail: String?,
        exitCode: Int? = null,
        testCount: Int? = null,
    ) {
        writer.sql(
            """
            insert into verifications (
              id, project_id, task_id, session_id, repo_path, tree_hash, kind, command_hash,
              grade, exit_code, test_count, output_tail, started_at, finished_at
            ) values (
              :id, :projectId, :taskId, :sessionId, :repo, :tree, :kind, :command,
              :grade, :exitCode, :testCount, :outputTail, :startedAt, :finishedAt
            )
            """.trimIndent(),
        )
            .withKey(key)
            .param("id", id)
            .param("projectId", owner.projectId)
            .param("taskId", owner.taskId)
            .param("sessionId", owner.sessionId)
            .param("grade", grade.code)
            .param("outputTail", outputTail)
            .param("exitCode", exitCode)
            .param("testCount", testCount)
            .param("startedAt", startedAt.toEpochMilli())
            .param("finishedAt", finishedAt?.toEpochMilli())
            .update()
    }

    private fun JdbcClient.StatementSpec.withKey(key: CacheKey): JdbcClient.StatementSpec =
        param("repo", key.repositoryPath)
            .param("tree", key.treeHash)
            .param("kind", key.kind.code)
            .param("command", key.commandHash)

    companion object {
        const val INTERRUPTED_BY_RESTART = "데몬 재시작으로 중단됨"
    }
}
