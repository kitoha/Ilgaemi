package io.github.kitoha.ilgaemi.api.internal

import io.github.kitoha.ilgaemi.git.GitFolder
import io.github.kitoha.ilgaemi.git.GitFolders
import io.github.kitoha.ilgaemi.shared.config.ActiveConfig
import io.github.kitoha.ilgaemi.shared.config.ConfigReloader
import io.github.kitoha.ilgaemi.shared.config.HomePaths
import io.github.kitoha.ilgaemi.shared.config.IlgaemiProperties
import io.github.kitoha.ilgaemi.shared.config.ProjectEntry
import io.github.kitoha.ilgaemi.shared.config.ProjectsYaml
import io.github.kitoha.ilgaemi.vault.VaultFolders
import io.github.kitoha.ilgaemi.verify.CheckCandidate
import io.github.kitoha.ilgaemi.verify.CheckCommandFinder
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.io.IOException
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path

data class VerifyCommands(val fast: List<String> = emptyList(), val full: List<String> = emptyList())

data class ProjectRequest(
    val name: String? = null,
    val root: String? = null,
    val vault: String? = null,
    val verify: VerifyCommands? = null,
    val excludeFromGit: Boolean = false,
)

data class RegisteredProject(
    val name: String,
    val root: String,
    val vault: String,
    val verify: VerifyCommands,
    val vaultCreated: Boolean,
    val excludedFromGit: Boolean,
)

data class GitProblem(
    val type: String,
    val message: String,
    val command: String?,
    val repository: String?,
)

data class ProjectFolder(
    val path: String,
    val suggestedName: String,
    val registeredAs: String?,
    val gitProblem: GitProblem?,
    val checks: List<CheckCandidate>,
)

data class ProjectCandidate(
    val path: String,
    val suggestedName: String,
    val registeredAs: String?,
    val gitProblem: GitProblem?,
    val lastOpenedAt: Long,
)

class InvalidProjectRequestException(reason: String) : RuntimeException(reason)

class ProjectConflictException(reason: String) : RuntimeException(reason)

class UnusableGitFolderException(val problem: GitProblem) : RuntimeException(problem.message)

class ProjectNotRegisteredException(name: String) : RuntimeException("등록되지 않은 프로젝트예요: '$name'")

