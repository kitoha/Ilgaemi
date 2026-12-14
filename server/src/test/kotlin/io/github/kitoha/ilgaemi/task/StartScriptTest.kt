package io.github.kitoha.ilgaemi.task

import io.github.kitoha.ilgaemi.git.GitEnvironment
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.TimeUnit

class StartScriptTest {

    @TempDir
    lateinit var temporary: Path

    private val script: Path = Path.of("..", "cli", "ilgaemi").toAbsolutePath().normalize()

    private lateinit var scratch: Path
    private lateinit var root: Path
    private lateinit var bin: Path
    private lateinit var record: Path
    private val extraEnvironment = mutableMapOf<String, String>()

    private val taskFolder: Path get() = root.resolve(".worktrees/T20")

    @BeforeEach
    fun createRepository() {
        scratch = temporary.toRealPath()
        root = Files.createDirectory(scratch.resolve("my project"))
        bin = Files.createDirectory(scratch.resolve("bin"))
        record = scratch.resolve("claude-record")
        installScript("/cli/fake-claude.sh", bin.resolve("claude"))
        git(root, "init", "-q", "-b", "main")
        commit(root, "first")
    }

    @Test
    fun `a new task gets a worktree from the remote default branch and claude starts inside it`() {
        val origin = scratch.resolve("origin.git")
        git(scratch, "clone", "-q", "--bare", root.toString(), origin.toString())
        git(root, "remote", "add", "origin", origin.toString())
        git(root, "fetch", "-q", "origin")
        git(root, "remote", "set-head", "origin", "main")
        val published = head(root)
        commit(root, "not pushed")

        val result = start(root, "--resume", "abc def")

        assertThat(result.exitCode).describedAs(result.output).isZero()
        assertThat(Files.readAllLines(record)).containsExactly(taskFolder.toString(), "T20", "--resume", "abc def")
        assertThat(branchOf(taskFolder)).isEqualTo("ilgaemi/T20")
        assertThat(head(taskFolder)).isEqualTo(published)
        assertThat(result.output).contains("origin/main")
        assertThat(git(root, "for-each-ref", "--format=%(upstream)", "refs/heads/ilgaemi/T20")).isEmpty()
    }

    @Test
    fun `without a remote the branch starts at the main worktree head even when run from another worktree`() {
        val other = scratch.resolve("other")
        git(root, "worktree", "add", "-q", "-b", "feature", other.toString())
        commit(other, "feature only")

        val result = start(other)

        assertThat(result.exitCode).describedAs(result.output).isZero()
        assertThat(claudeFolder()).isEqualTo(taskFolder.toString())
        assertThat(head(taskFolder)).isEqualTo(head(root))
        assertThat(result.output).contains("main")
        assertThat(other.resolve(".worktrees")).doesNotExist()
    }

    @Test
    fun `starting from a subfolder or from the task folder reuses the same worktree`() {
        val subfolder = Files.createDirectory(root.resolve("src"))
        assertThat(start(subfolder).exitCode).isZero()
        Files.writeString(taskFolder.resolve("unsaved.txt"), "work\n")

        val result = start(taskFolder)

        assertThat(result.exitCode).describedAs(result.output).isZero()
        assertThat(claudeFolder()).isEqualTo(taskFolder.toString())
        assertThat(taskFolder.resolve("unsaved.txt")).hasContent("work")
        assertThat(taskFolder.resolve(".worktrees")).doesNotExist()
    }

    @Test
    fun `an existing task branch is attached as it is`() {
        git(root, "switch", "-q", "-c", "ilgaemi/T20")
        commit(root, "earlier work")
        val earlier = head(root)
        git(root, "switch", "-q", "main")

        val result = start(root)

        assertThat(result.exitCode).describedAs(result.output).isZero()
        assertThat(claudeFolder()).isEqualTo(taskFolder.toString())
        assertThat(head(taskFolder)).isEqualTo(earlier)
    }

    @Test
    fun `a task branch checked out outside the project root is refused`() {
        val elsewhere = scratch.resolve("else where")
        git(root, "worktree", "add", "-q", "-b", "ilgaemi/T20", elsewhere.toString())

        val result = start(root)

        assertThat(result.exitCode).isNotZero()
        assertThat(result.output).contains(elsewhere.toString(), "프로젝트 루트 밖", root.toString())
        assertThat(record).doesNotExist()
        assertThat(taskFolder).doesNotExist()
        assertThat(branchOf(elsewhere)).isEqualTo("ilgaemi/T20")
    }

