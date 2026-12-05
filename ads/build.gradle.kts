// Racine du projet ADS — com.jaivu.ads
//
// Deux modules :
//   :app   l'application Android (Device Owner, services, collecteurs, réseau)
//   :core  la logique PURE Kotlin, sans Android, testable sur n'importe quelle JVM
//          (JSON déterministe, domaines d'idcrypto, taxonomie, charge utile du QR)
//
// Licences : uniquement Apache-2.0 / MIT / BSD (voir docs/licences.md).
plugins {
    id("com.android.application") version "8.13.0" apply false
    id("org.jetbrains.kotlin.android") version "2.2.20" apply false
    id("org.jetbrains.kotlin.jvm") version "2.2.20" apply false
}

tasks.register<Delete>("clean") {
    delete(rootProject.layout.buildDirectory)
}