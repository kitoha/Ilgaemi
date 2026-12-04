package io.github.kitoha.ilgaemi.verify

import org.springframework.stereotype.Component
import tools.jackson.core.JacksonException
import tools.jackson.databind.json.JsonMapper
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

data class CheckCandidate(
    val tool: String,
    val fast: List<String>,
    val full: List<String>,
)

@Component
class CheckCommandFinder {

    private val mapper = JsonMapper.builder().build()

    fun find(folder: Path): List<CheckCandidate> =
        listOfNotNull(gradle(folder), packageScripts(folder), pytest(folder), cargo(folder), go(folder), make(folder))

    private fun gradle(folder: Path): CheckCandidate? {
        if (!Files.isRegularFile(folder.resolve("gradlew"))) return null
        return CheckCandidate("gradle", listOf("./gradlew", "test", "--no-daemon"), listOf("./gradlew", "build", "--no-daemon"))
    }

    private fun packageScripts(folder: Path): CheckCandidate? {
        val scripts = text(folder.resolve("package.json"))?.let(::scriptsOf) ?: return null
        val manager = PACKAGE_MANAGERS.firstOrNull { (lockFile, _) -> Files.exists(folder.resolve(lockFile)) }?.second ?: "npm"
        val fast = listOf("test", "typecheck", "lint").firstOrNull { it in scripts }
            ?.let { listOf(manager, "run", it) }
            .orEmpty()
        val whole = listOf("check", "verify", "ci").firstOrNull { it in scripts }?.let(::listOf)
            ?: listOf("typecheck", "test", "build").filter { it in scripts }
        val full = when (whole.size) {
            0 -> emptyList()
            1 -> listOf(manager, "run", whole.single())
            else -> listOf("sh", "-c", whole.joinToString(" && ") { "$manager run $it" })
        }
        if (fast.isEmpty() && full.isEmpty()) return null
        return CheckCandidate("package.json", fast, full)
    }

    private fun scriptsOf(content: String): Set<String> =
        try {
            val scripts = mapper.readTree(content)?.get("scripts")
            scripts?.takeIf { it.isObject }?.properties()
                ?.filterNot { (_, command) -> command.isString && NPM_PLACEHOLDER in command.stringValue() }
                ?.map { it.key }
                ?.toSet()
                .orEmpty()
        } catch (broken: JacksonException) {
            emptySet()
        }

    private fun pytest(folder: Path): CheckCandidate? {
        val configured = listOf("pytest.ini", "conftest.py").any { Files.isRegularFile(folder.resolve(it)) }
        val mentioned = listOf("pyproject.toml", "requirements.txt", "requirements-dev.txt", "setup.cfg", "tox.ini")
            .any { text(folder.resolve(it))?.contains("pytest") == true }
        if (!configured && !mentioned) return null
        val runner = PYTHON_RUNNERS.firstOrNull { (lockFile, _) -> Files.exists(folder.resolve(lockFile)) }?.second.orEmpty()
        return CheckCandidate("pytest", runner + listOf("pytest", "-q"), runner + "pytest")
    }

    private fun cargo(folder: Path): CheckCandidate? {
        if (!Files.isRegularFile(folder.resolve("Cargo.toml"))) return null
        return CheckCandidate("cargo", listOf("cargo", "check"), listOf("cargo", "test"))
    }

    private fun go(folder: Path): CheckCandidate? {
        if (!Files.isRegularFile(folder.resolve("go.mod"))) return null
        return CheckCandidate("go", listOf("go", "vet", "./..."), listOf("go", "test", "./..."))
    }

    private fun make(folder: Path): CheckCandidate? {
        val makefile = listOf("GNUmakefile", "makefile", "Makefile").firstNotNullOfOrNull { text(folder.resolve(it)) }
            ?: return null
        val targets = MAKE_TARGET.findAll(makefile).flatMap { it.groupValues[1].trim().split(Regex("\\s+")) }.toSet()
        val fast = listOf("test", "check", "build").firstOrNull { it in targets } ?: return null
        val full = listOf("check", "test", "build").first { it in targets }
        return CheckCandidate("make", listOf("make", fast), listOf("make", full))
    }

    private fun text(file: Path): String? =
        try {
            file.takeIf { Files.isRegularFile(it) && Files.size(it) <= MAX_BUILD_FILE_BYTES }
                ?.let { String(Files.readAllBytes(it), Charsets.UTF_8) }
        } catch (unreadable: IOException) {
            null
        }

    private companion object {
        const val MAX_BUILD_FILE_BYTES = 1024L * 1024
        const val NPM_PLACEHOLDER = "no test specified"
        val PACKAGE_MANAGERS = listOf(
            "pnpm-lock.yaml" to "pnpm",
            "yarn.lock" to "yarn",
            "bun.lock" to "bun",
            "bun.lockb" to "bun",
        )
        val PYTHON_RUNNERS = listOf(
            "uv.lock" to listOf("uv", "run"),
            "poetry.lock" to listOf("poetry", "run"),
        )
        val MAKE_TARGET = Regex("^([A-Za-z0-9_./-][A-Za-z0-9_./ -]*?)\\s*::?(?![:=])", RegexOption.MULTILINE)
    }
}