    @Test
    fun `a task branch checked out in another folder inside the root is used there`() {
        val inside = root.resolve("trees/t20")
        git(root, "worktree", "add", "-q", "-b", "ilgaemi/T20", inside.toString())

        val result = start(root)

        assertThat(result.exitCode).describedAs(result.output).isZero()
        assertThat(claudeFolder()).isEqualTo(inside.toString())
        assertThat(taskFolder).doesNotExist()
    }

    @Test
    fun `the task worktrees are excluded once and keep what the exclude file had`() {
        val exclude = root.resolve(".git/info/exclude")
        Files.createDirectories(exclude.parent)
        Files.writeString(exclude, "secret")

        assertThat(start(root).exitCode).isZero()
        val result = start(taskFolder)

        assertThat(result.exitCode).describedAs(result.output).isZero()
        assertThat(Files.readAllLines(exclude)).containsExactly("secret", "/.worktrees/")
        assertThat(git(root, "status", "--porcelain")).isEmpty()
    }

    @Test
    fun `the exclude file is created when the repository has none`() {
        root.resolve(".git/info").toFile().deleteRecursively()

        val result = start(root)

        assertThat(result.exitCode).describedAs(result.output).isZero()
        assertThat(Files.readAllLines(root.resolve(".git/info/exclude"))).containsExactly("/.worktrees/")
    }

    @Test
    fun `the exclude file is left alone when gitignore already covers the task worktrees`() {
        Files.writeString(root.resolve(".gitignore"), ".worktrees/\n")
        val exclude = root.resolve(".git/info/exclude")
        Files.createDirectories(exclude.parent)
        Files.writeString(exclude, "secret\n")

        val result = start(root)

        assertThat(result.exitCode).describedAs(result.output).isZero()
        assertThat(exclude).hasContent("secret")
    }

    @Test
    fun `a worktree that is still being checked out is not used`() {
        Files.writeString(root.resolve(".gitattributes"), "slow.txt filter=blocking\n")
        Files.writeString(root.resolve("slow.txt"), "content\n")
        git(root, "add", ".gitattributes", "slow.txt")
        git(root, "commit", "-q", "-m", "slow checkout")
        val smudge = bin.resolve("blocking-smudge")
        installScript("/cli/blocking-smudge.sh", smudge)
        git(root, "config", "filter.blocking.smudge", "'$smudge'")

        val firstOutput = scratch.resolve("first-output")
        val first = launch(root, startCommand, firstOutput)
        waitUntil { Files.exists(smudgeStarted) }

        val second = start(root)

        assertThat(second.exitCode).describedAs(second.output).isNotZero()
        assertThat(second.output).contains(taskFolder.toString(), "만드는 중")
        assertThat(record).doesNotExist()

        Files.createFile(smudgeRelease)
        val finished = await(first, firstOutput)
        assertThat(finished.exitCode).describedAs(finished.output).isZero()
        assertThat(claudeFolder()).isEqualTo(taskFolder.toString())
    }

    @Test
    fun `a worktree left half made is not used`() {
        git(root, "worktree", "add", "-q", "-b", "ilgaemi/T20", taskFolder.toString())
        git(root, "worktree", "lock", "--reason", "initializing", taskFolder.toString())

        val result = start(root)

        assertThat(result.exitCode).isNotZero()
        assertThat(result.output).contains(taskFolder.toString(), "git worktree remove --force --force")
        assertThat(record).doesNotExist()
        assertThat(taskFolder).exists()
    }

    @Test
    fun `a worktree the user locked is still used`() {
        git(root, "worktree", "add", "-q", "-b", "ilgaemi/T20", taskFolder.toString())
        git(root, "worktree", "lock", "--reason", "keep this", taskFolder.toString())

        val result = start(root)

        assertThat(result.exitCode).describedAs(result.output).isZero()
        assertThat(claudeFolder()).isEqualTo(taskFolder.toString())
    }

    @Test
    fun `a task worktree whose folder was deleted is made again`() {
        assertThat(start(root).exitCode).isZero()
        taskFolder.toFile().deleteRecursively()

        val result = start(root)

        assertThat(result.exitCode).describedAs(result.output).isZero()
        assertThat(branchOf(taskFolder)).isEqualTo("ilgaemi/T20")
    }

