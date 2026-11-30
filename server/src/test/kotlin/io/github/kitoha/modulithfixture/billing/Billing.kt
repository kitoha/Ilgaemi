package io.github.kitoha.modulithfixture.billing

import io.github.kitoha.modulithfixture.billing.internal.InvoiceCalculator

class Billing {
    fun charge(amounts: List<Int>): Int = InvoiceCalculator().total(amounts)
}
