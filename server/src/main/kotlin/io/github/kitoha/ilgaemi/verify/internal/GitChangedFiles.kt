package io.github.kitoha.ilgaemi.verify.internal

import io.github.kitoha.ilgaemi.git.Git
import io.github.kitoha.ilgaemi.git.GitCommandException
import io.github.kitoha.ilgaemi.verify.ChangedFile
import io.github.kitoha.ilgaemi.verify.ChangedFiles
import io.github.kitoha.ilgaemi.verify.FileDiff
import io.github.kitoha.ilgaemi.verify.UnknownChangedPathException
import org.springframework.stereotype.Component
import java.nio.file.Path

@Component
class GitChangedFiles(
    private val git: Git,
    private val treeHasher: TreeHasher,
) : ChangedFiles {

    override fun list(repository: Path, base: String): List<ChangedFile> {
        val snapshot = snapshot(repository, base)
        return changedFilesIn(repository, snapshot)
    }

    override fun diff(repository: Path, base: String, path: String): FileDiff {
        val snapshot = snapshot(repository, base)
        if (changedFilesIn(repository, snapshot).none { it.path == path }) throw UnknownChangedPathException(path)
        val text = git.run(
            repository,
            listOf("--literal-pathspecs", "diff", "--no-renames", "--no-ext-diff", "--no-textconv", "--no-color", snapshot.baseCommit, snapshot.tree, "--", path),
        )
        val truncated = text.length > MAX_DIFF_CHARS
        return FileDiff(path, if (truncated) text.take(MAX_DIFF_CHARS) else text, truncated)
    }

    private fun snapshot(repository: Path, base: String): Snapshot {
        require(!base.startsWith("-")) { "기준 커밋이 옵션처럼 보여요: '$base'" }
        val baseCommit = try {
            git.run(repository, listOf("rev-parse", "--verify", "--quiet", "--end-of-options", "$base^{commit}"))
        } catch (unknown: GitCommandException) {
            throw IllegalArgumentException("기준 커밋을 찾지 못했어요: '$base'", unknown)
        }
        return Snapshot(baseCommit, treeHasher.hash(repository))
    }

    private fun changedFilesIn(repository: Path, snapshot: Snapshot): List<ChangedFile> =
        git.run(repository, listOf("diff", "--numstat", "-z", "--no-renames", snapshot.baseCommit, snapshot.tree))
            .split('\u0000')
            .filter { it.isNotEmpty() }
            .map { record ->
                val (added, deleted, path) = record.split('\t', limit = 3)
                ChangedFile(path, added.toIntOrNull(), deleted.toIntOrNull())
            }

    private class Snapshot(val baseCommit: String, val tree: String)

    companion object {
        const val MAX_DIFF_CHARS = 256 * 1024
    }
}