    @Test
    fun `a task folder on another branch is left alone`() {
        git(root, "worktree", "add", "-q", "-b", "something-else", taskFolder.toString())

        val result = start(root)

        assertThat(result.exitCode).isNotZero()
        assertThat(result.output).contains(taskFolder.toString(), "something-else")
        assertThat(branchOf(taskFolder)).isEqualTo("something-else")
        assertThat(record).doesNotExist()
        assertThat(git(root, "branch", "--list", "ilgaemi/T20")).isEmpty()
    }

    @Test
    fun `a plain folder in the task folder's place is left alone`() {
        Files.createDirectories(taskFolder)
        Files.writeString(taskFolder.resolve("keep.txt"), "keep\n")

        val result = start(root)

        assertThat(result.exitCode).isNotZero()
        assertThat(result.output).contains(taskFolder.toString(), "worktree가 아니")
        assertThat(taskFolder.resolve("keep.txt")).hasContent("keep")
        assertThat(record).doesNotExist()
    }

    @Test
    fun `outside a git repository claude starts in place with a warning`() {
        val plain = Files.createDirectory(scratch.resolve("plain"))

        val result = start(plain, "--resume")

        assertThat(result.exitCode).describedAs(result.output).isZero()
        assertThat(Files.readAllLines(record)).containsExactly(plain.toString(), "T20", "--resume")
        assertThat(result.output).contains("git 저장소가 아니")
    }

    @Test
    fun `a repository with a broken config is not mistaken for a plain folder`() {
        Files.writeString(root.resolve(".git/config"), "[broken\n")
        val subfolder = Files.createDirectory(root.resolve("src"))

        val result = start(subfolder)

        assertThat(result.exitCode).describedAs(result.output).isNotZero()
        assertThat(result.output).contains(root.toString(), "git이 저장소를 읽지 못")
        assertThat(record).doesNotExist()
    }

    @Test
    fun `a git file that points nowhere is not mistaken for a plain folder`() {
        val broken = Files.createDirectory(scratch.resolve("broken"))
        Files.writeString(broken.resolve(".git"), "gitdir: ${scratch.resolve("nowhere")}\n")

        val result = start(broken)

        assertThat(result.exitCode).describedAs(result.output).isNotZero()
        assertThat(result.output).contains(broken.toString(), "git이 저장소를 읽지 못")
        assertThat(record).doesNotExist()
    }

    @Test
    fun `a repository git refuses because of its owner is not mistaken for a plain folder`() {
        extraEnvironment["GIT_TEST_ASSUME_DIFFERENT_OWNER"] = "1"

        val result = start(root)

        assertThat(result.exitCode).describedAs(result.output).isNotZero()
        assertThat(result.output).contains("safe.directory", "git이 저장소를 읽지 못")
        assertThat(record).doesNotExist()
    }

    @Test
    fun `claude gets the ilgaemi hooks and reviewer from the ilgaemi home before its own arguments`() {
        val hooks = installHookFile()
        val agents = installAgentsFile("""{"ilgaemi-reviewer":{"prompt":"깨 보고 '검토' 절에 남긴다"}}""")

        val result = start(root, "--resume", "abc def")

        assertThat(result.exitCode).describedAs(result.output).isZero()
        assertThat(Files.readAllLines(record)).containsExactly(
            taskFolder.toString(), "T20", "--settings", hooks.toString(), "--agents", Files.readString(agents).trim(), "--resume", "abc def",
        )
    }

    @Test
    fun `without the gate bundle only the hooks are handed to claude`() {
        val hooks = installHookFile()

        val result = start(root)

        assertThat(result.exitCode).describedAs(result.output).isZero()
        assertThat(Files.readAllLines(record)).containsExactly(taskFolder.toString(), "T20", "--settings", hooks.toString())
    }

    @Test
    fun `without installed hooks claude starts without them and is told nothing is recorded`() {
        val result = start(root, "--resume", "abc def")

        assertThat(result.exitCode).describedAs(result.output).isZero()
        assertThat(Files.readAllLines(record)).containsExactly(taskFolder.toString(), "T20", "--resume", "abc def")
        assertThat(result.output).contains("훅이 설치되지 않아", "기록되지 않아요")
    }

