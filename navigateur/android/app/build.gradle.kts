import java.io.File
import java.util.Properties
// JaiView — le navigateur nettoyé, 4e app, avec son icône (ouvrable aussi par JARVIS, ADS, AIV).
//   jarvis → com.jarvis.nav.jaiview (version d'Erick)
//   jaivu  → com.jaivu.nav.jaiview (commerciale)
// La page est cherchée et NETTOYÉE ici (sur le téléphone : aucune adresse visitée ne part au
// cloud), puis montrée par GeckoView tenu en laisse : JavaScript coupé, aucun chargement extérieur.
// Jamais de WebView.
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// ---- Table des deux séries (serie.properties, à la racine du dépôt : LE seul endroit, 3 déc. 2026) ----
// « CLE = série maître | série jaivu ». Chaque ligne PAQUET_/PAQUETS_/PERMISSION_/NOM_/OPTION_ devient
// BuildConfig.<CLE> (OPTION_ : boolean) et ${<CLE>} dans le manifeste (OPTION_ : true/false).
val tableSeries: Properties = Properties().apply {
    var d: File? = rootProject.projectDir
    while (d != null && !File(d, "serie.properties").exists()) d = d.parentFile
    File(d ?: error("serie.properties introuvable"), "serie.properties").inputStream().use { load(it) }
}
fun valeurSerie(cle: String, serie: String): String {
    val brut = tableSeries.getProperty(cle) ?: error("serie.properties : $cle absent")
    val parts = brut.split('|').map { it.trim() }
    val v = when (parts.size) { 1 -> parts[0]; 2 -> parts[if (serie == "jaivu") 1 else 0]; else -> error("serie.properties : $cle") }
    require(!v.contains('"') && !v.contains('\\')) { "serie.properties : $cle" }
    return v.replace("{SERIE}", serie)
}
fun com.android.build.api.dsl.ApplicationProductFlavor.appliquerSerie(serie: String) {
    for (cle in tableSeries.stringPropertyNames().sorted()) {
        if (!Regex("^(PAQUET|PAQUETS|PERMISSION|NOM|OPTION)_[A-Z0-9_]+$").matches(cle)) continue
        val v = valeurSerie(cle, serie)
        if (cle.startsWith("OPTION_")) {
            require(v == "oui" || v == "non") { "serie.properties : $cle = oui ou non" }
            buildConfigField("boolean", cle, (v == "oui").toString())
            manifestPlaceholders[cle] = (v == "oui").toString()
        } else {
            buildConfigField("String", cle, "\"" + v + "\"")
            manifestPlaceholders[cle] = v
        }
    }
}
fun lien(cle: String, serie: String): String = valeurSerie(cle, serie)

val geckoviewVersion = "153.0.20260810162159" // 10 août 2026 ; la plus récente qui compile avec nos outils (159 exige Android 37 + AGP 9.1)

android {
    namespace = "com.jarvis.nav.jaiview"
    compileSdk = 36

    defaultConfig {
        applicationId = valeurSerie("PAQUET_NAVIGATEUR", "jarvis")
        // NV2 : page d'accueil par défaut, lue dans serie.properties (jamais en dur) ; changeable dans les Réglages.
        buildConfigField("String", "ACCUEIL_DEFAUT", "\"${lien("ACCUEIL_NAVIGATEUR", "jarvis")}\"")
        minSdk = 26
        targetSdk = 36
        // 27 nov. 2026 : le numéro interne monte à CHAQUE compilation GitHub (numéro d'exécution), pour savoir quelle version tourne.
        // En local, sans GitHub, il reste au plancher 6.
        versionCode = ((System.getenv("NUMERO_VERSION") ?: System.getenv("GITHUB_RUN_NUMBER"))?.toIntOrNull() ?: 0).coerceAtLeast(6) // NUMERO_VERSION : un seul compteur pour la série, jamais réutilisé
        versionName = "3.1.2"
        resourceConfigurations += listOf("fr", "en")
        ndk { abiFilters += listOf("arm64-v8a") } // le téléphone d'Erick ; GeckoView est lourd
    }

    flavorDimensions += "serie"
    productFlavors {
        // Les paquets de la famille (VALEUR_ID : noms ici, par série ; aucune adresse dans le code).
        // Série maître et série jaivu : tout vient de serie.properties.
        create("jarvis") {
            dimension = "serie"; applicationId = valeurSerie("PAQUET_NAVIGATEUR", "jarvis"); appliquerSerie("jarvis")
            manifestPlaceholders["permissionFamille"] = valeurSerie("PERMISSION_FAMILLE", "jarvis")
        }
        create("jaivu") {
            dimension = "serie"; applicationId = valeurSerie("PAQUET_NAVIGATEUR", "jaivu"); appliquerSerie("jaivu")
            manifestPlaceholders["permissionFamille"] = valeurSerie("PERMISSION_FAMILLE", "jaivu")
        }
    }
    buildFeatures { buildConfig = true }

    buildTypes {
        debug { isMinifyEnabled = false; signingConfig = null } // Erick signe lui-même
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
    packaging { jniLibs { useLegacyPackaging = true } } // bibliothèques compressées : APK plus petite
    lint {
        // Lint dans la compilation (Erick, 3 déc.) : les erreurs déjà là sont notées dans lint-baseline.xml ;
        // toute NOUVELLE erreur arrête la compilation avant qu'un APK parte vers le téléphone.
        baseline = file("lint-baseline.xml")
        abortOnError = true
    }
}

dependencies {
    implementation(project(":jaivu-design"))
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("androidx.activity:activity-ktx:1.11.0")
    implementation("androidx.drawerlayout:drawerlayout:1.2.0")
    // jsoup (MIT) : lecture et nettoyage du HTML.
    implementation("org.jsoup:jsoup:1.21.2")
    // GeckoView (MPL-2.0, décision d'Erick du 19 nov. : GeckoView oui, WebView jamais).
    // Le morceau Google Play Services (clés FIDO) est retiré : aucune dépendance à Google.
    implementation("org.mozilla.geckoview:geckoview-arm64-v8a:$geckoviewVersion") {
        exclude(group = "com.google.android.gms")
    }
}
