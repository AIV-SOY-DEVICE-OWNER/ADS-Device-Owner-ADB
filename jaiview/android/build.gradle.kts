// Racine du projet JAIVIEW — com.jarvis.jaiview
// Un seul module : :app (l'application Android, socle des 6 ecrans).
// Licences : uniquement Apache-2.0 / MIT / BSD.
plugins {
    id("com.android.application") version "8.13.0" apply false
    id("org.jetbrains.kotlin.android") version "2.2.20" apply false
}

tasks.register<Delete>("clean") {
    delete(rootProject.layout.buildDirectory)
}

// 0.16.0 : le module partagé jaivu-design construit ici dans NOTRE dossier build (pas dans le sien,
// que d'autres apps utilisent) : rien n'est effacé chez les autres, pas d'intermédiaires périmés.
project(":jaivu-design") {
    layout.buildDirectory.set(rootProject.layout.buildDirectory.dir("jaivu-design"))
}