    @ParameterizedTest
    @ValueSource(strings = ["--settings", "--settings=mine.json", "--agents", "--agents={}"])
    fun `claude arguments that would replace the ilgaemi hooks or reviewer are refused`(argument: String) {
        installHookFile()
        installAgentsFile("{}")

        val result = start(root, argument, "mine.json")

        assertThat(result.exitCode).isNotZero()
        assertThat(result.output).contains(argument.substringBefore('='), "덮어")
        assertThat(record).doesNotExist()
    }

    @Test
    fun `claude runs the ilgaemi command that started it from a folder holding only that command`() {
        val result = start(root)

        assertThat(result.exitCode).describedAs(result.output).isZero()
        val linkFolder = claudeLinkFolder()
        assertThat(linkFolder.toFile().list()).containsExactly("ilgaemi")
        assertThat(Files.readSymbolicLink(linkFolder.resolve("ilgaemi"))).isEqualTo(realScript)
        assertThat(claudeIlgaemi()).isEqualTo(realScript)
        assertThat(claudeIlgaemiHelp()).contains("사용법: ilgaemi")
    }

    @Test
    fun `a link to the command makes claude run the real command`() {
        val links = Files.createDirectory(scratch.resolve("links"))
        val link = Files.createSymbolicLink(links.resolve("ilgaemi"), script)

        val result = execute(root, listOf("bash", link.toString(), "start", "T20"))

        assertThat(result.exitCode).describedAs(result.output).isZero()
        assertThat(Files.readSymbolicLink(claudeLinkFolder().resolve("ilgaemi"))).isEqualTo(realScript)
        assertThat(claudeIlgaemi()).isEqualTo(realScript)
        assertThat(claudePath()).doesNotContain(links.toString())
    }

    @Test
    fun `another ilgaemi earlier on the path is not the one claude runs`() {
        val decoys = Files.createDirectory(scratch.resolve("decoys"))
        installScript("/cli/decoy-ilgaemi.sh", decoys.resolve("ilgaemi"))
        val decoyRan = scratch.resolve("decoy-ran")
        extraEnvironment["DECOY_ILGAEMI_RAN"] = decoyRan.toString()
        extraEnvironment["PATH"] = "$decoys:$bin:$inheritedPath"

        val result = start(root)

        assertThat(result.exitCode).describedAs(result.output).isZero()
        assertThat(claudeIlgaemi()).isEqualTo(realScript)
        assertThat(claudeIlgaemiHelp()).contains("사용법: ilgaemi")
        assertThat(decoyRan).doesNotExist()
        assertThat(claudePath()).contains(decoys.toString())
    }

    @Test
    fun `a link folder already on the path is moved to the front and not repeated`() {
        assertThat(start(root).exitCode).isZero()
        val linkFolder = claudeLinkFolder().toString()
        extraEnvironment["PATH"] = "$bin:$linkFolder:$inheritedPath"

        val result = start(root)

        assertThat(result.exitCode).describedAs(result.output).isZero()
        assertThat(claudePath().first()).isEqualTo(linkFolder)
        assertThat(claudePath().count { it == linkFolder }).isEqualTo(1)
        assertThat(claudePath()).contains(bin.toString())
    }

    @Test
    fun `when the link folder cannot be made claude keeps the path it was given and is warned`() {
        Files.writeString(ilgaemiHome, "not a folder\n")

        val result = start(root)

        assertThat(result.exitCode).describedAs(result.output).isZero()
        assertThat(claudePath()).isEqualTo(launchPath.split(":"))
        assertThat(result.output).contains("PATH를 그대로", "ilgaemi를 찾지 못하거나 다른 설치판")
    }

    @Test
    fun `a link pointing somewhere else is left alone`() {
        assertThat(start(root).exitCode).isZero()
        val link = claudeLinkFolder().resolve("ilgaemi")
        val elsewhere = Files.writeString(scratch.resolve("elsewhere"), "")
        Files.delete(link)
        Files.createSymbolicLink(link, elsewhere)

        val result = start(root)

        assertThat(result.exitCode).describedAs(result.output).isZero()
        assertThat(Files.readSymbolicLink(link)).isEqualTo(elsewhere)
        assertThat(claudePath()).isEqualTo(launchPath.split(":"))
        assertThat(result.output).contains("PATH를 그대로", link.toString())
    }

