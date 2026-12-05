import java.util.Properties
plugins {
    kotlin("jvm") version "2.2.20"
    application
}

// :core — logique PURE Kotlin, sans aucune dépendance Android.
// Avantage : elle se vérifie sur n'importe quelle machine avec Gradle, sans SDK Android
// (`./gradlew :core:run` exécute l'auto-vérification). C'est aussi là que vivent les
// contrats partagés (JSON déterministe, domaines d'idcrypto, QR de provisioning).

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        allWarningsAsErrors.set(false)
    }
}

application {
    mainClass.set("com.jaivu.ads.core.SelfCheckKt")
}

// ── Hébergement (2026-11-25) ─────────────────────────────────────────────────────────────
// Liste blanche lue dans ../hebergement.properties AU BUILD, écrite dans crypto/HebergementGenere.kt
// (généré, ne pas modifier à la main) : elle reste dans le code signé, sans fournisseur collé.
run {
    val p = Properties().apply { rootProject.file("hebergement.properties").inputStream().use { load(it) } }
    val hotes = (p.getProperty("hotes_autorises") ?: error("hebergement.properties : hotes_autorises absent"))
        .split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
    val motif = Regex("^(?=.{1,253}$)[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)*$")
    hotes.forEach { require(motif.matches(it)) { "hôte invalide dans hebergement.properties : $it" } }
    require(hotes.isNotEmpty() && hotes.toSet().size == hotes.size) { "hebergement.properties : liste vide ou doublon" }
    val texte = "// FICHIER GÉNÉRÉ par core/build.gradle.kts depuis hebergement.properties — ne pas modifier.\n" +
        "package com.jaivu.ads.core.crypto\n\n" +
        "/** Hôtes du nuage d'ADS, choisis au build (voir hebergement.properties). */\n" +
        "internal object HebergementGenere {\n" +
        "    val HOTES: Set<String> = setOf(" + hotes.joinToString(", ") { "\"$it\"" } + ")\n}\n"
    val sortie = file("src/main/kotlin/com/jaivu/ads/core/crypto/HebergementGenere.kt")
    if (!sortie.exists() || sortie.readText() != texte) sortie.writeText(texte)
}

dependencies {
    // Aucune dépendance runtime : JDK seulement. Pas de JUnit (licence EPL, hors plan).
}

tasks.withType<Jar> {
    manifest { attributes["Implementation-Title"] = "ADS core" }
}