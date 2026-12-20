plugins {
    base
}

allprojects {
    group = "org.kobol-lang.examples"
    version = System.getenv("KOBOL_VERSION") ?: "0.1.6-SNAPSHOT"
}
