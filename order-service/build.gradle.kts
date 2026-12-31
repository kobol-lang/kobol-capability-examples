import org.gradle.jvm.toolchain.JavaLanguageVersion
import org.gradle.api.tasks.JavaExec
import org.gradle.api.tasks.Sync

plugins {
    java
    application
}

description = "Order service reference application for the Kobol enterprise capability slice."

val kobolCompiler = configurations.create("kobolCompiler")
val kobolClasses = layout.projectDirectory.dir("kobol/build/classes")

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
    }
}

dependencies {
    kobolCompiler(libs.kobol.compiler)
    implementation(libs.kobol.runtime)

    implementation(libs.kobol.data.core)
    implementation(libs.kobol.data.jdbc)
    implementation(libs.kobol.data.pool)
    implementation(libs.kobol.data.messaging)
    implementation(libs.kobol.data.rabbitmq)
    implementation(libs.kobol.observe.core)
    implementation(libs.kobol.observe.otel)
    implementation(libs.kobol.api.security)
    implementation(libs.kobol.api.openapi)
    implementation(libs.kobol.resilience.core)
    implementation(libs.kobol.resilience4j)
    implementation(libs.kobol.crypto.pqc.bc)

    implementation(platform(libs.otel.bom))
    implementation(libs.otel.sdk)
    implementation(libs.otel.exporter.logging)

    implementation(libs.jackson.databind)
    implementation(libs.jackson.jsr310)
    implementation(libs.flyway.core)
    runtimeOnly(libs.flyway.postgresql)
    runtimeOnly(libs.postgresql)
    runtimeOnly(libs.slf4j.simple)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)

    testImplementation(platform(libs.testcontainers.bom))
    testImplementation(libs.testcontainers)
    testImplementation(libs.testcontainers.postgresql)
    testImplementation(libs.testcontainers.rabbitmq)
    testImplementation(libs.testcontainers.junit)

    testImplementation(platform(libs.otel.bom))
    testImplementation(libs.otel.sdk.testing)
    testImplementation(libs.h2)
}

application {
    mainClass.set("org.kobol_lang.examples.orders.OrderApplication")
}

sourceSets {
    main {
        output.dir(kobolClasses)
    }
}

val compileOrderKobol = tasks.register<JavaExec>("compileOrderKobol") {
    group = "build"
    description = "Compile production order logic written in Kobol."
    classpath = kobolCompiler
    mainClass.set("org.kobol_lang.MainKt")
    workingDir = file("kobol")
    args("build")
    dependsOn("prepareOrderKobolDependencies")
}

tasks.register<Sync>("prepareOrderKobolDependencies") {
    group = "build"
    description = "Resolve exact runtime adapters for Kobol interop."
    from(configurations.runtimeClasspath)
    into(layout.projectDirectory.dir("kobol/lib"))
}

tasks.compileJava {
    dependsOn(compileOrderKobol)
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(21)
    options.compilerArgs.addAll(listOf("-Xlint:all", "-Xlint:-serial", "-Werror"))
}

tasks.test {
    useJUnitPlatform()
    maxParallelForks = 1
    testLogging {
        events("failed", "skipped")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