    @Test
    fun `a link folder holding other files is left alone`() {
        assertThat(start(root).exitCode).isZero()
        val linkFolder = claudeLinkFolder()
        val stranger = Files.writeString(linkFolder.resolve("git"), "stranger\n")

        val result = start(root)

        assertThat(result.exitCode).describedAs(result.output).isZero()
        assertThat(stranger).hasContent("stranger")
        assertThat(claudePath()).isEqualTo(launchPath.split(":"))
        assertThat(result.output).contains("PATH를 그대로", "다른 파일")
    }

    @Test
    fun `starts at the same time share one link`() {
        val folders = (1..4).map { Files.createDirectory(scratch.resolve("plain $it")) }

        val results = folders
            .map { folder -> scratch.resolve("${folder.fileName}.out").let { launch(folder, startCommand, it) to it } }
            .map { (process, output) -> await(process, output) }

        results.forEach { assertThat(it.exitCode).describedAs(it.output).isZero() }
        results.forEach { assertThat(it.output).doesNotContain("PATH를 그대로") }
        val linkFolders = Files.list(ilgaemiHome.resolve("bin")).use { it.toList() }
        assertThat(linkFolders).hasSize(1)
        assertThat(linkFolders.single().toFile().list()).containsExactly("ilgaemi")
        assertThat(Files.readSymbolicLink(linkFolders.single().resolve("ilgaemi"))).isEqualTo(realScript)
    }

    @Test
    fun `repository variables are not handed to claude`() {
        extraEnvironment["GIT_DIR"] = root.resolve(".git").toString()
        extraEnvironment["GIT_WORK_TREE"] = root.toString()
        extraEnvironment["GIT_INDEX_FILE"] = root.resolve(".git/index").toString()

        val result = start(root)

        assertThat(result.exitCode).describedAs(result.output).isZero()
        assertThat(claudeFolder()).isEqualTo(taskFolder.toString())
        assertThat(claudeGitVariables()).doesNotContain("GIT_DIR", "GIT_WORK_TREE", "GIT_INDEX_FILE")
        assertThat(claudeGitVariables()).contains("GIT_AUTHOR_NAME", "GIT_CONFIG_GLOBAL")
        assertThat(result.output).contains("GIT_DIR", "GIT_WORK_TREE", "GIT_INDEX_FILE")
    }

    @Test
    fun `a git dir pointing at another repository does not move the task there`() {
        val unrelated = Files.createDirectory(scratch.resolve("unrelated"))
        git(unrelated, "init", "-q", "-b", "main")
        commit(unrelated, "unrelated")
        extraEnvironment["GIT_DIR"] = unrelated.resolve(".git").toString()

        val result = start(root)

        extraEnvironment.clear()
        assertThat(result.exitCode).describedAs(result.output).isZero()
        assertThat(claudeFolder()).isEqualTo(taskFolder.toString())
        assertThat(head(taskFolder)).isEqualTo(head(root))
        assertThat(git(unrelated, "branch", "--list", "ilgaemi/T20")).isEmpty()
    }

    @Test
    fun `a locked worktree whose folder is gone says how to unlock it`() {
        git(root, "worktree", "add", "-q", "-b", "ilgaemi/T20", taskFolder.toString())
        git(root, "worktree", "lock", "--reason", "on a usb drive", taskFolder.toString())
        taskFolder.toFile().deleteRecursively()

        val result = start(root)

        assertThat(result.exitCode).describedAs(result.output).isNotZero()
        assertThat(result.output).contains(taskFolder.toString(), "on a usb drive", "git worktree unlock")
        assertThat(record).doesNotExist()
        assertThat(git(root, "worktree", "list", "--porcelain")).contains("locked on a usb drive")
    }

    @Test
    fun `a task folder in the middle of a rebase says so`() {
        git(root, "worktree", "add", "-q", "-b", "ilgaemi/T20", taskFolder.toString())
        commit(taskFolder, "task work")
        git(taskFolder, "-c", "sequence.editor=sed -i.bak s/^pick/edit/", "rebase", "-q", "-i", "--keep-empty", "HEAD~1")

        val result = start(root)

        assertThat(result.exitCode).describedAs(result.output).isNotZero()
        assertThat(result.output).contains(taskFolder.toString(), "rebase", "git rebase --continue")
        assertThat(record).doesNotExist()
    }

