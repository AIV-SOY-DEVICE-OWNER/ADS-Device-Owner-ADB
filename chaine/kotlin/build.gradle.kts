// Épreuve JVM de la chaîne AIV (BD07, seconde moitié). Aucun Android ici : tourne sur les machines de GitHub.
// Kotlin 2.0.21 = la version du projet aiv-neuf. JVM 17.
plugins {
    kotlin("jvm") version "2.0.21"
}

repositories { mavenCentral() }

dependencies {
    // Aucune dépendance d'exécution : le code partagé avec AIV n'utilise que le JDK. Les deux ci-dessous servent aux ÉPREUVES seulement.
    testImplementation("org.bouncycastle:bcprov-jdk18on:1.78.1")
    testImplementation("org.json:json:20240303")
    testImplementation(kotlin("test"))
}

kotlin { jvmToolchain(17) }

tasks.test {
    useJUnitPlatform()
    testLogging { events("passed", "failed", "skipped"); showStandardStreams = true }
}
