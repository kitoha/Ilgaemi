package io.github.kitoha.ilgaemi.shared.config

import io.github.kitoha.ilgaemi.TaskFixtures
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.yaml.snakeyaml.Yaml

class ProjectsYamlTest {

    private val yaml = ProjectsYaml { first, second -> HomePaths.expand(first, "/home/me") == HomePaths.expand(second, "/home/me") }

    private fun fixture(name: String) = TaskFixtures.resource("config/$name.yml")

    private val third = ProjectEntry(
        name = "third",
        root = "/srv/third",
        vault = "/srv/third/vault",
        fast = listOf("pnpm", "test"),
        full = listOf("pnpm", "build"),
    )

    @Test
    fun `adding a project keeps every other line and its order`() {
        assertThat(yaml.add(fixture("hand-edited"), third)).isEqualTo(fixture("hand-edited-with-third"))
    }

    @Test
    fun `changing a project rewrites only the values that differ`() {
        val first = ProjectEntry(
            name = "first",
            root = "/home/me/code/first",
            vault = "/srv/first-notes",
            fast = listOf("make", "check"),
            full = listOf("./gradlew", "build"),
        )
        val second = ProjectEntry("second", "/srv/second", "/srv/second-notes", emptyList(), listOf("go", "test", "./..."))

        val changed = yaml.replace(yaml.replace(fixture("hand-edited"), first), second)

        assertThat(changed).isEqualTo(fixture("hand-edited-first-changed"))
    }

    @Test
    fun `saving a project with the same values leaves the file untouched`() {
        val unchanged = ProjectEntry("second", "/srv/second", "/srv/second-notes", emptyList(), emptyList())

        assertThat(yaml.replace(fixture("hand-edited"), unchanged)).isEqualTo(fixture("hand-edited"))
    }

    @Test
    fun `a project can be added to a missing, empty or partial file`() {
        val sources = listOf(
            null,
            "",
            "# 비어 있음\n",
            "ilgaemi:\n",
            "ilgaemi:\n  port: 7420\n",
            "ilgaemi:\n  projects:\n",
            "ilgaemi:\n  projects: []\n  port: 7420\n",
            "ilgaemi: {}\n",
            "logging:\n  level:\n    root: warn\n",
            "ilgaemi:\n  port: 7420",
        )

        sources.forEach { source ->
            val written = yaml.add(source, third)

            assertThat(projectNames(written)).describedAs("source: %s", source).containsExactly("third")
        }
    }

    @Test
    fun `windows line endings are kept`() {
        val source = fixture("hand-edited").replace("\n", "\r\n")

        assertThat(yaml.add(source, third)).isEqualTo(fixture("hand-edited-with-third").replace("\n", "\r\n"))
    }

    @Test
    fun `characters outside the basic plane before the projects do not shift the edit`() {
        val source = "# 🐜🐜🐜\nilgaemi:\n  projects:\n    - name: a\n      root: /a\n      vault: /a/v\n"

        assertThat(projectNames(yaml.add(source, third))).containsExactly("a", "third")
    }

    @Test
    fun `a file the editor cannot change safely is refused`() {
        listOf(
            "ilgaemi: [broken\n",
            "ilgaemi:\n  projects: [{name: a, root: /a, vault: /a/v}]\n",
            "ilgaemi: {port: 7420}\n",
            "ilgaemi.port: 7420\nilgaemi.projects[0].name: a\n",
            "a: 1\n---\nb: 2\n",
            "- just\n- a list\n",
        ).forEach { source ->
            assertThatThrownBy { yaml.add(source, third) }
                .describedAs("source: %s", source)
                .isInstanceOf(UneditableConfigException::class.java)
        }
    }

    private fun projectNames(text: String): List<String> {
        val root = Yaml().load<Map<String, Any>>(text)
        val ilgaemi = root["ilgaemi"] as Map<*, *>
        return (ilgaemi["projects"] as List<*>).map { (it as Map<*, *>)["name"] as String }
    }
}