    @Test
    fun `a failing post-checkout hook is reported with the folder it left behind`() {
        installScript("/cli/failing-hook.sh", root.resolve(".git/hooks/post-checkout"))

        val result = start(root)

        assertThat(result.exitCode).describedAs(result.output).isNotZero()
        assertThat(result.output).contains(taskFolder.toString(), "폴더는 만들어졌", "post-checkout")
        assertThat(record).doesNotExist()
        assertThat(branchOf(taskFolder)).isEqualTo("ilgaemi/T20")
        assertThat(git(root, "status", "--porcelain")).isEmpty()
    }

    @Test
    fun `a task worktrees link leading outside the project root is refused`() {
        val outside = Files.createDirectory(scratch.resolve("outside"))
        Files.createSymbolicLink(root.resolve(".worktrees"), outside)

        val result = start(root)

        assertThat(result.exitCode).describedAs(result.output).isNotZero()
        assertThat(result.output).contains(outside.toString(), "프로젝트 루트 밖", root.toString())
        assertThat(record).doesNotExist()
        assertThat(outside).isEmptyDirectory()
        assertThat(git(root, "branch", "--list", "ilgaemi/T20")).isEmpty()
    }

    @Test
    fun `a task worktrees link that points nowhere is refused`() {
        val missing = scratch.resolve("missing")
        Files.createSymbolicLink(root.resolve(".worktrees"), missing)

        val result = start(root)

        assertThat(result.exitCode).describedAs(result.output).isNotZero()
        assertThat(result.output).contains(root.resolve(".worktrees").toString(), "폴더로 열 수 없")
        assertThat(record).doesNotExist()
        assertThat(missing).doesNotExist()
        assertThat(git(root, "branch", "--list", "ilgaemi/T20")).isEmpty()
    }

    @Test
    fun `an exported CDPATH does not move the exclude file`() {
        val elsewhere = Files.createDirectories(scratch.resolve("elsewhere/.git")).parent
        extraEnvironment["CDPATH"] = "$elsewhere:."

        val result = start(root)

        assertThat(result.exitCode).describedAs(result.output).isZero()
        assertThat(Files.readAllLines(root.resolve(".git/info/exclude"))).contains("/.worktrees/")
        assertThat(git(root, "status", "--porcelain")).isEmpty()
        assertThat(elsewhere.toFile().list()).containsExactly(".git")
    }

    @Test
    fun `a ceiling that hides the repository is named in the failure`() {
        val subfolder = Files.createDirectory(root.resolve("src"))
        extraEnvironment["GIT_CEILING_DIRECTORIES"] = root.toString()

        val result = start(subfolder)

        assertThat(result.exitCode).describedAs(result.output).isNotZero()
        assertThat(result.output).contains("git이 저장소를 읽지 못", "GIT_CEILING_DIRECTORIES")
        assertThat(record).doesNotExist()
    }

    @Test
    fun `a repository with a separate git dir is named as unsupported`() {
        val separated = scratch.resolve("separated")
        git(scratch, "init", "-q", "-b", "main", "--separate-git-dir", scratch.resolve("git-store").toString(), separated.toString())
        commit(separated, "first")

        val result = start(separated)

        assertThat(result.exitCode).describedAs(result.output).isNotZero()
        assertThat(result.output).contains("--separate-git-dir")
        assertThat(record).doesNotExist()
    }

    private data class Result(val exitCode: Int, val output: String)

    private val startCommand: List<String> get() = listOf("bash", script.toString(), "start", "T20")

    private val smudgeStarted: Path get() = scratch.resolve("smudge-started")

    private val smudgeRelease: Path get() = scratch.resolve("smudge-release")

    private fun installHookFile(): Path {
        val file = Files.createDirectories(ilgaemiHome).resolve("claude-settings.json")
        Files.writeString(file, """{"hooks":{}}""" + "\n")
        return file
    }

    private fun installAgentsFile(content: String): Path {
        val file = Files.createDirectories(ilgaemiHome).resolve("claude-agents.json")
        Files.writeString(file, content + "\n")
        return file
    }

    private fun claudeGitVariables(): List<String> =
        Files.readAllLines(scratch.resolve("claude-record.git-variables"))