@Component
class ProjectRegistrar(
    private val activeConfig: ActiveConfig,
    private val configReloader: ConfigReloader,
    private val gitFolders: GitFolders,
    private val vaultFolders: VaultFolders,
    private val claudeProjectHistory: ClaudeProjectHistory,
    private val checkCommandFinder: CheckCommandFinder,
    @Value("\${ilgaemi.user-home}") private val userHome: String,
) {

    private val projectsYaml = ProjectsYaml { first, second -> expanded(first) == expanded(second) }

    fun folder(rawPath: String): ProjectFolder {
        val path = path(rawPath, "path")
        if (!Files.isDirectory(path)) throw InvalidProjectRequestException("폴더가 없어요: $path")
        return ProjectFolder(
            path = path.toString(),
            suggestedName = suggestedName(path),
            registeredAs = registeredAs(path),
            gitProblem = gitProblem(path),
            checks = checkCommandFinder.find(path),
        )
    }

    fun candidates(): List<ProjectCandidate> {
        val notProjects = setOf(real(Path.of(userHome)), Path.of("/"))
        return claudeProjectHistory.openedFolders()
            .asSequence()
            .filterNot { real(it.path) in notProjects }
            .filterNot { gitFolders.inspect(it.path) == GitFolder.LinkedCheckout }
            .take(MAX_CANDIDATES)
            .map { opened ->
                ProjectCandidate(
                    path = opened.path.toString(),
                    suggestedName = suggestedName(opened.path),
                    registeredAs = registeredAs(opened.path),
                    gitProblem = gitProblem(opened.path),
                    lastOpenedAt = opened.lastOpenedAt,
                )
            }
            .toList()
    }

    private fun registeredAs(folder: Path): String? =
        activeConfig.projects().firstOrNull { real(it.root) == real(folder) }?.name

    @Synchronized
    fun register(request: ProjectRequest): RegisteredProject {
        configReloader.checkNow()
        val rawRoot = required(request.root, "root")
        val root = path(rawRoot, "root")
        val name = request.name?.also(::requireUsableName) ?: suggestedName(root)
        if (activeConfig.projects().any { it.name == name }) {
            throw ProjectConflictException("같은 이름의 프로젝트가 이미 있어요: $name")
        }
        return save(name, rawRoot, request, current = null)
    }

    @Synchronized
    fun update(name: String, request: ProjectRequest): RegisteredProject {
        configReloader.checkNow()
        val current = activeConfig.projects().firstOrNull { it.name == name } ?: throw ProjectNotRegisteredException(name)
        if (request.name != null && request.name != name) {
            throw InvalidProjectRequestException("프로젝트 이름은 바꿀 수 없어요")
        }
        return save(name, required(request.root, "root"), request, current)
    }

    private fun save(
        name: String,
        rawRoot: String,
        request: ProjectRequest,
        current: IlgaemiProperties.Project?,
    ): RegisteredProject {
        val rawVault = required(request.vault, "vault")
        val root = path(rawRoot, "root")
        val vault = path(rawVault, "vault")
        val verify = request.verify
            ?: current?.let { VerifyCommands(it.verify.fast, it.verify.full) }
            ?: VerifyCommands()
        requireRunnable(verify)
        val rootChanged = current == null || current.root.normalize() != root
        val vaultChanged = current == null || current.vault.normalize() != vault
        val others = activeConfig.projects().filter { it.name != name }
        if (rootChanged) requireUsableRoot(root, others)
        if (vaultChanged || rootChanged) requireUsableVault(vault, root, others)

        val entry = ProjectEntry(name, rawRoot, rawVault, verify.fast, verify.full)
        val edit = { source: String? ->
            if (current == null) projectsYaml.add(source, entry) else projectsYaml.replace(source.orEmpty(), entry)
        }
        configReloader.requireEditable(edit)

        val vaultCreated = vaultChanged && prepare(vault)
        val excluded = request.excludeFromGit && isInside(vault, root) && gitFolders.exclude(root, vault)
        configReloader.rewrite(edit)
        return RegisteredProject(name, root.toString(), vault.toString(), verify, vaultCreated, excluded)
    }

    private fun prepare(vault: Path): Boolean =
        try {
            vaultFolders.prepare(vault)
        } catch (failure: IOException) {
            throw InvalidProjectRequestException("문서 폴더를 만들 수 없어요: $vault")
        }

    private fun requireUsableRoot(root: Path, others: List<IlgaemiProperties.Project>) {
        if (!Files.isDirectory(root)) throw InvalidProjectRequestException("코드 폴더가 없어요: $root")
        others.firstOrNull { real(it.root) == real(root) }?.let {
            throw ProjectConflictException("이미 등록한 코드 폴더예요 (프로젝트 ${it.name}): $root")
        }
        gitProblem(root)?.let { throw UnusableGitFolderException(it) }
    }

    private fun requireUsableVault(vault: Path, root: Path, others: List<IlgaemiProperties.Project>) {
        if (Files.exists(vault) && !Files.isDirectory(vault)) {
            throw InvalidProjectRequestException("문서 폴더 자리에 파일이 있어요: $vault")
        }
        if (real(root).startsWith(real(vault))) {
            throw InvalidProjectRequestException("문서 폴더는 코드 폴더 자체이거나 코드 폴더를 담은 폴더일 수 없어요: $vault")
        }
        others.firstOrNull { real(it.vault) == real(vault) }?.let {
            throw ProjectConflictException("다른 프로젝트가 쓰는 문서 폴더예요 (프로젝트 ${it.name}): $vault")
        }
    }

    private fun gitProblem(root: Path): GitProblem? = when (val found = gitFolders.inspect(root)) {
        GitFolder.Repository -> null
        GitFolder.LinkedCheckout -> GitProblem(
            type = UNSUPPORTED_GIT_FOLDER,
            message = "git worktree나 submodule 폴더는 등록할 수 없어요. 원래 저장소 폴더를 골라 주세요",
            command = null,
            repository = null,
        )
        is GitFolder.NotARepository -> GitProblem(
            type = NOT_A_GIT_REPOSITORY,
            message = found.enclosingRepository
                ?.let { "이 폴더는 $it 저장소의 하위 폴더예요. 그 폴더를 고르거나, 따로 관리하려면 터미널에서 아래 명령을 실행해 주세요" }
                ?: "git 저장소가 아니에요. 터미널에서 아래 명령을 실행한 뒤 다시 골라 주세요",
            command = "git init ${shellQuoted(root.toString())}",
            repository = found.enclosingRepository?.toString(),
        )
    }

    private fun shellQuoted(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    private fun suggestedName(root: Path): String {
        val base = root.fileName?.toString()?.filterNot { it == '\\' || it.isISOControl() }?.trim()?.take(MAX_NAME_LENGTH)
            ?.takeIf { it.isNotEmpty() }
            ?: DEFAULT_NAME
        val taken = activeConfig.projects().map { it.name }.toSet()
        return generateSequence(1) { it + 1 }.map { if (it == 1) base else "$base-$it" }.first { it !in taken }
    }

    private fun requireUsableName(name: String) {
        val usable = name.isNotBlank() && name == name.trim() && name.length <= MAX_NAME_LENGTH &&
            name != "." && name != ".." && name.none { it == '/' || it == '\\' || it.isISOControl() }
        if (!usable) {
            throw InvalidProjectRequestException("프로젝트 이름은 ${MAX_NAME_LENGTH}자 이내이고 / 나 \\ 를 쓸 수 없어요")
        }
    }

    private fun requireRunnable(verify: VerifyCommands) {
        listOf(verify.fast, verify.full).filter { it.isNotEmpty() }.forEach { command ->
            if (command.first().isBlank()) throw InvalidProjectRequestException("검사 명령의 첫 단어가 비어 있어요")
        }
    }

    private fun required(value: String?, field: String): String =
        value?.trim()?.takeIf { it.isNotEmpty() } ?: throw InvalidProjectRequestException("$field 값이 필요해요")

    private fun path(raw: String, field: String): Path {
        val path = try {
            expanded(required(raw, field))
        } catch (invalid: InvalidPathException) {
            throw InvalidProjectRequestException("$field 경로를 읽을 수 없어요: $raw")
        }
        if (!path.isAbsolute) throw InvalidProjectRequestException("$field 는 / 나 ~/ 로 시작하는 경로여야 해요: $raw")
        return path
    }

    private fun expanded(raw: String): Path = HomePaths.expand(raw, userHome).normalize()

    private fun isInside(folder: Path, parent: Path): Boolean = real(folder).startsWith(real(parent))

    private fun real(path: Path): Path {
        val existing = generateSequence(path.toAbsolutePath().normalize()) { it.parent }.firstOrNull(Files::exists)
            ?: return path.toAbsolutePath().normalize()
        return existing.toRealPath().resolve(existing.relativize(path.toAbsolutePath().normalize())).normalize()
    }

    private companion object {
        const val NOT_A_GIT_REPOSITORY = "/problems/not-a-git-repository"
        const val UNSUPPORTED_GIT_FOLDER = "/problems/unsupported-git-folder"
        const val MAX_NAME_LENGTH = 64
        const val MAX_CANDIDATES = 30
        const val DEFAULT_NAME = "project"
    }
}
