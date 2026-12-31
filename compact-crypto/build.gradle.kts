import org.gradle.api.tasks.JavaExec
import org.gradle.api.tasks.Sync

plugins {
    java
}

description = "Kobol Compact Java 8 and 17 hybrid crypto interop proof."

val kobolCompiler = configurations.create("kobolCompiler")
val kobolClasses = layout.projectDirectory.dir("kobol/build/classes")

dependencies {
    kobolCompiler("org.kobol-lang.compact:kobolc-8:0.1.7")

    implementation("org.kobol-lang.compact:runtime-8:0.1.7")
    implementation(libs.kobol.crypto.pqc.bc)
    implementation(libs.kobol.data.jdbc)

    testImplementation(platform(libs.junit5.bom))
    testImplementation(libs.junit5.jupiter)
    testImplementation("com.h2database:h2:2.2.224")
    testRuntimeOnly(libs.junit.platform.launcher)
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
    }
    withSourcesJar()
}

sourceSets {
    main {
        output.dir(kobolClasses)
    }
}

tasks.register<Sync>("prepareKobolDependencies") {
    group = "build"
    from(configurations.runtimeClasspath)
    into(layout.projectDirectory.dir("kobol/lib"))
}

tasks.register<JavaExec>("compileKobol") {
    group = "build"
    description = "Compile the Java 8 Kobol Compact crypto example."
    classpath = kobolCompiler
    mainClass.set("org.kobol_lang8.MainKt")
    workingDir = file("kobol")
    args("build")
    dependsOn("prepareKobolDependencies")
}

tasks.compileJava {
    dependsOn("compileKobol")
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(8)
    options.encoding = "UTF-8"
    options.compilerArgs.addAll(listOf("-Xlint:all", "-Xlint:-options", "-Werror"))
}

tasks.test {
    useJUnitPlatform()
    javaLauncher.set(javaToolchains.launcherFor {
        languageVersion.set(JavaLanguageVersion.of(8))
    })
}

tasks.register<Test>("testJava17") {
    group = "verification"
    useJUnitPlatform()
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    javaLauncher.set(javaToolchains.launcherFor {
        languageVersion.set(JavaLanguageVersion.of(17))
    })
}

tasks.check {
    dependsOn("testJava17")
}
