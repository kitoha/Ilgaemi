package io.github.kitoha.ilgaemi.shared.web

import org.springframework.context.annotation.Configuration
import org.springframework.http.CacheControl
import org.springframework.core.io.ClassPathResource
import org.springframework.core.io.Resource
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer
import org.springframework.web.servlet.resource.PathResourceResolver
import java.time.Duration

@Configuration(proxyBeanMethods = false)
class WebAppConfiguration : WebMvcConfigurer {

    override fun addResourceHandlers(registry: ResourceHandlerRegistry) {
        registry.addResourceHandler("/assets/**")
            .addResourceLocations("classpath:/static/assets/")
            .setCacheControl(CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable())
        registry.addResourceHandler("/**")
            .addResourceLocations("classpath:/static/")
            .setCacheControl(CacheControl.noCache())
            .resourceChain(true)
            .addResolver(WebAppResourceResolver())
    }
}

internal class WebAppResourceResolver : PathResourceResolver() {

    override fun getResource(resourcePath: String, location: Resource): Resource? {
        val requested = super.getResource(resourcePath, location)
        if (requested != null) {
            return requested
        }
        return if (isClientRoute(resourcePath)) ClassPathResource(INDEX_PATH) else null
    }

    private fun isClientRoute(resourcePath: String): Boolean {
        val path = resourcePath.trim('/')
        val firstSegment = path.substringBefore('/')
        val lastSegment = path.substringAfterLast('/')
        return firstSegment !in SERVER_PREFIXES && '.' !in lastSegment
    }

    private companion object {
        const val INDEX_PATH = "static/index.html"
        val SERVER_PREFIXES = setOf("api", "hooks", "actuator")
    }
}
