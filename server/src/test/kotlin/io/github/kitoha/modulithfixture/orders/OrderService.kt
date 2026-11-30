package io.github.kitoha.modulithfixture.orders

import io.github.kitoha.modulithfixture.billing.Billing
import io.github.kitoha.modulithfixture.billing.internal.InvoiceCalculator
import io.github.kitoha.modulithfixture.common.util.Money

class OrderService {
    fun checkout(amounts: List<Int>): String = Money.format(Billing().charge(amounts))

    fun preview(amounts: List<Int>): Int = InvoiceCalculator().total(amounts)
}