    private fun installScript(resource: String, target: Path) {
        javaClass.getResourceAsStream(resource)!!.use { Files.copy(it, target) }
        Files.setPosixFilePermissions(target, PosixFilePermissions.fromString("rwxr-xr-x"))
    }

    private fun waitUntil(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
        while (!condition()) {
            check(System.nanoTime() < deadline) { "condition was not met in time" }
            Thread.sleep(50)
        }
    }

    private fun start(folder: Path, vararg arguments: String): Result =
        execute(folder, startCommand + arguments)

    private fun git(folder: Path, vararg arguments: String): String {
        val result = execute(folder, listOf("git") + arguments)
        check(result.exitCode == 0) { "git ${arguments.joinToString(" ")} failed: ${result.output}" }
        return result.output.trim()
    }

    private fun commit(folder: Path, message: String) {
        git(folder, "commit", "-q", "--allow-empty", "-m", message)
    }

    private fun head(folder: Path): String = git(folder, "rev-parse", "HEAD")

    private fun branchOf(folder: Path): String = git(folder, "branch", "--show-current")

    private fun claudeFolder(): String = Files.readAllLines(record).first()

    private val inheritedPath: String
        get() {
            val own = script.parent.toRealPath().toString()
            return System.getenv("PATH").orEmpty().split(":")
                .filterNot { entry -> entry == own || realPathOf(entry) == own }
                .joinToString(":")
        }

    private fun realPathOf(entry: String): String? =
        runCatching { Path.of(entry).toRealPath().toString() }.getOrNull()

    private fun claudePath(): List<String> = Files.readString(scratch.resolve("claude-record.path")).trim().split(":")

    private fun claudeLinkFolder(): Path {
        val first = Path.of(claudePath().first())
        check(first.startsWith(ilgaemiHome.toRealPath().resolve("bin"))) { "claude's first path entry is not a link folder: $first" }
        return first
    }

    private fun claudeIlgaemi(): Path =
        Path.of(Files.readString(scratch.resolve("claude-record.ilgaemi")).trim()).toRealPath()

    private fun claudeIlgaemiHelp(): String = Files.readString(scratch.resolve("claude-record.ilgaemi-help"))

    private val realScript: Path get() = script.toRealPath()

    private val ilgaemiHome: Path get() = scratch.resolve("ilgaemi-home")

    private val launchPath: String get() = extraEnvironment["PATH"] ?: "$bin:$inheritedPath"

    private fun execute(folder: Path, command: List<String>): Result {
        val output = Files.createTempFile(scratch, "output", ".txt")
        return await(launch(folder, command, output), output)
    }

    private fun await(process: Process, output: Path): Result {
        val finished = process.waitFor(30, TimeUnit.SECONDS)
        if (!finished) process.destroyForcibly()
        check(finished) { "command did not finish: ${Files.readString(output)}" }
        return Result(process.exitValue(), Files.readString(output))
    }

    private fun launch(folder: Path, command: List<String>, output: Path): Process {
        val builder = ProcessBuilder(command)
            .directory(folder.toFile())
            .redirectErrorStream(true)
            .redirectOutput(output.toFile())
        val environment = builder.environment()
        GitEnvironment.repositoryLocalVariables.forEach(environment::remove)
        environment.remove("ILGAEMI_TASK")
        environment["ILGAEMI_HOME"] = ilgaemiHome.toString()
        environment["PATH"] = launchPath
        environment["FAKE_CLAUDE_RECORD"] = record.toString()
        environment["GIT_CONFIG_GLOBAL"] = "/dev/null"
        environment["GIT_CONFIG_NOSYSTEM"] = "1"
        environment["XDG_CONFIG_HOME"] = scratch.resolve("config").toString()
        environment["SMUDGE_STARTED"] = smudgeStarted.toString()
        environment["SMUDGE_RELEASE"] = smudgeRelease.toString()
        environment["GIT_CEILING_DIRECTORIES"] = scratch.toString()
        listOf("AUTHOR", "COMMITTER").forEach {
            environment["GIT_${it}_NAME"] = "ant"
            environment["GIT_${it}_EMAIL"] = "ant@example.invalid"
        }
        environment.putAll(extraEnvironment)
        val process = builder.start()
        process.outputStream.close()
        return process
    }
}
