package io.github.kitoha.ilgaemi

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.context.properties.ConfigurationPropertiesScan
import org.springframework.boot.runApplication

@SpringBootApplication
@ConfigurationPropertiesScan
class IlgaemiApplication

fun main(args: Array<String>) {
    runApplication<IlgaemiApplication>(*args)
}
