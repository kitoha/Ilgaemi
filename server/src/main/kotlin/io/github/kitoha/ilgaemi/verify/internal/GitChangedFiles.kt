package io.github.kitoha.ilgaemi.verify.internal

import io.github.kitoha.ilgaemi.git.Git
import io.github.kitoha.ilgaemi.git.GitCommandException
import io.github.kitoha.ilgaemi.verify.BaseCommit
import io.github.kitoha.ilgaemi.verify.ChangedFile
import io.github.kitoha.ilgaemi.verify.ChangedFileList
import io.github.kitoha.ilgaemi.verify.ChangedFiles
import io.github.kitoha.ilgaemi.verify.FileDiff
import io.github.kitoha.ilgaemi.verify.RepositoryUnavailableException
import io.github.kitoha.ilgaemi.verify.UnknownChangedPathException
import org.springframework.stereotype.Component
import java.nio.file.Files
import java.nio.file.Path

@Component
class GitChangedFiles(
    private val git: Git,
    private val treeHasher: TreeHasher,
) : ChangedFiles {

    override fun defaultBase(repository: Path): BaseCommit = readingRepository(repository) {
        val head = resolve(repository, "HEAD^{commit}") ?: return@readingRepository BaseCommit(EMPTY_TREE, null)
        val (ref, target) = DEFAULT_BRANCHES.firstNotNullOfOrNull { candidate ->
            resolve(repository, "$candidate^{commit}")?.let { commit -> displayName(repository, candidate) to commit }
        } ?: return@readingRepository BaseCommit(head, null)
        val mergeBase = runCatching { git.run(repository, listOf("merge-base", head, target)) }.getOrNull()
        if (mergeBase.isNullOrBlank()) BaseCommit(head, null) else BaseCommit(mergeBase, ref)
    }

    override fun list(repository: Path, base: String, verifiedTree: String?): ChangedFileList {
        val snapshot = snapshot(repository, base)
        val files = changedFilesIn(repository, snapshot)
        val changedAfterVerification = verifiedTree?.let { changedBetween(repository, it, snapshot.tree) }
        return ChangedFileList(
            base = snapshot.base,
            tree = snapshot.tree,
            files = files.map { file -> file.copy(changedAfterVerification = changedAfterVerification?.let { file.path in it }) },
        )
    }

    override fun diff(repository: Path, base: String, path: String): FileDiff {
        val snapshot = snapshot(repository, base)
        if (changedFilesIn(repository, snapshot).none { it.path == path }) throw UnknownChangedPathException(path)
        val text = readingRepository(repository) {
            git.run(
                repository,
                listOf("--literal-pathspecs", "diff", "--no-renames", "--no-ext-diff", "--no-textconv", "--no-color", snapshot.baseTree, snapshot.tree, "--", path),
            )
        }
        val truncated = text.length > MAX_DIFF_CHARS
        return FileDiff(path, if (truncated) text.take(MAX_DIFF_CHARS) else text, truncated)
    }

    private fun snapshot(repository: Path, base: String): Snapshot {
        require(!base.startsWith("-")) { "기준 커밋이 옵션처럼 보여요: '$base'" }
        return readingRepository(repository) {
            val baseTree = resolve(repository, "$base^{tree}") ?: throw IllegalArgumentException("기준 커밋을 찾지 못했어요: '$base'")
            val baseId = resolve(repository, "$base^{commit}") ?: baseTree
            Snapshot(baseId, baseTree, treeHasher.hash(repository))
        }
    }

    private fun changedBetween(repository: Path, fromTree: String, toTree: String): Set<String>? =
        runCatching {
            git.run(repository, listOf("diff", "--name-only", "-z", "--no-renames", fromTree, toTree))
                .split('\u0000')
                .filter { it.isNotEmpty() }
                .toSet()
        }.getOrNull()

    private fun resolve(repository: Path, revision: String): String? =
        try {
            git.run(repository, listOf("rev-parse", "--verify", "--quiet", "--end-of-options", revision)).ifBlank { null }
        } catch (_: GitCommandException) {
            null
        }

    private fun displayName(repository: Path, candidate: String): String =
        if (candidate == REMOTE_HEAD) {
            resolveSymbolic(repository) ?: candidate
        } else {
            candidate
        }

    private fun resolveSymbolic(repository: Path): String? =
        runCatching { git.run(repository, listOf("rev-parse", "--abbrev-ref", REMOTE_HEAD)) }.getOrNull()?.ifBlank { null }

    private fun <T> readingRepository(repository: Path, read: () -> T): T {
        if (!Files.isDirectory(repository)) throw RepositoryUnavailableException(repository, "폴더가 없어요")
        val inside = try {
            git.run(repository, listOf("rev-parse", "--is-inside-work-tree")) == "true"
        } catch (_: GitCommandException) {
            false
        }
        if (!inside) throw RepositoryUnavailableException(repository, "git 작업 폴더가 아니에요")
        return try {
            read()
        } catch (failure: GitCommandException) {
            throw RepositoryUnavailableException(repository, failure.errorOutput.ifBlank { null })
        }
    }

    private fun changedFilesIn(repository: Path, snapshot: Snapshot): List<ChangedFile> =
        git.run(repository, listOf("diff", "--numstat", "-z", "--no-renames", snapshot.baseTree, snapshot.tree))
            .split('\u0000')
            .filter { it.isNotEmpty() }
            .map { record ->
                val (added, deleted, path) = record.split('\t', limit = 3)
                ChangedFile(path, added.toIntOrNull(), deleted.toIntOrNull())
            }

    private class Snapshot(val base: String, val baseTree: String, val tree: String)

    companion object {
        const val MAX_DIFF_CHARS = 256 * 1024
        private const val EMPTY_TREE = "4b825dc642cb6eb9a060e54bf8d69288fbee4904"
        private const val REMOTE_HEAD = "origin/HEAD"
        private val DEFAULT_BRANCHES = listOf(REMOTE_HEAD, "origin/main", "origin/master", "main", "master")
    }
}
