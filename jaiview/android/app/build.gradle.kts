import java.io.File
import java.util.Properties

// JAIVIEW — module application, deux séries parallèles construites ensemble :
//   jarvis → com.jarvis.jaiview (version d'Erick, pour les tests : 7 postes, terminal, modèles)
//   jaivu  → com.jaivu.jaiview (commerciale : mêmes écrans, sans les fonctions d'Erick)
// Socle : l'app s'ouvre avec le design JAIVU et 6 ecrans vides mais vrais.
// Elle ne se connecte a rien : aucune permission, aucun reseau, aucune cle.
// Licences : Apache-2.0 / MIT / BSD uniquement. Pas de JUnit (EPL).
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

// ---- FT36 (3 déc.) : chez les clients, le nom de l'assistant vient de serie.properties (NOM_ASSISTANT) ----
// Chaque texte de main qui dit « Jarvis » ou « JARVIS » est recopié pour la série jaivu, avec le nom de la série,
// dans build/generated/serie-jaivu (jamais à la main). Un texte déjà écrit dans src/jaivu/res reste tel quel.
fun genererTextesSerie(serie: String): File {
    val nom = valeurSerie("NOM_ASSISTANT", serie)
    val sortie = layout.buildDirectory.dir("generated/serie-$serie/res").get().asFile
    sortie.deleteRecursively()
    val motif = Regex("<string name=\"([A-Za-z0-9_]+)\"([^>]*)>(.*?)</string>", RegexOption.DOT_MATCHES_ALL)
    val main = file("src/main/res")
    main.listFiles { f -> f.isDirectory && f.name.startsWith("values") }?.forEach { dossier ->
        val deja = file("src/$serie/res/${dossier.name}").listFiles()?.flatMap { f -> motif.findAll(f.readText()).map { it.groupValues[1] }.toList() }?.toSet() ?: emptySet()
        val lignes = StringBuilder()
        dossier.listFiles { f -> f.name.startsWith("strings") && f.name.endsWith(".xml") }?.sortedBy { it.name }?.forEach { f ->
            for (m in motif.findAll(f.readText())) {
                val (n, attrs, texte) = m.destructured
                if (n in deja || !Regex("\\bJarvis\\b|\\bJARVIS\\b").containsMatchIn(texte)) continue
                val neuf = texte.replace(Regex("\\bJARVIS\\b"), nom.uppercase()).replace(Regex("\\bJarvis\\b"), nom)
                lignes.append("    <string name=\"").append(n).append('"').append(attrs).append('>').append(neuf).append("</string>\n")
            }
        }
        if (lignes.isNotEmpty()) {
            File(sortie, dossier.name).mkdirs()
            File(sortie, "${dossier.name}/strings_serie_auto.xml").writeText("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n$lignes</resources>\n")
        }
    }
    return sortie
}

android {
    namespace = "com.jarvis.jaiview"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.jarvis.jaiview"
        minSdk = 26
        targetSdk = 36
        // 3.1 (58) : numéro fixe, plus haut que le 50 de la 3.0 (numéro d'exécution GitHub) ; il monte à la main à chaque version.
        versionCode = ((System.getenv("NUMERO_VERSION") ?: System.getenv("GITHUB_RUN_NUMBER"))?.toIntOrNull() ?: 0).coerceAtLeast(59) // NUMERO_VERSION : GitHub interdit de remplacer GITHUB_RUN_NUMBER // comme les autres apps ; jamais sous 59 (la 3.1 installée est en 58)
        versionName = "3.9.4"

        // Deux langues seulement, comme le design.
        resourceConfigurations += listOf("fr", "en")
    }

    flavorDimensions += "serie"
    productFlavors {
        // Série maître (Erick) : tout ce qui change d'une série à l'autre vient de serie.properties.
        create("jarvis") {
            dimension = "serie"
            applicationId = valeurSerie("PAQUET_JARVIS", "jarvis")
            appliquerSerie("jarvis")
            manifestPlaceholders["permissionFamille"] = valeurSerie("PERMISSION_FAMILLE", "jarvis")
            // 0.18.0 : adresse du connecteur claude.ai lue dans ../hebergement.properties (hors source, comme ADS) :
            // plus aucune adresse en dur dans les assets. Absente = connecteurs indisponibles (message clair).
            val hebergement = Properties().apply {
                rootProject.file("hebergement.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
            }
            val baseConnecteur = hebergement.getProperty("connecteur_base_url", "").trim()
            require(baseConnecteur.isEmpty() || (baseConnecteur.startsWith("https://") && baseConnecteur.endsWith("/") && !baseConnecteur.contains("\""))) { "connecteur_base_url" }
            buildConfigField("String", "CONNECTEUR_BASE_URL", "\"" + baseConnecteur + "\"")
        }
        // Série jaivu (clients).
        create("jaivu") {
            dimension = "serie"
            applicationId = valeurSerie("PAQUET_JARVIS", "jaivu")
            appliquerSerie("jaivu")
            manifestPlaceholders["permissionFamille"] = valeurSerie("PERMISSION_FAMILLE", "jaivu")
            buildConfigField("String", "CONNECTEUR_BASE_URL", "\"\"")
        }
    }
    buildFeatures { buildConfig = true }
    sourceSets.getByName("jaivu").res.srcDir(genererTextesSerie("jaivu"))

    // Porte en Kotlin pur, DANS l'app (0.16.0) : copie de porte-locale (épreuves : porte-locale/verif.sh)
    // + adaptateurs de Jarvis sans Android (épreuves : porte-jarvis/verif.sh). Une seule source chacun.
    sourceSets.getByName("main").java.srcDirs("../porte-locale/kotlin/src/main/kotlin", "../porte-jarvis/src/main/kotlin")

    buildTypes {
        debug {
            isMinifyEnabled = false
            // APK NON signee : Erick signe lui-meme avec sa cle.
            // On retire la signature de debogage par defaut.
            signingConfig = null
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = null
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    lint {
        // Lint dans la compilation (Erick, 3 déc.) : les erreurs déjà là sont notées dans lint-baseline.xml ;
        // toute NOUVELLE erreur arrête la compilation avant qu'un APK parte vers le téléphone.
        baseline = file("lint-baseline.xml")
        abortOnError = true
        // 3 déc. : le détecteur UnsafeFragmentLifecycleObserverDetector (librairie androidx.fragment) tournait en rond
        // sur nos écrans (pile relevée par la compilation : visitClass sans fin, plus de 20 min). Il ne vérifie que
        // l'usage de LiveData, OnBackPressedCallback et MenuProvider DANS un fragment : nos fragments n'en ont aucun.
        disable += setOf("FragmentLiveDataObserve", "FragmentBackPressedCallback", "FragmentAddMenuProvider")
        // Icône de lancement : mipmap/ic_launcher (design 6, couches du module jaivu-design).
    }
}

dependencies {
    implementation(project(":jaivu-design")) // design JAIVU, généré
    // AG03 : WebSocket de la ligne vers apigateway.aiv.soy, série jarvis seulement (même version qu'ADS).
    "jarvisImplementation"("com.squareup.okhttp3:okhttp:4.12.0")
    // AndroidX — Apache-2.0 uniquement.
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.appcompat:appcompat:1.8.0")
    implementation("androidx.activity:activity-ktx:1.11.0")
    implementation("androidx.fragment:fragment-ktx:1.9.1")
    implementation("androidx.constraintlayout:constraintlayout:2.2.2")
    implementation("androidx.drawerlayout:drawerlayout:1.2.0")

    // Aucune dependance de test : JUnit est sous EPL, hors plan.
}
