package io.github.kitoha.ilgaemi

import com.tngtech.archunit.core.importer.ImportOption
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.modulith.core.ApplicationModules

class ModularityTest {

    @Test
    fun `modules only use each other's public packages`() {
        ApplicationModules.of(IlgaemiApplication::class.java).verify()
    }

    @Test
    fun `using another module's internal package is reported as a violation`() {
        val messages = fixtureModules().detectViolations().messages

        assertThat(messages).anySatisfy { message ->
            assertThat(message).contains("OrderService").contains("InvoiceCalculator")
        }
    }

    @Test
    fun `public packages and open module subpackages are allowed`() {
        val messages = fixtureModules().detectViolations().messages

        assertThat(messages).noneSatisfy { message -> assertThat(message).contains("Money") }
        assertThat(messages).noneSatisfy { message ->
            assertThat(message).contains("Billing.charge").contains("OrderService")
        }
    }

    private fun fixtureModules(): ApplicationModules =
        ApplicationModules.of(FIXTURE_PACKAGE, ImportOption { true })

    companion object {
        private const val FIXTURE_PACKAGE = "io.github.kitoha.modulithfixture"
    }
}
