package io.github.kitoha.ilgaemi.character.internal

import io.github.kitoha.ilgaemi.character.CharacterDecision
import io.github.kitoha.ilgaemi.character.CharacterKind
import io.github.kitoha.ilgaemi.character.InvalidCharacterDecisionException
import io.github.kitoha.ilgaemi.character.RoleCharacter
import io.github.kitoha.ilgaemi.character.RoleCharacterCommands
import io.github.kitoha.ilgaemi.character.RoleCharacterQuery
import io.github.kitoha.ilgaemi.session.SessionQuery
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock

@Repository
class JdbcRoleCharacters(
    private val sessions: SessionQuery,
    private val writerJdbcClient: JdbcClient,
    @Qualifier("readerJdbcClient") private val readerJdbcClient: JdbcClient,
    transactionManager: PlatformTransactionManager,
    private val clock: Clock,
) : RoleCharacterQuery, RoleCharacterCommands {

    private val transactions = TransactionTemplate(transactionManager)

    override fun all(): List<RoleCharacter> {
        val stored = storedRows().associateBy { it.projectId to it.role }
        val firstSeen = (sessions.roles().map { Triple(it.projectId, it.role, it.firstSeenAt.toEpochMilli()) } +
            stored.values.map { Triple(it.projectId, it.role, it.reviewedAt) })
            .groupBy({ it.first to it.second }, { it.third })
            .mapValues { (_, times) -> times.min() }
        return firstSeen.entries
            .groupBy({ it.key.first }, { it.key.second to it.value })
            .toSortedMap()
            .flatMap { (projectId, roles) ->
                roles.sortedWith(compareBy({ it.second }, { it.first })).mapIndexed { rank, (role, _) ->
                    val row = stored[projectId to role]
                    val chosen = row?.character?.let(CharacterKind::fromCode)
                    RoleCharacter(
                        projectId = projectId,
                        role = role,
                        character = (chosen ?: defaultFor(rank)).code,
                        chosen = chosen != null,
                        pending = row == null,
                    )
                }
            }
    }

    override fun decide(decisions: List<CharacterDecision>) {
        if (decisions.isEmpty()) throw InvalidCharacterDecisionException("정할 역할이 하나 이상 있어야 해요")
        if (decisions.size > MAX_DECISIONS) throw InvalidCharacterDecisionException("한 번에 $MAX_DECISIONS 개까지만 정할 수 있어요")
        decisions.forEach { decision ->
            if (decision.role.isBlank() || decision.role.length > MAX_ROLE_LENGTH) {
                throw InvalidCharacterDecisionException("역할 이름은 1~$MAX_ROLE_LENGTH 자여야 해요: '${decision.role}'")
            }
        }
        val now = clock.instant().toEpochMilli()
        transactions.executeWithoutResult {
            decisions.forEach { decision ->
                val known = writerJdbcClient.sql("select count(*) from projects where id = :id")
                    .param("id", decision.projectId)
                    .query(Int::class.java)
                    .single()
                if (known == 0) throw InvalidCharacterDecisionException("등록되지 않은 프로젝트예요: '${decision.projectId}'")
                writerJdbcClient.sql(UPSERT)
                    .param("projectId", decision.projectId)
                    .param("role", decision.role)
                    .param("character", decision.character?.code)
                    .param("at", now)
                    .update()
            }
        }
    }

    private fun defaultFor(rank: Int): CharacterKind = CharacterKind.entries[rank % CharacterKind.entries.size]

    private fun storedRows(): List<StoredRole> =
        readerJdbcClient.sql("select project_id, role, character, reviewed_at from role_characters")
            .query { rs, _ -> StoredRole(rs.getString("project_id"), rs.getString("role"), rs.getString("character"), rs.getLong("reviewed_at")) }
            .list()

    private data class StoredRole(val projectId: String, val role: String, val character: String?, val reviewedAt: Long)

    private companion object {
        const val MAX_DECISIONS = 50
        const val MAX_ROLE_LENGTH = 100
        const val UPSERT = """
            insert into role_characters (project_id, role, character, reviewed_at) values (:projectId, :role, :character, :at)
            on conflict (project_id, role) do update set character = excluded.character, reviewed_at = excluded.reviewed_at
        """
    }
}
