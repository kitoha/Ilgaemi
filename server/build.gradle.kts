plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.spring)
    alias(libs.plugins.spring.boot)
}

group = "io.github.kitoha"

val buildId = providers
    .exec {
        workingDir = rootDir
        commandLine("git", "rev-parse", "--short=12", "HEAD")
        isIgnoreExitValue = true
    }
    .standardOutput.asText
    .map { it.trim().ifEmpty { "dev" } }

springBoot {
    buildInfo {
        properties {
            time = null
            additional = mapOf("buildId" to buildId.get())
        }
    }
}

val webDir = rootProject.layout.projectDirectory.dir("web")

val webInstall = tasks.register<Exec>("webInstall") {
    workingDir = webDir.asFile
    commandLine("pnpm", "install", "--frozen-lockfile")
    inputs.files(webDir.file("package.json"), webDir.file("pnpm-lock.yaml"))
    outputs.dir(webDir.dir("node_modules"))
}

val webBuild = tasks.register<Exec>("webBuild") {
    dependsOn(webInstall)
    workingDir = webDir.asFile
    commandLine("pnpm", "build")
    environment("ILGAEMI_BUILD_ID", buildId.get())
    inputs.property("buildId", buildId)
    inputs.dir(webDir.dir("src"))
    inputs.files(
        webDir.file("index.html"),
        webDir.file("package.json"),
        webDir.file("pnpm-lock.yaml"),
        webDir.file("tsconfig.json"),
        webDir.file("vite.config.ts"),
    )
    outputs.dir(webDir.dir("dist"))
}

tasks.processResources {
    from(webBuild) {
        into("static")
    }
}

kotlin {
    jvmToolchain(libs.versions.java.get().toInt())
    compilerOptions {
        freeCompilerArgs.addAll("-Xjsr305=strict")
    }
}

dependencies {
    implementation(platform(libs.spring.boot.bom))
    implementation(platform(libs.spring.modulith.bom))
    implementation(libs.spring.boot.starter.webmvc)
    implementation(libs.spring.boot.starter.actuator)
    implementation(libs.spring.boot.starter.validation)
    implementation(libs.spring.boot.starter.jdbc)
    implementation(libs.spring.boot.starter.flyway)
    implementation(libs.jackson.module.kotlin)
    implementation(libs.snakeyaml)
    implementation(libs.kotlin.reflect)
    implementation(libs.sqlite.jdbc)
    implementation(libs.spring.modulith.api)
    implementation(libs.ulid.creator)
    implementation(libs.springdoc.openapi.webmvc)

    testImplementation(platform(libs.spring.boot.bom))
    testImplementation(platform(libs.spring.modulith.bom))
    testImplementation(libs.spring.boot.starter.test)
    testImplementation(libs.spring.modulith.starter.test)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.test {
    useJUnitPlatform()
    val isolatedUserHome = layout.buildDirectory.dir("test-user-home")
    doFirst {
        isolatedUserHome.get().asFile.mkdirs()
    }
    systemProperty("user.home", isolatedUserHome.get().asFile.absolutePath)
}
