package io.github.kitoha.ilgaemi

object TaskFixtures {

    fun resource(path: String): String =
        checkNotNull(TaskFixtures::class.java.getResourceAsStream("/$path")) { "missing test resource $path" }
            .use { String(it.readAllBytes(), Charsets.UTF_8) }

    fun document(name: String): String = resource("vault/$name.md")

    fun task(
        id: String,
        state: String = "할 일",
        role: String? = "백엔드",
        deps: List<String> = emptyList(),
        resolution: String? = null,
        addition: String? = null,
    ): String {
        val filled = document("task")
            .replace("{{id}}", id)
            .replace("{{state}}", state)
            .replace("{{deps}}", deps.joinToString(", "))
            .let { if (role == null) it.replace("role: {{role}}\n", "") else it.replace("{{role}}", role) }
        val resolved = resolution?.let { "\n## 해결\n" + resource("vault/resolutions/$it.md") }.orEmpty()
        val added = addition?.let { "\n$it\n" }.orEmpty()
        return filled + resolved + added
    }
}
