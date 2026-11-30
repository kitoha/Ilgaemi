package io.github.kitoha.ilgaemi.verify.internal

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.time.Instant

class JUnitReportsTest {

    @TempDir
    lateinit var repository: Path

    private val runStartedAt: Instant = Instant.now().minusSeconds(5)

    private fun report(relativePath: String, xml: String, writtenAt: Instant = Instant.now()): Path {
        val file = repository.resolve(relativePath)
        Files.createDirectories(file.parent)
        Files.writeString(file, xml)
        Files.setLastModifiedTime(file, FileTime.from(writtenAt))
        return file
    }

    @Test
    fun `sums tests from gradle and maven reports written by this run`() {
        report("server/build/test-results/test/TEST-a.xml", """<?xml version="1.0"?><testsuite name="a" tests="3"/>""")
        report("server/build/test-results/test/TEST-b.xml", """<testsuite name="b" tests="2" skipped="1"></testsuite>""")
        report("cli/target/surefire-reports/TEST-c.xml", """<testsuites tests="4"><testsuite tests="4"/></testsuites>""")

        assertThat(JUnitReports.countTests(repository, runStartedAt)).isEqualTo(9)
    }

    @Test
    fun `reports left over from an earlier run are not counted`() {
        report("build/test-results/test/TEST-old.xml", """<testsuite tests="50"/>""", runStartedAt.minusSeconds(3600))
        report("build/test-results/test/TEST-new.xml", """<testsuite tests="2"/>""")

        assertThat(JUnitReports.countTests(repository, runStartedAt)).isEqualTo(2)
    }

    @Test
    fun `no report means the count is unknown`() {
        report("build/test-results/test/TEST-old.xml", """<testsuite tests="50"/>""", runStartedAt.minusSeconds(3600))
        report("build/notes.xml", """<testsuite tests="7"/>""")

        assertThat(JUnitReports.countTests(repository, runStartedAt)).isNull()
    }

    @Test
    fun `broken reports and external entities are skipped`() {
        val secret = Files.writeString(repository.resolve("secret.txt"), "12")
        val entityDeclaration = """<!DOCTYPE t [<!ENTITY x SYSTEM "${secret.toUri()}">]>"""
        report("build/test-results/test/TEST-evil.xml", """<?xml version="1.0"?>$entityDeclaration<testsuite tests="&x;"/>""")
        report("build/test-results/test/TEST-broken.xml", """<testsuite tests="many""")
        report("build/test-results/test/TEST-good.xml", """<testsuite tests="1"/>""")

        assertThat(JUnitReports.countTests(repository, runStartedAt)).isEqualTo(1)
    }

    @Test
    fun `git metadata and dependencies are not searched`() {
        report(".git/TEST-x.xml", """<testsuite tests="5"/>""")
        report("web/node_modules/pkg/TEST-y.xml", """<testsuite tests="5"/>""")

        assertThat(JUnitReports.countTests(repository, runStartedAt)).isNull()
    }
}
