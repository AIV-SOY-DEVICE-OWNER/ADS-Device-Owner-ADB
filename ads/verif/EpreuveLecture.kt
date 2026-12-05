// Lecture pour claude-terminal par ADS (go d'Erick, 2 déc. 2026) : catalogue + construction PURE. JVM seule.
// kotlinc core/src/main/kotlin/com/jaivu/ads/core/Json.kt core/src/main/kotlin/com/jaivu/ads/core/lecture/LecturesTerminal.kt verif/EpreuveLecture.kt -d /tmp/l.jar
// java -cp /tmp/l.jar:<stdlib> EpreuveLectureKt app/src/jarvis/assets/lectures-terminal.json
import com.jaivu.ads.core.lecture.LecturesTerminal
import com.jaivu.ads.core.lecture.LecturesTerminal.Resultat
import java.io.File

fun main(args: Array<String>) {
    var ok = 0; var ko = 0
    fun k(n: String, c: Boolean) { if (c) ok++ else { ko++; println("ÉCHEC  $n") } }
    val cat = LecturesTerminal.lire(File(args.getOrElse(0) { "app/src/jarvis/assets/lectures-terminal.json" }).readText())
    val tout = cat.regles.keys
    val interdits = setOf("com.jarvis.ads", "com.termux")
    fun c(id: String, p: Map<String, Any?>, on: Set<String> = tout) = LecturesTerminal.construire(cat, id, p, on, interdits)
    fun cmd(r: Resultat) = (r as? Resultat.Commande)?.texte
    fun refus(r: Resultat) = (r as? Resultat.Refus)?.motif

    k("catalogue lu, écritures présentes", cat.regles.values.any { it.sorte == LecturesTerminal.Sorte.ECRITURE })
    k("règle éteinte refusée", refus(c("apps_liste", emptyMap(), emptySet())) == LecturesTerminal.REFUS_ETEINTE)
    k("règle inconnue refusée", refus(c("sh", emptyMap())) == LecturesTerminal.REFUS_REGLE)
    k("liste des apps", cmd(c("apps_liste", emptyMap())) == "pm list packages -U")
    k("état d'une app", cmd(c("app_etat", mapOf("paquet" to "com.jarvis.ads"))) == "dumpsys package com.jarvis.ads")
    k("journal : entier en texte accepté", cmd(c("journal", mapOf("lignes" to "200"))) == "logcat -d -v threadtime -t 200")
    k("journal : hors bornes refusé", refus(c("journal", mapOf("lignes" to 999999L))) == LecturesTerminal.REFUS_PARAMS)
    k("paramètre en trop refusé", refus(c("apps_liste", mapOf("x" to "y"))) == LecturesTerminal.REFUS_PARAMS)
    k("paramètre manquant refusé", refus(c("app_etat", emptyMap())) == LecturesTerminal.REFUS_PARAMS)
    for (mal in listOf("com.a;reboot", "com.a|sh", "com.a\$(id)", "com.a`id`", "com.a\nreboot", "com.a b", "com.a&&x", "com.a>f", "-c", "com.a'", "com.a\"", "..", "a"))
        k("injection refusée : ${mal.replace("\n", "\\n")}", refus(c("app_etat", mapOf("paquet" to mal))) == LecturesTerminal.REFUS_PARAMS)
    k("nom : point initial refusé", refus(c("propriete", mapOf("nom" to ".x"))) == LecturesTerminal.REFUS_PARAMS)
    k("nom : tiret refusé (pas d'option)", refus(c("propriete", mapOf("nom" to "-x"))) == LecturesTerminal.REFUS_PARAMS)
    k("choix hors liste refusé", refus(c("systeme", mapOf("service" to "notification"))) == LecturesTerminal.REFUS_PARAMS)
    k("choix dans la liste", cmd(c("systeme", mapOf("service" to "battery"))) == "dumpsys battery")
    k("réglage lu", cmd(c("reglage", mapOf("espace" to "global", "cle" to "adb_enabled"))) == "settings get global adb_enabled")
    k("écriture : jamais vers ADS", refus(c("app_arreter", mapOf("paquet" to "com.jarvis.ads"))) == LecturesTerminal.REFUS_INTERDIT)
    k("écriture éteinte refusée", refus(c("app_arreter", mapOf("paquet" to "com.exemple.app"), tout - "app_arreter")) == LecturesTerminal.REFUS_ETEINTE)
    k("type inattendu refusé", refus(c("app_etat", mapOf("paquet" to 12L))) == LecturesTerminal.REFUS_PARAMS)
    // Catalogue : les modèles dangereux sont refusés à la lecture.
    fun catal(modele: String, params: String = "{}") = try {
        LecturesTerminal.lire("""{"schema":"ads-lectures-terminal/1","sortie_max_octets":1000,"par_minute":5,"file_max":2,"ecriture_minutes":15,"regles":[{"id":"x1","sorte":"lecture","modele":"$modele","params":$params,"fr":"a","en":"a"}]}"""); true
    } catch (_: LecturesTerminal.Invalide) { false }
    k("modèle simple accepté", catal("dumpsys battery"))
    k("modèle avec ; refusé", !catal("dumpsys battery; reboot"))
    k("modèle avec | refusé", !catal("dumpsys battery | sh"))
    k("logcat sans -d refusé (bloquerait)", !catal("logcat -t 5"))
    k("logcat -c refusé (efface)", !catal("logcat -d -c"))
    k("trou non déclaré refusé", !catal("getprop {nom}"))
    k("paramètre déclaré sans trou refusé", !catal("getprop", """{"nom":"nom"}"""))
    k("type de paramètre inconnu refusé", !catal("getprop {nom}", """{"nom":"commande"}"""))
    k("modèle input refusé (pas de pilotage d'écran)", !catal("input tap 1 1") && !catal("cmd input tap 1 1") && !catal("monkey -p a 1"))
    k("exemption batterie (+paquet)", cmd(c("batterie_exempter", mapOf("paquet" to "com.exemple.app"))) == "dumpsys deviceidle whitelist +com.exemple.app")
    k("réglage changé", cmd(c("reglage_changer", mapOf("espace" to "global", "cle" to "stay_on_while_plugged_in", "valeur" to "3"))) == "settings put global stay_on_while_plugged_in 3")
    k("écriture valide 14 min après, même démarrage", LecturesTerminal.ecritureValide(5, 14 * 60_000L, 5, 0L, 15))
    k("écriture éteinte après 15 min", !LecturesTerminal.ecritureValide(5, 15 * 60_000L, 5, 0L, 15))
    k("écriture éteinte au redémarrage", !LecturesTerminal.ecritureValide(6, 1_000L, 5, 0L, 15))
    k("écriture : démarrage inconnu refusé", !LecturesTerminal.ecritureValide(-1, 1_000L, -1, 0L, 15))
    // Paramètres reçus en JSON.
    k("params JSON plat", LecturesTerminal.params("""{"paquet":"com.a.b","lignes":5}""") == mapOf("paquet" to "com.a.b", "lignes" to 5L))
    k("params imbriqués refusés", LecturesTerminal.params("""{"a":{"b":1}}""") == null)
    k("params trop longs refusés", LecturesTerminal.params("{\"a\":\"" + "x".repeat(3000) + "\"}") == null)
    val d = LecturesTerminal.Debit(2)
    k("débit : 2 par minute puis refus, libre après 60 s", d.permis(0) && d.permis(1) && !d.permis(2) && d.permis(60_001))
    println("Épreuve lecture : $ok réussies, $ko échecs")
    if (ko > 0) kotlin.system.exitProcess(1)
}
